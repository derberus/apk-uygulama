package com.apkuygulama.app

import android.app.Activity
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager

class MainActivity : Activity() {

    private lateinit var sounds: Sounds
    private var current: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Ses tuşları oyunun sesini açıp kıssın, ekran oyun sırasında kapanmasın
        volumeControlStream = AudioManager.STREAM_MUSIC
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        sounds = Sounds(this)
        showMenu()
        hideSystemBars()
    }

    private fun show(v: View) {
        pauseCurrent()
        current = v
        setContentView(v)
    }

    private fun showMenu(page: Int = 0): Unit = show(MenuView(this, page, { showWeapon(it) }, { showSniper() }))
    private fun showSniper(): Unit = show(SniperView(this, sounds) { showMenu() })

    /** 0 tabanca, 1-4 uzun silahlar (LongGuns.all sırasıyla). */
    private fun showWeapon(i: Int) {
        if (i == 0) show(GameView(this, sounds) { showMenu(1) })
        else show(LongGunView(this, sounds, LongGuns.all[i - 1]) { showMenu(1) })
    }

    private fun pauseCurrent() {
        when (val v = current) {
            is GameView -> v.pause()
            is SniperView -> v.pause()
            is LongGunView -> v.pause()
        }
    }

    @Deprecated("Geri tuşu: oyundan menüye döner")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        when (val v = current) {
            is MenuView -> if (!v.back()) super.onBackPressed()
            is GameView, is LongGunView -> showMenu(1)
            else -> showMenu()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onPause() {
        super.onPause()
        pauseCurrent()
    }

    override fun onDestroy() {
        super.onDestroy()
        sounds.release()
    }

    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
        }
    }
}
