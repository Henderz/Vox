// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals

/** A "word" is audio with a constant level, and this writes the level of each. Level 0 is silence. */
internal class FakeRecognizer(private val onClip: (Int) -> Unit = { }, private val onClose: () -> Unit = { }) : SpeechRecognizer {
    private val running = AtomicInteger()

    override fun transcribe(samples: FloatArray): String {
        assertEquals(1, running.incrementAndGet()) // never two at once
        try {
            onClip(samples.size)
        } catch (e: RuntimeException) {
            running.decrementAndGet()
            throw e
        }
        val words = mutableListOf<Int>()
        var last = 0
        for (s in samples) {
            val level = Math.round(s * 100)
            if (level != last && level > 0) words.add(level)
            last = level
        }
        running.decrementAndGet()
        return words.joinToString(" ")
    }

    override fun close() = onClose()
}

/** Like Silero: speech is reported after 250 ms of it, and ends after 250 ms of silence */
internal class FakeDetector : SpeechDetector {
    private var position = 0L
    private var speechWindows = 0
    private var silentWindows = 0
    private var begin = -1L
    private val segments = ArrayDeque<LongRange>()
    override val isSpeech get() = begin >= 0
    override fun accept(window: FloatArray) {
        position += window.size
        if (window.any { it > 0.005f }) { speechWindows++; silentWindows = 0 } else { silentWindows++; if (begin < 0) speechWindows = 0 }
        if (begin < 0 && speechWindows >= 8) begin = maxOf(0, position - 10 * window.size)
        if (begin >= 0 && silentWindows >= 8) {
            segments.add(begin until position - 7 * window.size)
            begin = -1
            speechWindows = 0
        }
    }
    override fun nextSegment() = segments.removeFirstOrNull()
    override fun reset() { position = 0; speechWindows = 0; silentWindows = 0; begin = -1; segments.clear() }
    override fun close() { }
}
