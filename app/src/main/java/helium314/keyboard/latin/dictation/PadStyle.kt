// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toDrawable
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.EffectColors
import helium314.keyboard.latin.common.GlossyKeyDrawable
import helium314.keyboard.latin.common.StardustDrawable
import helium314.keyboard.latin.settings.Settings

/** Colors of the pad and AI mode, from the theme of the keyboard. */
internal class PadStyle {
    private val colors = Settings.getValues().mColors
    val text = ColorUtils.setAlphaComponent(colors.get(ColorType.KEY_TEXT), 255)
    /** opaque, because the keyboard is still there */
    val background = ColorUtils.setAlphaComponent(colors.get(ColorType.MAIN_BACKGROUND), 255)
    val changingText = ColorUtils.blendARGB(text, background, 0.35f)
    // the one that is easier to see
    private val button = listOf(ColorType.KEY_BACKGROUND, ColorType.FUNCTIONAL_KEY_BACKGROUND)
        .map { ColorUtils.setAlphaComponent(colors.get(it), 255) }
        .filter { ColorUtils.calculateContrast(text, it) >= 4.5 }
        .maxByOrNull { ColorUtils.calculateContrast(it, background) } ?: colors.get(ColorType.FUNCTIONAL_KEY_BACKGROUND)
    private val mainButton = ColorUtils.setAlphaComponent(colors.get(ColorType.ACTION_KEY_BACKGROUND), 255)
    // the icon color of some themes is hard to read for text
    private val mainButtonText = listOf(colors.get(ColorType.ACTION_KEY_ICON), text, Color.BLACK, Color.WHITE)
        .map { ColorUtils.setAlphaComponent(it, 255) }
        .let { all -> all.firstOrNull { ColorUtils.calculateContrast(it, mainButton) >= 4.5 } ?: all.first() }

    private val effectColors = colors as? EffectColors
    private val starsPalette = effectColors?.palette.takeIf { effectColors?.effects?.hasStars == true }
    private val glossyPalette = effectColors?.palette.takeIf { effectColors?.effects?.isGlossy == true }

    fun background(view: View) {
        view.background = starsPalette?.let { StardustDrawable(it) } ?: background.toDrawable()
    }

    fun button(view: TextView) = button(view, button, text, false)
    fun mainButton(view: TextView) = button(view, mainButton, mainButtonText, true)

    private fun button(button: TextView, background: Int, foreground: Int, isMain: Boolean) {
        val shape = if (glossyPalette != null) GlossyKeyDrawable(glossyPalette, isGlowInside = true)
            .apply { look = if (isMain) GlossyKeyDrawable.Look.ACCENT else GlossyKeyDrawable.Look.KEY }
        else GradientDrawable().apply {
            setColor(background)
            cornerRadius = button.resources.displayMetrics.density * 8
        }
        button.background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(foreground, 60)), shape, null)
        button.setTextColor(foreground)
        button.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
            }
        }
    }
}

internal fun View.setUsable(usable: Boolean) {
    isEnabled = usable
    alpha = if (usable) 1f else 0.4f
}
