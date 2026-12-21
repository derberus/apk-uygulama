package com.apkuygulama.app

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Tüm sesler hazır dosya kullanılmadan, kodla sentezlenir (gürültü + filtre + yankı).
 * Açılışta WAV olarak önbelleğe yazılıp SoundPool'a yüklenir; böylece üst üste ve gecikmesiz çalınır.
 */
class Sounds(context: Context) {

    private val sr = 44100
    private val pool: SoundPool = SoundPool.Builder()
        .setMaxStreams(14)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val shotId: Int
    private val clickId: Int
    private val magDropId: Int
    private val sniperId: Int
    private val impactId: Int
    private val silencedId: Int
    private val smgId: Int
    private val rifleId: Int
    private val shotgunId: Int
    private val lmgId: Int
    // Gerçek kayıtlar (CC0): res/raw klasöründe
    private val magOutId: Int = pool.load(context, R.raw.mag_out, 1)
    private val magInId: Int = pool.load(context, R.raw.mag_in, 1)
    private val rackBackId: Int = pool.load(context, R.raw.rack_back, 1)
    private val slideForwardId: Int = pool.load(context, R.raw.slide_forward, 1)
    private val casingIds = intArrayOf(
        pool.load(context, R.raw.casing_1, 1),
        pool.load(context, R.raw.casing_2, 1),
        pool.load(context, R.raw.casing_3, 1),
        pool.load(context, R.raw.casing_4, 1),
        pool.load(context, R.raw.casing_5, 1)
    )

    init {
        val dir = context.cacheDir
        shotId = load(dir, "shot2.wav", synthGunshot())
        clickId = load(dir, "click.wav", synthDryClick())
        magDropId = load(dir, "mag_drop.wav", synthMagDrop())
        sniperId = load(dir, "sniper.wav", synthSniper())
        impactId = load(dir, "impact.wav", synthImpact())
        silencedId = load(dir, "silenced2.wav", synthSilenced())
        // Her silahın kendi sesi: çatlama / gövde / bas oranları ve yankı süresi farklı
        smgId = load(dir, "smg.wav", synthShot(31, 0.9f, 320f, 16f, 7f, 45.0, 160.0, 9.0, 1.0f, 0.8f, 0.55f, 0.6f, 2.2f))
        rifleId = load(dir, "rifle.wav", synthShot(41, 1.3f, 240f, 11f, 5f, 36.0, 140.0, 6.0, 1.0f, 1.0f, 0.8f, 1.0f, 2.6f))
        shotgunId = load(dir, "shotgun.wav", synthShot(51, 1.8f, 140f, 7f, 3.2f, 28.0, 110.0, 3.8, 0.7f, 1.0f, 1.2f, 1.5f, 2.8f))
        lmgId = load(dir, "lmg.wav", synthShot(61, 1.2f, 200f, 10f, 4.5f, 32.0, 130.0, 5.0, 1.0f, 1.0f, 0.95f, 1.2f, 2.7f))
    }

    fun shot() { pool.play(shotId, 1f, 1f, 3, 0, 0.9f + Random.nextFloat() * 0.08f) }
    fun click(volume: Float = 1f) { pool.play(clickId, volume, volume, 1, 0, 1f) }
    fun magOut() { pool.play(magOutId, 1f, 1f, 1, 0, 1f) }
    fun magIn() { pool.play(magInId, 1f, 1f, 1, 0, 1f) }
    fun rackBack() { pool.play(rackBackId, 1f, 1f, 1, 0, 1f) }
    fun slideForward() { pool.play(slideForwardId, 1f, 1f, 1, 0, 1f) }
    /** Kovanın yere düşüp sekmesi: beş gerçek kayıttan biri rastgele, hafif perde farkıyla. */
    fun casing(volume: Float) {
        val id = casingIds[Random.nextInt(casingIds.size)]
        pool.play(id, volume, volume, 0, 0, 0.92f + Random.nextFloat() * 0.16f)
    }
    fun magDrop(volume: Float) {
        pool.play(magDropId, volume, volume, 0, 0, 0.9f + Random.nextFloat() * 0.2f)
    }

