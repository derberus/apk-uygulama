"""
Birinci şahıs dürbünlü tüfek + eldivenli eller: işaretli mesafe alanları (SDF) ile ışın izleme.
Kullanım: rifle_render.py <çıktı.png> <ölçek> [çeşit 0-5]   (ölçek 1 = 1600x900 sanal ekran)
Çıktı ekranın tamamı boyutunda, saydam arka planlı PNG.
"""
import sys, time
import numpy as np

OUT = sys.argv[1]
SCALE = float(sys.argv[2]) if len(sys.argv) > 2 else 0.5
# Tüfek çeşidi (oyundaki mağaza): renk, namlu boyu, susturucu, şarjör
VARIANT = int(sys.argv[3]) if len(sys.argv) > 3 else 1
VAR = [
    dict(poly=(0.16, 0.085, 0.045), steel=(0.05, 0.053, 0.056), bar_end=0.98, bar_r=0.011, brake=False, supp=False, mag=0.03),
    dict(poly=(0.075, 0.082, 0.062), steel=(0.05, 0.053, 0.056), bar_end=1.06, bar_r=0.012, brake=True, supp=False, mag=0.03),
    dict(poly=(0.03, 0.032, 0.035), steel=(0.04, 0.042, 0.045), bar_end=1.02, bar_r=0.012, brake=True, supp=False, mag=0.05),
    dict(poly=(0.26, 0.2, 0.13), steel=(0.05, 0.053, 0.056), bar_end=1.12, bar_r=0.013, brake=True, supp=False, mag=0.034),
    dict(poly=(0.035, 0.037, 0.04), steel=(0.045, 0.047, 0.05), bar_end=1.1, bar_r=0.0165, brake=True, supp=False, mag=0.04),
    dict(poly=(0.1, 0.105, 0.11), steel=(0.04, 0.042, 0.045), bar_end=0.92, bar_r=0.012, brake=False, supp=True, mag=0.036),
][VARIANT]
VW, VH, FOC = 1600, 900, 900.0
W, H = int(VW * SCALE), int(VH * SCALE)
f32 = np.float32


def nrm(v):
    v = np.asarray(v, dtype=np.float64)
    return v / np.linalg.norm(v)


NEAR = np.array([0.155, -0.14, 0.40])
FAR = np.array([0.045, -0.07, 1.50])
FW = nrm(FAR - NEAR)
RT = nrm(np.cross([0, 1, 0], FW))
UP = np.cross(FW, RT)
# Tüfeği hafifçe sola yatır (doğal tutuş)
cant = np.radians(3)  # dürbün tam üstte görünsün diye çok hafif sağa
RT, UP = RT * np.cos(cant) + UP * np.sin(cant), -RT * np.sin(cant) + UP * np.cos(cant)


def to_local(p):
    q = p - NEAR.astype(f32)
    return (q @ FW.astype(f32), q @ RT.astype(f32), q @ UP.astype(f32))


def W3(a, r, h):
    return NEAR + FW * a + RT * r + UP * h


# ---------------- SDF yardımcıları ----------------
def rbox(a, r, h, c, e, rad):
    qa = np.abs(a - c[0]) - e[0]
    qr = np.abs(r - c[1]) - e[1]
    qh = np.abs(h - c[2]) - e[2]
    out = np.sqrt(np.maximum(qa, 0) ** 2 + np.maximum(qr, 0) ** 2 + np.maximum(qh, 0) ** 2)
    ins = np.minimum(np.maximum(qa, np.maximum(qr, qh)), 0)
    return out + ins - rad


def cyl_a(a, r, h, a0, a1, cr, ch, r0, r1=None, rnd=0.0):
    """a ekseni boyunca silindir/koni (r0 -> r1)."""
    if r1 is None:
        r1 = r0
    t = np.clip((a - a0) / (a1 - a0), 0, 1)
    rad = r0 + (r1 - r0) * t
    dr = np.sqrt((r - cr) ** 2 + (h - ch) ** 2) - rad + rnd
    da = np.abs(a - (a0 + a1) / 2) - (a1 - a0) / 2 + rnd
    return np.sqrt(np.maximum(dr, 0) ** 2 + np.maximum(da, 0) ** 2) + np.minimum(np.maximum(dr, da), 0) - rnd


