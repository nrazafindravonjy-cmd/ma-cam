package com.macam.edit

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Cartes de masque automatiques, stockées en basse définition sur le cadre redressé. */
object AutoMask {
    fun sample(m: ByteArray, w: Int, h: Int, u: Float, v: Float): Float {
        val fx = (u * w - 0.5f).coerceIn(0f, w - 1f); val fy = (v * h - 0.5f).coerceIn(0f, h - 1f)
        val x0 = fx.toInt(); val y0 = fy.toInt(); val x1 = min(x0 + 1, w - 1); val y1 = min(y0 + 1, h - 1)
        fun at(x: Int, y: Int) = (m[y * w + x].toInt() and 0xFF) / 255f
        val ax = fx - x0; val ay = fy - y0
        val a = at(x0, y0) + (at(x1, y0) - at(x0, y0)) * ax; val b = at(x0, y1) + (at(x1, y1) - at(x0, y1)) * ax
        return a + (b - a) * ay
    }

    fun toBytes(v: FloatArray) = ByteArray(v.size) { (v[it].coerceIn(0f, 1f) * 255 + 0.5f).toInt().toByte() }

    /**
     * Ciel : pixels lumineux, bleutés ou neutres, peu texturés et reliés au bord supérieur.
     * [img] = cadre redressé complet (réduit). Renvoie une carte de même taille.
     */
    fun sky(img: Img): FloatArray {
        val w = img.w; val h = img.h; val n = w * h
        val l = FloatArray(n); val score = FloatArray(n)
        for (i in 0 until n) { val c = img.px[i]; l[i] = (((c shr 16) and 0xFF) * 54 + ((c shr 8) and 0xFF) * 183 + (c and 0xFF) * 19) / (256f * 255f) }
        val mean = l.copyOf().also { Planes.box(it, w, h, 2) }
        val sq = FloatArray(n) { l[it] * l[it] }.also { Planes.box(it, w, h, 2) }
        for (i in 0 until n) {
            val c = img.px[i]; val r = ((c shr 16) and 0xFF) / 255f; val b = (c and 0xFF) / 255f
            val tex = sqrt(max(0f, sq[i] - mean[i] * mean[i]))
            val blue = Tone.ss(-0.05f, 0.12f, b - r)
            val bright = Tone.ss(0.35f, 0.7f, l[i])
            val smooth = 1 - Tone.ss(0.02f, 0.07f, tex)
            score[i] = smooth * max(blue * Tone.ss(0.2f, 0.45f, l[i]), bright * (1 - Tone.ss(0.08f, 0.25f, r - b)))
        }
        // Croissance depuis le haut : seules les zones reliées au bord supérieur sont du ciel.
        val sky = BooleanArray(n); val q = ArrayDeque<Int>()
        for (x in 0 until w) if (score[x] > 0.5f) { sky[x] = true; q.add(x) }
        while (q.isNotEmpty()) {
            val i = q.removeFirst(); val x = i % w; val y = i / w
            for ((dx, dy) in arrayOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)) {
                val nx = x + dx; val ny = y + dy; if (nx !in 0 until w || ny !in 0 until h) continue
                val j = ny * w + nx; if (!sky[j] && score[j] > 0.45f) { sky[j] = true; q.add(j) }
            }
        }
        val out = FloatArray(n) { if (sky[it]) 1f else 0f }
        Planes.box(out, w, h, max(1, w / 150)); Planes.box(out, w, h, max(1, w / 150))
        // Bord affiné : on reprend la vraisemblance locale pour suivre la ligne d'horizon et les branches.
        for (i in 0 until n) out[i] = (out[i] * (0.5f + score[i])).coerceIn(0f, 1f)
        return out
    }
}

