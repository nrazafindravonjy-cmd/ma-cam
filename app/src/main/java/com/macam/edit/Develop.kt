package com.macam.edit

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Image ARGB 8 bits en mémoire (sans dépendance Android : testable sur ordinateur). */
class Img(val w: Int, val h: Int, val px: IntArray = IntArray(w * h)) {
    fun copy() = Img(w, h, px.copyOf())
}

/** Plan flottant basse définition (une valeur par cellule de [cell] pixels), lu par interpolation bilinéaire. */
class Grid(val gw: Int, val gh: Int, val cell: Float, val v: FloatArray = FloatArray(gw * gh)) {
    fun at(x: Float, y: Float): Float {
        val fx = (x / cell - 0.5f).coerceIn(0f, gw - 1f); val fy = (y / cell - 0.5f).coerceIn(0f, gh - 1f)
        val x0 = fx.toInt(); val y0 = fy.toInt(); val x1 = min(x0 + 1, gw - 1); val y1 = min(y0 + 1, gh - 1)
        val ax = fx - x0; val ay = fy - y0
        val a = v[y0 * gw + x0] + (v[y0 * gw + x1] - v[y0 * gw + x0]) * ax
        val b = v[y1 * gw + x0] + (v[y1 * gw + x1] - v[y1 * gw + x0]) * ax
        return a + (b - a) * ay
    }

    fun blur(radius: Int, passes: Int): Grid { repeat(passes) { Planes.box(v, gw, gh, radius) }; return this }

    companion object {
        /** Moyenne d'une valeur calculée par pixel, sans plan pleine définition intermédiaire. */
        fun of(w: Int, h: Int, cell: Int, f: (Int) -> Float): Grid {
            val c = max(1, cell); val gw = max(1, (w + c - 1) / c); val gh = max(1, (h + c - 1) / c)
            val sum = FloatArray(gw * gh); val n = IntArray(gw * gh)
            for (y in 0 until h) { val gy = (y / c) * gw; val o = y * w; for (x in 0 until w) { val k = gy + x / c; sum[k] += f(o + x); n[k]++ } }
            for (i in sum.indices) if (n[i] > 0) sum[i] /= n[i]
            return Grid(gw, gh, c.toFloat(), sum)
        }

        /** Moyenne de [src] (w×h) par cellules. */
        fun of(src: FloatArray, w: Int, h: Int, cell: Int): Grid {
            val c = max(1, cell); val gw = max(1, (w + c - 1) / c); val gh = max(1, (h + c - 1) / c)
            val sum = FloatArray(gw * gh); val n = IntArray(gw * gh)
            for (y in 0 until h) { val gy = (y / c) * gw; val o = y * w; for (x in 0 until w) { val k = gy + x / c; sum[k] += src[o + x]; n[k]++ } }
            for (i in sum.indices) if (n[i] > 0) sum[i] /= n[i]
            return Grid(gw, gh, c.toFloat(), sum)
        }
    }
}

object Planes {
    /** Flou boîte séparable en place (bords répétés). */
    fun box(a: FloatArray, w: Int, h: Int, r: Int) {
        if (r <= 0) return
        val tmp = FloatArray(max(w, h)); val n = 2f * r + 1
        for (y in 0 until h) {
            val o = y * w; var acc = 0f
            for (i in -r..r) acc += a[o + i.coerceIn(0, w - 1)]
            for (x in 0 until w) { tmp[x] = acc / n; acc += a[o + min(x + r + 1, w - 1)] - a[o + max(x - r, 0)] }
            System.arraycopy(tmp, 0, a, o, w)
        }
        for (x in 0 until w) {
            var acc = 0f
            for (i in -r..r) acc += a[i.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) { tmp[y] = acc / n; acc += a[min(y + r + 1, h - 1) * w + x] - a[max(y - r, 0) * w + x] }
            for (y in 0 until h) a[y * w + x] = tmp[y]
        }
    }