def cyl_h(a, r, h, ca, cr, h0, h1, rad, rnd=0.0):
    """Dikey (h ekseni) silindir."""
    dr = np.sqrt((a - ca) ** 2 + (r - cr) ** 2) - rad + rnd
    dh = np.abs(h - (h0 + h1) / 2) - (h1 - h0) / 2 + rnd
    return np.sqrt(np.maximum(dr, 0) ** 2 + np.maximum(dh, 0) ** 2) + np.minimum(np.maximum(dr, dh), 0) - rnd


def cyl_r(a, r, h, ca, ch, r0_, r1_, rad, rnd=0.0):
    """Yana (r ekseni) silindir."""
    dr = np.sqrt((a - ca) ** 2 + (h - ch) ** 2) - rad + rnd
    dd = np.abs(r - (r0_ + r1_) / 2) - abs(r1_ - r0_) / 2 + rnd
    return np.sqrt(np.maximum(dr, 0) ** 2 + np.maximum(dd, 0) ** 2) + np.minimum(np.maximum(dr, dd), 0) - rnd


def capsule(a, r, h, A, B, rad):
    pa = np.stack([a - A[0], r - A[1], h - A[2]])
    ba = np.array(B, dtype=f32) - np.array(A, dtype=f32)
    t = np.clip((pa[0] * ba[0] + pa[1] * ba[1] + pa[2] * ba[2]) / float(ba @ ba), 0, 1)
    d = pa - ba[:, None] * t
    if np.ndim(rad) == 0:
        rr = rad
    else:
        rr = rad[0] + (rad[1] - rad[0]) * t
    return np.sqrt(d[0] ** 2 + d[1] ** 2 + d[2] ** 2) - rr


def ellip(a, r, h, c, s):
    """Yaklaşık elipsoit."""
    k0 = np.sqrt(((a - c[0]) / s[0]) ** 2 + ((r - c[1]) / s[1]) ** 2 + ((h - c[2]) / s[2]) ** 2)
    k1 = np.sqrt(((a - c[0]) / s[0] ** 2) ** 2 + ((r - c[1]) / s[1] ** 2) ** 2 + ((h - c[2]) / s[2] ** 2) ** 2)
    return k0 * (k0 - 1) / np.maximum(k1, 1e-6)


def smin(d1, d2, k):
    hh = np.clip(0.5 + 0.5 * (d2 - d1) / k, 0, 1)
    return d2 + (d1 - d2) * hh - k * hh * (1 - hh)


# Malzemeler
M_NONE, M_STEEL, M_POLY, M_SCOPE, M_GLASS, M_GLOVE, M_SLEEVE, M_PAD, M_BRIGHT = range(9)

# ---------------- El tanımları (yerel koordinatlarda) ----------------
HA = 0.40  # sol elin ön kabzadaki yeri
FINGERS = []
for k in range(4):
    a = HA - 0.024 + k * 0.019
    w = 0.0092 - 0.0006 * k
    FINGERS.append(([a + 0.004, -0.04, -0.09], [a + 0.002, -0.05, -0.06], w))      # alt boğum
    FINGERS.append(([a + 0.002, -0.05, -0.06], [a, -0.043, -0.03], w * 0.96))       # orta
    FINGERS.append(([a, -0.043, -0.03], [a - 0.002, -0.025, -0.017], w * 0.9))      # uç (üste sarılır)
THUMB = [([HA - 0.045, 0.0, -0.1], [HA - 0.012, 0.03, -0.088], 0.0115),
         ([HA - 0.012, 0.03, -0.088], [HA + 0.015, 0.034, -0.07], 0.0105)]

RA = -0.02  # sağ elin kabzadaki yeri
R_FINGERS = []
for k in range(3):
    a = RA + 0.012 - k * 0.019
    R_FINGERS.append(([a, 0.03, -0.135], [a + 0.006, -0.03, -0.128], 0.0095))
    R_FINGERS.append(([a + 0.006, -0.03, -0.128], [a + 0.01, -0.04, -0.105], 0.009))
R_THUMB = [([RA - 0.04, -0.03, -0.085], [RA + 0.0, -0.036, -0.045], 0.0115),
           ([RA + 0.0, -0.036, -0.045], [RA + 0.035, -0.032, -0.03], 0.0105)]
R_INDEX = [([RA + 0.03, -0.03, -0.11], [RA + 0.07, -0.036, -0.085], 0.0095),
           ([RA + 0.07, -0.036, -0.085], [RA + 0.095, -0.033, -0.07], 0.009)]

ARM_L_END = np.array([-0.3, -0.42, 0.42])  # sol kolun dirseğe doğru gittiği yer (kamera uzayı)
ARM_R_END = np.array([0.42, -0.55, 0.22])


