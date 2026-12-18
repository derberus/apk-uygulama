package com.apkuygulama.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Tabanca simülatörü. Her şey 1600x900'lük sanal bir alana çizilir ve ekrana sığacak şekilde ölçeklenir.
 * Tabanca kendi yerel koordinatlarında çizilir (namlu sağa bakar), geri tepme için döndürülür.
 *
 * Elle kullanım:
 *  - Sürgüyü tutup geri çekip bırakmak namluya fişek sürer (namluda fişek varsa dışarı atılır).
 *  - Şarjörü dibinden tutup aşağı çekmek çıkarır; yerdeki şarjörü kabzanın altına itmek takar.
 */
@SuppressLint("ViewConstructor")
class GameView(
    context: Context,
    private val sounds: Sounds,
    private val onMenu: () -> Unit
) : View(context) {

    companion object {
        const val VW = 1600f
        const val VH = 900f
        const val MAG_SIZE = 15
        const val FLOOR_Y = 860f
        // Tabanca 0.78 ölçekte, ekranın üst kısmında: altında şarjörün düşeceği boşluk kalır
        const val GS = 0.78f
        const val GUN_X = 200f
        const val GUN_Y = -147f
        const val PIVOT_X = GUN_X + 500f * GS
        const val PIVOT_Y = GUN_Y + 640f * GS
        const val MUZZLE_X = 1170f
        const val MUZZLE_Y = 358f
        const val SLIDE_TRAVEL = 115f
        // Şarjörün kabza içinde kaydığı yön (kabzanın eğimi)
        const val AX = -0.12f
        const val AY = 0.993f
        // Yedek şarjörün yerde durduğu nokta (takılı konuma göre fark)
        const val TRAY_FX = 960f
        const val REST_FY = (FLOOR_Y - GUN_Y) / GS - 834f
        const val MAG_OUT_LIMIT = 300f

        // Sürgü durumları
        const val SLIDE_IDLE = 0
        const val SLIDE_RECOIL = 1
        const val SLIDE_RETURN = 2
        const val SLIDE_LOCKED = 3
        const val SLIDE_HAND = 4

        const val GRAB_NONE = 0
        const val GRAB_SLIDE = 1
        const val GRAB_MAG = 2
    }

    private class Shell(
        var x: Float, var y: Float, var vx: Float, var vy: Float,
        var rot: Float, var vr: Float, val live: Boolean
    ) {
        var life = 0f
        var bounces = 0
    }

    private class Smoke(var x: Float, var y: Float, var vx: Float, var vy: Float, var r: Float) {
        var life = 0f
        val maxLife = 0.9f + Random.nextFloat() * 0.7f
    }

    /** Tabancaya takılı olmayan şarjör. fx/fy: takılı konumuna göre uzaklık (tabancanın yerel ölçüsünde). */
    private class FreeMag(var fx: Float, var fy: Float, var rounds: Int) {
        var vx = 0f
        var vy = 0f
        var held = false
        var guided = false      // kabzanın içinde, eksen boyunca kayıyor
        var latched = false     // tabancadan yeni çekildi, henüz yuvadan kurtulmadı
        var maxAlong = 0f
        var restTime = 0f
        var appear = 1f
        fun along() = fx * AX + fy * AY
    }

    // ---------- Silahın mekanik durumu ----------
    private var magInserted = true
    private var magRounds = MAG_SIZE
    private var chambered = false
    private var lockAfterCycle = false

    private var autoMode = false
    private var triggerHeld = false
    private var triggerPointerId = -1
    private var fireCooldown = 0f
    private var triggerPull = 0f

    private var slidePos = 0f
    private var slidePhase = SLIDE_IDLE

    // Geri tepme yayları (açı derece cinsinden, eksi = namlu yukarı)
    private var angle = 0f
    private var angleVel = 0f
    private var shift = 0f
    private var shiftVel = 0f

    private var flashTime = 0f
    private var flashSeed = 0
    private var shake = 0f
    private var elapsed = 0f

    // ---------- Elle tutma ----------
    private var grabType = GRAB_NONE
    private var grabPointer = -1
    private var grabStartLocalX = 0f
    private var grabStartSlide = 0f
    private var slideWasLocked = false
    private var racked = false
    private var heldMag: FreeMag? = null
    private var grabDX = 0f
    private var grabDY = 0f

    private val shells = ArrayList<Shell>()
    private val smokes = ArrayList<Smoke>()
    private val freeMags = ArrayList<FreeMag>()

    // ---------- Ekran ölçeği ----------
    private var scale = 1f
    private var offX = 0f
    private var offY = 0f
    private var lastNanos = 0L

    private val gunMatrix = Matrix()
    private val invMatrix = Matrix()
    private val pt = FloatArray(2)

    private val modeBtn = RectF(1420f, 770f, 1590f, 850f)
    private val menuBtn = RectF(20f, 20f, 180f, 90f)

    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }

    // ---------- Boyalar ----------
    private val bgPaint = Paint()
    private val vignettePaint = Paint()
    private val floorPaint = Paint().apply {
        shader = LinearGradient(0f, FLOOR_Y, 0f, VH + 40f, Color.rgb(30, 31, 34), Color.rgb(10, 10, 12), Shader.TileMode.CLAMP)
    }
    private val floorLinePaint = Paint().apply { color = Color.rgb(64, 68, 74); strokeWidth = 2f }
    private val wallLinePaint = Paint().apply { color = Color.argb(22, 255, 255, 255); strokeWidth = 2f }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val slidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 298f, 0f, 402f,
            intArrayOf(
                Color.rgb(150, 156, 163), Color.rgb(96, 101, 108), Color.rgb(58, 62, 67),
                Color.rgb(44, 47, 51), Color.rgb(26, 28, 31)
            ),
            floatArrayOf(0f, 0.12f, 0.35f, 0.7f, 1f), Shader.TileMode.CLAMP
        )
    }
    private val brushPaint = Paint().apply { color = Color.argb(14, 255, 255, 255); strokeWidth = 1f }
    private val specPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, 312f, 0f, 330f, Color.argb(70, 255, 255, 255), Color.argb(0, 255, 255, 255), Shader.TileMode.CLAMP)
    }
    private val edgeLight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(170, 210, 215, 220); strokeWidth = 2.5f; strokeCap = Paint.Cap.ROUND
    }
    private val barrelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 328f, 0f, 388f,
            intArrayOf(Color.rgb(190, 190, 184), Color.rgb(120, 120, 116), Color.rgb(70, 70, 68)),
            null, Shader.TileMode.CLAMP
        )
    }
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 398f, 0f, 472f,
            intArrayOf(Color.rgb(62, 65, 69), Color.rgb(38, 40, 43), Color.rgb(26, 27, 29)),
            null, Shader.TileMode.CLAMP
        )
    }
    private val polymerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(36, 38, 41) }
    private val guardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(36, 38, 41); style = Paint.Style.STROKE; strokeWidth = 22f
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val guardLight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(45, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 3f
        strokeCap = Paint.Cap.ROUND
    }
    private val triggerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(20, 21, 23); style = Paint.Style.STROKE; strokeWidth = 16f
        strokeCap = Paint.Cap.ROUND
    }
    private val gripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            380f, 0f, 615f, 0f,
            intArrayOf(Color.rgb(24, 26, 28), Color.rgb(44, 47, 51), Color.rgb(30, 32, 35)),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
    }
    private val gripDotDark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 8, 8, 9) }
    private val gripDotLight = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(45, 255, 255, 255) }
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(150, 0, 0, 0); style = Paint.Style.STROKE; strokeWidth = 3f
    }
    private val darkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(10, 11, 12) }
    private val steelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, 390f, 0f, 420f, Color.rgb(120, 124, 130), Color.rgb(40, 42, 45), Shader.TileMode.CLAMP)
    }
    private val pinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(95, 99, 104) }
    private val serrationPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(190, 8, 8, 10) }
    private val serrationLight = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(40, 255, 255, 255) }
    private val engravePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(150, 20, 21, 23); textSize = 28f
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); letterSpacing = 0.12f
    }
    private val engraveLight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(60, 255, 255, 255); textSize = 28f
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); letterSpacing = 0.12f
    }
    private val sightDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(235, 235, 225) }

    private val magPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            400f, 0f, 595f, 0f,
            intArrayOf(Color.rgb(70, 74, 79), Color.rgb(150, 155, 162), Color.rgb(90, 94, 99), Color.rgb(55, 58, 62)),
            floatArrayOf(0f, 0.35f, 0.6f, 1f), Shader.TileMode.CLAMP
        )
    }
    private val magBasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, 798f, 0f, 834f, Color.rgb(56, 59, 63), Color.rgb(16, 17, 19), Shader.TileMode.CLAMP)
    }
    private val brassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, -7f, 0f, 7f,
            intArrayOf(Color.rgb(250, 220, 130), Color.rgb(212, 167, 60), Color.rgb(140, 100, 30)),
            null, Shader.TileMode.CLAMP)
    }
    private val brassFlat = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(212, 167, 60) }
    private val brassDark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(130, 95, 30) }
    private val copperPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, -7f, 0f, 7f,
            intArrayOf(Color.rgb(235, 160, 110), Color.rgb(184, 102, 58), Color.rgb(110, 55, 30)),
            null, Shader.TileMode.CLAMP)
    }
    private val copperFlat = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(184, 102, 58) }
    private val smokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flashPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(90, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 2.5f
    }
    private val hudText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 50f; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val hudSmall = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(170, 175, 180); textSize = 30f }
    private val hintText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(255, 210, 90); textSize = 40f; textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val btnFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 30, 33, 37) }
    private val btnStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(110, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 3f
    }
    private val btnText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 34f; textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }

    // ---------- Şekiller (tabancanın yerel ölçüsünde) ----------
    private val gripPath = Path().apply {
        moveTo(400f, 465f)
        lineTo(612f, 465f)
        lineTo(602f, 520f)
        quadTo(588f, 560f, 596f, 600f)   // parmak oyuğu
        quadTo(582f, 640f, 590f, 680f)
        quadTo(576f, 720f, 582f, 760f)
        lineTo(574f, 798f)
        quadTo(571f, 814f, 554f, 814f)
        lineTo(392f, 814f)
        quadTo(372f, 814f, 374f, 794f)
        lineTo(398f, 540f)
        quadTo(392f, 500f, 360f, 470f)   // kuyruk (beavertail)
        quadTo(352f, 456f, 372f, 452f)
        close()
    }
    private val guardPath = Path().apply {
        moveTo(618f, 468f)
        lineTo(624f, 525f)
        quadTo(636f, 572f, 700f, 572f)
        lineTo(800f, 572f)
        quadTo(850f, 568f, 858f, 520f)
        lineTo(862f, 468f)
    }
    private val guardHighlight = Path().apply {
        moveTo(640f, 540f)
        quadTo(652f, 562f, 700f, 562f)
        lineTo(790f, 562f)
    }
    private val triggerPath = Path().apply {
        moveTo(712f, 470f)
        quadTo(730f, 505f, 708f, 548f)
    }
    private val magBodyPath = Path().apply {
        moveTo(432f, 478f)
        lineTo(594f, 478f)
        lineTo(562f, 800f)
        lineTo(398f, 800f)
        close()
    }
    private val slidePath = Path().apply {
        moveTo(300f, 300f)
        lineTo(1140f, 300f)
        quadTo(1162f, 300f, 1165f, 322f)
        lineTo(1165f, 395f)
        quadTo(1165f, 402f, 1158f, 402f)
        lineTo(300f, 402f)
        quadTo(292f, 402f, 292f, 394f)
        lineTo(292f, 308f)
        quadTo(292f, 300f, 300f, 300f)
        close()
    }
    private val flashPath = Path()

    private val gripRect = RectF(350f, 445f, 625f, 820f)
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val gripTexture: Bitmap = makeGripTexture()
    private val magBounds = RectF(360f, 440f, 625f, 850f)
    private val shellBounds = RectF(-40f, -20f, 50f, 20f)

    private fun makeGripTexture(): Bitmap {
        val k = 2f
        val bmp = Bitmap.createBitmap(
            (gripRect.width() * k).toInt(), (gripRect.height() * k).toInt(), Bitmap.Config.ARGB_8888
        )
        val c = Canvas(bmp)
        c.scale(k, k)
        c.translate(-gripRect.left, -gripRect.top)
        c.drawPath(gripPath, gripPaint)
        c.save()
        c.clipPath(gripPath)
        var gy = 540f
        var row = 0
        while (gy < 800f) {
            var gx = 376f + (row % 2) * 7f
            while (gx < 620f) {
                c.drawCircle(gx + 1.2f, gy + 1.2f, 2.8f, gripDotLight)
                c.drawCircle(gx, gy, 2.8f, gripDotDark)
                gx += 14f
            }
            gy += 12f
            row++
        }
        c.restore()
        c.drawPath(gripPath, outlinePaint)
        return bmp
    }

    init {
        freeMags.add(FreeMag(TRAY_FX, REST_FY, MAG_SIZE))
    }

    // ---------- Yaşam döngüsü ----------

    fun pause() {
        triggerHeld = false
        if (grabType != GRAB_NONE) endGrab()
        lastNanos = 0L
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        scale = min(w / VW, h / VH)
        offX = (w - VW * scale) / 2f
        offY = (h - VH * scale) / 2f
        val cx = w * 0.45f
        val cy = h * 0.42f
        val r = max(w, h) * 0.75f
        bgPaint.shader = RadialGradient(
            cx, cy, r,
            intArrayOf(Color.rgb(78, 84, 92), Color.rgb(40, 44, 50), Color.rgb(16, 17, 20)),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
        )
        vignettePaint.shader = RadialGradient(
            w / 2f, h / 2f, max(w, h) * 0.7f,
            intArrayOf(Color.argb(0, 0, 0, 0), Color.argb(0, 0, 0, 0), Color.argb(150, 0, 0, 0)),
            floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP
        )
    }

    // ---------- Dokunma ----------

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val x = (e.getX(i) - offX) / scale
                val y = (e.getY(i) - offY) / scale
                val id = e.getPointerId(i)
                if (menuBtn.contains(x, y)) {
                    onMenu()
                    return true
                } else if (modeBtn.contains(x, y)) {
                    autoMode = !autoMode
                    sounds.click(0.5f)
                    vibrate(10)
                } else if (grabType == GRAB_NONE && tryGrab(x, y)) {
                    grabPointer = id
                } else {
                    triggerPointerId = id
                    triggerHeld = true
                    tryFire(fromHold = false)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (grabType != GRAB_NONE) {
                    val idx = e.findPointerIndex(grabPointer)
                    if (idx >= 0) drag((e.getX(idx) - offX) / scale, (e.getY(idx) - offY) / scale)
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val id = e.getPointerId(e.actionIndex)
                if (id == grabPointer) endGrab()
                if (id == triggerPointerId) triggerHeld = false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (grabType != GRAB_NONE) endGrab()
                triggerHeld = false
            }
        }
        return true
    }

    private fun toLocal(x: Float, y: Float): FloatArray {
        gunMatrix.invert(invMatrix)
        pt[0] = x
        pt[1] = y
        invMatrix.mapPoints(pt)
        return floatArrayOf(pt[0], pt[1])
    }

    private fun tryGrab(x: Float, y: Float): Boolean {
        // 1) Yerdeki / boştaki şarjörler
        for (k in freeMags.indices.reversed()) {
            val m = freeMags[k]
            if (m.held) continue
            val lx = (x - GUN_X) / GS - m.fx
            val ly = (y - GUN_Y) / GS - m.fy
            if (lx in 360f..620f && ly in 450f..850f) {
                grabMag(m, x, y)
                return true
            }
        }
        val local = toLocal(x, y)
        val lx = local[0]
        val ly = local[1]
        // 2) Takılı şarjörün dibi: aşağı çekip çıkarmak için
        if (magInserted && lx in 350f..610f && ly in 770f..880f) {
            val m = FreeMag(0f, 0f, magRounds)
            m.guided = true
            m.latched = true
            magInserted = false
            magRounds = 0
            freeMags.add(m)
            grabMag(m, x, y)
            return true
        }
        // 3) Sürgü
        val sx = -slidePos * SLIDE_TRAVEL
        if (lx in (280f + sx)..(1180f + sx) && ly in 260f..415f) {
            grabType = GRAB_SLIDE
            grabStartLocalX = lx
            grabStartSlide = slidePos
            slideWasLocked = slidePhase == SLIDE_LOCKED
            racked = false
            slidePhase = SLIDE_HAND
            return true
        }
        return false
    }

    private fun grabMag(m: FreeMag, x: Float, y: Float) {
        grabType = GRAB_MAG
        heldMag = m
        m.held = true
        m.vx = 0f
        m.vy = 0f
        grabDX = (x - GUN_X) / GS - m.fx
        grabDY = (y - GUN_Y) / GS - m.fy
        // Tutulan şarjör en üstte çizilsin
        freeMags.remove(m)
        freeMags.add(m)
    }

    private fun drag(x: Float, y: Float) {
        when (grabType) {
            GRAB_SLIDE -> {
                if (slideWasLocked) return   // kilitli sürgü zaten en geride
                val lx = toLocal(x, y)[0]
                val pos = (grabStartSlide + (grabStartLocalX - lx) / SLIDE_TRAVEL).coerceIn(0f, 1f)
                slidePos = pos
                if (!racked && pos >= 0.96f) {
                    racked = true
                    sounds.rackBack()
                    vibrate(18)
                    if (chambered) {
                        chambered = false
                        ejectCase(live = true)
                    }
                }
            }
            GRAB_MAG -> {
                val m = heldMag ?: return
                val dfx = (x - GUN_X) / GS - grabDX
                val dfy = (y - GUN_Y) / GS - grabDY
                val along = dfx * AX + dfy * AY
                val perp = abs(dfx * AY - dfy * AX)
                if (m.guided) {
                    if (along > MAG_OUT_LIMIT) m.guided = false
                } else if (!magInserted && perp < 80f && along in -40f..(MAG_OUT_LIMIT - 20f)) {
                    m.guided = true
                    m.maxAlong = max(along, 0f)
                }
                if (m.guided) {
                    val a = along.coerceAtLeast(0f)
                    m.fx = AX * a
                    m.fy = AY * a
                    m.maxAlong = max(m.maxAlong, a)
                    if (m.latched && a > 18f) {
                        m.latched = false
                        sounds.magOut()
                        vibrate(12)
                    }
                    if (!m.latched && a <= 4f && m.maxAlong > 50f) seatMag(m)
                } else {
                    m.fx = dfx.coerceIn(-620f, 1190f)
                    m.fy = min(dfy, REST_FY)
                }
            }
        }
    }

    private fun endGrab() {
        when (grabType) {
            GRAB_SLIDE -> {
                if (slideWasLocked || racked) {
                    releaseSlide(fromLock = slideWasLocked)
                } else {
                    slidePhase = SLIDE_RETURN
                }
            }
            GRAB_MAG -> {
                val m = heldMag
                if (m != null) {
                    m.held = false
                    if (m.guided && m.along() < 40f) seatMag(m)
                }
            }
        }
        grabType = GRAB_NONE
        grabPointer = -1
        heldMag = null
    }

    /** Sürgü bırakıldığında: şarjörden fişek alıp namluya sürer, ya da boş şarjörde geride kilitlenir. */
    private fun releaseSlide(fromLock: Boolean) {
        if (magInserted && magRounds > 0) {
            magRounds--
            chambered = true
            slidePhase = SLIDE_RETURN
            sounds.slideForward()
            vibrate(25)
        } else if (magInserted && !fromLock) {
            slidePos = 1f
            slidePhase = SLIDE_LOCKED
            sounds.click(0.8f)
            vibrate(10)
        } else {
            slidePhase = SLIDE_RETURN
            sounds.slideForward()
            vibrate(20)
        }
    }

    private fun seatMag(m: FreeMag) {
        freeMags.remove(m)
        magInserted = true
        magRounds = m.rounds
        sounds.magIn()
        vibrate(30)
        angleVel += 25f
        if (heldMag === m) {
            heldMag = null
            grabType = GRAB_NONE
            grabPointer = -1
        }
    }

    // ---------- Ateş ----------

    private fun tryFire(fromHold: Boolean) {
        if (grabType == GRAB_SLIDE || fireCooldown > 0f) return
        if (!chambered || slidePos > 0.05f) {
            if (fromHold) return
            sounds.click()
            vibrate(8)
            triggerPull = 1f
            fireCooldown = 0.2f
            return
        }
        chambered = false
        sounds.shot()
        vibrate(60)

        // Sürgü geri gelirken şarjörden yeni fişek alınır; şarjör boşsa sürgü geride kalır
        if (magInserted && magRounds > 0) {
            magRounds--
            chambered = true
            lockAfterCycle = false
        } else {
            lockAfterCycle = magInserted
        }
        slidePhase = SLIDE_RECOIL
        flashTime = 0.07f
        flashSeed = Random.nextInt()
        angleVel -= 470f + Random.nextFloat() * 90f
        shiftVel -= 1000f
        shake = 1.2f
        triggerPull = 1f
        fireCooldown = if (autoMode) 0.09f else 0.06f

        updateGunMatrix()
        ejectCase(live = false)

        val muzzle = mapLocal(MUZZLE_X, MUZZLE_Y)
        val ahead = mapLocal(MUZZLE_X + 100f, MUZZLE_Y)
        val dx = (ahead[0] - muzzle[0]) / 100f
        val dy = (ahead[1] - muzzle[1]) / 100f
        repeat(8) {
            val speed = 150f + Random.nextFloat() * 500f
            smokes.add(
                Smoke(
                    muzzle[0], muzzle[1],
                    dx * speed + (Random.nextFloat() - 0.5f) * 80f,
                    dy * speed + (Random.nextFloat() - 0.5f) * 80f,
                    10f + Random.nextFloat() * 14f
                )
            )
        }
        while (smokes.size > 90) smokes.removeAt(0)
    }

    private fun ejectCase(live: Boolean) {
        updateGunMatrix()
        val port = mapLocal(782f - slidePos * SLIDE_TRAVEL, 318f)
        shells.add(
            Shell(
                port[0], port[1],
                -260f + Random.nextFloat() * 220f,
                (if (live) -700f else -1000f) - Random.nextFloat() * 350f,
                Random.nextFloat() * 360f,
                (if (Random.nextBoolean()) 1 else -1) * (900f + Random.nextFloat() * 700f),
                live
            )
        )
        if (shells.size > 40) shells.removeAt(0)
    }

    // ---------- Güncelleme ----------

    private fun update(dt: Float) {
        elapsed += dt
        fireCooldown -= dt
        if (autoMode && triggerHeld) tryFire(fromHold = true)

        // Geri tepme yayları küçük sabit adımlarla hesaplanır: ekran yavaş yenilense de tabanca her zaman durulur
        var rest = dt
        while (rest > 0f) {
            val h = min(rest, 1f / 240f)
            angleVel += (-300f * angle - 22f * angleVel) * h
            angle += angleVel * h
            shiftVel += (-400f * shift - 35f * shiftVel) * h
            shift += shiftVel * h
            rest -= h
        }
        if (abs(angle) < 0.01f && abs(angleVel) < 0.05f) { angle = 0f; angleVel = 0f }
        if (abs(shift) < 0.01f && abs(shiftVel) < 0.05f) { shift = 0f; shiftVel = 0f }

        when (slidePhase) {
            SLIDE_RECOIL -> {
                slidePos += dt / 0.03f
                if (slidePos >= 1f) {
                    slidePos = 1f
                    slidePhase = if (lockAfterCycle) SLIDE_LOCKED else SLIDE_RETURN
                }
            }
            SLIDE_RETURN -> {
                slidePos -= dt / 0.055f
                if (slidePos <= 0f) {
                    slidePos = 0f
                    slidePhase = SLIDE_IDLE
                }
            }
        }

        flashTime -= dt
        shake *= exp(-dt * 18f)
        triggerPull = if (triggerHeld) triggerPull else (triggerPull - dt * 8f).coerceAtLeast(0f)

        updateMags(dt)
        updateShells(dt)
        updateSmoke(dt)
    }

    private fun updateMags(dt: Float) {
        val iter = freeMags.iterator()
        while (iter.hasNext()) {
            val m = iter.next()
            m.appear = min(1f, m.appear + dt * 3f)
            if (m.held) continue
            if (m.guided) {
                // Kabzanın içinden eksen boyunca aşağı kayarak düşer
                m.vy += 2600f * dt
                val a = m.along() + m.vy * dt
                m.fx = AX * a
                m.fy = AY * a
                if (a > MAG_OUT_LIMIT || m.fy >= REST_FY) {
                    m.guided = false
                    m.vx = AX / AY * m.vy
                }
            } else {
                m.vy += 2600f * dt
                m.fx += m.vx * dt
                m.fy += m.vy * dt
                if (m.fy >= REST_FY) {
                    m.fy = REST_FY
                    if (m.vy > 300f) {
                        sounds.magDrop(min(1f, m.vy / 1600f))
                        m.vy = -m.vy * 0.22f
                        m.vx *= 0.5f
                    } else {
                        m.vy = 0f
                        m.vx = 0f
                    }
                }
            }
            if (m.rounds == 0 && m.fy >= REST_FY && m.vy == 0f) {
                m.restTime += dt
                if (m.restTime > 3f) iter.remove()
            }
        }
        // Yerde her zaman dolu bir yedek şarjör bulunsun
        if (freeMags.none { it.rounds == MAG_SIZE }) {
            freeMags.add(0, FreeMag(TRAY_FX, REST_FY, MAG_SIZE).apply { appear = 0f })
        }
        while (freeMags.size > 5) {
            val old = freeMags.firstOrNull { !it.held } ?: break
            freeMags.remove(old)
        }
    }

    private fun updateShells(dt: Float) {
        val it = shells.iterator()
        while (it.hasNext()) {
            val s = it.next()
            s.vy += 2600f * dt
            s.x += s.vx * dt
            s.y += s.vy * dt
            s.rot += s.vr * dt
            if (s.y > FLOOR_Y - 7f && s.vy > 0f) {
                s.y = FLOOR_Y - 7f
                if (s.vy > 160f) {
                    // Gerçek kayıt sekmeleri de içerdiği için yalnızca ilk çarpmada çalınır
                    if (s.bounces == 0) sounds.casing(0.55f + min(0.45f, s.vy / 3000f))
                    s.vy = -s.vy * 0.35f
                    s.vx += (Random.nextFloat() - 0.5f) * 120f
                    s.vx *= 0.6f
                    s.vr *= 0.5f
                    s.bounces++
                } else {
                    s.vy = 0f
                    s.vx *= 0.85f
                    s.vr *= 0.85f
                    // Yerde yan yatsın
                    s.rot += (Math.round(s.rot / 180f) * 180f - s.rot) * 0.2f
                }
            }
            s.life += dt
            if (s.life > 8f) it.remove()
        }
    }

    private fun updateSmoke(dt: Float) {
        val it = smokes.iterator()
        while (it.hasNext()) {
            val s = it.next()
            val damp = exp(-dt * 3f)
            s.vx *= damp
            s.vy = s.vy * damp - 25f * dt
            s.x += s.vx * dt
            s.y += s.vy * dt
            s.r += dt * 70f
            s.life += dt
            if (s.life > s.maxLife) it.remove()
        }
    }

    private fun updateGunMatrix() {
        gunMatrix.setScale(GS, GS)
        gunMatrix.postTranslate(GUN_X + shift, GUN_Y)
        gunMatrix.postRotate(angle, PIVOT_X, PIVOT_Y)
    }

    private fun mapLocal(x: Float, y: Float): FloatArray {
        pt[0] = x
        pt[1] = y
        gunMatrix.mapPoints(pt)
        return floatArrayOf(pt[0], pt[1])
    }

    private fun vibrate(ms: Long) {
        val v = vibrator ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            v.vibrate(VibrationEffect.createOneShot(ms, 255))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(ms)
        }
    }

    // ---------- Çizim ----------

    override fun onDraw(canvas: Canvas) {
        val now = System.nanoTime()
        val dt = if (lastNanos == 0L) 0f else min((now - lastNanos) / 1e9f, 0.05f)
        lastNanos = now
        update(dt)
        updateGunMatrix()

        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        val sx = (Random.nextFloat() - 0.5f) * 24f * shake * scale
        val sy = (Random.nextFloat() - 0.5f) * 24f * shake * scale

        canvas.save()
        canvas.translate(offX + sx, offY + sy)
        canvas.scale(scale, scale)
        drawRange(canvas)
        drawSmoke(canvas)
        drawGun(canvas)
        for (m in freeMags) if (!m.guided) drawLooseMag(canvas, m)
        drawShells(canvas)
        canvas.restore()

        if (flashTime > 0f) {
            val p = flashTime / 0.07f
            canvas.drawColor(Color.argb((60 * p).toInt(), 255, 190, 90))
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), vignettePaint)

        canvas.save()
        canvas.translate(offX, offY)
        canvas.scale(scale, scale)
        drawHud(canvas)
        canvas.restore()

        postInvalidateOnAnimation()
    }

    private fun drawRange(c: Canvas) {
        var y = 140f
        while (y < FLOOR_Y) {
            c.drawLine(-2000f, y, VW + 2000f, y, wallLinePaint)
            y += 160f
        }
        c.drawRect(-2000f, FLOOR_Y, VW + 2000f, VH + 2000f, floorPaint)
        c.drawLine(-2000f, FLOOR_Y, VW + 2000f, FLOOR_Y, floorLinePaint)
        // Tabancanın yere düşen yumuşak gölgesi
        val shx = GUN_X + 720f * GS
        shadowPaint.shader = RadialGradient(
            shx, FLOOR_Y + 8f, 420f,
            Color.argb(90, 0, 0, 0), Color.argb(0, 0, 0, 0), Shader.TileMode.CLAMP
        )
        c.save()
        c.scale(1f, 0.06f, shx, FLOOR_Y + 8f)
        c.drawCircle(shx, FLOOR_Y + 8f, 420f, shadowPaint)
        c.restore()
    }

    private fun drawGun(c: Canvas) {
        c.save()
        c.concat(gunMatrix)

        // Kabzanın içinde kayan şarjörler, kabzanın arkasında kalır
        for (m in freeMags) {
            if (!m.guided) continue
            c.save()
            c.translate(m.fx, m.fy)
            drawMagShape(c, m.rounds)
            c.restore()
        }
        if (magInserted) drawMagShape(c, magRounds)

        // Horoz
        c.drawRoundRect(272f, 316f, 318f, 356f, 8f, 8f, polymerPaint)
        c.drawCircle(290f, 336f, 6f, pinPaint)

        // Namlu ve namlu üstündeki fişek yatağı (sürgü geri gidince görünür)
        c.drawRect(700f, 328f, 1165f, 388f, barrelPaint)
        if (chambered) {
            c.save()
            c.translate(790f, 334f)
            drawCartridgeSide(c, 1.15f)
            c.restore()
        }

        // Gövde
        c.drawRoundRect(395f, 398f, 1128f, 472f, 14f, 14f, framePaint)
        c.drawLine(405f, 402f, 1118f, 402f, guardLight)
        for (k in 0 until 4) {
            val x = 930f + k * 46f
            c.drawRect(x, 452f, x + 26f, 462f, darkPaint)
        }
        c.drawPath(guardPath, guardPaint)
        c.drawPath(guardHighlight, guardLight)

        // Sürgü durdurma kolu (sürgü kilitliyken yukarı kalkar)
        val lever = if (slidePhase == SLIDE_LOCKED) -10f else 0f
        c.drawRoundRect(640f, 392f + lever, 770f, 414f + lever, 8f, 8f, steelPaint)
        c.drawCircle(655f, 404f + lever, 5f, darkPaint)
        // Söküm kolu ve pimler
        c.drawCircle(880f, 425f, 13f, steelPaint)
        c.drawCircle(880f, 425f, 4f, darkPaint)
        c.drawCircle(480f, 440f, 6f, pinPaint)
        c.drawCircle(1050f, 432f, 6f, pinPaint)
        // Şarjör bırakma düğmesi
        c.drawRoundRect(612f, 478f, 640f, 506f, 5f, 5f, steelPaint)

        c.save()
        c.rotate(triggerPull * 18f, 712f, 470f)
        c.drawPath(triggerPath, triggerPaint)
        c.restore()

        // Kabza ve tırtıklı doku: bir kez resme çizilir, her karede yalnızca o resim basılır
        c.drawBitmap(gripTexture, null, gripRect, bitmapPaint)

        // Sürgü
        c.save()
        c.translate(-slidePos * SLIDE_TRAVEL, 0f)
        c.drawPath(slidePath, slidePaint)
        c.save()
        c.clipPath(slidePath)
        var by = 304f
        while (by < 400f) {
            c.drawLine(292f, by, 1165f, by, brushPaint)
            by += 4f
        }
        c.drawRect(292f, 312f, 1165f, 330f, specPaint)
        c.restore()
        c.drawLine(304f, 302f, 1150f, 302f, edgeLight)
        // Arka ve ön tırtıklar
        for (i in 0 until 10) {
            val x = 318f + i * 12f
            c.drawRect(x, 314f, x + 5f, 394f, serrationPaint)
            c.drawRect(x + 5f, 314f, x + 7f, 394f, serrationLight)
        }
        for (i in 0 until 6) {
            val x = 1050f + i * 12f
            c.drawRect(x, 330f, x + 5f, 394f, serrationPaint)
            c.drawRect(x + 5f, 330f, x + 7f, 394f, serrationLight)
        }
        // Fişek atma yuvası: içinden namlu yatağı görünür
        c.drawRoundRect(735f, 302f, 840f, 344f, 4f, 4f, darkPaint)
        c.drawRect(745f, 330f, 840f, 344f, barrelPaint)
        if (chambered && slidePos < 0.1f) {
            c.save()
            c.translate(746f, 322f)
            c.clipRect(0f, 0f, 94f, 22f)
            drawCartridgeSide(c, 1.15f)
            c.restore()
        }
        c.drawText("NX-9   9×19", 871f, 386f, engraveLight)
        c.drawText("NX-9   9×19", 870f, 385f, engravePaint)
        // Gez ve arpacık
        c.drawRoundRect(1122f, 280f, 1146f, 302f, 3f, 3f, darkPaint)
        c.drawCircle(1134f, 289f, 4f, sightDot)
        c.drawRoundRect(312f, 278f, 356f, 302f, 3f, 3f, darkPaint)
        c.drawCircle(322f, 288f, 4f, sightDot)
        c.drawCircle(346f, 288f, 4f, sightDot)
        // Namlu ağzı
        c.drawRect(1158f, 330f, 1166f, 388f, darkPaint)
        c.drawPath(slidePath, outlinePaint)
        c.restore()

        if (flashTime > 0f) drawFlash(c, MUZZLE_X, MUZZLE_Y)

        c.restore()
    }

    /** Yandan görünen 9mm fişek; sol üst köşesi (0,0), boyu ~70. */
    private fun drawCartridgeSide(c: Canvas, s: Float) {
        c.save()
        c.scale(s, s)
        c.translate(0f, 7f)
        c.drawRoundRect(0f, -7f, 46f, 7f, 2f, 2f, brassPaint)
        c.drawRect(0f, -7f, 4f, 7f, brassDark)
        c.drawRect(6f, -6f, 8f, 6f, brassDark)
        c.drawOval(30f, -7f, 66f, 7f, copperPaint)
        c.drawRect(30f, -7f, 46f, 7f, brassPaint)
        c.restore()
    }

    private fun drawMagShape(c: Canvas, rounds: Int) {
        c.drawPath(magBodyPath, magPaint)
        c.drawPath(magBodyPath, outlinePaint)
        // Mermi sayısı delikleri: içindeki fişekler görünür
        val holes = intArrayOf(14, 11, 8, 5, 2)
        for ((k, need) in holes.withIndex()) {
            val hy = 540f + k * 55f
            val hx = 505f - (hy - 478f) * 0.1f
            c.drawCircle(hx, hy, 9f, darkPaint)
            if (rounds >= need) c.drawCircle(hx, hy, 6.5f, brassFlat)
        }
        if (rounds > 0) {
            // Şarjörün ağzında en üstteki fişek
            c.save()
            c.translate(470f, 462f)
            drawCartridgeSide(c, 1.15f)
            c.restore()
        }
        // Dudaklar ve taban
        c.drawRect(440f, 476f, 590f, 482f, darkPaint)
        c.drawRoundRect(380f, 798f, 568f, 834f, 10f, 10f, magBasePaint)
        c.drawLine(390f, 801f, 558f, 801f, edgeLight)
    }

    private fun drawLooseMag(c: Canvas, m: FreeMag) {
        c.save()
        c.translate(GUN_X, GUN_Y)
        c.scale(GS, GS)
        c.translate(m.fx, m.fy)
        if (m.appear < 1f || m.restTime > 2f) {
            val a = (m.appear * (if (m.restTime > 2f) (3f - m.restTime) else 1f) * 255).toInt().coerceIn(0, 255)
            c.saveLayerAlpha(magBounds, a)
            drawMagShape(c, m.rounds)
            c.restore()
        } else {
            drawMagShape(c, m.rounds)
        }
        c.restore()
    }

    private fun drawFlash(c: Canvas, cx: Float, cy: Float) {
        val s = (flashTime / 0.07f).coerceIn(0f, 1f)
        val rnd = Random(flashSeed)

        flashPaint.shader = RadialGradient(
            cx + 40f, cy, 280f * s + 30f,
            intArrayOf(
                Color.argb(255, 255, 255, 235),
                Color.argb(230, 255, 214, 110),
                Color.argb(160, 255, 130, 20),
                Color.argb(0, 255, 90, 0)
            ),
            floatArrayOf(0f, 0.25f, 0.6f, 1f), Shader.TileMode.CLAMP
        )

        flashPath.reset()
        val spikes = 9
        for (k in 0..spikes * 2) {
            val a = (-80f + k * (160f / (spikes * 2))) * (PI.toFloat() / 180f)
            val r = if (k % 2 == 0) (100f + rnd.nextFloat() * 180f) * s + 20f else (28f + rnd.nextFloat() * 18f) * s
            val px = cx + cos(a) * r
            val py = cy + sin(a) * r * 0.75f
            if (k == 0) flashPath.moveTo(px, py) else flashPath.lineTo(px, py)
        }
        flashPath.close()
        c.drawPath(flashPath, flashPaint)
        c.drawCircle(cx + 30f, cy, 75f * s + 10f, flashPaint)
    }

    private fun drawShells(c: Canvas) {
        for (s in shells) {
            val alpha = if (s.life > 7f) ((8f - s.life) * 255).toInt().coerceIn(0, 255) else 255
            c.save()
            c.translate(s.x, s.y)
            c.rotate(s.rot)
            c.scale(GS, GS)
            if (alpha < 255) c.saveLayerAlpha(shellBounds, alpha)
            if (s.live) {
                c.translate(-33f, -7f)
                drawCartridgeSide(c, 1f)
            } else {
                c.drawRoundRect(-17f, -7f, 17f, 7f, 2.5f, 2.5f, brassPaint)
                c.drawRect(-17f, -7f, -13f, 7f, brassDark)
                c.drawRect(-11f, -6f, -9f, 6f, brassDark)
                c.drawOval(13f, -6f, 19f, 6f, brassDark)
            }
            c.restore()
            if (alpha < 255) c.restore()
        }
    }

    private fun drawSmoke(c: Canvas) {
        for (s in smokes) {
            val p = s.life / s.maxLife
            val a = ((1f - p) * 70f).toInt().coerceIn(0, 255)
            smokePaint.color = Color.argb(a, 190, 190, 185)
            c.drawCircle(s.x, s.y, s.r, smokePaint)
        }
    }

    private fun drawHud(c: Canvas) {
        // Şarjördeki fişekler
        val by = 700f
        if (magInserted) {
            for (i in 0 until MAG_SIZE) {
                val x = 30f + i * 26f
                if (i < magRounds) {
                    c.drawOval(x, by, x + 16f, by + 42f, copperFlat)
                    c.drawRoundRect(x, by + 22f, x + 16f, by + 72f, 3f, 3f, brassFlat)
                } else {
                    c.drawRoundRect(x, by + 6f, x + 16f, by + 72f, 6f, 6f, spentPaint)
                }
            }
            c.drawText("$magRounds + ${if (chambered) 1 else 0}", 30f, by + 130f, hudText)
        } else {
            c.drawText("Şarjör yok", 30f, by + 130f, hudText)
        }
        c.drawText(if (chambered) "Namlu: DOLU" else "Namlu: BOŞ", 30f, by + 175f, hudSmall)

        val hint = when {
            grabType != GRAB_NONE -> null
            slidePhase == SLIDE_LOCKED && magInserted && magRounds > 0 -> "Sürgüye dokunup bırak: fişek namluya sürülsün"
            slidePhase == SLIDE_LOCKED && !magInserted -> "Yerdeki dolu şarjörü tut, kabzanın altına it"
            slidePhase == SLIDE_LOCKED -> "Şarjör boş! Şarjörün dibinden tutup aşağı çek"
            !chambered && !magInserted -> "Yerdeki dolu şarjörü tut, kabzanın altına it"
            !chambered && magRounds > 0 -> "Sürgüyü tut, sonuna kadar geri çek ve bırak"
            !chambered -> "Şarjör boş! Şarjörün dibinden tutup aşağı çek"
            else -> null
        }
        if (hint != null) {
            val blink = sin(elapsed * 5f) * 0.5f + 0.5f
            hintText.alpha = (150 + 105 * blink).toInt()
            c.drawText(hint, VW / 2f, 620f, hintText)
        }

        drawButton(c, modeBtn, if (autoMode) "SERİ" else "TEK")
        drawButton(c, menuBtn, "MENÜ")
    }

    private fun drawButton(c: Canvas, r: RectF, label: String) {
        c.drawRoundRect(r, 18f, 18f, btnFill)
        c.drawRoundRect(r, 18f, 18f, btnStroke)
        val ty = r.centerY() - (btnText.descent() + btnText.ascent()) / 2f
        c.drawText(label, r.centerX(), ty, btnText)
    }
}