/** Correction des yeux rouges : désature le rouge dominant dans un cercle. */
object RedEye {
    fun apply(img: Img, p: Params, full: Boolean) {
        val L = if (full) 0f else p.cropL; val T = if (full) 0f else p.cropT
        val R = if (full) 1f else p.cropR; val B = if (full) 1f else p.cropB
        val sx = img.w / (R - L); val sy = img.h / (B - T)
        for (e in p.redEyes) {
            val cx = (e[0] - L) * sx; val cy = (e[1] - T) * sy; val r = max(2f, e[2] * sx)
            val ri = r.toInt() + 1
            for (dy in -ri..ri) for (dx in -ri..ri) {
                val x = (cx + dx).toInt(); val y = (cy + dy).toInt()
                if (x !in 0 until img.w || y !in 0 until img.h) continue
                val d = sqrt((dx * dx + dy * dy).toFloat()); val wgt = 1 - Tone.ss(r * 0.7f, r, d)
                if (wgt <= 0f) continue
                val c = img.px[y * img.w + x]
                val rr = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
                val redness = Tone.ss(1.2f, 1.8f, rr / (max(g, b) + 1f)) * Tone.ss(40f, 80f, rr.toFloat())
                val k = wgt * redness; if (k <= 0f) continue
                val nr = ((g + b) / 2 * 0.9f).toInt()
                val o = (rr + (nr - rr) * k).toInt().coerceIn(0, 255)
                val dark = 1 - 0.25f * k
                img.px[y * img.w + x] = (0xFF shl 24) or (o shl 16) or ((g * dark).toInt() shl 8) or (b * dark).toInt()
            }
        }
    }
}

/**
 * Suppression d'objets par remplissage intelligent : comble la zone peinte avec des morceaux de l'image
 * qui lui ressemblent (PatchMatch + vote, précédé d'un remplissage lisse par pyramide).
 */
object Inpaint {
    private var cacheKey = ""; private var cacheIdx = IntArray(0); private var cacheVal = IntArray(0)

    fun apply(img: Img, p: Params, full: Boolean) {
        val L = if (full) 0f else p.cropL; val T = if (full) 0f else p.cropT
        val R = if (full) 1f else p.cropR; val B = if (full) 1f else p.cropB
        val sx = img.w / (R - L); val sy = img.h / (B - T)
        var sum = 0L; var k = 0; while (k < img.px.size) { sum = sum * 31 + img.px[k]; k += 997 }
        val key = "${img.w}x${img.h}:$sum:$L,$T,$R,$B:" + p.removals.joinToString(";") { it.joinToString(",") }
        synchronized(this) {
            if (key == cacheKey) { for (i in cacheIdx.indices) img.px[cacheIdx[i]] = cacheVal[i]; return }
        }
        val mask = BooleanArray(img.w * img.h)
        for (s in p.removals) {
            val cx = (s[0] - L) * sx; val cy = (s[1] - T) * sy; val r = max(1.5f, s[2] * sx)
            val ri = r.toInt() + 1
            for (dy in -ri..ri) for (dx in -ri..ri) {
                val x = (cx + dx).toInt(); val y = (cy + dy).toInt()
                if (x in 0 until img.w && y in 0 until img.h && dx * dx + dy * dy <= r * r) mask[y * img.w + x] = true
            }
        }
        val before = img.px.copyOf()
        fill(img, mask)
        val idx = ArrayList<Int>(); for (i in img.px.indices) if (img.px[i] != before[i]) idx += i
        synchronized(this) { cacheKey = key; cacheIdx = idx.toIntArray(); cacheVal = IntArray(cacheIdx.size) { img.px[cacheIdx[it]] } }
    }