def scene(p, want_mat=False):
    a, r, h = to_local(p)
    n = a.shape[0]
    d = np.full(n, 10.0, dtype=f32)
    m = np.zeros(n, dtype=np.int8)

    def U(dn, mid):
        nonlocal d, m
        if want_mat:
            m = np.where(dn < d, mid, m).astype(np.int8)
        d = np.minimum(d, dn)

    # ---- Tüfek ----
    # Dipçik ve tabanca kabzası
    stock = rbox(a, r, h, (-0.17, 0, -0.072), (0.15, 0.022, 0.042), 0.01)
    grip = rbox(a, r, h, (0.0, 0, -0.115), (0.022, 0.017, 0.045), 0.008)
    chassis = rbox(a, r, h, (0.17, 0, -0.058), (0.16, 0.026, 0.028), 0.006)
    fore = rbox(a, r, h, (0.47, 0, -0.055), (0.15, 0.024, 0.026), 0.008)
    poly = smin(smin(stock, grip, 0.01), smin(chassis, fore, 0.006), 0.008)
    for sa in (0.47, 0.52, 0.57):  # ön kabzadaki havalandırma oyukları
        poly = np.maximum(poly, -rbox(a, r, h, (sa, 0, -0.05), (0.018, 0.04, 0.006), 0.003))
    poly = np.maximum(poly, -rbox(a, r, h, (-0.14, 0, -0.072), (0.07, 0.04, 0.012), 0.004))  # dipçik deliği
    U(poly, M_POLY)
    # Gövde (kilit) ve namlu
    recv = cyl_a(a, r, h, 0.0, 0.33, 0, -0.008, 0.021, rnd=0.002)
    rail = rbox(a, r, h, (0.17, 0, 0.014), (0.16, 0.011, 0.005), 0.0015)
    slot_a = np.mod(a - 0.012, 0.01) - 0.005
    rail = np.maximum(rail, -rbox(slot_a, r, h, (0, 0, 0.019), (0.0022, 0.03, 0.0032), 0.0))  # ray dişleri
    recv = np.minimum(recv, rail)
    U(recv, M_STEEL)
    be = VAR["bar_end"]
    barrel = cyl_a(a, r, h, 0.33, be, 0, -0.008, VAR["bar_r"], VAR["bar_r"] * 0.8)
    U(barrel, M_STEEL)
    if VAR["brake"]:
        br = VAR["bar_r"] * 1.3
        brake = cyl_a(a, r, h, be - 0.02, be + 0.06 + (br - 0.0155), 0, -0.008, br, rnd=0.002)
        brake = np.maximum(brake, -rbox(a, r, h, (be + 0.02, 0, -0.008), (0.012, 0.03, br * 0.4), 0.0))  # yan delikler
        U(brake, M_STEEL)
    if VAR["supp"]:
        U(cyl_a(a, r, h, be - 0.05, be + 0.22, 0, -0.008, 0.021, rnd=0.003), M_SCOPE)
    mg = VAR["mag"]
    mag = rbox(a, r, h, (0.16, 0, -0.075 - mg), (0.035, 0.017, mg), 0.004)
    U(mag, M_SCOPE)
    tguard = rbox(a, r, h, (0.06, 0, -0.098), (0.03, 0.004, 0.004), 0.003)
    U(tguard, M_SCOPE)
    # Sürgü kolu ve topuzu (sağda)
    U(capsule(a, r, h, (0.05, 0.02, -0.004), (0.035, 0.075, -0.03), 0.0055), M_STEEL)
    U(ellip(a, r, h, (0.033, 0.08, -0.033), (0.013, 0.013, 0.013)), M_BRIGHT)
    # Dürbün
    sc_h = 0.047
    tube = cyl_a(a, r, h, -0.02, 0.40, 0, sc_h, 0.0155)
    eye = cyl_a(a, r, h, -0.11, -0.02, 0, sc_h, 0.021, 0.0165, rnd=0.002)
    eye = np.minimum(eye, cyl_a(a, r, h, -0.035, -0.015, 0, sc_h, 0.0175, rnd=0.002))  # ayar halkası
    obj = cyl_a(a, r, h, 0.36, 0.49, 0, sc_h, 0.0165, 0.026, rnd=0.002)
    turret_top = cyl_h(a, r, h, 0.19, 0, sc_h, sc_h + 0.027, 0.0115, rnd=0.0015)
    turret_side = cyl_r(a, r, h, 0.19, sc_h, -0.0, -0.032, 0.012, rnd=0.0015)
    scope = np.minimum(np.minimum(tube, eye), np.minimum(obj, np.minimum(turret_top, turret_side)))
    # Göz merceğinin camı içeride: oyuk
    scope = np.maximum(scope, -cyl_a(a, r, h, -0.13, -0.106, 0, sc_h, 0.0175))
    U(scope, M_SCOPE)
    U(cyl_a(a, r, h, -0.1065, -0.104, 0, sc_h, 0.0178), M_GLASS)
    for ra in (0.08, 0.28):
        ring = cyl_a(a, r, h, ra, ra + 0.024, 0, sc_h, 0.0185, rnd=0.002)
        base = rbox(a, r, h, (ra + 0.012, 0, 0.024), (0.011, 0.009, 0.007), 0.002)
        U(np.minimum(ring, base), M_STEEL)

    # ---- Sol el (ön kabzayı alttan kavrar) ----
    palm = ellip(a, r, h, (HA - 0.005, -0.03, -0.092), (0.046, 0.024, 0.032))
    hand = palm
    for A, B, w in FINGERS:
        hand = smin(hand, capsule(a, r, h, A, B, w), 0.006)
    for A, B, w in THUMB:
        hand = smin(hand, capsule(a, r, h, A, B, w), 0.007)
    U(hand, M_GLOVE)
    # bilek, manşet, kol
    pa = np.stack([a, r, h])
    wrist_c = (HA - 0.05, 0.0, -0.115)
    U(ellip(a, r, h, (HA - 0.065, -0.04, -0.11), (0.028, 0.034, 0.034)), M_PAD)

    # Kol: kamera uzayında kapsül
    def arm_caps(p0w, p1w, rad):
        A = (p0w - NEAR) @ np.stack([FW, RT, UP]).T
        B = (p1w - NEAR) @ np.stack([FW, RT, UP]).T
        return capsule(a, r, h, A, B, rad)

    U(arm_caps(W3(HA - 0.075, -0.045, -0.115), ARM_L_END, (0.035, 0.05)), M_SLEEVE)

    # ---- Sağ el (tabanca kabzasında) ----
    rpalm = ellip(a, r, h, (RA - 0.01, 0.0, -0.105), (0.05, 0.036, 0.036))
    rh = rpalm
    for A, B, w in R_FINGERS + R_THUMB + R_INDEX:
        rh = smin(rh, capsule(a, r, h, A, B, w), 0.006)
    U(rh, M_GLOVE)
    U(arm_caps(W3(RA - 0.06, 0.005, -0.13), ARM_R_END, (0.04, 0.055)), M_SLEEVE)

    if want_mat:
        return d, m, (a, r, h)
    return d


