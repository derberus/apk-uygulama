"""
Keskin nişancı modundaki insanları 3B olarak hazırlar (işaretli mesafe alanları ile ışın izleme).

Her kare için malzeme başına ayrı bir katman çıkar: deri, üst giysi, pantolon, ayakkabı, saç, şapka.
Katmanlar gri tonlu ışık/gölge içerir; oyun her katmanı kişinin rengiyle çarparak boyar.
Böylece tek bir model setiyle farklı kıyafetli insanlar çizilir.

Kullanım: people_render.py <çıktı klasörü> [önizleme]
Çıktı: people_<katman>.png (yan yana kareler) ve tasarım ölçüleri.
"""
import os
import sys
import time

import numpy as np

f32 = np.float32
OUT = sys.argv[1]
PREVIEW = len(sys.argv) > 2

PPM = 100.0                  # resimde dikey 1 metre kaç piksel
EL = np.radians(38)          # kameranın yukarıdan bakış açısı
YAW = np.radians(32)         # yüzün biraz görünmesi için yandan dönme
K = PPM / np.cos(EL)
FW, FH = 108, 200            # ayakta duran kare boyutu
AX, AY = 54, 188             # ayak noktasının karedeki yeri
LW, LH = 268, 134            # yerde yatan kare boyutu
LAX, LAY = 134, 77
NCOL = 20                    # atlasta bir satırdaki kare sayısı
SS = 1 if PREVIEW else 3     # kenar yumuşatma için alt örnekleme


def nrm(v):
    v = np.asarray(v, dtype=np.float64)
    return v / np.linalg.norm(v)


# Kamera (dik izdüşüm)
CF = nrm([np.sin(YAW) * np.cos(EL), -np.sin(EL), -np.cos(YAW) * np.cos(EL)])  # bakış yönü
CR = nrm(np.cross(CF, [0, 1, 0]))
CU = np.cross(CR, CF)
FWD = np.array([-1.0, 0, 0])   # kişi ekranda sola yürür
LAT = np.array([0, 0, 1.0])    # kişinin sol yanı
UPW = np.array([0, 1.0, 0])


# ---------------- SDF ----------------
def capsule(p, A, B, ra, rb=None):
    if rb is None:
        rb = ra
    pa = p - A
    ba = (B - A).astype(f32)
    t = np.clip(pa @ ba / float(ba @ ba), 0, 1)
    d = pa - ba[None] * t[:, None]
    return np.linalg.norm(d, axis=1) - (ra + (rb - ra) * t)


def ellip(p, c, ax, rad):
    """c merkez, ax: 3x3 eksen yönleri (satırlar), rad: 3 yarıçap."""
    q = (p - c) @ ax.T
    k0 = np.linalg.norm(q / rad, axis=1)
    k1 = np.linalg.norm(q / (rad * rad), axis=1)
    return k0 * (k0 - 1) / np.maximum(k1, 1e-6)


def smin(a, b, k):
    h = np.clip(0.5 + 0.5 * (b - a) / k, 0, 1)
    return b + (a - b) * h - k * h * (1 - h)


def rot(v, axis, ang):
    axis = nrm(axis)
    v = np.asarray(v, dtype=np.float64)
    return v * np.cos(ang) + np.cross(axis, v) * np.sin(ang) + axis * (axis @ v) * (1 - np.cos(ang))


M_SKIN, M_TOP, M_PANTS, M_SHOES, M_HAIR, M_HAT, M_HAIR2 = 1, 2, 3, 4, 5, 6, 7
LAYERS = {M_SKIN: "skin", M_TOP: "top", M_PANTS: "pants", M_SHOES: "shoes", M_HAIR: "hair", M_HAT: "hat",
          M_HAIR2: "hair2"}


def limb_dir(theta):
    """Dikeyden ileri doğru açı."""
    return -UPW * np.cos(theta) + FWD * np.sin(theta)


def pg(u, c, w):
    """Periyodik çan eğrisi (yürüme döngüsü 0..1)."""
    du = ((u - c + 0.5) % 1.0) - 0.5
    return np.exp(-(du / w) ** 2)