    /** Remplit les pixels de [mask] (true = à remplacer). */
    fun fill(img: Img, mask: BooleanArray) {
        val w = img.w; val h = img.h
        var x0 = w; var y0 = h; var x1 = -1; var y1 = -1
        for (y in 0 until h) for (x in 0 until w) if (mask[y * w + x]) { x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y) }
        if (x1 < 0) return
        val m = max(24, max(x1 - x0, y1 - y0) * 2)
        val rx0 = max(0, x0 - m); val ry0 = max(0, y0 - m); val rx1 = min(w - 1, x1 + m); val ry1 = min(h - 1, y1 + m)
        val RW = rx1 - rx0 + 1; val RH = ry1 - ry0 + 1
        val f = max(1, (max(RW, RH) + 359) / 360)          // travail en basse définition (≤ 360 px)
        val gw = (RW + f - 1) / f; val gh = (RH + f - 1) / f
        val ch = Array(3) { FloatArray(gw * gh) }; val gm = BooleanArray(gw * gh); val cnt = IntArray(gw * gh)
        for (y in 0 until RH) for (x in 0 until RW) {
            val i = (y / f) * gw + x / f; val si = (y + ry0) * w + x + rx0
            if (mask[si]) { gm[i] = true; continue }
            val c = img.px[si]; ch[0][i] += ((c shr 16) and 0xFF).toFloat(); ch[1][i] += ((c shr 8) and 0xFF).toFloat(); ch[2][i] += (c and 0xFF).toFloat(); cnt[i]++
        }
        for (i in cnt.indices) if (cnt[i] > 0) for (c in 0 until 3) ch[c][i] /= cnt[i]
        for (i in gm.indices) if (cnt[i] == 0) gm[i] = true
        pushPull(ch, gm, gw, gh)
        patchMatch(ch, gm, gw, gh)
        // Retour en pleine définition, avec un léger fondu au bord de la zone.
        for (y in 0 until RH) for (x in 0 until RW) {
            val si = (y + ry0) * w + x + rx0
            if (!mask[si]) continue
            val fx = ((x + 0.5f) / f - 0.5f).coerceIn(0f, gw - 1f); val fy = ((y + 0.5f) / f - 0.5f).coerceIn(0f, gh - 1f)
            val ix = fx.toInt(); val iy = fy.toInt(); val jx = min(ix + 1, gw - 1); val jy = min(iy + 1, gh - 1); val ax = fx - ix; val ay = fy - iy
            var o = 0xFF shl 24
            for (c in 0 until 3) {
                val a = ch[c][iy * gw + ix] + (ch[c][iy * gw + jx] - ch[c][iy * gw + ix]) * ax
                val b = ch[c][jy * gw + ix] + (ch[c][jy * gw + jx] - ch[c][jy * gw + ix]) * ax
                o = o or ((a + (b - a) * ay + 0.5f).toInt().coerceIn(0, 255) shl (16 - 8 * c))
            }
            img.px[si] = o
        }
    }

    /** Remplissage lisse : moyenne des pixels connus, propagée par une pyramide. */
    private fun pushPull(ch: Array<FloatArray>, m: BooleanArray, w: Int, h: Int) {
        if (w <= 1 && h <= 1) return
        val cw = (w + 1) / 2; val chh = (h + 1) / 2
        val cc = Array(3) { FloatArray(cw * chh) }; val cm = BooleanArray(cw * chh) { true }; val n = IntArray(cw * chh)
        for (y in 0 until h) for (x in 0 until w) { val i = y * w + x; if (m[i]) continue
            val j = (y / 2) * cw + x / 2; for (c in 0 until 3) cc[c][j] += ch[c][i]; n[j]++ }
        for (j in n.indices) if (n[j] > 0) { for (c in 0 until 3) cc[c][j] /= n[j]; cm[j] = false }
        if (cm.any { it } && (cw > 1 || chh > 1)) pushPull(cc, cm, cw, chh)
        for (y in 0 until h) for (x in 0 until w) { val i = y * w + x; if (!m[i]) continue
            val j = (y / 2) * cw + x / 2; for (c in 0 until 3) ch[c][i] = cc[c][j] }
    }

    private fun patchMatch(ch: Array<FloatArray>, hole: BooleanArray, w: Int, h: Int) {
        val r = 3
        // Sources valides : patchs entièrement connus.
        val valid = BooleanArray(w * h)
        val srcList = ArrayList<Int>()
        for (y in r until h - r) for (x in r until w - r) {
            var ok = true
            loop@ for (dy in -r..r) for (dx in -r..r) if (hole[(y + dy) * w + x + dx]) { ok = false; break@loop }
            if (ok) { valid[y * w + x] = true; srcList += y * w + x }
        }
        if (srcList.isEmpty()) return
        val targets = ArrayList<Int>()
        for (i in hole.indices) if (hole[i]) targets += i
        val rnd = java.util.Random(7)
        val nnf = IntArray(w * h) { -1 }
        for (t in targets) nnf[t] = srcList[rnd.nextInt(srcList.size)]
        fun dist(t: Int, s: Int, best: Float): Float {
            val tx = t % w; val ty = t / w; val sx = s % w; val sy = s / w
            var d = 0f
            for (dy in -r..r) { val yy = (ty + dy).coerceIn(0, h - 1); val ys = sy + dy
                for (dx in -r..r) { val ti = yy * w + (tx + dx).coerceIn(0, w - 1); val si = ys * w + sx + dx
                    for (c in 0 until 3) { val e = ch[c][ti] - ch[c][si]; d += e * e } }
                if (d > best) return d }
            return d
        }
        val cost = FloatArray(w * h)
        repeat(3) { em ->
            for (t in targets) cost[t] = dist(t, nnf[t], Float.MAX_VALUE)
            repeat(4) { it2 ->
                val fwd = it2 % 2 == 0
                val order = if (fwd) targets else targets.asReversed()
                for (t in order) {
                    val tx = t % w; val ty = t / w; val st = if (fwd) -1 else 1
                    // Propagation depuis les voisins déjà traités.
                    for ((nx, ny) in arrayOf(tx + st to ty, tx to ty + st)) {
                        if (nx !in 0 until w || ny !in 0 until h) continue
                        val nb = nnf[ny * w + nx]; if (nb < 0) continue
                        val cand = nb - st * (if (nx != tx) 1 else w)
                        if (cand in valid.indices && valid[cand]) { val d = dist(t, cand, cost[t]); if (d < cost[t]) { cost[t] = d; nnf[t] = cand } }
                    }
                    // Recherche aléatoire à rayon décroissant.
                    var rad = max(w, h)
                    val bx = nnf[t] % w; val by = nnf[t] / w
                    while (rad >= 1) {
                        val cx = (bx + rnd.nextInt(2 * rad + 1) - rad).coerceIn(r, w - r - 1); val cy = (by + rnd.nextInt(2 * rad + 1) - rad).coerceIn(r, h - r - 1)
                        val cand = cy * w + cx
                        if (valid[cand]) { val d = dist(t, cand, cost[t]); if (d < cost[t]) { cost[t] = d; nnf[t] = cand } }
                        rad /= 2
                    }
                }
            }
            // Vote : chaque pixel du trou prend la moyenne des patchs qui le recouvrent.
            val acc = Array(3) { FloatArray(w * h) }; val wt = FloatArray(w * h)
            for (t in targets) {
                val s = nnf[t]; val tx = t % w; val ty = t / w; val sx = s % w; val sy = s / w
                val wgt = 1f / (1f + cost[t] / (49f * 100f))
                for (dy in -r..r) for (dx in -r..r) {
                    val x = tx + dx; val y = ty + dy; if (x !in 0 until w || y !in 0 until h) continue
                    val i = y * w + x; if (!hole[i]) continue
                    val si = (sy + dy) * w + sx + dx
                    for (c in 0 until 3) acc[c][i] += ch[c][si] * wgt; wt[i] += wgt
                }
            }
            for (t in targets) if (wt[t] > 0) for (c in 0 until 3) ch[c][t] = acc[c][t] / wt[t]
        }
    }
}

