package com.macam.ui

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.widget.SeekBar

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
}
