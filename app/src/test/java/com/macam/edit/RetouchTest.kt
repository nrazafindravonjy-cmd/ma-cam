package com.macam.edit

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RetouchTest {
    private fun ch(c: Int, s: Int) = (c shr s) and 0xFF
    private fun gray(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    private fun stripes(w: Int, h: Int) = Img(w, h, IntArray(w * h) { i -> gray(if ((i % w / 4) % 2 == 0) 60 else 180) })

    @Test fun inpaintRemovesObject() {
        val img = stripes(120, 90)
        for (y in 35..55) for (x in 50..70) img.px[y * 120 + x] = 0xFFFF0000.toInt()
        val mask = BooleanArray(120 * 90) { i -> val x = i % 120; val y = i / 120; x in 48..72 && y in 33..57 }
        Inpaint.fill(img, mask)
        // Plus de rouge, et la texture (rayures) est reconstituée plutôt que lissée en gris uniforme.
        val reds = (33..57).sumOf { y -> (48..72).count { x -> val c = img.px[y * 120 + x]; ch(c, 16) - ch(c, 8) > 40 } }
        assertEquals(0, reds)
        val vals = (48..72).map { x -> ch(img.px[45 * 120 + x], 8) }
        assertTrue("texture reconstituée", vals.max() - vals.min() > 60)
    }

    @Test fun hdrMergeKeepsBothEnds() {
        val w = 64; val h = 64
        // Sous-exposée : les hautes lumières (droite) sont lisibles ; surexposée : les ombres (gauche) le sont.
        val under = Img(w, h, IntArray(w * h) { i -> gray(if (i % w < 32) 5 else 120) })
        val over = Img(w, h, IntArray(w * h) { i -> gray(if (i % w < 32) 110 else 255) })
        val m = HdrMerge.merge(listOf(under, over))
        assertTrue(ch(m.px[32 * w + 5], 8) > 60)      // ombres débouchées
        assertTrue(ch(m.px[32 * w + 58], 8) < 200)    // hautes lumières non brûlées
    }

    @Test fun panoramaJoinsOverlappingShots() {
        val r = java.util.Random(3)
        val big = Img(300, 100, IntArray(300 * 100) { gray(40 + r.nextInt(180)) }).also { b -> val t = b.px.copyOf(); for (i in t.indices) b.px[i] = t[i] }
        // Texture lissée pour une corrélation stable.
        val sm = FloatArray(big.px.size) { ch(big.px[it], 8).toFloat() }.also { Planes.box(it, 300, 100, 2) }
        for (i in sm.indices) big.px[i] = gray(sm[i].toInt())
        fun crop(x0: Int) = Img(180, 100, IntArray(180 * 100) { i -> big.px[(i / 180) * 300 + x0 + i % 180] })
        val pano = Panorama.stitch(listOf(crop(0), crop(120)), fov = 1f)
        assertEquals(300f, pano.w.toFloat(), 8f)
    }

    @Test fun newToolsAreNeutralByDefaultAndRun() {
        val s = stripes(80, 60)
        val p = Params()
        assertTrue(Geometry.render(s, p).px.contentEquals(s.px))
        p.perspV = 30f; p.perspH = -20f; p.perspScale = 90f; p.lensVignette = 40f; p.bw = true; p.bwMix[0] = 50f
        p.calib[0] = 20f; p.calib[5] = -30f; p.calShadowTint = 20f; p.paramCurve[0] = -40f; p.paramCurve[3] = 30f
        p.redEyes += floatArrayOf(.5f, .5f, .05f); p.removals += floatArrayOf(.3f, .3f, .05f)
        p.masks += Mask(Mask.Type.ALL).apply { map = AutoMask.toBytes(AutoMask.sky(s)); mapW = 80; mapH = 60; local.dehaze = 30f; local.whites = 20f; local.noise = 40f }
        val o = Develop.render(Geometry.render(s, p), p)
        assertTrue(o.px.all { abs(ch(it, 16) - ch(it, 0)) <= 2 })   // noir et blanc
        assertEquals(p.toJson().toString(), Params.fromJson(p.toJson()).toJson().toString())
    }

    @Test fun redEyeRemovesRed() {
        val img = Img(40, 40, IntArray(1600) { 0xFFC83020.toInt() })
        RedEye.apply(img, Params().apply { redEyes += floatArrayOf(.5f, .5f, .3f) }, false)
        assertTrue(ch(img.px[20 * 40 + 20], 16) < 80)
    }

    @Test fun skyMaskFindsTopBlue() {
        val w = 100; val h = 80
        val img = Img(w, h, IntArray(w * h) { i -> if (i / w < 35) 0xFF7AAEE8.toInt() else if ((i % 7) < 3) 0xFF305020.toInt() else 0xFF607040.toInt() })
        val m = AutoMask.sky(img)
        assertTrue(m[10 * w + 50] > 0.7f); assertTrue(m[70 * w + 50] < 0.2f)
    }
}