    fun sniperShot() { pool.play(sniperId, 1f, 1f, 3, 0, 0.95f + Random.nextFloat() * 0.06f) }
    fun impact() { pool.play(impactId, 1f, 1f, 2, 0, 1f) }
    /** Düşmanın uzaktan ateşi: sesin gücü mesafeyle azalır. */
    fun enemyShot(volume: Float) {
        pool.play(rifleId, volume, volume, 2, 0, 0.82f + Random.nextFloat() * 0.1f)
    }
    /** Merminin yakından geçişi / yanında beton kırılması. */
    fun nearMiss(volume: Float) { pool.play(impactId, volume, volume, 2, 0, 1.6f + Random.nextFloat() * 0.3f) }
    fun silencedShot() { pool.play(silencedId, 1f, 1f, 3, 0, 0.95f + Random.nextFloat() * 0.1f) }

    /** Uzun silahların atış sesi (0 makineli, 1 piyade tüfeği, 2 pompalı, 3 ağır makineli). */
    fun gunShot(kind: Int) {
        val id = when (kind) {
            0 -> smgId
            1 -> rifleId
            2 -> shotgunId
            else -> lmgId
        }
        pool.play(id, 1f, 1f, 3, 0, 0.94f + Random.nextFloat() * 0.1f)
    }

    /** Mekanik sesler perdesi değiştirilerek farklı silahlarda da kullanılır. */
    fun rackBack(rate: Float) { pool.play(rackBackId, 1f, 1f, 1, 0, rate) }
    fun slideForward(rate: Float) { pool.play(slideForwardId, 1f, 1f, 1, 0, rate) }
    fun magIn(rate: Float) { pool.play(magInId, 1f, 1f, 1, 0, rate) }
    fun magOut(rate: Float) { pool.play(magOutId, 1f, 1f, 1, 0, rate) }
    fun casing(volume: Float, rate: Float) {
        val id = casingIds[Random.nextInt(casingIds.size)]
        pool.play(id, volume, volume, 0, 0, rate * (0.92f + Random.nextFloat() * 0.16f))
    }

    fun release() = pool.release()

    // ---------- Sentez ----------

    /**
     * Kalın ve güçlü silah sesi; dört katman ayrı ayrı üretilip karıştırılır:
     * keskin çatlama, orta frekanslı "havlama", alçak gövde gürlemesi ve göğüste hissedilen bas darbe.
     * Ardından doyurma (distorsiyon) ve kapalı atış poligonu yankısı eklenir.
     */
    private fun synthGunshot(): FloatArray {
        val n = (sr * 1.7f).toInt()
        val rnd = Random(11)
        val crack = FloatArray(n)
        val bark = FloatArray(n)
        val body = FloatArray(n)
        val boom = FloatArray(n)

        var bpHi = 0f
        var bpLo = 0f
        var lp1 = 0f
        var lp2 = 0f
        var phase = 0.0
        for (i in 0 until n) {
            val t = i.toFloat() / sr
            val noise = rnd.nextFloat() * 2f - 1f

            crack[i] = noise * exp(-t * 260f)

            bpHi += (noise - bpHi) * 0.2f
            bpLo += (bpHi - bpLo) * 0.03f
            bark[i] = (bpHi - bpLo) * exp(-t * 10f)

            val k = 0.012f + 0.15f * exp(-t * 14f)
            lp1 += (noise - lp1) * k
            lp2 += (lp1 - lp2) * k
            body[i] = lp2 * exp(-t * 4.2f)

            val f = 30.0 + 120.0 * exp(-t * 16.0)
            phase += 2 * PI * f / sr
            boom[i] = (sin(phase) * exp(-t * 5.0)).toFloat()
        }
        peak(crack); peak(bark); peak(body); peak(boom)

        val dry = FloatArray(n)
        for (i in 0 until n) {
            val t = i.toFloat() / sr
            val attack = min(1f, t / 0.0004f)
            val mix = crack[i] * 0.75f + bark[i] * 1.0f + body[i] * 0.9f + boom[i] * 1.2f
            dry[i] = tanh(mix * attack * 2.4f)
        }

        // Kapalı atış poligonu: Schroeder yankısı + erken yansımalar
        val wet = FloatArray(n)
        val combs = floatArrayOf(0.0297f, 0.0371f, 0.0411f, 0.0437f)
        for (d in combs) {
            val c = comb(dry, (d * sr).toInt(), 0.8f, 0.35f)
            for (i in 0 until n) wet[i] += c[i] * 0.25f
        }
        val ap = allpass(allpass(wet, (0.005f * sr).toInt(), 0.7f), (0.0017f * sr).toInt(), 0.7f)
        val out = FloatArray(n)
        val taps = arrayOf(0.019f to 0.45f, 0.043f to 0.32f, 0.071f to 0.22f)
        for (i in 0 until n) out[i] = dry[i] + ap[i] * 0.5f
        for ((delay, gain) in taps) {
            val off = (delay * sr).toInt()
            for (i in off until n) out[i] += dry[i - off] * gain
        }
        // Sonunda yumuşak kesilme
        val fade = (0.25f * sr).toInt()
        for (j in 0 until fade) out[n - 1 - j] *= j.toFloat() / fade
        return normalize(out, 2.6f)
    }

