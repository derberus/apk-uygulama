package com.apkuygulama.app

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {

    private var sayac = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val surum = packageManager.getPackageInfo(packageName, 0).versionName

        val baslik = TextView(this).apply {
            text = "Merhaba! Uygulama çalışıyor 🎉"
            textSize = 24f
            setTextColor(Color.BLACK)
            gravity = Gravity.CENTER
        }

        val surumYazisi = TextView(this).apply {
            text = "Sürüm: $surum"
            textSize = 14f
            setTextColor(Color.GRAY)
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 48)
        }

        val sayacYazisi = TextView(this).apply {
            text = "Dokunma: 0"
            textSize = 20f
            setTextColor(Color.BLACK)
            gravity = Gravity.CENTER
        }

        val dugme = Button(this).apply {
            text = "Dokun"
            setOnClickListener {
                sayac++
                sayacYazisi.text = "Dokunma: $sayac"
            }
        }

        val duzen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
            setBackgroundColor(Color.WHITE)
            addView(baslik)
            addView(surumYazisi)
            addView(sayacYazisi)
            addView(dugme)
        }

        setContentView(duzen)
    }
}
