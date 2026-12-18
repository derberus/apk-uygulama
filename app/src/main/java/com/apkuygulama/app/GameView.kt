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
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Tabanca simülatörü. Her şey 1600x900'lük sanal bir alana çizilir ve ekrana sığacak şekilde ölçeklenir.
 * Tabanca kendi yerel koordinatlarında çizilir (namlu sağa bakar), geri tepme için döndürülür.
 */
@SuppressLint("ViewConstructor")
class GameView(context: Context, private val sounds: Sounds) : View(context) {

    companion object {
        const val VW = 1600f
        const val VH = 900f
        const val MAG_SIZE = 15
        const val FLOOR_Y = 860f
        const val GUN_X = 150f
        const val GUN_Y = 20f
        // Geri tepmede tabancanın döndüğü nokta (kabzanın ortası, sanal alanda)
        const val PIVOT_X = GUN_X + 500f
        const val PIVOT_Y = GUN_Y + 640f
        const val MUZZLE_X = 1170f
        const val MUZZLE_Y = 358f
    }

    private class Shell(var x: Float, var y: Float, var vx: Float, var vy: Float, var rot: Float, var vr: Float) {
        var life = 0f
        var bounces = 0
    }

    private class Smoke(var x: Float, var y: Float, var vx: Float, var vy: Float, var r: Float) {
        var life = 0f
        val maxLife = 0.9f + Random.nextFloat() * 0.7f
    }

    // ---------- Oyun durumu ----------
    private var ammo = MAG_SIZE
    private var shotsFired = 0
    private var autoMode = false
    private var triggerHeld = false
    private var triggerPointerId = -1
    private var fireCooldown = 0f
    private var triggerPull = 0f

    // Sürgü: 0 = önde, 1 = tamamen geride. Faz: 0 boşta, 1 geri gidiyor, 2 öne dönüyor, 3 geride kilitli
    private var slidePos = 0f
    private var slidePhase = 0

    // Geri tepme yayı (açı derece cinsinden, eksi = namlu yukarı)
    private var angle = 0f
    private var angleVel = 0f
    private var shift = 0f
    private var shiftVel = 0f

    private var flashTime = 0f
    private var flashSeed = 0
    private var shake = 0f
    private var elapsed = 0f

    private var reloading = false
    private var reloadT = 0f
    private var magInDone = false
    private var slideReleaseDone = false

    private val shells = ArrayList<Shell>()
    private val smokes = ArrayList<Smoke>()

    // ---------- Ekran ölçeği ----------
    private var scale = 1f
    private var offX = 0f
    private var offY = 0f
    private var lastNanos = 0L

    private val gunMatrix = Matrix()
    private val pt = FloatArray(2)

