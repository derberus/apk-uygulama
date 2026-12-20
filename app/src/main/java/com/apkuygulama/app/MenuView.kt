package com.apkuygulama.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import kotlin.math.min

/**
 * Açılış menüsü: atış poligonu (silahlar) ya da keskin nişancı modu seçilir.
 * Poligon sayfasında beş silah vardır: tabanca, hafif makineli, piyade tüfeği, pompalı, ağır makineli.
 */
@SuppressLint("ViewConstructor")
class MenuView(
    context: Context,
    startPage: Int,
    private val onWeapon: (Int) -> Unit,
    private val onSniper: () -> Unit
) : View(context) {

    /** 0 ana sayfa, 1 silah seçimi */
    var page = startPage
        private set
    private val weaponCards = Array(5) { i ->
        val col = i % 3
        val row = i / 3
        val x = if (row == 0) 120f + col * 470f else 355f + col * 470f
        val y = 210f + row * 330f
        RectF(x, y, x + 420f, y + 290f)
    }
    private val backBtn = RectF(20f, 20f, 180f, 90f)
    private val weaponNames = arrayOf("TABANCA", "HAFİF MAKİNELİ", "PİYADE TÜFEĞİ", "POMPALI", "AĞIR MAKİNELİ")
    private val weaponSub = arrayOf("NX-9 • 9×19", "HM-9 • seri atış", "OT-556 • 5.56", "PM-12 • 12 kalibre", "AM-7 • 100'lük kutu")

    /** Geri tuşu: silah sayfasındaysa ana sayfaya döner. */
    fun back(): Boolean {
        if (page == 1) {
            page = 0
            invalidate()
            return true
        }
        return false
    }

    private val vw = 1600f
    private val vh = 900f
    private var scale = 1f
    private var offX = 0f
    private var offY = 0f

    private val pistolCard = RectF(200f, 250f, 760f, 720f)
    private val sniperCard = RectF(840f, 250f, 1400f, 720f)
    private var pressed: RectF? = null

    private val bg = Paint()
    private val card = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(215, 28, 31, 36) }
    private val cardPressed = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(235, 60, 66, 74) }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 3f
    }
    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 76f; textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); letterSpacing = 0.08f
    }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 52f; textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(190, 195, 200); textSize = 30f; textAlign = Paint.Align.CENTER
    }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(200, 205, 212) }
    private val iconStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(200, 205, 212); style = Paint.Style.STROKE; strokeWidth = 8f
    }
    private val red = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(220, 50, 40) }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        scale = min(w / vw, h / vh)
        offX = (w - vw * scale) / 2f
        offY = (h - vh * scale) / 2f
        bg.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            Color.rgb(40, 46, 56), Color.rgb(12, 13, 16), Shader.TileMode.CLAMP
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = (e.x - offX) / scale
        val y = (e.y - offY) / scale
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressed = if (page == 0) {
                    when {
                        pistolCard.contains(x, y) -> pistolCard
                        sniperCard.contains(x, y) -> sniperCard
                        else -> null
                    }
                } else {
                    weaponCards.firstOrNull { it.contains(x, y) } ?: if (backBtn.contains(x, y)) backBtn else null
                }
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val p = pressed
                pressed = null
                invalidate()
                if (p != null && p.contains(x, y)) {
                    when {
                        p === pistolCard -> page = 1
                        p === sniperCard -> onSniper()
                        p === backBtn -> page = 0
                        else -> onWeapon(weaponCards.indexOf(p))
                    }
                    invalidate()
                }
            }
            MotionEvent.ACTION_CANCEL -> { pressed = null; invalidate() }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bg)
        canvas.save()
        canvas.translate(offX, offY)
        canvas.scale(scale, scale)

        if (page == 1) {
            drawWeapons(canvas)
            canvas.restore()
            return
        }
        canvas.drawText("ATIŞ OYUNLARI", vw / 2f, 160f, title)

        drawCard(canvas, pistolCard)
        // Tabanca simgesi
        canvas.drawRoundRect(330f, 330f, 630f, 380f, 8f, 8f, icon)
        canvas.drawRoundRect(360f, 375f, 420f, 500f, 10f, 10f, icon)
        canvas.drawRoundRect(420f, 380f, 470f, 430f, 20f, 20f, iconStroke)
        canvas.drawText("SİLAHLAR", pistolCard.centerX(), 600f, big)
        canvas.drawText("Tabanca, makineli, pompalı...", pistolCard.centerX(), 650f, small)

        drawCard(canvas, sniperCard)
        // Dürbün simgesi
        val cx = sniperCard.centerX()
        canvas.drawCircle(cx, 420f, 90f, iconStroke)
        canvas.drawLine(cx - 90f, 420f, cx + 90f, 420f, iconStroke)
        canvas.drawLine(cx, 330f, cx, 510f, iconStroke)
        canvas.drawCircle(cx, 420f, 9f, red)
        canvas.drawText("KESKİN NİŞANCI", cx, 600f, big)
        val prefs = context.getSharedPreferences(SniperView.PREFS, Context.MODE_PRIVATE)
        val level = prefs.getInt(SniperView.KEY_LEVEL, 1)
        val gold = prefs.getInt(SniperView.KEY_GOLD, 0)
        canvas.drawText("Görev ${level.coerceAtMost(SniperView.MISSIONS)}   •   $gold $", cx, 650f, small)

        canvas.restore()
    }

    private fun drawWeapons(c: Canvas) {
        c.drawText("SİLAH SEÇ", vw / 2f, 150f, title)
        drawCard(c, backBtn)
        small.color = Color.WHITE
        c.drawText("GERİ", backBtn.centerX(), backBtn.centerY() + 11f, small)
        small.color = Color.rgb(190, 195, 200)
        for (i in 0 until 5) {
            val r = weaponCards[i]
            drawCard(c, r)
            c.save()
            c.translate(r.centerX(), r.top + 110f)
            drawSilhouette(c, i)
            c.restore()
            big.textSize = 40f
            c.drawText(weaponNames[i], r.centerX(), r.bottom - 70f, big)
            big.textSize = 52f
            c.drawText(weaponSub[i], r.centerX(), r.bottom - 28f, small)
        }
    }

    /** Kartlardaki basit silah siluetleri (merkez 0,0; namlu sağa). */
    private fun drawSilhouette(c: Canvas, i: Int) {
        when (i) {
            0 -> {
                c.drawRoundRect(-110f, -40f, 110f, -5f, 6f, 6f, icon)
                c.drawRoundRect(-90f, -10f, -45f, 70f, 8f, 8f, icon)
            }
            1 -> {
                c.drawRoundRect(-80f, -40f, 90f, 0f, 10f, 10f, icon)
                c.drawRect(90f, -28f, 150f, -14f, icon)
                c.drawLine(-80f, -30f, -150f, -30f, iconStroke)
                c.drawLine(-80f, -8f, -145f, -5f, iconStroke)
                c.drawRoundRect(-40f, -5f, -10f, 60f, 6f, 6f, icon)
                c.drawRoundRect(20f, -5f, 48f, 75f, 6f, 6f, icon)
            }
            2 -> {
                c.drawRoundRect(-185f, -35f, -60f, 25f, 10f, 10f, icon)
                c.drawRoundRect(-60f, -45f, 70f, 0f, 6f, 6f, icon)
                c.drawRect(70f, -38f, 190f, -18f, icon)
                c.drawRoundRect(-20f, 0f, 5f, 60f, 6f, 6f, icon)
                c.drawRoundRect(25f, 0f, 60f, 80f, 8f, 8f, icon)
            }
            3 -> {
                c.drawRoundRect(-190f, -30f, -70f, 25f, 10f, 10f, icon)
                c.drawRoundRect(-75f, -40f, 10f, 5f, 8f, 8f, icon)
                c.drawRect(10f, -32f, 195f, -18f, icon)
                c.drawRoundRect(20f, -18f, 120f, 0f, 6f, 6f, icon)
            }
            else -> {
                c.drawRoundRect(-190f, -30f, -80f, 25f, 10f, 10f, icon)
                c.drawRoundRect(-85f, -50f, 40f, 10f, 8f, 8f, icon)
                c.drawRoundRect(40f, -40f, 110f, -5f, 6f, 6f, icon)
                c.drawRect(110f, -30f, 200f, -16f, icon)
                c.drawRoundRect(-30f, 10f, 30f, 75f, 6f, 6f, icon)
                c.drawLine(110f, -10f, 180f, 40f, iconStroke)
            }
        }
    }

    private fun drawCard(c: Canvas, r: RectF) {
        c.drawRoundRect(r, 28f, 28f, if (pressed === r) cardPressed else card)
        c.drawRoundRect(r, 28f, 28f, stroke)
    }
}
