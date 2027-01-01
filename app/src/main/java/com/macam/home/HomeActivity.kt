package com.macam.home

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.macam.R
import com.macam.ui.Theme

/** Accueil : deux choix nets, « Photo » ou « Retouche ». */
class HomeActivity : Activity() {
    private val Int.dp get() = (this * resources.displayMetrics.density).toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        @Suppress("DEPRECATION") run { window.statusBarColor = Color.BLACK; window.navigationBarColor = Color.BLACK }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Theme.BG); setPadding(28.dp, 56.dp, 28.dp, 32.dp) }
        root.addView(ImageView(this).apply { setImageResource(R.mipmap.ic_launcher) }, LinearLayout.LayoutParams(56.dp, 56.dp))
        root.addView(TextView(this).apply { text = "Ma Cam"; textSize = 30f; setTextColor(Theme.TEXT); typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); setPadding(0, 16.dp, 0, 0) })
        root.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        root.addView(choice("Photo", "Prendre des photos et des vidéos", R.drawable.ic_photo) { startActivity(Intent(this, com.macam.cam.CameraActivity::class.java)) })
        root.addView(View(this).apply { setBackgroundColor(0x1FFFFFFF) }, LinearLayout.LayoutParams(MATCH_PARENT, 1))
        root.addView(choice("Retouche", "Modifier une photo du téléphone ou de Google Photos", R.drawable.ic_tune) { startActivity(Intent(this, GalleryActivity::class.java)) })
        root.addView(View(this), LinearLayout.LayoutParams(1, 0, 0.4f))
        setContentView(root)
    }

    /** Grande ligne de choix : icône, titre, sous-titre et flèche ; sans cadre. */
    private fun choice(title: String, sub: String, icon: Int, go: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 28.dp, 0, 28.dp)
        isClickable = true; isFocusable = true; contentDescription = title
        setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); go() }
        addView(ImageView(context).apply { setImageResource(icon); setColorFilter(Theme.ORANGE) }, LinearLayout.LayoutParams(32.dp, 32.dp))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setPadding(20.dp, 0, 0, 0)
            addView(TextView(context).apply { text = title; textSize = 26f; setTextColor(Theme.TEXT); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) })
            addView(TextView(context).apply { text = sub; textSize = 13f; setTextColor(Theme.TEXT_2) })
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(TextView(context).apply { text = "›"; textSize = 30f; setTextColor(Theme.TEXT_2) })
    }
}