/**
 * Fusion HDR de photos à expositions différentes (fusion d'expositions de Mertens) :
 * chaque pixel privilégie les images où il est bien exposé, contrasté et coloré ; mélange par pyramides laplaciennes.
 */
object HdrMerge {
    fun merge(frames: List<Img>): Img {
        val w = frames[0].w; val h = frames[0].h; val n = w * h
        val ws = frames.map { f ->
            FloatArray(n) { i ->
                val c = f.px[i]; val r = ((c shr 16) and 0xFF) / 255f; val g = ((c shr 8) and 0xFF) / 255f; val b = (c and 0xFF) / 255f
                val m = (r + g + b) / 3; val sat = sqrt(((r - m) * (r - m) + (g - m) * (g - m) + (b - m) * (b - m)) / 3)
                fun we(v: Float) = kotlin.math.exp(-((v - 0.5f) * (v - 0.5f)) / 0.08f)
                val x = i % w; val y = i / w
                fun lum(xx: Int, yy: Int) = f.px[yy.coerceIn(0, h - 1) * w + xx.coerceIn(0, w - 1)].let { (((it shr 16) and 0xFF) + ((it shr 8) and 0xFF) + (it and 0xFF)) / 765f }
                val lap = abs(4 * lum(x, y) - lum(x - 1, y) - lum(x + 1, y) - lum(x, y - 1) - lum(x, y + 1))
                (we(r) * we(g) * we(b)) * (0.2f + sat) * (0.2f + lap) + 1e-6f
            }
        }
        for (i in 0 until n) { var s = 0f; for (k in ws.indices) s += ws[k][i]; for (k in ws.indices) ws[k][i] /= s }
        val levels = max(1, (kotlin.math.ln(min(w, h).toDouble()) / kotlin.math.ln(2.0)).toInt() - 3)
        val out = Array(3) { FloatArray(n) }
        // Pyramides : laplacienne de chaque image × gaussienne de son poids.
        val accPyr = Array(3) { arrayOfNulls<Level>(levels) }
        for (k in frames.indices) {
            val gW = gaussPyr(Level(w, h, ws[k]), levels)
            for (c in 0 until 3) {
                val img = FloatArray(n) { i -> ((frames[k].px[i] shr (16 - 8 * c)) and 0xFF) / 255f }
                val lp = lapPyr(Level(w, h, img), levels)
                for (l in 0 until levels) {
                    val a = accPyr[c][l] ?: Level(lp[l].w, lp[l].h, FloatArray(lp[l].v.size)).also { accPyr[c][l] = it }
                    for (i in a.v.indices) a.v[i] += lp[l].v[i] * gW[l].v[i]
                }
            }
        }
        for (c in 0 until 3) {
            var cur = accPyr[c][levels - 1]!!
            for (l in levels - 2 downTo 0) { val up = upsample(cur, accPyr[c][l]!!.w, accPyr[c][l]!!.h); for (i in up.v.indices) up.v[i] += accPyr[c][l]!!.v[i]; cur = up }
            System.arraycopy(cur.v, 0, out[c], 0, n)
        }
        return Img(w, h, IntArray(n) { i -> (0xFF shl 24) or ((out[0][i] * 255).toInt().coerceIn(0, 255) shl 16) or ((out[1][i] * 255).toInt().coerceIn(0, 255) shl 8) or (out[2][i] * 255).toInt().coerceIn(0, 255) })
    }

