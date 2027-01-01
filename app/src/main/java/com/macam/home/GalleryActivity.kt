package com.macam.home

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*
import com.macam.ui.Theme
import java.util.concurrent.Executors

/**
 * Choix de la photo à retoucher : photos du téléphone (grille), Google Photos (y compris les photos
 * stockées dans le cloud, téléchargées par l'application Google Photos) ou n'importe quel fichier.
 */
class GalleryActivity : Activity() {
    private val Int.dp get() = (this * resources.displayMetrics.density).toInt()
    private val io = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<Long, Bitmap>(16 * 1024 * 1024) { override fun sizeOf(k: Long, v: Bitmap) = v.byteCount }
    private var ids = LongArray(0)
    private lateinit var grid: GridView
    private lateinit var empty: LinearLayout

    private val perms: Array<String> get() = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
    /** Accès complet, ou partiel (Android 14 : photos choisies par l'utilisateur). */
    private fun hasAccess() = perms.any { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    private fun partial() = Build.VERSION.SDK_INT >= 34 && checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED &&
        checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        @Suppress("DEPRECATION") run { window.statusBarColor = Color.BLACK; window.navigationBarColor = Color.BLACK }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Theme.BG) }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(8.dp, 8.dp, 8.dp, 4.dp) }
        top.addView(link("‹", Theme.TEXT, 26f) { finish() })
        top.addView(TextView(this).apply { text = "Retouche"; textSize = 20f; setTextColor(Theme.TEXT); typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        root.addView(top)
        val sources = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(8.dp, 0, 8.dp, 8.dp) }
        sources.addView(link("Google Photos", Theme.ORANGE) { googlePhotos() })
        sources.addView(link("Fichiers", Theme.ORANGE) { files() })
        sources.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        sources.addView(link("Gérer l'accès", Theme.TEXT_2, 13f) { requestAccess() }.apply { tag = "manage" })
        root.addView(sources)
        grid = GridView(this).apply {
            numColumns = 3; horizontalSpacing = 2.dp; verticalSpacing = 2.dp; stretchMode = GridView.STRETCH_COLUMN_WIDTH
            adapter = Thumbs(); setOnItemClickListener { _, _, pos, _ -> edit(ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ids[pos])) }
        }
        root.addView(grid, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        empty = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(32.dp, 0, 32.dp, 0)
            addView(TextView(context).apply { text = "Autorisez l'accès à vos photos pour les voir ici.\nVous pouvez aussi ouvrir une photo depuis Google Photos ou Fichiers."
                textSize = 14f; setTextColor(Theme.TEXT_2); gravity = Gravity.CENTER })
            addView(link("Autoriser l'accès aux photos", Theme.ORANGE, 16f) { requestAccess() })
        }
        root.addView(empty, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        setContentView(root)
        com.macam.ui.Theme.fonts(this)
        if (hasAccess()) load() else { showEmpty(true); requestAccess() }
    }

    override fun onDestroy() { io.shutdownNow(); super.onDestroy() }

    private fun link(t: String, color: Int, size: Float = 15f, click: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; textSize = size; setTextColor(color); background = null; stateListAnimator = null
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0; setPadding(10.dp, 0, 10.dp, 0)
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, 44.dp)
        setOnClickListener { click() }
    }

    private fun showEmpty(on: Boolean) { empty.visibility = if (on) View.VISIBLE else View.GONE; grid.visibility = if (on) View.GONE else View.VISIBLE }

    private fun requestAccess() = requestPermissions(perms, 1)

    override fun onRequestPermissionsResult(req: Int, p: Array<out String>, r: IntArray) {
        if (hasAccess()) load() else showEmpty(true)
    }

    private fun load() {
        io.execute {
            val list = ArrayList<Long>()
            runCatching {
                contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Images.Media._ID), null, null,
                    "${MediaStore.Images.Media.DATE_ADDED} DESC")?.use { c -> while (c.moveToNext()) list += c.getLong(0) }
            }
            main.post { ids = list.toLongArray(); (grid.adapter as BaseAdapter).notifyDataSetChanged(); showEmpty(ids.isEmpty()) }
        }
    }

    private fun edit(u: Uri) = startActivity(Intent(this, com.macam.edit.EditorActivity::class.java).apply { data = u; addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) })

    /** Google Photos : sélection dans l'application Google Photos (photos du cloud comprises). */
    private fun googlePhotos() {
        val i = Intent(Intent.ACTION_GET_CONTENT).apply { type = "image/*"; setPackage("com.google.android.apps.photos") }
        if (i.resolveActivity(packageManager) != null) startActivityForResult(i, 2)
        else { Toast.makeText(this, "Google Photos n'est pas installé : choisissez un fichier", Toast.LENGTH_LONG).show(); files() }
    }

    private fun files() = startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "image/*" }, 3)

    @Deprecated("API Activity simple")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (res == RESULT_OK) data?.data?.let { edit(it) }
    }

    override fun onResume() { super.onResume(); if (::grid.isInitialized && hasAccess()) load() }

    private inner class Thumbs : BaseAdapter() {
        override fun getCount() = ids.size
        override fun getItem(p: Int) = ids[p]
        override fun getItemId(p: Int) = ids[p]
        override fun getView(p: Int, v: View?, parent: ViewGroup): View {
            val iv = (v as? ImageView) ?: ImageView(this@GalleryActivity).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0xFF111113.toInt()) }
            val side = (parent.width - 4.dp) / 3
            iv.layoutParams = AbsListView.LayoutParams(MATCH_PARENT, if (side > 0) side else 120.dp)
            val id = ids[p]; iv.tag = id
            val hit = cache.get(id)
            if (hit != null) iv.setImageBitmap(hit) else {
                iv.setImageDrawable(null)
                io.execute {
                    val bmp = runCatching { contentResolver.loadThumbnail(ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id), Size(320, 320), null) }.getOrNull()
                    if (bmp != null) { cache.put(id, bmp); main.post { if (iv.tag == id) iv.setImageBitmap(bmp) } }
                }
            }
            return iv
        }
    }
}