    /**
     * Keskin nişancı tüfeği: tabancadan daha uzun ve kalın patlama;
     * açık havada uzaktaki binalardan geri dönen, boğuklaşmış yankılar.
     */
    private fun synthSniper(): FloatArray {
        val n = (sr * 2.8f).toInt()
        val rnd = Random(21)
        val crack = FloatArray(n)
        val bark = FloatArray(n)
        val body = FloatArray(n)
        val boom = FloatArray(n)
        var bpHi = 0f
        var bpLo = 0f
        var lp1 = 0f
        var lp2 = 0f
        var phase = 0.0
        for (i in 0 until n) {
            val t = i.toFloat() / sr
            val noise = rnd.nextFloat() * 2f - 1f
            crack[i] = noise * exp(-t * 200f)
            bpHi += (noise - bpHi) * 0.15f
            bpLo += (bpHi - bpLo) * 0.02f
            bark[i] = (bpHi - bpLo) * exp(-t * 7f)
            val k = 0.008f + 0.12f * exp(-t * 10f)
            lp1 += (noise - lp1) * k
            lp2 += (lp1 - lp2) * k
            body[i] = lp2 * exp(-t * 3f)
            val f = 26.0 + 100.0 * exp(-t * 12.0)
            phase += 2 * PI * f / sr
            boom[i] = (sin(phase) * exp(-t * 3.5)).toFloat()
        }
        peak(crack); peak(bark); peak(body); peak(boom)
        val dry = FloatArray(n)
        for (i in 0 until n) {
            val t = i.toFloat() / sr
            val attack = min(1f, t / 0.0003f)
            dry[i] = tanh((crack[i] * 0.9f + bark[i] + body[i] + boom[i] * 1.3f) * attack * 2.6f)
        }
        // Yankılar uzaktan geldiği için tizleri kaybolmuş olur
        val dark = FloatArray(n)
        var lp = 0f
        for (i in 0 until n) { lp += (dry[i] - lp) * 0.08f; dark[i] = lp }
        peak(dark)
        val out = dry.copyOf()
        val echoes = arrayOf(0.29f to 0.42f, 0.47f to 0.3f, 0.74f to 0.22f, 1.05f to 0.15f, 1.45f to 0.09f)
        for ((delay, gain) in echoes) {
            val off = (delay * sr).toInt()
            for (i in off until n) out[i] += dark[i - off] * gain
        }
        val fade = (0.4f * sr).toInt()
        for (j in 0 until fade) out[n - 1 - j] *= j.toFloat() / fade
        return normalize(out, 2.4f)
    }