    /** Exécute [f](y0, y1) par bandes de lignes sur tous les cœurs. */
    fun rows(h: Int, f: (Int, Int) -> Unit) {
        val bands = max(1, min(h, Runtime.getRuntime().availableProcessors() * 4))
        val step = (h + bands - 1) / bands
        (0 until bands).toList().parallelStream().forEach { b -> val y0 = b * step; val y1 = min(h, y0 + step); if (y0 < y1) f(y0, y1) }
    }
}

/** Tables de conversion : sRGB 8 bits → linéaire, linéaire → sRGB. */
object Tone {
    val LIN = FloatArray(256) { val v = it / 255f; if (v <= 0.04045f) v / 12.92f else Math.pow((v + 0.055) / 1.055, 2.4).toFloat() }
    private const val N = 4096
    private val ENC = IntArray(N + 1) { val v = it / N.toDouble(); (255 * (if (v <= 0.0031308) 12.92 * v else 1.055 * Math.pow(v, 1 / 2.4) - 0.055) + 0.5).toInt().coerceIn(0, 255) }
    fun enc(lin: Float): Int = if (lin <= 0f) 0 else if (lin >= 1f) 255 else ENC[(lin * N + 0.5f).toInt()]
    /** sRGB [0,1] ↔ perceptuel interne (gamma 2), pour les tables 3D. */
    val P2S = FloatArray(1025) { val l = (it / 1024f).let { p -> p * p }; if (l <= 0.0031308f) 12.92f * l else (1.055 * Math.pow(l.toDouble(), 1 / 2.4) - 0.055).toFloat() }
    val S2P = FloatArray(1025) { val s = it / 1024f; sqrt(if (s <= 0.04045f) s / 12.92f else Math.pow((s + 0.055) / 1.055, 2.4).toFloat()) }
    fun lookup(t: FloatArray, x: Float): Float { val f = x.coerceIn(0f, 1f) * 1024; val i = min(f.toInt(), 1023); return t[i] + (t[i + 1] - t[i]) * (f - i) }
    fun ss(e0: Float, e1: Float, x: Float): Float { val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
}

/** Géométrie : quarts de tour, miroir, redressement, distorsion, aberrations chromatiques, recadrage. */
object Geometry {
    fun orientedSize(w: Int, h: Int, rot90: Int) = if (rot90 % 2 == 0) w to h else h to w

    /** Rectangle centré de proportions (ow/oh) inscrit dans l'image tournée de [deg] : fraction du côté conservée. */
    fun inscribedScale(ow: Int, oh: Int, deg: Float): Float {
        val a = Math.toRadians(abs(deg).toDouble()); val c = cos(a); val s = sin(a)
        val k1 = ow / (ow * c + oh * s); val k2 = oh / (ow * s + oh * c)
        return min(k1, k2).toFloat()
    }

