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

PPM = 120.0                  # resimde dikey 1 metre kaç piksel
EL = np.radians(38)          # kameranın yukarıdan bakış açısı
YAW = np.radians(32)         # yüzün biraz görünmesi için yandan dönme
K = PPM / np.cos(EL)
FW, FH = 128, 240            # ayakta duran kare boyutu
AX, AY = 64, 226             # ayak noktasının karedeki yeri
LW, LH = 320, 160            # yerde yatan kare boyutu
LAX, LAY = 160, 92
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


M_SKIN, M_TOP, M_PANTS, M_SHOES, M_HAIR, M_HAT = 1, 2, 3, 4, 5, 6
LAYERS = {M_SKIN: "skin", M_TOP: "top", M_PANTS: "pants", M_SHOES: "shoes", M_HAIR: "hair", M_HAT: "hat"}


def limb_dir(theta):
    """Dikeyden ileri doğru açı."""
    return -UPW * np.cos(theta) + FWD * np.sin(theta)


def pose(kind, ph):
    """Eklem noktalarını hesaplar. kind: idle / walk / run."""
    d = np.radians
    if kind == "idle":
        at, ak, aa, ae, lean = 0.0, 0.0, 0.0, d(12), 0.0
        ph = 0.0
    elif kind == "walk":
        at, ak, aa, ae, lean = d(24), d(40), d(22), d(14), d(3)
    else:
        at, ak, aa, ae, lean = d(40), d(85), d(40), d(85), d(13)
    J = {}
    pelvis = np.array([0, 0.95, 0.0])
    legs = []
    for s in (1, -1):
        phs = ph + (0 if s == 1 else np.pi)
        th = at * np.sin(phs) + (d(4) if kind == "run" else 0)
        kn = ak * max(0.0, np.sin(phs + 1.1)) + d(4)
        if kind == "idle":
            th = d(2) * s
            kn = d(3)
        hip = pelvis + LAT * 0.09 * s
        knee = hip + limb_dir(th) * 0.45
        ankle = knee + limb_dir(th - kn) * 0.44
        legs.append((s, hip, knee, ankle, th - kn))
    lowest = min(l[3][1] for l in legs)
    lift = 0.085 - lowest
    if kind == "run":
        lift += 0.03 * abs(np.sin(ph))
    J["legs"] = [(s, h + UPW * lift, k + UPW * lift, a + UPW * lift, ang) for s, h, k, a, ang in legs]
    pelvis = pelvis + UPW * lift
    J["pelvis"] = pelvis

    def up_body(v):
        # gövde öne eğilir: kalça etrafında döndür
        return pelvis + rot(v - pelvis, LAT, -lean)

    J["up"] = up_body
    arms = []
    for s in (1, -1):
        phs = ph + (0 if s == 1 else np.pi)
        th = -aa * np.sin(phs)
        sh = np.array([0, 1.43 + lift, 0]) + LAT * 0.19 * s
        if kind == "idle":
            th = d(-3)
        el = sh + limb_dir(th) * 0.29 + LAT * 0.02 * s
        eb = ae + (d(25) * max(0.0, np.sin(phs)) if kind == "walk" else 0)
        wr = el + limb_dir(th + eb) * 0.26
        arms.append((s, up_body(sh), up_body(el), up_body(wr)))
    J["arms"] = arms
    J["head"] = up_body(np.array([0, 1.66 + lift, 0]))
    J["neck0"] = up_body(np.array([0, 1.47 + lift, 0]))
    J["neck1"] = up_body(np.array([0, 1.57 + lift, 0]))
    J["chest"] = up_body(np.array([0, 1.3 + lift, 0]))
    J["belly"] = up_body(np.array([0, 1.07 + lift, 0]))
    J["lean"] = lean
    return J


BASIS = np.stack([FWD, UPW, LAT])  # ellipsoit eksenleri: ileri, yukarı, yana


