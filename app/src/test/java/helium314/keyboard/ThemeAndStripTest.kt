// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard

import android.graphics.Canvas
import android.graphics.Color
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
import helium314.keyboard.latin.common.EffectColors
import helium314.keyboard.latin.common.GlossyKeyDrawable
import helium314.keyboard.latin.common.KeyStars
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.upgradeAppearance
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
            for (isNight in listOf(false, true)) assertTrue(theme in KeyboardTheme.getAvailableDefaultColors(isNight), theme)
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

    private fun effects() = (KeyboardTheme.getColorsForCurrentTheme(context) as? EffectColors)?.effects.let { (it?.isGlossy == true) to (it?.hasStars == true) }
    private fun useTheme(name: String) = context.prefs().edit {
        putString(Settings.PREF_THEME_COLORS, name)
        putString(Settings.PREF_THEME_COLORS_NIGHT, name)
    }

    @Test fun effectsFollowTheThemeUntilChanged() {
        val prefs = context.prefs()
        Settings.init(context)
        for (theme in KeyboardTheme.getAvailableDefaultColors(false)) {
            useTheme(theme)
            val expected = theme in KeyboardTheme.EFFECT_THEMES
            assertEquals(expected to expected, effects(), theme)
            assertEquals(expected, KeyboardTheme.getColorsForCurrentTheme(context).hasKeyBorders, theme)
        }
        // each one works alone, and stays for other themes
        prefs.edit { putBoolean(Settings.PREF_GLOSSY_KEYS, true) }
        for (theme in listOf(KeyboardTheme.THEME_OCEAN, KeyboardTheme.THEME_DARKER)) {
            useTheme(theme)
            assertEquals(true to false, effects())
            assertTrue(KeyboardTheme.getColorsForCurrentTheme(context).hasKeyBorders)
        }
        prefs.edit { putBoolean(Settings.PREF_GLOSSY_KEYS, false); putBoolean(Settings.PREF_STARS, true) }
        for (theme in listOf(KeyboardTheme.THEME_NEON_ORCHID, KeyboardTheme.THEME_BLACK)) {
            useTheme(theme)
            assertEquals(false to true, effects())
            assertFalse(KeyboardTheme.getColorsForCurrentTheme(context).hasKeyBorders)
        }
        // not for light themes yet
        prefs.edit { putBoolean(Settings.PREF_GLOSSY_KEYS, true) }
        useTheme(KeyboardTheme.THEME_LIGHT)
        assertEquals(false to false, effects())
        assertFalse(KeyboardTheme.hasKeyBorders(context))
    }

    @Test fun oldSwitchIsUpgraded() {
        val prefs = context.prefs()
        Settings.init(context)
        prefs.edit { putBoolean("glossy_keys", true) } // turned off and on again
        useTheme(KeyboardTheme.THEME_OCEAN)
        upgradeAppearance(prefs)
        assertEquals(false to false, effects())
        useTheme(KeyboardTheme.THEME_COLD_STEEL)
        assertEquals(true to true, effects())
        prefs.edit { putBoolean("glossy_keys", false) }
        upgradeAppearance(prefs)
        assertEquals(false to false, effects())
        prefs.edit { putBoolean(Settings.PREF_GLOSSY_KEYS, true) }
        upgradeAppearance(prefs) // only once
        assertEquals(true to false, effects())
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun textIsLegibleOnGlossyKeys() {
        Settings.init(context)
        context.prefs().edit {
            putBoolean(Settings.PREF_GLOSSY_KEYS, true)
            fun color(name: String, color: Int) = """{"name":"$name","auto":false,"color":$color}"""
            // bright keys and accent, where white text was hard to read already
            putString(Settings.PREF_USER_COLORS_PREFIX + "pale", "[" + listOf(color("background", Color.DKGRAY), color("keys", Color.LTGRAY),
                color("accent", Color.YELLOW), color("text", Color.WHITE), color("hint_text", Color.DKGRAY)).joinToString(",") + "]")
        }
        // every color chosen separately, with dark text on functional keys
        context.prefs().edit {
            putInt(Settings.PREF_USER_MORE_COLORS_PREFIX + "all", 2)
            putString(Settings.PREF_USER_ALL_COLORS_PREFIX + "all", mapOf(ColorType.MAIN_BACKGROUND to Color.BLACK, ColorType.KEY_BACKGROUND to Color.DKGRAY,
                ColorType.KEY_TEXT to Color.WHITE, ColorType.FUNCTIONAL_KEY_BACKGROUND to Color.WHITE, ColorType.FUNCTIONAL_KEY_TEXT to Color.BLACK,
                ColorType.KEY_ICON to Color.BLACK, ColorType.ACTION_KEY_BACKGROUND to Color.YELLOW, ColorType.ACTION_KEY_ICON to Color.WHITE,
                ColorType.GESTURE_TRAIL to Color.YELLOW).map { "${it.key},${it.value}" }.joinToString(";"))
        }
        val dark = KeyboardTheme.getAvailableDefaultColors(false).filter { useTheme(it); effects().first } + "pale" + "all"
        assertTrue(dark.size > 10 && KeyboardTheme.THEME_LIGHT !in dark, "$dark")
        for (theme in dark) {
            useTheme(theme)
            val colors = KeyboardTheme.getColorsForCurrentTheme(context) as EffectColors
            fun worst(look: GlossyKeyDrawable.Look, state: IntArray, text: Int): Double {
                val drawable = GlossyKeyDrawable(colors.palette).also { it.look = look; it.state = state; it.setBounds(0, 0, 100, 130) }
                val bitmap = createBitmap(100, 130)
                drawable.draw(Canvas(bitmap))
                return (25..75).flatMap { x -> (35..95).map { y -> bitmap[x, y] } }
                    .minOf { ColorUtils.calculateContrast(ColorUtils.setAlphaComponent(text, 255), ColorUtils.setAlphaComponent(it, 255)) }
            }
            val normal = intArrayOf()
            val pressed = intArrayOf(android.R.attr.state_pressed)
            for (look in listOf(GlossyKeyDrawable.Look.KEY, GlossyKeyDrawable.Look.PILL)) {
                worst(look, normal, colors.palette.text).let { assertTrue(it > 5.5, "$theme $look $it") }
                worst(look, pressed, colors.palette.text).let { assertTrue(it > 3, "$theme $look pressed $it") }
                for (type in listOf(ColorType.KEY_HINT_TEXT, ColorType.FUNCTIONAL_KEY_TEXT, ColorType.KEY_ICON))
                    worst(look, normal, colors.get(type)).let { assertTrue(it > 2.5, "$theme $look $type $it") }
            }
            for (type in listOf(ColorType.KEY_ICON, ColorType.ACTION_KEY_ICON, ColorType.FUNCTIONAL_KEY_TEXT)) {
                val color = colors.getColorOnAccent(type) ?: colors.get(type)
                worst(GlossyKeyDrawable.Look.ACCENT, normal, color).let { assertTrue(it > 2.3, "$theme $type $it") }
            }
            // e.g. emojis have no key
            val empty = GlossyKeyDrawable(colors.palette).also { it.state = intArrayOf(android.R.attr.state_empty); it.setBounds(0, 0, 100, 130) }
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