    class Level(val w: Int, val h: Int, val v: FloatArray)

    private fun down(a: Level): Level {
        val b = a.v.copyOf(); Planes.box(b, a.w, a.h, 1)
        val w = (a.w + 1) / 2; val h = (a.h + 1) / 2
        return Level(w, h, FloatArray(w * h) { i -> b[min(a.h - 1, (i / w) * 2) * a.w + min(a.w - 1, (i % w) * 2)] })
    }

    private fun upsample(a: Level, w: Int, h: Int): Level {
        val o = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val fx = ((x - 0.5f) / 2).coerceIn(0f, a.w - 1f); val fy = ((y - 0.5f) / 2).coerceIn(0f, a.h - 1f)
            val x0 = fx.toInt(); val y0 = fy.toInt(); val x1 = min(x0 + 1, a.w - 1); val y1 = min(y0 + 1, a.h - 1); val ax = fx - x0; val ay = fy - y0
            val t = a.v[y0 * a.w + x0] + (a.v[y0 * a.w + x1] - a.v[y0 * a.w + x0]) * ax
            val bt = a.v[y1 * a.w + x0] + (a.v[y1 * a.w + x1] - a.v[y1 * a.w + x0]) * ax
            o[y * w + x] = t + (bt - t) * ay
        }
        return Level(w, h, o)
    }

    private fun gaussPyr(a: Level, n: Int): List<Level> { val l = arrayListOf(a); repeat(n - 1) { l += down(l.last()) }; return l }
    private fun lapPyr(a: Level, n: Int): List<Level> {
        val g = gaussPyr(a, n)
        return List(n) { i -> if (i == n - 1) g[i] else { val up = upsample(g[i + 1], g[i].w, g[i].h); Level(g[i].w, g[i].h, FloatArray(g[i].v.size) { k -> g[i].v[k] - up.v[k] }) } }
    }
}