    /**
     * Rend le cadre final. [full] ignore le recadrage (vue d'édition du recadrage).
     * [maxDim] limite la taille de sortie (aperçu) ; 0 = pleine définition.
     */
    fun render(src: Img, p: Params, full: Boolean = false, maxDim: Int = 0): Img {
        val (ow, oh) = orientedSize(src.w, src.h, p.rot90)
        val l = if (full) 0f else p.cropL; val t = if (full) 0f else p.cropT
        val r = if (full) 1f else p.cropR; val b = if (full) 1f else p.cropB
        var W = max(1, ((r - l) * ow).toInt()); var H = max(1, ((b - t) * oh).toInt())
        val sc = if (maxDim > 0 && max(W, H) > maxDim) maxDim.toFloat() / max(W, H) else 1f
        W = max(1, (W * sc).toInt()); H = max(1, (H * sc).toInt())
        val out = Img(W, H)
        val ang = Math.toRadians(p.angle.toDouble()); val ca = cos(ang).toFloat(); val sa = sin(ang).toFloat()
        val cx = ow / 2f; val cy = oh / 2f
        val half = 0.5f * sqrt((ow * ow + oh * oh).toFloat())
        val kd = -p.distortion / 100f * 0.18f
        val ca2 = p.defringe / 100f * 0.0015f
        val identity = p.angle == 0f && p.distortion == 0f && p.defringe == 0f && sc == 1f && p.rot90 % 4 == 0 && !p.flipH
        Planes.rows(H) { y0, y1 ->
            for (y in y0 until y1) for (x in 0 until W) {
                if (identity) { out.px[y * W + x] = src.px[(y + (t * oh).toInt()).coerceIn(0, src.h - 1) * src.w + (x + (l * ow).toInt()).coerceIn(0, src.w - 1)]; continue }
                // Point du cadre redressé (pixels orientés), puis rotation inverse autour du centre.
                val qx = (l + (x + 0.5f) / W * (r - l)) * ow - cx; val qy = (t + (y + 0.5f) / H * (b - t)) * oh - cy
                var ux = qx * ca - qy * sa; var uy = qx * sa + qy * ca
                val rr = (ux * ux + uy * uy) / (half * half)
                val kdist = 1 + kd * rr
                ux *= kdist; uy *= kdist
                if (ca2 == 0f) out.px[y * W + x] = sample(src, p, ow, oh, ux + cx, uy + cy, -1)
                else {
                    val g = sample(src, p, ow, oh, ux + cx, uy + cy, -1)
                    val rc = sample(src, p, ow, oh, ux * (1 + ca2) + cx, uy * (1 + ca2) + cy, 16)
                    val bc = sample(src, p, ow, oh, ux * (1 - ca2) + cx, uy * (1 - ca2) + cy, 0)
                    out.px[y * W + x] = (g and 0xFF00FF00.toInt()) or (rc and 0xFF0000) or (bc and 0xFF)
                }
            }
        }
        return out
    }

    /** Échantillon bilinéaire au point (ox, oy) du cadre orienté, ramené au cadre d'origine. */
    private fun sample(src: Img, p: Params, ow: Int, oh: Int, ox0: Float, oy0: Float, @Suppress("UNUSED_PARAMETER") ch: Int): Int {
        var ox = ox0; val oy = oy0
        if (p.flipH) ox = ow - ox
        val sx: Float; val sy: Float
        when ((p.rot90 % 4 + 4) % 4) {
            0 -> { sx = ox; sy = oy }
            1 -> { sx = oy; sy = src.h - ox }      // quart de tour horaire : la sortie (h×w) lit la source tournée
            2 -> { sx = src.w - ox; sy = src.h - oy }
            else -> { sx = src.w - oy; sy = ox }
        }
        val fx = (sx - 0.5f).coerceIn(0f, src.w - 1f); val fy = (sy - 0.5f).coerceIn(0f, src.h - 1f)
        val x0 = fx.toInt(); val y0 = fy.toInt(); val x1 = min(x0 + 1, src.w - 1); val y1 = min(y0 + 1, src.h - 1)
        val ax = fx - x0; val ay = fy - y0
        val a = src.px[y0 * src.w + x0]; val b2 = src.px[y0 * src.w + x1]; val c = src.px[y1 * src.w + x0]; val d = src.px[y1 * src.w + x1]
        fun mix(s: Int): Int {
            val va = (a shr s) and 0xFF; val vb = (b2 shr s) and 0xFF; val vc = (c shr s) and 0xFF; val vd = (d shr s) and 0xFF
            val top = va + (vb - va) * ax; val bot = vc + (vd - vc) * ax
            return (top + (bot - top) * ay + 0.5f).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }
}

/** Développement : tous les réglages globaux et locaux, appliqués au cadre déjà recadré. */
object Develop {

    private const val EPS = 1e-6f
    private val HUES = floatArrayOf(0f, 30f, 60f, 120f, 180f, 240f, 280f, 320f)