    private val reloadBtn = RectF(1290f, 770f, 1570f, 870f)
    private val modeBtn = RectF(1290f, 660f, 1570f, 750f)

    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }

    // ---------- Boyalar ----------
    private val bgPaint = Paint()
    private val floorPaint = Paint().apply { color = Color.rgb(16, 17, 19) }
    private val floorLinePaint = Paint().apply { color = Color.rgb(48, 52, 58); strokeWidth = 3f }
    private val wallLinePaint = Paint().apply { color = Color.argb(28, 255, 255, 255); strokeWidth = 2f }

    private val slidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 298f, 0f, 402f,
            intArrayOf(Color.rgb(112, 118, 125), Color.rgb(60, 64, 69), Color.rgb(30, 32, 35)),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        )
    }
    private val slideHighlight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(150, 200, 205, 210); strokeWidth = 3f
    }
    private val barrelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 328f, 0f, 388f,
            intArrayOf(Color.rgb(150, 150, 145), Color.rgb(80, 80, 78)),
            null, Shader.TileMode.CLAMP
        )
    }
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(40, 42, 45) }
    private val guardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(40, 42, 45); style = Paint.Style.STROKE; strokeWidth = 22f
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val triggerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(25, 26, 28); style = Paint.Style.STROKE; strokeWidth = 16f
        strokeCap = Paint.Cap.ROUND
    }
    private val gripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(34, 37, 40) }
    private val gripDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(52, 56, 60) }
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 0, 0, 0); style = Paint.Style.STROKE; strokeWidth = 3f
    }
    private val darkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(12, 13, 14) }
    private val serrationPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 10, 10, 12) }
    private val engravePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(140, 146, 152); textSize = 30f; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        letterSpacing = 0.1f
    }
    private val magPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(70, 74, 79) }
    private val magBasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(24, 26, 28) }
    private val brassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(212, 167, 60) }
    private val brassDarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(150, 112, 35) }
    private val copperPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(184, 102, 58) }
    private val smokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flashPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(90, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 2.5f
    }
    private val hudText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 52f; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val hudSmall = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(170, 175, 180); textSize = 30f }
    private val warnText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(255, 80, 70); textSize = 44f; textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val btnFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 30, 33, 37) }
    private val btnStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(110, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 3f
    }
    private val btnText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 36f; textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }

    // ---------- Şekiller ----------
    private val gripPath = Path().apply {
        moveTo(415f, 465f)
        lineTo(612f, 465f)
        lineTo(600f, 525f)
        lineTo(572f, 795f)
        quadTo(570f, 812f, 552f, 812f)
        lineTo(392f, 812f)
        quadTo(372f, 812f, 374f, 792f)
        lineTo(400f, 525f)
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
    private val triggerPath = Path().apply {
        moveTo(712f, 470f)
        quadTo(730f, 505f, 708f, 548f)
    }
    private val magBodyPath = Path().apply {
        moveTo(432f, 480f)
        lineTo(592f, 480f)
        lineTo(560f, 800f)
        lineTo(398f, 800f)
        close()
    }
    private val flashPath = Path()

    // ---------- Yaşam döngüsü ----------

    fun pause() {
        triggerHeld = false
        lastNanos = 0L
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        scale = min(w / VW, h / VH)
        offX = (w - VW * scale) / 2f
        offY = (h - VH * scale) / 2f
        bgPaint.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            intArrayOf(Color.rgb(46, 51, 58), Color.rgb(24, 26, 30)),
            null, Shader.TileMode.CLAMP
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
                when {
                    reloadBtn.contains(x, y) -> startReload()
                    modeBtn.contains(x, y) -> {
                        autoMode = !autoMode
                        sounds.click(0.5f)
                        vibrate(10)
                    }
                    else -> {
                        triggerPointerId = e.getPointerId(i)
                        triggerHeld = true
                        tryFire(fromHold = false)
                    }
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (e.getPointerId(e.actionIndex) == triggerPointerId) triggerHeld = false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> triggerHeld = false
        }
        return true
    }

    // ---------- Oyun mantığı ----------

    private fun tryFire(fromHold: Boolean) {
        if (reloading || fireCooldown > 0f) return
        if (ammo <= 0) {
            // Boş tabanca: yalnızca yeni basışta "tık"
            if (fromHold) return
            sounds.click()
            vibrate(8)
            triggerPull = 1f
            fireCooldown = 0.25f
            return
        }
        ammo--
        shotsFired++
        sounds.shot()
        vibrate(45)

        slidePhase = 1
        flashTime = 0.07f
        flashSeed = Random.nextInt()
        angleVel -= 420f + Random.nextFloat() * 90f
        shiftVel -= 900f
        shake = 1f
        triggerPull = 1f
        fireCooldown = if (autoMode) 0.085f else 0.06f

        updateGunMatrix()

        // Boş kovan, fişek atma yuvasından fırlar
        val port = mapLocal(782f, 318f)
        shells.add(
            Shell(
                port[0], port[1],
                -260f + Random.nextFloat() * 220f,
                -1000f - Random.nextFloat() * 350f,
                Random.nextFloat() * 360f,
                (if (Random.nextBoolean()) 1 else -1) * (900f + Random.nextFloat() * 700f)
            )
        )
        if (shells.size > 40) shells.removeAt(0)

        // Namludan çıkan duman, namlunun baktığı yöne doğru
        val muzzle = mapLocal(MUZZLE_X, MUZZLE_Y)
        val mx = muzzle[0]
        val my = muzzle[1]
        val ahead = mapLocal(MUZZLE_X + 100f, MUZZLE_Y)
        val dx = (ahead[0] - mx) / 100f
        val dy = (ahead[1] - my) / 100f
        repeat(7) {
            val speed = 150f + Random.nextFloat() * 450f
            smokes.add(
                Smoke(
                    mx, my,
                    dx * speed + (Random.nextFloat() - 0.5f) * 80f,
                    dy * speed + (Random.nextFloat() - 0.5f) * 80f,
                    10f + Random.nextFloat() * 14f
                )
            )
        }
        while (smokes.size > 80) smokes.removeAt(0)
    }

    private fun startReload() {
        if (reloading || ammo == MAG_SIZE) return
        reloading = true
        reloadT = 0f
        magInDone = false
        slideReleaseDone = false
        sounds.magOut()
        vibrate(15)
    }

    private fun update(dt: Float) {
        elapsed += dt
        fireCooldown -= dt
        if (autoMode && triggerHeld) tryFire(fromHold = true)

        // Geri tepme yayları
        angleVel += (-300f * angle - 22f * angleVel) * dt
        angle += angleVel * dt
        shiftVel += (-400f * shift - 35f * shiftVel) * dt
        shift += shiftVel * dt

        when (slidePhase) {
            1 -> {
                slidePos += dt / 0.03f
                if (slidePos >= 1f) {
                    slidePos = 1f
                    slidePhase = if (ammo == 0) 3 else 2
                }
            }
            2 -> {
                slidePos -= dt / 0.055f
                if (slidePos <= 0f) {
                    slidePos = 0f
                    slidePhase = 0
                }
            }
        }

        flashTime -= dt
        shake *= exp(-dt * 18f)
        triggerPull = if (triggerHeld && ammo > 0) triggerPull else (triggerPull - dt * 8f).coerceAtLeast(0f)

        if (reloading) {
            reloadT += dt
            if (!magInDone && reloadT >= 0.6f) {
                magInDone = true
                ammo = MAG_SIZE
                sounds.magIn()
                vibrate(25)
            }
            if (!slideReleaseDone && reloadT >= 0.85f) {
                slideReleaseDone = true
                if (slidePhase == 3) {
                    slidePhase = 2
                    sounds.slide()
                    vibrate(20)
                    angleVel -= 60f
                }
            }
            if (reloadT >= 1f) reloading = false
        }

        // Kovanlar: yerçekimi, yere çarpıp sekme
        val it = shells.iterator()
        while (it.hasNext()) {
            val s = it.next()
            s.vy += 2600f * dt
            s.x += s.vx * dt
            s.y += s.vy * dt
            s.rot += s.vr * dt
            if (s.y > FLOOR_Y - 6f && s.vy > 0f) {
                s.y = FLOOR_Y - 6f
                if (s.vy > 160f) {
                    if (s.bounces < 3) sounds.tink(min(1f, s.vy / 1400f) * (1f - s.bounces * 0.3f))
                    s.vy = -s.vy * 0.35f
                    s.vx *= 0.6f
                    s.vr *= 0.5f
                    s.bounces++
                } else {
                    s.vy = 0f
                    s.vx *= 0.85f
                    s.vr *= 0.85f
                }
            }
            s.life += dt
            if (s.life > 6f) it.remove()
        }

        val sit = smokes.iterator()
        while (sit.hasNext()) {
            val s = sit.next()
            val damp = exp(-dt * 3f)
            s.vx *= damp
            s.vy = s.vy * damp - 25f * dt
            s.x += s.vx * dt
            s.y += s.vy * dt
            s.r += dt * 70f
            s.life += dt
            if (s.life > s.maxLife) sit.remove()
        }
    }

    private fun updateGunMatrix() {
        gunMatrix.setTranslate(GUN_X + shift, GUN_Y)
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

        val sx = (Random.nextFloat() - 0.5f) * 22f * shake * scale
        val sy = (Random.nextFloat() - 0.5f) * 22f * shake * scale

        canvas.save()
        canvas.translate(offX + sx, offY + sy)
        canvas.scale(scale, scale)
        drawRange(canvas)
        drawSmoke(canvas)
        drawGun(canvas)
        drawShells(canvas)
        canvas.restore()

        if (flashTime > 0f) {
            val p = flashTime / 0.07f
            canvas.drawColor(Color.argb((55 * p).toInt(), 255, 190, 90))
        }

        canvas.save()
        canvas.translate(offX, offY)
        canvas.scale(scale, scale)
        drawHud(canvas)
        canvas.restore()

        postInvalidateOnAnimation()
    }

    private fun drawRange(c: Canvas) {
        // Atış poligonu duvarı: yatay beton panel çizgileri
        var y = 120f
        while (y < FLOOR_Y) {
            c.drawLine(-2000f, y, VW + 2000f, y, wallLinePaint)
            y += 150f
        }
        c.drawRect(-2000f, FLOOR_Y, VW + 2000f, VH + 2000f, floorPaint)
        c.drawLine(-2000f, FLOOR_Y, VW + 2000f, FLOOR_Y, floorLinePaint)
    }

    private fun drawGun(c: Canvas) {
        c.save()
        c.concat(gunMatrix)

        drawMagazine(c)

        // Horoz
        c.drawRoundRect(278f, 318f, 320f, 352f, 6f, 6f, framePaint)

        // Namlu (sürgü geri gittiğinde görünür)
        c.drawRect(700f, 328f, 1165f, 388f, barrelPaint)

        // Gövde ve tetik korkuluğu
        c.drawRoundRect(395f, 398f, 1128f, 470f, 14f, 14f, framePaint)
        c.drawRect(900f, 452f, 1110f, 460f, darkPaint)
        c.drawPath(guardPath, guardPaint)

        c.save()
        c.rotate(triggerPull * 18f, 712f, 470f)
        c.drawPath(triggerPath, triggerPaint)
        c.restore()

        // Kabza ve tırtıklı doku
        c.drawPath(gripPath, gripPaint)
        c.save()
        c.clipPath(gripPath)
        var gy = 540f
        var row = 0
        while (gy < 800f) {
            var gx = 380f + (row % 2) * 8f
            while (gx < 620f) {
                c.drawCircle(gx, gy, 3.2f, gripDotPaint)
                gx += 16f
            }
            gy += 14f
            row++
        }
        c.restore()
        c.drawPath(gripPath, outlinePaint)

        // Sürgü
        c.save()
        c.translate(-slidePos * 115f, 0f)
        c.drawRoundRect(292f, 298f, 1165f, 402f, 12f, 12f, slidePaint)
        c.drawLine(304f, 303f, 1153f, 303f, slideHighlight)
        for (i in 0 until 9) {
            val x = 322f + i * 13f
            c.drawRect(x, 312f, x + 6f, 392f, serrationPaint)
        }
        c.drawRoundRect(735f, 302f, 838f, 342f, 4f, 4f, darkPaint)
        c.drawText("NX-9   9×19", 870f, 385f, engravePaint)
        c.drawRect(1125f, 282f, 1145f, 300f, darkPaint)
        c.drawRect(316f, 280f, 352f, 300f, darkPaint)
        c.drawRect(1158f, 330f, 1166f, 388f, darkPaint)
        c.drawRoundRect(292f, 298f, 1165f, 402f, 12f, 12f, outlinePaint)
        c.restore()

        if (flashTime > 0f) drawFlash(c, MUZZLE_X, MUZZLE_Y)

        c.restore()
    }

    private fun magazineOffset(): Float {
        if (!reloading) return 0f
        val t = reloadT
        return when {
            t < 0.3f -> (t / 0.3f) * (t / 0.3f) * 650f
            t < 0.35f -> 650f
            t < 0.6f -> {
                val p = (t - 0.35f) / 0.25f
                650f * (1f - p) * (1f - p)
            }
            else -> 0f
        }
    }

    private fun drawMagazine(c: Canvas) {
        val off = magazineOffset()
        c.save()
        // Şarjör kabzanın eğimi boyunca kayar
        c.translate(-0.12f * off, 0.993f * off)
        c.drawPath(magBodyPath, magPaint)
        val showRounds = !reloading || reloadT >= 0.35f
        if (showRounds) {
            c.drawRoundRect(445f, 470f, 585f, 490f, 8f, 8f, brassPaint)
        }
        c.drawRoundRect(380f, 798f, 568f, 830f, 10f, 10f, magBasePaint)
        c.restore()
    }

    private fun drawFlash(c: Canvas, cx: Float, cy: Float) {
        val s = (flashTime / 0.07f).coerceIn(0f, 1f)
        val rnd = Random(flashSeed)

        flashPaint.shader = RadialGradient(
            cx + 40f, cy, 260f * s + 30f,
            intArrayOf(
                Color.argb(255, 255, 255, 235),
                Color.argb(230, 255, 214, 110),
                Color.argb(160, 255, 130, 20),
                Color.argb(0, 255, 90, 0)
            ),
            floatArrayOf(0f, 0.25f, 0.6f, 1f), Shader.TileMode.CLAMP
        )

        // Öne doğru açılan dikenli ateş şekli
        flashPath.reset()
        val spikes = 9
        for (k in 0..spikes * 2) {
            val a = (-80f + k * (160f / (spikes * 2))) * (PI.toFloat() / 180f)
            val r = if (k % 2 == 0) (90f + rnd.nextFloat() * 170f) * s + 20f else (28f + rnd.nextFloat() * 18f) * s
            val px = cx + cos(a) * r
            val py = cy + sin(a) * r * 0.75f
            if (k == 0) flashPath.moveTo(px, py) else flashPath.lineTo(px, py)
        }
        flashPath.close()
        c.drawPath(flashPath, flashPaint)
        c.drawCircle(cx + 30f, cy, 70f * s + 10f, flashPaint)
    }

    private fun drawShells(c: Canvas) {
        for (s in shells) {
            val alpha = if (s.life > 5f) ((6f - s.life) * 255).toInt().coerceIn(0, 255) else 255
            brassPaint.alpha = alpha
            brassDarkPaint.alpha = alpha
            c.save()
            c.translate(s.x, s.y)
            c.rotate(s.rot)
            c.drawRoundRect(-15f, -6.5f, 15f, 6.5f, 3f, 3f, brassPaint)
            c.drawRect(-15f, -6.5f, -10f, 6.5f, brassDarkPaint)
            c.drawRect(-12f, -6.5f, 15f, -3.5f, slideHighlight)
            c.restore()
        }
        brassPaint.alpha = 255
        brassDarkPaint.alpha = 255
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
        // Fişek göstergesi
        for (i in 0 until MAG_SIZE) {
            val x = 40f + i * 30f
            if (i < ammo) {
                c.drawOval(x, 34f, x + 18f, 80f, copperPaint)
                c.drawRoundRect(x, 58f, x + 18f, 112f, 3f, 3f, brassPaint)
            } else {
                c.drawRoundRect(x, 40f, x + 18f, 112f, 6f, 6f, spentPaint)
            }
        }
        c.drawText("$ammo / $MAG_SIZE", 40f, 175f, hudText)
        c.drawText("Toplam atış: $shotsFired", 40f, 220f, hudSmall)

        if (reloading) {
            c.drawText("Şarjör değiştiriliyor…", VW / 2f, 110f, warnText.apply { color = Color.rgb(255, 210, 90) })
        } else if (ammo == 0) {
            val blink = (sin(elapsed * 7f) * 0.5f + 0.5f)
            warnText.color = Color.argb((120 + 135 * blink).toInt(), 255, 80, 70)
            c.drawText("ŞARJÖR BOŞ!  ŞARJÖR düğmesine dokun", VW / 2f, 110f, warnText)
        }

        drawButton(c, modeBtn, if (autoMode) "MOD: SERİ" else "MOD: TEK")
        drawButton(c, reloadBtn, "ŞARJÖR")
    }

    private fun drawButton(c: Canvas, r: RectF, label: String) {
        c.drawRoundRect(r, 18f, 18f, btnFill)
        c.drawRoundRect(r, 18f, 18f, btnStroke)
        val ty = r.centerY() - (btnText.descent() + btnText.ascent()) / 2f
        c.drawText(label, r.centerX(), ty, btnText)
    }
}
