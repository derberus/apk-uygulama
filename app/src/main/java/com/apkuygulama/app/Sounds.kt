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
        .setMaxStreams(12)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val shotId: Int
    private val clickId: Int
    private val magOutId: Int
    private val magInId: Int
    private val slideId: Int
    private val tinkId: Int

    init {
        val dir = context.cacheDir
        shotId = load(dir, "shot.wav", gunshot())
        clickId = load(dir, "click.wav", dryClick())
        magOutId = load(dir, "mag_out.wav", synthMagOut())
        magInId = load(dir, "mag_in.wav", synthMagIn())
        slideId = load(dir, "slide.wav", slideRelease())
        tinkId = load(dir, "tink.wav", shellTink())
    }

    fun shot() { pool.play(shotId, 1f, 1f, 2, 0, 0.94f + Random.nextFloat() * 0.12f) }
    fun click(volume: Float = 1f) { pool.play(clickId, volume, volume, 1, 0, 1f) }
    fun magOut() { pool.play(magOutId, 1f, 1f, 1, 0, 1f) }
    fun magIn() { pool.play(magInId, 1f, 1f, 1, 0, 1f) }
    fun slide() { pool.play(slideId, 1f, 1f, 1, 0, 1f) }
    fun tink(volume: Float) {
        pool.play(tinkId, volume, volume, 0, 0, 0.85f + Random.nextFloat() * 0.3f)
    }

    fun release() = pool.release()

    // ---------- Sentez ----------

    private fun gunshot(): FloatArray {
        val n = sr
        val dry = FloatArray(n)
        val rnd = Random(7)
        var lp1 = 0f
        var lp2 = 0f
        var phase = 0.0
        for (i in 0 until n) {
            val t = i.toFloat() / sr
            val noise = rnd.nextFloat() * 2f - 1f
            // Başta parlak, sonra boğuklaşan patlama gürültüsü
            val k = 0.04f + 0.6f * exp(-t * 30f)
            lp1 += (noise - lp1) * k
            lp2 += (lp1 - lp2) * k
            val body = lp2 * exp(-t * 8f) * 3f
            // Namlu çıkışındaki keskin çatlama
            val crack = noise * exp(-t * 300f)
            // Göğüste hissedilen alçak "güm"
            val f = 40.0 + 170.0 * exp(-t * 30.0)
            phase += 2 * PI * f / sr
            val thump = (sin(phase) * exp(-t * 12.0)).toFloat() * 1.1f
            val attack = min(1f, t / 0.0006f)
            dry[i] = (body + crack + thump) * attack
        }
        // Atış poligonu duvarlarından yansıyan yankılar
        val out = dry.copyOf()
        val taps = arrayOf(
            0.037f to 0.35f, 0.061f to 0.30f, 0.097f to 0.24f,
            0.149f to 0.17f, 0.211f to 0.12f, 0.293f to 0.08f
        )
        for ((delay, gain) in taps) {
            val off = (delay * sr).toInt()
            for (i in off until n) out[i] += dry[i - off] * gain
        }
        return normalize(out, 1.8f)
    }

    private fun dryClick(): FloatArray {
        val out = FloatArray((sr * 0.08f).toInt())
        hit(out, 0f, floatArrayOf(3100f, 4700f, 6900f), 220f, 0.8f, 1f, Random(1))
        return normalize(out, 1f)
    }

    private fun synthMagOut(): FloatArray {
        val out = FloatArray((sr * 0.4f).toInt())
        val rnd = Random(2)
        hit(out, 0f, floatArrayOf(1800f, 2900f, 4400f), 90f, 0.6f, 1f, rnd)
        swish(out, 0.03f, 0.16f, 0.25f, rnd)
        hit(out, 0.22f, floatArrayOf(700f, 1300f, 2100f), 60f, 0.4f, 0.45f, rnd)
        return normalize(out, 1.2f)
    }

    private fun synthMagIn(): FloatArray {
        val out = FloatArray((sr * 0.3f).toInt())
        val rnd = Random(3)
        swish(out, 0f, 0.06f, 0.2f, rnd)
        hit(out, 0.06f, floatArrayOf(1300f, 2200f, 3500f), 70f, 0.7f, 1f, rnd)
        hit(out, 0.06f, floatArrayOf(140f), 30f, 0f, 0.6f, rnd)
        hit(out, 0.11f, floatArrayOf(1700f, 2800f), 90f, 0.5f, 0.6f, rnd)
        return normalize(out, 1.3f)
    }

    private fun slideRelease(): FloatArray {
        val out = FloatArray((sr * 0.3f).toInt())
        val rnd = Random(4)
        swish(out, 0f, 0.07f, 0.35f, rnd)
        hit(out, 0.07f, floatArrayOf(1100f, 1900f, 3000f, 4200f), 55f, 0.9f, 1f, rnd)
        hit(out, 0.07f, floatArrayOf(160f), 35f, 0f, 0.5f, rnd)
        return normalize(out, 1.4f)
    }

    private fun shellTink(): FloatArray {
        val out = FloatArray((sr * 0.5f).toInt())
        val rnd = Random(5)
        hit(out, 0f, floatArrayOf(3900f, 5650f, 7400f, 9100f), 18f, 0.15f, 1f, rnd)
        hit(out, 0.012f, floatArrayOf(4300f, 6200f), 30f, 0.1f, 0.3f, rnd)
        return normalize(out, 1f)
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

    private fun normalize(a: FloatArray, drive: Float): FloatArray {
        var m = 0f
        for (v in a) m = max(m, abs(v))
        if (m > 0f) {
            val d = tanh(drive)
            for (i in a.indices) a[i] = tanh(a[i] / m * drive) / d * 0.97f
        }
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
