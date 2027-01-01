package com.macam.edit

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class DevelopTest {
    private fun scene(w: Int = 160, h: Int = 120, seed: Int = 1): Img {
        val r = java.util.Random(seed.toLong())
        return Img(w, h, IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            val base = 40 + (x * 180 / w); val t = ((x / 8 + y / 8) % 2) * 30
            val c = (base + t + r.nextInt(5)).coerceIn(0, 255)
            (0xFF shl 24) or (c shl 16) or ((c * 9 / 10) shl 8) or (255 - c)
        })
    }
    private fun near(e: Int, a: Int, tol: Int) = assertTrue("attendu $e ±$tol, obtenu $a", abs(e - a) <= tol)
    private fun ch(c: Int, s: Int) = (c shr s) and 0xFF
    private fun maxDiff(a: Img, b: Img) = a.px.indices.maxOf { i -> maxOf(abs(ch(a.px[i], 16) - ch(b.px[i], 16)), abs(ch(a.px[i], 8) - ch(b.px[i], 8)), abs(ch(a.px[i], 0) - ch(b.px[i], 0))) }
    private fun meanLuma(a: Img) = a.px.map { (ch(it, 16) * 54 + ch(it, 8) * 183 + ch(it, 0) * 19) / 256.0 }.average()

    @Test fun neutralIsIdentity() {
        val s = scene(); val p = Params()
        assertTrue("géométrie neutre", maxDiff(s, Geometry.render(s, p)) == 0)
        assertTrue("développement neutre ≤ 1 niveau", maxDiff(s, Develop.render(s, p)) <= 1)
    }

    @Test fun exposureDoublesLight() {
        val s = Img(4, 4, IntArray(16) { (0xFF shl 24) or (100 shl 16) or (100 shl 8) or 100 })
        val o = Develop.render(s, Params().apply { exposure = 1f })
        val lin = Tone.LIN[ch(o.px[5], 16)] / Tone.LIN[100]
        assertEquals(2.0, lin.toDouble(), 0.06)
    }

    @Test fun slidersMoveInTheRightDirection() {
        val s = scene(); val m = meanLuma(s)
        assertTrue(meanLuma(Develop.render(s, Params().apply { shadows = 80f })) > m)
        assertTrue(meanLuma(Develop.render(s, Params().apply { highlights = -80f })) < m)
        assertTrue(meanLuma(Develop.render(s, Params().apply { blacks = -80f })) < m)
        val warm = Develop.render(s, Params().apply { temp = 60f })
        assertTrue(warm.px.map { ch(it, 16) - ch(it, 0) }.average() > s.px.map { ch(it, 16) - ch(it, 0) }.average())
        val bw = Develop.render(s, Params().apply { saturation = -100f })
        assertTrue(bw.px.all { abs(ch(it, 16) - ch(it, 0)) <= 2 })
    }

    @Test fun everyToolRunsWithoutCrash() {
        val s = scene()
        val p = Params().apply {
            exposure = .3f; contrast = 30f; highlights = -40f; shadows = 40f; whites = 10f; blacks = -10f; temp = 10f; tint = -5f
            vibrance = 20f; saturation = 10f; texture = 30f; clarity = 30f; dehaze = 30f; sharpen = 60f; sharpenMasking = 40f
            nrLuma = 40f; nrColor = 40f; distortion = 20f; defringe = 30f; vignette = -30f; grain = 30f; angle = 4f; rot90 = 1; flipH = true
            cropL = .1f; cropT = .1f; cropR = .9f; cropB = .8f; hsl[3] = 30f; hsl[16] = -50f; grade[1] = 30f; grade[7] = 20f
            curves[0].apply { clear(); add(0f to 0f); add(.3f to .25f); add(.7f to .78f); add(1f to 1f) }
            masks += Mask(Mask.Type.RADIAL).apply { local.exposure = 1f; local.blur = 60f }
            masks += Mask(Mask.Type.LINEAR).apply { x0 = .5f; y0 = 0f; x1 = .5f; y1 = .5f; local.temp = -30f; lumaOn = true; lumaMin = .5f }
            masks += Mask(Mask.Type.BRUSH).apply { strokes += floatArrayOf(.3f, .3f, .1f, 1f); colorOn = true; hue = 30f; local.saturation = 50f }
            spots += Spot(.5f, .5f, .6f, .5f, .03f)
            lut = ColorMatch.lut(ColorMatch.stats(s), ColorMatch.stats(scene(seed = 3))); lutSize = 17
        }
        val g = Geometry.render(s, p)
        near((0.7f * 160).toInt(), g.h, 1)   // quart de tour : largeur orientée = 120
        val o = Develop.render(g, p)
        assertEquals(g.w, o.w)
        // Aller-retour JSON sans perte.
        assertEquals(p.toJson().toString(), Params.fromJson(p.toJson()).toJson().toString())
    }

    @Test fun radialMaskIsLocal() {
        val s = Img(100, 100, IntArray(10000) { (0xFF shl 24) or (100 shl 16) or (100 shl 8) or 100 })
        val p = Params().apply { masks += Mask(Mask.Type.RADIAL).apply { x0 = .5f; y0 = .5f; x1 = .2f; y1 = .2f; feather = 20f; local.exposure = 1f } }
        val o = Develop.render(s, p)
        assertTrue(ch(o.px[50 * 100 + 50], 16) > 120)
        near(100, ch(o.px[5 * 100 + 5], 16), 1)
    }

    @Test fun curveIsMonotoneAndHitsPoints() {
        val pts = listOf(0f to 0f, .25f to .4f, .5f to .45f, 1f to 1f)
        val t = Curve.table(pts)
        for (i in 1 until t.size) assertTrue(t[i] >= t[i - 1] - 1e-5f)
        assertEquals(.4f, Curve.eval(pts, .25f), 1e-4f)
    }

    @Test fun healRemovesDot() {
        val s = Img(60, 60, IntArray(3600) { (0xFF shl 24) or (120 shl 16) or (120 shl 8) or 120 })
        for (y in 28..32) for (x in 28..32) s.px[y * 60 + x] = 0xFF000000.toInt()
        val (qx, qy) = Heal.autoSource(s, 30f, 30f, 5f)
        Heal.heal(s, 30f, 30f, qx, qy, 5f)
        near(120, ch(s.px[30 * 60 + 30], 16), 3)
    }

    @Test fun stackAlignsAndRemovesMovingObject() {
        val base = scene(200, 150, 7)
        fun shifted(dx: Int, dy: Int, blobX: Int): Img {
            val o = Img(200, 150)
            for (y in 0 until 150) for (x in 0 until 200) o.px[y * 200 + x] = base.px[(y - dy).coerceIn(0, 149) * 200 + (x - dx).coerceIn(0, 199)]
            for (y in 60..80) for (x in blobX..blobX + 15) o.px[y * 200 + x] = 0xFFFF0000.toInt()
            return o
        }
        val frames = listOf(shifted(0, 0, 20), shifted(3, -2, 80), shifted(-4, 1, 150))
        assertEquals(3 to -2, Stack.align(frames[0], frames[1]))
        val med = Stack.combine(frames, Stack.Mode.MEDIAN)
        // Là où l'objet rouge était dans l'image de référence, la médiane retrouve le fond.
        near(ch(base.px[70 * 200 + 25], 16), ch(med.px[70 * 200 + 25], 16), 6)
    }

    @Test fun colorMatchMovesStats() {
        val a = scene(seed = 1); val ref = Img(50, 50, IntArray(2500) { (0xFF shl 24) or (200 shl 16) or (120 shl 8) or 60 })
        val p = Params().apply { lut = ColorMatch.lut(ColorMatch.stats(a), ColorMatch.stats(ref)); lutSize = 17 }
        val o = Develop.render(a, p)
        assertTrue(o.px.map { ch(it, 16) - ch(it, 0) }.average() > a.px.map { ch(it, 16) - ch(it, 0) }.average() + 40)
    }

    @Test fun xmpRoundTrip() {
        val p = Params().apply { exposure = .7f; contrast = 22f; hsl[6] = -15f; grade[0] = 210f; grade[1] = 18f; temp = 12f
            curves[0].apply { clear(); add(0f to 0f); add(128 / 255f to 140 / 255f); add(1f to 1f) } }
        val q = Xmp.parse(Xmp.write(p, "Test"))
        assertEquals(.7f, q.exposure, 1e-3f); assertEquals(22f, q.contrast); assertEquals(-15f, q.hsl[6]); assertEquals(210f, q.grade[0])
        assertEquals(12f, q.temp); assertEquals(3, q.curves[0].size)
    }

    @Test fun autoToneBrightensDarkImage() {
        val dark = Img(80, 60, IntArray(4800) { i -> val v = 10 + (i % 80) / 2; (0xFF shl 24) or (v shl 16) or (v shl 8) or v })
        val p = Params(); Auto.tone(dark, p)
        assertTrue(p.exposure > 1f)
        assertTrue(meanLuma(Develop.render(dark, p)) > meanLuma(dark) * 2)
    }
}
