// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

/**
 * All timings and limits of dictation with their recommended values.
 * Speech detection, update interval and threads are those of the SherpaOnnxSimulateStreamingAsr sample app.
 */
data class DictationConfig(
    /** The microphone is paused after this time without speech, null for never. */
    val pauseAfterSilenceMs: Long? = 120_000,
    /** The model is unloaded after this time without use, null for only when Android needs the memory. */
    val keepModelMs: Long? = 180_000,
    val keepDraftMs: Long = 120_000,
    /** The versions of AI mode. */
    val keepAiSessionMs: Long = 900_000,
    /** How long AI mode waits for a reply. */
    val aiReplyTimeoutMs: Long = 120_000,
    val undoMs: Long = 5_000,
    /** A pause this long ends a phrase. */
    val phrasePauseMs: Int = 250,
    val minSpeechMs: Int = 250,
    val speechThreshold: Float = 0.5f,
    val maxPhraseMs: Int = 10_000,
    /** From this phrase length on, much shorter pauses end it. */
    val shortPausesAfterMs: Int = 5_000,
    val updateIntervalMs: Int = 200,
    /** Silence the model hears after a finished phrase, so it doesn't miss the last word. */
    val trailingSilenceMs: Int = 400,
    /** Audio used from before the moment speech was detected. */
    val leadMs: Int = 400,
    val maxWaitingAudioMs: Int = 120_000,
    val threads: Int = 2,
    /** Don't use the ort.config of the split model: faster, but Android can't reclaim the memory of the weights. */
    val fasterMoreMemory: Boolean = false,
    /** Use the cleanup model. It's never loaded if this is off. */
    val cleanUp: Boolean = false,
)

internal const val SAMPLE_RATE = 16_000
internal fun msToSamples(ms: Int) = ms * (SAMPLE_RATE / 1000)
internal fun samplesToMs(samples: Int) = samples / (SAMPLE_RATE / 1000)
