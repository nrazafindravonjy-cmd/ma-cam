package com.macam.edit

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Retouche non destructive : tous les outils de base d'un développeur photo (lumière, couleur, TSL, étalonnage, courbes,
 * détails, optique, effets, recadrage, masques, correcteur), plus des outils propres à Ma Cam (rafale combinée,
 * correspondance de couleur, préréglages Lightroom en lecture et en écriture, signature des retouches).
 */
class EditorActivity : Activity(), EditCanvas.Host {

    private val Int.dp get() = (this * resources.displayMetrics.density).toInt()
    private val accent = 0xFF7FE8D6.toInt()
    private val accentInk = 0xFF0B1F1C.toInt()
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val gen = AtomicInteger()
    private val prefs by lazy { getSharedPreferences("edit", MODE_PRIVATE) }

    private var source: Uri? = null
    private var preview: Img? = null          // source réduite (aperçu), orientation EXIF appliquée
    override var params = Params(); private set
    private val undo = ArrayList<String>(); private val redo = ArrayList<String>()
    private var tab = "Lumière"
    override var tool = EditCanvas.Tool.NONE; private set
    override var selectedMask: Mask? = null; private set
    override val fullFrame get() = tool == EditCanvas.Tool.CROP
    private var aspect = 0f
    private var brush = 0.05f; private var erase = false
    private var spotSize = 0.025f
    private var hslBand = 0; private var gradeZone = 0; private var curveCh = 0
    private var pickFor: ((Float, Float) -> Unit)? = null

    private lateinit var canvas: EditCanvas
    private lateinit var tabs: LinearLayout
    private lateinit var panel: LinearLayout
    private lateinit var status: TextView
    private lateinit var busy: ProgressBar

