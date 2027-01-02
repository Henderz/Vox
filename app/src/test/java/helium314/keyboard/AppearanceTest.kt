package helium314.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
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
import org.robolectric.annotation.GraphicsMode
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
        // the app may still be starting in the background, which stores other things
        fun appearance() = prefs.all.filterKeys { key -> listOf("theme", "icon", "effect", "glossy").any { it in key } }
        val before = appearance()
        assertEquals(3, before.size)
        checkVersionUpgrade(context)
        assertEquals(before, appearance())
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

    @Test fun iconPacksReplaceOnlyTheirIcons() {
        for (style in KeyboardTheme.STYLES) for (packName in KeyboardTheme.ICON_PACKS) {
            prefs.edit { clear(); putString(Settings.PREF_THEME_STYLE, style) }
            val normal = load()
            assertEquals(R.drawable.sym_keyboard_send_rounded, KeyboardIconsSet.instance.fromIconPack(R.drawable.sym_keyboard_send_rounded))
            prefs.edit { putString(Settings.PREF_ICON_STYLE, packName) }
            val pack = load()
            assertEquals(normal.keys, pack.keys)
            val changed = pack.filter { normal[it.key] != it.value }
            assertEquals(14, changed.size, packName)
            assertEquals(14, changed.values.toSet().size, packName)
            val suffix = context.resources.getResourceEntryName(pack["send_key"]!!).substringAfterLast('_')
            for (id in changed.values) {
                assertEquals(suffix, context.resources.getResourceEntryName(id).substringAfterLast('_'))
                assertNotNull(ContextCompat.getDrawable(context, id))
            }
            assertEquals(pack["send_key"], KeyboardIconsSet.instance.fromIconPack(R.drawable.sym_keyboard_send_rounded))
            assertEquals(R.drawable.ic_undo_rounded, KeyboardIconsSet.instance.fromIconPack(R.drawable.ic_undo_rounded))
            // a custom icon is more important than the pack
            prefs.edit { putString(Settings.PREF_CUSTOM_ICON_NAMES, """{"send_key":"sym_keyboard_send_lxx"}""") }
            assertEquals(R.drawable.sym_keyboard_send_lxx, load()["send_key"])
        }
    }

    @Test fun iconPacksHaveNameAndDescription() {
        for (pack in KeyboardTheme.ICON_PACKS) for (prefix in listOf("style_name_", "icon_pack_description_"))
            assertNotEquals(0, context.resources.getIdentifier(prefix + pack, "string", context.packageName), prefix + pack)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun iconsOfPacksAreVisibleAndNotCutOff() {
        val size = 96 // 4 pixels for each unit of the icon
        for (packName in KeyboardTheme.ICON_PACKS) {
            prefs.edit { putString(Settings.PREF_ICON_STYLE, packName) }
            val suffix = context.resources.getResourceEntryName(load()["send_key"]!!).substringAfterLast('_')
            for ((name, id) in load().filter { context.resources.getResourceEntryName(it.value).endsWith("_$suffix") }) {
                val bitmap = createBitmap(size, size)
                ContextCompat.getDrawable(context, id)!!.apply { setBounds(0, 0, size, size) }.draw(Canvas(bitmap))
                val used = (0 until size).flatMap { x -> (0 until size).map { y -> x to y } }.filter { Color.alpha(bitmap[it.first, it.second]) > 127 }
                assertTrue(used.size in size * size / 20..size * size * 7 / 10, "$packName $name ${used.size}")
                // white, because it's colored by the theme
                assertTrue(used.all { bitmap[it.first, it.second] or 0xFF000000.toInt() == Color.WHITE }, "$packName $name")
            }
        }
    }

    @Test fun packIconsCanBeUsedAsCustomIcons() {
        for (style in KeyboardTheme.ICON_STYLES) {
            prefs.edit { putString(Settings.PREF_ICON_STYLE, style) }
            val icons = KeyboardIconsSet.getAllIcons(context)
            assertEquals(load()["send_key"], icons["send_key"]!!.first()) // current style first
            assertEquals(KeyboardTheme.ICON_STYLES.size, icons["send_key"]!!.toSet().size)
        }
    }
}
