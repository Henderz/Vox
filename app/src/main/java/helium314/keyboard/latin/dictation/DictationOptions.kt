// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.core.content.edit
import helium314.keyboard.latin.R

/** Value of a [DictationOption] that means that something never happens. */
internal const val OPTION_NEVER = -1

/**
 * The adjustable timings and limits. Only the listed values can be chosen, they are all safe.
 * The recommended value is the one in [DictationConfig].
 */
internal enum class DictationOption(
    @StringRes val title: Int,
    @StringRes val explanation: Int,
    val unit: Unit,
    val values: List<Int>,
    private val get: (DictationConfig) -> Int,
    private val set: DictationConfig.(Int) -> DictationConfig,
) {
    PAUSE_AFTER_SILENCE(R.string.dictation_option_silence, R.string.dictation_option_silence_summary, Unit.SECONDS,
        listOf(15, 30, 60, 120, 180, 300, 600, OPTION_NEVER),
        { it.pauseAfterSilenceMs.toSeconds() }, { copy(pauseAfterSilenceMs = it.toMs()) }),
    KEEP_MODEL(R.string.dictation_option_keep_model, R.string.dictation_option_keep_model_summary, Unit.SECONDS,
        listOf(0, 60, 180, 300, 600, 900, 1800, OPTION_NEVER),
        { it.keepModelMs.toSeconds() }, { copy(keepModelMs = it.toMs()) }),
    PHRASE_PAUSE(R.string.dictation_option_phrase_pause, R.string.dictation_option_phrase_pause_summary, Unit.MILLISECONDS,
        listOf(100, 150, 200, 250, 300, 400, 500, 750, 1000, 1500, 2000), { it.phrasePauseMs }, { copy(phrasePauseMs = it) }),
    KEEP_DRAFT(R.string.dictation_option_keep_draft, R.string.dictation_option_keep_draft_summary, Unit.SECONDS,
        listOf(15, 30, 60, 120, 300, 600, 900, 1800), { (it.keepDraftMs / 1000).toInt() }, { copy(keepDraftMs = it * 1000L) }),
    KEEP_AI_SESSION(R.string.dictation_option_keep_ai, R.string.dictation_option_keep_ai_summary, Unit.SECONDS,
        listOf(60, 120, 300, 600, 900, 1800, 3600), { (it.keepAiSessionMs / 1000).toInt() }, { copy(keepAiSessionMs = it * 1000L) }),
    AI_REPLY_TIMEOUT(R.string.dictation_option_ai_timeout, R.string.dictation_option_ai_timeout_summary, Unit.SECONDS,
        listOf(30, 60, 120, 180, 300, 600), { (it.aiReplyTimeoutMs / 1000).toInt() }, { copy(aiReplyTimeoutMs = it * 1000L) }),
    MAX_PHRASE(R.string.dictation_option_max_phrase, R.string.dictation_option_max_phrase_summary, Unit.SECONDS,
        listOf(6, 8, 10, 12, 15, 20), { it.maxPhraseMs / 1000 }, { copy(maxPhraseMs = it * 1000) }),
    SHORT_PAUSES_AFTER(R.string.dictation_option_short_pauses, R.string.dictation_option_short_pauses_summary, Unit.SECONDS,
        listOf(3, 4, 5, 6, 8, 10, 15, 20), { it.shortPausesAfterMs / 1000 }, { copy(shortPausesAfterMs = it * 1000) }),
    UPDATE_INTERVAL(R.string.dictation_option_update, R.string.dictation_option_update_summary, Unit.MILLISECONDS,
        listOf(100, 200, 300, 500, 750, 1000, 1500, 2000), { it.updateIntervalMs }, { copy(updateIntervalMs = it) }),
    TRAILING_SILENCE(R.string.dictation_option_trailing, R.string.dictation_option_trailing_summary, Unit.MILLISECONDS,
        listOf(0, 100, 200, 300, 400, 600, 800, 1000), { it.trailingSilenceMs }, { copy(trailingSilenceMs = it) }),
    LEAD(R.string.dictation_option_lead, R.string.dictation_option_lead_summary, Unit.MILLISECONDS,
        listOf(100, 200, 300, 400, 500, 600, 800, 1000), { it.leadMs }, { copy(leadMs = it) }),
    MIN_SPEECH(R.string.dictation_option_min_speech, R.string.dictation_option_min_speech_summary, Unit.MILLISECONDS,
        listOf(100, 150, 200, 250, 300, 400, 500, 750, 1000), { it.minSpeechMs }, { copy(minSpeechMs = it) }),
    WAITING_AUDIO(R.string.dictation_option_waiting, R.string.dictation_option_waiting_summary, Unit.SECONDS,
        listOf(30, 60, 120, 180), { it.maxWaitingAudioMs / 1000 }, { copy(maxWaitingAudioMs = it * 1000) }),
    UNDO(R.string.dictation_option_undo, R.string.dictation_option_undo_summary, Unit.SECONDS,
        listOf(3, 5, 10, 15, 30), { (it.undoMs / 1000).toInt() }, { copy(undoMs = it * 1000L) }),
    THRESHOLD(R.string.dictation_option_threshold, R.string.dictation_option_threshold_summary, Unit.PERCENT,
        listOf(20, 30, 40, 50, 60, 70, 80, 90), { Math.round(it.speechThreshold * 100) }, { copy(speechThreshold = it / 100f) }),
    THREADS(R.string.dictation_option_threads, R.string.dictation_option_threads_summary, Unit.NONE,
        listOf(1, 2, 3, 4), { it.threads }, { copy(threads = it) });

    enum class Unit { SECONDS, MILLISECONDS, PERCENT, NONE }

    val key = "dictation_option_" + name.lowercase()
    val recommended get() = get(DictationConfig())

    /** Invalid stored values, e.g. from a changed backup, are ignored. */
    fun read(prefs: SharedPreferences) = prefs.getInt(key, recommended).takeIf { it in values } ?: recommended

    /** The recommended value is not stored, so it changes if we recommend something else later. */
    fun write(prefs: SharedPreferences, value: Int) = prefs.edit {
        if (value == recommended) remove(key) else putInt(key, value)
    }

    fun applyTo(config: DictationConfig, value: Int) = config.set(value)

    companion object {
        val basic = listOf(PAUSE_AFTER_SILENCE, KEEP_MODEL, PHRASE_PAUSE)
        val advanced = entries - basic.toSet()

        fun config(prefs: SharedPreferences): DictationConfig {
            val config = entries.fold(DictationConfig()) { config, option -> option.applyTo(config, option.read(prefs)) }
            return config.copy(shortPausesAfterMs = minOf(config.shortPausesAfterMs, config.maxPhraseMs))
        }

        private fun Long?.toSeconds() = if (this == null) OPTION_NEVER else (this / 1000).toInt()
        private fun Int.toMs() = if (this == OPTION_NEVER) null else this * 1000L
    }
}
