package com.apkuygulama.app

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.hypot

/**
 * Birinci şahıs görünümünde, eldivenli ellerin tuttuğu dürbünlü sürgülü tüfek.
 * 1600x900 sanal ekranın sağ alt köşesine çizilir; namlu ekranın ortasına doğru uzanır.
 * Tüfek bir eksen boyunca parçalardan oluşur: u = 0 en yakın (dipçik), u = 1 namlu ağzı.
 * Genişlikler uzaklaştıkça daralır (perspektif).
 */
class RifleArt {

    private val g = 1.45f
    private val p0x = 1640f
    private val p0y = 950f
    private val dx = 1020f - p0x
    private val dy = 590f - p0y
    private val len = hypot(dx, dy)
    // Eksene dik yön: parçaların genişliği bu yönde açılır (ışık bu yönden gelir)
    private val nx = -dy / len
    private val ny = dx / len

    private class Part(val path: Path, val paint: Paint)

    private val parts = ArrayList<Part>()
    private val after = ArrayList<Part>()

    private fun sc(u: Float) = g * (1f - 0.68f * u)
    /** u: eksen boyunca konum, off: ekranda yukarı kayma, w: eksene dik kayma */
    @Suppress("UNUSED_PARAMETER")
    private fun px(u: Float, off: Float, w: Float = 0f) = p0x + dx * u + nx * w
    private fun py(u: Float, off: Float, w: Float = 0f) = p0y + dy * u - off + ny * w

    /** Eksen boyunca u0..u1 arasında, genişliği w0'dan w1'e daralan dörtgen parça. */
    private fun band(u0: Float, u1: Float, w0: Float, w1: Float, off0: Float, off1: Float): Path {
        val a0 = w0 * sc(u0) / 2f
        val a1 = w1 * sc(u1) / 2f
        val o0 = off0 * sc(u0)
        val o1 = off1 * sc(u1)
        return Path().apply {
            moveTo(px(u0, o0, a0), py(u0, o0, a0))
            lineTo(px(u1, o1, a1), py(u1, o1, a1))
            lineTo(px(u1, o1, -a1), py(u1, o1, -a1))
            lineTo(px(u0, o0, -a0), py(u0, o0, -a0))
            close()
        }
    }