    /**
     * [img] : cadre géométrique final. [full] : recadrage ignoré (les masques se placent alors sur tout le cadre).
     * [refW] : largeur de la pleine définition, pour garder des rayons d'effet identiques entre aperçu et export.
     */
    fun render(img: Img, p: Params, full: Boolean = false, inPlace: Boolean = false): Img {
        val w = img.w; val h = img.h; val n = w * h
        // Chaque pixel n'est lu qu'à sa propre position (les voisins viennent des plans flous) : le rendu peut écraser la source.
        val src = if (p.spots.isEmpty()) img else (if (inPlace) img else img.copy()).also { Heal.apply(it, p, full) }
        val out = if (inPlace) src else Img(w, h)
        val minDim = min(w, h)
        // Luminance perceptuelle (gamma 2) de la source, et ses versions floutées à trois échelles.
        val L0 = FloatArray(n)
        for (i in 0 until n) {
            val c = src.px[i]
            L0[i] = sqrt(0.2126f * Tone.LIN[(c shr 16) and 0xFF] + 0.7152f * Tone.LIN[(c shr 8) and 0xFF] + 0.0722f * Tone.LIN[c and 0xFF])
        }
        val smallR = max(1, minDim / 1500)
        val small = L0.copyOf().also { Planes.box(it, w, h, smallR); Planes.box(it, w, h, smallR) }
        val mid = Grid.of(L0, w, h, max(1, minDim / 240)).blur(2, 2)
        val big = Grid.of(L0, w, h, max(1, minDim / 48)).blur(2, 3)
        val needHaze = p.dehaze != 0f
        val haze = if (needHaze) Grid.of(w, h, max(1, minDim / 24)) { i -> val c = src.px[i]
            sqrt(Tone.LIN[min((c shr 16) and 0xFF, min((c shr 8) and 0xFF, c and 0xFF))]) }.blur(1, 2) else null
        val airlight = if (needHaze) percentile(L0, 0.995f) else 1f
        // Bruit de couleur : rapports de chrominance moyennés localement.
        val chroma = if (p.nrColor > 0f) chromaGrids(src, L0, max(2, minDim / 400)) else null
        val masks = p.masks.map { MaskRaster.build(it, p, w, h, full) }
        val curves = Array(4) { Curve.table(p.curves[it]) }
        val curveOn = BooleanArray(4) { !Curve.isIdentity(p.curves[it]) }
        val lut = p.lut?.takeIf { p.lutSize >= 2 && it.size == p.lutSize * p.lutSize * p.lutSize * 3 && p.lutAmount > 0f }
        val hslOn = p.hsl.any { it != 0f }
        val gradeOn = p.grade.indices.any { it % 3 != 0 && p.grade[it] != 0f }
        val sharpGain = p.sharpen / 100f * 1.4f * (0.6f + p.sharpenDetail / 100f * 0.8f)
        val maskTh = p.sharpenMasking / 100f * 0.06f
        val grainAmt = p.grain / 100f * 0.09f
        val grainCell = 1f + p.grainSize / 100f * 3f * max(1f, minDim / 1500f)
        val vig = p.vignette / 100f
        val vMid = 0.2f + p.vignetteMid / 100f * 0.8f; val vFea = 0.05f + p.vignetteFeather / 100f * 0.95f

        Planes.rows(h) { y0, y1 ->
            val mw = FloatArray(masks.size)
            for (y in y0 until y1) for (x in 0 until w) {
                val i = y * w + x
                val c = src.px[i]
                var r = Tone.LIN[(c shr 16) and 0xFF]; var g = Tone.LIN[(c shr 8) and 0xFF]; var b = Tone.LIN[c and 0xFF]
                val l0 = L0[i]
                // Réglages effectifs : globaux + contributions des masques.
                var ev = p.exposure; var con = p.contrast; var hl = p.highlights; var sh = p.shadows
                var tmp = p.temp; var tnt = p.tint; var sat = p.saturation; var cla = p.clarity; var shp = 0f
                for (k in masks.indices) {
                    val m = masks[k].weight(x, y, l0, c); mw[k] = m
                    if (m <= 0f) continue
                    val lo = p.masks[k].local
                    ev += m * lo.exposure; con += m * lo.contrast; hl += m * lo.highlights; sh += m * lo.shadows
                    tmp += m * lo.temp; tnt += m * lo.tint; sat += m * lo.saturation; cla += m * lo.clarity; shp += m * lo.sharpness
                }
                // Balance des blancs et exposition (lumière linéaire).
                val tt = tmp / 100f; val tn = tnt / 100f
                var wr = exp(0.32f * tt); var wg = exp(-0.22f * tn); var wb = exp(-0.32f * tt)
                val wn = 0.2126f * wr + 0.7152f * wg + 0.0722f * wb; wr /= wn; wg /= wn; wb /= wn
                val k = if (ev == 0f) 1f else Math.pow(2.0, ev.toDouble()).toFloat()
                r *= wr * k; g *= wg * k; b *= wb * k
                val kp = sqrt(k)
                // Perceptuel (gamma 2).
                var pr = sqrt(r); var pg = sqrt(g); var pb = sqrt(b)
                var L = sqrt(0.2126f * r + 0.7152f * g + 0.0722f * b)
                if (chroma != null && L > EPS) {
                    val a = p.nrColor / 100f
                    val cr = chroma[0].at(x + .5f, y + .5f) * sqrt(wr); val cg = chroma[1].at(x + .5f, y + .5f) * sqrt(wg); val cb = chroma[2].at(x + .5f, y + .5f) * sqrt(wb)
                    pr += (L * cr - pr) * a; pg += (L * cg - pg) * a; pb += (L * cb - pb) * a
                }
                // Décomposition en bandes : base (grande échelle), clarté, texture, détail fin.
                var base = big.at(x + .5f, y + .5f) * kp
                val md = mid.at(x + .5f, y + .5f) * kp
                val sm = small[i] * kp
                val dl = L - base
                base += dl * (1 - exp(-(dl * dl) / 0.012f))          // base préservant les contours (moins de halos)
                if (haze != null) {
                    val d = p.dehaze / 100f; val hz = haze.at(x + .5f, y + .5f) * kp
                    val A = airlight * kp
                    if (d > 0) {
                        val tr = max(0.25f, 1 - 0.85f * d * hz / max(A, EPS))
                        fun dh(v: Float) = (v - A * (1 - tr)) / tr
                        pr = dh(pr); pg = dh(pg); pb = dh(pb); L = dh(L); base = dh(base)
                    } else {
                        val a = -d * 0.5f
                        pr += (A - pr) * a; pg += (A - pg) * a; pb += (A - pb) * a; L += (A - L) * a; base += (A - base) * a
                    }
                }
                val macro = md - (big.at(x + .5f, y + .5f) * kp)
                val meso = sm - md
                var fine = L - sm
                // Tonalité de la base : ombres, hautes lumières, blancs, noirs.
                val bc = base.coerceIn(0f, 1f)
                var nb = base
                nb += sh / 100f * 1.0f * bc * (1 - bc) * (1 - bc)
                nb += hl / 100f * 0.2f * Tone.ss(0.45f, 1.0f, base)
                nb += p.whites / 100f * 0.12f * Tone.ss(0.7f, 1.1f, base)
                nb += p.blacks / 100f * 0.08f * (1 - Tone.ss(0f, 0.3f, base))
                // Détail fin : accentuation (avec masquage des aplats) et réduction du bruit de luminance.
                if (sharpGain > 0f || shp != 0f || p.nrLuma > 0f) {
                    val gx = small[y * w + min(x + 1, w - 1)] - small[y * w + max(x - 1, 0)]
                    val gy = small[min(y + 1, h - 1) * w + x] - small[max(y - 1, 0) * w + x]
                    val edge = if (maskTh > 0f) Tone.ss(maskTh * 0.5f, maskTh * 1.5f, abs(gx) + abs(gy)) else 1f
                    val nrW = p.nrLuma / 100f * (1 - Tone.ss(0.02f, 0.08f, abs(gx) + abs(gy)))
                    fine *= max(0f, 1 + sharpGain * edge + shp / 100f * 1.2f - nrW)
                }
                val midW = (4 * bc * (1 - bc)).coerceIn(0f, 1f)
                // Écriture en écarts : réglages neutres ⇒ image inchangée.
                var Lt = L + (nb - base) + macro * (max(0f, 1 + cla / 100f * 1.1f * (0.4f + 0.6f * midW)) - 1) +
                    meso * (max(0f, 1 + p.texture / 100f * 1.2f) - 1) + (fine - (L - sm))
                // Contraste en S autour du gris moyen.
                if (con != 0f && Lt in 0f..1f) {
                    val cc = con / 100f; val piv = 0.42f
                    val d = Lt - piv; val span = if (d < 0) piv else 1 - piv
                    Lt += cc * 0.9f * d * (1 - abs(d) / span)
                }
                // Reporte la nouvelle luminance sur les trois composantes (teintes préservées).
                val ratio = if (L > EPS) Lt / L else 0f
                pr *= ratio; pg *= ratio; pb *= ratio
                if (L <= EPS) { pr = Lt; pg = Lt; pb = Lt }
                // TSL par couleur.
                if (hslOn) { val o = Color3.hsl(pr, pg, pb, p.hsl, HUES); pr = o[0]; pg = o[1]; pb = o[2] }
                // Vibrance et saturation.
                val y2 = 0.2126f * pr + 0.7152f * pg + 0.0722f * pb
                if (sat != 0f || p.vibrance != 0f) {
                    val mx = max(pr, max(pg, pb)); val mn = min(pr, min(pg, pb))
                    val s0 = if (mx > EPS) (mx - mn) / mx else 0f
                    val s = max(0f, 1 + sat / 100f + p.vibrance / 100f * (1 - s0) * 0.9f)
                    pr = y2 + (pr - y2) * s; pg = y2 + (pg - y2) * s; pb = y2 + (pb - y2) * s
                }
                // Étalonnage des couleurs (ombres / tons moyens / hautes lumières / global).
                if (gradeOn) { val o = Color3.grade(pr, pg, pb, y2, p); pr = o[0]; pg = o[1]; pb = o[2] }
                // Courbes.
                if (curveOn[0]) { pr = Tone.lookup(curves[0], pr); pg = Tone.lookup(curves[0], pg); pb = Tone.lookup(curves[0], pb) }
                if (curveOn[1]) pr = Tone.lookup(curves[1], pr)
                if (curveOn[2]) pg = Tone.lookup(curves[2], pg)
                if (curveOn[3]) pb = Tone.lookup(curves[3], pb)
                // Profil / table 3D (définie en sRGB).
                if (lut != null) {
                    val o = Color3.lut3(lut, p.lutSize, Tone.lookup(Tone.P2S, pr), Tone.lookup(Tone.P2S, pg), Tone.lookup(Tone.P2S, pb))
                    val a = p.lutAmount / 100f
                    pr += (Tone.lookup(Tone.S2P, o[0]) - pr) * a; pg += (Tone.lookup(Tone.S2P, o[1]) - pg) * a; pb += (Tone.lookup(Tone.S2P, o[2]) - pb) * a
                }
                // Vignetage (sur le cadre final).
                if (vig != 0f) {
                    val dx = (x + .5f) / w * 2 - 1; val dy = (y + .5f) / h * 2 - 1
                    val v = Tone.ss(vMid, vMid + vFea, sqrt(dx * dx + dy * dy) / 1.4142f * 1.25f)
                    if (vig < 0) { val f = 1 + vig * v * 0.85f; pr *= f; pg *= f; pb *= f }
                    else { val f = vig * v * 0.8f; pr += (1 - pr) * f; pg += (1 - pg) * f; pb += (1 - pb) * f }
                }
                // Grain argentique.
                if (grainAmt > 0f) {
                    val nz = Color3.valueNoise(x / grainCell, y / grainCell) * grainAmt * (1 - 0.5f * abs(2 * Lt - 1))
                    pr += nz; pg += nz; pb += nz
                }
                out.px[i] = (0xFF shl 24) or (Tone.enc(pr * abs(pr)) shl 16) or (Tone.enc(pg * abs(pg)) shl 8) or Tone.enc(pb * abs(pb))
            }
        }
        if (p.masks.any { it.local.blur > 0f }) LensBlur.apply(out, masks, p)
        return out
    }

