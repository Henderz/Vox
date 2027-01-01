// SPDX-License-Identifier: GPL-3.0-only
// The way audio is split into phrases and transcribed again and again is adapted from Home.kt of the
// SherpaOnnxSimulateStreamingAsr sample in https://github.com/k2-fsa/sherpa-onnx (v2.0.4, Apache-2.0).
package helium314.keyboard.latin.dictation

/** Transcribes complete audio clips. */
internal interface SpeechRecognizer : AutoCloseable {
    fun transcribe(samples: FloatArray): String
}

/** Detects speech in windows of [WINDOW_SIZE] samples. Positions count from the last [reset]. */
internal interface SpeechDetector : AutoCloseable {
    fun accept(window: FloatArray)
    val isSpeech: Boolean
    /** The next finished piece of speech, or null. */
    fun nextSegment(): LongRange?
    fun reset()
}

internal const val WINDOW_SIZE = 512

/**
 * Splits audio into phrases and transcribes them. Everything happens on the calling thread, so there is never more than
 * one transcription at a time.
 */
internal class PhraseProcessor(
    private val config: DictationConfig,
    private val detector: SpeechDetector,
    private val recognizer: SpeechRecognizer,
    private val clock: () -> Long,
    private val stats: DictationStats,
    /** Ids must never repeat, also not for a new processor after the model was unloaded. */
    private val nextPhraseId: () -> Long,
) {
    // audio[0] has the position [start] since the last reset
    private var audio = FloatArray(SAMPLE_RATE * 20)
    private var size = 0
    private var start = 0L
    private val end get() = start + size
    private var detected = 0L // position up to which the detector has the audio
    private var earliest = 0L // audio before belongs to another phrase

    private var phraseStart = NONE
    private var phraseId = 0L
    private var lastUpdateEnd = 0L
    private val window = FloatArray(WINDOW_SIZE)

    /** True if no audio was heard since the last [reset]. */
    val isEmpty get() = end == 0L

    /** True while something is being said. */
    val isInPhrase get() = phraseStart != NONE

    /** When speech was heard last, in the time of [clock]. */
    @Volatile var lastSpeechAt = 0L
        private set

    fun accept(pcm: ShortArray, receiver: PhraseReceiver?) {
        append(pcm)
        while (detected + WINDOW_SIZE <= end) {
            audio.copyInto(window, 0, (detected - start).toInt(), (detected - start).toInt() + WINDOW_SIZE)
            detector.accept(window)
            detected += WINDOW_SIZE
            if (detector.isSpeech) {
                lastSpeechAt = clock()
                if (phraseStart == NONE) startPhrase(detected - msToSamples(config.leadMs))
            }
            while (true) {
                val segment = detector.nextSegment() ?: break
                finishPhrase(maxOf(segment.first, earliest), segment.last + 1, receiver)
            }
            if (phraseStart != NONE && detected - phraseStart >= msToSamples(config.maxPhraseMs)) {
                val cut = quietestPosition(detected - 2 * SAMPLE_RATE, detected)
                finishPhrase(phraseStart, cut, receiver)
                startPhrase(cut)
            }
        }
        trim()
    }

    /** Transcribes the unfinished phrase if it's time for an update. */
    fun updateLive(receiver: PhraseReceiver?) {
        val now = clock()
        if (phraseStart == NONE || receiver?.isActive != true || now - lastUpdateEnd <= config.updateIntervalMs) return
        val id = phraseId
        val text = transcribe(phraseStart, detected, isUpdate = true)
        lastUpdateEnd = clock()
        if (text.isNotBlank()) receiver.onLive(id, text)
    }

    /** Finishes the current phrase at the end of the audio. If the speech continues, it's a new phrase. */
    fun finish(receiver: PhraseReceiver?) {
        if (phraseStart == NONE) return
        finishPhrase(phraseStart, end, receiver)
        if (detector.isSpeech) startPhrase(end)
    }

    fun discard(id: Long) {
        if (phraseStart == NONE || phraseId != id) return
        phraseStart = NONE
        earliest = end
        if (detector.isSpeech) startPhrase(end)
    }

    /** Forgets all audio. */
    fun reset() {
        audio.fill(0f)
        window.fill(0f)
        size = 0
        start = 0
        detected = 0
        earliest = 0
        phraseStart = NONE
        detector.reset()
    }

    private fun startPhrase(position: Long) {
        phraseStart = position.coerceAtLeast(maxOf(earliest, start))
        phraseId = nextPhraseId()
        lastUpdateEnd = clock()
    }

    private fun finishPhrase(from: Long, to: Long, receiver: PhraseReceiver?) {
        val id = if (phraseStart == NONE) nextPhraseId() else phraseId
        phraseStart = NONE
        earliest = maxOf(earliest, to)
        if (receiver?.isActive != true) return
        val text = if (to - from < MIN_SAMPLES) "" else transcribe(from, to, isUpdate = false)
        receiver.onPhrase(id, text.trim())
    }

    private fun transcribe(from: Long, to: Long, isUpdate: Boolean): String {
        val first = (maxOf(from, start) - start).toInt()
        val last = (minOf(to, end) - start).toInt()
        if (last <= first) return ""
        val silence = if (isUpdate) 0 else msToSamples(config.trailingSilenceMs)
        val samples = FloatArray(last - first + silence)
        audio.copyInto(samples, 0, first, last)
        val startTime = clock()
        val text = recognizer.transcribe(samples)
        stats.addTranscription(samplesToMs(last - first), clock() - startTime, if (isUpdate) config.updateIntervalMs else null)
        samples.fill(0f)
        return text
    }

    /** The middle of the quietest 100 ms. */
    private fun quietestPosition(from: Long, to: Long): Long {
        val block = SAMPLE_RATE / 10
        var best = to
        var bestEnergy = Double.MAX_VALUE
        var position = maxOf(from, phraseStart + block, start)
        while (position + block <= to) {
            var energy = 0.0
            val offset = (position - start).toInt()
            for (i in offset until offset + block) energy += audio[i].toDouble() * audio[i]
            if (energy < bestEnergy) {
                bestEnergy = energy
                best = position + block / 2
            }
            position += block / 4
        }
        return best
    }

    private fun append(pcm: ShortArray) {
        if (size + pcm.size > audio.size) audio = audio.copyOf(maxOf(audio.size * 2, size + pcm.size))
        for (i in pcm.indices) audio[size + i] = pcm[i] / 32768f
        size += pcm.size
    }

    /** Removes audio that is not needed any more. The detector may still report speech that started a moment ago. */
    private fun trim() {
        val keepFrom = if (phraseStart != NONE) phraseStart else end - SAMPLE_RATE - msToSamples(config.leadMs + config.minSpeechMs)
        // a phrase may start after what the detector has, if the one before was finished while speaking
        val remove = (minOf(keepFrom, detected) - start).toInt()
        if (remove < SAMPLE_RATE) return // not worth copying
        audio.copyInto(audio, 0, remove, size)
        audio.fill(0f, size - remove, size)
        size -= remove
        start += remove
    }

    companion object {
        private const val NONE = -1L
        private const val MIN_SAMPLES = SAMPLE_RATE / 10
    }
}