    /** Parçanın kesitine göre ışıklı (üst) ve gölgeli (alt) renk geçişi. */
    private fun shade(u: Float, w: Float, off: Float, colors: IntArray, pos: FloatArray? = null): Paint {
        val a = w * sc(u) / 2f
        val o = off * sc(u)
        return Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                px(u, o, -a), py(u, o, -a), px(u, o, a), py(u, o, a),
                colors, pos, Shader.TileMode.CLAMP
            )
        }
    }

    private fun ellipse(u: Float, off: Float, along: Float, across: Float): Path {
        val cx = px(u, off * sc(u))
        val cy = py(u, off * sc(u))
        val ang = Math.toDegrees(kotlin.math.atan2(dy.toDouble(), dx.toDouble())).toFloat()
        val p = Path()
        val k = sc(u) / 2f
        p.addOval(cx - along * k, cy - across * k, cx + along * k, cy + across * k, Path.Direction.CW)
        val m = android.graphics.Matrix()
        m.setRotate(ang, cx, cy)
        p.transform(m)
        return p
    }

    private fun add(list: ArrayList<Part>, path: Path, paint: Paint) = list.add(Part(path, paint))

    init {
        val polymer = intArrayOf(Color.rgb(18, 19, 18), Color.rgb(46, 49, 44), Color.rgb(78, 82, 74))
        val steel = intArrayOf(Color.rgb(14, 15, 17), Color.rgb(58, 62, 68), Color.rgb(130, 136, 144), Color.rgb(40, 43, 47))
        val steelPos = floatArrayOf(0f, 0.45f, 0.75f, 1f)
        val glove = intArrayOf(Color.rgb(30, 31, 26), Color.rgb(62, 65, 52), Color.rgb(92, 96, 78))
        val sleeve = intArrayOf(Color.rgb(38, 42, 32), Color.rgb(74, 80, 60), Color.rgb(98, 104, 80))

        // Sol kol ve el (ön kabzanın altında)
        val leftSleeve = Path().apply {
            moveTo(px(0.56f, -60f * sc(0.56f)), py(0.56f, -60f * sc(0.56f)))
            lineTo(px(0.66f, -55f * sc(0.66f)), py(0.66f, -55f * sc(0.66f)))
            lineTo(1235f, 920f)
            lineTo(1030f, 920f)
            close()
        }
        add(parts, leftSleeve, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(1030f, 900f, 1235f, 900f, sleeve, null, Shader.TileMode.CLAMP)
        })

        // Sağ kol (dipçiğin altından ekran köşesine)
        val rightSleeve = Path().apply {
            moveTo(px(0.06f, -120f), py(0.06f, -120f))
            lineTo(px(0.2f, -80f * sc(0.2f)), py(0.2f, -80f * sc(0.2f)))
            lineTo(1620f, 760f)
            lineTo(1620f, 920f)
            lineTo(1380f, 920f)
            close()
        }
        add(parts, rightSleeve, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(1380f, 920f, 1620f, 760f, sleeve, null, Shader.TileMode.CLAMP)
        })

        // Dipçik ve tabanca kabzası
        add(parts, band(0f, 0.3f, 175f, 120f, 0f, 0f), shade(0.15f, 150f, 0f, polymer))
        add(parts, band(0.12f, 0.24f, 70f, 60f, -95f, -75f), shade(0.18f, 70f, -85f, polymer))
        // Gövde (kilit mekanizması)
        add(parts, band(0.28f, 0.47f, 100f, 86f, 4f, 4f), shade(0.37f, 95f, 4f, steel, steelPos))
        // Ön kabza
        add(parts, band(0.45f, 0.76f, 86f, 70f, -4f, -4f), shade(0.6f, 80f, -4f, polymer))
        // Namlu ve namlu freni
        add(parts, band(0.74f, 0.98f, 30f, 26f, 6f, 6f), shade(0.86f, 28f, 6f, steel, steelPos))
        add(parts, band(0.95f, 1.0f, 44f, 44f, 6f, 6f), shade(0.97f, 44f, 6f, steel, steelPos))

        // Sürgü kolu (sağa doğru çıkan kol ve topuz)
        val boltArm = Path().apply {
            moveTo(px(0.37f, -30f), py(0.37f, -30f))
            lineTo(px(0.35f, -100f), py(0.35f, -100f))
            lineTo(px(0.33f, -100f), py(0.33f, -100f))
            lineTo(px(0.35f, -30f), py(0.35f, -30f))
            close()
        }
        add(parts, boltArm, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(70, 74, 80) })
        add(parts, ellipse(0.34f, -108f / sc(0.34f), 34f, 30f), Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                px(0.34f, -100f) - 6f, py(0.34f, -100f) - 6f, 22f,
                Color.rgb(150, 155, 162), Color.rgb(30, 32, 35), Shader.TileMode.CLAMP
            )
        })

        // Dürbün halkaları ve dürbün
        add(parts, band(0.29f, 0.33f, 26f, 26f, 60f, 60f), shade(0.31f, 26f, 60f, steel, steelPos))
        add(parts, band(0.49f, 0.53f, 24f, 24f, 55f, 55f), shade(0.51f, 24f, 55f, steel, steelPos))
        add(parts, band(0.16f, 0.62f, 50f, 46f, 92f, 86f), shade(0.4f, 48f, 90f, steel, steelPos))
        add(parts, band(0.1f, 0.2f, 70f, 54f, 92f, 92f), shade(0.15f, 66f, 92f, steel, steelPos))
        add(parts, band(0.58f, 0.7f, 54f, 84f, 86f, 86f), shade(0.64f, 76f, 86f, steel, steelPos))
        add(parts, band(0.36f, 0.41f, 34f, 34f, 130f, 130f), shade(0.38f, 34f, 130f, steel, steelPos))
        // Dürbün merceğinde yansıma
        add(parts, ellipse(0.7f, 86f, 16f, 50f * sc(0.7f)), Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(150, 120, 170, 200)
        })

        // Sağ el: kabzayı kavrayan eldiven, parmak boğumları
        add(after, ellipse(0.17f, -70f, 150f, 105f), shade(0.17f, 105f, -70f, glove))
        for (k in 0 until 4) {
            val u = 0.13f + k * 0.028f
            add(after, ellipse(u, -28f, 34f, 30f), shade(u, 30f, -28f, glove))
        }
        // İşaret parmağı tetiğin yanında
        add(after, band(0.22f, 0.27f, 26f, 22f, -50f, -40f), shade(0.245f, 24f, -45f, glove))

        // Sol el avucu ön kabzanın altında, parmakları üstüne sarılır
        add(after, ellipse(0.62f, -34f, 120f, 70f), shade(0.62f, 70f, -34f, glove))
        // Sol elin parmakları ön kabzanın üstüne sarılır
        for (k in 0 until 4) {
            val u = 0.57f + k * 0.022f
            add(after, ellipse(u, 26f, 22f, 26f), shade(u, 24f, 26f, glove))
        }
        add(after, ellipse(0.66f, -10f, 40f, 26f), shade(0.66f, 26f, -10f, glove))
    }

    fun draw(c: Canvas) {
        for (p in parts) c.drawPath(p.path, p.paint)
        for (p in after) c.drawPath(p.path, p.paint)
    }
}
