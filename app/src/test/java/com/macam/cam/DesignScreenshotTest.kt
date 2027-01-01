package com.macam.cam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Rendu réel de l'interface (moteur graphique natif d'Android via Robolectric), sans téléphone.
 * Les PNG sont écrits dans app/build/design/.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-port-xxhdpi")
class DesignScreenshotTest {

    private fun scene(name: String): Bitmap =
        javaClass.classLoader!!.getResourceAsStream(name).use { BitmapFactory.decodeStream(it) }

    private fun shoot(tab: Tab, sceneName: String, status: String, out: String) {
        val act = Robolectric.buildActivity(CameraActivity::class.java).setup().get()
        act.showDemo(tab, scene(sceneName), status)
        val root = act.window.decorView
        val w = 393 * 3; val h = 852 * 3
        root.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY))
        root.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val dir = File("build/design").apply { mkdirs() }
        File(dir, out).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun photo() = shoot(Tab.PHOTO, "scene_day.jpg", "HDR+", "1_photo.png")
    @Test fun night() = shoot(Tab.NIGHT, "scene_city.jpg", "Nuit · ne bougez pas · 3 s", "2_nuit.png")
    @Test fun video() = shoot(Tab.VIDEO, "scene_day.jpg", "4K30 HDR   ISO 100 · 1/60 · ∞", "3_video.png")
    @Test fun studio() {
        val act = Robolectric.buildActivity(com.macam.studio.StudioActivity::class.java).setup().get()
        val root = act.window.decorView
        val w = 393 * 3; val h = 852 * 3
        root.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY))
        root.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); root.draw(Canvas(bmp))
        File(File("build/design").apply { mkdirs() }, "5_atelier.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun editor(tab: String, out: String, setup: (com.macam.edit.Params) -> Unit) {
        val act = Robolectric.buildActivity(com.macam.edit.EditorActivity::class.java).setup().get()
        act.demo(scene("scene_day.jpg"), tab, setup)
        val root = act.window.decorView
        val w = 393 * 3; val h = 852 * 3
        root.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY))
        root.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); root.draw(Canvas(bmp))
        File(File("build/design").apply { mkdirs() }, out).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test fun editorLight() = editor("Lumière", "6_retouche.png") { it.exposure = .3f; it.shadows = 35f; it.highlights = -40f; it.vibrance = 20f }
    @Test fun editorMask() = editor("Masques", "7_masques.png") { it.masks += com.macam.edit.Mask(com.macam.edit.Mask.Type.LINEAR).apply {
        name = "Ciel"; x0 = .5f; y0 = 0f; x1 = .5f; y1 = .45f; local.exposure = -.6f; local.saturation = 25f } }
    @Test fun editorCurve() = editor("Courbe", "8_courbe.png") { it.curves[0].apply { clear(); add(0f to .04f); add(.25f to .2f); add(.75f to .82f); add(1f to 1f) } }
    @Test fun editorRetouch() = editor("Correcteur", "9_correcteur.png") { }
    private fun plain(cls: Class<out android.app.Activity>, out: String) {
        val act = Robolectric.buildActivity(cls).setup().get()
        val root = act.window.decorView
        val w = 393 * 3; val h = 852 * 3
        root.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY))
        root.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); root.draw(Canvas(bmp))
        File(File("build/design").apply { mkdirs() }, out).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test fun home() = plain(com.macam.home.HomeActivity::class.java, "0_accueil.png")
    @Test fun gallery() = plain(com.macam.home.GalleryActivity::class.java, "0_galerie.png")
    @Test fun portrait() = shoot(Tab.PORTRAIT, "scene_city.jpg", "Portrait (traitement du fabricant)", "4_portrait.png")
}
