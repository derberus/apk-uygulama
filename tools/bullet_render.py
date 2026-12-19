"""
Mermi kamerası için arkadan ve hafif yukarıdan görülen bakır kaplı tüfek mermisi (3B ışın izleme).
Kullanım: bullet_render.py <çıktı.png>
"""
import sys
import numpy as np

f32 = np.float32
OUT = sys.argv[1]
W, H, SS = 480, 360, 3


def nrm(v):
    v = np.asarray(v, dtype=np.float64)
    return v / np.linalg.norm(v)


R = 0.0043


def radius(z):
    r = np.full_like(z, R)
    bt = z < 0.006
    r[bt] = 0.0035 + (R - 0.0035) * z[bt] / 0.006           # arka daralma (boat tail)
    og = z > 0.021
    t = np.clip((z[og] - 0.021) / 0.019, 0, 1)
    r[og] = R * np.power(np.clip(1 - t * t, 0, 1), 0.75)     # sivri burun
    return r


def scene(p):
    x, y, z = p[:, 0], p[:, 1], p[:, 2]
    rr = np.sqrt(x * x + y * y)
    d = (rr - radius(np.clip(z, 0, 0.04))) * 0.75
    d = np.maximum(d, -z)
    d = np.maximum(d, z - 0.04)
    return d


EYE = np.array([0.034, 0.016, -0.028])
TGT = np.array([0.0, 0.0, 0.021])
CF = nrm(TGT - EYE)
CR = nrm(np.cross([0, 1, 0], CF))
CU = np.cross(CF, CR)
FOC = 2.6


def main():
    ys, xs = np.mgrid[0:H * SS, 0:W * SS]
    u = ((xs.ravel() + 0.5) / SS - W / 2) / (H / 2)
    v = -((ys.ravel() + 0.5) / SS - H / 2) / (H / 2)
    rd = (CF[None] * FOC + CR[None] * u[:, None] + CU[None] * v[:, None])
    rd = (rd / np.linalg.norm(rd, axis=1, keepdims=True)).astype(f32)
    ro = EYE.astype(f32)
    n = rd.shape[0]
    t = np.full(n, 0.03, f32)
    hit = np.zeros(n, bool)
    act = np.arange(n)
    for _ in range(160):
        if act.size == 0:
            break
        p = ro[None] + rd[act] * t[act, None]
        d = scene(p)
        hh = d < 0.00001
        hit[act[hh]] = True
        t[act] += d
        act = act[(~hh) & (t[act] < 0.2)]
    col = np.zeros((n, 3), f32)
    idx = np.nonzero(hit)[0]
    p = ro[None] + rd[idx] * t[idx, None]
    e = 0.00002
    nn = np.stack([scene(p + [e, 0, 0]) - scene(p - [e, 0, 0]),
                   scene(p + [0, e, 0]) - scene(p - [0, e, 0]),
                   scene(p + [0, 0, e]) - scene(p - [0, 0, e])], 1)
    nn /= np.maximum(np.linalg.norm(nn, axis=1, keepdims=True), 1e-9)
    V = -rd[idx]
    refl = 2 * np.sum(nn * V, 1, keepdims=True) * nn - V
    # Ortam: üstte parlak akşam göğü, ufukta sıcak ışık, altta koyu şehir
    ry = refl[:, 1:2]
    sky = np.array([0.95, 0.9, 0.85], f32)
    horizon = np.array([1.0, 0.7, 0.45], f32)
    ground = np.array([0.05, 0.045, 0.04], f32)
    k = np.clip(ry * 4 + 0.2, 0, 1)
    env = np.where(ry > 0.12, sky * 0.55, np.where(ry > -0.02, horizon * 1.5, ground))
    env = env + np.where((ry > 0.3) & (ry < 0.45), 1.0, 0.0) * sky * 0.9  # pencere gibi parlak şerit
    L = nrm([-0.6, 0.8, -0.2]).astype(f32)
    Hh = L[None] + V
    Hh /= np.linalg.norm(Hh, axis=1, keepdims=True)
    spec = np.power(np.clip(np.sum(nn * Hh, 1), 0, 1), 80)[:, None]
    copper = np.array([0.98, 0.6, 0.38], f32)
    dif = np.clip(nn @ L, 0, 1)[:, None]
    fres = np.power(1 - np.clip(np.sum(nn * V, 1), 0, 1), 3)[:, None]
    c = copper * (0.04 + 0.12 * dif) + copper * env * (0.8 + 0.4 * fres) + spec * np.array([1.0, 0.92, 0.85]) * 2.0
    # Yiv izleri: namlunun bıraktığı ince çizgiler
    ang = np.arctan2(p[:, 1], p[:, 0])
    groove = (np.sin(ang * 6 + p[:, 2] * 120) > 0.93) & (p[:, 2] > 0.006) & (p[:, 2] < 0.021)
    c[groove] *= 0.6
    # Arka yüzey: kurşun çekirdeğin göründüğü koyu taban
    base = p[:, 2] < 0.0004
    c[base] = np.array([0.22, 0.2, 0.19]) * (0.6 + 0.4 * dif[base])
    c = c / (1 + c * 0.3)
    c = np.power(np.clip(c, 0, 1), 1 / 2.0)
    col[idx] = c
    img = np.zeros((H * SS, W * SS, 4), f32)
    img[..., :3] = col.reshape(H * SS, W * SS, 3)
    img[..., 3] = hit.reshape(H * SS, W * SS)
    pm = img.copy()
    pm[..., :3] *= pm[..., 3:]
    pm = pm.reshape(H, SS, W, SS, 4).mean(axis=(1, 3))
    a = pm[..., 3:]
    pm[..., :3] = np.where(a > 0, pm[..., :3] / np.maximum(a, 1e-6), 0)
    from PIL import Image
    im = Image.fromarray((np.clip(pm, 0, 1) * 255 + 0.5).astype(np.uint8), "RGBA")
    bb = im.getbbox()
    print("bbox", bb, "center", (W / 2, H / 2))
    im.save(OUT, optimize=True)


if __name__ == "__main__":
    main()
