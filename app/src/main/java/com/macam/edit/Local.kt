package com.macam.edit

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Courbe de tonalité monotone (Fritsch–Carlson) : pas de dépassement entre les points. */
object Curve {
    fun isIdentity(pts: List<Pair<Float, Float>>) = pts.all { abs(it.first - it.second) < 1e-4f }

    fun eval(pts: List<Pair<Float, Float>>, x: Float): Float {
        val p = pts.sortedBy { it.first }
        if (p.size < 2) return x
        if (x <= p.first().first) return p.first().second
        if (x >= p.last().first) return p.last().second
        val n = p.size
        val d = FloatArray(n - 1) { (p[it + 1].second - p[it].second) / max(1e-6f, p[it + 1].first - p[it].first) }
        val m = FloatArray(n) { i -> when (i) { 0 -> d[0]; n - 1 -> d[n - 2]; else -> if (d[i - 1] * d[i] <= 0) 0f else (d[i - 1] + d[i]) / 2 } }
        for (i in 0 until n - 1) {
            if (d[i] == 0f) { m[i] = 0f; m[i + 1] = 0f; continue }
            val a = m[i] / d[i]; val b = m[i + 1] / d[i]; val s = a * a + b * b
            if (s > 9) { val t = 3 / sqrt(s); m[i] = t * a * d[i]; m[i + 1] = t * b * d[i] }
        }
        var k = 0; while (k < n - 2 && x > p[k + 1].first) k++
        val hgt = p[k + 1].first - p[k].first; val t = (x - p[k].first) / hgt
        val t2 = t * t; val t3 = t2 * t
        return (2 * t3 - 3 * t2 + 1) * p[k].second + (t3 - 2 * t2 + t) * hgt * m[k] + (-2 * t3 + 3 * t2) * p[k + 1].second + (t3 - t2) * hgt * m[k + 1]
    }

    fun table(pts: List<Pair<Float, Float>>) = FloatArray(1025) { eval(pts, it / 1024f) }
}

/** Masque rendu : forme en basse définition, plage de luminance/couleur évaluée par pixel. */
class MaskRaster(private val m: Mask, private val grid: Grid) {
    fun weight(x: Int, y: Int, l0: Float, c: Int): Float {
        var v = grid.at(x + .5f, y + .5f)
        if (v <= 0f) return 0f
        if (m.lumaOn) {
            val s = max(0.01f, m.lumaSmooth)
            v *= Tone.ss(m.lumaMin - s, m.lumaMin, l0) * (1 - Tone.ss(m.lumaMax, m.lumaMax + s, l0))
        }
        if (m.colorOn && v > 0f) {
            val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
            val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
            val sat = if (mx > 0) (mx - mn) / mx.toFloat() else 0f
            val hh = Color3.hue(r.toFloat(), g.toFloat(), b.toFloat())
            var dh = abs(hh - m.hue) % 360; if (dh > 180) dh = 360 - dh
            v *= (1 - Tone.ss(m.hueRange * 0.5f, m.hueRange, dh)) * Tone.ss(0.06f, 0.18f, sat)
        }
        return v
    }