    /**
     * Genel atış sesi: çatlama, havlama, gövde ve bas darbe katmanları; ardından kısa poligon yankısı.
     * dur: saniye, crackD/barkD/bodyD: sönme hızları, f0/f1: bas darbenin başlangıç/bitiş frekansı,
     * boomD: bas sönmesi, wCrack/wBark/wBody/wBoom: karışım ağırlıkları, drive: doyurma.
     */
    private fun synthShot(
        seed: Int, dur: Float, crackD: Float, barkD: Float, bodyD: Float,
        f1: Double, f0: Double, boomD: Double,
        wCrack: Float, wBark: Float, wBody: Float, wBoom: Float, drive: Float
    ): FloatArray {
        val n = (sr * dur).toInt()
        val rnd = Random(seed)
        val crack = FloatArray(n)
        val bark = FloatArray(n)
        val body = FloatArray(n)
        val boom = FloatArray(n)
        var bpHi = 0f
        var bpLo = 0f
        var lp1 = 0f
        var lp2 = 0f
        var phase = 0.0
        for (i in 0 until n) {
            val t = i.toFloat() / sr
            val noise = rnd.nextFloat() * 2f - 1f
            crack[i] = noise * exp(-t * crackD)
            bpHi += (noise - bpHi) * 0.2f
            bpLo += (bpHi - bpLo) * 0.03f
            bark[i] = (bpHi - bpLo) * exp(-t * barkD)
            val k = 0.012f + 0.15f * exp(-t * 14f)
            lp1 += (noise - lp1) * k
            lp2 += (lp1 - lp2) * k
            body[i] = lp2 * exp(-t * bodyD)
            val f = f1 + (f0 - f1) * exp(-t * 16.0)
            phase += 2 * PI * f / sr
            boom[i] = (sin(phase) * exp(-t * boomD)).toFloat()
        }
        peak(crack); peak(bark); peak(body); peak(boom)
        val dry = FloatArray(n)
        for (i in 0 until n) {
            val t = i.toFloat() / sr
            val attack = min(1f, t / 0.0004f)
            dry[i] = tanh((crack[i] * wCrack + bark[i] * wBark + body[i] * wBody + boom[i] * wBoom) * attack * drive)
        }
        val out = dry.copyOf()
        val taps = arrayOf(0.021f to 0.4f, 0.047f to 0.28f, 0.083f to 0.18f, 0.13f to 0.1f)
        var lp = 0f
        val dark = FloatArray(n)
        for (i in 0 until n) { lp += (dry[i] - lp) * 0.25f; dark[i] = lp }
        for ((delay, gain) in taps) {
            val off = (delay * sr).toInt()
            for (i in off until n) out[i] += dark[i - off] * gain
        }
        val fade = (0.2f * sr).toInt()
        for (j in 0 until fade) out[n - 1 - j] *= j.toFloat() / fade
        return normalize(out, 2.4f)
    }

    /**
     * Susturuculu tüfek: gerçekte de sessiz değildir. Merminin ses hızını aşmasından gelen keskin
     * bir çatlama, susturucudan çıkan tok bir "tak" ve hemen ardından mekanizmanın metalik sesi.
     */
    private fun synthSilenced(): FloatArray {
        val shot = synthShot(71, 0.7f, 520f, 34f, 16f, 70.0, 210.0, 22.0, 1.0f, 0.45f, 0.75f, 0.55f, 2.0f)
        val rnd = Random(77)
        for (i in shot.indices) shot[i] *= 0.8f
        hit(shot, 0.035f, floatArrayOf(1700f, 2900f, 4300f), 90f, 0.6f, 0.35f, rnd)
        hit(shot, 0.07f, floatArrayOf(1200f, 2300f), 110f, 0.5f, 0.2f, rnd)
        return normalize(shot, 1.4f)
    }

    /** Uzaktaki hedefe isabet: boğuk bir "tok" ses. */
    private fun synthImpact(): FloatArray {
        val out = FloatArray((sr * 0.3f).toInt())
        val rnd = Random(8)
        hit(out, 0f, floatArrayOf(85f, 140f), 22f, 0f, 1f, rnd)
        var lp = 0f
        for (i in out.indices) {
            val t = i.toFloat() / sr
            lp += ((rnd.nextFloat() * 2f - 1f) - lp) * 0.1f
            out[i] += lp * exp(-t * 40f) * 2.5f
        }
        return normalize(out, 1.5f)
    }

    private fun synthDryClick(): FloatArray {
        val out = FloatArray((sr * 0.08f).toInt())
        hit(out, 0f, floatArrayOf(3100f, 4700f, 6900f), 220f, 0.8f, 1f, Random(1))
        return normalize(out, 1f)
    }