    private fun percentile(a: FloatArray, q: Float): Float {
        val hist = IntArray(1024)
        for (v in a) hist[(v.coerceIn(0f, 1f) * 1023).toInt()]++
        var acc = 0; val target = (a.size * q).toInt()
        for (i in hist.indices) { acc += hist[i]; if (acc >= target) return i / 1023f }
        return 1f
    }

    private fun chromaGrids(src: Img, L0: FloatArray, cell: Int): Array<Grid> = Array(3) { ch ->
        val sh = 16 - 8 * ch
        Grid.of(src.w, src.h, cell) { i -> sqrt(Tone.LIN[(src.px[i] shr sh) and 0xFF]) / max(L0[i], 1e-3f) }.blur(1, 2)
    }

    /** Histogramme 256 classes (R, V, B, luminance) d'une image rendue. */
    fun histogram(img: Img): Array<IntArray> {
        val hs = Array(4) { IntArray(256) }
        val step = max(1, img.px.size / 250_000)
        var i = 0
        while (i < img.px.size) {
            val c = img.px[i]; val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
            hs[0][r]++; hs[1][g]++; hs[2][b]++; hs[3][(r * 54 + g * 183 + b * 19) shr 8]++
            i += step
        }
        return hs
    }
}

/** Opérations de couleur (espace perceptuel gamma 2). */
object Color3 {
    fun hue(r: Float, g: Float, b: Float): Float {
        val mx = max(r, max(g, b)); val mn = min(r, min(g, b)); val d = mx - mn
        if (d <= 1e-6f) return 0f
        val h = when (mx) { r -> ((g - b) / d) % 6; g -> (b - r) / d + 2; else -> (r - g) / d + 4 } * 60
        return if (h < 0) h + 360 else h
    }