    override fun brushSize() = brush
    override fun brushErase() = erase
    override fun cropAspect() = aspect

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = Color.BLACK; window.navigationBarColor = Color.BLACK
        buildUi()
        val uri = intent.data ?: intent.getParcelableExtra(Intent.EXTRA_STREAM)
        if (uri != null) open(uri) else pick(REQ_OPEN, "image/*")
    }

    override fun onDestroy() { worker.shutdownNow(); super.onDestroy() }

    // ------------------------------------------------------------------ interface

    private fun glass(r: Int, fill: Int = 0x1FFFFFFF) = GradientDrawable().apply { cornerRadius = r.dp.toFloat(); setColor(fill); setStroke(1.dp, 0x3DFFFFFF) }

    private fun chip(label: String, on: Boolean = false, click: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 13f
        setTextColor(if (on) accentInk else Color.WHITE)
        background = glass(16, if (on) accent else 0x1FFFFFFF)
        stateListAnimator = null; minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        setPadding(14.dp, 0, 14.dp, 0)
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, 38.dp).apply { setMargins(4.dp, 4.dp, 4.dp, 4.dp) }
        setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); click() }
    }

    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun hscroll(v: View) = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; isHorizontalFadingEdgeEnabled = true; setFadingEdgeLength(24.dp); addView(v) }
    private fun text(s: String, size: Float = 12f, color: Int = 0xB3FFFFFF.toInt()) = TextView(this).apply { text = s; textSize = size; setTextColor(color) }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF0A0B0D.toInt()) }
        val top = row().apply { setPadding(6.dp, 6.dp, 6.dp, 0) }
        top.addView(chip("Fermer") { finish() })
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        top.addView(chip("↶") { undo() }.apply { contentDescription = "Annuler"; textSize = 20f })
        top.addView(chip("↷") { redo() }.apply { contentDescription = "Rétablir"; textSize = 20f })
        top.addView(chip("Exporter", true) { exportDialog() })
        root.addView(top)
        canvas = EditCanvas(this, this)
        val frame = FrameLayout(this)
        frame.addView(canvas, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        busy = ProgressBar(this).apply { isIndeterminate = true; visibility = View.GONE }
        frame.addView(busy, FrameLayout.LayoutParams(36.dp, 36.dp, Gravity.TOP or Gravity.START).apply { setMargins(16.dp, 16.dp, 0, 0) })
        status = text("Appui long sur l'image : avant / après", 12f).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, 4.dp) }
        frame.addView(status, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        root.addView(frame, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        tabs = row().apply { setPadding(6.dp, 0, 6.dp, 0) }
        root.addView(hscroll(tabs))
        panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(14.dp, 6.dp, 14.dp, 10.dp) }
        root.addView(ScrollView(this).apply { addView(panel); isVerticalFadingEdgeEnabled = true }, LinearLayout.LayoutParams(MATCH_PARENT, 290.dp))
        setContentView(root)
        showTab(tab)
    }

    private val TABS = listOf("Préréglages", "Lumière", "Couleur", "TSL", "Étalonnage", "Courbe", "Détails", "Optique", "Effets",
        "Recadrer", "Masques", "Correcteur", "Rafale", "Outils")

    private fun showTab(t: String) {
        tab = t
        tabs.removeAllViews()
        TABS.forEach { name -> tabs.addView(Button(this).apply {
            text = name.uppercase(); textSize = 12f; isAllCaps = true; stateListAnimator = null; background = null
            setTextColor(if (name == t) accent else 0x99FFFFFF.toInt())
            typeface = Typeface.create("sans-serif-medium", if (name == t) Typeface.BOLD else Typeface.NORMAL)
            minWidth = 0; minimumWidth = 0; setPadding(10.dp, 0, 10.dp, 0)
            setOnClickListener { showTab(name) }
        }) }
        val oldTool = tool
        tool = when (t) { "Recadrer" -> EditCanvas.Tool.CROP; "Masques" -> EditCanvas.Tool.MASK; "Correcteur" -> EditCanvas.Tool.SPOT; else -> EditCanvas.Tool.NONE }
        pickFor = null
        panel.removeAllViews()
        when (t) {
            "Préréglages" -> presetsPanel()
            "Lumière" -> { slider("Exposition", -5f, 5f, 0.05f, { params.exposure }) { params.exposure = it }
                slider("Contraste", { params.contrast }) { params.contrast = it }
                slider("Hautes lumières", { params.highlights }) { params.highlights = it }
                slider("Ombres", { params.shadows }) { params.shadows = it }
                slider("Blancs", { params.whites }) { params.whites = it }
                slider("Noirs", { params.blacks }) { params.blacks = it }
                panel.addView(row().apply { addView(chip("Auto") { commitAfter { Auto.tone(preview!!, params) } }) }) }
            "Couleur" -> { slider("Température", { params.temp }) { params.temp = it }
                slider("Teinte", { params.tint }) { params.tint = it }
                slider("Vibrance", { params.vibrance }) { params.vibrance = it }
                slider("Saturation", { params.saturation }) { params.saturation = it }
                slider("Texture", { params.texture }) { params.texture = it }
                slider("Clarté", { params.clarity }) { params.clarity = it }
                slider("Correction du voile", { params.dehaze }) { params.dehaze = it }
                panel.addView(row().apply {
                    addView(chip("Balance auto") { commitAfter { Auto.whiteBalance(preview!!, params) } })
                    addView(chip("Pipette gris") { status.text = "Touchez une zone qui devrait être grise"; pickFor = { u, v -> grayPick(u, v) } })
                }) }
            "TSL" -> hslPanel()
            "Étalonnage" -> gradePanel()
            "Courbe" -> curvePanel()
            "Détails" -> { slider("Netteté", 0f, 150f, 1f, { params.sharpen }) { params.sharpen = it }
                slider("Détail", 0f, 100f, 1f, { params.sharpenDetail }) { params.sharpenDetail = it }
                slider("Masquage", 0f, 100f, 1f, { params.sharpenMasking }) { params.sharpenMasking = it }
                slider("Réduction du bruit", 0f, 100f, 1f, { params.nrLuma }) { params.nrLuma = it }
                slider("Bruit de couleur", 0f, 100f, 1f, { params.nrColor }) { params.nrColor = it }
                panel.addView(text("Jugez la netteté à l'export : l'aperçu est réduit.")) }
            "Optique" -> { slider("Distorsion", { params.distortion }) { params.distortion = it }
                slider("Aberrations chromatiques", 0f, 100f, 1f, { params.defringe }) { params.defringe = it } }
            "Effets" -> { slider("Vignetage", { params.vignette }) { params.vignette = it }
                slider("Milieu", 0f, 100f, 1f, { params.vignetteMid }) { params.vignetteMid = it }
                slider("Contour progressif", 0f, 100f, 1f, { params.vignetteFeather }) { params.vignetteFeather = it }
                slider("Grain", 0f, 100f, 1f, { params.grain }) { params.grain = it }
                slider("Taille du grain", 0f, 100f, 1f, { params.grainSize }) { params.grainSize = it } }
            "Recadrer" -> cropPanel()
            "Masques" -> maskPanel()
            "Correcteur" -> { panel.addView(text("Touchez une tache ou un élément à effacer : la zone source est choisie automatiquement.", 13f))
                slider("Taille", 0.5f, 10f, 0.1f, { spotSize * 100 }, commit = false) { spotSize = it / 100f; canvas.invalidate() }
                panel.addView(row().apply {
                    addView(chip("Retirer la dernière") { if (params.spots.isNotEmpty()) commitAfter { params.spots.removeAt(params.spots.size - 1) } })
                    addView(chip("Tout retirer") { commitAfter { params.spots.clear() } })
                }) }
            "Rafale" -> stackPanel()
            "Outils" -> toolsPanel()
        }
        if ((oldTool == EditCanvas.Tool.CROP) != (tool == EditCanvas.Tool.CROP)) render(true)
        canvas.invalidate()
    }

    /** Curseur avec libellé et valeur ; double-touchez le libellé pour revenir à zéro. */
    private fun slider(name: String, get: () -> Float, set: (Float) -> Unit) = slider(name, -100f, 100f, 1f, get, true, set)

    private fun slider(name: String, min: Float, max: Float, step: Float, get: () -> Float, commit: Boolean = true, set: (Float) -> Unit) {
        val head = row()
        val lbl = text(name, 13f, Color.WHITE)
        val value = text("", 13f, accent)
        head.addView(lbl, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)); head.addView(value)
        val steps = ((max - min) / step).roundToInt()
        val sb = SeekBar(this).apply { this.max = steps; progress = ((get() - min) / step).roundToInt() }
        fun fmt(v: Float) = if (step < 1f) "%+.2f".format(v) else if (min < 0) "%+d".format(v.roundToInt()) else "${v.roundToInt()}"
        value.text = fmt(get())
        val def = if (min < 0f) 0f else get().takeIf { name in setOf("Milieu", "Contour progressif", "Détail") } ?: 0f
        var lastTap = 0L
        lbl.setOnClickListener {
            val now = System.currentTimeMillis()
            if (now - lastTap < 350) { set(def); sb.progress = ((def - min) / step).roundToInt(); value.text = fmt(def); if (commit) commit() else render(false) }
            lastTap = now
        }
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                val v = min + p * step; set(v); value.text = fmt(v); if (commit) render(false)
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) { if (commit) commit() }
        })
        panel.addView(head); panel.addView(sb)
    }

    private fun presetsPanel() {
        panel.addView(text("Intégrés", 12f))
        panel.addView(hscroll(row().apply { Presets.builtIn.forEach { (n, f) -> addView(chip(n) { commitAfter { params = Params().also { fresh -> keepGeometry(fresh); f(fresh) } } }) } }))
        val mine = userPresets()
        panel.addView(text("Mes préréglages", 12f).apply { setPadding(0, 8.dp, 0, 0) })
        panel.addView(hscroll(row().apply {
            mine.keys().forEach { k -> addView(chip(k) { commitAfter { params.pasteLook(Params.fromJson(mine.getJSONObject(k))) } }.apply {
                setOnLongClickListener { AlertDialog.Builder(this@EditorActivity).setMessage("Supprimer « $k » ?").setPositiveButton("Supprimer") { _, _ ->
                    mine.remove(k); prefs.edit().putString("presets", mine.toString()).apply(); showTab(tab) }.setNegativeButton("Annuler", null).show(); true }
            }) }
            addView(chip("+ Enregistrer") { askName("Nom du préréglage") { n -> mine.put(n, params.toJson()); prefs.edit().putString("presets", mine.toString()).apply(); showTab(tab) } })
        }))
        panel.addView(row().apply {
            addView(chip("Importer .xmp / .cube") { pick(REQ_PRESET, "*/*") })
            addView(chip("Exporter .xmp") { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "application/octet-stream"; putExtra(Intent.EXTRA_TITLE, "Ma Cam.xmp") }, REQ_XMP_OUT) })
        })
        if (params.lut != null) slider("Dosage du profil « ${params.lutName} »", 0f, 100f, 1f, { params.lutAmount }) { params.lutAmount = it }
    }

    private fun keepGeometry(p: Params) {
        p.rot90 = params.rot90; p.flipH = params.flipH; p.angle = params.angle
        p.cropL = params.cropL; p.cropT = params.cropT; p.cropR = params.cropR; p.cropB = params.cropB
        p.masks.addAll(params.masks); p.spots.addAll(params.spots)
    }

    private fun userPresets() = runCatching { JSONObject(prefs.getString("presets", "{}")!!) }.getOrDefault(JSONObject())

    private val BANDS = listOf("Rouge", "Orange", "Jaune", "Vert", "Turquoise", "Bleu", "Violet", "Magenta")
    private val BAND_COLORS = intArrayOf(0xFFE5484D.toInt(), 0xFFF5923E.toInt(), 0xFFF2D13A.toInt(), 0xFF4CC66A.toInt(), 0xFF3CC8C8.toInt(), 0xFF4A7BF0.toInt(), 0xFF9A5CE6.toInt(), 0xFFE354B8.toInt())

    private fun hslPanel() {
        panel.addView(hscroll(row().apply {
            BANDS.forEachIndexed { i, n -> addView(chip(n, i == hslBand) { hslBand = i; showTab(tab) }.apply {
                if (i != hslBand) background = glass(16, (BAND_COLORS[i] and 0x00FFFFFF) or 0x40000000) }) }
        }))
        val b = hslBand
        slider("Teinte", { params.hsl[3 * b] }) { params.hsl[3 * b] = it }
        slider("Saturation", { params.hsl[3 * b + 1] }) { params.hsl[3 * b + 1] = it }
        slider("Luminance", { params.hsl[3 * b + 2] }) { params.hsl[3 * b + 2] = it }
        panel.addView(row().apply { addView(chip("Choisir la couleur sur l'image") { status.text = "Touchez la couleur à régler"; pickFor = { u, v -> hslPick(u, v) } }) })
    }

    private fun gradePanel() {
        val zones = listOf("Ombres", "Tons moyens", "Hautes lumières", "Global")
        panel.addView(hscroll(row().apply { zones.forEachIndexed { i, n -> addView(chip(n, i == gradeZone) { gradeZone = i; showTab(tab) }) } }))
        val z = gradeZone
        slider("Teinte", 0f, 360f, 1f, { params.grade[3 * z] }) { params.grade[3 * z] = it }
        slider("Saturation", 0f, 100f, 1f, { params.grade[3 * z + 1] }) { params.grade[3 * z + 1] = it }
        slider("Luminance", { params.grade[3 * z + 2] }) { params.grade[3 * z + 2] = it }
        slider("Fusion", 0f, 100f, 1f, { params.gradeBlending }) { params.gradeBlending = it }
        slider("Équilibre", { params.gradeBalance }) { params.gradeBalance = it }
    }

    private fun curvePanel() {
        val names = listOf("RVB", "Rouge", "Vert", "Bleu"); val cols = intArrayOf(Color.WHITE, 0xFFFF6B6B.toInt(), 0xFF6BFF8A.toInt(), 0xFF6B9BFF.toInt())
        panel.addView(row().apply { names.forEachIndexed { i, n -> addView(chip(n, i == curveCh) { curveCh = i; showTab(tab) }) } })
        panel.addView(CurveView(this, { params.curves[curveCh] }, { cols[curveCh] }) { done -> if (done) commit() else render(false) },
            LinearLayout.LayoutParams(MATCH_PARENT, 190.dp))
        panel.addView(row().apply {
            addView(chip("Contraste doux") { commitAfter { params.curves[0].apply { clear(); add(0f to 0f); add(.25f to .21f); add(.75f to .8f); add(1f to 1f) } } })
            addView(chip("Noirs mats") { commitAfter { params.curves[0].apply { clear(); add(0f to .07f); add(.3f to .3f); add(1f to 1f) } } })
            addView(chip("Réinitialiser") { commitAfter { params.curves[curveCh].apply { clear(); add(0f to 0f); add(1f to 1f) } } })
        })
    }

    private fun cropPanel() {
        val asp = listOf("Libre" to 0f, "Original" to -1f, "1:1" to 1f, "4:5" to 0.8f, "3:2" to 1.5f, "16:9" to 16 / 9f, "9:16" to 9 / 16f)
        panel.addView(hscroll(row().apply { asp.forEach { (n, a) -> addView(chip(n, aspect == a || (a == -1f && aspect == origAspect())) { setAspect(if (a == -1f) origAspect() else a) }) } }))
        slider("Redresser", -45f, 45f, 0.1f, { params.angle }) { params.angle = it; fitCrop() }
        panel.addView(row().apply {
            addView(chip("Pivoter ⟳") { commitAfter { params.rot90 = (params.rot90 + 1) % 4; resetCrop() } })
            addView(chip("Miroir") { commitAfter { params.flipH = !params.flipH } })
            addView(chip("Horizon auto") { commitAfter { params.angle = Horizon.estimate(preview!!, params); fitCrop() } })
            addView(chip("Réinitialiser") { commitAfter { params.angle = 0f; resetCrop() } })
        })
    }

    private fun origAspect(): Float { val p = preview ?: return 1f; val (w, h) = Geometry.orientedSize(p.w, p.h, params.rot90); return w.toFloat() / h }
    private fun resetCrop() { params.cropL = 0f; params.cropT = 0f; params.cropR = 1f; params.cropB = 1f; aspect = 0f }
    private fun setAspect(a: Float) {
        aspect = a
        if (a > 0f) commitAfter {
            val oa = origAspect(); val cw = params.cropR - params.cropL
            var nw = cw; var nh = cw * oa / a
            if (nh > 1f) { nh = 1f; nw = a / oa }
            val cx = (params.cropL + params.cropR) / 2; val cy = (params.cropT + params.cropB) / 2
            params.cropL = (cx - nw / 2).coerceIn(0f, 1 - nw); params.cropR = params.cropL + nw
            params.cropT = (cy - nh / 2).coerceIn(0f, 1 - nh); params.cropB = params.cropT + nh
        } else showTab(tab)
    }

    /** Après redressement : recadrage centré le plus grand possible sans coins vides. */
    private fun fitCrop() {
        val p = preview ?: return
        val (ow, oh) = Geometry.orientedSize(p.w, p.h, params.rot90)
        val s = Geometry.inscribedScale(ow, oh, params.angle)
        params.cropL = (1 - s) / 2; params.cropR = 1 - params.cropL; params.cropT = (1 - s) / 2; params.cropB = 1 - params.cropT
    }

    private fun maskPanel() {
        panel.addView(hscroll(row().apply {
            params.masks.forEachIndexed { i, m -> addView(chip(m.name.ifEmpty { "Masque ${i + 1}" }, m === selectedMask) { selectedMask = m; showTab(tab) }) }
            addView(chip("+ Radial") { addMask(Mask(Mask.Type.RADIAL).apply { name = "Radial" }) })
            addView(chip("+ Linéaire") { addMask(Mask(Mask.Type.LINEAR).apply { name = "Linéaire"; x0 = .5f; y0 = 0f; x1 = .5f; y1 = .45f }) })
            addView(chip("+ Pinceau") { addMask(Mask(Mask.Type.BRUSH).apply { name = "Pinceau"; feather = 60f }) })
            addView(chip("+ Ciel / lumières") { addMask(Mask(Mask.Type.ALL).apply { name = "Lumières"; lumaOn = true; lumaMin = .62f; lumaMax = 1f; lumaSmooth = .12f }) })
            addView(chip("+ Ombres") { addMask(Mask(Mask.Type.ALL).apply { name = "Ombres"; lumaOn = true; lumaMin = 0f; lumaMax = .3f; lumaSmooth = .12f }) })
            addView(chip("+ Couleur") { status.text = "Touchez la couleur à sélectionner"; pickFor = { u, v ->
                addMask(Mask(Mask.Type.ALL).apply { name = "Couleur"; colorOn = true; hue = hueAt(u, v) }) } })
        }))
        val m = selectedMask ?: return run { panel.addView(text("Ajoutez un masque, puis déplacez ses poignées sur l'image.", 13f)) }
        panel.addView(row().apply {
            addView(chip(if (m.invert) "Inversé ✓" else "Inverser") { commitAfter { m.invert = !m.invert } })
            if (m.type == Mask.Type.BRUSH) {
                addView(chip("Peindre", !erase) { erase = false; showTab(tab) }); addView(chip("Gommer", erase) { erase = true; showTab(tab) })
            }
            addView(chip("Dupliquer") { addMask(Mask.fromJson(m.toJson()).apply { name = m.name + " (copie)" }) })
            addView(chip("Supprimer") { commitAfter { params.masks.remove(m); selectedMask = null } })
        })
        if (m.type == Mask.Type.BRUSH) slider("Taille du pinceau", 0.5f, 20f, 0.5f, { brush * 100 }, commit = false) { brush = it / 100f }
        if (m.type != Mask.Type.ALL) slider("Contour progressif", 0f, 100f, 1f, { m.feather }) { m.feather = it }
        if (m.lumaOn) { slider("Luminance min.", 0f, 100f, 1f, { m.lumaMin * 100 }) { m.lumaMin = it / 100f }
            slider("Luminance max.", 0f, 100f, 1f, { m.lumaMax * 100 }) { m.lumaMax = it / 100f } }
        if (m.colorOn) slider("Étendue de couleur", 5f, 90f, 1f, { m.hueRange }) { m.hueRange = it }
        val l = m.local
        slider("Exposition", -4f, 4f, 0.05f, { l.exposure }) { l.exposure = it }
        slider("Contraste", { l.contrast }) { l.contrast = it }
        slider("Hautes lumières", { l.highlights }) { l.highlights = it }
        slider("Ombres", { l.shadows }) { l.shadows = it }
        slider("Température", { l.temp }) { l.temp = it }
        slider("Teinte", { l.tint }) { l.tint = it }
        slider("Saturation", { l.saturation }) { l.saturation = it }
        slider("Clarté", { l.clarity }) { l.clarity = it }
        slider("Netteté", { l.sharpness }) { l.sharpness = it }
        slider("Flou d'objectif", 0f, 100f, 1f, { l.blur }) { l.blur = it }
    }

    private fun addMask(m: Mask) = commitAfter { params.masks += m; selectedMask = m; if (tab != "Masques") showTab("Masques") }

    private fun stackPanel() {
        panel.addView(text("Sélectionnez plusieurs photos de la même scène (rafale, appareil tenu ou posé) : Ma Cam les aligne puis les combine.", 13f))
        panel.addView(row().apply {
            addView(chip("Effacer les passants") { stackMode = Stack.Mode.MEDIAN; pickMany() })
            addView(chip("Pose longue") { stackMode = Stack.Mode.MEAN; pickMany() })
        })
        panel.addView(row().apply {
            addView(chip("Traînées de lumière") { stackMode = Stack.Mode.MAX; pickMany() })
            addView(chip("La plus nette") { stackMode = Stack.Mode.BEST; pickMany() })
        })
        panel.addView(text("« Pose longue » réduit aussi le bruit ; « Effacer les passants » demande au moins 3 photos.", 12f).apply { setPadding(0, 6.dp, 0, 0) })
    }

    private var stackMode = Stack.Mode.MEDIAN
    private fun pickMany() = com.macam.Pro.gate(this, "Rafale combinée") {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "image/*"; putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true) }, REQ_STACK)
    }

    private fun toolsPanel() {
        panel.addView(row().apply {
            addView(chip("Copier les réglages") { prefs.edit().putString("clip", params.toJson().toString()).apply(); status.text = "Réglages copiés" })
            addView(chip("Coller") { prefs.getString("clip", null)?.let { s -> commitAfter { params.pasteLook(Params.fromJson(JSONObject(s))) } } })
        })
        panel.addView(row().apply {
            addView(chip("Copier les couleurs d'une photo") { com.macam.Pro.gate(this@EditorActivity, "Correspondance de couleur") { pick(REQ_MATCH, "image/*") } })
        })
        panel.addView(row().apply {
            addView(chip("Autre photo") { pick(REQ_OPEN, "image/*") })
            addView(chip("Tout réinitialiser") { commitAfter { params = Params(); selectedMask = null } })
        })
        panel.addView(row().apply {
            addView(chip(if (canvas.showHistogram) "Histogramme ✓" else "Histogramme") { canvas.showHistogram = !canvas.showHistogram; showTab(tab) })
        })
    }

    private fun askName(title: String, ok: (String) -> Unit) {
        val e = EditText(this).apply { setSingleLine() }
        AlertDialog.Builder(this).setTitle(title).setView(e).setPositiveButton("OK") { _, _ -> e.text.toString().trim().takeIf { it.isNotEmpty() }?.let(ok) }
            .setNegativeButton("Annuler", null).show()
    }

    // ------------------------------------------------------------------ pipettes

    private fun sampleAt(u: Float, v: Float): Int? {
        val p = preview ?: return null
        val g = Geometry.render(p, params, full = true, maxDim = 600)
        val x = (u * g.w).toInt().coerceIn(0, g.w - 1); val y = (v * g.h).toInt().coerceIn(0, g.h - 1)
        var r = 0; var gg = 0; var b = 0; var n = 0
        for (dy in -2..2) for (dx in -2..2) { val c = g.px[(y + dy).coerceIn(0, g.h - 1) * g.w + (x + dx).coerceIn(0, g.w - 1)]; r += (c shr 16) and 0xFF; gg += (c shr 8) and 0xFF; b += c and 0xFF; n++ }
        return (0xFF shl 24) or ((r / n) shl 16) or ((gg / n) shl 8) or (b / n)
    }

    private fun hueAt(u: Float, v: Float): Float { val c = sampleAt(u, v) ?: return 0f; return Color3.hue(((c shr 16) and 0xFF).toFloat(), ((c shr 8) and 0xFF).toFloat(), (c and 0xFF).toFloat()) }

    private fun grayPick(u: Float, v: Float) {
        val c = sampleAt(u, v) ?: return
        val r = Tone.LIN[(c shr 16) and 0xFF].toDouble(); val g = Tone.LIN[(c shr 8) and 0xFF].toDouble(); val b = Tone.LIN[c and 0xFF].toDouble()
        if (r <= 0 || b <= 0 || g <= 0) return
        commitAfter {
            params.temp = (kotlin.math.ln(b / r).toFloat() / 0.64f * 100).coerceIn(-100f, 100f)
            val t = params.temp / 100.0
            val m = (r * Math.exp(0.32 * t) + b * Math.exp(-0.32 * t)) / 2
            params.tint = (-kotlin.math.ln(m / g).toFloat() / 0.22f * 100).coerceIn(-100f, 100f)
        }
    }

    private fun hslPick(u: Float, v: Float) {
        val h = hueAt(u, v); val w = FloatArray(8); Color3.bandWeights(h, floatArrayOf(0f, 30f, 60f, 120f, 180f, 240f, 280f, 320f), w)
        hslBand = w.indices.maxBy { w[it] }; showTab("TSL")
    }

    override fun onTapImage(u: Float, v: Float) {
        pickFor?.let { f -> pickFor = null; status.text = ""; f(u, v); return }
        if (tool == EditCanvas.Tool.SPOT) {
            val p = preview ?: return
            val g = Geometry.render(p, params, full = false, maxDim = 900)
            val su = (u - params.cropL) / (params.cropR - params.cropL) * g.w; val sv = (v - params.cropT) / (params.cropB - params.cropT) * g.h
            val fw = g.w / (params.cropR - params.cropL)
            val (qx, qy) = Heal.autoSource(g, su, sv, spotSize * fw)
            val qu = params.cropL + qx / g.w * (params.cropR - params.cropL); val qv = params.cropT + qy / g.h * (params.cropB - params.cropT)
            commitAfter { params.spots += Spot(u, v, qu, qv, spotSize) }
        }
    }

    // ------------------------------------------------------------------ historique et rendu

    override fun onEdited(commit: Boolean) { if (commit) commit() else render(false) }

    private var lastCommitted = ""
    private fun commit() {
        val s = params.toJson().toString()
        if (s != lastCommitted) { if (lastCommitted.isNotEmpty()) { undo += lastCommitted; if (undo.size > 100) undo.removeAt(0) }; redo.clear(); lastCommitted = s; saveSidecar(s) }
        render(true)
    }

    private fun commitAfter(f: () -> Unit) { if (preview == null) return; f(); commit(); showTab(tab) }

    private fun undo() { if (undo.isEmpty()) return; redo += lastCommitted; lastCommitted = undo.removeAt(undo.size - 1); restore(lastCommitted) }
    private fun redo() { if (redo.isEmpty()) return; undo += lastCommitted; lastCommitted = redo.removeAt(redo.size - 1); restore(lastCommitted) }
    private fun restore(s: String) { params = Params.fromJson(JSONObject(s)); selectedMask = null; saveSidecar(s); showTab(tab); render(true) }

    /** Rendu d'aperçu sur un fil de travail ; seule la dernière demande est affichée. */
    private fun render(fine: Boolean) {
        val src = preview ?: return
        val p = params.copy(); val full = fullFrame
        val id = gen.incrementAndGet()
        busy.visibility = View.VISIBLE
        worker.execute {
            if (id != gen.get()) return@execute
            val t0 = System.nanoTime()
            val g = Geometry.render(src, p, full, if (fine) 1600 else 900)
            val o = Develop.render(g, p, full)
            val bmp = Bitmap.createBitmap(o.px, o.w, o.h, Bitmap.Config.ARGB_8888)
            val hist = Develop.histogram(o)
            val orig = if (fine) Bitmap.createBitmap(g.px, g.w, g.h, Bitmap.Config.ARGB_8888) else null
            val ms = (System.nanoTime() - t0) / 1_000_000
            main.post {
                if (id != gen.get() && !fine) return@post
                canvas.image = bmp; canvas.histogram = hist
                orig?.let { canvas.original = it }
                if (id == gen.get()) busy.visibility = View.GONE
                android.util.Log.d("Editor", "rendu ${o.w}×${o.h} en $ms ms")
            }
        }
    }

    // ------------------------------------------------------------------ fichiers

    private fun pick(req: Int, mime: String) = startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = mime }, req)

    /** Décode en respectant l'orientation EXIF ; [maxDim] = 0 pour la pleine définition. */
    private fun decode(uri: Uri, maxDim: Int): Img {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o) }
        var sample = 1
        if (maxDim > 0) while (max(o.outWidth, o.outHeight) / (sample * 2) >= maxDim) sample *= 2
        var bmp = contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }) }
            ?: throw IllegalArgumentException("Image illisible")
        if (maxDim > 0 && max(bmp.width, bmp.height) > maxDim) {
            val s = maxDim.toFloat() / max(bmp.width, bmp.height)
            bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt(), (bmp.height * s).toInt(), true)
        }
        val orient = runCatching { contentResolver.openInputStream(uri)!!.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) } }.getOrDefault(1)
        val m = android.graphics.Matrix()
        when (orient) { 3 -> m.postRotate(180f); 6 -> m.postRotate(90f); 8 -> m.postRotate(270f); 2 -> m.postScale(-1f, 1f); 4 -> m.postScale(1f, -1f) }
        if (!m.isIdentity) bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        val px = IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) }
        return Img(bmp.width, bmp.height, px)
    }

    private fun sidecar(uri: Uri) = File(File(filesDir, "edits").apply { mkdirs() }, Integer.toHexString(uri.toString().hashCode()) + ".json")
    private fun saveSidecar(s: String) { source?.let { u -> worker.execute { runCatching { sidecar(u).writeText(s) } } } }

    private fun open(uri: Uri) {
        source = uri; busy.visibility = View.VISIBLE; status.text = "Ouverture…"
        worker.execute {
            val r = runCatching { decode(uri, 1600) }
            main.post {
                r.onSuccess { img ->
                    preview = img
                    params = runCatching { Params.fromJson(JSONObject(sidecar(uri).readText())) }.getOrDefault(Params())
                    lastCommitted = params.toJson().toString(); undo.clear(); redo.clear(); selectedMask = null
                    status.text = if (sidecar(uri).exists()) "Retouche précédente rétablie" else "Appui long sur l'image : avant / après"
                    showTab(tab); render(true)
                }.onFailure { Toast.makeText(this, "Impossible d'ouvrir cette image : ${it.message}", Toast.LENGTH_LONG).show(); busy.visibility = View.GONE }
            }
        }
    }

    private fun exportDialog() {
        if (preview == null) return
        val opts = arrayOf("Pleine définition", "Réduite (2048 px, pour partager)")
        AlertDialog.Builder(this).setTitle("Exporter une copie").setItems(opts) { _, w -> export(if (w == 0) 0 else 2048) }.show()
    }

    private fun export(maxDim: Int) {
        val uri = source ?: return
        val p = params.copy()
        busy.visibility = View.VISIBLE; status.text = "Export en cours…"
        val sign = getSharedPreferences("macam", MODE_PRIVATE).getBoolean("authenticate", false) && com.macam.Pro.isPro
        worker.execute {
            val r = runCatching {
                // La source décodée est libérée dès le cadre géométrique calculé ; le développement écrit en place.
                val g = Geometry.render(decode(uri, maxDim), p)
                val o = Develop.render(g, p, inPlace = true)
                val bmp = Bitmap.createBitmap(o.px, o.w, o.h, Bitmap.Config.ARGB_8888)
                val name = "MaCam_edit_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
                com.macam.photo.Saver.saveJpeg(this, bmp, 0, name, null, null, 1,
                    if (sign) { s, d -> com.macam.auth.Authenticity.signEdit(this, s, d, editSummary(p)) } else null, software = "Ma Cam (retouche)")
            }
            main.post {
                busy.visibility = View.GONE
                r.onSuccess { status.text = "Copie enregistrée dans DCIM/MaCam (l'original est intact)" }
                 .onFailure { status.text = ""; Toast.makeText(this, if (it is OutOfMemoryError) "Mémoire insuffisante : choisissez l'export réduit" else "Échec de l'export : ${it.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    /** Liste des retouches pour le manifeste d'authenticité. */
    private fun editSummary(p: Params): JSONObject = JSONObject().apply {
        put("settings", JSONObject().apply { p.scalars().forEach { (k, v) -> if (v != Params().scalars()[k]) put(k, v.toDouble()) } })
        put("masks", p.masks.size); put("spots", p.spots.size); put("profile", p.lutName)
        put("cropped", p.hasCrop()); put("curves", p.curves.any { !Curve.isIdentity(it) })
    }

    @Deprecated("API Activity simple")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (res != RESULT_OK || data == null) { if (req == REQ_OPEN && preview == null) finish(); return }
        when (req) {
            REQ_OPEN -> data.data?.let { open(it) }
            REQ_PRESET -> data.data?.let { importPreset(it) }
            REQ_XMP_OUT -> data.data?.let { u -> runCatching { contentResolver.openOutputStream(u)!!.use { it.write(Xmp.write(params, "Ma Cam").toByteArray()) } }
                .onSuccess { status.text = "Préréglage exporté (lisible par Lightroom)" }.onFailure { Toast.makeText(this, "Échec : ${it.message}", Toast.LENGTH_LONG).show() } }
            REQ_MATCH -> data.data?.let { colorMatch(it) }
            REQ_STACK -> {
                val uris = data.clipData?.let { c -> (0 until c.itemCount).map { c.getItemAt(it).uri } } ?: listOfNotNull(data.data)
                runStack(uris)
            }
        }
    }

    private fun importPreset(u: Uri) {
        val txt = runCatching { contentResolver.openInputStream(u)!!.bufferedReader().readText() }.getOrNull() ?: return
        val name = u.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "Import"
        if (txt.contains("LUT_3D_SIZE")) {
            runCatching { com.macam.studio.Lut.parseCube(name, txt) }.onSuccess { l ->
                commitAfter { params.lut = l.data; params.lutSize = l.size; params.lutName = l.name; params.lutAmount = 100f }
                status.text = "Profil « $name » appliqué"
            }.onFailure { Toast.makeText(this, it.message, Toast.LENGTH_LONG).show() }
        } else if (txt.contains("crs:")) {
            commitAfter { val x = Xmp.parse(txt); params.pasteLook(x); if (x.hasCrop() || x.angle != 0f) { params.cropL = x.cropL; params.cropT = x.cropT; params.cropR = x.cropR; params.cropB = x.cropB; params.angle = x.angle } }
            status.text = "Préréglage Lightroom « $name » appliqué"
        } else Toast.makeText(this, "Fichier non reconnu (attendu : .xmp ou .cube)", Toast.LENGTH_LONG).show()
    }

    private fun colorMatch(ref: Uri) {
        val src = preview ?: return
        busy.visibility = View.VISIBLE
        val p = params.copy().apply { lut = null }
        worker.execute {
            val r = runCatching {
                val cur = Develop.render(Geometry.render(src, p, maxDim = 800), p)
                ColorMatch.lut(ColorMatch.stats(cur), ColorMatch.stats(decode(ref, 800)))
            }
            main.post {
                r.onSuccess { l -> commitAfter { params.lut = l; params.lutSize = 17; params.lutName = "Couleurs copiées"; params.lutAmount = 80f }
                    status.text = "Couleurs de la référence appliquées (dosage dans Préréglages)" }
                 .onFailure { busy.visibility = View.GONE; Toast.makeText(this, "Échec : ${it.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun runStack(uris: List<Uri>) {
        val mode = stackMode
        if (uris.size < (if (mode == Stack.Mode.MEDIAN) 3 else 2)) { Toast.makeText(this, "Choisissez au moins ${if (mode == Stack.Mode.MEDIAN) 3 else 2} photos", Toast.LENGTH_LONG).show(); return }
        busy.visibility = View.VISIBLE; status.text = "Alignement de ${uris.size} photos…"
        worker.execute {
            val r = runCatching {
                // Budget mémoire : toutes les images tiennent ensemble dans ~256 Mo.
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uris[0])!!.use { BitmapFactory.decodeStream(it, null, o) }
                val px = o.outWidth.toLong() * o.outHeight
                val budget = 64_000_000L / uris.size
                val maxDim = if (px <= budget) 0 else (max(o.outWidth, o.outHeight) * Math.sqrt(budget.toDouble() / px)).toInt()
                val frames = uris.map { decode(it, maxDim) }
                require(frames.all { it.w == frames[0].w && it.h == frames[0].h }) { "Les photos n'ont pas la même taille" }
                val out = Stack.combine(frames, mode) { f -> main.post { status.text = "Combinaison… ${(f * 100).toInt()} %" } }
                val bmp = Bitmap.createBitmap(out.px, out.w, out.h, Bitmap.Config.ARGB_8888)
                val name = "MaCam_" + mode.name.lowercase() + "_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
                com.macam.photo.Saver.saveJpeg(this, bmp, 0, name, null, null, frames.size, null, software = "Ma Cam (rafale combinée)")
            }
            main.post {
                busy.visibility = View.GONE
                r.onSuccess { u -> status.text = "Résultat enregistré ; il s'ouvre dans l'éditeur"; open(u) }
                 .onFailure { status.text = ""; Toast.makeText(this, if (it is OutOfMemoryError) "Mémoire insuffisante : choisissez moins de photos" else "Échec : ${it.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    /** Aperçus de conception (tests) : rendu synchrone d'une image et d'un onglet donnés. */
    internal fun demo(bmp: Bitmap, tabName: String, setup: (Params) -> Unit) {
        preview = Img(bmp.width, bmp.height, IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) })
        setup(params); if (tabName == "Masques") selectedMask = params.masks.firstOrNull()
        showTab(tabName)
        val g = Geometry.render(preview!!, params, fullFrame, 1200); val o = Develop.render(g, params, fullFrame)
        canvas.image = Bitmap.createBitmap(o.px, o.w, o.h, Bitmap.Config.ARGB_8888); canvas.histogram = Develop.histogram(o)
        busy.visibility = View.GONE; status.text = "Appui long sur l'image : avant / après"
    }

    companion object {
        private const val REQ_OPEN = 1; private const val REQ_PRESET = 2; private const val REQ_XMP_OUT = 3
        private const val REQ_MATCH = 4; private const val REQ_STACK = 5
    }
}
