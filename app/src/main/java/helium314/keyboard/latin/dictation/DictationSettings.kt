// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import helium314.keyboard.latin.dictation.ai.AiPrompt
import helium314.keyboard.latin.dictation.text.TextRules
import helium314.keyboard.latin.dictation.text.VocabularyTerm
import helium314.keyboard.latin.dictation.text.WordReplacement
import helium314.keyboard.latin.dictation.text.WordReplacements
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.utils.protectedPrefs
import kotlinx.serialization.json.Json

/** Reads and writes the settings of dictation. */
internal object DictationSettings {
    const val PREF_FASTER = "dictation_faster_more_memory"
    const val PREF_REPLACE_WORDS = "dictation_replace_words"
    const val PREF_USE_VOCABULARY = "dictation_use_vocabulary"
    const val PREF_SPOKEN_FORMATTING = "dictation_spoken_formatting"
    const val PREF_REMOVE_FILLERS = "dictation_remove_fillers"
    const val PREF_FIX_CAPITALS = "dictation_fix_capitals"
    const val PREF_CLEAN_UP = "dictation_clean_up"
    private const val PREF_REPLACEMENTS = "dictation_replacements"
    private const val PREF_VOCABULARY = "dictation_vocabulary"
    private const val PREF_AI_PROMPT = "dictation_ai_prompt"
    const val MAX_AI_PROMPT_LENGTH = 20_000

    private val json = Json { ignoreUnknownKeys = true }

    fun config(context: Context): DictationConfig {
        val prefs = context.prefs()
        return DictationOption.config(prefs).copy(fasterMoreMemory = prefs.getBoolean(PREF_FASTER, false))
    }

    /** Whether to use the cleanup model. It has to be imported first, so it's on by default. */
    fun cleansUp(context: Context) =
        context.prefs().getBoolean(PREF_CLEAN_UP, true) && CleanupModelFile.store(context).isInstalled

    fun textRules(context: Context): TextRules {
        val prefs = context.prefs()
        val default = TextRules()
        return TextRules(
            replaceWords = prefs.getBoolean(PREF_REPLACE_WORDS, default.replaceWords),
            replacements = replacements(context),
            useVocabulary = prefs.getBoolean(PREF_USE_VOCABULARY, default.useVocabulary),
            vocabulary = vocabulary(context),
            spokenFormatting = prefs.getBoolean(PREF_SPOKEN_FORMATTING, default.spokenFormatting),
            removeFillers = prefs.getBoolean(PREF_REMOVE_FILLERS, default.removeFillers),
            fixCapitals = prefs.getBoolean(PREF_FIX_CAPITALS, default.fixCapitals),
        )
    }

    // The lists may contain names, so they can only be read after the phone was unlocked. Dictation needs that anyway.
    fun replacements(context: Context): List<WordReplacement> =
        WordReplacements.valid(read(context.protectedPrefs(), PREF_REPLACEMENTS))

    fun vocabulary(context: Context): List<VocabularyTerm> = read(context.protectedPrefs(), PREF_VOCABULARY)

    fun saveReplacements(context: Context, list: List<WordReplacement>) =
        context.protectedPrefs().edit { putString(PREF_REPLACEMENTS, json.encodeToString(list)) }

    fun saveVocabulary(context: Context, list: List<VocabularyTerm>) =
        context.protectedPrefs().edit { putString(PREF_VOCABULARY, json.encodeToString(list)) }

    /** Can contain something about the user too. */
    fun aiPrompt(context: Context): String =
        context.protectedPrefs().getString(PREF_AI_PROMPT, null)?.takeIf { it.isNotBlank() } ?: AiPrompt.DEFAULT

    /** Null for the default. That one is not stored, so that changes in new versions are used. */
    fun saveAiPrompt(context: Context, prompt: String?) = context.protectedPrefs().edit {
        if (prompt.isNullOrBlank() || prompt.trim() == AiPrompt.DEFAULT) remove(PREF_AI_PROMPT)
        else putString(PREF_AI_PROMPT, prompt.trim())
    }

    private inline fun <reified T> read(prefs: SharedPreferences, key: String): List<T> =
        prefs.getString(key, null)?.let { runCatching { json.decodeFromString<List<T>>(it) }.getOrNull() }.orEmpty()
}