def gait(kind, u):
    """Bir bacağın döngüdeki açıları (derece): kalça, diz, ayak ucu (yukarı +)."""
    if kind == "walk":
        hip = 8 + 19 * np.cos(2 * np.pi * (u - 0.02))
        knee = 4 + 14 * pg(u, 0.13, 0.08) + 50 * pg(u, 0.72, 0.12)
        toe = 14 * pg(u, 0.0, 0.06) - 30 * pg(u, 0.57, 0.07) - 12 * pg(u, 0.7, 0.07)
    elif kind == "run":
        hip = 12 + 38 * np.cos(2 * np.pi * (u - 0.05))
        knee = 10 + 28 * pg(u, 0.15, 0.09) + 105 * pg(u, 0.68, 0.13)
        toe = 8 * pg(u, 0.0, 0.06) - 38 * pg(u, 0.42, 0.08) - 15 * pg(u, 0.62, 0.08)
    else:
        hip, knee, toe = 0.0, 3.0, 0.0
    return np.radians(hip), np.radians(knee), np.radians(toe)


def pose(kind, u=0.0, idle_k=0, fall=0.0):
    """
    Eklem noktaları. kind: walk / run / idle / phone / fall.
    u: yürüme döngüsü (0..1), idle_k: duruş karesi, fall: yere yığılma (0..1).
    """
    d = np.radians
    J = {}
    lean = {"walk": d(3), "run": d(12)}.get(kind, 0.0)
    pyaw = 0.0          # kalçanın dönmesi
    head_yaw, head_pitch, breathe, shift = 0.0, 0.0, 0.0, 0.0
    if kind == "walk":
        pyaw = d(5) * np.cos(2 * np.pi * u)
        head_pitch = d(4)
    if kind == "run":
        pyaw = d(9) * np.cos(2 * np.pi * u)
    if kind == "idle":
        head_yaw = d([0, 22, 38, 20, 0, -20][idle_k])
        breathe = [0, 0.5, 1, 0.5, 0, 0.3][idle_k]
        shift = [0.0, 0.01, 0.018, 0.012, 0.0, -0.008][idle_k]
    if kind == "phone":
        head_pitch = d(26)
        shift = 0.012
    pelvis = np.array([0, 0.95, 0.0]) + LAT * shift
    legs = []
    for s in (1, -1):
        us = (u + (0 if s == 1 else 0.5)) % 1.0
        th, kn, toe = gait(kind, us)
        if kind in ("idle", "phone"):
            th = d(2.5) * s - shift * 2
            kn = d(3) + (d(4) if s == -1 and shift > 0 else 0)
            toe = 0.0
        if kind == "fall":
            # dizler bükülür, öne doğru çöker
            th = d(8 + 62 * fall) * (1.0 if s == 1 else 0.85)
            kn = d(4 + 120 * fall) * (1.0 if s == 1 else 0.9)
            toe = d(-40 * fall)
        hip = pelvis + rot(LAT * 0.09 * s, UPW, pyaw)
        knee = hip + limb_dir(th) * 0.45
        shank = th - kn
        ankle = knee + limb_dir(shank) * 0.44
        fdir = rot(FWD, LAT, toe)
        fup = np.cross(LAT, fdir)  # ayağın üst yönü
        heel = ankle - fdir * 0.05 - fup * 0.075
        tip = ankle + fdir * 0.17 - fup * 0.06
        legs.append([s, hip, knee, ankle, fdir, min(heel[1], tip[1])])
    if kind == "fall":
        knees_y = min(l[2][1] for l in legs) - 0.06
        lowest = min(min(l[5] for l in legs), knees_y)
    else:
        lowest = min(l[5] for l in legs)
    lift = -lowest
    if kind == "run":
        lift += 0.035 * abs(np.sin(2 * np.pi * u))
    J["legs"] = [(s, h + UPW * lift, k + UPW * lift, a + UPW * lift, fd) for s, h, k, a, fd, _ in legs]
    pelvis = pelvis + UPW * lift
    J["pelvis"] = pelvis
    if kind == "fall":
        lean = d(-25 * fall)   # gövde geriye düşer
    syaw = -pyaw * 1.0     # omuzlar kalçanın tersine döner

    def up_body(v):
        q = rot(v - pelvis, UPW, syaw)
        return pelvis + rot(q, LAT, lean)

    J["up"] = up_body
    arms = []
    for s in (1, -1):
        us = (u + (0 if s == 1 else 0.5)) % 1.0
        c = np.cos(2 * np.pi * us)
        if kind == "walk":
            th = -d(17) * c + d(2)
            eb = d(12) + d(18) * max(0.0, -c)
        elif kind == "run":
            th = -d(42) * c
            eb = d(88) + d(10) * max(0.0, -c)
        elif kind == "fall":
            th = d(-10 + 50 * fall)
            eb = d(20 + 30 * fall)
        else:
            th = d(-2)
            eb = d(10)
        sh = np.array([0, 1.43, 0]) + LAT * (0.195 + 0.004 * breathe) * s + UPW * (0.006 * breathe) + LAT * shift
        el = sh + limb_dir(th) * 0.29 + LAT * 0.025 * s
        wr = el + limb_dir(th + eb) * 0.26
        if kind == "phone" and s == 1:
            # yakın el telefonu göğüs önünde tutar
            el = sh - UPW * 0.27 + FWD * 0.06 + LAT * 0.01
            wr = el + FWD * 0.2 + UPW * 0.12 - LAT * 0.09
        if kind == "phone" and s == -1:
            el = sh - UPW * 0.27 + FWD * 0.05
            wr = el + FWD * 0.19 + UPW * 0.1 + LAT * 0.08
        arms.append((s, up_body(sh + UPW * lift), up_body(el + UPW * lift), up_body(wr + UPW * lift)))
    J["arms"] = arms
    J["head"] = up_body(np.array([0, 1.66 + lift, 0]) + LAT * shift)
    J["neck0"] = up_body(np.array([0, 1.47 + lift, 0]) + LAT * shift)
    J["neck1"] = up_body(np.array([0, 1.58 + lift, 0]) + LAT * shift)
    J["chest"] = up_body(np.array([0, 1.3 + lift, 0]) + LAT * shift)
    J["belly"] = up_body(np.array([0, 1.07 + lift, 0]) + LAT * shift * 0.5)
    J["lean"] = lean
    J["syaw"] = syaw
    J["breathe"] = breathe
    # baş: gövdeyle birlikte eğilir, ayrıca kendi yönüne döner
    hb = np.stack([FWD, UPW, LAT])
    hb = np.stack([rot(v, LAT, head_pitch) for v in hb])
    hb = np.stack([rot(v, UPW, head_yaw + syaw) for v in hb])
    hb = np.stack([rot(v, LAT, lean) for v in hb])
    J["HB"] = hb
    return J


