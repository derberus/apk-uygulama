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

/** Açılış menüsü: tabanca ya da keskin nişancı modu seçilir. */
@SuppressLint("ViewConstructor")
class MenuView(
    context: Context,
    private val onPistol: () -> Unit,
    private val onSniper: () -> Unit
) : View(context) {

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
                pressed = when {
                    pistolCard.contains(x, y) -> pistolCard
                    sniperCard.contains(x, y) -> sniperCard
                    else -> null
                }
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val p = pressed
                pressed = null
                invalidate()
                if (p != null && p.contains(x, y)) {
                    if (p === pistolCard) onPistol() else onSniper()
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

        canvas.drawText("ATIŞ OYUNLARI", vw / 2f, 160f, title)

        drawCard(canvas, pistolCard)
        // Tabanca simgesi
        canvas.drawRoundRect(330f, 330f, 630f, 380f, 8f, 8f, icon)
        canvas.drawRoundRect(360f, 375f, 420f, 500f, 10f, 10f, icon)
        canvas.drawRoundRect(420f, 380f, 470f, 430f, 20f, 20f, iconStroke)
        canvas.drawText("TABANCA", pistolCard.centerX(), 600f, big)
        canvas.drawText("Sürgü çek, şarjör tak, ateş et", pistolCard.centerX(), 650f, small)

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
        canvas.drawText("Görev $level   •   Altın $gold", cx, 650f, small)

        canvas.restore()
    }

    private fun drawCard(c: Canvas, r: RectF) {
        c.drawRoundRect(r, 28f, 28f, if (pressed === r) cardPressed else card)
        c.drawRoundRect(r, 28f, 28f, stroke)
    }
}
