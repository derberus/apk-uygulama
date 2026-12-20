package com.apkuygulama.app

import android.annotation.SuppressLint
import android.content.Context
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

/** Atış poligonundaki uzun silahlar. kind: 0 hafif makineli, 1 piyade tüfeği, 2 pompalı, 3 ağır makineli. */
class LongGunSpec(
    val kind: Int,
    val name: String,
    val caliber: String,
    val mag: Int,
    val fireDelay: Float,
    val auto: Boolean,
    val kick: Float,
    val push: Float,
    // ekrandaki yeri ve ölçeği
    val gs: Float,
    val gunX: Float,
    val gunY: Float,
    // silahın kendi ölçüsünde önemli noktalar
    val muzzleX: Float,
    val pivotX: Float,
    val pivotY: Float,
    val portX: Float,
    val portY: Float,
    val magX: Float,
    val magTopY: Float,
    val magW: Float,
    val magH: Float,
    val handleX: Float,
    val handleY: Float,
    val handleTravel: Float,
    val mechRate: Float
)

object LongGuns {
    const val BORE_Y = 330f
    val all = arrayOf(
        LongGunSpec(
            0, "HM-9", "Hafif makineli • 9×19", 30, 0.07f, true, 55f, 380f,
            1.3f, -74f, -129f, 1140f, 220f, 360f, 740f, 300f, 810f, 385f, 60f, 240f, 985f, 300f, 110f, 1.15f
        ),
        LongGunSpec(
            1, "OT-556", "Otomatik piyade tüfeği • 5.56", 30, 0.085f, true, 95f, 560f,
            1.0f, 80f, -10f, 1420f, 140f, 400f, 650f, 318f, 760f, 410f, 78f, 240f, 445f, 290f, 110f, 1.0f
        ),
        LongGunSpec(
            2, "PM-12", "Pompalı av tüfeği • 12 kalibre", 6, 0.3f, false, 260f, 1300f,
            1.05f, -21f, -36f, 1465f, 110f, 410f, 620f, 318f, 0f, 0f, 0f, 0f, 940f, 370f, 140f, 0.75f
        ),
        LongGunSpec(
            3, "AM-7", "Ağır makineli • 7.62", 100, 0.075f, true, 85f, 650f,
            1.0f, 50f, -20f, 1500f, 100f, 400f, 600f, 400f, 720f, 410f, 160f, 200f, 840f, 380f, 140f, 0.8f
        )
    )
}

/**
 * Uzun silahlar: yan görünüş, her şey elle.
 *  - Şarjörlü silahlarda şarjörün dibinden tutup aşağı çekince çıkar; yerdeki dolu şarjörü yuvaya itince takılır.
 *  - Kurma kolunu geri çekip bırakmak namluya fişek sürer. Şarjör boşalınca mekanizma açık kalır.
 *  - Pompalıda her atıştan sonra ön kabzayı geri çekip ileri itmek gerekir. Yerdeki fişekleri alttaki
 *    doldurma yuvasına sürükleyerek tüpe tek tek doldurursun.
 */
