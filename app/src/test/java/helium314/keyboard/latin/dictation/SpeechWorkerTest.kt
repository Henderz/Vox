// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A "word" is audio with a constant level, and the fake recognizer writes the level of each. Level 0 is silence. */
class SpeechWorkerTest {
    private var now = 1000L
    private var transcriptionMs = 50L
    private var loadFails = 0
    private var lowMemory = false
    private var loads = 0
    private var closed = 0
    private var running = 0
    private val clips = mutableListOf<Int>() // lengths in ms
    private val loadStates = mutableListOf<SpeechWorker.LoadState>()

    private inner class FakeRecognizer : SpeechRecognizer {
        override fun transcribe(samples: FloatArray): String {
            assertEquals(1, ++running)
            clips.add(samplesToMs(samples.size))
            now += transcriptionMs
            val words = mutableListOf<Int>()
            var last = 0
            for (s in samples) {
                val level = Math.round(s * 100)
                if (level != last && level > 0) words.add(level)
                last = level
            }
            running--
            return words.joinToString(" ")
        }
        override fun close() { closed++ }
    }

    /** Like Silero: speech is reported after 250 ms of it, and ends after 250 ms of silence */
    private class FakeDetector : SpeechDetector {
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

    private class Receiver : PhraseReceiver {
        override var isActive = true
        val live = mutableListOf<Pair<Long, String>>()
        val phrases = mutableListOf<Pair<Long, String>>()
        var caughtUp = 0
        val text get() = phrases.map { it.second }.filter { it.isNotEmpty() }.joinToString(" | ")
        override fun onLive(id: Long, text: String) { live.add(id to text) }
        override fun onPhrase(id: Long, text: String) { phrases.add(id to text) }
        override fun onCaughtUp() { caughtUp++ }
    }

    private val queue = AudioQueue(msToSamples(120_000))
    private val stats = DictationStats()
    private val worker = SpeechWorker(queue, {
        loads++
        if (lowMemory) throw ModelLoadException(true)
        if (loadFails-- > 0) throw ModelLoadException(false)
        SpeechTools(FakeRecognizer(), FakeDetector())
    }, { now }, stats, { loadStates.add(it) })
    private val receiver = Receiver()

    private fun work() { while (worker.step(wait = false)) { /* continue */ } }
    private fun audio(level: Int, ms: Int) {
        repeat(ms / 100) { assertTrue(queue.add(ShortArray(1600) { (level * 327.68).toInt().toShort() })) }
    }
    /** records in real time, i.e. the worker gets every 100 ms immediately, unless it's busy */
    private fun speak(level: Int, ms: Int) = repeat(ms / 100) {
        audio(level, 100)
        now += 100
        work()
    }
    private fun start() {
        queue.add(QueueItem.Switch(receiver))
        worker.isRecording = true
        worker.requestLoad()
    }
    private fun stop() {
        queue.add(QueueItem.Flush)
        worker.isRecording = false
    }

    @Test fun phraseIsUpdatedAndFinishedAtAPause() {
        start()
        speak(1, 1000); speak(2, 1000); speak(0, 600)
        assertEquals("1 2", receiver.text)
        assertTrue(receiver.live.size > 4)
        assertEquals(receiver.live.first().first, receiver.phrases.single().first) // the same phrase
        assertEquals("1", receiver.live.first().second)
        // finished phrases get 400 ms of silence, updates don't
        assertTrue(clips.last() in 2300..2700, clips.last().toString())
    }

    @Test fun stoppingFinishesThePhrase() {
        start()
        speak(3, 800)
        stop()
        work()
        assertEquals("3", receiver.text)
        assertEquals(1, receiver.caughtUp)
    }

    @Test fun audioBeforeTheModelIsLoadedIsNotLost() {
        queue.add(QueueItem.Switch(receiver))
        worker.isRecording = true
        audio(1, 2000); audio(0, 600); audio(2, 1000); audio(0, 600); audio(3, 1000)
        worker.requestLoad()
        work()
        assertEquals("1 | 2", receiver.text)
        assertEquals(0, receiver.live.size)
        speak(3, 300)
        // only the last phrase is shown while it's spoken, no updates for what was waiting
        assertEquals(setOf("3"), receiver.live.map { it.second }.toSet())
        stop()
        work()
        assertEquals("1 | 2 | 3", receiver.text)
    }

    @Test fun audioIsKeptWhenLoadingFails() {
        loadFails = 1
        start()
        audio(4, 1000)
        work()
        assertEquals(SpeechWorker.LoadState.FAILED, worker.loadState)
        assertFalse(worker.isBusy)
        audio(0, 600)
        work()
        assertEquals("", receiver.text)
        worker.requestLoad()
        work()
        assertEquals("4", receiver.text)
        assertEquals(2, loads)
    }

    @Test fun lowMemoryIsReported() {
        lowMemory = true
        start()
        work()
        assertEquals(SpeechWorker.LoadState.FAILED_LOW_MEMORY, worker.loadState)
    }

    @Test fun updatesAreSkippedWhenThePhoneIsSlow() {
        transcriptionMs = 1000
        start()
        repeat(4) {
            audio(1, 1000) // arrived while the last transcription was running
            now += 250
            work()
        }
        assertEquals(3, receiver.live.size) // none when the phrase starts, then one per second
        assertTrue(stats.skippedUpdates >= 15)
        assertEquals(0, queue.waitingSamples)
    }

