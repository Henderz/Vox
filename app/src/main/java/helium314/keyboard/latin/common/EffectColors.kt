// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.common

import android.content.res.TypedArray
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.ImageView
import androidx.core.graphics.ColorUtils

/** How the keyboard is drawn, whatever its colors are. */
class KeyboardEffects(val isGlossy: Boolean, val hasStars: Boolean) {
    val isAny get() = isGlossy || hasStars
}

/**
 * The colors that are necessary to draw the effects. They are changed where the colors of a theme would be hard to read or to see
 * with the effects, which can happen with custom and dynamic colors. [key] is the glass of keys, [pressed] the light in it.
 */
class EffectPalette(val accent: Int, val glow: Int, val background: Int, val key: Int, val pressed: Int, val text: Int) {
    /** The darker part of the glass. The background of some themes is brighter than their keys. */
    val glassEnd get() = if (ColorUtils.calculateLuminance(background) < ColorUtils.calculateLuminance(key)) background
        else ColorUtils.blendARGB(key, Color.BLACK, 0.3f)

    companion object {
        /** For normal text on keys. */
        private const val TEXT_CONTRAST = 7.0
        private const val PRESSED_CONTRAST = 4.0
        private const val GLOW_CONTRAST = 3.0
        /** For icons and other large things. */
        const val LARGE_CONTRAST = 3.0

        fun of(colors: Colors): EffectPalette {
            val text = opaque(colors.get(ColorType.KEY_TEXT))
            val background = opaque(colors.get(ColorType.MAIN_BACKGROUND))
            val accent = opaque(colors.get(ColorType.ACTION_KEY_BACKGROUND))
            return EffectPalette(
                accent = accent,
                glow = adjust(opaque(colors.get(ColorType.GESTURE_TRAIL)), Color.WHITE) { contrast(it, background) >= GLOW_CONTRAST },
                background = background,
                key = adjust(opaque(colors.get(ColorType.KEY_BACKGROUND)), Color.BLACK) { contrast(text, it) >= TEXT_CONTRAST },
                pressed = adjust(accent, Color.BLACK) { contrast(text, it) >= PRESSED_CONTRAST },
                text = text
            )
        }

        /** Only dark themes can have effects at the moment. */
        fun isDark(colors: Colors) =
            ColorUtils.calculateLuminance(opaque(colors.get(ColorType.KEY_TEXT))) > ColorUtils.calculateLuminance(opaque(colors.get(ColorType.MAIN_BACKGROUND)))

        /** Moves [color] to [target] only as far as necessary. */
        private fun adjust(color: Int, target: Int, isGood: (Int) -> Boolean): Int =
            (0..20).map { ColorUtils.blendARGB(color, target, it / 20f) }.let { all -> all.firstOrNull(isGood) ?: all.last() }

        internal fun contrast(color: Int, background: Int) = ColorUtils.calculateContrast(opaque(color), opaque(background))
        private fun opaque(color: Int) = ColorUtils.setAlphaComponent(color, 255)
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
        when {
            !effects.hasStars || hasOwnBackground -> base.setBackground(view, color)
            color == ColorType.MAIN_BACKGROUND -> view.background = StardustDrawable(palette)
            // this color can be chosen separately in custom themes, and would hide the stars
            color == ColorType.STRIP_BACKGROUND && base is AllColors -> view.setBackgroundColor(Color.TRANSPARENT)
            else -> base.setBackground(view, color)
        }
    }

    /** For what is on the keys with the accent color, null if the normal color is fine. */
    fun getColorOnAccent(normal: ColorType): Int? {
        if (!effects.isGlossy) return null
        fun isGood(color: Int) = EffectPalette.contrast(color, palette.accent) >= EffectPalette.LARGE_CONTRAST
        if (isGood(get(normal))) return null
        return if (isGood(Color.WHITE)) Color.WHITE else Color.rgb(20, 20, 20)
    }

    // the glossy shift key has the accent color itself, so its icon must not
    override val accentShiftedIcon get() = !effects.isGlossy && base.accentShiftedIcon
    private fun adjust(color: ColorType) = if (color == ColorType.SHIFT_KEY_ICON && effects.isGlossy) ColorType.KEY_ICON else color
    override fun setColor(view: ImageView, color: ColorType) = base.setColor(view, adjust(color))

    // these colors can be chosen for another key color, but all glossy keys have the same
    override fun get(color: ColorType): Int {
        val normal = base.get(adjust(color))
        return if (isHardToRead(adjust(color), normal)) palette.text else normal
    }

    override fun setColor(drawable: Drawable, color: ColorType) {
        if (isHardToRead(adjust(color), base.get(adjust(color))))
            drawable.colorFilter = PorterDuffColorFilter(palette.text, PorterDuff.Mode.MULTIPLY)
        else base.setColor(drawable, adjust(color))
    }

    private fun isHardToRead(type: ColorType, color: Int) = effects.isGlossy && type in ON_KEYS
        && EffectPalette.contrast(color, palette.key) < EffectPalette.LARGE_CONTRAST

    private companion object {
        val ON_KEYS = setOf(ColorType.KEY_HINT_TEXT, ColorType.FUNCTIONAL_KEY_TEXT, ColorType.SPACE_BAR_TEXT, ColorType.KEY_ICON)
    }
}
