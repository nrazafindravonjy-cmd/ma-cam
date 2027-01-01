package com.macam.edit

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Réglage automatique de la lumière et de la balance des blancs. */
object Auto {
    private fun lumas(img: Img): FloatArray {
        val step = max(1, img.px.size / 200_000)
        return FloatArray(img.px.size / step) { k ->
            val c = img.px[k * step]
            sqrt(0.2126f * Tone.LIN[(c shr 16) and 0xFF] + 0.7152f * Tone.LIN[(c shr 8) and 0xFF] + 0.0722f * Tone.LIN[c and 0xFF])
        }.also { it.sort() }
    }

    private fun q(a: FloatArray, f: Float) = a[((a.size - 1) * f).toInt().coerceIn(0, a.size - 1)]

    fun tone(img: Img, p: Params) {
        val l = lumas(img); if (l.isEmpty()) return
        val med = max(0.02f, q(l, 0.5f))
        val ev = (2 * log2(0.45f / med)).coerceIn(-2.5f, 2.5f)
        val k = Math.pow(2.0, ev / 2.0).toFloat()
        p.exposure = (ev * 20).toInt() / 20f
        val hi = q(l, 0.995f) * k; val lo = q(l, 0.005f) * k; val p10 = q(l, 0.1f) * k
        p.whites = ((0.97f - hi) * 250).coerceIn(-40f, 40f)
        p.blacks = ((0.03f - lo) * 600).coerceIn(-40f, 20f)
        p.highlights = if (hi > 0.98f) -((hi - 0.9f) * 300).coerceIn(0f, 60f) else 0f
        p.shadows = ((0.18f - p10) * 300).coerceIn(0f, 50f)
        p.contrast = ((0.6f - (q(l, 0.9f) - q(l, 0.1f)) * k) * 60).coerceIn(-10f, 25f)
        p.vibrance = max(p.vibrance, 10f)
    }

    /** Monde gris sur les pixels peu saturés et bien exposés. */
    fun whiteBalance(img: Img, p: Params) {
        var r = 0.0; var g = 0.0; var b = 0.0; var n = 0
        val step = max(1, img.px.size / 200_000)
        var i = 0
        while (i < img.px.size) {
            val c = img.px[i]; i += step
            val cr = (c shr 16) and 0xFF; val cg = (c shr 8) and 0xFF; val cb = c and 0xFF
            val mx = max(cr, max(cg, cb)); val mn = min(cr, min(cg, cb))
            if (mx < 30 || mx > 245 || (mx - mn) > mx * 0.35f) continue
            r += Tone.LIN[cr]; g += Tone.LIN[cg]; b += Tone.LIN[cb]; n++
        }
        if (n < 50) return
        p.temp = (ln(b / r).toFloat() / 0.64f * 100).coerceIn(-100f, 100f)
        val t = p.temp / 100f
        val m = (r * Math.exp(0.32 * t) + b * Math.exp(-0.32 * t)) / 2
        p.tint = (-ln(m / g).toFloat() / 0.22f * 100).coerceIn(-100f, 100f)
    }
}

/**
 * Correspondance de couleur (Reinhard, espace lαβ) : reprend l'ambiance colorimétrique d'une photo de référence.
 * Le résultat est une table 3D, appliquée comme un profil dosable.
 */
object ColorMatch {
    private fun lab(r: Float, g: Float, b: Float): FloatArray {
        val L = ln(max(1e-4f, 0.3811f * r + 0.5783f * g + 0.0402f * b))
        val M = ln(max(1e-4f, 0.1967f * r + 0.7244f * g + 0.0782f * b))
        val S = ln(max(1e-4f, 0.0241f * r + 0.1288f * g + 0.8444f * b))
        return floatArrayOf((L + M + S) / sqrt(3f), (L + M - 2 * S) / sqrt(6f), (L - M) / sqrt(2f))
    }

    private fun rgb(l: Float, a: Float, bb: Float): FloatArray {
        val L = Math.exp((l / sqrt(3f) + a / sqrt(6f) + bb / sqrt(2f)).toDouble()).toFloat()
        val M = Math.exp((l / sqrt(3f) + a / sqrt(6f) - bb / sqrt(2f)).toDouble()).toFloat()
        val S = Math.exp((l / sqrt(3f) - 2 * a / sqrt(6f)).toDouble()).toFloat()
        return floatArrayOf(4.4679f * L - 3.5873f * M + 0.1193f * S, -1.2186f * L + 2.3809f * M - 0.1624f * S, 0.0497f * L - 0.2439f * M + 1.2045f * S)
    }

    fun stats(img: Img): FloatArray {
        val step = max(1, img.px.size / 100_000)
        val sum = DoubleArray(3); val sq = DoubleArray(3); var n = 0
        var i = 0
        while (i < img.px.size) {
            val c = img.px[i]; i += step
            val v = lab(Tone.LIN[(c shr 16) and 0xFF], Tone.LIN[(c shr 8) and 0xFF], Tone.LIN[c and 0xFF])
            for (k in 0 until 3) { sum[k] += v[k]; sq[k] += v[k] * v[k] }; n++
        }
        return FloatArray(6) { k -> if (k < 3) (sum[k] / n).toFloat() else sqrt(max(1e-8, sq[k - 3] / n - (sum[k - 3] / n) * (sum[k - 3] / n))).toFloat() }
    }