    @Test fun updatesCanBePaused() {
        worker.livePaused = true
        start()
        speak(1, 2000); speak(0, 600)
        assertEquals(0, receiver.live.size)
        assertEquals("1", receiver.text)
    }

    @Test fun longSpeechIsCutAtTheQuietestPointWithoutLosingAnything() {
        start()
        for (i in 1..5) speak(10 + i, 1800)
        speak(1, 200) // quiet, but not silent
        speak(20, 3000)
        speak(0, 600)
        assertEquals(2, receiver.phrases.count { it.second.isNotEmpty() })
        val words = receiver.phrases.flatMap { it.second.split(" ") }
        assertEquals(listOf("11", "12", "13", "14", "15", "1", "1", "20"), words)
        assertTrue(clips.all { it <= 10_500 }, clips.max().toString())
        assertEquals(receiver.phrases.size, receiver.phrases.distinctBy { it.first }.size)
    }

    @Test fun speechAfterSwitchingBelongsToTheNextReceiver() {
        val next = Receiver()
        start()
        speak(1, 1000)
        // the tap was 50 ms after the last audio was read
        queue.add(QueueItem.Switch(next), queue.position + 800)
        assertEquals(0, receiver.caughtUp)
        speak(2, 1000); speak(0, 600)
        assertEquals("1 2", receiver.text) // 50 ms of the next word are before the tap
        assertEquals(1, receiver.caughtUp)
        assertEquals("2", next.text)
    }

    @Test fun switchWaitingForAudioIsDoneWhenTheMicrophoneStops() {
        val next = Receiver()
        start()
        speak(1, 1000)
        queue.add(QueueItem.Switch(next), queue.position + 1600)
        stop()
        work()
        assertEquals("1", receiver.text)
        assertEquals(1, receiver.caughtUp)
        assertEquals(1, next.caughtUp)
    }

    @Test fun discardedPhraseNeverArrives() {
        start()
        speak(1, 1000)
        val id = receiver.live.last().first
        queue.add(QueueItem.Discard(id), queue.position)
        speak(2, 1000); speak(0, 600)
        assertEquals("2", receiver.text)
        assertFalse(receiver.phrases.any { it.first == id })
    }

    @Test fun discardDoesNotTouchTheNextPhrase() {
        start()
        speak(1, 1000); speak(0, 600)
        val finished = receiver.phrases.single().first
        speak(2, 1000)
        queue.add(QueueItem.Discard(finished), queue.position)
        speak(0, 600)
        assertEquals("1 | 2", receiver.text)
    }

    @Test fun nothingIsTranscribedForInactiveReceivers() {
        start()
        speak(1, 1000)
        receiver.isActive = false
        val count = clips.size
        speak(2, 1000); speak(0, 600)
        assertEquals(count, clips.size)
        assertEquals("", receiver.text)
    }

    @Test fun erasedAudioIsGone() {
        start()
        audio(1, 1000)
        work()
        audio(2, 1000)
        queue.erase()
        receiver.isActive = false
        assertEquals(0, queue.waitingSamples)
        work()
        val next = Receiver()
        queue.add(QueueItem.Switch(next))
        speak(3, 1000); speak(0, 600)
        assertEquals("", receiver.text)
        assertEquals("3", next.text)
    }

    @Test fun queueIsLimited() {
        val small = AudioQueue(3200)
        assertTrue(small.add(ShortArray(1600)))
        assertTrue(small.add(ShortArray(1600)))
        assertFalse(small.add(ShortArray(1600)))
        assertEquals(3200, small.position)
    }

    @Test fun modelIsUnloadedAfterSomeTimeWithoutUse() {
        start()
        speak(1, 1000)
        now += 1_000_000 // the microphone is still on
        work()
        assertEquals(SpeechWorker.LoadState.LOADED, worker.loadState)
        stop()
        work()
        now += 179_000
        work()
        assertEquals(SpeechWorker.LoadState.LOADED, worker.loadState)
        now += 2_000
        work()
        assertEquals(SpeechWorker.LoadState.UNLOADED, worker.loadState)
        assertEquals(1, closed)
        // and loaded again, ids continue
        start()
        speak(2, 1000); speak(0, 600)
        assertEquals("1 | 2", receiver.text)
        assertEquals(2, receiver.phrases.distinctBy { it.first }.size)
    }

    @Test fun unloadingWaitsForTheLastPhrase() {
        start()
        speak(1, 1000)
        audio(2, 500)
        stop()
        worker.requestUnload()
        work()
        assertEquals("1 2", receiver.text)
        assertEquals(SpeechWorker.LoadState.UNLOADED, worker.loadState)
    }

    @Test fun changedConfigReloadsTheModel() {
        start()
        speak(1, 1000)
        worker.config = worker.config.copy(keepModelMs = 1)
        stop()
        worker.config = worker.config.copy(keepModelMs = 180_000, fasterMoreMemory = true)
        work()
        start()
        speak(2, 1000); speak(0, 600)
        assertEquals(2, loads)
        assertEquals("1 | 2", receiver.text)
    }
}