    private fun hsv2rgb(h0: Float, s: Float, v: Float): FloatArray {
        val h = ((h0 % 360) + 360) % 360 / 60; val c = v * s; val x = c * (1 - abs(h % 2 - 1)); val m = v - c
        val (r, g, b) = when (h.toInt()) { 0 -> Triple(c, x, 0f); 1 -> Triple(x, c, 0f); 2 -> Triple(0f, c, x); 3 -> Triple(0f, x, c); 4 -> Triple(x, 0f, c); else -> Triple(c, 0f, x) }
        return floatArrayOf(r + m, g + m, b + m)
    }

    /** Poids des 8 couleurs pour une teinte (interpolation entre couleurs voisines). */
    fun bandWeights(h: Float, hues: FloatArray, out: FloatArray) {
        out.fill(0f)
        for (i in hues.indices) {
            val a = hues[i]; val b = hues[(i + 1) % hues.size] + if (i == hues.size - 1) 360 else 0
            val hh = if (h < a) h + 360 else h
            if (hh >= a && hh < b) { val t = (hh - a) / (b - a); val s = t * t * (3 - 2 * t); out[i] = 1 - s; out[(i + 1) % hues.size] = s; return }
        }
    }

    private val tlsW = ThreadLocal.withInitial { FloatArray(8) }