# ---------------- Gürültü (doku) ----------------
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


def fbm(x, y, z, oct_=4):
    s, amp, tot = 0, 0.5, 0
    for _ in range(oct_):
        s = s + amp * vnoise(x, y, z)
        tot += amp
        x, y, z = x * 2.03, y * 2.03, z * 2.03
        amp *= 0.5
    return s / tot


# ---------------- Işın izleme ----------------
def march(ro, rd, tmax=3.0, steps=110, eps=0.0004):
    n = rd.shape[0]
    t = np.full(n, 0.12, dtype=f32)
    hit = np.zeros(n, dtype=bool)
    act = np.arange(n)
    for _ in range(steps):
        if act.size == 0:
            break
        p = ro + rd[act] * t[act, None]
        d = scene(p)
        h_ = d < eps * t[act]
        hit[act[h_]] = True
        t[act] += d * 0.9
        keep = (~h_) & (t[act] < tmax)
        act = act[keep]
    return t, hit


def normal(p):
    e = 0.00025
    dx = scene(p + [e, 0, 0]) - scene(p - [e, 0, 0])
    dy = scene(p + [0, e, 0]) - scene(p - [0, e, 0])
    dz = scene(p + [0, 0, e]) - scene(p - [0, 0, e])
    nn = np.stack([dx, dy, dz], 1)
    return nn / np.maximum(np.linalg.norm(nn, axis=1, keepdims=True), 1e-9)


def soft_shadow(p, L, k=10.0):
    n = p.shape[0]
    res = np.ones(n, dtype=f32)
    t = np.full(n, 0.004, dtype=f32)
    act = np.arange(n)
    for _ in range(40):
        if act.size == 0:
            break
        q = p[act] + L[None, :] * t[act, None]
        d = scene(q)
        res[act] = np.minimum(res[act], k * d / t[act])
        t[act] += np.clip(d, 0.002, 0.05)
        keep = (d > 0.0003) & (t[act] < 0.6)
        res[act[d <= 0.0003]] = 0
        act = act[keep]
    return np.clip(res, 0, 1)


