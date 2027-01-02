// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.common

import android.content.res.TypedArray
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.ImageView

/** How the keyboard is drawn, whatever its colors are. */
class KeyboardEffects(val isGlossy: Boolean, val hasStars: Boolean) {
    val isAny get() = isGlossy || hasStars
}

/** The colors that are necessary to draw the effects. */
class EffectPalette(val accent: Int, val glow: Int, val background: Int, val key: Int, val text: Int) {
    companion object {
        fun of(colors: Colors) = EffectPalette(
            accent = colors.get(ColorType.ACTION_KEY_BACKGROUND),
            glow = colors.get(ColorType.GESTURE_TRAIL),
            background = colors.get(ColorType.MAIN_BACKGROUND),
            key = colors.get(ColorType.KEY_BACKGROUND),
            text = colors.get(ColorType.KEY_TEXT),
        )
    }
}

/** Draws [effects] with the colors of [base]. Everything else is the same as in [base]. */
class EffectColors(
    private val base: Colors,
    val effects: KeyboardEffects,
    val palette: EffectPalette,
    private val hasOwnBackground: Boolean
) : Colors by base {
    override fun selectAndColorDrawable(attr: TypedArray, color: ColorType): Drawable = when (color) {
        ColorType.KEY_BACKGROUND, ColorType.FUNCTIONAL_KEY_BACKGROUND, ColorType.SPACE_BAR_BACKGROUND, ColorType.ACTION_KEY_BACKGROUND ->
            if (effects.isGlossy) GlossyKeyDrawable(palette) else base.selectAndColorDrawable(attr, color)
        else -> base.selectAndColorDrawable(attr, color)
    }

    override fun setBackground(view: View, color: ColorType) {
        // an image chosen by the user is more important
        if (color == ColorType.MAIN_BACKGROUND && effects.hasStars && !hasOwnBackground) view.background = StardustDrawable(palette)
        else base.setBackground(view, color)
    }

    // the glossy shift key has the accent color itself, so its icon must not
    override val accentShiftedIcon get() = !effects.isGlossy && base.accentShiftedIcon
    private fun adjust(color: ColorType) = if (color == ColorType.SHIFT_KEY_ICON && effects.isGlossy) ColorType.KEY_ICON else color
    override fun get(color: ColorType) = base.get(adjust(color))
    override fun setColor(drawable: Drawable, color: ColorType) = base.setColor(drawable, adjust(color))
    override fun setColor(view: ImageView, color: ColorType) = base.setColor(view, adjust(color))
}