BASIS = np.stack([FWD, UPW, LAT])  # ellipsoit eksenleri: ileri, yukarı, yana


def make_scene(J, hat, lying=False, longhair=False):
    lean = J["lean"]
    BT = np.stack([rot(rot(v, UPW, J["syaw"]), LAT, lean) for v in (FWD, UPW, LAT)])
    HB = J["HB"]
    br = J["breathe"]

    def scene(p, want_mat=False):
        if lying:
            # Sırt üstü yatar: kişi uzayına geri döndür
            q = p - np.array([-0.85, 0.12, 0], f32)
            q = np.stack([-q[:, 1], q[:, 0], q[:, 2]], 1)  # z ekseni etrafında +90°
            p = q.astype(f32)
        n = p.shape[0]
        dd = np.full(n, 10.0, f32)
        mm = np.zeros(n, np.int8)

        def U(dn, mid):
            nonlocal dd, mm
            if want_mat:
                mm = np.where(dn < dd, mid, mm).astype(np.int8)
            dd = np.minimum(dd, dn)

        # Gövde (üst giysi): göğüs, omuzlar, bel, ceket eteği, yaka
        ch = J["chest"]
        torso = ellip(p, ch, BT, np.array([0.12 + 0.004 * br, 0.2, 0.185]))
        for s in (1, -1):
            torso = smin(torso, ellip(p, ch + BT[1] * 0.1 + BT[2] * 0.15 * s, BT, np.array([0.075, 0.06, 0.07])), 0.05)
        torso = smin(torso, ellip(p, J["belly"], BT, np.array([0.11, 0.2, 0.165])), 0.05)
        torso = smin(torso, capsule(p, J["neck0"] - BT[1] * 0.02, J["neck0"] + BT[1] * 0.02, 0.07), 0.02)  # yaka
        for s, sh, el, wr in J["arms"]:
            torso = smin(torso, capsule(p, sh, el, 0.064, 0.05), 0.035)
            torso = smin(torso, capsule(p, el, wr, 0.05, 0.043), 0.015)
            hd = nrm(wr - el)
            torso = smin(torso, capsule(p, wr - hd * 0.03, wr, 0.047), 0.005)  # manşet
        U(torso, M_TOP)
        # Kalça ve bacaklar (pantolon)
        pants = ellip(p, J["pelvis"], BT, np.array([0.115, 0.125, 0.175]))
        for s, hip, knee, ankle, fd in J["legs"]:
            pants = smin(pants, capsule(p, hip, knee, 0.085, 0.058), 0.035)
            pants = smin(pants, capsule(p, knee, ankle, 0.058, 0.048), 0.015)
        U(pants, M_PANTS)
        # Ayakkabılar
        for s, hip, knee, ankle, fd in J["legs"]:
            fu = np.cross(LAT, fd)
            c = ankle + fd * 0.06 - fu * 0.045
            sole = ellip(p, c, np.stack([fd, fu, LAT]), np.array([0.135, 0.045, 0.052]))
            sole = smin(sole, ellip(p, ankle - fu * 0.01, np.stack([fd, fu, LAT]), np.array([0.06, 0.05, 0.05])), 0.02)
            U(sole, M_SHOES)
        # Deri: eller, boyun, baş
        skin = capsule(p, J["neck0"], J["neck1"], 0.05)
        for s, sh, el, wr in J["arms"]:
            hd = nrm(wr - el)
            side = nrm(np.cross(hd, LAT)) if abs(hd @ LAT) < 0.95 else FWD
            hand = ellip(p, wr + hd * 0.065, np.stack([hd, side, nrm(np.cross(hd, side))]),
                         np.array([0.078, 0.046, 0.026]))
            hand = smin(hand, capsule(p, wr + hd * 0.02 + side * 0.03, wr + hd * 0.07 + side * 0.045, 0.012), 0.01)
            skin = np.minimum(skin, hand)
        hc = J["head"]
        head = ellip(p, hc, HB, np.array([0.1, 0.12, 0.085]))
        head = smin(head, ellip(p, hc + HB[0] * 0.095 - HB[1] * 0.012, HB, np.array([0.026, 0.032, 0.017])), 0.01)  # burun
        head = smin(head, ellip(p, hc + HB[0] * 0.045 - HB[1] * 0.085, HB, np.array([0.06, 0.04, 0.058])), 0.03)   # çene
        head = smin(head, ellip(p, hc + HB[0] * 0.07 + HB[1] * 0.035, HB, np.array([0.03, 0.02, 0.07])), 0.02)    # kaş kemeri
        for s in (1, -1):
            head = smin(head, ellip(p, hc + HB[2] * 0.084 * s, HB, np.array([0.022, 0.033, 0.012])), 0.008)       # kulak
            # göz çukuru: hafif oyuk
            head = np.maximum(head, -ellip(p, hc + HB[0] * 0.088 + HB[1] * 0.012 + HB[2] * 0.035 * s, HB,
                                            np.array([0.012, 0.009, 0.016])))
        skin = smin(skin, head, 0.02)
        U(skin, M_SKIN)
        # Saç
        hq = (p - hc) @ HB.T
        hair = ellip(p, hc + HB[1] * 0.014 - HB[0] * 0.01, HB, np.array([0.108, 0.123, 0.094]))
        hair = np.maximum(hair, np.minimum(0.035 - hq[:, 1], hq[:, 0] + 0.02))
        hair = np.maximum(hair, -0.03 - hq[:, 1] - 0.06 * (hq[:, 0] < 0))
        if longhair:
            back = capsule(p, hc - HB[0] * 0.04 + HB[1] * 0.04, hc - HB[0] * 0.07 - HB[1] * 0.24, 0.095, 0.075)
            back = np.maximum(back, hq[:, 0] - 0.01)   # yüzün önüne düşmesin
            hair2 = smin(hair, back, 0.03)
            U(hair2, M_HAIR2)
        else:
            U(hair, M_HAIR)
        if hat:
            crown = capsule(p, hc + HB[1] * 0.085, hc + HB[1] * 0.14, 0.098, 0.09)
            brim = ellip(p, hc + HB[1] * 0.075, HB, np.array([0.17, 0.012, 0.165]))
            U(smin(crown, brim, 0.01), M_HAT)
        if want_mat:
            return dd, mm
        return dd

    return scene