/**
 * Panorama horizontal : projection cylindrique, alignement par translation entre voisines, fondu sur le recouvrement.
 * [fov] : champ horizontal d'une photo, en degrés.
 */
object Panorama {
    fun stitch(frames: List<Img>, fov: Float = 70f): Img {
        val cyl = frames.map { cylinder(it, fov) }
        val offs = ArrayList<Pair<Int, Int>>().apply { add(0 to 0) }
        for (k in 1 until cyl.size) {
            val (dx, dy) = pairShift(cyl[k - 1], cyl[k])
            offs += (offs.last().first + dx) to (offs.last().second + dy)
        }
        val minY = offs.minOf { it.second }; val maxY = offs.maxOf { it.second }
        val w = offs.last().first + cyl.last().w; val h0 = cyl[0].h
        val h = h0 - (maxY - minY)
        val acc = Array(3) { FloatArray(w * h) }; val wt = FloatArray(w * h)
        cyl.forEachIndexed { k, im ->
            val (ox, oy) = offs[k]
            for (y in 0 until h) for (x in 0 until im.w) {
                val sy = y + maxY - oy; if (sy !in 0 until im.h) continue
                val c = im.px[sy * im.w + x]; if ((c ushr 24) == 0) continue
                val X = ox + x; if (X !in 0 until w) continue
                val fw = min(x + 1, im.w - x).toFloat()           // poids : fondu vers les bords de chaque photo
                val i = y * w + X
                for (ch in 0 until 3) acc[ch][i] += Tone.LIN[(c shr (16 - 8 * ch)) and 0xFF] * fw
                wt[i] += fw
            }
        }
        return Img(w, h, IntArray(w * h) { i -> if (wt[i] == 0f) 0xFF000000.toInt() else (0xFF shl 24) or (Tone.enc(acc[0][i] / wt[i]) shl 16) or (Tone.enc(acc[1][i] / wt[i]) shl 8) or Tone.enc(acc[2][i] / wt[i]) })
    }

    private fun cylinder(img: Img, fov: Float): Img {
        val w = img.w; val h = img.h; val f = w / 2f / kotlin.math.tan(Math.toRadians(fov / 2.0)).toFloat()
        val o = Img(w, h)
        for (y in 0 until h) for (x in 0 until w) {
            val th = (x - w / 2f) / f; val sx = f * kotlin.math.tan(th) + w / 2f; val sy = (y - h / 2f) / kotlin.math.cos(th) + h / 2f
            o.px[y * w + x] = if (sx < 0 || sx >= w || sy < 0 || sy >= h) 0 else img.px[sy.toInt() * w + sx.toInt()]
        }
        return o
    }

