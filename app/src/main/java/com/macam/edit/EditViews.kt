package com.macam.edit

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Zone d'image de l'éditeur : affiche le rendu, l'histogramme et les poignées de l'outil actif
 * (recadrage, masques, pinceau, taches). Appui long = photo d'origine (avant/après).
 */
@SuppressLint("ViewConstructor")
class EditCanvas(ctx: Context, private val host: Host) : View(ctx) {

    interface Host {
        val params: Params
        val tool: Tool
        val selectedMask: Mask?
        /** Rendu courant affiché : en mode recadrage il couvre tout le cadre redressé. */
        val fullFrame: Boolean
        fun onEdited(commit: Boolean)
        fun onTapImage(u: Float, v: Float)
        fun brushSize(): Float
        fun brushErase(): Boolean
        fun cropAspect(): Float
        fun onZoom(zoom: Float) {}
        /** Glissement horizontal sur l'image (sans outil) : règle le réglage actif. Renvoie (nom, valeur) à afficher. */
        fun onSwipe(fraction: Float, done: Boolean): Pair<String, String>? = null
    }

    enum class Tool { NONE, CROP, MASK, SPOT, PICK, REMOVE }

    var image: Bitmap? = null; set(v) { field = v; invalidate() }
    var original: Bitmap? = null
    var histogram: Array<IntArray>? = null; set(v) { field = v; invalidate() }
    var showHistogram = true
    private var showOriginal = false
    var zoom = 1f; private set
    private var swiping = false
    private var swipeLabel: Pair<String, String>? = null
    private var panX = 0f; private var panY = 0f
    private var pinching = false
    private val scaler = android.view.ScaleGestureDetector(ctx, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(g: android.view.ScaleGestureDetector): Boolean { pinching = true; removeCallbacks(longPress); return true }
        override fun onScale(g: android.view.ScaleGestureDetector): Boolean {
            val nz = (zoom * g.scaleFactor).coerceIn(1f, 8f); val k = nz / zoom
            panX = (panX - (g.focusX - width / 2f)) * k + (g.focusX - width / 2f)
            panY = (panY - (g.focusY - height / 2f)) * k + (g.focusY - height / 2f)
            zoom = nz; invalidate(); return true
        }
        override fun onScaleEnd(g: android.view.ScaleGestureDetector) { host.onZoom(zoom) }
    })
    private var lastTapTime = 0L
    fun resetZoom() { zoom = 1f; panX = 0f; panY = 0f; invalidate() }
    private val dst = RectF()
    private val d = ctx.resources.displayMetrics.density
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * d; color = Color.WHITE }
    private val shade = Paint().apply { color = 0x99000000.toInt() }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val accent = com.macam.ui.Theme.ORANGE
    private val hPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 12 * d; setShadowLayer(3 * d, 0f, 0f, Color.BLACK) }

    override fun onDraw(c: Canvas) {
        c.drawColor(com.macam.ui.Theme.BG)
        val b = (if (showOriginal) original else image) ?: return
        val s = min((width - 16 * d) / b.width, (height - 16 * d) / b.height) * zoom
        val w = b.width * s; val h = b.height * s
        // Recentrage : l'image zoomée ne laisse pas de bord vide inutile.
        panX = if (w <= width) 0f else panX.coerceIn(-(w - width) / 2, (w - width) / 2)
        panY = if (h <= height) 0f else panY.coerceIn(-(h - height) / 2, (h - height) / 2)
        dst.set((width - w) / 2 + panX, (height - h) / 2 + panY, (width + w) / 2 + panX, (height + h) / 2 + panY)
        c.save(); c.clipRect(0f, 0f, width.toFloat(), height.toFloat())
        c.drawBitmap(b, null, dst, bmpPaint)
        c.restore()
        if (zoom > 1.01f) c.drawText("${(zoom * 100).toInt()} %", 12 * d, height - 12 * d, label)
        if (showOriginal) { c.drawText("Avant", 12 * d, 20 * d, label); return }
        swipeLabel?.let { (n, v) ->
            // Chambre noire : nom en mono, grande valeur en Syne gras, en bas de l'image.
            val shade = Paint().apply { shader = LinearGradient(0f, height * 0.55f, 0f, height.toFloat(), 0, 0xCC000000.toInt(), Shader.TileMode.CLAMP) }
            c.drawRect(0f, height * 0.55f, width.toFloat(), height.toFloat(), shade)
            val pn = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xAAFFFFFF.toInt(); textSize = 11 * d; letterSpacing = 0.16f; typeface = com.macam.ui.Theme.mono(context) }
            val pv = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = com.macam.ui.Theme.ORANGE; textSize = 48 * d; typeface = com.macam.ui.Theme.display(context, 700) }
            c.drawText(n.uppercase(), 24 * d, height - 80 * d, pn)
            c.drawText(v, 24 * d, height - 24 * d, pv)
        }
        val p = host.params
        when (host.tool) {
            Tool.CROP -> drawCrop(c, p)
            Tool.MASK -> host.selectedMask?.let { c.save(); c.clipRect(dst); drawMask(c, it); c.restore() }
            Tool.REMOVE -> { val ov = Paint().apply { color = 0x66FF3B30 }
                p.removals.forEach { s -> val (x, y) = toScreen(s[0], s[1]); c.drawCircle(x, y, s[2] * frameW(), ov) } }
            Tool.SPOT -> p.spots.forEach { sp ->
                val (x, y) = toScreen(sp.x, sp.y); val (qx, qy) = toScreen(sp.sx, sp.sy); val r = sp.r * frameW()
                c.drawCircle(x, y, r, line); c.drawCircle(qx, qy, r, line.apply { pathEffect = DashPathEffect(floatArrayOf(6 * d, 4 * d), 0f) })
                line.pathEffect = null; c.drawLine(x, y, qx, qy, line)
            }
            else -> {}
        }
        if (showHistogram) histogram?.let { drawHistogram(c, it) }
    }

    private fun drawHistogram(c: Canvas, hs: Array<IntArray>) {
        val hw = 120 * d; val hh = 56 * d; val x0 = dst.right - hw - 8 * d; val y0 = dst.top + 8 * d
        c.drawRoundRect(x0, y0, x0 + hw, y0 + hh, 8 * d, 8 * d, Paint().apply { color = 0x40000000 })
        val mx = hs.take(3).maxOf { a -> a.drop(2).take(252).maxOrNull() ?: 1 }.coerceAtLeast(1)
        val colors = intArrayOf(0x73FF5A4F, 0x7350E070, 0x735090FF)
        for (k in 0 until 3) {
            val path = Path().apply { moveTo(x0, y0 + hh) }
            for (i in 0 until 256) path.lineTo(x0 + i / 255f * hw, y0 + hh - min(1f, hs[k][i].toFloat() / mx) * (hh - 6 * d))
            path.lineTo(x0 + hw, y0 + hh); path.close()
            hPaint.color = colors[k]
            c.drawPath(path, hPaint)
        }
        hPaint.xfermode = null
        // Témoins d'écrêtage.
        val tot = hs[3].sum().coerceAtLeast(1)
        if (hs[3][255] > tot / 200) c.drawCircle(x0 + hw - 6 * d, y0 + 6 * d, 3 * d, dot.apply { color = 0xFFFF5A4F.toInt() })
        if (hs[3][0] > tot / 200) c.drawCircle(x0 + 6 * d, y0 + 6 * d, 3 * d, dot.apply { color = 0xFF5090FF.toInt() })
        dot.color = Color.WHITE
    }

    // --- coordonnées : (u, v) normalisées dans le cadre redressé (avant recadrage)
    private fun bounds(): FloatArray {
        val p = host.params
        return if (host.fullFrame) floatArrayOf(0f, 0f, 1f, 1f) else floatArrayOf(p.cropL, p.cropT, p.cropR, p.cropB)
    }
    fun toNorm(x: Float, y: Float): Pair<Float, Float> {
        val b = bounds()
        return (b[0] + (x - dst.left) / dst.width() * (b[2] - b[0])) to (b[1] + (y - dst.top) / dst.height() * (b[3] - b[1]))
    }
    private fun toScreen(u: Float, v: Float): Pair<Float, Float> {
        val b = bounds()
        return (dst.left + (u - b[0]) / (b[2] - b[0]) * dst.width()) to (dst.top + (v - b[1]) / (b[3] - b[1]) * dst.height())
    }
    /** Largeur à l'écran du cadre redressé complet. */
    private fun frameW(): Float { val b = bounds(); return dst.width() / (b[2] - b[0]) }
    private fun frameH(): Float { val b = bounds(); return dst.height() / (b[3] - b[1]) }

    private fun drawCrop(c: Canvas, p: Params) {
        val (l, t) = toScreen(p.cropL, p.cropT); val (r, b) = toScreen(p.cropR, p.cropB)
        c.drawRect(dst.left, dst.top, dst.right, t, shade); c.drawRect(dst.left, b, dst.right, dst.bottom, shade)
        c.drawRect(dst.left, t, l, b, shade); c.drawRect(r, t, dst.right, b, shade)
        c.drawRect(l, t, r, b, line)
        // Règle des tiers.
        val thin = Paint(line).apply { strokeWidth = 0.7f * d; alpha = 120 }
        for (k in 1..2) { val x = l + (r - l) * k / 3; val y = t + (b - t) * k / 3; c.drawLine(x, t, x, b, thin); c.drawLine(l, y, r, y, thin) }
        for ((x, y) in listOf(l to t, r to t, l to b, r to b)) c.drawCircle(x, y, 7 * d, dot)
    }

    private fun drawMask(c: Canvas, m: Mask) {
        line.color = accent
        when (m.type) {
            Mask.Type.RADIAL -> {
                val (x, y) = toScreen(m.x0, m.y0); val rx = m.x1 * frameW(); val ry = m.y1 * frameH()
                c.drawOval(x - rx, y - ry, x + rx, y + ry, line)
                val f = 1 - m.feather / 100f
                c.drawOval(x - rx * f, y - ry * f, x + rx * f, y + ry * f, Paint(line).apply { alpha = 110 })
                c.drawCircle(x, y, 7 * d, dot); c.drawCircle(x + rx, y, 6 * d, dot); c.drawCircle(x, y - ry, 6 * d, dot)
            }
            Mask.Type.LINEAR -> {
                val (x0, y0) = toScreen(m.x0, m.y0); val (x1, y1) = toScreen(m.x1, m.y1)
                val nx = -(y1 - y0); val ny = x1 - x0; val k = 2000f / max(1f, hypot(nx, ny))
                c.drawLine(x0 - nx * k, y0 - ny * k, x0 + nx * k, y0 + ny * k, line)
                c.drawLine(x1 - nx * k, y1 - ny * k, x1 + nx * k, y1 + ny * k, Paint(line).apply { alpha = 110 })
                c.drawLine(x0, y0, x1, y1, Paint(line).apply { pathEffect = DashPathEffect(floatArrayOf(6 * d, 4 * d), 0f) })
                c.drawCircle(x0, y0, 7 * d, dot); c.drawCircle(x1, y1, 6 * d, dot)
            }
            Mask.Type.BRUSH -> {
                val ov = Paint().apply { color = 0x55FF3B30 }
                m.strokes.forEach { s -> if (s.size < 4 || s[3] > 0) { val (x, y) = toScreen(s[0], s[1]); c.drawCircle(x, y, s[2] * frameW(), ov) } }
            }
            Mask.Type.ALL -> {}
        }
        line.color = Color.WHITE
    }

    // --- gestes
    private var drag = -1
    private var lastX = 0f; private var lastY = 0f; private var downX = 0f; private var downY = 0f; private var moved = false
    private val longPress = Runnable { if (!moved) { showOriginal = true; performHapticFeedback(HAPTIC_FEEDBACK_ENABLED); invalidate() } }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaler.onTouchEvent(e)
        if (e.pointerCount > 1 || scaler.isInProgress) { drag = -1; moved = true; removeCallbacks(longPress); return true }
        if (pinching) { if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) pinching = false; return true }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y; moved = false
                drag = pickHandle(e.x, e.y)
                if (host.tool == Tool.MASK && host.selectedMask?.type == Mask.Type.BRUSH) { paint(e.x, e.y); drag = 99 }
                if (host.tool == Tool.REMOVE) { paintRemoval(e.x, e.y); drag = 98 }
                if (drag < 0) postDelayed(longPress, 350)
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(e.x - downX, e.y - downY) > 8 * d) { moved = true; removeCallbacks(longPress) }
                if (drag >= 0) { moveHandle(e.x, e.y); if (drag != 98) host.onEdited(false) }
                else if (moved && zoom > 1.01f) { panX += e.x - lastX; panY += e.y - lastY }
                else if (moved && host.tool == Tool.NONE && (swiping || abs(e.x - downX) > 1.5f * abs(e.y - downY))) {
                    swiping = true
                    swipeLabel = host.onSwipe((e.x - lastX) / width.coerceAtLeast(1), false) ?: swipeLabel
                }
                lastX = e.x; lastY = e.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                if (swiping) { swiping = false; host.onSwipe(0f, true); swipeLabel = null; invalidate(); return true }
                if (showOriginal) { showOriginal = false; invalidate(); return true }
                if (drag >= 0) host.onEdited(true)
                else if (!moved && e.actionMasked == MotionEvent.ACTION_UP) {
                    val now = System.currentTimeMillis()
                    // Double toucher (sans outil actif) : zoom ×3 sur le point touché, ou retour à l'image entière.
                    if (host.tool == Tool.NONE && now - lastTapTime < 300) {
                        if (zoom > 1.01f) resetZoom() else { zoom = 3f; panX = (width / 2f - e.x) * 3; panY = (height / 2f - e.y) * 3 }
                        host.onZoom(zoom); lastTapTime = 0
                    } else {
                        lastTapTime = now
                        if (dst.contains(e.x, e.y)) { val (u, v) = toNorm(e.x, e.y); host.onTapImage(u, v) }
                    }
                }
                drag = -1
            }
        }
        invalidate()
        return true
    }

    private fun near(x: Float, y: Float, u: Float, v: Float): Boolean { val (sx, sy) = toScreen(u, v); return hypot(x - sx, y - sy) < 28 * d }

    private fun pickHandle(x: Float, y: Float): Int {
        val p = host.params
        when (host.tool) {
            Tool.CROP -> {
                val corners = listOf(p.cropL to p.cropT, p.cropR to p.cropT, p.cropL to p.cropB, p.cropR to p.cropB)
                corners.forEachIndexed { i, (u, v) -> if (near(x, y, u, v)) return i }
                val (u, v) = toNorm(x, y); if (u in p.cropL..p.cropR && v in p.cropT..p.cropB) return 4
            }
            Tool.MASK -> host.selectedMask?.let { m ->
                when (m.type) {
                    Mask.Type.RADIAL -> { if (near(x, y, m.x0 + m.x1, m.y0)) return 11; if (near(x, y, m.x0, m.y0 - m.y1)) return 12; if (near(x, y, m.x0, m.y0)) return 10 }
                    Mask.Type.LINEAR -> { if (near(x, y, m.x1, m.y1)) return 21; if (near(x, y, m.x0, m.y0)) return 20 }
                    else -> {}
                }
            }
            else -> {}
        }
        return -1
    }

    private fun paintRemoval(x: Float, y: Float) {
        val (u, v) = toNorm(x, y)
        host.params.removals += floatArrayOf(u, v, host.brushSize())
    }

    private fun paint(x: Float, y: Float) {
        val m = host.selectedMask ?: return
        val (u, v) = toNorm(x, y)
        m.strokes += floatArrayOf(u, v, host.brushSize(), if (host.brushErase()) -1f else 1f)
    }

    private fun moveHandle(x: Float, y: Float) {
        val p = host.params
        val (u, v) = toNorm(x, y)
        val (pu, pv) = toNorm(lastX, lastY)
        val du = u - pu; val dv = v - pv
        val minS = 0.05f
        when (drag) {
            0 -> { p.cropL = min(u, p.cropR - minS).coerceAtLeast(0f); p.cropT = min(v, p.cropB - minS).coerceAtLeast(0f); fixAspect(0) }
            1 -> { p.cropR = max(u, p.cropL + minS).coerceAtMost(1f); p.cropT = min(v, p.cropB - minS).coerceAtLeast(0f); fixAspect(1) }
            2 -> { p.cropL = min(u, p.cropR - minS).coerceAtLeast(0f); p.cropB = max(v, p.cropT + minS).coerceAtMost(1f); fixAspect(2) }
            3 -> { p.cropR = max(u, p.cropL + minS).coerceAtMost(1f); p.cropB = max(v, p.cropT + minS).coerceAtMost(1f); fixAspect(3) }
            4 -> {
                val cu = du.coerceIn(-p.cropL, 1 - p.cropR); val cv = dv.coerceIn(-p.cropT, 1 - p.cropB)
                p.cropL += cu; p.cropR += cu; p.cropT += cv; p.cropB += cv
            }
            10 -> host.selectedMask?.let { it.x0 += du; it.y0 += dv }
            11 -> host.selectedMask?.let { it.x1 = abs(u - it.x0).coerceAtLeast(0.01f) }
            12 -> host.selectedMask?.let { it.y1 = abs(v - it.y0).coerceAtLeast(0.01f) }
            20 -> host.selectedMask?.let { it.x0 = u; it.y0 = v }
            21 -> host.selectedMask?.let { it.x1 = u; it.y1 = v }
            99 -> paint(x, y)
            98 -> paintRemoval(x, y)
        }
    }

    /** Garde les proportions choisies (largeur/hauteur en pixels) en ajustant la hauteur du recadrage. */
    private fun fixAspect(corner: Int) {
        val a = host.cropAspect(); if (a <= 0f) return
        val p = host.params
        val fw = frameW(); val fh = frameH()
        val hNorm = ((p.cropR - p.cropL) * fw / a) / fh
        if (corner < 2) p.cropT = (p.cropB - hNorm).coerceAtLeast(0f) else p.cropB = (p.cropT + hNorm).coerceAtMost(1f)
    }
}

