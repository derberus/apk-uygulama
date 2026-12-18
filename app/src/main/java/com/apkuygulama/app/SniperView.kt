package com.apkuygulama.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Keskin nişancı modu.
 *
 * Dünya, çatıdan bakılan bir şehir panoramasıdır. Her nesnenin bir uzaklığı (metre) vardır;
 * ekrandaki boyutu F / uzaklık oranıyla küçülür, uzaktaki nesneler ufuk çizgisine yaklaşır.
 * Panoramada 1 mil (uzaklığın binde biri) her mesafede 2 piksele denk gelir; dürbün bunu büyütür.
 */
@SuppressLint("ViewConstructor")
class SniperView(
    context: Context,
    private val sounds: Sounds,
    private val onMenu: () -> Unit
) : View(context) {

    companion object {
        const val PREFS = "nisanci"
        const val KEY_LEVEL = "level"
        const val KEY_GOLD = "gold"

        const val VW = 1600f
        const val VH = 900f
        const val F = 2000f
        const val HORIZON = 330f
        const val CAM_H = 28f
        const val WORLD_W = 3600f
        const val SCX = 800f
        const val SCY = 440f
        const val SCOPE_R = 390f
        const val BULLET_V = 850f
        const val MIN_Z = 4f
        const val MAX_Z = 14f
        const val MAX_AMMO = 5
        const val CAM_FLIGHT = 1.1f

        const val ST_BRIEF = 0
        const val ST_PLAY = 1
        const val ST_CAM = 2
        const val ST_RESULT = 3

        const val P_IDLE = 0
        const val P_WALK = 1
        const val P_PANIC = 2
        const val P_DEAD = 3
        const val P_GONE = 4

        const val HIT_NONE = 0
        const val HIT_SOLID = 1
        const val HIT_BODY = 2
        const val HIT_HEAD = 3

        const val K_PLAZA = 0
        const val K_STREET2 = 1
        const val K_WINDOW2 = 2
        const val K_ROOF2 = 3
        const val K_STREET1 = 4
        const val K_WINDOW1 = 5
        const val K_ROOF1 = 6

        const val D_ROW1 = 850f
        const val D_ROW2 = 560f

        fun groundY(d: Float) = HORIZON + CAM_H * F / d
    }

    // ================= Dünya nesneleri =================

    private abstract inner class Ent {
        abstract val depth: Float
        abstract fun left(): Float
        abstract fun right(): Float
        abstract fun draw(c: Canvas)
        open fun hit(px: Float, py: Float): Int = HIT_NONE
    }

    private inner class Skyline(rnd: Random) : Ent() {
        override val depth = 2500f
        private val rects = ArrayList<RectF>()
        private val color = haze(Color.rgb(110, 116, 128), depth)
        init {
            val s = F / depth
            val base = groundY(depth)
            var x = -40f
            while (x < WORLD_W + 40f) {
                val w = (20f + rnd.nextFloat() * 40f) * s
                val h = (35f + rnd.nextFloat() * 120f) * s
                rects.add(RectF(x, base - h, x + w, base + 2f))
                x += w + rnd.nextFloat() * 10f * s
            }
        }
        override fun left() = -1e6f
        override fun right() = 1e6f
        override fun draw(c: Canvas) {
            fill.color = color
            for (r in rects) if (r.right >= viewL && r.left <= viewR) c.drawRect(r, fill)
        }
    }

    private inner class Building(
        override val depth: Float, x: Float, wM: Float, hM: Float, baseColor: Int, rnd: Random
    ) : Ent() {
        val s = F / depth
        val rect: RectF
        val ledge: RectF
        val wins = ArrayList<RectF>()
        val lit = ArrayList<Boolean>()
        private val wall = haze(baseColor, depth)
        private val wallDark = haze(shade(baseColor, 0.72f), depth)
        private val glass = haze(Color.rgb(44, 56, 68), depth)
        private val litC = haze(Color.rgb(235, 205, 130), depth)
        private val frame = haze(shade(baseColor, 1.15f), depth)

        init {
            val w = wM * s
            val h = hM * s
            val base = groundY(depth)
            rect = RectF(x, base - h, x + w, base)
            ledge = RectF(x - 0.4f * s, base - h - 0.7f * s, x + w + 0.4f * s, base - h)
            val floors = (hM / 3.2f).toInt()
            val cols = ((wM - 1.2f) / 2.8f).toInt()
            val startX = x + ((wM - cols * 2.8f) / 2f + 0.7f) * s
            for (f in 0 until floors) {
                for (k in 0 until cols) {
                    val wx = startX + k * 2.8f * s
                    val fb = base - f * 3.2f * s
                    wins.add(RectF(wx, fb - 2.3f * s, wx + 1.4f * s, fb - 0.9f * s))
                    lit.add(rnd.nextFloat() < 0.18f)
                }
            }
        }

        fun floorBase(i: Int) = wins[i].bottom + 0.9f * s

        override fun left() = ledge.left
        override fun right() = ledge.right
        override fun draw(c: Canvas) {
            fill.color = wall
            c.drawRect(rect, fill)
            fill.color = wallDark
            c.drawRect(rect.right - rect.width() * 0.1f, rect.top, rect.right, rect.bottom, fill)
            c.drawRect(ledge, fill)
            val detailed = s * zoomNow > 1.2f
            for (i in wins.indices) {
                val r = wins[i]
                if (r.right < viewL || r.left > viewR || r.bottom < viewT || r.top > viewB) continue
                if (detailed) {
                    fill.color = frame
                    c.drawRect(r.left - 0.12f * s, r.top - 0.12f * s, r.right + 0.12f * s, r.bottom + 0.2f * s, fill)
                }
                fill.color = if (lit[i]) litC else glass
                c.drawRect(r, fill)
            }
        }
        override fun hit(px: Float, py: Float) =
            if (rect.contains(px, py) || ledge.contains(px, py)) HIT_SOLID else HIT_NONE
    }

    /** Bina sırasının önündeki sokak ve kaldırım. */
    private inner class Street(private val d: Float) : Ent() {
        override val depth = d - 1f
        private val asphalt = haze(Color.rgb(70, 72, 76), d)
        private val walk = haze(Color.rgb(150, 145, 138), d)
        private val mark = haze(Color.rgb(220, 215, 200), d)
        override fun left() = -1e6f
        override fun right() = 1e6f
        override fun draw(c: Canvas) {
            val top = groundY(d + 2f)
            fill.color = asphalt
            c.drawRect(viewL, top, viewR, groundY(d - 22f), fill)
            fill.color = walk
            c.drawRect(viewL, top, viewR, groundY(d - 3f), fill)
            val s = F / (d - 12f)
            val y = groundY(d - 12f)
            fill.color = mark
            var x = (viewL / (8f * s)).toInt() * 8f * s
            while (x < viewR) {
                c.drawRect(x, y - 0.06f * s, x + 3f * s, y + 0.06f * s, fill)
                x += 8f * s
            }
        }
    }

    /** En öndeki meydan. */
    private inner class Plaza : Ent() {
        override val depth = 352f
        private val paving = haze(Color.rgb(165, 155, 140), 320f)
        private val line = haze(Color.rgb(135, 126, 112), 320f)
        override fun left() = -1e6f
        override fun right() = 1e6f
        override fun draw(c: Canvas) {
            fill.color = paving
            c.drawRect(viewL, groundY(352f), viewR, groundY(286f), fill)
            fill.color = line
            var d = 345f
            while (d > 290f) {
                val y = groundY(d)
                c.drawRect(viewL, y, viewR, y + 0.05f * F / d, fill)
                d -= 6f
            }
        }
    }

    private inner class Tree(override val depth: Float, private val x: Float, rnd: Random) : Ent() {
        private val s = F / depth
        private val base = groundY(depth)
        private val r = (1.8f + rnd.nextFloat() * 0.8f) * s
        private val cy = base - 4.6f * s
        private val trunk = haze(Color.rgb(80, 60, 45), depth)
        private val leaf = haze(Color.rgb(60 + rnd.nextInt(30), 95 + rnd.nextInt(30), 50), depth)
        private val leafLight = haze(Color.rgb(95, 135, 70), depth)
        override fun left() = x - r
        override fun right() = x + r
        override fun draw(c: Canvas) {
            fill.color = trunk
            c.drawRect(x - 0.2f * s, base - 3.4f * s, x + 0.2f * s, base, fill)
            fill.color = leaf
            c.drawCircle(x, cy, r, fill)
            fill.color = leafLight
            c.drawCircle(x - r * 0.3f, cy - r * 0.3f, r * 0.45f, fill)
        }
        override fun hit(px: Float, py: Float): Int {
            if (hypot(px - x, py - cy) <= r) return HIT_SOLID
            if (abs(px - x) <= 0.2f * s && py in (base - 3.4f * s)..base) return HIT_SOLID
            return HIT_NONE
        }
    }

    private inner class Person(
        var x: Float, override val depth: Float, val footY: Float,
        private val jacket: Int, private val pants: Int, private val skin: Int,
        private val hair: Int, private val hat: Int, val isTarget: Boolean
    ) : Ent() {
        val s = F / depth
        var clip: RectF? = null
        var minX = 40f
        var maxX = WORLD_W - 40f
        var escMin = 20f
        var escMax = WORLD_W - 20f
        var canWalk = true
        var dir = if (Random.nextBoolean()) 1f else -1f
        var state = P_IDLE
        var stateT = Random.nextFloat() * 3f
        var phase = Random.nextFloat() * 6f
        var fall = 0f
        var fallDir = 1f
        var alertDelay = -1f
        var alertFromX = 0f
        val alive get() = state != P_DEAD && state != P_GONE
        val headY get() = footY - 1.66f * s

        override fun left() = x - 2f * s
        override fun right() = x + 2f * s

        fun update(dt: Float) {
            if (alertDelay > 0f) {
                alertDelay -= dt
                if (alertDelay <= 0f) panic()
            }
            when (state) {
                P_IDLE -> {
                    stateT -= dt
                    if (stateT <= 0f) {
                        if (canWalk) {
                            state = P_WALK
                            stateT = 3f + Random.nextFloat() * 6f
                            if (Random.nextFloat() < 0.5f) dir = -dir
                        } else stateT = 2f
                    }
                }
                P_WALK -> {
                    x += dir * 1.3f * s * dt
                    phase += dt * 7f
                    if (x < minX) { x = minX; dir = 1f }
                    if (x > maxX) { x = maxX; dir = -1f }
                    stateT -= dt
                    if (stateT <= 0f) {
                        state = P_IDLE
                        stateT = 1f + Random.nextFloat() * 3f
                    }
                }
                P_PANIC -> {
                    if (canWalk) {
                        x += dir * 4.5f * s * dt
                        phase += dt * 16f
                        if (x < escMin || x > escMax) state = P_GONE
                    } else {
                        stateT -= dt
                        if (stateT <= 0f) state = P_GONE
                    }
                }
                P_DEAD -> fall = min(1f, fall + dt * 2.5f)
            }
        }

        fun panic() {
            if (!alive) return
            state = P_PANIC
            stateT = 0.5f
            if (canWalk) dir = if (x < alertFromX) -1f else 1f
        }

        fun kill() {
            state = P_DEAD
            fall = 0f
            fallDir = if (Random.nextBoolean()) 1f else -1f
            alertDelay = -1f
        }

        override fun draw(c: Canvas) {
            if (state == P_GONE) return
            val cl = clip
            if (cl != null) {
                c.save()
                c.clipRect(cl)
            }
            c.save()
            c.translate(x, footY)
            if (state == P_DEAD) c.rotate(fall * 86f * fallDir)
            val moving = state == P_WALK || state == P_PANIC
            val sw = if (moving) sin(phase) * (if (state == P_PANIC) 0.45f else 0.3f) else 0f
            limb.color = pants
            limb.strokeWidth = 0.17f * s
            c.drawLine(0f, -0.88f * s, sw * s, 0f, limb)
            c.drawLine(0f, -0.88f * s, -sw * s, 0f, limb)
            fill.color = jacket
            c.drawRoundRect(-0.23f * s, -1.52f * s, 0.23f * s, -0.84f * s, 0.06f * s, 0.06f * s, fill)
            limb.color = jacket
            limb.strokeWidth = 0.12f * s
            c.drawLine(-0.2f * s, -1.45f * s, (-0.22f - sw * 0.6f) * s, -0.92f * s, limb)
            c.drawLine(0.2f * s, -1.45f * s, (0.22f + sw * 0.6f) * s, -0.92f * s, limb)
            fill.color = skin
            c.drawCircle(0f, -1.66f * s, 0.125f * s, fill)
            if (hat != 0) {
                fill.color = hat
                c.drawRect(-0.13f * s, -1.86f * s, 0.13f * s, -1.72f * s, fill)
                c.drawRect(-0.2f * s, -1.75f * s, 0.2f * s, -1.71f * s, fill)
            } else {
                fill.color = hair
                c.drawRect(-0.125f * s, -1.8f * s, 0.125f * s, -1.71f * s, fill)
            }
            c.restore()
            if (cl != null) c.restore()
        }

        override fun hit(px: Float, py: Float): Int {
            if (!alive) return HIT_NONE
            val cl = clip
            if (cl != null && !cl.contains(px, py)) return HIT_NONE
            val lx = (px - x) / s
            val ly = (py - footY) / s
            if (lx * lx + (ly + 1.66f) * (ly + 1.66f) <= 0.15f * 0.15f) return HIT_HEAD
            if (lx in -0.26f..0.26f && ly in -1.55f..-0.84f) return HIT_BODY
            if (lx in -0.24f..0.24f && ly in -0.88f..0f) return HIT_BODY
            return HIT_NONE
        }
    }

    private class Puff(var x: Float, var y: Float, var r: Float, val grow: Float, val color: Int) {
        var life = 0f
        val maxLife = 0.9f
    }

    // ================= Durum =================

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private var level = prefs.getInt(KEY_LEVEL, 1)
    private var gold = prefs.getInt(KEY_GOLD, 0)

    private val ents = ArrayList<Ent>()
    private val people = ArrayList<Person>()
    private val puffs = ArrayList<Puff>()
    private lateinit var target: Person
    private var targetKind = K_PLAZA
    private var wind = 0f
    private var assist = true
    private val briefLines = ArrayList<String>()

    private var state = ST_BRIEF
    private var scoped = false
    private var camX = 0f
    private var aimX = 0f
    private var aimY = 0f
    private var zoom = 8f
    private var zoomNow = 1f

    private var ammo = MAX_AMMO
    private var boltReady = true
    private var needBolt = false
    private var boltT = 0f
    private var boltClosed = true

    private var holdingBreath = false
    private var stamina = 1f
    private var swayAmp = 2f
    private var swayTime = 0f
    private var recoil = 0f

    private var pendingFail: String? = null
    private var failT = 0f

    // Mermi kamerası
    private var camT = 0f
    private var camFromX = 0f
    private var camFromY = 0f
    private var camToX = 0f
    private var camToY = 0f
    private var camZ0 = 8f
    private var camHead = false
    private var camImpactDone = false

    private var resultSuccess = false
    private var resultReason = ""
    private var resultReward = 0
    private var shotsFired = 0

    // Görünür alan (çizimde ekran dışını atlamak için)
    private var viewL = 0f
    private var viewR = VW
    private var viewT = 0f
    private var viewB = VH

    private var scale = 1f
    private var offX = 0f
    private var offY = 0f
    private var lastNanos = 0L

    private var dragId = -1
    private var lastX = 0f
    private var lastY = 0f
    private var breathId = -1
    private var zoomId = -1

    // ================= Düğmeler =================
    private val menuBtn = RectF(20f, 20f, 180f, 85f)
    private val scopeBtn = RectF(1350f, 770f, 1580f, 870f)
    private val exitBtn = RectF(1440f, 20f, 1580f, 90f)
    private val fireX = 1440f
    private val fireY = 730f
    private val fireR = 95f
    private val boltBtn = RectF(1150f, 780f, 1320f, 865f)
    private val breathBtn = RectF(30f, 770f, 250f, 865f)
    private val zoomRect = RectF(1490f, 150f, 1570f, 560f)
    private val startBtn = RectF(650f, 680f, 950f, 770f)
    private val resultMain = RectF(560f, 560f, 1040f, 650f)
    private val resultMenu = RectF(650f, 675f, 950f, 750f)

    // ================= Boyalar =================
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val limb = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val skyPaint = Paint().apply {
        shader = LinearGradient(
            0f, -300f, 0f, HORIZON,
            intArrayOf(Color.rgb(52, 92, 150), Color.rgb(120, 160, 205), Color.rgb(230, 205, 175)),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
    }
    private val sunPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            2700f, 170f, 220f,
            intArrayOf(Color.argb(255, 255, 250, 225), Color.argb(120, 255, 220, 160), Color.argb(0, 255, 200, 150)),
            floatArrayOf(0f, 0.15f, 1f), Shader.TileMode.CLAMP
        )
    }
    private val groundPaint = Paint().apply { color = haze(Color.rgb(98, 95, 90), 400f) }
    private val parapetPaint = Paint().apply {
        shader = LinearGradient(0f, 790f, 0f, 900f, Color.rgb(120, 116, 110), Color.rgb(60, 58, 55), Shader.TileMode.CLAMP)
    }
    private val black = Paint().apply { color = Color.BLACK }
    private val reticle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(10, 10, 10); strokeWidth = 2f }
    private val reticleThick = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(10, 10, 10); strokeWidth = 7f }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(25, 26, 28); style = Paint.Style.STROKE; strokeWidth = 16f
    }
    private val lensPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            SCX, SCY, SCOPE_R,
            intArrayOf(Color.argb(0, 0, 0, 0), Color.argb(0, 0, 0, 0), Color.argb(200, 0, 0, 0)),
            floatArrayOf(0f, 0.78f, 1f), Shader.TileMode.CLAMP
        )
    }
    private val assistPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 40, 30) }
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 50, 40) }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 34f; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val textCenter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 34f; textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val textBody = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(215, 220, 225); textSize = 32f
    }
    private val bigText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 72f; textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val panel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(225, 18, 20, 24) }
    private val btnFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(210, 32, 35, 40) }
    private val btnHot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(230, 170, 40, 30) }
    private val btnGreen = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(230, 40, 130, 60) }
    private val btnStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 3f
    }
    private val bulletPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(200, 170, 90) }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    private val scopeClip = Path().apply { addCircle(SCX, SCY, SCOPE_R, Path.Direction.CW) }
    private val scopeMask = Path().apply {
        fillType = Path.FillType.EVEN_ODD
        addRect(-50f, -50f, VW + 50f, VH + 50f, Path.Direction.CW)
        addCircle(SCX, SCY, SCOPE_R, Path.Direction.CW)
    }
    private val triPath = Path()

    init {
        buildMission()
    }

    fun pause() {
        holdingBreath = false
        dragId = -1
        breathId = -1
        zoomId = -1
        lastNanos = 0L
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        scale = min(w / VW, h / VH)
        offX = (w - VW * scale) / 2f
        offY = (h - VH * scale) / 2f
    }

    // ================= Görev kurulumu =================

    private fun buildMission() {
        val rnd = Random(level * 7919 + 13)
        ents.clear()
        people.clear()
        puffs.clear()
        state = ST_BRIEF
        scoped = false
        ammo = MAX_AMMO
        boltReady = true
        needBolt = false
        boltT = 0f
        pendingFail = null
        stamina = 1f
        shotsFired = 0
        assist = level <= 3

        val windMax = min(1f + level * 0.7f, 9f)
        wind = (if (rnd.nextBoolean()) 1f else -1f) * (0.3f + rnd.nextFloat() * 0.7f) * windMax

        ents.add(Skyline(rnd))
        val row1 = makeRow(rnd, D_ROW1, 14f, 30f, 25f, 60f, 0f, 6f)
        val row2 = makeRow(rnd, D_ROW2, 12f, 28f, 15f, 45f, 4f, 30f)
        ents.addAll(row1)
        ents.add(Street(D_ROW1))
        ents.addAll(row2)
        ents.add(Street(D_ROW2))
        ents.add(Plaza())
        var tx = 40f
        while (tx < WORLD_W) {
            val d = 330f + rnd.nextFloat() * 15f
            ents.add(Tree(d, tx, rnd))
            tx += (20f + rnd.nextFloat() * 25f) * F / d
        }

        val kinds = intArrayOf(K_PLAZA, K_PLAZA, K_STREET2, K_STREET2, K_WINDOW2, K_ROOF2, K_STREET1, K_WINDOW1, K_ROOF1)
        val nCiv = min(10 + level * 2, 32)
        repeat(nCiv) {
            val p = spawnPerson(rnd, kinds[rnd.nextInt(kinds.size)], row1, row2, false)
            if (p != null) people.add(p)
        }

        targetKind = when (level) {
            1 -> K_PLAZA
            2 -> K_PLAZA
            3 -> K_STREET2
            4 -> K_WINDOW2
            5 -> K_ROOF2
            6 -> K_STREET1
            7 -> K_WINDOW1
            else -> intArrayOf(K_STREET2, K_WINDOW2, K_ROOF2, K_STREET1, K_WINDOW1, K_ROOF1)[rnd.nextInt(6)]
        }
        var placed: Person? = null
        for (attempt in 0 until 80) {
            val p = spawnPerson(rnd, targetKind, row1, row2, true) ?: continue
            if (occluded(p.x, p.headY, p.depth)) continue
            if (p.canWalk) {
                // Hedef yalnızca görünür kaldığı bölümde dolaşır
                var a = p.x
                var b = p.x
                while (a > 40f && !occluded(a - 2f, p.headY, p.depth)) a -= 2f
                while (b < WORLD_W - 40f && !occluded(b + 2f, p.headY, p.depth)) b += 2f
                if (b - a < 6f * p.s) continue
                p.minX = a + p.s
                p.maxX = b - p.s
            }
            if (level == 1) p.canWalk = false
            placed = p
            break
        }
        target = placed ?: Person(
            WORLD_W / 2f, 320f, groundY(320f), Color.rgb(200, 30, 30), Color.rgb(40, 40, 45),
            Color.rgb(225, 185, 150), Color.rgb(30, 25, 20), Color.rgb(15, 15, 15), true
        ).also { targetKind = K_PLAZA }
        people.add(target)
        ents.addAll(people)
        ents.sortByDescending { it.depth }

        camX = clampCam(target.x - VW / 2f + (rnd.nextFloat() * 2f - 1f) * 500f)
        aimX = camX + VW / 2f
        aimY = 380f

        val where = when (targetKind) {
            K_PLAZA -> "öndeki meydanda"
            K_STREET2 -> "ortadaki sokakta"
            K_WINDOW2 -> "ortadaki binalardan birinin penceresinde"
            K_ROOF2 -> "ortadaki binalardan birinin çatısında"
            K_STREET1 -> "arka sokakta"
            K_WINDOW1 -> "arka binalardan birinin penceresinde"
            else -> "arka binalardan birinin çatısında"
        }
        briefLines.clear()
        briefLines.add("Hedef: kırmızı ceketli, siyah şapkalı adam.")
        briefLines.add("Konum: $where.")
        briefLines.add("Mesafe: yaklaşık ${(target.depth / 10f).roundToInt() * 10} m")
        briefLines.add("Rüzgâr: ${fmt1(abs(wind))} m/s ${if (wind > 0) "sağa →" else "← sola"}")
        briefLines.add("Mermi: $MAX_AMMO.  Sivil vurursan görev biter.")
        if (assist) {
            briefLines.add("İpucu: Dürbündeki kırmızı nokta merminin gideceği yeri gösterir.")
        } else {
            briefLines.add("İpucu: Mermi düşer ve rüzgârla kayar; nişangâhı ona göre kaydır.")
        }
    }

    private fun makeRow(
        rnd: Random, d: Float, wMin: Float, wMax: Float, hMin: Float, hMax: Float, gMin: Float, gMax: Float
    ): ArrayList<Building> {
        val list = ArrayList<Building>()
        val s = F / d
        val palette = intArrayOf(
            Color.rgb(150, 140, 128), Color.rgb(122, 110, 100), Color.rgb(172, 162, 150),
            Color.rgb(128, 84, 70), Color.rgb(94, 100, 110), Color.rgb(185, 175, 155)
        )
        var x = -30f + rnd.nextFloat() * 20f
        while (x < WORLD_W + 20f) {
            val wM = wMin + rnd.nextFloat() * (wMax - wMin)
            val hM = hMin + rnd.nextFloat() * (hMax - hMin)
            list.add(Building(d, x, wM, hM, palette[rnd.nextInt(palette.size)], rnd))
            x += (wM + gMin + rnd.nextFloat() * (gMax - gMin)) * s
        }
        return list
    }

    private fun spawnPerson(
        rnd: Random, kind: Int, row1: List<Building>, row2: List<Building>, isTarget: Boolean
    ): Person? {
        val jackets = intArrayOf(
            Color.rgb(40, 60, 110), Color.rgb(60, 90, 60), Color.rgb(90, 90, 95), Color.rgb(120, 90, 60),
            Color.rgb(200, 190, 160), Color.rgb(30, 30, 35), Color.rgb(230, 230, 230), Color.rgb(210, 170, 40),
            Color.rgb(70, 120, 150), Color.rgb(100, 60, 110)
        )
        val skins = intArrayOf(Color.rgb(235, 200, 170), Color.rgb(210, 165, 125), Color.rgb(160, 110, 75), Color.rgb(110, 75, 50))
        val hairs = intArrayOf(Color.rgb(30, 25, 20), Color.rgb(90, 60, 35), Color.rgb(170, 140, 90), Color.rgb(140, 140, 140))
        val civHats = intArrayOf(Color.rgb(120, 85, 50), Color.rgb(150, 150, 150), Color.rgb(50, 70, 120))

        val jacket = if (isTarget) Color.rgb(200, 28, 28) else jackets[rnd.nextInt(jackets.size)]
        val pants = if (isTarget) Color.rgb(35, 35, 40) else jackets[rnd.nextInt(jackets.size)]
        val skin = skins[rnd.nextInt(skins.size)]
        val hair = hairs[rnd.nextInt(hairs.size)]
        val hat = when {
            isTarget -> Color.rgb(12, 12, 12)
            rnd.nextFloat() < 0.25f -> civHats[rnd.nextInt(civHats.size)]
            else -> 0
        }
        fun make(x: Float, d: Float, fy: Float) = Person(x, d, fy, jacket, pants, skin, hair, hat, isTarget)

        return when (kind) {
            K_PLAZA -> {
                val d = 296f + rnd.nextFloat() * 48f
                make(60f + rnd.nextFloat() * (WORLD_W - 120f), d, groundY(d))
            }
            K_STREET2, K_STREET1 -> {
                val d = (if (kind == K_STREET2) D_ROW2 else D_ROW1) - 9f - rnd.nextFloat() * 9f
                make(60f + rnd.nextFloat() * (WORLD_W - 120f), d, groundY(d))
            }
            K_WINDOW2, K_WINDOW1 -> {
                val row = if (kind == K_WINDOW2) row2 else row1
                val b = row[rnd.nextInt(row.size)]
                if (b.wins.isEmpty()) return null
                val i = rnd.nextInt(b.wins.size)
                val w = b.wins[i]
                b.lit[i] = true
                make(w.centerX(), b.depth - 0.5f, b.floorBase(i)).apply {
                    clip = RectF(w)
                    canWalk = false
                }
            }
            else -> {
                val row = if (kind == K_ROOF2) row2 else row1
                val b = row[rnd.nextInt(row.size)]
                if (b.rect.width() < 10f * b.s) return null
                make(b.rect.centerX(), b.depth - 0.3f, b.ledge.top).apply {
                    minX = b.rect.left + 1.5f * s
                    maxX = b.rect.right - 1.5f * s
                    escMin = b.rect.left + 0.5f * s
                    escMax = b.rect.right - 0.5f * s
                }
            }
        }
    }

    private fun occluded(px: Float, py: Float, depth: Float): Boolean {
        for (e in ents) {
            if (e is Person || e.depth >= depth) continue
            if (e.hit(px, py) != HIT_NONE) return true
        }
        return false
    }

    // ================= Atış ve balistik =================

    private fun effAimX() = aimX + swayAmp * 2f * (sin(swayTime * 0.83f) + 0.5f * sin(swayTime * 2.1f + 1f)) / 1.5f
    private fun effAimY() = aimY + swayAmp * 2f * (0.8f * sin(swayTime * 1.17f + 0.5f) + 0.4f * sin(swayTime * 2.7f)) / 1.2f

    /** İsabet noktasındaki en yakın nesne. */
    private fun hitAt(px: Float, py: Float): Pair<Ent?, Int> {
        for (k in ents.indices.reversed()) {
            val e = ents[k]
            if (px < e.left() || px > e.right()) continue
            val h = e.hit(px, py)
            if (h != HIT_NONE) return e to h
        }
        return null to HIT_NONE
    }

    /** Nişangâhın altındaki şeyin uzaklığı (metre); gökyüzüyse null. */
    private fun depthAt(px: Float, py: Float): Float? {
        val (e, _) = hitAt(px, py)
        if (e != null) return e.depth
        if (py > HORIZON + 2f) return CAM_H * F / (py - HORIZON)
        return null
    }

    private fun dropPx(d: Float): Float {
        val t = d / BULLET_V
        return 0.5f * 9.81f * t * t * F / d
    }

    private fun driftPx(d: Float): Float {
        val t = d / BULLET_V
        return wind * t * 0.55f * F / d
    }

    private fun fire() {
        if (ammo <= 0) {
            sounds.click()
            return
        }
        if (!boltReady) {
            sounds.click(0.6f)
            return
        }
        ammo--
        shotsFired++
        boltReady = false
        needBolt = true
        sounds.sniperShot()
        recoil = 1f

        val ax = effAimX()
        val ay = effAimY()
        val d = depthAt(ax, ay) ?: 1200f
        val ix = ax + driftPx(d)
        val iy = ay + dropPx(d)
        val (e, h) = hitAt(ix, iy)

        if (e is Person && (h == HIT_BODY || h == HIT_HEAD)) {
            if (e.isTarget) {
                startBulletCam(ax, ay, ix, iy, h == HIT_HEAD)
                return
            }
            e.kill()
            sounds.impact()
            alertAll(ix)
            pendingFail = "Sivil vuruldu!"
            failT = 1.5f
            return
        }
        if (e != null || iy > HORIZON) {
            val pd = e?.depth ?: (CAM_H * F / max(1f, iy - HORIZON))
            val ps = F / pd
            val col = if (e is Tree) Color.rgb(90, 110, 60) else Color.rgb(170, 160, 145)
            puffs.add(Puff(ix, iy, 0.3f * ps, 1.2f * ps, col))
        }
        alertAll(ix)
        if (ammo == 0) {
            pendingFail = "Mermin bitti!"
            failT = 2.5f
        }
    }

    private fun alertAll(fromX: Float) {
        for (p in people) {
            if (!p.alive || p.state == P_PANIC) continue
            p.alertFromX = fromX
            // Ses uzaklara biraz geç ulaşır
            p.alertDelay = 0.25f + p.depth / 1200f + Random.nextFloat() * 0.5f
        }
    }

    private fun bolt() {
        if (!needBolt || boltT > 0f) return
        needBolt = false
        boltT = 0.6f
        boltClosed = false
        sounds.rackBack()
    }

    private fun startBulletCam(ax: Float, ay: Float, ix: Float, iy: Float, head: Boolean) {
        state = ST_CAM
        camT = 0f
        camFromX = ax
        camFromY = ay
        camToX = ix
        camToY = iy
        camZ0 = zoom
        camHead = head
        camImpactDone = false
        dragId = -1
        holdingBreath = false
    }

    private fun bulletCamImpact() {
        camImpactDone = true
        target.kill()
        sounds.impact()
        val s = target.s
        puffs.add(Puff(camToX + 0.3f * s, camToY, 0.2f * s, 0.8f * s, Color.rgb(170, 160, 145)))
        alertAll(camToX)
    }

    private fun finish(success: Boolean, reason: String) {
        state = ST_RESULT
        scoped = false
        holdingBreath = false
        resultSuccess = success
        resultReason = reason
        if (success) {
            resultReward = 100 + level * 25 + (if (camHead) 75 else 0) + ammo * 10
            gold += resultReward
            level++
            prefs.edit().putInt(KEY_LEVEL, level).putInt(KEY_GOLD, gold).apply()
        } else {
            resultReward = 0
        }
    }

    // ================= Güncelleme =================

    private fun update(dtReal: Float) {
        var dt = dtReal
        if (state == ST_CAM) {
            camT += dtReal
            dt = if (!camImpactDone) dtReal * 0.03f else dtReal * 0.35f
            if (!camImpactDone && camT >= CAM_FLIGHT) bulletCamImpact()
            if (camT >= CAM_FLIGHT + 1.8f) {
                finish(true, if (camHead) "Kafadan vuruş!" else "Hedef etkisiz hale getirildi.")
            }
        }
        swayTime += dtReal
        for (p in people) p.update(dt)
        val it = puffs.iterator()
        while (it.hasNext()) {
            val p = it.next()
            p.life += dt
            p.r += p.grow * dt
            p.y -= p.grow * 0.3f * dt
            if (p.life > p.maxLife) it.remove()
        }

        if (holdingBreath) stamina = max(0f, stamina - dtReal / 4f)
        else stamina = min(1f, stamina + dtReal / 6f)
        val targetAmp = when {
            holdingBreath && stamina > 0.01f -> 0.25f
            holdingBreath -> 3.2f
            else -> 2f
        }
        swayAmp += (targetAmp - swayAmp) * min(1f, dtReal * 4f)
        recoil *= exp(-dtReal * 6f)

        if (boltT > 0f) {
            boltT -= dtReal
            if (!boltClosed && boltT < 0.3f) {
                boltClosed = true
                sounds.slideForward()
            }
            if (boltT <= 0f) {
                boltT = 0f
                boltReady = true
            }
        }

        if (state == ST_PLAY) {
            val pf = pendingFail
            if (!target.alive && target.state == P_GONE) {
                finish(false, "Hedef kaçtı!")
            } else if (pf != null) {
                failT -= dtReal
                if (failT <= 0f) finish(false, pf)
            }
        }
    }

    // ================= Dokunma =================

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val x = (e.getX(i) - offX) / scale
                val y = (e.getY(i) - offY) / scale
                onDown(x, y, e.getPointerId(i))
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.pointerCount) {
                    val id = e.getPointerId(i)
                    val x = (e.getX(i) - offX) / scale
                    val y = (e.getY(i) - offY) / scale
                    if (id == dragId) {
                        val dx = x - lastX
                        val dy = y - lastY
                        lastX = x
                        lastY = y
                        if (scoped) {
                            aimX = (aimX + dx / zoom * 0.8f).coerceIn(0f, WORLD_W)
                            aimY = (aimY + dy / zoom * 0.8f).coerceIn(0f, VH)
                        } else {
                            camX = clampCam(camX - dx)
                        }
                    } else if (id == zoomId) {
                        setZoom(y)
                    }
                }
            }
            MotionEvent.ACTION_POINTER_UP -> release(e.getPointerId(e.actionIndex))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragId = -1
                zoomId = -1
                breathId = -1
                holdingBreath = false
            }
        }
        return true
    }

    private fun release(id: Int) {
        if (id == dragId) dragId = -1
        if (id == zoomId) zoomId = -1
        if (id == breathId) {
            breathId = -1
            holdingBreath = false
        }
    }

    private fun onDown(x: Float, y: Float, id: Int) {
        when (state) {
            ST_BRIEF -> {
                if (startBtn.contains(x, y)) {
                    state = ST_PLAY
                    sounds.click(0.5f)
                } else if (menuBtn.contains(x, y)) onMenu()
                else if (dragId == -1) {
                    dragId = id; lastX = x; lastY = y
                }
            }
            ST_RESULT -> {
                if (resultMain.contains(x, y)) {
                    buildMission()
                    sounds.click(0.5f)
                } else if (resultMenu.contains(x, y)) onMenu()
            }
            ST_PLAY -> {
                if (menuBtn.contains(x, y)) {
                    onMenu()
                    return
                }
                if (scoped) {
                    when {
                        exitBtn.contains(x, y) -> {
                            scoped = false
                            camX = clampCam(aimX - VW / 2f)
                        }
                        hypot(x - fireX, y - fireY) < fireR -> fire()
                        boltBtn.contains(x, y) -> bolt()
                        breathBtn.contains(x, y) -> {
                            breathId = id
                            holdingBreath = true
                        }
                        zoomRect.contains(x, y) -> {
                            zoomId = id
                            setZoom(y)
                        }
                        dragId == -1 -> {
                            dragId = id; lastX = x; lastY = y
                        }
                    }
                } else {
                    if (scopeBtn.contains(x, y)) {
                        scoped = true
                        aimX = camX + VW / 2f
                        aimY = 380f
                        dragId = -1
                    } else if (dragId == -1) {
                        dragId = id; lastX = x; lastY = y
                    }
                }
            }
        }
    }

    private fun setZoom(y: Float) {
        val f = ((zoomRect.bottom - y) / zoomRect.height()).coerceIn(0f, 1f)
        zoom = MIN_Z + f * (MAX_Z - MIN_Z)
    }

    private fun clampCam(x: Float) = x.coerceIn(0f, WORLD_W - VW)

    // ================= Çizim =================

    override fun onDraw(canvas: Canvas) {
        val now = System.nanoTime()
        val dt = if (lastNanos == 0L) 0f else min((now - lastNanos) / 1e9f, 0.05f)
        lastNanos = now
        update(dt)

        canvas.drawColor(Color.BLACK)
        canvas.save()
        canvas.translate(offX, offY)
        canvas.scale(scale, scale)
        canvas.clipRect(0f, 0f, VW, VH)

        when {
            state == ST_CAM -> drawBulletCam(canvas)
            state == ST_PLAY && scoped -> drawScope(canvas)
            else -> drawWide(canvas)
        }
        when (state) {
            ST_BRIEF -> drawBrief(canvas)
            ST_RESULT -> drawResult(canvas)
            ST_PLAY -> drawPlayHud(canvas)
        }
        canvas.restore()
        postInvalidateOnAnimation()
    }

    private fun drawWorld(c: Canvas, l: Float, r: Float, t: Float, b: Float, z: Float) {
        viewL = l; viewR = r; viewT = t; viewB = b
        zoomNow = z
        c.drawRect(l, t, r, HORIZON + 1f, skyPaint)
        if (2700f + 220f > l && 2700f - 220f < r) c.drawCircle(2700f, 170f, 220f, sunPaint)
        c.drawRect(l, HORIZON, r, b, groundPaint)
        for (e in ents) {
            if (e.right() < l || e.left() > r) continue
            e.draw(c)
        }
        for (p in puffs) {
            val a = ((1f - p.life / p.maxLife) * 200f).toInt().coerceIn(0, 255)
            fill.color = Color.argb(a, Color.red(p.color), Color.green(p.color), Color.blue(p.color))
            c.drawCircle(p.x, p.y, p.r, fill)
        }
        // Hedef işareti: başının üstünde küçük kırmızı üçgen
        if (target.alive && state != ST_CAM) {
            val sz = 9f / z
            val tx = target.x
            val ty = target.headY - 0.35f * target.s - 4f / z
            triPath.reset()
            triPath.moveTo(tx - sz, ty - sz * 1.6f)
            triPath.lineTo(tx + sz, ty - sz * 1.6f)
            triPath.lineTo(tx, ty)
            triPath.close()
            c.drawPath(triPath, markerPaint)
        }
    }

    private fun drawWide(c: Canvas) {
        c.save()
        c.translate(-camX, 0f)
        drawWorld(c, camX, camX + VW, 0f, VH, 1f)
        c.restore()
        // Bulunduğumuz çatının korkuluğu
        c.drawRect(0f, 800f, VW, VH, parapetPaint)
        fill.color = Color.argb(90, 255, 255, 255)
        c.drawRect(0f, 800f, VW, 804f, fill)
        // Ekran dışındaki hedef için ok
        if (target.alive) {
            val sx = target.x - camX
            if (sx < 0f || sx > VW) {
                val ax = if (sx < 0f) 40f else VW - 40f
                val ay = target.headY.coerceIn(140f, 700f)
                val d = if (sx < 0f) -1f else 1f
                triPath.reset()
                triPath.moveTo(ax + d * 28f, ay)
                triPath.lineTo(ax - d * 10f, ay - 24f)
                triPath.lineTo(ax - d * 10f, ay + 24f)
                triPath.close()
                c.drawPath(triPath, markerPaint)
            }
        }
    }

    private fun drawScope(c: Canvas) {
        val ex = effAimX()
        val ey = effAimY()
        c.save()
        c.clipPath(scopeClip)
        c.translate(SCX, SCY + recoil * 90f)
        c.scale(zoom, zoom)
        c.translate(-ex, -ey)
        val half = SCOPE_R / zoom + 10f
        drawWorld(c, ex - half, ex + half, ey - half - 120f / zoom, ey + half, zoom)
        c.restore()

        c.drawCircle(SCX, SCY, SCOPE_R, lensPaint)
        c.drawPath(scopeMask, black)
        c.drawCircle(SCX, SCY, SCOPE_R, ringPaint)

        // Nişangâh: ince çizgiler, kalın dış uçlar ve mil noktaları
        val r = SCOPE_R
        c.drawLine(SCX - r, SCY, SCX - r * 0.55f, SCY, reticleThick)
        c.drawLine(SCX + r * 0.55f, SCY, SCX + r, SCY, reticleThick)
        c.drawLine(SCX, SCY + r * 0.55f, SCX, SCY + r, reticleThick)
        c.drawLine(SCX - r * 0.55f, SCY, SCX + r * 0.55f, SCY, reticle)
        c.drawLine(SCX, SCY - r, SCX, SCY + r * 0.55f, reticle)
        val mil = 2f * zoom
        var k = 1
        while (k * mil < r * 0.55f) {
            val rad = if (k % 5 == 0) 4.5f else 3f
            c.drawCircle(SCX + k * mil, SCY, rad, reticle)
            c.drawCircle(SCX - k * mil, SCY, rad, reticle)
            c.drawCircle(SCX, SCY + k * mil, rad, reticle)
            c.drawCircle(SCX, SCY - k * mil, rad, reticle)
            k++
        }

        val d = depthAt(ex, ey)
        if (assist && d != null) {
            c.drawCircle(SCX + driftPx(d) * zoom, SCY + dropPx(d) * zoom, 6f, assistPaint)
        }
        val dist = if (d == null) "---" else "${d.roundToInt()} m"
        c.drawText("Mesafe: $dist     x${zoom.roundToInt()}", SCX, 875f, textCenter)
    }

    private fun drawBulletCam(c: Canvas) {
        val f = min(1f, camT / CAM_FLIGHT)
        val e = f * f * (3f - 2f * f)
        val cx = camFromX + (camToX - camFromX) * e
        val cy = camFromY + (camToY - camFromY) * e
        val z = min(22f, camZ0 * (1f + 0.8f * e))
        c.save()
        c.translate(VW / 2f, VH / 2f)
        c.scale(z, z)
        c.translate(-cx, -cy)
        drawWorld(c, cx - VW / 2f / z - 5f, cx + VW / 2f / z + 5f, cy - VH / 2f / z - 5f, cy + VH / 2f / z + 5f, z)
        c.restore()

        if (!camImpactDone) {
            val tx = VW / 2f + (camToX - cx) * z
            val ty = VH / 2f + (camToY - cy) * z
            val sx = VW / 2f
            val sy = VH + 60f
            val bx = sx + (tx - sx) * f
            val by = sy + (ty - sy) * f
            val tf = max(0f, f - 0.3f)
            val trx = sx + (tx - sx) * tf
            val try_ = sy + (ty - sy) * tf
            trailPaint.shader = LinearGradient(
                trx, try_, bx, by, Color.argb(0, 255, 255, 255), Color.argb(200, 255, 255, 255), Shader.TileMode.CLAMP
            )
            trailPaint.strokeWidth = 10f * (1.2f - f)
            c.drawLine(trx, try_, bx, by, trailPaint)
            val ang = Math.toDegrees(atan2((ty - sy).toDouble(), (tx - sx).toDouble())).toFloat()
            val size = 26f * (1.3f - f)
            c.save()
            c.translate(bx, by)
            c.rotate(ang)
            c.drawOval(-size, -size * 0.32f, size, size * 0.32f, bulletPaint)
            c.restore()
        }
        // Sinema bantları
        c.drawRect(0f, 0f, VW, 80f, black)
        c.drawRect(0f, VH - 80f, VW, VH, black)
        if (camImpactDone) {
            bigText.color = Color.WHITE
            c.drawText("HEDEF ETKİSİZ", VW / 2f, 200f, bigText)
            if (camHead) {
                bigText.color = Color.rgb(255, 200, 60)
                c.drawText("KAFADAN VURUŞ!", VW / 2f, 290f, bigText)
            }
        } else {
            c.drawText("AĞIR ÇEKİM", VW / 2f, 55f, textCenter)
        }
    }

    private fun drawPlayHud(c: Canvas) {
        drawButton(c, menuBtn, "MENÜ", btnFill)
        c.drawText("Görev $level", 200f, 62f, text)
        // Mermiler
        for (i in 0 until MAX_AMMO) {
            fill.color = if (i < ammo) Color.rgb(212, 167, 60) else Color.argb(70, 255, 255, 255)
            c.drawRoundRect(30f + i * 26f, 100f, 46f + i * 26f, 160f, 4f, 4f, fill)
        }
        // Rüzgâr göstergesi
        val arrow = if (wind > 0) "→" else "←"
        c.drawText("Rüzgâr ${fmt1(abs(wind))} m/s $arrow", VW / 2f, 38f, textCenter)

        if (scoped) {
            drawButton(c, exitBtn, "ÇIK", btnFill)
            fill.color = if (boltReady && ammo > 0) Color.argb(230, 170, 40, 30) else Color.argb(160, 80, 80, 80)
            c.drawCircle(fireX, fireY, fireR, fill)
            c.drawCircle(fireX, fireY, fireR, btnStroke)
            c.drawText("ATEŞ", fireX, fireY + 12f, textCenter)
            if (needBolt) {
                val pulse = (sin(swayTime * 8f) * 0.5f + 0.5f)
                btnGreen.alpha = (150 + 100 * pulse).toInt()
                drawButton(c, boltBtn, "SÜRGÜ", btnGreen)
            } else {
                drawButton(c, boltBtn, "SÜRGÜ", btnFill)
            }
            drawButton(c, breathBtn, "NEFES TUT", if (holdingBreath) btnGreen else btnFill)
            fill.color = Color.argb(80, 255, 255, 255)
            c.drawRect(30f, 750f, 250f, 760f, fill)
            fill.color = if (stamina > 0.25f) Color.rgb(90, 200, 110) else Color.rgb(220, 80, 60)
            c.drawRect(30f, 750f, 30f + 220f * stamina, 760f, fill)
            // Yakınlaştırma çubuğu
            fill.color = Color.argb(150, 30, 33, 37)
            c.drawRoundRect(zoomRect, 30f, 30f, fill)
            c.drawRoundRect(zoomRect, 30f, 30f, btnStroke)
            val ky = zoomRect.bottom - (zoom - MIN_Z) / (MAX_Z - MIN_Z) * zoomRect.height()
            fill.color = Color.WHITE
            c.drawCircle(zoomRect.centerX(), ky.coerceIn(zoomRect.top + 20f, zoomRect.bottom - 20f), 22f, fill)
            c.drawText("YAKIN", zoomRect.centerX(), zoomRect.top - 15f, textBody.apply { textAlign = Paint.Align.CENTER })
            textBody.textAlign = Paint.Align.LEFT
        } else {
            drawButton(c, scopeBtn, "DÜRBÜN", btnHot)
            c.drawText("Parmağınla kaydırarak etrafa bak, hedefi bul", VW / 2f, 860f, textCenter)
        }
    }

    private fun drawBrief(c: Canvas) {
        c.drawRoundRect(260f, 110f, 1340f, 800f, 30f, 30f, panel)
        c.drawRoundRect(260f, 110f, 1340f, 800f, 30f, 30f, btnStroke)
        bigText.color = Color.WHITE
        c.drawText("GÖREV $level", VW / 2f, 205f, bigText)
        c.drawText("Altın: $gold", VW / 2f, 255f, textCenter)
        var y = 330f
        for (line in briefLines) {
            c.drawText(line, 320f, y, textBody)
            y += 52f
        }
        drawButton(c, startBtn, "BAŞLA", btnGreen)
        drawButton(c, menuBtn, "MENÜ", btnFill)
    }

    private fun drawResult(c: Canvas) {
        c.drawRoundRect(360f, 150f, 1240f, 780f, 30f, 30f, panel)
        c.drawRoundRect(360f, 150f, 1240f, 780f, 30f, 30f, btnStroke)
        bigText.color = if (resultSuccess) Color.rgb(110, 220, 120) else Color.rgb(240, 90, 70)
        c.drawText(if (resultSuccess) "GÖREV TAMAMLANDI" else "GÖREV BAŞARISIZ", VW / 2f, 260f, bigText)
        c.drawText(resultReason, VW / 2f, 340f, textCenter)
        if (resultSuccess) {
            c.drawText("Ödül: +$resultReward altın", VW / 2f, 410f, textCenter)
            c.drawText("Toplam altın: $gold", VW / 2f, 460f, textCenter)
            c.drawText("Kullanılan mermi: $shotsFired", VW / 2f, 510f, textCenter)
        }
        drawButton(c, resultMain, if (resultSuccess) "SONRAKİ GÖREV" else "TEKRAR DENE", btnGreen)
        drawButton(c, resultMenu, "MENÜ", btnFill)
    }

    private fun drawButton(c: Canvas, r: RectF, label: String, p: Paint) {
        c.drawRoundRect(r, 18f, 18f, p)
        c.drawRoundRect(r, 18f, 18f, btnStroke)
        val ty = r.centerY() - (textCenter.descent() + textCenter.ascent()) / 2f
        c.drawText(label, r.centerX(), ty, textCenter)
    }

    // ================= Yardımcılar =================

    private fun haze(color: Int, d: Float): Int {
        val a = (d / 3000f).coerceIn(0f, 0.7f)
        val r = Color.red(color) + (205 - Color.red(color)) * a
        val g = Color.green(color) + (200 - Color.green(color)) * a
        val b = Color.blue(color) + (195 - Color.blue(color)) * a
        return Color.rgb(r.toInt(), g.toInt(), b.toInt())
    }

    private fun shade(color: Int, k: Float): Int = Color.rgb(
        (Color.red(color) * k).toInt().coerceIn(0, 255),
        (Color.green(color) * k).toInt().coerceIn(0, 255),
        (Color.blue(color) * k).toInt().coerceIn(0, 255)
    )

    private fun fmt1(v: Float): String {
        val t = (v * 10f).roundToInt()
        return "${t / 10},${t % 10}"
    }
}