    /** Décalage (dx, dy) de [b] par rapport à [a] : b commence dx pixels après le début de a. */
    private fun pairShift(a: Img, b: Img): Pair<Int, Int> {
        val f = max(1, a.w / 200)
        fun small(m: Img): Triple<FloatArray, Int, Int> { val w = m.w / f; val h = m.h / f
            return Triple(FloatArray(w * h) { i -> val c = m.px[(i / w) * f * m.w + (i % w) * f]; if ((c ushr 24) == 0) -1f else (((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF)) / 765f }, w, h) }
        val (la, w, h) = small(a); val (lb, _, _) = small(b)
        var best = Float.MAX_VALUE; var bx = w / 2; var by = 0
        for (dx in w / 5..w * 9 / 10) for (dy in -h / 10..h / 10) {
            var s = 0f; var n = 0
            var y = h / 8; while (y < h * 7 / 8) { var x = dx; while (x < w) {
                val yb = y - dy; if (yb in 0 until h) { val va = la[y * w + x]; val vb = lb[yb * w + x - dx]; if (va >= 0 && vb >= 0) { s += abs(va - vb); n++ } }
                x += 2 }; y += 2 }
            if (n > 50 && s / n < best) { best = s / n; bx = dx; by = dy }
        }
        return bx * f to by * f
    }
}

/** Redressement automatique des verticales (perspective) : rend verticaux les contours presque verticaux. */
object Upright {
    fun vertical(img: Img, p: Params): Float {
        val g = Geometry.render(img, Params().apply { rot90 = p.rot90; flipH = p.flipH; angle = p.angle }, maxDim = 600)
        val w = g.w; val h = g.h; val cx = w / 2f; val cy = h / 2f
        val l = FloatArray(w * h) { val c = g.px[it]; (((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF)) / 3f }
        val pts = ArrayList<FloatArray>()
        for (y in 2 until h - 2 step 2) for (x in 2 until w - 2 step 2) {
            val gx = l[y * w + x + 1] - l[y * w + x - 1]; val gy = l[(y + 1) * w + x] - l[(y - 1) * w + x]
            val mag = sqrt(gx * gx + gy * gy); if (mag < 40f) continue
            val ex = -gy / mag; val ey = gx / mag                      // direction du contour
            if (abs(ex) > 0.34f) continue                              // presque vertical (±20°)
            pts += floatArrayOf((x - cx) / cx, (y - cy) / cy, ex * cy / cx, ey, mag)
        }
        if (pts.size < 50) return p.perspV
        // Cadre redressé → source : (nx, ny)/w, w = 1 + g·ny. Inverse : ny = sy/(1 − g·sy), nx = sx/(1 − g·sy).
        var bestG = 0f; var bestC = Double.MAX_VALUE
        var gg = -0.5f
        while (gg <= 0.5f) {
            var c = 0.0
            for (q in pts) {
                fun inv(sx: Float, sy: Float): Pair<Float, Float> { val d = 1 - gg * sy; return sx / d to sy / d }
                val (ax, ay) = inv(q[0], q[1]); val (bx, by) = inv(q[0] + q[2] * 0.02f, q[1] + q[3] * 0.02f)
                val ang = kotlin.math.atan2((bx - ax) * cx, (by - ay) * cy)
                val a = if (ang > Math.PI / 2) ang - Math.PI else if (ang < -Math.PI / 2) ang + Math.PI else ang.toDouble()
                c += min(a * a, 0.04) * q[4]
            }
            if (c < bestC) { bestC = c; bestG = gg }
            gg += 0.01f
        }
        return (bestG / 0.4f * 100).coerceIn(-100f, 100f)
    }
}