def ao(p, nrmv):
    occ = np.zeros(p.shape[0], dtype=f32)
    sca = 1.0
    for i in range(1, 6):
        hh = 0.004 * i
        d = scene(p + nrmv * hh)
        occ += (hh - d) * sca
        sca *= 0.7
    return np.clip(1 - 18 * occ, 0, 1)


def render():
    t0 = time.time()
    # Önce kaba bir maske: nerelerde nesne var
    cs = 4
    ys, xs = np.mgrid[0:H:cs, 0:W:cs]
    coarse = trace_pixels(xs.ravel(), ys.ravel(), only_mask=True).reshape(xs.shape)
    # maskeyi genişlet
    mk = coarse.copy()
    for _ in range(2):
        g = mk.copy()
        g[1:] |= mk[:-1]; g[:-1] |= mk[1:]; g[:, 1:] |= mk[:, :-1]; g[:, :-1] |= mk[:, 1:]
        mk = g
    full = np.kron(mk, np.ones((cs, cs), dtype=bool))[:H, :W]
    yy, xx = np.nonzero(full)
    print("pixels", xx.size, "of", W * H, f"{time.time() - t0:.1f}s")
    img = np.zeros((H, W, 4), dtype=f32)
    CH = 200000
    for s in range(0, xx.size, CH):
        col = trace_pixels(xx[s:s + CH], yy[s:s + CH])
        img[yy[s:s + CH], xx[s:s + CH]] = col
        print(" chunk", s, f"{time.time() - t0:.1f}s")
    return img