def make_scene(J, hat, lying=False):
    lean = J["lean"]
    BT = np.stack([rot(FWD, LAT, -lean), rot(UPW, LAT, -lean), LAT])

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

        # Gövde (üst giysi)
        torso = ellip(p, J["chest"], BT, np.array([0.115, 0.2, 0.19]))
        torso = smin(torso, ellip(p, J["belly"], BT, np.array([0.105, 0.18, 0.165])), 0.05)
        for s, sh, el, wr in J["arms"]:
            torso = smin(torso, capsule(p, sh, el, 0.062, 0.052), 0.03)
            torso = smin(torso, capsule(p, el, wr, 0.052, 0.042), 0.015)
        U(torso, M_TOP)
        # Kalça ve bacaklar (pantolon)
        pants = ellip(p, J["pelvis"], BASIS, np.array([0.11, 0.12, 0.17]))
        for s, hip, knee, ankle, ang in J["legs"]:
            pants = smin(pants, capsule(p, hip, knee, 0.078, 0.058), 0.03)
            pants = smin(pants, capsule(p, knee, ankle, 0.056, 0.045), 0.015)
        U(pants, M_PANTS)
        # Ayakkabılar
        for s, hip, knee, ankle, ang in J["legs"]:
            fdir = rot(FWD, LAT, -max(0.0, -ang) * 0.3)
            c = ankle + fdir * 0.06 - UPW * 0.035
            U(ellip(p, c, np.stack([fdir, UPW, LAT]), np.array([0.135, 0.05, 0.052])), M_SHOES)
        # Deri: eller, boyun, baş
        skin = capsule(p, J["neck0"], J["neck1"], 0.052)
        for s, sh, el, wr in J["arms"]:
            hd = nrm(wr - el)
            skin = np.minimum(skin, ellip(p, wr + hd * 0.06, np.stack([hd, nrm(np.cross(hd, LAT)), LAT]),
                                          np.array([0.075, 0.045, 0.028])))
        hc = J["head"]
        head = ellip(p, hc, BT, np.array([0.1, 0.118, 0.086]))
        head = smin(head, ellip(p, hc + BT[0] * 0.095 - BT[1] * 0.01, BT, np.array([0.025, 0.03, 0.018])), 0.01)  # burun
        head = smin(head, ellip(p, hc + BT[0] * 0.04 - BT[1] * 0.085, BT, np.array([0.06, 0.04, 0.06])), 0.03)   # çene
        for s in (1, -1):
            head = smin(head, ellip(p, hc + LAT * 0.085 * s, BT, np.array([0.022, 0.032, 0.012])), 0.008)        # kulak
        skin = smin(skin, head, 0.02)
        U(skin, M_SKIN)
        # Saç
        hq = (p - hc) @ BT.T
        hair = ellip(p, hc + BT[1] * 0.012 - BT[0] * 0.008, BT, np.array([0.108, 0.122, 0.094]))
        hair = np.maximum(hair, np.minimum(0.035 - hq[:, 1], hq[:, 0] + 0.02))
        hair = np.maximum(hair, -0.03 - hq[:, 1] - 0.06 * (hq[:, 0] < 0))
        U(hair, M_HAIR)
        if hat:
            crown = capsule(p, hc + BT[1] * 0.085, hc + BT[1] * 0.14, 0.098, 0.09)
            brim = ellip(p, hc + BT[1] * 0.075, BT, np.array([0.17, 0.012, 0.165]))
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


def main():
    os.makedirs(OUT, exist_ok=True)
    t0 = time.time()
    frames = [("walk", i * 2 * np.pi / 8) for i in range(8)] + [("run", i * 2 * np.pi / 6) for i in range(6)] + \
             [("idle", 0.0)]
    n_up = len(frames)
    total_w = n_up * FW + LW
    atlas = {mid: np.zeros((FH, total_w, 2), f32) for mid in LAYERS}
    for fi, (kind, ph) in enumerate(frames + [("lying", 0.0)]):
        lying = kind == "lying"
        J = pose("idle" if lying else kind, ph)
        if lying:
            # kollar yana açılmış
            J["arms"] = [(s, sh, sh + LAT * 0.12 * s + UPW * 0.1 - FWD * 0.05, sh + LAT * 0.2 * s + UPW * 0.32)
                         for s, sh, el, wr in J["arms"]]
        w, h, ax, ay = (LW, LH, LAX, LAY) if lying else (FW, FH, AX, AY)
        x0 = fi * FW
        for hat in (False, True):
            lay = render_frame(make_scene(J, hat, lying), w, h, ax, ay)
            for mid, (li, cov) in lay.items():
                if hat != (mid == M_HAT):
                    continue
                atlas[mid][:h, x0:x0 + w, 0] = li
                atlas[mid][:h, x0:x0 + w, 1] = cov
        print(kind, round(ph, 2), f"{time.time() - t0:.1f}s", flush=True)
    from PIL import Image
    for mid, name in LAYERS.items():
        a = atlas[mid]
        g = (np.clip(a[..., 0], 0, 1) * 255 + 0.5).astype(np.uint8)
        al = (np.clip(a[..., 1], 0, 1) * 255 + 0.5).astype(np.uint8)
        Image.fromarray(np.stack([g, g, g, al], -1), "RGBA").save(os.path.join(OUT, f"people_{name}.png"), optimize=True)
    print("frames", n_up, "frame", FW, FH, "lying", LW, LH, "anchor", AX, AY, LAX, LAY, "ppm", PPM)


if __name__ == "__main__":
    main()