    fun hsl(r: Float, g: Float, b: Float, adj: FloatArray, hues: FloatArray): FloatArray {
        val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
        if (mx <= 1e-6f || mx - mn <= 1e-5f) return floatArrayOf(r, g, b)
        val s = (mx - mn) / mx; val h = hue(r, g, b)
        val w = tlsW.get(); bandWeights(h, hues, w)
        var dh = 0f; var ds = 0f; var dl = 0f
        for (i in 0 until 8) { if (w[i] == 0f) continue; dh += w[i] * adj[3 * i]; ds += w[i] * adj[3 * i + 1]; dl += w[i] * adj[3 * i + 2] }
        val gate = Tone.ss(0.02f, 0.2f, s)
        val ns = (s * (1 + ds / 100f * gate)).coerceIn(0f, 1f)
        val nv = max(0f, mx * (1 + dl / 100f * 0.45f * gate * s))
        return hsv2rgb(h + dh / 100f * 30f * gate, ns, nv)
    }

    /** Teinte unitaire (écart au gris) pour l'étalonnage. */
    private fun tintOf(hueDeg: Float): FloatArray { val c = hsv2rgb(hueDeg, 1f, 1f); val m = (c[0] + c[1] + c[2]) / 3; return floatArrayOf(c[0] - m, c[1] - m, c[2] - m) }