    /** Table 3D (sRGB → sRGB) qui transporte les statistiques de [src] vers celles de [ref]. [strength] ∈ [0,1] sur la luminance. */
    fun lut(src: FloatArray, ref: FloatArray, n: Int = 17, lumaStrength: Float = 0.5f): FloatArray {
        val out = FloatArray(n * n * n * 3); var i = 0
        fun lin(s: Float) = if (s <= 0.04045f) s / 12.92f else Math.pow((s + 0.055) / 1.055, 2.4).toFloat()
        fun srgb(l: Float) = (if (l <= 0.0031308f) 12.92f * l else (1.055 * Math.pow(l.toDouble(), 1 / 2.4) - 0.055).toFloat()).coerceIn(0f, 1f)
        for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) {
            val v = lab(lin(r / (n - 1f)), lin(g / (n - 1f)), lin(b / (n - 1f)))
            for (k in 0 until 3) {
                val t = (v[k] - src[k]) / max(1e-4f, src[k + 3]) * ref[k + 3] + ref[k]
                v[k] = if (k == 0) v[k] + (t - v[k]) * lumaStrength else t
            }
            val o = rgb(v[0], v[1], v[2])
            out[i++] = srgb(o[0]); out[i++] = srgb(o[1]); out[i++] = srgb(o[2])
        }
        return out
    }
}

/**
 * Rafale : aligne plusieurs photos d'une même scène puis les combine.
 * MEDIAN efface ce qui bouge (passants), MEAN simule une pose longue et réduit le bruit, MAX garde les traînées de lumière,
 * BEST choisit la plus nette.
 */
object Stack {
    enum class Mode { MEDIAN, MEAN, MAX, BEST }

    private fun luma(img: Img, f: Int): Triple<FloatArray, Int, Int> {
        val w = max(1, img.w / f); val h = max(1, img.h / f)
        val o = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0; for (dy in 0 until f) for (dx in 0 until f) {
                val c = img.px[min(img.h - 1, y * f + dy) * img.w + min(img.w - 1, x * f + dx)]
                s += ((c shr 16) and 0xFF) * 54 + ((c shr 8) and 0xFF) * 183 + (c and 0xFF) * 19
            }
            o[y * w + x] = s / (256f * f * f)
        }
        return Triple(o, w, h)
    }

    private fun sad(a: FloatArray, b: FloatArray, w: Int, h: Int, dx: Int, dy: Int): Float {
        var s = 0f; var n = 0
        val m = max(abs(dx), abs(dy)) + 1
        var y = m; while (y < h - m) { var x = m; while (x < w - m) { s += abs(a[y * w + x] - b[(y + dy) * w + x + dx]); n++; x += 2 }; y += 2 }
        return if (n > 0) s / n else Float.MAX_VALUE
    }

    /** Décalage (dx, dy) en pixels tel que img(x+dx, y+dy) ≈ ref(x, y) ; recherche grossière puis affinée. */
    fun align(ref: Img, img: Img): Pair<Int, Int> {
        var f = 1; while (min(ref.w, ref.h) / (f * 2) >= 48) f *= 2
        var dx = 0; var dy = 0; var first = true
        while (f >= 1) {
            val (a, w, h) = luma(ref, f); val (b, _, _) = luma(img, f)
            val r = if (first) 6 else 2
            var best = Float.MAX_VALUE; var bx = dx; var by = dy
            for (yy in dy - r..dy + r) for (xx in dx - r..dx + r) { val s = sad(a, b, w, h, xx, yy); if (s < best) { best = s; bx = xx; by = yy } }
            dx = bx; dy = by; first = false
            if (f == 1) break
            f /= 2; dx *= 2; dy *= 2
        }
        return dx to dy
    }

    /** Netteté : variance du laplacien sur la luminance. */
    fun sharpness(img: Img): Float {
        val (l, w, h) = luma(img, max(1, min(img.w, img.h) / 600))
        var s = 0.0; var s2 = 0.0; var n = 0
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val v = 4 * l[y * w + x] - l[y * w + x - 1] - l[y * w + x + 1] - l[(y - 1) * w + x] - l[(y + 1) * w + x]
            s += v; s2 += v * v; n++
        }
        return if (n == 0) 0f else (s2 / n - (s / n) * (s / n)).toFloat()
    }

    fun combine(frames: List<Img>, mode: Mode, progress: (Float) -> Unit = {}): Img {
        require(frames.isNotEmpty())
        val ref = if (mode == Mode.BEST) return frames.maxBy { sharpness(it) } else frames[0]
        val w = ref.w; val h = ref.h
        val shifts = frames.mapIndexed { k, f -> progress(k / (frames.size + 1f)); if (k == 0) 0 to 0 else align(ref, f) }
        val out = Img(w, h)
        val n = frames.size
        Planes.rows(h) { y0, y1 ->
            val vals = Array(3) { IntArray(n) }
            for (y in y0 until y1) for (x in 0 until w) {
                for (k in 0 until n) {
                    val f = frames[k]; val (dx, dy) = shifts[k]
                    val c = f.px[(y + dy).coerceIn(0, f.h - 1) * f.w + (x + dx).coerceIn(0, f.w - 1)]
                    vals[0][k] = (c shr 16) and 0xFF; vals[1][k] = (c shr 8) and 0xFF; vals[2][k] = c and 0xFF
                }
                var o = 0xFF shl 24
                for (ch in 0 until 3) {
                    val a = vals[ch]
                    val v = when (mode) {
                        Mode.MEDIAN -> { a.sort(); if (n % 2 == 1) a[n / 2] else (a[n / 2 - 1] + a[n / 2]) / 2 }
                        Mode.MAX -> a.max()
                        else -> { var s = 0f; for (q in a) s += Tone.LIN[q]; Tone.enc(s / n) }
                    }
                    o = o or (v shl (16 - 8 * ch))
                }
                out.px[y * w + x] = o
            }
        }
        progress(1f)
        return out
    }
}