@SuppressLint("ViewConstructor")
class LongGunView(
    context: Context,
    private val sounds: Sounds,
    private val g: LongGunSpec,
    private val onMenu: () -> Unit
) : View(context) {

    companion object {
        const val VW = 1600f
        const val VH = 900f
        const val FLOOR_Y = 860f
        const val GRAB_NONE = 0
        const val GRAB_HANDLE = 1
        const val GRAB_MAG = 2
        const val GRAB_SHELL = 3
    }

    private val pump = g.kind == 2
    private val hasMag = !pump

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

    /** Tabancaya takılı olmayan şarjör. Yuvadayken (guided) along: yuvadan aşağı kayma; değilse ekran konumu. */
    private class FreeMag(var x: Float, var y: Float, var rounds: Int) {
        var vy = 0f
        var held = false
        var guided = false
        var latched = false
        var along = 0f
        var maxAlong = 0f
        var restTime = 0f
        var appear = 1f
    }

    /** Yerde duran pompalı fişeği. */
    private class LooseShell(var x: Float, var y: Float) {
        var vy = 0f
        var held = false
        var appear = 0f
    }

    // ---------- Mekanik durum ----------
    private var magInserted = hasMag
    private var magRounds = g.mag
    private var tube = if (pump) g.mag else 0
    private var chambered = false
    private var spentInChamber = false
    private var boltLocked = false
    private var autoMode = g.auto
    private var triggerHeld = false
    private var triggerPointerId = -1
    private var fireCooldown = 0f
    private var triggerPull = 0f
    /** Kurma kolu ya da pompanın konumu (0 önde, 1 en geride). */
    private var handlePos = 0f
    private var handleReturning = false
    private var racked = false
    private var cycleAnim = 0f

    private var angle = 0f
    private var angleVel = 0f
    private var shift = 0f
    private var shiftVel = 0f
    private var flashTime = 0f
    private var flashSeed = 0
    private var shake = 0f
    private var elapsed = 0f

    private var grabType = GRAB_NONE
    private var grabPointer = -1
    private var grabStartLocalX = 0f
    private var grabStartPos = 0f
    private var heldMag: FreeMag? = null
    private var heldShell: LooseShell? = null
    private var grabDX = 0f
    private var grabDY = 0f

    private val shells = ArrayList<Shell>()
    private val smokes = ArrayList<Smoke>()
    private val freeMags = ArrayList<FreeMag>()
    private val loose = ArrayList<LooseShell>()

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
    private val metal = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 250f, 0f, 420f,
            intArrayOf(Color.rgb(86, 90, 97), Color.rgb(46, 49, 54), Color.rgb(24, 26, 29)),
            floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP
        )
    }
    private val barrelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 305f, 0f, 365f,
            intArrayOf(Color.rgb(120, 124, 130), Color.rgb(55, 58, 63), Color.rgb(25, 27, 30)),
            floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP
        )
    }
    private val poly = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 260f, 0f, 620f,
            intArrayOf(Color.rgb(58, 60, 64), Color.rgb(34, 35, 38), Color.rgb(18, 19, 21)),
            floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP
        )
    }
    private val wood = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 290f, 0f, 470f,
            intArrayOf(Color.rgb(160, 102, 58), Color.rgb(118, 70, 36), Color.rgb(72, 40, 20)),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        )
    }
    private val grain = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(45, 40, 20, 5); strokeWidth = 2f; style = Paint.Style.STROKE
    }
    private val olive = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 400f, 0f, 620f,
            intArrayOf(Color.rgb(96, 104, 70), Color.rgb(66, 72, 46), Color.rgb(40, 44, 28)),
            null, Shader.TileMode.CLAMP
        )
    }
    private val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(10, 11, 12) }
    private val mid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(70, 74, 80) }
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(160, 0, 0, 0); style = Paint.Style.STROKE; strokeWidth = 3f; strokeJoin = Paint.Join.ROUND
    }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(70, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 2.5f; strokeCap = Paint.Cap.ROUND
    }
    private val rod = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(48, 51, 56); style = Paint.Style.STROKE; strokeWidth = 14f; strokeCap = Paint.Cap.ROUND
    }
    private val guard = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(32, 34, 37); style = Paint.Style.STROKE; strokeWidth = 14f
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val triggerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(20, 21, 23); style = Paint.Style.STROKE; strokeWidth = 11f; strokeCap = Paint.Cap.ROUND
    }
    private val brass = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, -7f, 0f, 7f,
            intArrayOf(Color.rgb(250, 220, 130), Color.rgb(212, 167, 60), Color.rgb(140, 100, 30)),
            null, Shader.TileMode.CLAMP)
    }
    private val brassFlat = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(212, 167, 60) }
    private val brassDark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(130, 95, 30) }
    private val copper = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(184, 102, 58) }
    private val hull = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, -10f, 0f, 10f,
            intArrayOf(Color.rgb(230, 70, 60), Color.rgb(170, 30, 28), Color.rgb(100, 15, 15)),
            null, Shader.TileMode.CLAMP)
    }
    private val hullSpent = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(120, 40, 35) }
    private val smokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flashPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(90, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 2.5f
    }
    private val hudText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 50f; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val hudSmall = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(170, 175, 180); textSize = 30f }
    private val engrave = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 200, 205, 210); textSize = 24f
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); letterSpacing = 0.12f
    }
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
    private val path = Path()
    private val flashPath = Path()

    init {
        if (hasMag) freeMags.add(FreeMag(spareX(), restY(), g.mag))
        else repeat(4) { loose.add(LooseShell(1060f + it * 95f, FLOOR_Y - 12f).apply { appear = 1f }) }
    }

    private fun spareX() = if (g.kind == 3) 1180f else 1250f
    /** Yerde duran şarjörün ağız noktası: şarjörün dibi yere değsin. */
    private fun restY() = FLOOR_Y - (when (g.kind) {
        0 -> 248f
        1 -> 259f
        else -> 202f
    }) * g.gs

    fun pause() {
        triggerHeld = false
        if (grabType != GRAB_NONE) endGrab()
        lastNanos = 0L
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        scale = min(w / VW, h / VH)
        offX = (w - VW * scale) / 2f
        offY = (h - VH * scale) / 2f
        bgPaint.shader = RadialGradient(
            w * 0.45f, h * 0.42f, max(w, h) * 0.75f,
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
                } else if (g.kind != 2 && g.kind != 3 && modeBtn.contains(x, y)) {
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

    private fun magAnchorX() = g.gunX + g.magX * g.gs
    private fun magAnchorY() = g.gunY + g.magTopY * g.gs
    private fun loadPortX() = g.gunX + 620f * g.gs
    private fun loadPortY() = g.gunY + 405f * g.gs

    private fun tryGrab(x: Float, y: Float): Boolean {
        val s = g.gs
        // 1) Yerdeki şarjörler / fişekler
        for (k in freeMags.indices.reversed()) {
            val m = freeMags[k]
            if (m.held || m.guided) continue
            val lx = (x - m.x) / s
            val ly = (y - m.y) / s
            if (lx in -g.magW..(g.magW * 1.8f) && ly in -30f..(g.magH + 40f)) {
                grabFreeMag(m, x, y)
                return true
            }
        }
        for (k in loose.indices.reversed()) {
            val sh = loose[k]
            if (abs(x - sh.x) < 60f && abs(y - sh.y) < 40f) {
                grabType = GRAB_SHELL
                heldShell = sh
                sh.held = true
                grabDX = x - sh.x
                grabDY = y - sh.y
                loose.remove(sh)
                loose.add(sh)
                return true
            }
        }
        val local = toLocal(x, y)
        val lx = local[0]
        val ly = local[1]
        // 2) Takılı şarjörün dibi: aşağı çekip çıkarmak için
        if (hasMag && magInserted && lx in (g.magX - g.magW)..(g.magX + g.magW * 1.6f) &&
            ly in (g.magTopY + g.magH * 0.45f)..(g.magTopY + g.magH + 60f)
        ) {
            val m = FreeMag(0f, 0f, magRounds)
            m.guided = true
            m.latched = true
            magInserted = false
            magRounds = 0
            freeMags.add(m)
            heldMag = m
            m.held = true
            grabType = GRAB_MAG
            grabDX = x - magAnchorX()
            grabDY = y - magAnchorY()
            return true
        }
        // 3) Kurma kolu / pompa
        val hx = g.handleX - handlePos * g.handleTravel
        val hit = if (pump) lx in (820f - handlePos * g.handleTravel)..(1060f - handlePos * g.handleTravel) && ly in 320f..420f
        else abs(lx - hx) < 60f && abs(ly - g.handleY) < 55f
        if (hit) {
            grabType = GRAB_HANDLE
            grabStartLocalX = lx
            grabStartPos = handlePos
            handleReturning = false
            return true
        }
        return false
    }

    private fun grabFreeMag(m: FreeMag, x: Float, y: Float) {
        grabType = GRAB_MAG
        heldMag = m
        m.held = true
        m.vy = 0f
        grabDX = x - m.x
        grabDY = y - m.y
        freeMags.remove(m)
        freeMags.add(m)
    }

    private fun drag(x: Float, y: Float) {
        when (grabType) {
            GRAB_HANDLE -> {
                val lx = toLocal(x, y)[0]
                val pos = (grabStartPos + (grabStartLocalX - lx) / g.handleTravel).coerceIn(0f, 1f)
                handlePos = pos
                if (!racked && pos >= 0.95f) rackBackDone()
                if (pump && racked && pos <= 0.04f) closeAction()
            }
            GRAB_MAG -> {
                val m = heldMag ?: return
                if (m.guided) {
                    // Yuvanın içinde yalnızca aşağı yukarı kayar (grabDY: parmağın şarjör ağzına uzaklığı)
                    m.along = ((y - grabDY - magAnchorY()) / g.gs).coerceAtLeast(0f)
                    m.maxAlong = max(m.maxAlong, m.along)
                    if (m.latched && m.along > 18f) {
                        m.latched = false
                        sounds.magOut(g.mechRate)
                        vibrate(12)
                    }
                    if (m.along > g.magH * 0.9f) {
                        // yuvadan çıktı: artık serbest
                        m.guided = false
                        m.x = magAnchorX()
                        m.y = magAnchorY() + m.along * g.gs
                        grabDX = x - m.x
                        grabDY = y - m.y
                    } else if (!m.latched && m.along <= 4f && m.maxAlong > 40f) {
                        seatMag(m)
                    }
                } else {
                    m.x = (x - grabDX).coerceIn(-100f, VW + 100f)
                    m.y = min(y - grabDY, restY())
                    // Yuvaya yaklaştıysa içine girer
                    val dx = m.x - magAnchorX()
                    val dy = m.y - magAnchorY()
                    if (!magInserted && abs(dx) < 70f && dy in -40f..(g.magH * 0.8f * g.gs)) {
                        m.guided = true
                        m.latched = false
                        m.along = max(0f, dy / g.gs)
                        m.maxAlong = max(m.along, 50f)
                    }
                }
            }
            GRAB_SHELL -> {
                val sh = heldShell ?: return
                sh.x = x - grabDX
                sh.y = min(y - grabDY, FLOOR_Y - 12f)
                if (abs(sh.x - loadPortX()) < 80f && abs(sh.y - loadPortY()) < 60f) loadShell(sh)
            }
        }
    }

    private fun endGrab() {
        when (grabType) {
            GRAB_HANDLE -> {
                if (handlePos > 0.05f) handleReturning = true else handlePos = 0f
            }
            GRAB_MAG -> {
                val m = heldMag
                if (m != null) {
                    m.held = false
                    if (m.guided) {
                        if (m.latched) {
                            // çekilmeden bırakıldı: yerinde kalsın
                            freeMags.remove(m)
                            magInserted = true
                            magRounds = m.rounds
                        } else if (m.along < 40f) seatMag(m)
                    }
                }
            }
            GRAB_SHELL -> heldShell?.held = false
        }
        grabType = GRAB_NONE
        grabPointer = -1
        heldMag = null
        heldShell = null
    }

    /** Kol/pompa en geriye geldi: namludaki fişek ya da boş kovan dışarı atılır. */
    private fun rackBackDone() {
        racked = true
        sounds.rackBack(g.mechRate)
        vibrate(18)
        if (chambered) {
            chambered = false
            ejectCase(live = true)
        } else if (spentInChamber) {
            spentInChamber = false
            ejectCase(live = false)
        }
    }

    /** Kol/pompa öne kapandı: şarjörden ya da tüpten fişek alınır. */
    private fun closeAction() {
        val wasRacked = racked
        racked = false
        if (!wasRacked && !boltLocked) {
            sounds.slideForward(g.mechRate * 1.1f)
            return
        }
        if (pump) {
            if (tube > 0 && !chambered) {
                tube--
                chambered = true
            }
        } else if (magInserted && magRounds > 0 && !chambered) {
            magRounds--
            chambered = true
        }
        boltLocked = false
        sounds.slideForward(g.mechRate)
        vibrate(22)
    }

    private fun seatMag(m: FreeMag) {
        freeMags.remove(m)
        magInserted = true
        magRounds = m.rounds
        sounds.magIn(g.mechRate)
        vibrate(30)
        angleVel += 18f
        if (heldMag === m) {
            heldMag = null
            grabType = GRAB_NONE
            grabPointer = -1
        }
    }

    private fun loadShell(sh: LooseShell) {
        if (tube >= g.mag) return
        loose.remove(sh)
        tube++
        sounds.magIn(1.5f)
        vibrate(15)
        heldShell = null
        grabType = GRAB_NONE
        grabPointer = -1
    }

    // ---------- Ateş ----------

    private fun tryFire(fromHold: Boolean) {
        if (grabType == GRAB_HANDLE || fireCooldown > 0f) return
        if (!chambered || handlePos > 0.05f) {
            if (fromHold) return
            sounds.click()
            vibrate(8)
            triggerPull = 1f
            fireCooldown = 0.2f
            return
        }
        chambered = false
        sounds.gunShot(g.kind)
        vibrate(if (g.kind == 2) 90 else 45)
        if (pump) {
            spentInChamber = true
        } else {
            if (magInserted && magRounds > 0) {
                magRounds--
                chambered = true
            } else {
                boltLocked = true
            }
            cycleAnim = 1f
        }
        flashTime = if (g.kind == 2) 0.09f else 0.06f
        flashSeed = Random.nextInt()
        angleVel -= g.kick * (0.85f + Random.nextFloat() * 0.3f)
        shiftVel -= g.push
        shake = if (g.kind == 2) 1.4f else 0.7f
        triggerPull = 1f
        fireCooldown = if (autoMode) g.fireDelay else max(0.08f, g.fireDelay)

        updateGunMatrix()
        if (!pump) ejectCase(live = false)
        val muzzle = mapLocal(g.muzzleX, LongGuns.BORE_Y)
        val ahead = mapLocal(g.muzzleX + 100f, LongGuns.BORE_Y)
        val dx = (ahead[0] - muzzle[0]) / (100f * g.gs)
        val dy = (ahead[1] - muzzle[1]) / (100f * g.gs)
        repeat(if (g.kind == 2) 12 else 6) {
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
        while (smokes.size > 120) smokes.removeAt(0)
    }

    private fun ejectCase(live: Boolean) {
        updateGunMatrix()
        val port = mapLocal(g.portX, g.portY)
        val down = g.kind == 3
        shells.add(
            Shell(
                port[0], port[1],
                if (down) 60f + Random.nextFloat() * 120f else -200f + Random.nextFloat() * 260f,
                if (down) 200f else (if (live) -700f else -950f) - Random.nextFloat() * 350f,
                Random.nextFloat() * 360f,
                (if (Random.nextBoolean()) 1 else -1) * (900f + Random.nextFloat() * 700f),
                live
            )
        )
        if (shells.size > 60) shells.removeAt(0)
    }

    // ---------- Güncelleme ----------

    private fun update(dt: Float) {
        elapsed += dt
        fireCooldown -= dt
        if (autoMode && triggerHeld) tryFire(fromHold = true)

        var rest = dt
        while (rest > 0f) {
            val h = min(rest, 1f / 240f)
            angleVel += (-260f * angle - 20f * angleVel) * h
            angle += angleVel * h
            shiftVel += (-380f * shift - 32f * shiftVel) * h
            shift += shiftVel * h
            rest -= h
        }
        if (abs(angle) < 0.01f && abs(angleVel) < 0.05f) { angle = 0f; angleVel = 0f }
        if (abs(shift) < 0.01f && abs(shiftVel) < 0.05f) { shift = 0f; shiftVel = 0f }

        // Bırakılan kurma kolu yayla öne döner (pompa elle itilir ama bırakılınca da kapanır)
        if (handleReturning) {
            handlePos -= dt / (if (pump) 0.12f else 0.06f)
            if (handlePos <= 0f) {
                handlePos = 0f
                handleReturning = false
                closeAction()
            }
        }
        cycleAnim = max(0f, cycleAnim - dt / 0.05f)
        flashTime -= dt
        shake *= exp(-dt * 18f)
        triggerPull = if (triggerHeld) triggerPull else (triggerPull - dt * 8f).coerceAtLeast(0f)

        updateMags(dt)
        updateLoose(dt)
        updateShells(dt)
        updateSmoke(dt)
    }

    private fun updateMags(dt: Float) {
        if (!hasMag) return
        val iter = freeMags.iterator()
        while (iter.hasNext()) {
            val m = iter.next()
            m.appear = min(1f, m.appear + dt * 3f)
            if (m.held) continue
            if (m.guided) {
                m.vy += 2600f * dt
                m.along += m.vy * dt / g.gs
                if (m.along > g.magH * 0.9f) {
                    m.guided = false
                    m.x = magAnchorX()
                    m.y = magAnchorY() + m.along * g.gs
                }
            } else {
                m.vy += 2600f * dt
                m.y += m.vy * dt
                if (m.y >= restY()) {
                    m.y = restY()
                    if (m.vy > 300f) {
                        sounds.magDrop(min(1f, m.vy / 1600f))
                        m.vy = -m.vy * 0.2f
                    } else m.vy = 0f
                }
            }
            if (m.rounds == 0 && !m.guided && m.y >= restY() && m.vy == 0f) {
                m.restTime += dt
                if (m.restTime > 3f) iter.remove()
            }
        }
        if (freeMags.none { it.rounds == g.mag }) {
            freeMags.add(0, FreeMag(spareX(), restY(), g.mag).apply { appear = 0f })
        }
        while (freeMags.size > 4) {
            val old = freeMags.firstOrNull { !it.held && !it.guided } ?: break
            freeMags.remove(old)
        }
    }

    private fun updateLoose(dt: Float) {
        if (!pump) return
        for (sh in loose) {
            sh.appear = min(1f, sh.appear + dt * 3f)
            if (sh.held) continue
            if (sh.y < FLOOR_Y - 12f) {
                sh.vy += 2600f * dt
                sh.y = min(FLOOR_Y - 12f, sh.y + sh.vy * dt)
            } else sh.vy = 0f
        }
        // Yerde her zaman en az 4 fişek dursun
        while (loose.size < 4) {
            var x = 1060f
            while (loose.any { abs(it.x - x) < 60f && !it.held }) x += 95f
            loose.add(0, LooseShell(min(x, 1500f), FLOOR_Y - 12f))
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
            if (s.y > FLOOR_Y - 8f && s.vy > 0f) {
                s.y = FLOOR_Y - 8f
                if (s.vy > 160f) {
                    if (s.bounces == 0) {
                        val v = 0.45f + min(0.45f, s.vy / 3000f)
                        sounds.casing(v, if (pump) 0.6f else if (g.kind == 3) 0.85f else 0.95f)
                    }
                    s.vy = -s.vy * 0.33f
                    s.vx += (Random.nextFloat() - 0.5f) * 120f
                    s.vx *= 0.6f
                    s.vr *= 0.5f
                    s.bounces++
                } else {
                    s.vy = 0f
                    s.vx *= 0.85f
                    s.vr *= 0.85f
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
        gunMatrix.setScale(g.gs, g.gs)
        gunMatrix.postTranslate(g.gunX + shift, g.gunY)
        gunMatrix.postRotate(angle, g.gunX + g.pivotX * g.gs, g.gunY + g.pivotY * g.gs)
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
        val sx = (Random.nextFloat() - 0.5f) * 20f * shake * scale
        val sy = (Random.nextFloat() - 0.5f) * 20f * shake * scale
        canvas.save()
        canvas.translate(offX + sx, offY + sy)
        canvas.scale(scale, scale)
        drawRange(canvas)
        drawSmoke(canvas)
        drawGun(canvas)
        for (m in freeMags) if (!m.guided) drawLooseMag(canvas, m)
        for (sh in loose) drawLooseShell(canvas, sh)
        drawShells(canvas)
        canvas.restore()

        if (flashTime > 0f) {
            val p = flashTime / 0.07f
            canvas.drawColor(Color.argb((50 * min(1f, p)).toInt(), 255, 190, 90))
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
    }

    private fun part(c: Canvas, p: Path, paint: Paint) {
        c.drawPath(p, paint)
        c.drawPath(p, outline)
    }

    private fun box(c: Canvas, l: Float, t: Float, r: Float, b: Float, rad: Float, paint: Paint) {
        c.drawRoundRect(l, t, r, b, rad, rad, paint)
        c.drawRoundRect(l, t, r, b, rad, rad, outline)
    }

    private fun drawGun(c: Canvas) {
        c.save()
        c.concat(gunMatrix)
        // Yuvadaki şarjörler gövdenin arkasında kalır
        if (hasMag) {
            for (m in freeMags) {
                if (!m.guided) continue
                c.save()
                c.translate(0f, m.along)
                drawMag(c, m.rounds)
                c.restore()
            }
            if (magInserted) drawMag(c, magRounds)
        }
        when (g.kind) {
            0 -> drawSmg(c)
            1 -> drawRifle(c)
            2 -> drawShotgun(c)
            else -> drawLmg(c)
        }
        if (flashTime > 0f) drawFlash(c, g.muzzleX, LongGuns.BORE_Y)
        c.restore()
    }

    private fun triggerAndGuard(c: Canvas, x0: Float, y0: Float) {
        path.reset()
        path.moveTo(x0, y0)
        path.lineTo(x0, y0 + 40f)
        path.quadTo(x0 + 6f, y0 + 62f, x0 + 40f, y0 + 62f)
        path.lineTo(x0 + 100f, y0 + 62f)
        path.quadTo(x0 + 120f, y0 + 58f, x0 + 122f, y0)
        c.drawPath(path, guard)
        c.save()
        c.rotate(triggerPull * 16f, x0 + 50f, y0)
        path.reset()
        path.moveTo(x0 + 50f, y0)
        path.quadTo(x0 + 64f, y0 + 26f, x0 + 46f, y0 + 48f)
        c.drawPath(path, triggerPaint)
        c.restore()
    }

    private fun boltInPort(c: Canvas, l: Float, t: Float, r: Float, b: Float) {
        // Fişek atma yuvası: atışta ve kurma kolu çekilince içindeki kilit geri gider
        c.drawRoundRect(l, t, r, b, 4f, 4f, dark)
        val back = max(max(handlePos, cycleAnim), if (boltLocked) 1f else 0f)
        val w = r - l
        c.drawRect(l + 4f + back * w * 0.75f, t + 4f, r - 4f + back * w * 0.0f, b - 4f, mid)
        if (back > 0.5f && chambered) {
            c.save()
            c.translate(l + 10f, (t + b) / 2f)
            drawCartridge(c, 0.9f)
            c.restore()
        }
    }

    // ----- HM-9 hafif makineli -----
    private fun drawSmg(c: Canvas) {
        // Katlanır tel dipçik
        c.drawLine(400f, 312f, 228f, 312f, rod)
        c.drawLine(400f, 392f, 236f, 400f, rod)
        box(c, 205f, 296f, 238f, 428f, 10f, poly)
        // Tabanca kabzası
        path.reset()
        path.moveTo(555f, 380f); path.lineTo(645f, 380f); path.lineTo(628f, 560f)
        path.quadTo(625f, 575f, 610f, 575f); path.lineTo(565f, 575f); path.quadTo(548f, 575f, 548f, 560f); path.close()
        part(c, path, poly)
        for (k in 0 until 6) c.drawLine(560f, 420f + k * 24f, 628f, 420f + k * 24f, edge)
        triggerAndGuard(c, 650f, 385f)
        // Gövde
        box(c, 385f, 282f, 870f, 388f, 26f, metal)
        c.drawLine(400f, 288f, 860f, 288f, edge)
        box(c, 430f, 262f, 470f, 284f, 6f, dark)   // arka gez
        boltInPort(c, 700f, 296f, 790f, 330f)
        c.drawText("HM-9  9×19", 470f, 370f, engrave)
        // Kurma kolu kanalı ve kol
        box(c, 860f, 286f, 1010f, 314f, 10f, metal)
        c.drawRect(880f, 296f, 1000f, 304f, dark)
        val hx = g.handleX - handlePos * g.handleTravel
        box(c, hx - 10f, 268f, hx + 12f, 300f, 6f, poly)
        c.drawCircle(hx + 2f, 262f, 13f, poly)
        // Ön kabza ve namlu
        path.reset()
        path.moveTo(862f, 318f); path.lineTo(1060f, 318f); path.lineTo(1060f, 372f)
        path.quadTo(1040f, 410f, 990f, 405f); path.lineTo(880f, 400f); path.quadTo(862f, 398f, 862f, 380f); path.close()
        part(c, path, poly)
        for (k in 0 until 5) box(c, 890f + k * 32f, 345f, 908f + k * 32f, 380f, 6f, dark)
        box(c, 1060f, 318f, 1128f, 342f, 4f, barrelPaint)
        box(c, 1118f, 310f, 1142f, 350f, 5f, metal)
        box(c, 1028f, 268f, 1048f, 318f, 4f, metal)  // arpacık
    }

    // ----- OT-556 piyade tüfeği -----
    private fun drawRifle(c: Canvas) {
        // Dipçik
        path.reset()
        path.moveTo(425f, 300f); path.lineTo(175f, 318f); path.lineTo(130f, 322f)
        path.lineTo(128f, 470f); path.lineTo(175f, 470f); path.lineTo(280f, 410f); path.lineTo(425f, 398f); path.close()
        part(c, path, poly)
        box(c, 120f, 316f, 140f, 476f, 6f, dark)   // lastik
        c.drawLine(190f, 324f, 410f, 308f, edge)
        // Kabza
        path.reset()
        path.moveTo(548f, 405f); path.lineTo(628f, 405f); path.lineTo(612f, 580f)
        path.quadTo(608f, 595f, 592f, 593f); path.lineTo(552f, 588f); path.quadTo(536f, 585f, 538f, 570f); path.close()
        part(c, path, poly)
        triggerAndGuard(c, 640f, 410f)
        // Alt gövde ve şarjör yuvası
        path.reset()
        path.moveTo(420f, 335f); path.lineTo(820f, 335f); path.lineTo(820f, 410f); path.lineTo(805f, 440f)
        path.lineTo(712f, 440f); path.lineTo(700f, 410f); path.lineTo(460f, 410f); path.quadTo(420f, 405f, 420f, 380f); path.close()
        part(c, path, metal)
        // Üst gövde ve ray
        box(c, 420f, 280f, 830f, 345f, 8f, metal)
        c.drawLine(430f, 286f, 820f, 286f, edge)
        box(c, 430f, 262f, 1160f, 282f, 3f, dark)
        var x = 440f
        while (x < 1150f) {
            c.drawRect(x, 264f, x + 9f, 272f, mid)
            x += 18f
        }
        boltInPort(c, 600f, 300f, 700f, 336f)
        c.drawText("OT-556  5.56", 470f, 395f, engrave)
        box(c, 455f, 230f, 495f, 262f, 5f, metal)   // arka gez
        box(c, 1110f, 236f, 1140f, 262f, 5f, metal)  // ön gez
        // Kurma kolu (T kol, en arkada)
        val hx = g.handleX - handlePos * g.handleTravel
        box(c, hx - 30f, 282f, hx + 26f, 298f, 5f, poly)
        box(c, hx - 34f, 274f, hx - 18f, 304f, 4f, poly)
        // Ön kabza
        box(c, 830f, 286f, 1182f, 384f, 10f, poly)
        for (k in 0 until 6) box(c, 860f + k * 52f, 344f, 896f + k * 52f, 362f, 6f, dark)
        c.drawLine(840f, 292f, 1172f, 292f, edge)
        // Namlu ve alev gizleyici
        box(c, 1182f, 318f, 1365f, 342f, 4f, barrelPaint)
        box(c, 1250f, 306f, 1280f, 352f, 4f, metal)   // gaz bloğu
        box(c, 1360f, 312f, 1422f, 348f, 5f, metal)
        for (k in 0 until 3) c.drawRect(1372f + k * 16f, 316f, 1380f + k * 16f, 344f, dark)
    }

    // ----- PM-12 pompalı -----
    private fun drawShotgun(c: Canvas) {
        // Ahşap dipçik
        path.reset()
        path.moveTo(455f, 300f); path.lineTo(250f, 322f); path.lineTo(110f, 335f)
        path.lineTo(100f, 470f); path.lineTo(150f, 472f); path.quadTo(300f, 440f, 360f, 420f)
        path.quadTo(420f, 400f, 455f, 398f); path.close()
        part(c, path, wood)
        for (k in 0 until 5) {
            path.reset()
            path.moveTo(130f, 360f + k * 20f)
            path.quadTo(280f, 345f + k * 14f, 445f, 318f + k * 16f)
            c.drawPath(path, grain)
        }
        box(c, 96f, 330f, 116f, 476f, 6f, dark)
        triggerAndGuard(c, 500f, 398f)
        // Gövde
        box(c, 450f, 282f, 725f, 400f, 12f, metal)
        c.drawLine(462f, 288f, 715f, 288f, edge)
        c.drawRoundRect(560f, 302f, 690f, 336f, 4f, 4f, dark)  // atma yuvası
        if (handlePos > 0.3f || spentInChamber || chambered) {
            c.save()
            c.translate(575f, 319f)
            val sp = spentInChamber && handlePos < 0.5f
            drawShotShell(c, 0.85f, if (sp) hullSpent else hull)
            c.restore()
        }
        box(c, 560f, 396f, 690f, 406f, 3f, dark)  // doldurma yuvası
        c.drawText("PM-12  12 GA", 470f, 380f, engrave)
        // Namlu ve tüp
        box(c, 722f, 308f, 1460f, 342f, 6f, barrelPaint)
        box(c, 722f, 346f, 1335f, 382f, 8f, metal)
        box(c, 1330f, 342f, 1352f, 386f, 6f, metal)
        c.drawCircle(1448f, 302f, 6f, brassFlat)   // arpacık boncuğu
        // Kayan ön kabza (pompa)
        val px = -handlePos * g.handleTravel
        path.reset()
        path.moveTo(820f + px, 344f); path.lineTo(1060f + px, 344f); path.quadTo(1072f + px, 372f, 1060f + px, 402f)
        path.lineTo(820f + px, 402f); path.quadTo(808f + px, 372f, 820f + px, 344f); path.close()
        part(c, path, wood)
        for (k in 0 until 9) c.drawLine(845f + px + k * 24f, 352f, 845f + px + k * 24f, 394f, grain)
    }

    // ----- AM-7 ağır makineli -----
    private fun drawLmg(c: Canvas) {
        // Dipçik
        path.reset()
        path.moveTo(385f, 300f); path.lineTo(150f, 320f); path.lineTo(90f, 328f)
        path.lineTo(86f, 470f); path.lineTo(140f, 472f); path.lineTo(385f, 412f); path.close()
        part(c, path, poly)
        box(c, 78f, 322f, 98f, 478f, 6f, dark)
        // Kabza
        path.reset()
        path.moveTo(508f, 405f); path.lineTo(590f, 405f); path.lineTo(575f, 580f)
        path.quadTo(570f, 594f, 555f, 592f); path.lineTo(515f, 588f); path.quadTo(500f, 585f, 502f, 570f); path.close()
        part(c, path, poly)
        triggerAndGuard(c, 600f, 410f)
        // Büyük gövde, kapak ve taşıma kolu
        box(c, 380f, 270f, 885f, 412f, 10f, metal)
        c.drawLine(392f, 278f, 875f, 278f, edge)
        box(c, 440f, 252f, 830f, 274f, 6f, metal)
        for (k in 0 until 8) c.drawLine(460f + k * 46f, 256f, 460f + k * 46f, 270f, outline)
        path.reset()
        path.moveTo(760f, 252f); path.lineTo(780f, 214f); path.lineTo(890f, 214f); path.lineTo(905f, 252f)
        c.drawPath(path, rod)
        // Fişek kayışı gövdeye girer
        if (magInserted && magRounds > 0) {
            for (k in 0 until 3) {
                c.save()
                c.translate(700f + k * 6f, 400f - k * 10f)
                c.rotate(-90f)
                drawCartridge(c, 0.8f)
                c.restore()
            }
        }
        c.drawRoundRect(560f, 392f, 640f, 412f, 4f, 4f, dark)  // aşağı atma yuvası
        c.drawText("AM-7  7.62", 420f, 390f, engrave)
        // Kurma kolu (sağ yanda)
        val hx = g.handleX - handlePos * g.handleTravel
        c.drawRect(700f, 374f, 870f, 386f, dark)
        box(c, hx - 14f, 362f, hx + 14f, 398f, 6f, poly)
        // Soğutma kılıfı, kalın namlu, alev gizleyici
        box(c, 885f, 296f, 1160f, 368f, 10f, metal)
        for (k in 0 until 7) c.drawCircle(915f + k * 36f, 332f, 9f, dark)
        box(c, 1160f, 314f, 1445f, 346f, 5f, barrelPaint)
        box(c, 1440f, 308f, 1502f, 352f, 6f, metal)
        for (k in 0 until 3) c.drawRect(1452f + k * 16f, 312f, 1460f + k * 16f, 348f, dark)
        box(c, 1370f, 268f, 1392f, 314f, 4f, metal)  // ön gez
        // Katlı iki ayak
        c.drawLine(1180f, 352f, 1400f, 372f, rod)
        c.drawLine(1180f, 360f, 1390f, 386f, rod)
        c.drawCircle(1180f, 356f, 12f, metal)
    }

    /** Şarjör (silahın kendi ölçüsünde, takılı konumda). */
    private fun drawMag(c: Canvas, rounds: Int) {
        when (g.kind) {
            0 -> {
                path.reset()
                path.moveTo(780f, 385f); path.lineTo(840f, 385f); path.quadTo(850f, 500f, 885f, 612f)
                path.lineTo(825f, 626f); path.quadTo(792f, 506f, 780f, 385f); path.close()
                part(c, path, metal)
                c.drawLine(790f, 400f, 815f, 600f, edge)
                box(c, 820f, 608f, 892f, 632f, 6f, poly)
            }
            1 -> {
                path.reset()
                path.moveTo(720f, 410f); path.lineTo(800f, 410f); path.quadTo(812f, 532f, 852f, 645f)
                path.lineTo(774f, 662f); path.quadTo(736f, 540f, 720f, 410f); path.close()
                part(c, path, poly)
                for (k in 0 until 4) {
                    val t = 470f + k * 45f
                    c.drawLine(735f + (t - 410f) * 0.18f, t, 795f + (t - 410f) * 0.25f, t - 4f, edge)
                }
                box(c, 770f, 642f, 858f, 668f, 6f, dark)
            }
            else -> {
                box(c, 640f, 410f, 800f, 610f, 10f, olive)
                box(c, 650f, 400f, 790f, 418f, 4f, olive)
                c.drawLine(650f, 500f, 790f, 500f, outline)
                box(c, 700f, 580f, 740f, 596f, 6f, dark)
                c.drawText("${rounds}", 690f, 470f, engrave)
            }
        }
        if (rounds > 0 && g.kind != 3) {
            c.save()
            c.translate(g.magX - 28f, g.magTopY - 4f)
            drawCartridge(c, 0.9f)
            c.restore()
        }
    }

    private fun drawCartridge(c: Canvas, s: Float) {
        c.save()
        c.scale(s, s)
        val long = g.kind == 1 || g.kind == 3
        val len = if (long) 60f else 40f
        c.drawRoundRect(0f, -7f, len, 7f, 2f, 2f, brass)
        c.drawRect(0f, -7f, 4f, 7f, brassDark)
        c.drawOval(len - 14f, -6f, len + 18f, 6f, copper)
        c.drawRect(len - 14f, -7f, len, 7f, brass)
        c.restore()
    }

    private fun drawShotShell(c: Canvas, s: Float, body: Paint) {
        c.save()
        c.scale(s, s)
        c.drawRoundRect(0f, -10f, 70f, 10f, 3f, 3f, body)
        c.drawRect(0f, -10f, 16f, 10f, brass)
        c.drawRect(0f, -11f, 4f, 11f, brassDark)
        c.restore()
    }

    private fun drawLooseMag(c: Canvas, m: FreeMag) {
        c.save()
        c.translate(m.x, m.y)
        c.scale(g.gs, g.gs)
        c.translate(-g.magX, -g.magTopY)
        val fade = m.appear * (if (m.restTime > 2f) (3f - m.restTime) else 1f)
        if (fade < 1f) {
            c.saveLayerAlpha(g.magX - 200f, g.magTopY - 60f, g.magX + 300f, g.magTopY + g.magH + 80f, (fade * 255).toInt().coerceIn(0, 255))
            drawMag(c, m.rounds)
            c.restore()
        } else drawMag(c, m.rounds)
        c.restore()
    }

    private fun drawLooseShell(c: Canvas, sh: LooseShell) {
        c.save()
        c.translate(sh.x - 35f, sh.y)
        if (sh.appear < 1f) {
            c.saveLayerAlpha(-5f, -15f, 80f, 15f, (sh.appear * 255).toInt())
            drawShotShell(c, 1f, hull)
            c.restore()
        } else drawShotShell(c, 1f, hull)
        c.restore()
    }

    private fun drawFlash(c: Canvas, cx: Float, cy: Float) {
        val s = (flashTime / 0.07f).coerceIn(0f, 1f)
        val big = if (g.kind == 2) 1.5f else if (g.kind == 0) 0.75f else 1f
        val rnd = Random(flashSeed)
        flashPaint.shader = RadialGradient(
            cx + 40f, cy, (240f * s + 30f) * big,
            intArrayOf(
                Color.argb(255, 255, 255, 235), Color.argb(230, 255, 214, 110),
                Color.argb(160, 255, 130, 20), Color.argb(0, 255, 90, 0)
            ),
            floatArrayOf(0f, 0.25f, 0.6f, 1f), Shader.TileMode.CLAMP
        )
        flashPath.reset()
        val spikes = 9
        for (k in 0..spikes * 2) {
            val a = (-80f + k * (160f / (spikes * 2))) * (PI.toFloat() / 180f)
            val r = (if (k % 2 == 0) (90f + rnd.nextFloat() * 160f) * s + 20f else (26f + rnd.nextFloat() * 16f) * s) * big
            val px = cx + cos(a) * r
            val py = cy + sin(a) * r * 0.7f
            if (k == 0) flashPath.moveTo(px, py) else flashPath.lineTo(px, py)
        }
        flashPath.close()
        c.drawPath(flashPath, flashPaint)
        c.drawCircle(cx + 30f, cy, (65f * s + 10f) * big, flashPaint)
    }

    private fun drawShells(c: Canvas) {
        for (s in shells) {
            val alpha = if (s.life > 7f) ((8f - s.life) * 255).toInt().coerceIn(0, 255) else 255
            c.save()
            c.translate(s.x, s.y)
            c.rotate(s.rot)
            if (alpha < 255) c.saveLayerAlpha(-50f, -20f, 60f, 20f, alpha)
            if (pump) {
                c.translate(-30f, 0f)
                drawShotShell(c, 0.85f, if (s.live) hull else hullSpent)
            } else if (s.live) {
                c.translate(-30f, 0f)
                drawCartridge(c, 0.9f)
            } else {
                val half = if (g.kind == 1 || g.kind == 3) 24f else 16f
                c.drawRoundRect(-half, -6f, half, 6f, 2.5f, 2.5f, brass)
                c.drawRect(-half, -6f, -half + 4f, 6f, brassDark)
                c.drawOval(half - 4f, -5f, half + 2f, 5f, brassDark)
            }
            if (alpha < 255) c.restore()
            c.restore()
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
        c.drawText(g.name, 200f, 70f, hudText)
        c.drawText(g.caliber, 200f, 108f, hudSmall)
        val by = 720f
        if (pump) {
            for (i in 0 until g.mag) {
                val x = 30f + i * 34f
                if (i < tube) {
                    c.save()
                    c.translate(x + 12f, by + 70f)
                    c.rotate(-90f)
                    drawShotShell(c, 0.9f, hull)
                    c.restore()
                } else c.drawRoundRect(x, by + 6f, x + 24f, by + 72f, 6f, 6f, spentPaint)
            }
            c.drawText("$tube + ${if (chambered) 1 else 0}", 30f, by + 125f, hudText)
        } else if (magInserted) {
            val show = min(g.mag, 30)
            val per = g.mag / show
            for (i in 0 until show) {
                val x = 30f + i * 14f
                val full = i * per < magRounds
                if (full) c.drawRoundRect(x, by + 20f, x + 9f, by + 72f, 3f, 3f, brassFlat)
                else c.drawRoundRect(x, by + 20f, x + 9f, by + 72f, 3f, 3f, spentPaint)
            }
            c.drawText("$magRounds + ${if (chambered) 1 else 0}", 30f, by + 125f, hudText)
        } else {
            c.drawText("Şarjör yok", 30f, by + 125f, hudText)
        }
        c.drawText(if (chambered) "Namlu: DOLU" else "Namlu: BOŞ", 30f, by + 165f, hudSmall)

        val hint = when {
            grabType != GRAB_NONE -> null
            pump && spentInChamber -> "Ön kabzayı tutup geri çek, sonra ileri it (pompala)"
            pump && !chambered && tube > 0 -> "Ön kabzayı geri çekip ileri it: fişek namluya girsin"
            pump && !chambered -> "Yerdeki kırmızı fişekleri alttaki doldurma yuvasına sürükle"
            !magInserted -> "Yerdeki dolu şarjörü tut, yuvaya yukarı doğru it"
            !chambered && magRounds > 0 -> "Kurma kolunu tut, sonuna kadar geri çek ve bırak"
            !chambered -> "Şarjör boş! Şarjörün dibinden tutup aşağı çek"
            else -> null
        }
        if (hint != null) {
            val blink = sin(elapsed * 5f) * 0.5f + 0.5f
            hintText.alpha = (150 + 105 * blink).toInt()
            c.drawText(hint, VW / 2f, 720f, hintText)
        }
        when (g.kind) {
            0, 1 -> drawButton(c, modeBtn, if (autoMode) "SERİ" else "TEK")
            3 -> drawButton(c, modeBtn, "SERİ")
        }
        drawButton(c, menuBtn, "GERİ")
    }

    private fun drawButton(c: Canvas, r: RectF, label: String) {
        c.drawRoundRect(r, 18f, 18f, btnFill)
        c.drawRoundRect(r, 18f, 18f, btnStroke)
        val ty = r.centerY() - (btnText.descent() + btnText.ascent()) / 2f
        c.drawText(label, r.centerX(), ty, btnText)
    }
}
