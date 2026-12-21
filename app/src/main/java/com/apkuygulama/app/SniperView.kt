package com.apkuygulama.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaPlayer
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
 * Keskin nişancı modu, gerçek bir şehir fotoğrafı üzerinde.
 *
 * Dünya 1600x1200'lük sanal alandır ve fotoğrafın tamamını kaplar. Fotoğraf yüksekten eğik çekildiği için
 * 1 metrenin kaç piksel olduğu yüksekliğe (y) göre değişir; bunu fotoğraftaki arabalardan ölçtük (ppm).
 * Uzaklık = K / ppm; böylece 1 mil (uzaklığın binde biri) her yerde K/1000 piksele denk gelir.
 * İnsanlar fotoğraftaki kaldırımlara, çatılara ve balkonlara elle işaretlenmiş yollarda yürür.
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
        const val KEY_OWNED = "owned"
        const val KEY_EQUIP = "equip"
        const val MISSIONS = 20

        /** Görevin ödülü: 1. görev 500, sonra her görev 250 fazla. */
        fun rewardFor(level: Int) = 500 + (level - 1) * 250

        /** Hedefin yanındaki silahlı koruma sayısı. */
        fun guardsFor(level: Int) = when {
            level < 3 -> 0
            else -> min(1 + (level - 3) / 4, 4)
        }

        /** 2. görevden sonra hedef silahlıdır: fark edilirsen sana ateş eder. */
        fun armedTarget(level: Int) = level >= 2

        const val VW = 1600f
        const val VH = 900f
        const val WORLD_W = 1600f
        const val WORLD_H = 1200f
        const val K = 2250f
        const val SCX = 800f
        const val SCY = 440f
        const val SCOPE_R = 390f
        const val MIN_Z = 3.5f
        /** Geniş bakışta fotoğraf bu kadar büyütülür; insanlar daha yakın görünür. */
        const val WS = 1.7f
        const val VIEW_W = VW / WS
        const val VIEW_H = VH / WS
        /** Dürbünün sıfırlandığı mesafe (metre). */
        const val ZERO = 300f
        const val CAM_FLIGHT = 2.4f

        // 3B hazırlanmış insan resimleri (tools/people_render.py): katman başına bir atlas, satırda 20 kare
        const val SPR_W = 108
        const val SPR_H = 200
        const val SPR_AX = 54f
        const val SPR_AY = 188f
        const val SPR_PPM = 100f
        const val SPR_COLS = 20
        const val F_WALK = 0      // 16 kare yürüme
        const val F_RUN = 16      // 12 kare koşma
        const val F_IDLE = 28     // 6 kare: nefes alıp etrafına bakma
        const val F_PHONE = 34    // telefona bakma
        const val F_FALL = 35     // 4 kare yere yığılma
        const val SPR_LYING_Y = 2 * SPR_H
        const val SPR_LW = 268
        const val SPR_LH = 134
        const val SPR_LAX = 134f
        const val SPR_LAY = 77f
        // katmanlar: deri, üst giysi, pantolon, ayakkabı, kısa saç, şapka, uzun saç
        const val L_SKIN = 0
        const val L_TOP = 1
        const val L_PANTS = 2
        const val L_SHOES = 3
        const val L_HAIR = 4
        const val L_HAT = 5
        const val L_HAIR2 = 6

        const val ST_BRIEF = 0
        const val ST_PLAY = 1
        const val ST_CAM = 2
        const val ST_RESULT = 3
        /** İsabetli atıştan hemen önce ekranda bir söz yazılır. */
        const val ST_QUOTE = 4
        /** Görev seçimi ve silah mağazası. */
        const val ST_HUB = 5


        const val P_IDLE = 0
        const val P_WALK = 1
        const val P_PANIC = 2
        const val P_DEAD = 3
        const val P_GONE = 4
        /** Silahlı kişi durup nişancıya ateş ediyor. */
        const val P_SHOOT = 5

        const val HIT_NONE = 0
        const val HIT_BODY = 2
        const val HIT_HEAD = 3

        /** Fotoğraftaki y yüksekliğinde 1 metre kaç piksel (sanal ölçüde). */
        fun ppm(y: Float) = max(0.9f, 2.7f + (y - 320f) * 0.0152f)

        fun distAt(y: Float) = K / ppm(y)

        // Fotoğraf parçaları uygulama boyunca bir kez yüklenir
        private var tiles: Array<Bitmap>? = null

        fun loadTiles(ctx: Context): Array<Bitmap> {
            tiles?.let { return it }
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.RGB_565
                inScaled = false
            }
            val ids = intArrayOf(R.drawable.city_00, R.drawable.city_01, R.drawable.city_10, R.drawable.city_11)
            val arr = Array(4) { BitmapFactory.decodeResource(ctx.resources, ids[it], opts) }
            tiles = arr
            return arr
        }

        private var people: Array<Bitmap>? = null

        fun loadPeople(ctx: Context): Array<Bitmap> {
            people?.let { return it }
            val opts = BitmapFactory.Options().apply { inScaled = false }
            val ids = intArrayOf(
                R.drawable.people_skin, R.drawable.people_top, R.drawable.people_pants,
                R.drawable.people_shoes, R.drawable.people_hair, R.drawable.people_hat, R.drawable.people_hair2
            )
            val arr = Array(ids.size) { BitmapFactory.decodeResource(ctx.resources, ids[it], opts) }
            people = arr
            return arr
        }
    }

    // ================= Fotoğraftaki yollar =================

    /** Fotoğrafta elle işaretlenmiş bir yürüme yolu (kaldırım, çatı) ya da tek nokta (balkon). */
    private class WPath(val desc: String, private val pts: FloatArray) {
        val len: Float
        private val seg = FloatArray(pts.size / 2)
        init {
            var total = 0f
            for (i in 1 until pts.size / 2) {
                total += hypot(pts[i * 2] - pts[i * 2 - 2], pts[i * 2 + 1] - pts[i * 2 - 1])
                seg[i] = total
            }
            len = total
        }
        fun at(t: Float, out: FloatArray) {
            val n = pts.size / 2
            if (n == 1 || t <= 0f) { out[0] = pts[0]; out[1] = pts[1]; return }
            for (i in 1 until n) {
                if (t <= seg[i] || i == n - 1) {
                    val a = seg[i - 1]
                    val f = ((t - a) / (seg[i] - a)).coerceIn(0f, 1f)
                    out[0] = pts[i * 2 - 2] + (pts[i * 2] - pts[i * 2 - 2]) * f
                    out[1] = pts[i * 2 - 1] + (pts[i * 2 + 1] - pts[i * 2 - 1]) * f
                    return
                }
            }
        }
    }

    private val pA = WPath("sol öndeki uzun kaldırımda", floatArrayOf(30f, 1115f, 200f, 1003f, 340f, 905f, 470f, 850f))
    private val pC = WPath("öndeki caddenin sağ kaldırımında", floatArrayOf(200f, 1195f, 330f, 1100f, 460f, 1010f))
    private val pD = WPath("sağ alttaki kaldırımda", floatArrayOf(1200f, 1185f, 1330f, 1125f, 1470f, 1062f))
    private val pE = WPath("sağdaki renkli evlerin önünde", floatArrayOf(1090f, 665f, 1200f, 735f, 1320f, 815f, 1440f, 880f, 1520f, 890f))
    private val pF = WPath("sağdaki otoparkın yanında", floatArrayOf(1230f, 890f, 1350f, 955f, 1460f, 1020f))
    private val pH = WPath("mavi evin önündeki köşede", floatArrayOf(470f, 640f, 540f, 695f, 620f, 715f, 700f, 708f, 780f, 660f))
    private val pK = WPath("soldaki arka sokakta", floatArrayOf(170f, 390f, 300f, 383f, 420f, 372f, 500f, 362f))
    private val pL = WPath("soldaki grafitili duvarın önünde", floatArrayOf(90f, 455f, 210f, 520f, 320f, 580f))
    private val pI = WPath("uzaktaki ana caddenin sol kaldırımında", floatArrayOf(870f, 600f, 940f, 500f, 990f, 430f, 1050f, 365f, 1100f, 310f))
    private val pJ = WPath("uzaktaki ana caddenin sağ kaldırımında", floatArrayOf(985f, 590f, 1030f, 500f, 1060f, 440f, 1095f, 380f, 1140f, 320f, 1190f, 250f))
    private val roofNear = WPath("öndeki siyah çatının üstünde", floatArrayOf(700f, 1010f, 850f, 1050f, 990f, 1100f))
    private val roofWhite = WPath("beyaz düz çatının üstünde", floatArrayOf(820f, 735f, 930f, 745f))
    private val roofTall = WPath("büyük apartmanın çatısında", floatArrayOf(1340f, 325f, 1590f, 318f))
    private val balconies = floatArrayOf(
        1365f, 385f, 1440f, 385f, 1365f, 425f, 1440f, 425f, 1365f, 470f, 1440f, 470f,
        1365f, 512f, 1440f, 512f, 1555f, 430f, 1555f, 475f, 1555f, 520f, 1555f, 560f
    )
    private val walkPaths = arrayOf(pA, pC, pD, pE, pF, pH, pK, pL, pI, pJ, roofNear, roofWhite, roofTall)

    // ================= İnsanlar =================

    private inner class Person(
        private val path: WPath?, startT: Float, bx: Float, by: Float,
        jacket: Int, pants: Int, skin: Int, hair: Int, private val hat: Int, val isTarget: Boolean,
        private val longHair: Boolean, private val wScale: Float, private val hScale: Float,
        private val phoneUser: Boolean, val armed: Boolean = false
    ) {
        var x = bx
        var y = by
        var t = startT
        var tMin = 0f
        var tMax = path?.len ?: 0f
        val walker = path != null
        var dir = if (Random.nextBoolean()) 1f else -1f
        var state = P_IDLE
        var stateT = Random.nextFloat() * 3f
        /** Yürüme döngüsündeki yer (0..1); yol alındıkça ilerler, böylece ayaklar kaymaz. */
        var phase = Random.nextFloat()
        var speed = 0f
        private val walkSpeed = 1.15f + Random.nextFloat() * 0.4f
        private val runSpeed = 3.6f + Random.nextFloat() * 1.2f
        var fall = 0f
        var alertDelay = -1f
        var alertFromX = 0f
        var canWalk = walker
        var wounded = false
        /** Bir sonraki atışa kalan süre ve atış sayısı (her atışta nişanı düzelir). */
        var shootT = 0f
        var shots = 0
        /** Hedef bir süre ateş eder, sonra kaçar. */
        var shootLeft = 0f
        var muzzle = 0f
        val gunX get() = x + (if (faceLeft) -0.62f else 0.62f) * s * wScale
        val gunY get() = y - 1.33f * s * hScale
        private var turnAfter = false
        private var lookT = -1f
        private var onPhone = phoneUser && Random.nextBoolean()
        val alive get() = state != P_DEAD && state != P_GONE
        val s get() = ppm(y)
        val headY get() = y - 1.66f * s * hScale
        private val tmp = FloatArray(2)
        var faceLeft = Random.nextBoolean()
        /** Her katman için kişinin rengi (akşam ışığına ve pusa uydurulmuş). */
        private val filters = arrayOfNulls<PorterDuffColorFilter>(7)

        init {
            place()
            if (walker && Random.nextFloat() < 0.6f) {
                state = P_WALK
                stateT = 2f + Random.nextFloat() * 6f
                speed = walkSpeed
                onPhone = false
            }
            val hz = ((420f - y) / 320f).coerceIn(0f, 0.45f)
            val shoes = intArrayOf(Color.rgb(30, 26, 22), Color.rgb(20, 20, 22), Color.rgb(210, 210, 205), Color.rgb(90, 60, 40))
            val cols = intArrayOf(skin, jacket, pants, shoes[Random.nextInt(shoes.size)], hair, if (hat != 0) hat else hair, hair)
            for (i in 0 until 7) {
                val c = tone(cols[i], hz * 0.8f)
                // Resimler gri tonlu ışıklı; renkle çarpılınca biraz kararır, bu yüzden hafif aç
                val boost = Color.rgb(
                    min(255, (Color.red(c) * 1.12f).toInt()),
                    min(255, (Color.green(c) * 1.12f).toInt()),
                    min(255, (Color.blue(c) * 1.12f).toInt())
                )
                filters[i] = PorterDuffColorFilter(boost, PorterDuff.Mode.MULTIPLY)
            }
        }

        fun place() {
            val p = path ?: return
            p.at(t, tmp)
            if (abs(tmp[0] - x) > 0.01f) faceLeft = tmp[0] < x
            x = tmp[0]
            y = tmp[1]
        }

        /** Hıza göre yol alır; adım boyu hızla uzar (yavaş yürüyen kısa, koşan uzun adım atar). */
        private fun advance(dt: Float) {
            val m = speed * dt
            t += dir * m * s
            phase = (phase + m / (0.85f + 0.45f * speed)) % 1f
            place()
        }

        private fun stop(turn: Boolean) {
            state = P_IDLE
            stateT = 0.6f + Random.nextFloat() * (if (turn) 1.2f else 3.5f)
            turnAfter = turn
            if (phoneUser && !turn && Random.nextFloat() < 0.5f) onPhone = true
        }

        fun update(dt: Float) {
            if (alertDelay > 0f) {
                alertDelay -= dt
                if (alertDelay <= 0f) panic()
            }
            when (state) {
                P_IDLE -> {
                    // Birden durmaz, birkaç adımda yavaşlar
                    if (speed > 0.05f) {
                        speed = max(0f, speed - 3.5f * dt)
                        advance(dt)
                        t = t.coerceIn(tMin, tMax)
                    }
                    if (lookT >= 0f) {
                        lookT += dt
                        if (lookT > 3.4f) lookT = -1f
                    }
                    stateT -= dt
                    if (stateT <= 0f) {
                        if (turnAfter) {
                            dir = -dir
                            turnAfter = false
                        }
                        if (canWalk && Random.nextFloat() < 0.75f) {
                            state = P_WALK
                            stateT = 4f + Random.nextFloat() * 7f
                            onPhone = false
                            lookT = -1f
                        } else {
                            stateT = 2f + Random.nextFloat() * 3f
                            if (!onPhone && lookT < 0f && Random.nextFloat() < 0.6f) lookT = 0f
                        }
                    }
                }
                P_WALK -> {
                    speed = min(walkSpeed, speed + 2.5f * dt)
                    advance(dt)
                    if (t <= tMin || t >= tMax) {
                        t = t.coerceIn(tMin, tMax)
                        stop(true)
                    } else {
                        stateT -= dt
                        if (stateT <= 0f) stop(Random.nextFloat() < 0.35f)
                    }
                }
                P_PANIC -> {
                    val p = path
                    if (p != null) {
                        speed = min(runSpeed, speed + 7f * dt)
                        advance(dt)
                        if (t <= 0f || t >= p.len) state = P_GONE
                    } else {
                        stateT -= dt
                        if (stateT <= 0f) state = P_GONE
                    }
                }
                P_SHOOT -> {
                    // Yerinde durup ateş eder
                    if (speed > 0.05f) {
                        speed = max(0f, speed - 6f * dt)
                        advance(dt)
                        t = t.coerceIn(0f, path?.len ?: 0f)
                    }
                    if (muzzle > 0f) muzzle -= dt
                    shootLeft -= dt
                    if (shootLeft <= 0f) {
                        // Hedef çatışmayı bırakıp kaçar
                        state = P_IDLE
                        panicRun()
                    }
                }
                P_DEAD -> fall = min(1f, fall + dt * 1.7f)
            }
        }

        fun panic() {
            if (!alive || state == P_SHOOT) return
            if (armed) {
                // Silahlıysa kaçmaz: siper alıp nişancıya ateş açar
                state = P_SHOOT
                onPhone = false
                lookT = -1f
                shootT = 0.9f + Random.nextFloat() * 1.2f
                shootLeft = if (isTarget) 9f + Random.nextFloat() * 4f else 1e9f
                return
            }
            panicRun()
        }

        fun panicRun() {
            if (!alive) return
            state = P_PANIC
            stateT = 0.6f
            onPhone = false
            lookT = -1f
            val p = path ?: return
            // Atışın geldiği yerden uzak uca doğru kaçar
            p.at(0f, tmp)
            val ax = tmp[0]
            p.at(p.len, tmp)
            val bx = tmp[0]
            dir = if (abs(ax - alertFromX) > abs(bx - alertFromX)) -1f else 1f
        }

        fun kill() {
            state = P_DEAD
            fall = 0f
            alertDelay = -1f
        }

        fun draw(c: Canvas) {
            if (state == P_GONE) return
            val s = this.s
            val hz = ((420f - y) / 320f).coerceIn(0f, 0.45f)
            // Yerdeki yumuşak gölge (fotoğrafta ışık soldan geliyor)
            shadow.alpha = (70 * (1f - hz)).toInt()
            c.drawOval(x - 0.2f * s, y - 0.08f * s, x + 0.7f * s, y + 0.1f * s, shadow)
            shadow.alpha = (45 * (1f - hz)).toInt()
            c.drawOval(x - 0.3f * s, y - 0.12f * s, x + 0.9f * s, y + 0.15f * s, shadow)

            val k = s / SPR_PPM
            c.save()
            c.translate(x, y)
            c.scale(if (faceLeft) k * wScale else -k * wScale, k * hScale)
            if (state == P_DEAD && fall >= 1f) {
                sprSrc.set(0, SPR_LYING_Y, SPR_LW, SPR_LYING_Y + SPR_LH)
                sprDst.set(-SPR_LAX, -SPR_LAY, SPR_LW - SPR_LAX, SPR_LH - SPR_LAY)
            } else {
                val frame = when {
                    state == P_DEAD -> F_FALL + min(3, (fall * 4f).toInt())
                    state == P_PANIC -> F_RUN + ((phase * 12f).toInt() % 12 + 12) % 12
                    state == P_SHOOT -> F_IDLE
                    state == P_WALK || speed > 0.35f -> F_WALK + ((phase * 16f).toInt() % 16 + 16) % 16
                    onPhone -> F_PHONE
                    lookT >= 0f -> F_IDLE + min(5, (lookT / 3.4f * 6f).toInt())
                    else -> F_IDLE
                }
                val col = frame % SPR_COLS
                val row = frame / SPR_COLS
                sprSrc.set(col * SPR_W, row * SPR_H, col * SPR_W + SPR_W, row * SPR_H + SPR_H)
                sprDst.set(-SPR_AX, -SPR_AY, SPR_W - SPR_AX, SPR_H - SPR_AY)
            }
            for (l in LAYER_ORDER) {
                if (l == L_HAIR && (hat != 0 || longHair)) continue
                if (l == L_HAIR2 && !longHair) continue
                if (l == L_HAT && hat == 0) continue
                sprPaint.colorFilter = filters[l]
                c.drawBitmap(peopleBmp[l], sprSrc, sprDst, sprPaint)
            }
            if (armed && state == P_SHOOT) {
                // Omza dayalı tüfek: dipçik omuzda, namlu ileri
                gunPaint.color = Color.rgb(28, 28, 30)
                gunPaint.strokeWidth = 7f
                c.drawLine(2f, -128f, -64f, -136f, gunPaint)
                gunPaint.strokeWidth = 4f
                c.drawLine(-64f, -136f, -78f, -137f, gunPaint)
                gunPaint.strokeWidth = 9f
                c.drawLine(-14f, -126f, -18f, -112f, gunPaint)
                // Kollar: eller tüfeğin üstünde
                gunPaint.color = Color.rgb(60, 50, 45)
                gunPaint.strokeWidth = 8f
                c.drawLine(-4f, -146f, -36f, -133f, gunPaint)
            }
            c.restore()
        }

        fun hit(px: Float, py: Float): Int {
            if (!alive) return HIT_NONE
            val s = this.s
            val lx = (px - x) / (s * wScale)
            val ly = (py - y) / (s * hScale)
            if (lx * lx + (ly + 1.66f) * (ly + 1.66f) <= 0.15f * 0.15f) return HIT_HEAD
            if (lx in -0.26f..0.26f && ly in -1.55f..-0.82f) return HIT_BODY
            if (lx in -0.22f..0.22f && ly in -0.9f..0f) return HIT_BODY
            return HIT_NONE
        }
    }

    private val gunPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val LAYER_ORDER = intArrayOf(L_SKIN, L_TOP, L_PANTS, L_SHOES, L_HAIR, L_HAIR2, L_HAT)

    private class Puff(var x: Float, var y: Float, var r: Float, val grow: Float, val color: Int) {
        var life = 0f
        val maxLife = 0.9f
    }

    // ================= Durum =================

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    /** Açılmış en yüksek görev (bir önceki tamamlanınca açılır). */
    private var unlocked = prefs.getInt(KEY_LEVEL, 1).coerceIn(1, MISSIONS + 1)
    /** Oynanan görev. */
    private var level = min(unlocked, MISSIONS)
    private var gold = prefs.getInt(KEY_GOLD, 0)
    /** Sahip olunan tüfekler (bit maskesi; ilki her zaman var). */
    private var owned = prefs.getInt(KEY_OWNED, 1) or 1
    private var equip = prefs.getInt(KEY_EQUIP, 0).coerceIn(0, Rifles.all.size - 1)
    private val rifle get() = Rifles.all[equip]
    private var guards = 0
    /** Nişancının canı (0..100). */
    private var hp = 100f
    private var hurtT = 0f
    private var underFire = false
    private var hubTab = 0
    private var shopSel = equip
    private var flashMsg = ""
    private var flashMsgT = 0f
    private val photo: Array<Bitmap> = loadTiles(context)
    private val peopleBmp: Array<Bitmap> = loadPeople(context)
    private val bulletBmp: Bitmap = BitmapFactory.decodeResource(
        context.resources, R.drawable.bullet_cam, BitmapFactory.Options().apply { inScaled = false }
    )
    private val bulletDst = RectF()

    private val people = ArrayList<Person>()
    private val drawOrder = ArrayList<Person>()
    private val puffs = ArrayList<Puff>()
    private lateinit var target: Person
    private var targetDesc = ""
    private var wind = 0f
    private var assist = true
    private val briefLines = ArrayList<String>()

    private var state = ST_HUB
    private var scoped = false
    private var camX = 300f
    private var camY = 300f
    private var aimX = 0f
    private var aimY = 0f
    private var zoom = 5f
    private var maxZ = 10f
    private var zoomNow = 1f

    private var ammo = 5
    private var boltReady = true
    private var needBolt = false
    private var boltT = 0f
    private var boltClosed = true

    private var holdingBreath = false
    private var stamina = 1f
    private var swayAmp = 1.1f
    private var swayTime = 0f
    private var recoil = 0f

    private var pendingFail: String? = null
    private var failT = 0f

    private var camT = 0f
    private var camFromX = 0f
    private var camFromY = 0f
    private var camToX = 0f
    private var camToY = 0f
    private var camZ0 = 5f
    private var camHead = false
    private var camImpactDone = false
    private var camZEnd = 20f

    private var resultSuccess = false
    private var resultReason = ""
    private var resultReward = 0
    private var shotsFired = 0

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
    private val scopeBtn = RectF(40f, 770f, 290f, 870f)
    private val exitBtn = RectF(1440f, 20f, 1580f, 90f)
    private val fireX = 1440f
    private val fireY = 730f
    private val fireR = 95f
    private val boltBtn = RectF(1150f, 780f, 1320f, 865f)
    private val breathBtn = RectF(30f, 770f, 250f, 865f)
    private val zoomRect = RectF(1490f, 150f, 1570f, 560f)
    private val startBtn = RectF(820f, 690f, 1120f, 775f)
    private val briefBack = RectF(480f, 690f, 780f, 775f)
    private val resultMain = RectF(560f, 560f, 1040f, 650f)
    private val resultMenu = RectF(650f, 675f, 950f, 750f)
    private val tabMissions = RectF(470f, 105f, 790f, 175f)
    private val tabRifles = RectF(810f, 105f, 1130f, 175f)
    private val buyBtn = RectF(1080f, 755f, 1560f, 840f)

    // ================= Boyalar =================
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val limb = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val sprPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val sprSrc = Rect()
    private val sprDst = RectF()
    private val body = Path()
    private val photoPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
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
    private val tint = Paint().apply { color = Color.argb(28, 40, 70, 60) }
    private val assistPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 40, 30) }
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 50, 40) }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 34f; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        setShadowLayer(4f, 0f, 2f, Color.BLACK)
    }
    private val textCenter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 34f; textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        setShadowLayer(4f, 0f, 2f, Color.BLACK)
    }
    private val textBody = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(215, 220, 225); textSize = 32f
    }
    private val bigText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 72f; textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        setShadowLayer(6f, 0f, 3f, Color.BLACK)
    }
    private val panel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(225, 18, 20, 24) }
    private val btnFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(210, 32, 35, 40) }
    private val btnHot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(230, 170, 40, 30) }
    private val btnGreen = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(230, 40, 130, 60) }
    private val btnStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 3f
    }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val vignette = Paint().apply {
        shader = RadialGradient(
            VW / 2f, VH / 2f, VW * 0.62f,
            intArrayOf(Color.argb(0, 0, 0, 0), Color.argb(0, 0, 0, 0), Color.argb(170, 0, 0, 0)),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
    }

    private val scopeClip = Path().apply { addCircle(SCX, SCY, SCOPE_R, Path.Direction.CW) }
    private val scopeMask = Path().apply {
        fillType = Path.FillType.EVEN_ODD
        addRect(-50f, -50f, VW + 50f, VH + 50f, Path.Direction.CW)
        addCircle(SCX, SCY, SCOPE_R, Path.Direction.CW)
    }
    private val triPath = Path()
    // Birinci şahıs tüfek ve eller: 3B olarak önceden hesaplanmış, saydam arka planlı resim
    private val rifleBmps = arrayOfNulls<Bitmap>(Rifles.all.size)
    private fun rifleBmp(i: Int): Bitmap = rifleBmps[i] ?: BitmapFactory.decodeResource(
        context.resources, Rifles.all[i].image, BitmapFactory.Options().apply { inScaled = false }
    ).also { rifleBmps[i] = it }
    private val rifleDst = RectF()
    private val objPanel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 10, 12, 16) }
    private val objText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 28f; textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val hintText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 255, 255, 255); textSize = 24f; textAlign = Paint.Align.CENTER
        setShadowLayer(4f, 0f, 2f, Color.BLACK)
    }
    private val ledgePath = Path().apply {
        moveTo(0f, 835f); lineTo(VW, 805f); lineTo(VW, VH); lineTo(0f, VH); close()
    }
    private val ledgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 805f, 0f, VH,
            intArrayOf(Color.rgb(150, 146, 138), Color.rgb(118, 114, 106), Color.rgb(62, 60, 56)),
            floatArrayOf(0f, 0.12f, 1f), Shader.TileMode.CLAMP
        )
    }
    private val ledgeEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(178, 174, 165); strokeWidth = 3f }

    init {
        buildMission()
        state = ST_HUB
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
        people.clear()
        puffs.clear()
        state = ST_BRIEF
        scoped = false
        ammo = rifle.mag
        maxZ = rifle.maxZoom
        zoom = min(zoom, maxZ)
        guards = guardsFor(level)
        hp = 100f
        hurtT = 0f
        underFire = false
        boltReady = true
        needBolt = false
        boltT = 0f
        pendingFail = null
        stamina = 1f
        shotsFired = 0
        assist = level <= 3

        // Rüzgâr hafif: ilk görevlerde neredeyse yok, en fazla 3 m/s
        val windMax = min(0.4f + level * 0.2f, 3f)
        wind = (if (rnd.nextBoolean()) 1f else -1f) * (0.3f + rnd.nextFloat() * 0.7f) * windMax

        // Siviller
        val nCiv = min(12 + level * 2, 32)
        repeat(nCiv) {
            if (rnd.nextFloat() < 0.15f) people.add(makePerson(rnd, null, false))
            else people.add(makePerson(rnd, walkPaths[rnd.nextInt(walkPaths.size)], false))
        }

        // Hedef
        val spec: WPath? = when (level) {
            1 -> roofNear
            2 -> pA
            3 -> pE
            4 -> pH
            5 -> pL
            6 -> null
            7 -> pI
            8 -> roofTall
            9 -> pJ
            10 -> pF
            11 -> pK
            12 -> roofWhite
            else -> arrayOf(pE, pH, pK, pL, pI, pJ, null, roofTall, roofWhite, pD, pF)[rnd.nextInt(11)]
        }
        target = makePerson(rnd, spec, true, armedTarget(level))
        if (level == 1) target.canWalk = false
        people.add(target)
        // Korumalar: koyu takım elbiseli, silahlı; hedefin yakınında dolaşır
        repeat(guards) { gi ->
            val g = makePerson(rnd, spec, false, true)
            if (spec != null) {
                g.t = (target.t + (if (gi % 2 == 0) 1f else -1f) * (8f + gi * 6f) * target.s).coerceIn(0f, spec.len)
                g.place()
            } else {
                g.x = target.x + (if (gi % 2 == 0) 1f else -1f) * (8f + gi * 5f)
                g.y = target.y
            }
            people.add(g)
        }
        targetDesc = spec?.desc ?: "büyük apartmanın balkonlarından birinde"

        camX = (target.x - VIEW_W / 2f + (rnd.nextFloat() * 2f - 1f) * 350f).coerceIn(0f, WORLD_W - VIEW_W)
        camY = (target.y - VIEW_H / 2f + (rnd.nextFloat() * 2f - 1f) * 200f).coerceIn(0f, WORLD_H - VIEW_H)
        aimX = target.x + (rnd.nextFloat() * 2f - 1f) * 250f
        aimY = target.y + (rnd.nextFloat() * 2f - 1f) * 120f

        briefLines.clear()
        briefLines.add("Hedef: kırmızı ceketli, siyah şapkalı adam.")
        briefLines.add("Konum: $targetDesc.")
        briefLines.add("Mesafe: yaklaşık ${(distAt(target.y) / 10f).roundToInt() * 10} m   •   Rüzgâr: ${fmt1(abs(wind))} m/s ${if (wind > 0) "→" else "←"}")
        briefLines.add("Ödül: ${money(missionReward())}${if (level < unlocked) " (tekrar oynandığı için azaltıldı)" else ""}")
        briefLines.add("Tüfeğin: ${rifle.name}  (Güç ${rifle.power}, ${rifle.mag} mermi)")
        briefLines.add(
            when {
                guards > 0 -> "DİKKAT: Hedef silahlı ve yanında $guards silahlı koruma (siyah takım) var. Fark edilirsen sana ateş ederler; korumaları vurabilirsin. Sivil vurursan görev biter."
                armedTarget(level) -> "DİKKAT: Hedef silahlı. Iskalarsan sana ateş eder. Sivil vurursan görev biter."
                else -> "Hedef silahsız. Sivil vurursan görev biter."
            }
        )
        briefLines.add(
            if (assist) "İpucu: Dürbündeki kırmızı nokta merminin gideceği yeri gösterir."
            else "İpucu: Dürbünün altında ne kadar düzeltme gerektiği yazar."
        )
    }

    private fun makePerson(rnd: Random, path: WPath?, isTarget: Boolean, armed: Boolean = false): Person {
        val guard = armed && !isTarget
        val jackets = intArrayOf(
            Color.rgb(40, 60, 110), Color.rgb(60, 90, 60), Color.rgb(90, 90, 95), Color.rgb(120, 90, 60),
            Color.rgb(200, 190, 160), Color.rgb(30, 30, 35), Color.rgb(230, 230, 230), Color.rgb(210, 170, 40),
            Color.rgb(70, 120, 150), Color.rgb(100, 60, 110), Color.rgb(150, 150, 140)
        )
        val pantsC = intArrayOf(Color.rgb(40, 50, 80), Color.rgb(35, 35, 40), Color.rgb(90, 80, 65), Color.rgb(60, 70, 90), Color.rgb(120, 115, 100))
        val skins = intArrayOf(Color.rgb(235, 200, 170), Color.rgb(210, 165, 125), Color.rgb(160, 110, 75), Color.rgb(110, 75, 50))
        val hairs = intArrayOf(Color.rgb(30, 25, 20), Color.rgb(90, 60, 35), Color.rgb(170, 140, 90), Color.rgb(140, 140, 140))
        val civHats = intArrayOf(Color.rgb(120, 85, 50), Color.rgb(150, 150, 150), Color.rgb(50, 70, 120))

        val jacket = when {
            isTarget -> Color.rgb(200, 28, 28)
            guard -> Color.rgb(24, 24, 28)
            else -> jackets[rnd.nextInt(jackets.size)]
        }
        val pants = if (isTarget || guard) Color.rgb(30, 30, 34) else pantsC[rnd.nextInt(pantsC.size)]
        val hat = when {
            isTarget -> Color.rgb(12, 12, 12)
            guard -> 0
            rnd.nextFloat() < 0.2f -> civHats[rnd.nextInt(civHats.size)]
            else -> 0
        }
        val skin = skins[rnd.nextInt(skins.size)]
        val hair = hairs[rnd.nextInt(hairs.size)]
        val longHair = !isTarget && !guard && rnd.nextFloat() < 0.35f
        // Boy ve yapı farkı: herkes aynı kalıptan çıkmış gibi görünmesin
        val hs = if (isTarget) 1.02f else 0.93f + rnd.nextFloat() * 0.12f - (if (longHair) 0.03f else 0f)
        val ws = (if (longHair) 0.92f else 1f) * (0.92f + rnd.nextFloat() * 0.16f)
        val phone = !isTarget && !guard && rnd.nextFloat() < 0.3f
        return if (path != null) {
            Person(path, rnd.nextFloat() * path.len, 0f, 0f, jacket, pants, skin, hair, hat, isTarget, longHair, ws, hs, phone, armed)
        } else {
            val i = rnd.nextInt(balconies.size / 2)
            Person(null, 0f, balconies[i * 2] + (rnd.nextFloat() - 0.5f) * 12f, balconies[i * 2 + 1],
                jacket, pants, skin, hair, hat, isTarget, longHair, ws, hs, phone, armed)
        }
    }

    // ================= Atış ve balistik =================

    private fun effAimX() = aimX + swayAmp * rifle.stability * 2.25f * (sin(swayTime * 0.83f) + 0.5f * sin(swayTime * 2.1f + 1f)) / 1.5f
    private fun effAimY() = aimY + swayAmp * rifle.stability * 2.25f * (0.8f * sin(swayTime * 1.17f + 0.5f) + 0.4f * sin(swayTime * 2.7f)) / 1.2f

    /** Gökyüzü mü? (Fotoğraftaki ufuk çizgisi kabaca) */
    private fun isSky(x: Float, y: Float) = if (x in 500f..850f) y < 30f else y < 95f

    private fun personAt(px: Float, py: Float): Pair<Person?, Int> {
        sortPeople()
        for (k in drawOrder.indices.reversed()) {
            val p = drawOrder[k]
            val h = p.hit(px, py)
            if (h != HIT_NONE) return p to h
        }
        return null to HIT_NONE
    }

    private fun depthAt(px: Float, py: Float): Float? {
        val (p, _) = personAt(px, py)
        if (p != null) return distAt(p.y)
        if (isSky(px, py)) return null
        return distAt(py)
    }

    /** Mermi düşüşü (metre). */
    private fun dropM(d: Float): Float {
        val t = d / rifle.velocity
        return 0.5f * 9.81f * t * t
    }

    /**
     * Nişangâha göre düşüş (piksel). Dürbün ZERO metreye sıfırlanmıştır: o mesafede mermi tam
     * artı işaretine gider; daha uzakta aşağıya, daha yakında biraz yukarıya düşer.
     */
    private fun dropPx(d: Float): Float {
        val m = dropM(d) - dropM(ZERO) * (d / ZERO)
        return m * K / d
    }

    private fun driftPx(d: Float): Float {
        val t = d / rifle.velocity
        return wind * t * 0.35f * (1f - rifle.windRes) * K / d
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
        if (rifle.semi) {
            // Yarı otomatik: gaz basıncı bir sonraki fişeği kendisi sürer
            needBolt = false
            boltClosed = true
            boltT = rifle.cycle
        } else {
            needBolt = true
        }
        val ax = effAimX()
        val ay = effAimY()
        val d = depthAt(ax, ay) ?: 1500f
        val ix = ax + driftPx(d)
        val iy = ay + dropPx(d)
        val (p, h) = personAt(ix, iy)

        if (p != null && (h == HIT_BODY || h == HIT_HEAD)) {
            if (p.isTarget) {
                // Vuracağı anlaşıldı: önce söz, sonra tüfek sesi ve mermi kamerası
                startQuote(ax, ay, ix, iy, h == HIT_HEAD)
                return
            }
            if (p.armed) {
                // Silahlı koruma: vurmak serbest
                shotSound()
                recoil = 1f
                p.kill()
                sounds.impact()
                val s = p.s
                puffs.add(Puff(ix, iy, 0.1f * s, 0.7f * s, Color.rgb(150, 25, 25)))
                if (!rifle.silenced) alertAll(ix) else alertNear(p, ix)
                showMsg("Koruma etkisiz!")
                if (ammo == 0) {
                    pendingFail = "Mermin bitti!"
                    failT = 2.5f
                }
                return
            }
            shotSound()
            recoil = 1f
            p.kill()
            sounds.impact()
            alertAll(ix)
            pendingFail = "Sivil vuruldu!"
            failT = 1.5f
            return
        }
        shotSound()
        recoil = 1f
        if (!isSky(ix, iy)) {
            val s = ppm(iy)
            puffs.add(Puff(ix, iy, 0.3f * s, 1.2f * s, Color.rgb(170, 160, 145)))
        }
        // Susturuculu tüfekle ıskalayınca kimse fark etmez
        if (!rifle.silenced) alertAll(ix)
        if (ammo == 0) {
            pendingFail = "Mermin bitti!"
            failT = 2.5f
        }
    }

    private fun alertAll(fromX: Float) {
        for (p in people) {
            if (!p.alive || p.state == P_PANIC) continue
            p.alertFromX = fromX
            p.alertDelay = 0.25f + distAt(p.y) / 1200f + Random.nextFloat() * 0.5f
        }
    }

    /** Susturuculu atışta yalnızca yakındakiler (ölen kişinin çevresi) fark eder. */
    private fun alertNear(dead: Person, fromX: Float) {
        for (p in people) {
            if (!p.alive || p.state == P_PANIC || p.state == P_SHOOT) continue
            if (abs(p.x - dead.x) < 6f * p.s && abs(p.y - dead.y) < 60f) {
                p.alertFromX = fromX
                p.alertDelay = 0.4f + Random.nextFloat() * 0.6f
            }
        }
    }

    /** Silahlı kişiler nişancıya ateş eder. Uzaklık arttıkça isabet düşer, her atışta biraz düzelir. */
    private fun updateShooters(dt: Float) {
        if (hurtT > 0f) hurtT -= dt
        for (p in people) {
            if (p.state != P_SHOOT) continue
            p.shootT -= dt
            if (p.shootT > 0f) continue
            p.shots++
            p.muzzle = 0.09f
            p.shootT = 1.3f + Random.nextFloat() * 1.5f
            val d = distAt(p.y)
            sounds.enemyShot((0.85f - d / 900f).coerceIn(0.25f, 0.8f))
            if (!underFire) {
                underFire = true
                showMsg("Fark edildin! Sana ateş ediyorlar!")
            }
            val chance = (0.42f - d / 1400f + p.shots * 0.05f).coerceIn(0.1f, 0.6f)
            if (Random.nextFloat() < chance) {
                val dmg = 12f + Random.nextFloat() * 12f
                hp = max(0f, hp - dmg)
                hurtT = 0.7f
                recoil = max(recoil, 0.7f)
                sounds.impact()
                if (hp <= 0f) {
                    finish(false, "Vuruldun! Düşman seni fark edip öldürdü.")
                    return
                }
            } else {
                sounds.nearMiss(0.6f)
            }
        }
    }

    private fun shotSound() {
        if (rifle.silenced) sounds.silencedShot() else sounds.sniperShot()
    }

    private fun showMsg(m: String) {
        flashMsg = m
        flashMsgT = 3f
    }

    private fun missionReward() = if (level < unlocked) rewardFor(level) * 3 / 10 else rewardFor(level)

    private fun money(v: Int): String {
        val sb = StringBuilder(v.toString())
        var i = sb.length - 3
        while (i > 0) {
            sb.insert(i, '.')
            i -= 3
        }
        return "$sb $"
    }

    private fun bolt() {
        if (!needBolt || boltT > 0f) return
        needBolt = false
        boltT = rifle.cycle
        boltClosed = false
        sounds.rackBack()
    }

    private var quoteT = 0f
    private var quoteAll = 0f
    private var quoteDoneAt = -1f
    @Volatile private var speechDone = true
    private var lastQuote = -1
    private var player: MediaPlayer? = null

    /** Sözlerin ses kayıtları (Microsoft Tolga sesiyle hazırlandı: tools/make_quotes.ps1, tools/fx_quotes.py). */
    private val quoteSounds = intArrayOf(
        R.raw.soz_0, R.raw.soz_1, R.raw.soz_2, R.raw.soz_3, R.raw.soz_4, R.raw.soz_5, R.raw.soz_6,
        R.raw.soz_7, R.raw.soz_8, R.raw.soz_9, R.raw.soz_10, R.raw.soz_11, R.raw.soz_12, R.raw.soz_13
    )

    private fun startQuote(ax: Float, ay: Float, ix: Float, iy: Float, head: Boolean) {
        state = ST_QUOTE
        quoteT = 0f
        quoteAll = 0f
        quoteDoneAt = -1f
        camFromX = ax
        camFromY = ay
        camToX = ix
        camToY = iy
        camHead = head
        dragId = -1
        holdingBreath = false
        var i = Random.nextInt(quoteSounds.size)
        if (i == lastQuote) i = (i + 1) % quoteSounds.size
        lastQuote = i
        stopQuoteSound()
        speechDone = false
        val mp = MediaPlayer.create(context, quoteSounds[i])
        if (mp == null) {
            speechDone = true
        } else {
            player = mp
            mp.setOnCompletionListener { speechDone = true }
            // Ekran karardıktan hemen sonra başlasın
            postDelayed({ if (player === mp) mp.start() }, 350)
        }
    }

    private fun stopQuoteSound() {
        val mp = player ?: return
        player = null
        try {
            mp.stop()
        } catch (_: IllegalStateException) {
        }
        mp.release()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stopQuoteSound()
    }

    /** Söz okunurken: yazı yok; ekran kararır, kenarlar nefes alır gibi koyulaşıp açılır. */
    private fun drawQuote(c: Canvas) {
        val fadeIn = (quoteT / 0.35f).coerceIn(0f, 1f)
        val fadeOut = if (quoteDoneAt < 0f) 1f else (1f - (quoteT - quoteDoneAt) / 0.35f).coerceIn(0f, 1f)
        val a = min(fadeIn, fadeOut)
        fill.color = Color.argb((150 * a).toInt(), 0, 0, 0)
        c.drawRect(0f, 0f, VW, VH, fill)
        val pulse = 0.5f + 0.5f * sin(quoteT * 2.2f)
        vignette.alpha = (255 * a * (0.7f + 0.3f * pulse)).toInt()
        c.drawRect(0f, 0f, VW, VH, vignette)
        vignette.alpha = 255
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
        // Sonunda hedef ekranın yarısından biraz fazlasını kaplasın
        camZEnd = (VH * 0.6f / (1.8f * target.s)).coerceIn(camZ0 + 2f, 30f)
        dragId = -1
        holdingBreath = false
    }

    private fun bulletCamImpact() {
        camImpactDone = true
        target.kill()
        sounds.impact()
        val s = target.s
        puffs.add(Puff(camToX, camToY, 0.12f * s, 0.9f * s, Color.rgb(150, 25, 25)))
        puffs.add(Puff(camToX + 0.4f * s, camToY + 0.2f * s, 0.1f * s, 0.6f * s, Color.rgb(170, 160, 145)))
        alertAll(camToX)
    }

    private fun finish(success: Boolean, reason: String) {
        state = ST_RESULT
        scoped = false
        holdingBreath = false
        resultSuccess = success
        resultReason = reason
        if (success) {
            val base = missionReward()
            resultReward = base + (if (camHead) base / 4 else 0)
            gold += resultReward
            if (level == unlocked) unlocked = level + 1
            prefs.edit().putInt(KEY_LEVEL, unlocked).putInt(KEY_GOLD, gold).apply()
        } else {
            resultReward = 0
        }
    }

    // ================= Güncelleme =================

    private fun update(dtReal: Float) {
        var dt = dtReal
        if (state == ST_QUOTE) {
            // Dünya donar; söz bitince tetik çekilir
            quoteT += dtReal
            quoteAll += dtReal
            // Ses bitince (ya da en geç 10 saniyede) kısa bir sessizlik, sonra tetik
            if (quoteDoneAt < 0f && (speechDone || quoteAll > 10f)) quoteDoneAt = quoteT
            if (quoteDoneAt >= 0f && quoteT >= quoteDoneAt + 0.35f) {
                stopQuoteSound()
                shotSound()
                recoil = 1f
                startBulletCam(camFromX, camFromY, camToX, camToY, camHead)
            }
            return
        }
        if (state == ST_CAM) {
            camT += dtReal
            dt = if (!camImpactDone) dtReal * 0.03f else dtReal * 0.35f
            if (!camImpactDone && camT >= CAM_FLIGHT) bulletCamImpact()
            if (camT >= CAM_FLIGHT + 1.8f) {
                finish(true, if (camHead) "Kafadan vuruş!" else "Hedef etkisiz hale getirildi.")
            }
        }
        swayTime += dtReal
        if (flashMsgT > 0f) flashMsgT -= dtReal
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
            holdingBreath && stamina > 0.01f -> 0.15f
            holdingBreath -> 2.2f
            else -> 1.0f
        }
        swayAmp += (targetAmp - swayAmp) * min(1f, dtReal * 4f)
        recoil *= exp(-dtReal * 6f)

        if (boltT > 0f) {
            boltT -= dtReal
            if (!boltClosed && boltT < rifle.cycle * 0.5f) {
                boltClosed = true
                sounds.slideForward()
            }
            if (boltT <= 0f) {
                boltT = 0f
                boltReady = true
            }
        }

        if (state == ST_PLAY) updateShooters(dtReal)
        if (state == ST_PLAY) {
            val pf = pendingFail
            if (target.state == P_GONE) {
                finish(false, "Hedef kaçtı!")
            } else if (pf != null) {
                failT -= dtReal
                if (failT <= 0f) finish(false, pf)
            }
        }
    }

    private fun sortPeople() {
        drawOrder.clear()
        drawOrder.addAll(people)
        drawOrder.sortBy { it.y }
    }

    // ================= Dokunma =================

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                onDown((e.getX(i) - offX) / scale, (e.getY(i) - offY) / scale, e.getPointerId(i))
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
                            aimY = (aimY + dy / zoom * 0.8f).coerceIn(0f, WORLD_H)
                        } else {
                            // Parmak hangi yöne giderse bakış da o yöne döner (dürbündeki gibi)
                            camX = (camX + dx / WS).coerceIn(0f, WORLD_W - VIEW_W)
                            camY = (camY + dy / WS).coerceIn(0f, WORLD_H - VIEW_H)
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
            ST_HUB -> onHubDown(x, y)
            ST_BRIEF -> {
                if (startBtn.contains(x, y)) {
                    state = ST_PLAY
                    sounds.click(0.5f)
                } else if (briefBack.contains(x, y)) {
                    state = ST_HUB
                    sounds.click(0.5f)
                }
            }
            ST_QUOTE -> {
                stopQuoteSound()
                speechDone = true
            }
            ST_RESULT -> {
                if (resultMain.contains(x, y)) {
                    if (resultSuccess) {
                        if (level >= MISSIONS) {
                            state = ST_HUB
                            hubTab = 0
                            return
                        }
                        level++
                    }
                    buildMission()
                    sounds.click(0.5f)
                } else if (resultMenu.contains(x, y)) {
                    state = ST_HUB
                    sounds.click(0.5f)
                }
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
                            camX = (aimX - VIEW_W / 2f).coerceIn(0f, WORLD_W - VIEW_W)
                            camY = (aimY - VIEW_H / 2f).coerceIn(0f, WORLD_H - VIEW_H)
                        }
                        hypot(x - fireX, y - fireY) < fireR -> fire()
                        !rifle.semi && boltBtn.contains(x, y) -> bolt()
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
                        aimX = camX + VIEW_W / 2f
                        aimY = camY + VIEW_H / 2f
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
        zoom = MIN_Z + f * (maxZ - MIN_Z)
    }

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
            state == ST_QUOTE || (state == ST_PLAY && scoped) -> drawScope(canvas)
            state == ST_HUB -> drawHubBack(canvas)
            else -> drawWide(canvas)
        }
        if (state == ST_QUOTE) drawQuote(canvas)
        when (state) {
            ST_HUB -> drawHub(canvas)
            ST_BRIEF -> drawBrief(canvas)
            ST_RESULT -> drawResult(canvas)
            ST_PLAY -> drawPlayHud(canvas)
        }
        canvas.restore()
        postInvalidateOnAnimation()
    }

    private fun drawWorld(c: Canvas, l: Float, r: Float, t: Float, b: Float, z: Float) {
        zoomNow = z
        // Fotoğraf: 2x2 parça, her biri 800x600 sanal birim
        for (j in 0..1) {
            for (i in 0..1) {
                val x0 = i * 800f
                val y0 = j * 600f
                if (x0 > r || x0 + 800f < l || y0 > b || y0 + 600f < t) continue
                tileDst.set(x0, y0, x0 + 800.5f, y0 + 600.5f)
                c.drawBitmap(photo[j * 2 + i], null, tileDst, photoPaint)
            }
        }
        sortPeople()
        for (p in drawOrder) {
            if (p.x < l - 40f || p.x > r + 40f || p.y < t - 10f || p.y - 2f * p.s > b + 10f) continue
            p.draw(c)
        }
        for (p in puffs) {
            val a = ((1f - p.life / p.maxLife) * 200f).toInt().coerceIn(0, 255)
            fill.color = Color.argb(a, Color.red(p.color), Color.green(p.color), Color.blue(p.color))
            c.drawCircle(p.x, p.y, p.r, fill)
        }
        for (p in people) {
            if (p.state != P_SHOOT) continue
            if (p.muzzle > 0f) {
                fill.color = Color.argb(230, 255, 220, 120)
                c.drawCircle(p.gunX, p.gunY, max(0.22f * p.s, 5f / z), fill)
                fill.color = Color.argb(255, 255, 255, 230)
                c.drawCircle(p.gunX, p.gunY, max(0.1f * p.s, 2.5f / z), fill)
            }
            if (!p.isTarget) {
                // Ateş edenin üstünde turuncu uyarı
                val sz = 7f / z
                val ty = p.headY - 0.35f * p.s - 4f / z
                fill.color = Color.rgb(255, 150, 30)
                c.drawCircle(p.x, ty - sz, sz, fill)
            }
        }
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

    private val tileDst = RectF()

    private fun drawWide(c: Canvas) {
        c.save()
        c.scale(WS, WS)
        c.translate(-camX, -camY)
        drawWorld(c, camX, camX + VIEW_W, camY, camY + VIEW_H, WS)
        c.restore()
        // Üstünde durduğumuz çatının beton kenarı ve tüfek
        c.drawPath(ledgePath, ledgePaint)
        c.drawLine(0f, 835f, VW, 805f, ledgeEdge)
        if (state == ST_PLAY || state == ST_BRIEF) {
            // Resim 1,5 kat çözünürlükte; nefes alırken çok hafif oynar
            val bmp = rifleBmp(equip)
            val bx = rifle.imgX + sin(swayTime * 0.9f) * 3f
            val by = rifle.imgY + sin(swayTime * 1.4f + 1f) * 2.5f + 4f
            rifleDst.set(bx, by, bx + bmp.width / 1.5f, by + bmp.height / 1.5f)
            c.drawBitmap(bmp, null, rifleDst, photoPaint)
        }
        if (target.alive) {
            // Hedef ekranın dışındaysa kenarda onu gösteren ok
            val sx = (target.x - camX) * WS
            val sy = (target.headY - camY) * WS
            if (sx < 0f || sx > VW || sy < 0f || sy > 800f) {
                val ax = sx.coerceIn(60f, VW - 60f)
                val ay = sy.coerceIn(150f, 760f)
                val ang = Math.toDegrees(atan2((sy - 450f).toDouble(), (sx - VW / 2f).toDouble())).toFloat()
                c.save()
                c.translate(ax, ay)
                c.rotate(ang)
                triPath.reset()
                triPath.moveTo(30f, 0f)
                triPath.lineTo(-12f, -24f)
                triPath.lineTo(-12f, 24f)
                triPath.close()
                c.drawPath(triPath, markerPaint)
                c.restore()
            }
        }
    }

    private fun drawScope(c: Canvas) {
        val ex = effAimX()
        val ey = effAimY()
        c.save()
        c.clipPath(scopeClip)
        c.drawColor(Color.rgb(20, 22, 24))
        c.translate(SCX, SCY + recoil * 90f)
        c.scale(zoom, zoom)
        c.translate(-ex, -ey)
        val half = SCOPE_R / zoom + 10f
        drawWorld(c, ex - half, ex + half, ey - half - 120f / zoom, ey + half, zoom)
        c.restore()

        c.drawCircle(SCX, SCY, SCOPE_R, tint)
        c.drawCircle(SCX, SCY, SCOPE_R, lensPaint)
        c.drawPath(scopeMask, black)
        c.drawCircle(SCX, SCY, SCOPE_R, ringPaint)

        val r = SCOPE_R
        c.drawLine(SCX - r, SCY, SCX - r * 0.55f, SCY, reticleThick)
        c.drawLine(SCX + r * 0.55f, SCY, SCX + r, SCY, reticleThick)
        c.drawLine(SCX, SCY + r * 0.55f, SCX, SCY + r, reticleThick)
        c.drawLine(SCX - r * 0.55f, SCY, SCX + r * 0.55f, SCY, reticle)
        c.drawLine(SCX, SCY - r, SCX, SCY + r * 0.55f, reticle)
        val mil = K / 1000f * zoom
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
        if (!assist && d != null && state == ST_PLAY) {
            // Nişanı kaç nokta kaydırmak gerektiğini yazar (dürbündeki noktalar 1 mil aralıklı)
            val mil = K / 1000f
            val up = dropPx(d) / mil
            val side = -driftPx(d) / mil
            val parts = ArrayList<String>()
            dots(up)?.let { parts.add("$it nokta ${if (up > 0) "yukarı" else "aşağı"}") }
            dots(side)?.let { parts.add("$it nokta ${if (side > 0) "sağa" else "sola"}") }
            val msg = if (parts.isEmpty()) "Tam artıya nişan al" else "Nişanı kaydır: " + parts.joinToString(", ")
            c.drawText(msg, SCX, 832f, hintText)
        }
    }

    /**
     * Mermi kamerası: kamera merminin arkasına geçer ve onunla birlikte hedefe doğru süzülür.
     * Dünya sabit hızla yaklaşıyormuş gibi büyür; mermi ekranda kalır, sonunda hedefe girer.
     */
    private fun drawBulletCam(c: Canvas) {
        val f = min(1f, camT / CAM_FLIGHT)
        // Yakınlaşma: kalan mesafe azaldıkça görüntü büyür (gerçek uçuş hissi)
        val kk = 1f - camZ0 / camZEnd
        val z = if (camImpactDone) camZEnd * (1f + 0.05f * min(1f, (camT - CAM_FLIGHT))) else camZ0 / (1f - kk * f)
        // Merkez, nişan noktasından vuruş noktasına kayar; mermi düşüşü ve rüzgâr kayması bu yolda görünür
        val g = f
        val wob = if (camImpactDone) 0f else sin(camT * 9f) * 1.2f / z
        val cx = camFromX + (camToX - camFromX) * g + wob
        val cy = camFromY + (camToY - camFromY) * g
        c.save()
        c.translate(VW / 2f, VH / 2f)
        c.rotate(if (camImpactDone) 0f else sin(camT * 2.3f) * 2.5f)
        c.scale(z, z)
        c.translate(-cx, -cy)
        drawWorld(c, cx - VW / 1.6f / z, cx + VW / 1.6f / z, cy - VW / 1.6f / z, cy + VW / 1.6f / z, z)
        c.restore()

        if (!camImpactDone) {
            // Hız çizgileri: ekranın ortasından dışa doğru akar
            trailPaint.shader = null
            for (i in 0 until 26) {
                val ang = i * 2.39996f
                val ph = (camT * 2.2f + i * 0.37f) % 1f
                val r0 = 120f + ph * 700f
                val r1 = r0 + 60f + ph * 160f
                trailPaint.color = Color.argb((90 * ph).toInt(), 255, 255, 255)
                trailPaint.strokeWidth = 1.5f + ph * 3f
                val ca = kotlin.math.cos(ang)
                val sa = sin(ang)
                c.drawLine(VW / 2f + ca * r0, VH / 2f + sa * r0 * 0.7f, VW / 2f + ca * r1, VH / 2f + sa * r1 * 0.7f, trailPaint)
            }
            // Mermi: burnu ekranın ortasındaki hedefe bakar; son anda hedefe girer
            val end = ((f - 0.86f) / 0.14f).coerceIn(0f, 1f)
            val bs = 1.5f * (1f - end * end)
            if (bs > 0.02f) {
                val noseX = 304f
                val noseY = 160f
                val px = VW / 2f - 70f * (1f - end) + sin(camT * 13f) * 2f
                val py = VH / 2f + 45f * (1f - end) + sin(camT * 11f + 1f) * 2f
                // Merminin arkasındaki hava dalgaları
                for (i in 0 until 4) {
                    val ph = (camT * 3f + i * 0.25f) % 1f
                    trailPaint.color = Color.argb((70 * (1f - ph)).toInt(), 255, 255, 255)
                    trailPaint.strokeWidth = 2f
                    trailPaint.style = Paint.Style.STROKE
                    val rx = (40f + ph * 160f) * bs
                    val cxr = px - (noseX - 140f + ph * 230f) * bs
                    val cyr = py - (noseY - 200f - ph * 100f) * bs
                    c.drawOval(cxr - rx * 0.45f, cyr - rx, cxr + rx * 0.45f, cyr + rx, trailPaint)
                    trailPaint.style = Paint.Style.FILL
                }
                bulletDst.set(px - noseX * bs, py - noseY * bs, px + (bulletBmp.width - noseX) * bs, py + (bulletBmp.height - noseY) * bs)
                c.save()
                c.rotate(sin(camT * 17f) * 1.5f, px, py)
                c.drawBitmap(bulletBmp, null, bulletDst, photoPaint)
                c.restore()
            }
            // Kenar kararması
            c.drawRect(0f, 0f, VW, VH, vignette)
        }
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
            val dLeft = ((1f - f) * distAt(camToY)).roundToInt()
            c.drawText("AĞIR ÇEKİM  •  $dLeft m", VW / 2f, 55f, textCenter)
        }
    }

    private fun drawPlayHud(c: Canvas) {
        if (hurtT > 0f) {
            // Vurulunca ekran kızarır
            c.drawColor(Color.argb((hurtT / 0.7f * 140f).toInt().coerceIn(0, 140), 180, 0, 0))
        }
        if (hp < 35f) {
            val pulse = 0.5f + 0.5f * sin(swayTime * 5f)
            c.drawColor(Color.argb((40 + 40 * pulse).toInt(), 150, 0, 0))
        }
        drawButton(c, menuBtn, "MENÜ", btnFill)
        c.drawText("Görev $level", 200f, 62f, text)
        for (i in 0 until rifle.mag) {
            fill.color = if (i < ammo) Color.rgb(212, 167, 60) else Color.argb(70, 255, 255, 255)
            c.drawRoundRect(30f + i * 22f, 100f, 44f + i * 22f, 160f, 4f, 4f, fill)
        }
        hintText.textAlign = Paint.Align.LEFT
        c.drawText(rifle.name, 30f, 195f, hintText)
        // Can çubuğu
        fill.color = Color.argb(120, 0, 0, 0)
        c.drawRoundRect(30f, 210f, 290f, 236f, 8f, 8f, fill)
        fill.color = when {
            hp > 60f -> Color.rgb(80, 200, 100)
            hp > 30f -> Color.rgb(230, 180, 50)
            else -> Color.rgb(220, 60, 50)
        }
        c.drawRoundRect(30f, 210f, 30f + 260f * hp / 100f, 236f, 8f, 8f, fill)
        c.drawText("CAN ${hp.roundToInt()}", 300f, 232f, hintText)
        hintText.textAlign = Paint.Align.CENTER
        if (flashMsgT > 0f) {
            objText.color = Color.argb((255 * min(1f, flashMsgT)).toInt(), 255, 90, 70)
            c.drawText(flashMsg, VW / 2f, 230f, objText)
        }
        val arrow = if (wind > 0) "→" else "←"
        c.drawText("Rüzgâr ${fmt1(abs(wind))} m/s $arrow", VW / 2f, 38f, textCenter)

        if (scoped) {
            drawButton(c, exitBtn, "ÇIK", btnFill)
            fill.color = if (boltReady && ammo > 0) Color.argb(230, 170, 40, 30) else Color.argb(160, 80, 80, 80)
            c.drawCircle(fireX, fireY, fireR, fill)
            c.drawCircle(fireX, fireY, fireR, btnStroke)
            c.drawText("ATEŞ", fireX, fireY + 12f, textCenter)
            if (rifle.semi) {
                // yarı otomatikte sürgü düğmesi yok
            } else if (needBolt) {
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
            fill.color = Color.argb(150, 30, 33, 37)
            c.drawRoundRect(zoomRect, 30f, 30f, fill)
            c.drawRoundRect(zoomRect, 30f, 30f, btnStroke)
            val ky = zoomRect.bottom - (zoom - MIN_Z) / (maxZ - MIN_Z) * zoomRect.height()
            fill.color = Color.WHITE
            c.drawCircle(zoomRect.centerX(), ky.coerceIn(zoomRect.top + 20f, zoomRect.bottom - 20f), 22f, fill)
            c.drawText("YAKIN", zoomRect.centerX(), zoomRect.top - 15f, textCenter)
        } else {
            drawButton(c, scopeBtn, "DÜRBÜN", btnHot)
        }
        drawObjective(c)
    }

    /** Görev bilgisi oyun sırasında da, dürbünde de üstte görünür. */
    private fun drawObjective(c: Canvas) {
        val line1 = "HEDEF: Kırmızı ceketli, siyah şapkalı adam"
        val line2 = targetDesc.replaceFirstChar { it.uppercase() } + "  •  ~${(distAt(target.y) / 10f).roundToInt() * 10} m"
        val w = max(objText.measureText(line1), objText.measureText(line2)) + 40f
        val top = 52f
        c.drawRoundRect(VW / 2f - w / 2f, top, VW / 2f + w / 2f, top + 78f, 14f, 14f, objPanel)
        objText.color = Color.rgb(255, 120, 100)
        c.drawText(line1, VW / 2f, top + 32f, objText)
        objText.color = Color.rgb(225, 228, 232)
        c.drawText(line2, VW / 2f, top + 66f, objText)
        if (!scoped) {
            c.drawText("Parmağınla kaydırıp şehre bak, hedefi bulunca DÜRBÜN'e bas", VW / 2f, top + 112f, hintText)
        }
    }

    // ================= Görev seçimi ve silah mağazası =================

    private val tileW = 250f
    private val tileH = 120f
    private val tileX0 = (VW - (5 * 250f + 4 * 22f)) / 2f
    private val tileY0 = 205f
    private val rowX0 = 40f
    private val rowW = 520f
    private val rowH = 88f
    private val rowY0 = 200f
    private val tileRect = RectF()
    private val moneyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(255, 205, 80); textSize = 38f; textAlign = Paint.Align.RIGHT
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        setShadowLayer(4f, 0f, 2f, Color.BLACK)
    }
    private val smallLeft = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(200, 205, 212); textSize = 24f
    }

    private fun tileOf(n: Int): RectF {
        val i = n - 1
        val x = tileX0 + (i % 5) * (tileW + 22f)
        val y = tileY0 + (i / 5) * (tileH + 20f)
        tileRect.set(x, y, x + tileW, y + tileH)
        return tileRect
    }

    private fun rowOf(i: Int): RectF {
        val y = rowY0 + i * (rowH + 10f)
        tileRect.set(rowX0, y, rowX0 + rowW, y + rowH)
        return tileRect
    }

    private fun onHubDown(x: Float, y: Float) {
        when {
            menuBtn.contains(x, y) -> {
                onMenu()
                return
            }
            tabMissions.contains(x, y) -> {
                hubTab = 0
                sounds.click(0.4f)
                return
            }
            tabRifles.contains(x, y) -> {
                hubTab = 1
                shopSel = equip
                sounds.click(0.4f)
                return
            }
        }
        if (hubTab == 0) {
            for (n in 1..MISSIONS) {
                if (!tileOf(n).contains(x, y)) continue
                if (n > unlocked) {
                    showMsg("Bu görev kilitli: önce ${unlocked}. görevi bitir.")
                    sounds.click(0.6f)
                } else {
                    level = n
                    buildMission()
                    sounds.click(0.5f)
                }
                return
            }
        } else {
            for (i in Rifles.all.indices) {
                if (rowOf(i).contains(x, y)) {
                    shopSel = i
                    sounds.click(0.4f)
                    return
                }
            }
            if (buyBtn.contains(x, y)) {
                val r = Rifles.all[shopSel]
                val has = owned and (1 shl shopSel) != 0
                when {
                    has && equip != shopSel -> {
                        equip = shopSel
                        sounds.rackBack()
                        showMsg("${r.name} kuşanıldı.")
                    }
                    !has && gold >= r.price -> {
                        gold -= r.price
                        owned = owned or (1 shl shopSel)
                        equip = shopSel
                        sounds.rackBack()
                        showMsg("${r.name} satın alındı ve kuşanıldı!")
                    }
                    !has -> {
                        sounds.click(0.6f)
                        showMsg("Para yetmiyor: ${money(r.price - gold)} daha lazım. Görev yaparak kazan.")
                    }
                }
                prefs.edit().putInt(KEY_GOLD, gold).putInt(KEY_OWNED, owned).putInt(KEY_EQUIP, equip).apply()
            }
        }
    }

    private fun drawHubBack(c: Canvas) {
        c.save()
        c.translate(0f, -150f)
        for (j in 0..1) for (i in 0..1) {
            tileDst.set(i * 800f, j * 600f, i * 800f + 800.5f, j * 600f + 600.5f)
            c.drawBitmap(photo[j * 2 + i], null, tileDst, photoPaint)
        }
        c.restore()
        fill.color = Color.argb(185, 8, 10, 14)
        c.drawRect(0f, 0f, VW, VH, fill)
    }

    private fun drawHub(c: Canvas) {
        drawButton(c, menuBtn, "MENÜ", btnFill)
        c.drawText("KESKİN NİŞANCI", VW / 2f, 70f, textCenter)
        c.drawText(money(gold), VW - 40f, 65f, moneyPaint)
        drawButton(c, tabMissions, "GÖREVLER", if (hubTab == 0) btnHot else btnFill)
        drawButton(c, tabRifles, "SİLAHLAR", if (hubTab == 1) btnHot else btnFill)
        if (hubTab == 0) drawMissionGrid(c) else drawShop(c)
        if (flashMsgT > 0f) {
            objText.color = Color.argb((255 * min(1f, flashMsgT)).toInt(), 255, 210, 120)
            c.drawText(flashMsg, VW / 2f, 875f, objText)
        }
    }

    private fun drawMissionGrid(c: Canvas) {
        val pulse = 0.5f + 0.5f * sin(swayTime * 4f)
        for (n in 1..MISSIONS) {
            val r = tileOf(n)
            val done = n < unlocked
            val cur = n == unlocked
            fill.color = when {
                done -> Color.argb(215, 28, 60, 38)
                cur -> Color.argb(225, 70, 52, 18)
                else -> Color.argb(200, 26, 28, 32)
            }
            c.drawRoundRect(r, 16f, 16f, fill)
            if (cur) {
                btnStroke.color = Color.argb((140 + 115 * pulse).toInt(), 255, 200, 70)
                btnStroke.strokeWidth = 5f
            }
            c.drawRoundRect(r, 16f, 16f, btnStroke)
            btnStroke.color = Color.argb(120, 255, 255, 255)
            btnStroke.strokeWidth = 3f
            textCenter.color = if (n > unlocked) Color.rgb(120, 122, 128) else Color.WHITE
            c.drawText("GÖREV $n", r.centerX(), r.top + 42f, textCenter)
            textCenter.color = Color.WHITE
            hintText.color = when {
                done -> Color.rgb(130, 230, 140)
                cur -> Color.rgb(255, 210, 90)
                else -> Color.rgb(130, 132, 138)
            }
            val status = when {
                done -> "✓ Bitti  •  ${money(rewardFor(n) * 3 / 10)}"
                cur -> "YENİ  •  ${money(rewardFor(n))}"
                else -> "Kilitli  •  ${money(rewardFor(n))}"
            }
            c.drawText(status, r.centerX(), r.top + 78f, hintText)
            val gn = guardsFor(n)
            if (gn > 0 || armedTarget(n)) {
                hintText.color = Color.rgb(240, 170, 110)
                c.drawText(if (gn > 0) "Silahlı + $gn koruma" else "Hedef silahlı", r.centerX(), r.top + 106f, hintText)
            }
            hintText.color = Color.argb(220, 255, 255, 255)
        }
        val note = if (unlocked > MISSIONS) "Bütün görevleri bitirdin! İstediğini tekrar oynayabilirsin."
        else "Bir göreve dokun. Bitirdiğin görevleri tekrar oynayınca ödülün %30'unu alırsın."
        c.drawText(note, VW / 2f, 815f, hintText)
    }

    private fun statBar(c: Canvas, label: String, v: Float, x: Float, y: Float) {
        smallLeft.color = Color.rgb(200, 205, 212)
        c.drawText(label, x, y + 18f, smallLeft)
        val bx = x + 140f
        fill.color = Color.argb(90, 255, 255, 255)
        c.drawRoundRect(bx, y + 2f, bx + 280f, y + 22f, 8f, 8f, fill)
        fill.color = Color.rgb(230, 170, 60)
        c.drawRoundRect(bx, y + 2f, bx + 280f * v.coerceIn(0.06f, 1f), y + 22f, 8f, 8f, fill)
    }

    private fun drawShop(c: Canvas) {
        for (i in Rifles.all.indices) {
            val r = rowOf(i)
            val rf = Rifles.all[i]
            val has = owned and (1 shl i) != 0
            fill.color = if (i == shopSel) Color.argb(230, 80, 60, 25) else Color.argb(205, 26, 28, 32)
            c.drawRoundRect(r, 14f, 14f, fill)
            c.drawRoundRect(r, 14f, 14f, btnStroke)
            text.textSize = 32f
            c.drawText(rf.name, r.left + 20f, r.top + 40f, text)
            smallLeft.color = Color.rgb(180, 185, 192)
            c.drawText(rf.kind, r.left + 20f, r.top + 72f, smallLeft)
            val tag = when {
                equip == i -> "KUŞANILDI"
                has -> "SENİN"
                rf.price == 0 -> "BEDAVA"
                else -> money(rf.price)
            }
            moneyPaint.textSize = 28f
            moneyPaint.color = when {
                equip == i -> Color.rgb(130, 230, 140)
                has -> Color.rgb(200, 205, 212)
                gold >= rf.price -> Color.rgb(255, 205, 80)
                else -> Color.rgb(230, 110, 90)
            }
            c.drawText(tag, r.right - 20f, r.top + 55f, moneyPaint)
        }
        text.textSize = 34f
        moneyPaint.textSize = 38f
        moneyPaint.color = Color.rgb(255, 205, 80)

        val rf = Rifles.all[shopSel]
        val bmp = rifleBmp(shopSel)
        // Tüfeğin resmi (birinci şahıs görünüşü)
        fill.color = Color.argb(150, 120, 130, 140)
        c.drawRoundRect(600f, 200f, 1560f, 560f, 18f, 18f, fill)
        val iw = 600f
        val ih = iw * bmp.height / bmp.width
        rifleDst.set(1560f - iw - 10f, 560f - ih, 1560f - 10f, 560f)
        c.save()
        c.clipRect(600f, 200f, 1560f, 560f)
        c.drawBitmap(bmp, null, rifleDst, photoPaint)
        c.restore()
        bigText.color = Color.WHITE
        text.textSize = 44f
        c.drawText(rf.name, 625f, 255f, text)
        text.textSize = 34f
        var ty = 295f
        for (line in wrap(rf.desc, 360f, smallLeft)) {
            smallLeft.color = Color.WHITE
            c.drawText(line, 625f, ty, smallLeft)
            ty += 30f
        }
        if (rf.silenced) {
            smallLeft.color = Color.rgb(130, 230, 140)
            c.drawText("Susturuculu", 625f, ty + 6f, smallLeft)
        }
        val sx = 600f
        var sy = 585f
        statBar(c, "Güç", rf.power / 5f, sx, sy); sy += 34f
        statBar(c, "Dürbün", (rf.maxZoom - 6f) / 10f, sx, sy); sy += 34f
        statBar(c, "Denge", (1.2f - rf.stability) / 0.7f, sx, sy); sy += 34f
        statBar(c, "Atış hızı", (1f - rf.cycle) / 0.7f, sx, sy); sy += 34f
        statBar(c, "Şarjör", rf.mag / 10f, sx, sy); sy += 34f
        statBar(c, "Mermi hızı", (rf.velocity - 750f) / 200f, sx, sy)

        val has = owned and (1 shl shopSel) != 0
        val (label, p) = when {
            has && equip == shopSel -> "KUŞANILDI" to btnFill
            has -> "KUŞAN" to btnGreen
            gold >= rf.price -> "SATIN AL • ${money(rf.price)}" to btnGreen
            else -> "PARA YETMİYOR • ${money(rf.price)}" to btnFill
        }
        drawButton(c, buyBtn, label, p)
    }

    private fun wrap(t: String, w: Float, p: Paint): List<String> {
        val out = ArrayList<String>()
        var line = ""
        for (word in t.split(' ')) {
            val cand = if (line.isEmpty()) word else "$line $word"
            if (p.measureText(cand) > w && line.isNotEmpty()) {
                out.add(line)
                line = word
            } else line = cand
        }
        if (line.isNotEmpty()) out.add(line)
        return out
    }

    private fun drawBrief(c: Canvas) {
        c.drawRoundRect(260f, 110f, 1340f, 800f, 30f, 30f, panel)
        c.drawRoundRect(260f, 110f, 1340f, 800f, 30f, 30f, btnStroke)
        bigText.color = Color.WHITE
        c.drawText("GÖREV $level", VW / 2f, 205f, bigText)
        c.drawText("Para: ${money(gold)}", VW / 2f, 255f, textCenter)
        var y = 330f
        for (line in briefLines) {
            c.drawText(line, 320f, y, textBody)
            y += 52f
        }
        drawButton(c, startBtn, "BAŞLA", btnGreen)
        drawButton(c, briefBack, "GERİ", btnFill)
    }

    private fun drawResult(c: Canvas) {
        c.drawRoundRect(360f, 150f, 1240f, 780f, 30f, 30f, panel)
        c.drawRoundRect(360f, 150f, 1240f, 780f, 30f, 30f, btnStroke)
        bigText.color = if (resultSuccess) Color.rgb(110, 220, 120) else Color.rgb(240, 90, 70)
        c.drawText(if (resultSuccess) "GÖREV TAMAMLANDI" else "GÖREV BAŞARISIZ", VW / 2f, 260f, bigText)
        c.drawText(resultReason, VW / 2f, 340f, textCenter)
        if (resultSuccess) {
            c.drawText("Ödül: +${money(resultReward)}${if (camHead) "  (kafadan vuruş bonusu dahil)" else ""}", VW / 2f, 410f, textCenter)
            c.drawText("Toplam para: ${money(gold)}", VW / 2f, 460f, textCenter)
            c.drawText("Kullanılan mermi: $shotsFired", VW / 2f, 510f, textCenter)
        }
        drawButton(
            c, resultMain,
            if (!resultSuccess) "TEKRAR DENE" else if (level >= MISSIONS) "GÖREVLER" else "SONRAKİ GÖREV", btnGreen
        )
        drawButton(c, resultMenu, "GÖREVLER", btnFill)
    }

    private fun drawButton(c: Canvas, r: RectF, label: String, p: Paint) {
        c.drawRoundRect(r, 18f, 18f, p)
        c.drawRoundRect(r, 18f, 18f, btnStroke)
        val ty = r.centerY() - (textCenter.descent() + textCenter.ascent()) / 2f
        c.drawText(label, r.centerX(), ty, textCenter)
    }

    // ================= Yardımcılar =================

    private fun mix(color: Int, a: Float): Int {
        if (a <= 0f) return color
        val r = Color.red(color) + (195 - Color.red(color)) * a
        val g = Color.green(color) + (195 - Color.green(color)) * a
        val b = Color.blue(color) + (200 - Color.blue(color)) * a
        return Color.rgb(r.toInt(), g.toInt(), b.toInt())
    }

    /** Rengi fotoğrafın akşam ışığına uydurur: biraz soldurur, mavi-gri havaya karıştırır, uzaktakileri puslu yapar. */
    private fun tone(color: Int, haze: Float): Int {
        val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
        val gray = (r * 0.3f + g * 0.59f + b * 0.11f)
        var rr = (r + (gray - r) * 0.3f) * 0.82f + 105f * 0.18f
        var gg = (g + (gray - g) * 0.3f) * 0.82f + 110f * 0.18f
        var bb = (b + (gray - b) * 0.3f) * 0.82f + 122f * 0.18f
        rr += (190f - rr) * haze; gg += (192f - gg) * haze; bb += (198f - bb) * haze
        return Color.rgb(rr.toInt().coerceIn(0, 255), gg.toInt().coerceIn(0, 255), bb.toInt().coerceIn(0, 255))
    }

    private fun shadeC(color: Int, k: Float): Int = Color.rgb(
        (Color.red(color) * k).toInt().coerceIn(0, 255),
        (Color.green(color) * k).toInt().coerceIn(0, 255),
        (Color.blue(color) * k).toInt().coerceIn(0, 255)
    )

    /** Yarım nokta hassasiyetinde yazar: 0,5 -> "½", 1,5 -> "1½". Çok küçükse null. */
    private fun dots(v: Float): String? {
        val h = (abs(v) * 2f).roundToInt()
        if (h == 0) return null
        val whole = h / 2
        return if (h % 2 == 1) (if (whole == 0) "½" else "$whole½") else "$whole"
    }

    private fun fmt1(v: Float): String {
        val t = (v * 10f).roundToInt()
        return "${t / 10},${t % 10}"
    }
}
