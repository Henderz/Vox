package helium314.keyboard

import android.content.Context
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.keyboard.internal.KeyboardIconsSet
import helium314.keyboard.latin.R
import helium314.keyboard.latin.checkVersionUpgrade
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.customIconNames
import helium314.keyboard.latin.utils.prefs
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowLocaleManagerCompat::class, ShadowInputMethodManager2::class])
class AppearanceTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.prefs()

    @BeforeTest fun reset() {
        prefs.edit(commit = true) { clear() }
    }

    private val holoIcons = listOf("clear_clipboard", "clipboard", "delete", "incognito", "numpad_key", "return", "search", "settings", "shift",
        "shift_lock", "shifted", "smiley", "space", "start_onehanded", "stop_onehanded", "tab", "voice", "voice_off", "zwj", "zwnj")

    @Test fun holoIsReplaced() {
        prefs.edit {
            putString(Settings.PREF_THEME_STYLE, "Holo")
            putString(Settings.PREF_ICON_STYLE, "Holo")
            putString(Settings.PREF_THEME_COLORS, "holo_white")
            putString(Settings.PREF_THEME_COLORS_NIGHT, "holo_white")
            putBoolean(Settings.PREF_THEME_KEY_BORDERS, true)
            putString(Settings.PREF_CUSTOM_ICON_NAMES, holoIcons.withIndex().joinToString(",", "{", "}") { "\"key${it.index}\":\"sym_keyboard_${it.value}_holo\"" })
        }
        checkVersionUpgrade(context) // this is also what happens after restoring a backup
        assertEquals(KeyboardTheme.STYLE_MATERIAL, prefs.getString(Settings.PREF_THEME_STYLE, null))
        assertEquals(KeyboardTheme.STYLE_MATERIAL, prefs.getString(Settings.PREF_ICON_STYLE, null))
        assertEquals(KeyboardTheme.THEME_DARKER, prefs.getString(Settings.PREF_THEME_COLORS, null))
        assertEquals(KeyboardTheme.THEME_DARKER, prefs.getString(Settings.PREF_THEME_COLORS_NIGHT, null))
        assertEquals(true, prefs.getBoolean(Settings.PREF_THEME_KEY_BORDERS, false)) // not touched
        assertEquals(holoIcons.size, customIconNames(prefs).size)
        for (name in customIconNames(prefs).values) {
            val id = context.resources.getIdentifier(name, "drawable", context.packageName)
            assertNotNull(ContextCompat.getDrawable(context, id), name)
        }
    }

    @Test fun othersKeepTheirSettings() {
        prefs.edit {
            putString(Settings.PREF_THEME_STYLE, KeyboardTheme.STYLE_ROUNDED)
            putString(Settings.PREF_THEME_COLORS, KeyboardTheme.THEME_OCEAN)
            putString(Settings.PREF_CUSTOM_ICON_NAMES, """{"bin":"ic_bin_rounded"}""")
        }
        val before = prefs.all.toMap() - Settings.PREF_VERSION_CODE
        checkVersionUpgrade(context)
        assertEquals(before, prefs.all.toMap() - Settings.PREF_VERSION_CODE)
        assertNull(prefs.getString(Settings.PREF_ICON_STYLE, null)) // still follows the style
    }

    @Test fun unknownCustomIconFallsBack() {
        prefs.edit { putString(Settings.PREF_CUSTOM_ICON_NAMES, """{"delete_key":"does_not_exist"}""") }
        KeyboardIconsSet.needsReload = true
        KeyboardIconsSet.instance.loadIcons(context)
        assertNotNull(KeyboardIconsSet.instance.getIconDrawable("delete_key"))
        assertFalse("Holo" in KeyboardTheme.STYLES)
    }

    private fun load(): Map<String, Int> {
        KeyboardIconsSet.needsReload = true
        KeyboardIconsSet.instance.loadIcons(context)
        return KeyboardIconsSet.instance.iconIds
    }

    @Test fun iconPackReplacesOnlyItsIcons() {
        for (style in KeyboardTheme.STYLES) {
            prefs.edit { clear(); putString(Settings.PREF_THEME_STYLE, style) }
            val normal = load()
            assertEquals(R.drawable.sym_keyboard_send_rounded, KeyboardIconsSet.instance.fromIconPack(R.drawable.sym_keyboard_send_rounded))
            prefs.edit { putString(Settings.PREF_ICON_STYLE, KeyboardTheme.ICONS_ARSENAL) }
            val pack = load()
            assertEquals(normal.keys, pack.keys)
            val changed = pack.filter { normal[it.key] != it.value }
            assertEquals(14, changed.size)
            for (id in changed.values) {
                assertEquals(true, context.resources.getResourceEntryName(id).endsWith("_arsenal"))
                assertNotNull(ContextCompat.getDrawable(context, id))
            }
            assertEquals(3, listOf("shift_key", "shift_key_shifted", "shift_key_locked").map { pack[it] }.toSet().size)
            assertEquals(R.drawable.sym_keyboard_send_arsenal, KeyboardIconsSet.instance.fromIconPack(R.drawable.sym_keyboard_send_rounded))
            assertEquals(R.drawable.ic_undo_rounded, KeyboardIconsSet.instance.fromIconPack(R.drawable.ic_undo_rounded))
            // a custom icon is more important than the pack
            prefs.edit { putString(Settings.PREF_CUSTOM_ICON_NAMES, """{"send_key":"sym_keyboard_send_lxx"}""") }
            assertEquals(R.drawable.sym_keyboard_send_lxx, load()["send_key"])
        }
    }

    @Test fun packIconsCanBeUsedAsCustomIcons() {
        for (style in KeyboardTheme.ICON_STYLES) {
            prefs.edit { putString(Settings.PREF_ICON_STYLE, style) }
            val icons = KeyboardIconsSet.getAllIcons(context)
            assertEquals(load()["send_key"], icons["send_key"]!!.first()) // current style first
            assertEquals(3, icons["send_key"]!!.toSet().size)
        }
    }
}
