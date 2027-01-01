package com.macam.home

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Size
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.macam.ui.Theme

/** Accueil « Chambre noire » : la dernière photo en fond, deux mots — Photo, Retouche. */
class HomeActivity : Activity() {
    private val Int.dp get() = (this * resources.displayMetrics.density).toInt()
    private lateinit var bg: ImageView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        @Suppress("DEPRECATION") run { window.statusBarColor = Color.BLACK; window.navigationBarColor = Color.BLACK }
        val root = FrameLayout(this).apply { setBackgroundColor(Theme.BG) }
        bg = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0.42f }
        root.addView(bg, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(View(this).apply { background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0, 0xDD000000.toInt())) },
            FrameLayout.LayoutParams(MATCH_PARENT, 320.dp, Gravity.BOTTOM))
        root.addView(TextView(this).apply { text = "MA CAM"; textSize = 11f; setTextColor(0xAAFFFFFF.toInt()) },
            FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { setMargins(24.dp, 56.dp, 0, 0) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24.dp, 0, 24.dp, 72.dp) }
        col.addView(word("Photo", Theme.TEXT) { startActivity(Intent(this, com.macam.cam.CameraActivity::class.java)) })
        col.addView(word("Retouche", 0x77FFFFFF) { startActivity(Intent(this, GalleryActivity::class.java)) })
        col.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 24.dp, 0, 0)
            addView(View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Theme.ORANGE) } }, LinearLayout.LayoutParams(6.dp, 6.dp))
            addView(TextView(context).apply { text = "TOUCHEZ POUR CHOISIR"; textSize = 11f; setTextColor(0x88FFFFFF.toInt()); setPadding(10.dp, 0, 0, 0) })
        })
        root.addView(col, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        setContentView(root)
        Theme.fonts(this)
    }

    override fun onResume() { super.onResume(); loadBackground() }

    /** Grand mot cliquable (toute la largeur = cible facile au pouce). */
    private fun word(t: String, color: Int, go: () -> Unit) = TextView(this).apply {
        text = t; textSize = 44f; setTextColor(color); typeface = Theme.display(context, 700); letterSpacing = -0.02f
        setPadding(0, 4.dp, 0, 4.dp); isClickable = true; isFocusable = true; contentDescription = t
        setOnClickListener { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); go() }
    }

    /** Dernière photo du téléphone en fond, si l'accès aux photos est déjà accordé (jamais demandé ici). */
    private fun loadBackground() {
        val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
        if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) return
        Thread {
            val bmp = runCatching {
                contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Images.Media._ID), null, null,
                    "${MediaStore.Images.Media.DATE_ADDED} DESC")?.use { c ->
                    if (c.moveToFirst()) contentResolver.loadThumbnail(ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0)), Size(1080, 1920), null) else null
                }
            }.getOrNull()
            if (bmp != null) runOnUiThread { bg.setImageBitmap(bmp) }
        }.start()
    }
}