    private fun synthMagDrop(): FloatArray {
        val out = FloatArray((sr * 0.35f).toInt())
        val rnd = Random(7)
        hit(out, 0f, floatArrayOf(120f, 260f), 25f, 0f, 0.8f, rnd)
        hit(out, 0f, floatArrayOf(700f, 1300f, 2100f, 3300f), 40f, 0.6f, 0.8f, rnd)
        hit(out, 0.05f, floatArrayOf(900f, 1800f), 60f, 0.4f, 0.4f, rnd)
        return normalize(out, 1.3f)
    }

    // ---------- Yardımcılar ----------

    private fun comb(input: FloatArray, delay: Int, feedback: Float, damp: Float): FloatArray {
        val out = FloatArray(input.size)
        val buf = FloatArray(delay)
        var idx = 0
        var filt = 0f
        for (i in input.indices) {
            val y = buf[idx]
            filt = y * (1f - damp) + filt * damp
            buf[idx] = input[i] + filt * feedback
            idx = (idx + 1) % delay
            out[i] = y
        }
        return out
    }

    private fun allpass(input: FloatArray, delay: Int, g: Float): FloatArray {
        val out = FloatArray(input.size)
        val buf = FloatArray(delay)
        var idx = 0
        for (i in input.indices) {
            val b = buf[idx]
            out[i] = -input[i] + b
            buf[idx] = input[i] + b * g
            idx = (idx + 1) % delay
        }
        return out
    }

    /** Metal parçaların çarpması: sönümlenen sinüsler + kısa gürültü. */
    private fun hit(
        out: FloatArray, start: Float, freqs: FloatArray,
        decay: Float, noiseAmt: Float, amp: Float, rnd: Random
    ) {
        val s0 = (start * sr).toInt()
        val twoPi = (2 * PI).toFloat()
        for (i in s0 until out.size) {
            val t = (i - s0).toFloat() / sr
            val env = exp(-t * decay)
            if (env < 0.0005f) break
            var v = 0f
            for (f in freqs) v += sin(twoPi * f * t)
            v /= freqs.size
            v += (rnd.nextFloat() * 2f - 1f) * noiseAmt * exp(-t * decay * 3f)
            out[i] += v * env * amp
        }
    }

    /** Sürtünme / kayma sesi: filtrelenmiş gürültü. */
    private fun swish(out: FloatArray, start: Float, dur: Float, amp: Float, rnd: Random) {
        val s0 = (start * sr).toInt()
        val n = (dur * sr).toInt()
        var lp = 0f
        var prev = 0f
        for (j in 0 until n) {
            val i = s0 + j
            if (i >= out.size) break
            val noise = rnd.nextFloat() * 2f - 1f
            lp += (noise - lp) * 0.35f
            val band = lp - prev
            prev = lp
            val env = sin(PI.toFloat() * j / n)
            out[i] += band * env * amp * 3f
        }
    }

    private fun peak(a: FloatArray) {
        var m = 0f
        for (v in a) m = max(m, abs(v))
        if (m > 0f) for (i in a.indices) a[i] /= m
    }

    private fun normalize(a: FloatArray, drive: Float): FloatArray {
        peak(a)
        val d = tanh(drive)
        for (i in a.indices) a[i] = tanh(a[i] * drive) / d * 0.98f
        return a
    }

    private fun load(dir: File, name: String, data: FloatArray): Int {
        val file = File(dir, name)
        writeWav(file, data)
        return pool.load(file.absolutePath, 1)
    }

    private fun writeWav(file: File, data: FloatArray) {
        val bytes = data.size * 2
        val bb = ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()); bb.putInt(36 + bytes); bb.put("WAVE".toByteArray())
        bb.put("fmt ".toByteArray()); bb.putInt(16); bb.putShort(1); bb.putShort(1)
        bb.putInt(sr); bb.putInt(sr * 2); bb.putShort(2); bb.putShort(16)
        bb.put("data".toByteArray()); bb.putInt(bytes)
        for (v in data) bb.putShort((v.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
        file.writeBytes(bb.array())
    }
}