/** Préréglages intégrés (appliqués par-dessus les réglages actuels). */
object Presets {
    val builtIn: List<Pair<String, (Params) -> Unit>> = listOf(
        "Naturel" to { p -> p.vibrance = 12f; p.clarity = 6f; p.texture = 6f },
        "Vif" to { p -> p.vibrance = 30f; p.saturation = 8f; p.contrast = 15f; p.clarity = 10f; p.dehaze = 6f },
        "Doux" to { p -> p.contrast = -15f; p.highlights = -20f; p.shadows = 20f; p.clarity = -12f; p.vibrance = 5f },
        "Paysage" to { p -> p.dehaze = 15f; p.clarity = 18f; p.vibrance = 25f; p.highlights = -35f; p.shadows = 25f },
        "Portrait" to { p -> p.texture = -18f; p.clarity = -8f; p.temp = 6f; p.vibrance = 6f; p.hsl[1 * 3 + 1] = -8f; p.hsl[1 * 3 + 2] = 8f },
        "Nuit" to { p -> p.highlights = -40f; p.shadows = 15f; p.blacks = -10f; p.nrLuma = 30f; p.nrColor = 40f; p.temp = -8f },
        "Noir et blanc" to { p -> p.saturation = -100f; p.contrast = 20f; p.clarity = 12f; p.grain = 15f },
        "Film chaud" to { p -> p.temp = 14f; p.contrast = -6f; p.curves[0].apply { clear(); add(0f to 0.05f); add(0.5f to 0.5f); add(1f to 0.96f) }
            p.grade[0] = 200f; p.grade[1] = 12f; p.grade[6] = 40f; p.grade[7] = 14f; p.grain = 18f },
        "Cinéma" to { p -> p.grade[0] = 190f; p.grade[1] = 22f; p.grade[6] = 35f; p.grade[7] = 20f; p.contrast = 12f; p.saturation = -10f; p.vignette = -15f },
    )
}

/** Redressement automatique : angle dominant des contours presque horizontaux ou verticaux (±15°). */
object Horizon {
    fun estimate(img: Img, p: Params): Float {
        val g = Geometry.render(img, Params().apply { rot90 = p.rot90; flipH = p.flipH }, maxDim = 700)
        val w = g.w; val h = g.h
        val l = FloatArray(w * h) { val c = g.px[it]; (((c shr 16) and 0xFF) * 54 + ((c shr 8) and 0xFF) * 183 + (c and 0xFF) * 19) / 256f }
        val bins = DoubleArray(301)        // −15° … +15° par pas de 0,1°
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val gx = l[y * w + x + 1] - l[y * w + x - 1]; val gy = l[(y + 1) * w + x] - l[(y - 1) * w + x]
            val mag = gx * gx + gy * gy
            if (mag < 900f) continue
            // Angle du contour (perpendiculaire au gradient), ramené près de 0° ou de 90°.
            var a = Math.toDegrees(kotlin.math.atan2(gy.toDouble(), gx.toDouble())) + 90
            a = ((a % 90) + 90) % 90; if (a > 45) a -= 90
            if (abs(a) <= 15) bins[((a + 15) * 10).toInt().coerceIn(0, 300)] += sqrt(mag.toDouble())
        }
        // Lissage puis pic ; on ignore un pic trop faible ou déjà à 0°.
        val sm = DoubleArray(301) { i -> (-5..5).sumOf { k -> bins[(i + k).coerceIn(0, 300)] } }
        val best = sm.indices.maxBy { sm[it] }
        val a = best / 10f - 15f
        return if (sm[best] < sm[150] * 1.15) p.angle else -a
    }
}