    fun grade(r0: Float, g0: Float, b0: Float, y: Float, p: Params): FloatArray {
        var r = r0; var g = g0; var b = b0
        val bal = p.gradeBalance / 100f * 0.25f
        val bl = 0.15f + p.gradeBlending / 100f * 0.35f
        val yy = y.coerceIn(0f, 1f)
        val ws = 1 - Tone.ss(0.0f, 0.5f + bal + bl * 0.5f, yy)
        val wh = Tone.ss(0.5f + bal - bl * 0.5f, 1f, yy)
        val wm = max(0f, 1 - ws - wh)
        val weights = floatArrayOf(ws, wm, wh, 1f)
        for (z in 0 until 4) {
            val hue = p.grade[3 * z]; val sat = p.grade[3 * z + 1] / 100f; val lum = p.grade[3 * z + 2] / 100f
            val wz = weights[z]; if (wz <= 0f || (sat == 0f && lum == 0f)) continue
            if (sat != 0f) { val t = tintOf(hue); val a = sat * 0.22f * wz; r += t[0] * a; g += t[1] * a; b += t[2] * a }
            if (lum != 0f) { val a = lum * 0.18f * wz; r += a; g += a; b += a }
        }
        return floatArrayOf(r, g, b)
    }

    /** Table 3D, interpolation trilinéaire, valeurs sRGB [0,1], R le plus rapide. */
    fun lut3(d: FloatArray, n: Int, r: Float, g: Float, b: Float): FloatArray {
        val fr = r.coerceIn(0f, 1f) * (n - 1); val fg = g.coerceIn(0f, 1f) * (n - 1); val fb = b.coerceIn(0f, 1f) * (n - 1)
        val r0 = min(fr.toInt(), n - 2); val g0 = min(fg.toInt(), n - 2); val b0 = min(fb.toInt(), n - 2)
        val ar = fr - r0; val ag = fg - g0; val ab = fb - b0
        val out = FloatArray(3)
        for (c in 0 until 3) {
            fun v(ri: Int, gi: Int, bi: Int) = d[((bi * n + gi) * n + ri) * 3 + c]
            val c00 = v(r0, g0, b0) + (v(r0 + 1, g0, b0) - v(r0, g0, b0)) * ar
            val c10 = v(r0, g0 + 1, b0) + (v(r0 + 1, g0 + 1, b0) - v(r0, g0 + 1, b0)) * ar
            val c01 = v(r0, g0, b0 + 1) + (v(r0 + 1, g0, b0 + 1) - v(r0, g0, b0 + 1)) * ar
            val c11 = v(r0, g0 + 1, b0 + 1) + (v(r0 + 1, g0 + 1, b0 + 1) - v(r0, g0 + 1, b0 + 1)) * ar
            val c0 = c00 + (c10 - c00) * ag; val c1 = c01 + (c11 - c01) * ag
            out[c] = c0 + (c1 - c0) * ab
        }
        return out
    }

    private fun hash(x: Int, y: Int): Float { var h = x * 374761393 + y * 668265263; h = (h xor (h ushr 13)) * 1274126177; return ((h xor (h ushr 16)) and 0xFFFF) / 32767.5f - 1f }

    /** Bruit de valeur lissé, amplitude ≈ [−1, 1]. */
    fun valueNoise(x: Float, y: Float): Float {
        val xi = kotlin.math.floor(x).toInt(); val yi = kotlin.math.floor(y).toInt(); val fx = x - xi; val fy = y - yi
        val sx = fx * fx * (3 - 2 * fx); val sy = fy * fy * (3 - 2 * fy)
        val a = hash(xi, yi) + (hash(xi + 1, yi) - hash(xi, yi)) * sx
        val b = hash(xi, yi + 1) + (hash(xi + 1, yi + 1) - hash(xi, yi + 1)) * sx
        return a + (b - a) * sy
    }
}