# ---------------- doku ----------------
def hash3(ix, iy, iz):
    v = (ix * 73856093) ^ (iy * 19349663) ^ (iz * 83492791)
    v = (v ^ (v >> 13)) * 1274126177
    return ((v ^ (v >> 16)) & 0xFFFF).astype(f32) / 65535.0


def vnoise(x, y, z):
    ix, iy, iz = np.floor(x).astype(np.int64), np.floor(y).astype(np.int64), np.floor(z).astype(np.int64)
    fx, fy, fz = x - ix, y - iy, z - iz
    fx, fy, fz = fx * fx * (3 - 2 * fx), fy * fy * (3 - 2 * fy), fz * fz * (3 - 2 * fz)
    out = 0
    for dx in (0, 1):
        for dy in (0, 1):
            for dz in (0, 1):
                w = (fx if dx else 1 - fx) * (fy if dy else 1 - fy) * (fz if dz else 1 - fz)
                out = out + w * hash3(ix + dx, iy + dy, iz + dz)
    return out


def fbm(p, s, o=3):
    x, y, z = p[:, 0] * s, p[:, 1] * s, p[:, 2] * s
    tot, amp, acc = 0, 0.5, 0
    for _ in range(o):
        acc = acc + amp * vnoise(x, y, z)
        tot += amp
        x, y, z = x * 2.1, y * 2.1, z * 2.1
        amp *= 0.5
    return acc / tot


