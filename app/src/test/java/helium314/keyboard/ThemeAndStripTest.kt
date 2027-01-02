// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard

import android.view.View
import android.view.ViewGroup
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.SettingsValues
import helium314.keyboard.latin.suggestions.SuggestionStripView
import helium314.keyboard.latin.utils.ToolbarKey
import helium314.keyboard.latin.utils.getStringResourceOrName
import helium314.keyboard.latin.utils.prefs
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowLocaleManagerCompat::class, ShadowInputMethodManager2::class, ShadowInputMethodService::class])
class ThemeAndStripTest {
    private val context get() = RuntimeEnvironment.getApplication()

    // the preferences are cached by the app, so they are not reset between tests
    @AfterTest fun clear() = context.prefs().edit { clear() }

    private fun saturation(color: Int) = FloatArray(3).also { ColorUtils.colorToHSL(color, it) }[1]

    @Test fun darkThemesAreDarkVividAndLegible() {
        val prefs = context.prefs()
        Settings.init(context)
        for (theme in listOf(KeyboardTheme.THEME_NEON_ORCHID, KeyboardTheme.THEME_VELVET_BERRY, KeyboardTheme.THEME_COLD_STEEL)) {
            for (isNight in listOf(false, true)) assertTrue(theme in KeyboardTheme.getAvailableDefaultColors(prefs, isNight), theme)
            assertNotEquals(theme, theme.getStringResourceOrName("theme_name_", context))
            prefs.edit { putString(Settings.PREF_THEME_COLORS, theme); putString(Settings.PREF_THEME_COLORS_NIGHT, theme) }
            val colors = KeyboardTheme.getColorsForCurrentTheme(context)
            fun contrast(a: ColorType, b: ColorType) = ColorUtils.calculateContrast(colors.get(a), colors.get(b))
            for (surface in listOf(ColorType.MAIN_BACKGROUND, ColorType.KEY_BACKGROUND, ColorType.FUNCTIONAL_KEY_BACKGROUND, ColorType.SPACE_BAR_BACKGROUND)) {
                assertTrue(ColorUtils.calculateLuminance(colors.get(surface)) < 0.05, "$theme $surface")
                assertTrue(contrast(ColorType.KEY_TEXT, surface) > 10, "$theme text on $surface")
                assertTrue(contrast(ColorType.KEY_HINT_TEXT, surface) > 4.5, "$theme hint on $surface")
            }
            assertTrue(contrast(ColorType.ACTION_KEY_ICON, ColorType.ACTION_KEY_BACKGROUND) > 4.5, theme)
            assertTrue(saturation(colors.get(ColorType.ACTION_KEY_BACKGROUND)) > 0.7, theme)
        }
    }

    @Test fun microphoneIsAlwaysVisible() {
        val ime = Robolectric.setupService(LatinIME::class.java)
        val view = KeyboardSwitcher.getInstance().onCreateInputView(ime, false)
        val strip = view.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        fun isVisible(view: View): Boolean = view.visibility == View.VISIBLE && (view === strip || isVisible(view.parent as View))
        fun visibleMicrophones(group: ViewGroup = strip): Int = (0 until group.childCount).map { group.getChildAt(it) }
            .sumOf { child: View -> (if (child.tag == ToolbarKey.VOICE && isVisible(child)) 1 else 0) + ((child as? ViewGroup)?.let { visibleMicrophones(it) } ?: 0) }
        fun setAllowed(allowed: Boolean) { // not in password fields
            SettingsValues::class.java.getField("mShowsVoiceInputKey").apply { isAccessible = true }.set(Settings.getValues(), allowed)
            strip.updateVoiceKey()
        }
        strip.visibility = View.VISIBLE
        for (isToolbarVisible in listOf(false, true)) {
            strip.setToolbarVisibility(isToolbarVisible)
            setAllowed(true)
            assertEquals(1, visibleMicrophones())
            setAllowed(false)
            assertEquals(0, visibleMicrophones())
        }
    }
}