def trace_pixels(px, py, only_mask=False):
    sx = (px + 0.5) / SCALE
    sy = (py + 0.5) / SCALE
    rd = np.stack([(sx - VW / 2) / FOC, -(sy - VH / 2) / FOC, np.ones_like(sx, dtype=np.float64)], 1).astype(f32)
    rd /= np.linalg.norm(rd, axis=1, keepdims=True)
    ro = np.zeros(3, dtype=f32)
    t, hit = march(ro, rd)
    if only_mask:
        return hit
    out = np.zeros((px.size, 4), dtype=f32)
    idx = np.nonzero(hit)[0]
    if idx.size == 0:
        return out
    p = (rd[idx] * t[idx, None]).astype(f32)
    nn = normal(p)
    _, mat, (la, lr, lh) = scene(p, want_mat=True)
    V = -rd[idx]

    # Doku ve renk
    base = np.zeros((idx.size, 3), dtype=f32)
    spec_k = np.zeros(idx.size, dtype=f32)
    shin = np.full(idx.size, 16.0, dtype=f32)
    bump = np.zeros(idx.size, dtype=f32)

    def setm(mid, rgb, sk, sh):
        s_ = mat == mid
        base[s_] = rgb
        spec_k[s_] = sk
        shin[s_] = sh
        return s_

    s_ = setm(M_STEEL, VAR["steel"], 0.7, 45)
    g = fbm(la[s_] * 900, lr[s_] * 60, lh[s_] * 60, 3)  # boyuna fırçalanmış metal
    base[s_] *= (0.8 + 0.45 * g)[:, None]
    s_ = setm(M_POLY, VAR["poly"], 0.15, 12)
    g = fbm(la[s_] * 500, lr[s_] * 500, lh[s_] * 500, 3)
    g2 = fbm(la[s_] * 40, lr[s_] * 40, lh[s_] * 40, 3)
    base[s_] *= (0.75 + 0.35 * g + 0.25 * g2)[:, None]
    bump[s_] = (g - 0.5) * 0.25
    s_ = setm(M_SCOPE, (0.025, 0.027, 0.03), 0.35, 20)
    g = fbm(la[s_] * 400, lr[s_] * 400, lh[s_] * 400, 2)
    base[s_] *= (0.8 + 0.4 * g)[:, None]
    s_ = setm(M_GLASS, (0.02, 0.035, 0.05), 1.2, 80)
    s_ = setm(M_GLOVE, (0.075, 0.066, 0.05), 0.08, 7)
    g = fbm(la[s_] * 1500, lr[s_] * 1500, lh[s_] * 1500, 2)
    g2 = fbm(la[s_] * 90, lr[s_] * 90, lh[s_] * 90, 3)
    base[s_] *= (0.7 + 0.35 * g + 0.3 * g2)[:, None]
    bump[s_] = (g - 0.5) * 0.35
    s_ = setm(M_PAD, (0.08, 0.08, 0.075), 0.1, 10)
    s_ = setm(M_BRIGHT, (0.12, 0.125, 0.13), 0.9, 50)
    s_ = setm(M_SLEEVE, (0.3, 0.29, 0.21), 0.04, 6)
    if s_.any():
        x, y, z = p[s_, 0] * 28, p[s_, 1] * 28, p[s_, 2] * 28
        c1 = fbm(x, y, z, 4)
        c2 = fbm(x + 17.3, y - 4.1, z + 9.7, 4)
        camo = 0.45 * np.tile(np.array([0.36, 0.34, 0.25], f32), (c1.size, 1))
        camo[c1 > 0.52] = (0.09, 0.1, 0.06)
        camo[(c2 > 0.56) & (c1 <= 0.62)] = (0.05, 0.045, 0.035)
        camo[(c2 < 0.36)] = (0.2, 0.18, 0.13)
        weave = fbm(p[s_, 0] * 2500, p[s_, 1] * 2500, p[s_, 2] * 2500, 1)
        base[s_] = camo * (0.82 + 0.3 * weave)[:, None]
        bump[s_] = (weave - 0.5) * 0.3

    # Normalin dokuyla hafifçe bozulması
    if np.any(bump):
        jitter = np.stack([fbm(p[:, 0] * 3000 + 5, p[:, 1] * 3000, p[:, 2] * 3000, 1) - 0.5,
                           fbm(p[:, 0] * 3000, p[:, 1] * 3000 + 7, p[:, 2] * 3000, 1) - 0.5,
                           fbm(p[:, 0] * 3000, p[:, 1] * 3000, p[:, 2] * 3000 + 3, 1) - 0.5], 1)
        nn = nn + jitter * bump[:, None] * 2
        nn /= np.linalg.norm(nn, axis=1, keepdims=True)

    # Işıklar: sol üstten ılık akşam ışığı, sağdan soğuk dolgu, gökten ortam
    L1 = nrm([-0.55, 0.75, -0.25]).astype(f32)
    L2 = nrm([0.7, 0.1, -0.5]).astype(f32)
    c1 = np.array([1.05, 0.93, 0.8], f32) * 1.0
    c2 = np.array([0.45, 0.55, 0.7], f32) * 0.25
    sky = np.array([0.55, 0.6, 0.7], f32)
    occ = ao(p, nn)
    sh = soft_shadow(p + nn * 0.001, L1)
    d1 = np.clip(nn @ L1, 0, 1)
    d2 = np.clip(nn @ L2, 0, 1)
    amb = (0.13 + 0.09 * nn[:, 1]) * occ
    col = base * (c1[None] * (d1 * sh)[:, None] + c2[None] * d2[:, None] + sky[None] * amb[:, None])
    Hh = V + L1[None]
    Hh /= np.linalg.norm(Hh, axis=1, keepdims=True)
    spec = np.power(np.clip(np.sum(nn * Hh, 1), 0, 1), shin) * spec_k * sh
    # Fresnel kenar parlaması
    fres = np.power(1 - np.clip(np.sum(nn * V, 1), 0, 1), 4) * 0.25 * occ
    col = col + (spec[:, None] * c1[None] * 0.6) + fres[:, None] * sky[None] * (0.4 + spec_k[:, None])
    # Cam: gökyüzü yansıması
    gl = mat == M_GLASS
    if gl.any():
        rr = la[gl] * 0 + lr[gl]
        col[gl] = np.array([0.03, 0.05, 0.07], f32) + np.clip(0.5 - np.abs(rr * 60 + lh[gl] * 0), 0, 1)[:, None] * \
                  np.array([0.2, 0.28, 0.33], f32)
    # Ton eşleme ve gama
    col = col * 1.1 / (1 + col * 0.5)
    col = np.power(np.clip(col, 0, 1), 1 / 1.9)
    col = np.clip((col - 0.5) * 1.12 + 0.5, 0, 1)
    out[idx, :3] = col
    out[idx, 3] = 1
    return out


if __name__ == "__main__":
    from PIL import Image
    img = render()
    arr = (np.clip(img, 0, 1) * 255 + 0.5).astype(np.uint8)
    Image.fromarray(arr, "RGBA").save(OUT)
    print("saved", OUT, W, H)
