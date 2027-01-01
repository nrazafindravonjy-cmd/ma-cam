package com.macam.ui

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import android.widget.TextView

/**
 * Charte unique de Ma Cam, tirée du logo : orange (#FF8A2B → #F2550F) sur noir, texte blanc.
 * Épuré : pas de bordures ni de reflets, une seule couleur d'accent pour « actif ».
 */
object Theme {
    const val ORANGE = 0xFFFF6A1F.toInt()          // milieu du dégradé du logo
    const val ORANGE_LIGHT = 0xFFFF8A2B.toInt()
    const val ORANGE_DEEP = 0xFFF2550F.toInt()
    const val ON_ORANGE = 0xFFFFFFFF.toInt()
    const val BG = 0xFF000000.toInt()
    const val SURFACE = 0xFF151517.toInt()          // pastilles inactives
    const val TEXT = 0xFFFFFFFF.toInt()
    const val TEXT_2 = 0x99FFFFFF.toInt()           // texte secondaire
    const val TRACK = 0x33FFFFFF

    /** Pastille pleine, sans bordure. */
    fun pill(radiusPx: Float, color: Int) = GradientDrawable().apply { cornerRadius = radiusPx; setColor(color) }

    /** Bouton principal : dégradé du logo. */
    fun primary(radiusPx: Float) = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(ORANGE_LIGHT, ORANGE_DEEP)).apply { cornerRadius = radiusPx }

    fun tint(s: SeekBar) {
        s.progressTintList = ColorStateList.valueOf(ORANGE)
        s.thumbTintList = ColorStateList.valueOf(TEXT)
        s.progressBackgroundTintList = ColorStateList.valueOf(TRACK)
    }

    // ---- Typographie « Chambre noire » : Syne (titres, gras) + IBM Plex Mono (données, libellés) ----
    private var syne: Typeface? = null
    private var mono: Typeface? = null
    fun display(ctx: Context, weight: Int = 700): Typeface {
        val base = syne ?: runCatching { ctx.resources.getFont(com.macam.R.font.syne) }.getOrNull()?.also { syne = it } ?: return Typeface.DEFAULT_BOLD
        return Typeface.create(base, weight, false)
    }
    fun mono(ctx: Context): Typeface = mono ?: runCatching { ctx.resources.getFont(com.macam.R.font.plex_mono) }.getOrNull()?.also { mono = it } ?: Typeface.MONOSPACE

    /**
     * Applique la charte à tout l'écran, y compris aux vues ajoutées plus tard :
     * petits libellés en capitales → mono espacé ; titres/valeurs → Syne gras ; reste → Syne normal.
     */
    fun fonts(a: Activity) {
        val root = a.window.decorView
        val apply = { walk(root, a) }
        apply()
        root.viewTreeObserver.addOnGlobalLayoutListener { apply() }
    }
    private fun walk(v: View, ctx: Context) {
        if (v is TextView && v.getTag(com.macam.R.id.font_done) == null) {
            v.setTag(com.macam.R.id.font_done, true)
            val sp = v.textSize / ctx.resources.displayMetrics.scaledDensity
            val t = v.text?.toString().orEmpty()
            val caps = t.length > 1 && t.any { it.isLetter() } && t == t.uppercase()
            val wasBold = v.typeface?.isBold == true
            when {
                caps && sp <= 13f && v.compoundDrawablesRelative.all { it == null } && v !is android.widget.Button -> { v.typeface = mono(ctx); v.letterSpacing = 0.16f }
                wasBold || sp >= 18f -> v.typeface = display(ctx, 700)
                else -> v.typeface = display(ctx, 500)
            }
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i), ctx)
    }
}
