// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard

import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.DefaultColors
import helium314.keyboard.latin.common.GlossyColors
import helium314.keyboard.latin.common.GlossyKeyDrawable
import helium314.keyboard.latin.common.KeyStars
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
import org.robolectric.annotation.GraphicsMode
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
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

    @Test fun glossyKeysCanBeTurnedOff() {
        val prefs = context.prefs()
        Settings.init(context)
        prefs.edit { putString(Settings.PREF_THEME_COLORS, KeyboardTheme.THEME_NEON_ORCHID); putString(Settings.PREF_THEME_COLORS_NIGHT, KeyboardTheme.THEME_NEON_ORCHID) }
        assertIs<GlossyColors>(KeyboardTheme.getColorsForCurrentTheme(context))
        assertTrue(KeyboardTheme.getColorsForCurrentTheme(context).hasKeyBorders)
        prefs.edit { putBoolean(Settings.PREF_GLOSSY_KEYS, false) }
        assertIs<DefaultColors>(KeyboardTheme.getColorsForCurrentTheme(context))
        assertFalse(KeyboardTheme.getColorsForCurrentTheme(context).hasKeyBorders)
        prefs.edit { putBoolean(Settings.PREF_GLOSSY_KEYS, true); putString(Settings.PREF_THEME_COLORS, KeyboardTheme.THEME_DARKER) }
        prefs.edit { putString(Settings.PREF_THEME_COLORS_NIGHT, KeyboardTheme.THEME_DARKER) }
        assertIs<DefaultColors>(KeyboardTheme.getColorsForCurrentTheme(context))
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun textIsLegibleOnGlossyKeys() {
        Settings.init(context)
        for (theme in KeyboardTheme.GLOSSY_THEMES) {
            context.prefs().edit { putString(Settings.PREF_THEME_COLORS, theme); putString(Settings.PREF_THEME_COLORS_NIGHT, theme) }
            val palette = (KeyboardTheme.getColorsForCurrentTheme(context) as GlossyColors).palette
            for (look in GlossyKeyDrawable.Look.entries) for (state in listOf(intArrayOf(), intArrayOf(android.R.attr.state_pressed))) {
                val drawable = GlossyKeyDrawable(palette).also { it.look = look; it.state = state; it.setBounds(0, 0, 100, 130) }
                val bitmap = createBitmap(100, 130)
                drawable.draw(Canvas(bitmap))
                val worst = (25..75).flatMap { x -> (35..95).map { y -> bitmap[x, y] } }.minOf { ColorUtils.calculateContrast(palette.text, ColorUtils.setAlphaComponent(it, 255)) }
                // large letters and icons need 3
                assertTrue(worst > if (look.isAccent || state.isNotEmpty()) 3.0 else 8.0, "$theme $look ${state.size} $worst")
            }
            // e.g. emojis have no key
            val empty = GlossyKeyDrawable(palette).also { it.state = intArrayOf(android.R.attr.state_empty); it.setBounds(0, 0, 100, 130) }
            assertEquals(0, createBitmap(100, 130).also { empty.draw(Canvas(it)) }[50, 65])
        }
    }

    @Test fun starsAreNeverOnKeys() {
        val keys = (0 until 4).flatMap { row -> (0 until 10).map { Rect(it * 108 + 7, row * 158 + 20, it * 108 + 101, row * 158 + 150) } }
        val stars = KeyStars.place(keys, 1080, 660, 3f)
        assertTrue(stars.size in 10..48)
        for (star in stars) {
            assertTrue(star.x >= star.radius && star.x <= 1080 - star.radius && star.y >= star.radius && star.y <= 660 - star.radius)
            // the corners of a star are its widest points
            for ((dx, dy) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1))
                assertTrue(keys.none { it.contains((star.x + dx * (star.radius - 1)).toInt(), (star.y + dy * (star.radius - 1)).toInt()) })
        }
        assertEquals(stars.map { it.x }, KeyStars.place(keys, 1080, 660, 3f).map { it.x }) // they must not jump around
        assertTrue(KeyStars.place(listOf(Rect(0, 0, 1080, 660)), 1080, 660, 3f).isEmpty())
        assertTrue(KeyStars.place(keys, 0, 0, 3f).isEmpty())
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