# ---------------- ışın izleme ----------------
def render_frame(scene, w, h, ax, ay):
    ws, hs = w * SS, h * SS
    ys, xs = np.mgrid[0:hs, 0:ws]
    u = ((xs.ravel() + 0.5) / SS - ax) / K
    v = (ay - (ys.ravel() + 0.5) / SS) / K
    ro = (CR[None] * u[:, None] + CU[None] * v[:, None] - CF[None] * 4.0).astype(f32)
    rd = CF.astype(f32)
    n = ro.shape[0]
    t = np.zeros(n, f32)
    hit = np.zeros(n, bool)
    act = np.arange(n)
    for _ in range(90):
        if act.size == 0:
            break
        p = ro[act] + rd[None] * t[act, None]
        d = scene(p)
        hh = d < 0.0005
        hit[act[hh]] = True
        t[act] += d * 0.9
        act = act[(~hh) & (t[act] < 8.0)]
    lum = np.zeros(n, f32)
    mat = np.zeros(n, np.int8)
    idx = np.nonzero(hit)[0]
    if idx.size:
        p = ro[idx] + rd[None] * t[idx, None]
        e = 0.0006
        nn = np.stack([scene(p + [e, 0, 0]) - scene(p - [e, 0, 0]),
                       scene(p + [0, e, 0]) - scene(p - [0, e, 0]),
                       scene(p + [0, 0, e]) - scene(p - [0, 0, e])], 1)
        nn /= np.maximum(np.linalg.norm(nn, axis=1, keepdims=True), 1e-9)
        _, m = scene(p, want_mat=True)
        mat[idx] = m
        # Ortam kapanması
        occ = np.zeros(idx.size, f32)
        sca = 1.0
        for i in range(1, 5):
            hh = 0.02 * i
            occ += (hh - scene(p + nn * hh)) * sca
            sca *= 0.6
        occ = np.clip(1 - 4.5 * occ, 0, 1)
        # Işık: ekranın sol üstünden ılık akşam ışığı
        L = nrm(-CR * 0.55 + UPW * 0.75 - CF * 0.3).astype(f32)
        dif = np.clip(nn @ L, 0, 1)
        wrap = np.clip((nn @ L + 0.35) / 1.35, 0, 1)  # kumaş ve deri için yumuşak geçiş
        sky = 0.5 + 0.5 * nn[:, 1]
        alb = np.ones(idx.size, f32)
        for mid, sc, amp in ((M_TOP, 260, 0.22), (M_PANTS, 420, 0.25), (M_HAIR, 900, 0.45),
                             (M_SKIN, 120, 0.08), (M_SHOES, 300, 0.2), (M_HAT, 300, 0.15)):
            s_ = m == mid
            if s_.any():
                alb[s_] = 1 - amp + amp * 2 * fbm(p[s_], sc, 2)
        # Giysilerde kırışıklık gölgeleri
        s_ = (m == M_TOP) | (m == M_PANTS)
        if s_.any():
            alb[s_] *= 0.85 + 0.3 * fbm(p[s_], 22, 3)
        l = alb * (0.78 * (0.6 * dif + 0.4 * wrap) + 0.32 * sky * occ) * (0.55 + 0.45 * occ)
        V = -CF.astype(f32)
        Hh = nrm(L + V).astype(f32)
        spec_k = np.where(m == M_SKIN, 0.12, np.where(m == M_SHOES, 0.2, np.where(m == M_HAIR, 0.1, 0.03)))
        l = l + spec_k * np.power(np.clip(nn @ Hh, 0, 1), 20)
        lum[idx] = l
    lum = np.clip(lum / (0.2 + lum * 0.8) * 1.0, 0, 1)
    lum = np.power(lum, 1 / 1.6)
    lum = lum.reshape(hs, ws)
    mat = mat.reshape(hs, ws)
    layers = {}
    for mid in LAYERS:
        mask = (mat == mid).astype(f32)
        cov = mask.reshape(h, SS, w, SS).mean(axis=(1, 3))
        li = (lum * mask).reshape(h, SS, w, SS).mean(axis=(1, 3))
        li = np.where(cov > 0, li / np.maximum(cov, 1e-6), 0)
        layers[mid] = (li, cov)
    return layers