/** Éditeur de courbe : touchez pour ajouter un point, glissez pour le déplacer, double-touchez pour le retirer. */
@SuppressLint("ViewConstructor")
class CurveView(ctx: Context, private val get: () -> MutableList<Pair<Float, Float>>, private val color: () -> Int, private val changed: (Boolean) -> Unit) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val grid = Paint().apply { color = 0x33FFFFFF; strokeWidth = 1f }
    private val curve = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * d }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private var sel = -1
    private var lastTap = 0L

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        c.drawRoundRect(0f, 0f, w, h, 10 * d, 10 * d, Paint().apply { color = 0x14FFFFFF })
        for (k in 1..3) { c.drawLine(w * k / 4, 0f, w * k / 4, h, grid); c.drawLine(0f, h * k / 4, w, h * k / 4, grid) }
        c.drawLine(0f, h, w, 0f, grid)
        val pts = get()
        val path = Path()
        for (i in 0..100) { val x = i / 100f; val y = Curve.eval(pts, x); if (i == 0) path.moveTo(x * w, (1 - y) * h) else path.lineTo(x * w, (1 - y) * h) }
        curve.color = color(); c.drawPath(path, curve)
        pts.forEach { (x, y) -> c.drawCircle(x * w, (1 - y) * h, 6 * d, dot) }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        val x = (e.x / width).coerceIn(0f, 1f); val y = (1 - e.y / height).coerceIn(0f, 1f)
        val pts = get()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                sel = pts.indices.minByOrNull { abs(pts[it].first - x) * width + abs(pts[it].second - y) * height }?.takeIf {
                    hypot((pts[it].first - x) * width, (pts[it].second - y) * height) < 30 * d } ?: -1
                val now = System.currentTimeMillis()
                if (sel > 0 && sel < pts.size - 1 && now - lastTap < 300) { pts.removeAt(sel); sel = -1; changed(true); invalidate(); return true }
                lastTap = now
                if (sel < 0) { pts += x to y; pts.sortBy { it.first }; sel = pts.indexOfFirst { it.first == x } }
            }
            MotionEvent.ACTION_MOVE -> if (sel >= 0) {
                val lo = if (sel == 0) 0f else pts[sel - 1].first + 0.01f
                val hi = if (sel == pts.size - 1) 1f else pts[sel + 1].first - 0.01f
                val nx = if (sel == 0) 0f else if (sel == pts.size - 1) 1f else x.coerceIn(lo, hi)
                pts[sel] = nx to y; changed(false)
            }
            MotionEvent.ACTION_UP -> { sel = -1; changed(true) }
        }
        invalidate()
        return true
    }
}
