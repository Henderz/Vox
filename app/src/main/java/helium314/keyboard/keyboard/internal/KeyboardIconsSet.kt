package helium314.keyboard.keyboard.internal

import android.content.Context
import android.content.res.Resources
import android.graphics.drawable.Drawable
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.latin.R
import helium314.keyboard.latin.settings.customIconIds
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.ToolbarKey
import helium314.keyboard.latin.utils.prefs
import java.util.Locale

class KeyboardIconsSet private constructor() {
    var iconIds = emptyMap<String, Int>()
        private set
    private val iconsByName = HashMap<String, Drawable>(80)
    /** Only what the selected icon pack has, empty if it's an icon style. */
    private var packIds = emptyMap<String, Int>()

    fun loadIcons(context: Context) {
        val prefs = context.prefs()
        val iconStyle = prefs.getString(Settings.PREF_ICON_STYLE, Defaults.PREF_ICON_STYLE(prefs))
        packIds = iconPacks[iconStyle].orEmpty()
        // what is not in the pack looks like the style of the keyboard
        val baseStyle = if (iconStyle in iconPacks) Defaults.PREF_ICON_STYLE(prefs) else iconStyle
        val defaultIds = when (baseStyle) {
            KeyboardTheme.STYLE_ROUNDED -> keyboardIconsRounded
            else -> keyboardIconsMaterial
        } + packIds
        val overrideIds = customIconIds(context, prefs)
        val ids = if (overrideIds.isEmpty()) defaultIds else defaultIds + overrideIds
        if (!needsReload && ids == iconIds) return
        iconIds = ids
        iconsByName.clear()
        ids.forEach { (name, id) ->
            try {
                val icon = ContextCompat.getDrawable(context, id) ?: return@forEach
                icon.setBounds(0, 0, icon.intrinsicWidth, icon.intrinsicHeight)
                iconsByName[name] = icon
            } catch (_: Resources.NotFoundException) {
                Log.w(TAG, "Drawable resource for icon $name not found")
            }
        }
        needsReload = false
    }

    fun getIconDrawable(name: String?): Drawable? = name?.lowercase(Locale.US)?.let {
        iconsByName[it] ?: iconsByName[alternativeNames[it]]
    }

    /** gets drawable from resources, with mutate (might be necessary to avoid coloring issues...) */
    fun getNewDrawable(name: String?, context: Context): Drawable? = name?.lowercase(Locale.US)?.let { name ->
        (iconIds[name] ?: iconIds[alternativeNames[name]])?.let { ContextCompat.getDrawable(context, it)?.mutate() }
    }

    /** For icons outside of the keyboard, which are only different with an icon pack. */
    @DrawableRes
    fun fromIconPack(@DrawableRes icon: Int): Int = packIds[usedElsewhere[icon]] ?: icon