def frame_list():
    fr = [("walk", i / 16, 0, 0.0) for i in range(16)]
    fr += [("run", i / 12, 0, 0.0) for i in range(12)]
    fr += [("idle", 0.0, k, 0.0) for k in range(6)]
    fr += [("phone", 0.0, 0, 0.0)]
    fr += [("fall", 0.0, 0, f) for f in (0.25, 0.5, 0.75, 1.0)]
    return fr


def main():
    os.makedirs(OUT, exist_ok=True)
    t0 = time.time()
    frames = frame_list()
    rows = (len(frames) + NCOL - 1) // NCOL
    AW, AH = max(NCOL * FW, LW), rows * FH + LH
    atlas = {mid: np.zeros((AH, AW, 2), f32) for mid in LAYERS}
    jobs = [(i, f) for i, f in enumerate(frames)] + [(-1, ("lying", 0.0, 0, 0.0))]
    for fi, (kind, u, ik, fall) in jobs:
        lying = kind == "lying"
        J = pose("idle" if lying else kind, u, ik, fall)
        if lying:
            # kollar yana açılmış
            J["arms"] = [(s, sh, sh + LAT * 0.12 * s + UPW * 0.1 - FWD * 0.05, sh + LAT * 0.2 * s + UPW * 0.32)
                         for s, sh, el, wr in J["arms"]]
            w, h, ax, ay = LW, LH, LAX, LAY
            x0, y0 = 0, rows * FH
        else:
            w, h, ax, ay = FW, FH, AX, AY
            x0, y0 = (fi % NCOL) * FW, (fi // NCOL) * FH
        for hat, lh in ((False, False), (True, False), (False, True)):
            lay = render_frame(make_scene(J, hat, lying, lh), w, h, ax, ay)
            for mid, (li, cov) in lay.items():
                want = M_HAT if hat else (M_HAIR2 if lh else None)
                if want is None:
                    if mid in (M_HAT, M_HAIR2):
                        continue
                elif mid != want:
                    continue
                atlas[mid][y0:y0 + h, x0:x0 + w, 0] = li
                atlas[mid][y0:y0 + h, x0:x0 + w, 1] = cov
        print(kind, round(u, 2), ik, fall, f"{time.time() - t0:.1f}s", flush=True)
    from PIL import Image
    for mid, name in LAYERS.items():
        a = atlas[mid]
        g = (np.clip(a[..., 0], 0, 1) * 255 + 0.5).astype(np.uint8)
        al = (np.clip(a[..., 1], 0, 1) * 255 + 0.5).astype(np.uint8)
        Image.fromarray(np.stack([g, g, g, al], -1), "RGBA").save(os.path.join(OUT, f"people_{name}.png"), optimize=True)
    print("frames", len(frames), "atlas", AW, AH, "frame", FW, FH, "lying", LW, LH, "anchor", AX, AY, LAX, LAY)


if __name__ == "__main__":
    main()