    companion object {
        /** [w]×[h] : cadre rendu ; coordonnées du masque dans le cadre redressé avant recadrage. */
        fun build(m: Mask, p: Params, w: Int, h: Int, full: Boolean): MaskRaster {
            val cell = max(1, min(w, h) / 200)
            val gw = max(1, (w + cell - 1) / cell); val gh = max(1, (h + cell - 1) / cell)
            val L = if (full) 0f else p.cropL; val T = if (full) 0f else p.cropT
            val R = if (full) 1f else p.cropR; val B = if (full) 1f else p.cropB
            val aspect = (h / (B - T)) / (w / (R - L))            // hauteur/largeur du cadre redressé
            val g = Grid(gw, gh, cell.toFloat())
            val f = (m.feather / 100f).coerceIn(0.01f, 1f)
            for (gy in 0 until gh) for (gx in 0 until gw) {
                val u = L + ((gx + .5f) * cell / w) * (R - L); val v = T + ((gy + .5f) * cell / h) * (B - T)
                var value = when (m.type) {
                    Mask.Type.ALL -> 1f
                    Mask.Type.RADIAL -> {
                        val dx = (u - m.x0) / max(1e-4f, m.x1); val dy = (v - m.y0) / max(1e-4f, m.y1)
                        1 - Tone.ss(1 - f, 1f, sqrt(dx * dx + dy * dy))
                    }
                    Mask.Type.LINEAR -> {
                        val vx = m.x1 - m.x0; val vy = (m.y1 - m.y0) * aspect
                        val len2 = max(1e-6f, vx * vx + vy * vy)
                        val t = ((u - m.x0) * vx + (v - m.y0) * aspect * vy) / len2
                        1 - Tone.ss(0f, 1f, t)
                    }
                    Mask.Type.BRUSH -> {
                        var acc = 0f
                        for (s in m.strokes) {
                            val dx = u - s[0]; val dy = (v - s[1]) * aspect
                            val d = sqrt(dx * dx + dy * dy); val r = max(1e-4f, s[2])
                            val disk = 1 - Tone.ss(r * (1 - f), r, d)
                            acc = if (s.size > 3 && s[3] < 0) min(acc, 1 - disk) else max(acc, disk)
                        }
                        acc
                    }
                }
                m.map?.let { mp -> if (m.mapW > 0 && m.mapH > 0 && mp.size == m.mapW * m.mapH) value *= AutoMask.sample(mp, m.mapW, m.mapH, u, v) }
                if (m.invert) value = 1 - value
                g.v[gy * gw + gx] = value
            }
            return MaskRaster(m, g)
        }
    }
}

/** Correcteur de taches : copie d'une zone voisine, fondue et ajustée en couleur (mode « correction »). */
object Heal {
    fun apply(img: Img, p: Params, full: Boolean) {
        val L = if (full) 0f else p.cropL; val T = if (full) 0f else p.cropT
        val R = if (full) 1f else p.cropR; val B = if (full) 1f else p.cropB
        val sx = img.w / (R - L); val sy = img.h / (B - T)
        for (s in p.spots) {
            val cx = (s.x - L) * sx; val cy = (s.y - T) * sy; val qx = (s.sx - L) * sx; val qy = (s.sy - T) * sy
            val r = max(2f, s.r * sx)
            heal(img, cx, cy, qx, qy, r, s.clone)
        }
    }

    /** [clone] : copie exacte de la source (tampon) ; sinon la couleur est ajustée au voisinage (correction). */
    fun heal(img: Img, cx: Float, cy: Float, qx: Float, qy: Float, r: Float, clone: Boolean = false) {
        val w = img.w; val h = img.h
        // Écart de couleur moyen entre les couronnes de la destination et de la source.
        val dm = DoubleArray(3); val sm = DoubleArray(3); var n = 0
        val ri = r.toInt() + 2
        for (dy in -ri..ri) for (dx in -ri..ri) {
            val d = sqrt((dx * dx + dy * dy).toFloat())
            if (d < r || d > r * 1.3f + 1) continue
            val a = px(img, cx + dx, cy + dy); val b = px(img, qx + dx, qy + dy)
            for (c in 0 until 3) { dm[c] += (a shr (16 - 8 * c)) and 0xFF; sm[c] += (b shr (16 - 8 * c)) and 0xFF }
            n++
        }
        val off = IntArray(3) { if (n > 0 && !clone) ((dm[it] - sm[it]) / n).toInt() else 0 }
        val copy = img.px.copyOf()
        for (dy in -ri..ri) for (dx in -ri..ri) {
            val x = (cx + dx).toInt(); val y = (cy + dy).toInt()
            if (x !in 0 until w || y !in 0 until h) continue
            val d = sqrt((dx * dx + dy * dy).toFloat())
            val wgt = 1 - Tone.ss(r * 0.6f, r, d)
            if (wgt <= 0f) continue
            val a = copy[y * w + x]; val b = pxArr(copy, w, h, qx + dx, qy + dy)
            var o = 0xFF shl 24
            for (c in 0 until 3) {
                val sh = 16 - 8 * c
                val va = (a shr sh) and 0xFF; val vb = (((b shr sh) and 0xFF) + off[c]).coerceIn(0, 255)
                o = o or ((va + (vb - va) * wgt + 0.5f).toInt().coerceIn(0, 255) shl sh)
            }
            img.px[y * w + x] = o
        }
    }