    companion object {
        private val TAG = KeyboardIconsSet::class.simpleName
        const val PREFIX_ICON = "!icon/"

        const val NAME_SHIFT_KEY = "shift_key"
        const val NAME_SHIFT_KEY_SHIFTED = "shift_key_shifted"
        const val NAME_SHIFT_KEY_LOCKED = "shift_key_locked"
        const val NAME_DELETE_KEY = "delete_key"
        const val NAME_SPACE_KEY = "space_key"
        const val NAME_SPACE_KEY_FOR_NUMBER_LAYOUT = "space_key_for_number_layout"
        const val NAME_ENTER_KEY = "enter_key"
        const val NAME_GO_KEY = "go_key"
        const val NAME_SEARCH_KEY = "search_key"
        const val NAME_SEND_KEY = "send_key"
        const val NAME_NEXT_KEY = "next_key"
        const val NAME_DONE_KEY = "done_key"
        const val NAME_PREVIOUS_KEY = "previous_key"
        const val NAME_TAB_KEY = "tab_key"
        const val NAME_SHORTCUT_KEY_DISABLED = "shortcut_key_disabled"
        const val NAME_LANGUAGE_SWITCH_KEY = "language_switch_key"
        const val NAME_ZWNJ_KEY = "zwnj_key"
        const val NAME_ZWJ_KEY = "zwj_key"
        const val NAME_STOP_ONEHANDED_KEY = "stop_onehanded_mode_key"
        const val NAME_SWITCH_ONEHANDED_KEY = "switch_onehanded_key"
        const val NAME_RESIZE_ONEHANDED_KEY = "resize_onehanded_key"
        const val NAME_TOOLBAR_KEY = "toolbar_key"
        const val NAME_BIN = "bin"

        // names used in the past, and we can't just delete them because they might still be in use in some layouts
        // (also some of them are in use for internal layouts, but there we could just remove them...)
        private val alternativeNames = hashMapOf(
            "clear_clipboard_key" to ToolbarKey.CLEAR_CLIPBOARD.name.lowercase(Locale.US),
            "shortcut_key" to ToolbarKey.VOICE.name.lowercase(Locale.US),
            "emoji_action_key" to ToolbarKey.EMOJI.name.lowercase(Locale.US),
            "emoji_normal_key" to ToolbarKey.EMOJI.name.lowercase(Locale.US),
            "clipboard_action_key" to ToolbarKey.CLIPBOARD.name.lowercase(Locale.US),
            "clipboard_normal_key" to ToolbarKey.CLIPBOARD.name.lowercase(Locale.US),
            "cut_key" to ToolbarKey.CUT.name.lowercase(Locale.US),
            "incognito_key" to ToolbarKey.INCOGNITO.name.lowercase(Locale.US),
            "settings_key" to ToolbarKey.SETTINGS.name.lowercase(Locale.US),
            "start_onehanded_mode_key" to ToolbarKey.ONE_HANDED.name.lowercase(Locale.US),
        )

        // todo: incognito and force incognito should not be the same? or not the same as toolbar key?
        private val keyboardIconsMaterial by lazy { hashMapOf(
            NAME_SHIFT_KEY to                   R.drawable.sym_keyboard_shift_lxx,
            NAME_SHIFT_KEY_SHIFTED to           R.drawable.sym_keyboard_shifted_lxx,
            NAME_SHIFT_KEY_LOCKED to            R.drawable.sym_keyboard_shift_lock_lxx,
            NAME_DELETE_KEY to                  R.drawable.sym_keyboard_delete_lxx,
//            NAME_SPACE_KEY to                   null,
            NAME_ENTER_KEY to                   R.drawable.sym_keyboard_return_lxx,
            NAME_GO_KEY to                      R.drawable.sym_keyboard_go_lxx,
            NAME_SEARCH_KEY to                  R.drawable.sym_keyboard_search_lxx,
            NAME_SEND_KEY to                    R.drawable.sym_keyboard_send_lxx,
            NAME_DONE_KEY to                    R.drawable.sym_keyboard_done_lxx,
            NAME_NEXT_KEY to                    R.drawable.ic_arrow_right,
            NAME_PREVIOUS_KEY to                R.drawable.ic_arrow_left,
            NAME_TAB_KEY to                     R.drawable.sym_keyboard_tab_lxx,
            NAME_SPACE_KEY_FOR_NUMBER_LAYOUT to R.drawable.sym_keyboard_space_lxx,
            NAME_SHORTCUT_KEY_DISABLED to       R.drawable.sym_keyboard_voice_off_lxx,
            NAME_LANGUAGE_SWITCH_KEY to         R.drawable.sym_keyboard_language_switch_lxx,
            NAME_ZWNJ_KEY to                    R.drawable.sym_keyboard_zwnj_lxx,
            NAME_ZWJ_KEY to                     R.drawable.sym_keyboard_zwj_lxx,
            NAME_STOP_ONEHANDED_KEY to          R.drawable.sym_keyboard_stop_onehanded_lxx,
            NAME_SWITCH_ONEHANDED_KEY to        R.drawable.ic_arrow_left,
            NAME_RESIZE_ONEHANDED_KEY to        R.drawable.ic_arrow_horizontal,
            NAME_TOOLBAR_KEY to                 R.drawable.ic_arrow_right,
            NAME_BIN to                         R.drawable.ic_bin,
        ).apply {
            ToolbarKey.entries.forEach {
                put(it.name.lowercase(Locale.US), when (it) {
                    ToolbarKey.VOICE -> R.drawable.sym_keyboard_voice_lxx
                    ToolbarKey.CLIPBOARD -> R.drawable.sym_keyboard_clipboard_lxx
                    ToolbarKey.NUMPAD -> R.drawable.sym_keyboard_numpad_key_lxx
                    ToolbarKey.DPAD -> R.drawable.ic_dpad
                    ToolbarKey.UNDO -> R.drawable.ic_undo
                    ToolbarKey.REDO -> R.drawable.ic_redo
                    ToolbarKey.SETTINGS -> R.drawable.sym_keyboard_settings_lxx
                    ToolbarKey.SELECT_ALL -> R.drawable.ic_select_all
                    ToolbarKey.SELECT_WORD -> R.drawable.ic_select
                    ToolbarKey.COPY -> R.drawable.sym_keyboard_copy
                    ToolbarKey.CUT -> R.drawable.sym_keyboard_cut
                    ToolbarKey.PASTE -> R.drawable.sym_keyboard_paste
                    ToolbarKey.ONE_HANDED -> R.drawable.sym_keyboard_start_onehanded_lxx
                    ToolbarKey.FLOATING -> R.drawable.ic_drag_indicator
                    ToolbarKey.INCOGNITO -> R.drawable.sym_keyboard_incognito_lxx
                    ToolbarKey.AUTOCORRECT -> R.drawable.ic_autocorrect
                    ToolbarKey.CLEAR_CLIPBOARD -> R.drawable.sym_keyboard_clear_clipboard_lxx
                    ToolbarKey.CLOSE_HISTORY -> R.drawable.ic_close
                    ToolbarKey.EMOJI -> R.drawable.sym_keyboard_smiley_lxx
                    ToolbarKey.LEFT -> R.drawable.ic_dpad_left
                    ToolbarKey.RIGHT -> R.drawable.ic_dpad_right
                    ToolbarKey.UP -> R.drawable.ic_dpad_up
                    ToolbarKey.DOWN -> R.drawable.ic_dpad_down
                    ToolbarKey.WORD_LEFT -> R.drawable.ic_word_left
                    ToolbarKey.WORD_RIGHT -> R.drawable.ic_word_right
                    ToolbarKey.PAGE_UP -> R.drawable.ic_page_up
                    ToolbarKey.PAGE_DOWN -> R.drawable.ic_page_down
                    ToolbarKey.FULL_LEFT -> R.drawable.ic_to_start
                    ToolbarKey.FULL_RIGHT -> R.drawable.ic_to_end
                    ToolbarKey.PAGE_START -> R.drawable.ic_page_start
                    ToolbarKey.PAGE_END -> R.drawable.ic_page_end
                    ToolbarKey.SPLIT -> R.drawable.ic_ime_switcher
                    ToolbarKey.BACKGROUND_GATHERING -> R.drawable.ic_settings_gesture
                })
            }
        } }

        private val keyboardIconsRounded by lazy { hashMapOf(
            NAME_SHIFT_KEY to                   R.drawable.sym_keyboard_shift_rounded,
            NAME_SHIFT_KEY_SHIFTED to           R.drawable.sym_keyboard_shifted_rounded,
            NAME_SHIFT_KEY_LOCKED to            R.drawable.sym_keyboard_shift_lock_rounded,
            NAME_DELETE_KEY to                  R.drawable.sym_keyboard_delete_rounded,
//            NAME_SPACE_KEY to                   null,
            NAME_ENTER_KEY to                   R.drawable.sym_keyboard_return_rounded,
            NAME_GO_KEY to                      R.drawable.sym_keyboard_go_rounded,
            NAME_SEARCH_KEY to                  R.drawable.sym_keyboard_search_rounded,
            NAME_SEND_KEY to                    R.drawable.sym_keyboard_send_rounded,
            NAME_DONE_KEY to                    R.drawable.sym_keyboard_done_rounded,
            NAME_NEXT_KEY to                    R.drawable.ic_arrow_right_rounded,
            NAME_PREVIOUS_KEY to                R.drawable.ic_arrow_left_rounded,
            NAME_TAB_KEY to                     R.drawable.sym_keyboard_tab_rounded,
            NAME_SPACE_KEY_FOR_NUMBER_LAYOUT to R.drawable.sym_keyboard_space_rounded,
            NAME_SHORTCUT_KEY_DISABLED to       R.drawable.sym_keyboard_voice_off_rounded,
            NAME_LANGUAGE_SWITCH_KEY to         R.drawable.sym_keyboard_language_switch_lxx,
            NAME_ZWNJ_KEY to                    R.drawable.sym_keyboard_zwnj_lxx,
            NAME_ZWJ_KEY to                     R.drawable.sym_keyboard_zwj_lxx,
            NAME_STOP_ONEHANDED_KEY to          R.drawable.sym_keyboard_stop_onehanded_rounded,
            NAME_SWITCH_ONEHANDED_KEY to        R.drawable.ic_arrow_left_rounded,
            NAME_RESIZE_ONEHANDED_KEY to        R.drawable.ic_arrow_horizontal_rounded,
            NAME_TOOLBAR_KEY to                 R.drawable.ic_arrow_right_rounded,
            NAME_BIN to                         R.drawable.ic_bin_rounded,
        ).apply {
            ToolbarKey.entries.forEach {
                put(it.name.lowercase(Locale.US), when (it) {
                    ToolbarKey.VOICE -> R.drawable.sym_keyboard_voice_rounded
                    ToolbarKey.CLIPBOARD -> R.drawable.sym_keyboard_clipboard_rounded
                    ToolbarKey.NUMPAD -> R.drawable.sym_keyboard_numpad_key_lxx
                    ToolbarKey.DPAD -> R.drawable.ic_dpad_rounded
                    ToolbarKey.UNDO -> R.drawable.ic_undo_rounded
                    ToolbarKey.REDO -> R.drawable.ic_redo_rounded
                    ToolbarKey.SETTINGS -> R.drawable.sym_keyboard_settings_rounded
                    ToolbarKey.SELECT_ALL -> R.drawable.ic_select_all_rounded
                    ToolbarKey.SELECT_WORD -> R.drawable.ic_select_rounded
                    ToolbarKey.COPY -> R.drawable.sym_keyboard_copy_rounded
                    ToolbarKey.CUT -> R.drawable.sym_keyboard_cut_rounded
                    ToolbarKey.PASTE -> R.drawable.sym_keyboard_paste_rounded
                    ToolbarKey.ONE_HANDED -> R.drawable.sym_keyboard_start_onehanded_rounded
                    ToolbarKey.FLOATING -> R.drawable.ic_drag_indicator
                    ToolbarKey.INCOGNITO -> R.drawable.sym_keyboard_incognito_lxx
                    ToolbarKey.AUTOCORRECT -> R.drawable.ic_autocorrect_rounded
                    ToolbarKey.CLEAR_CLIPBOARD -> R.drawable.sym_keyboard_clear_clipboard_rounded
                    ToolbarKey.CLOSE_HISTORY -> R.drawable.ic_close_rounded
                    ToolbarKey.EMOJI -> R.drawable.sym_keyboard_smiley_rounded
                    ToolbarKey.LEFT -> R.drawable.ic_dpad_left_rounded
                    ToolbarKey.RIGHT -> R.drawable.ic_dpad_right_rounded
                    ToolbarKey.UP -> R.drawable.ic_dpad_up_rounded
                    ToolbarKey.DOWN -> R.drawable.ic_dpad_down_rounded
                    ToolbarKey.WORD_LEFT -> R.drawable.ic_word_left_rounded
                    ToolbarKey.WORD_RIGHT -> R.drawable.ic_word_right_rounded
                    ToolbarKey.PAGE_UP -> R.drawable.ic_page_up_rounded
                    ToolbarKey.PAGE_DOWN -> R.drawable.ic_page_down_rounded
                    ToolbarKey.FULL_LEFT -> R.drawable.ic_to_start_rounded
                    ToolbarKey.FULL_RIGHT -> R.drawable.ic_to_end_rounded
                    ToolbarKey.PAGE_START -> R.drawable.ic_page_start_rounded
                    ToolbarKey.PAGE_END -> R.drawable.ic_page_end_rounded
                    ToolbarKey.SPLIT -> R.drawable.ic_ime_switcher
                    ToolbarKey.BACKGROUND_GATHERING -> R.drawable.ic_settings_gesture
                })
            }
        } }

        private fun iconPack(shift: Int, shifted: Int, shiftLock: Int, send: Int, delete: Int, enter: Int, search: Int, go: Int, done: Int,
                voice: Int, voiceOff: Int, clipboard: Int, settings: Int, emoji: Int) = mapOf(
            NAME_SHIFT_KEY to shift,
            NAME_SHIFT_KEY_SHIFTED to shifted,
            NAME_SHIFT_KEY_LOCKED to shiftLock,
            NAME_SEND_KEY to send,
            NAME_DELETE_KEY to delete,
            NAME_ENTER_KEY to enter,
            NAME_SEARCH_KEY to search,
            NAME_GO_KEY to go,
            NAME_DONE_KEY to done,
            ToolbarKey.VOICE.name.lowercase(Locale.US) to voice,
            NAME_SHORTCUT_KEY_DISABLED to voiceOff,
            ToolbarKey.CLIPBOARD.name.lowercase(Locale.US) to clipboard,
            ToolbarKey.SETTINGS.name.lowercase(Locale.US) to settings,
            ToolbarKey.EMOJI.name.lowercase(Locale.US) to emoji,
        )

        /**
         * To add a pack, put its icons here and its name into [KeyboardTheme.ICON_PACKS]. The name and the description for the settings are in
         * strings.xml (style_name_ and icon_pack_description_). Packs don't need every icon of the keyboard.
         */
        private val iconPacks by lazy { mapOf(
            KeyboardTheme.ICONS_ARSENAL to iconPack(
                R.drawable.sym_keyboard_shift_arsenal, R.drawable.sym_keyboard_shifted_arsenal, R.drawable.sym_keyboard_shift_lock_arsenal,
                R.drawable.sym_keyboard_send_arsenal, R.drawable.sym_keyboard_delete_arsenal, R.drawable.sym_keyboard_return_arsenal,
                R.drawable.sym_keyboard_search_arsenal, R.drawable.sym_keyboard_go_arsenal, R.drawable.sym_keyboard_done_arsenal,
                R.drawable.sym_keyboard_voice_arsenal, R.drawable.sym_keyboard_voice_off_arsenal, R.drawable.sym_keyboard_clipboard_arsenal,
                R.drawable.sym_keyboard_settings_arsenal, R.drawable.sym_keyboard_smiley_arsenal),
            KeyboardTheme.ICONS_COQUETTE to iconPack(
                R.drawable.sym_keyboard_shift_coquette, R.drawable.sym_keyboard_shifted_coquette, R.drawable.sym_keyboard_shift_lock_coquette,
                R.drawable.sym_keyboard_send_coquette, R.drawable.sym_keyboard_delete_coquette, R.drawable.sym_keyboard_return_coquette,
                R.drawable.sym_keyboard_search_coquette, R.drawable.sym_keyboard_go_coquette, R.drawable.sym_keyboard_done_coquette,
                R.drawable.sym_keyboard_voice_coquette, R.drawable.sym_keyboard_voice_off_coquette, R.drawable.sym_keyboard_clipboard_coquette,
                R.drawable.sym_keyboard_settings_coquette, R.drawable.sym_keyboard_smiley_coquette),
            KeyboardTheme.ICONS_SPOOKY to iconPack(
                R.drawable.sym_keyboard_shift_spooky, R.drawable.sym_keyboard_shifted_spooky, R.drawable.sym_keyboard_shift_lock_spooky,
                R.drawable.sym_keyboard_send_spooky, R.drawable.sym_keyboard_delete_spooky, R.drawable.sym_keyboard_return_spooky,
                R.drawable.sym_keyboard_search_spooky, R.drawable.sym_keyboard_go_spooky, R.drawable.sym_keyboard_done_spooky,
                R.drawable.sym_keyboard_voice_spooky, R.drawable.sym_keyboard_voice_off_spooky, R.drawable.sym_keyboard_clipboard_spooky,
                R.drawable.sym_keyboard_settings_spooky, R.drawable.sym_keyboard_smiley_spooky),
            KeyboardTheme.ICONS_SEASIDE to iconPack(
                R.drawable.sym_keyboard_shift_seaside, R.drawable.sym_keyboard_shifted_seaside, R.drawable.sym_keyboard_shift_lock_seaside,
                R.drawable.sym_keyboard_send_seaside, R.drawable.sym_keyboard_delete_seaside, R.drawable.sym_keyboard_return_seaside,
                R.drawable.sym_keyboard_search_seaside, R.drawable.sym_keyboard_go_seaside, R.drawable.sym_keyboard_done_seaside,
                R.drawable.sym_keyboard_voice_seaside, R.drawable.sym_keyboard_voice_off_seaside, R.drawable.sym_keyboard_clipboard_seaside,
                R.drawable.sym_keyboard_settings_seaside, R.drawable.sym_keyboard_smiley_seaside),
            KeyboardTheme.ICONS_ARCANE to iconPack(
                R.drawable.sym_keyboard_shift_arcane, R.drawable.sym_keyboard_shifted_arcane, R.drawable.sym_keyboard_shift_lock_arcane,
                R.drawable.sym_keyboard_send_arcane, R.drawable.sym_keyboard_delete_arcane, R.drawable.sym_keyboard_return_arcane,
                R.drawable.sym_keyboard_search_arcane, R.drawable.sym_keyboard_go_arcane, R.drawable.sym_keyboard_done_arcane,
                R.drawable.sym_keyboard_voice_arcane, R.drawable.sym_keyboard_voice_off_arcane, R.drawable.sym_keyboard_clipboard_arcane,
                R.drawable.sym_keyboard_settings_arcane, R.drawable.sym_keyboard_smiley_arcane),
            KeyboardTheme.ICONS_CAFE to iconPack(
                R.drawable.sym_keyboard_shift_cafe, R.drawable.sym_keyboard_shifted_cafe, R.drawable.sym_keyboard_shift_lock_cafe,
                R.drawable.sym_keyboard_send_cafe, R.drawable.sym_keyboard_delete_cafe, R.drawable.sym_keyboard_return_cafe,
                R.drawable.sym_keyboard_search_cafe, R.drawable.sym_keyboard_go_cafe, R.drawable.sym_keyboard_done_cafe,
                R.drawable.sym_keyboard_voice_cafe, R.drawable.sym_keyboard_voice_off_cafe, R.drawable.sym_keyboard_clipboard_cafe,
                R.drawable.sym_keyboard_settings_cafe, R.drawable.sym_keyboard_smiley_cafe),
            KeyboardTheme.ICONS_ARCADE to iconPack(
                R.drawable.sym_keyboard_shift_arcade, R.drawable.sym_keyboard_shifted_arcade, R.drawable.sym_keyboard_shift_lock_arcade,
                R.drawable.sym_keyboard_send_arcade, R.drawable.sym_keyboard_delete_arcade, R.drawable.sym_keyboard_return_arcade,
                R.drawable.sym_keyboard_search_arcade, R.drawable.sym_keyboard_go_arcade, R.drawable.sym_keyboard_done_arcade,
                R.drawable.sym_keyboard_voice_arcade, R.drawable.sym_keyboard_voice_off_arcade, R.drawable.sym_keyboard_clipboard_arcade,
                R.drawable.sym_keyboard_settings_arcade, R.drawable.sym_keyboard_smiley_arcade),
            KeyboardTheme.ICONS_NOIR to iconPack(
                R.drawable.sym_keyboard_shift_noir, R.drawable.sym_keyboard_shifted_noir, R.drawable.sym_keyboard_shift_lock_noir,
                R.drawable.sym_keyboard_send_noir, R.drawable.sym_keyboard_delete_noir, R.drawable.sym_keyboard_return_noir,
                R.drawable.sym_keyboard_search_noir, R.drawable.sym_keyboard_go_noir, R.drawable.sym_keyboard_done_noir,
                R.drawable.sym_keyboard_voice_noir, R.drawable.sym_keyboard_voice_off_noir, R.drawable.sym_keyboard_clipboard_noir,
                R.drawable.sym_keyboard_settings_noir, R.drawable.sym_keyboard_smiley_noir),
            KeyboardTheme.ICONS_SUMIE to iconPack(
                R.drawable.sym_keyboard_shift_sumie, R.drawable.sym_keyboard_shifted_sumie, R.drawable.sym_keyboard_shift_lock_sumie,
                R.drawable.sym_keyboard_send_sumie, R.drawable.sym_keyboard_delete_sumie, R.drawable.sym_keyboard_return_sumie,
                R.drawable.sym_keyboard_search_sumie, R.drawable.sym_keyboard_go_sumie, R.drawable.sym_keyboard_done_sumie,
                R.drawable.sym_keyboard_voice_sumie, R.drawable.sym_keyboard_voice_off_sumie, R.drawable.sym_keyboard_clipboard_sumie,
                R.drawable.sym_keyboard_settings_sumie, R.drawable.sym_keyboard_smiley_sumie),
            KeyboardTheme.ICONS_BLOOM to iconPack(
                R.drawable.sym_keyboard_shift_bloom, R.drawable.sym_keyboard_shifted_bloom, R.drawable.sym_keyboard_shift_lock_bloom,
                R.drawable.sym_keyboard_send_bloom, R.drawable.sym_keyboard_delete_bloom, R.drawable.sym_keyboard_return_bloom,
                R.drawable.sym_keyboard_search_bloom, R.drawable.sym_keyboard_go_bloom, R.drawable.sym_keyboard_done_bloom,
                R.drawable.sym_keyboard_voice_bloom, R.drawable.sym_keyboard_voice_off_bloom, R.drawable.sym_keyboard_clipboard_bloom,
                R.drawable.sym_keyboard_settings_bloom, R.drawable.sym_keyboard_smiley_bloom),
        ) }

        /** Icons of the dictation pad and AI mode, and what they are called on the keyboard. */
        private val usedElsewhere by lazy { mapOf(
            R.drawable.sym_keyboard_voice_rounded to ToolbarKey.VOICE.name.lowercase(Locale.US),
            R.drawable.sym_keyboard_send_rounded to  NAME_SEND_KEY,
            R.drawable.ic_dictation_delete to        NAME_DELETE_KEY,
            R.drawable.ic_dictation_new_line to      NAME_ENTER_KEY,
        ) }

        fun getAllIcons(context: Context): Map<String, List<Int>> {
            // currently active style first
            val iconStyle = context.prefs().getString(Settings.PREF_ICON_STYLE, Defaults.PREF_ICON_STYLE(context.prefs()))
            val iconsMap = keyboardIconsMaterial.entries.associateTo(HashMap()) { (name, id) ->
                val styles = when (iconStyle) {
                    KeyboardTheme.STYLE_ROUNDED -> listOfNotNull(keyboardIconsRounded[name], id)
                    else -> listOfNotNull(id, keyboardIconsRounded[name])
                }
                val packs = iconPacks.entries.sortedByDescending { it.key == iconStyle }.mapNotNull { it.value[name] }
                name to if (iconStyle in iconPacks) packs + styles else styles + packs
            }

            // add legacy shift icons
            iconsMap[NAME_SHIFT_KEY] = iconsMap[NAME_SHIFT_KEY]!! + R.drawable.sym_keyboard_shift_legacy + R.drawable.sym_keyboard_shift_legacy_rounded
            iconsMap[NAME_SHIFT_KEY_SHIFTED] = iconsMap[NAME_SHIFT_KEY_SHIFTED]!! + R.drawable.sym_keyboard_shift_legacy + R.drawable.sym_keyboard_shift_legacy_rounded
            iconsMap[NAME_SHIFT_KEY_LOCKED] = iconsMap[NAME_SHIFT_KEY_LOCKED]!! + R.drawable.sym_keyboard_shift_lock_legacy + R.drawable.sym_keyboard_shift_lock_legacy_rounded
            return iconsMap
        }

        val instance = KeyboardIconsSet()
        var needsReload = false
    }
}
