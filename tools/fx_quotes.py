"""
Kaydedilen sözlere sinematik etki verir: sesi biraz kalınlaştırır, sıcaklık, hafif sıkıştırma ve
geniş bir yankı ekler. Kullanım: fx_quotes.py <giriş klasörü> <çıktı klasörü>
"""
import os
import sys

import numpy as np
import soundfile as sf

src, dst = sys.argv[1], sys.argv[2]
os.makedirs(dst, exist_ok=True)


def comb(x, d, g):
    y = np.zeros(len(x) + d)
    y[:len(x)] = x
    for i in range(d, len(y)):
        y[i] += g * y[i - d]
    return y[:len(x)]


def allpass(x, d, g):
    y = np.zeros_like(x)
    buf = np.zeros(len(x) + d)
    for i in range(len(x)):
        bd = buf[i]
        v = x[i] + g * bd
        y[i] = bd - g * v
        buf[i + d] = v
    return y


def lowpass(x, a):
    y = np.zeros_like(x)
    acc = 0.0
    for i in range(len(x)):
        acc += a * (x[i] - acc)
        y[i] = acc
    return y


for name in sorted(os.listdir(src)):
    if not name.endswith(".wav"):
        continue
    x, sr = sf.read(os.path.join(src, name))
    if x.ndim > 1:
        x = x.mean(1)
    # Sesi %6 yavaşlatarak bir yarım ton kalınlaştır
    k = 0.94
    n = int(len(x) / k)
    x = np.interp(np.arange(n) * k, np.arange(len(x)), x)
    # Sıcaklık: alçak frekansları güçlendir
    low = lowpass(x, 2 * np.pi * 220 / sr)
    x = x + 0.6 * low
    # Yumuşak sıkıştırma (sesi tok ve yakın yapar)
    x = x / (np.max(np.abs(x)) + 1e-9)
    x = np.tanh(x * 1.6) / np.tanh(1.6)
    # Geniş, karanlık yankı (Schroeder)
    tail = np.concatenate([x, np.zeros(int(sr * 1.8))])
    wet = sum(comb(tail, int(sr * t), g) for t, g in ((0.0297, 0.82), (0.0371, 0.8), (0.0411, 0.79), (0.0437, 0.78)))
    wet = allpass(allpass(wet, int(sr * 0.005), 0.7), int(sr * 0.0017), 0.7)
    wet = lowpass(wet, 2 * np.pi * 2500 / sr)
    y = tail + 0.22 * wet / (np.max(np.abs(wet)) + 1e-9)
    # Baş ve sondaki sessizliği kırp, yumuşak bitiş
    env = np.abs(y) > 0.01
    idx = np.nonzero(env)[0]
    y = y[max(0, idx[0] - int(0.02 * sr)):min(len(y), idx[-1] + int(0.5 * sr))]
    fade = int(0.4 * sr)
    y[-fade:] *= np.linspace(1, 0, fade)
    y = y / np.max(np.abs(y)) * 0.93
    out = os.path.join(dst, name.replace(".wav", ".ogg"))
    sf.write(out, y.astype(np.float32), sr, format="OGG", subtype="VORBIS")
    print(name, sr, round(len(y) / sr, 2), "s")