    private fun px(img: Img, x: Float, y: Float) = pxArr(img.px, img.w, img.h, x, y)
    private fun pxArr(a: IntArray, w: Int, h: Int, x: Float, y: Float) = a[y.toInt().coerceIn(0, h - 1) * w + x.toInt().coerceIn(0, w - 1)]

    /** Cherche autour de la tache la zone la plus semblable (couronne), à ~2,2 rayons. */
    fun autoSource(img: Img, cx: Float, cy: Float, r: Float): Pair<Float, Float> {
        var best = Float.MAX_VALUE; var bx = cx + 2.2f * r; var by = cy
        for (k in 0 until 16) {
            val a = k * Math.PI / 8; val qx = cx + (2.2f * r * kotlin.math.cos(a)).toFloat(); val qy = cy + (2.2f * r * kotlin.math.sin(a)).toFloat()
            if (qx - r < 0 || qy - r < 0 || qx + r >= img.w || qy + r >= img.h) continue
            var sad = 0f; var n = 0
            val step = max(1, (r / 6).toInt())
            var dy = -(r * 1.3f).toInt()
            while (dy <= r * 1.3f) {
                var dx = -(r * 1.3f).toInt()
                while (dx <= r * 1.3f) {
                    val d = sqrt((dx * dx + dy * dy).toFloat())
                    if (d >= r) { val p = px(img, cx + dx, cy + dy); val q = px(img, qx + dx, qy + dy)
                        for (c in 0 until 3) sad += abs(((p shr (8 * c)) and 0xFF) - ((q shr (8 * c)) and 0xFF)); n++ }
                    dx += step
                }
                dy += step
            }
            // Pénalise aussi la texture différente à l'intérieur de la source (évite de recopier un défaut).
            if (n > 0 && sad / n < best) { best = sad / n; bx = qx; by = qy }
        }
        return bx to by
    }
}

/** Flou d'objectif par masque : mélange avec une version très floutée du rendu. */
object LensBlur {
    fun apply(out: Img, masks: List<MaskRaster>, p: Params) {
        val w = out.w; val h = out.h
        val cell = max(1, min(w, h) / 160)
        val g = Array(3) { c -> Grid.of(w, h, cell) { i -> Tone.LIN[(out.px[i] shr (16 - 8 * c)) and 0xFF] }.blur(3, 3) }
        Planes.rows(h) { y0, y1 ->
            for (y in y0 until y1) for (x in 0 until w) {
                val i = y * w + x; val c = out.px[i]
                val lr = Tone.LIN[(c shr 16) and 0xFF]; val lg = Tone.LIN[(c shr 8) and 0xFF]; val lb = Tone.LIN[c and 0xFF]
                val ch = floatArrayOf(lr, lg, lb)
                val l0 = sqrt(0.2126f * lr + 0.7152f * lg + 0.0722f * lb)
                var a = 0f
                for (k in masks.indices) { val b = p.masks[k].local.blur; if (b > 0f) a += masks[k].weight(x, y, l0, c) * b / 100f }
                if (a <= 0f) continue
                a = min(1f, a)
                var o = 0xFF shl 24
                for (cc in 0 until 3) { val v = ch[cc] + (g[cc].at(x + .5f, y + .5f) - ch[cc]) * a; o = o or (Tone.enc(v) shl (16 - 8 * cc)) }
                out.px[i] = o
            }
        }
    }
}
