// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.common

import android.content.res.TypedArray
import android.graphics.drawable.Drawable
import android.view.View

/** The colors of a theme that [base] has too, and what else is necessary to draw it with glossy keys and stars. */
class GlossyPalette(val accent: Int, val glow: Int, val background: Int, val key: Int, val text: Int)

/** Draws glossy keys on a background with stars. Everything else is the same as in [base]. */
class GlossyColors(private val base: Colors, val palette: GlossyPalette, private val hasOwnBackground: Boolean) : Colors by base {
    override fun selectAndColorDrawable(attr: TypedArray, color: ColorType): Drawable = when (color) {
        ColorType.KEY_BACKGROUND, ColorType.FUNCTIONAL_KEY_BACKGROUND, ColorType.SPACE_BAR_BACKGROUND, ColorType.ACTION_KEY_BACKGROUND ->
            GlossyKeyDrawable(palette)
        else -> base.selectAndColorDrawable(attr, color)
    }

    override fun setBackground(view: View, color: ColorType) {
        // an image chosen by the user is more important
        if (color == ColorType.MAIN_BACKGROUND && !hasOwnBackground) view.background = StardustDrawable(palette)
        else base.setBackground(view, color)
    }
}
