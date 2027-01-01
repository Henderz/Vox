// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import helium314.keyboard.latin.dictation.cleanup.ProtectedWords
import helium314.keyboard.latin.dictation.cleanup.TextCleaner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpeechWorkerTest {
    private var now = 1000L
    private var transcriptionMs = 50L
    private var loadFails = 0
    private var lowMemory = false
    private var transcriptionFails = false
    private var loads = 0
    private var closed = 0
    private val clips = mutableListOf<Int>() // lengths in ms
    private val loadStates = mutableListOf<SpeechWorker.LoadState>()

    private var cleanerLoads = 0
    private var cleanerClosed = 0
    private var cleanerWorks = true
    private val cleaned = mutableListOf<String?>()
    private val cleaner = object : TextCleaner {
        override fun clean(text: String, terms: ProtectedWords) = when (text) {
            "slow" -> null
            "error" -> throw IllegalStateException()
            else -> "clean $text"
        }
        override fun close() { cleanerClosed++ }
    }
    private fun clean(text: String) = queue.add(QueueItem.Clean(text, ProtectedWords()) { cleaned.add(it) })

    private val recognizer = FakeRecognizer(
        onClip = { if (transcriptionFails) throw RuntimeException(); clips.add(samplesToMs(it)); now += transcriptionMs },
        onClose = { closed++ }
    )

    private class Receiver : PhraseReceiver {
        override var isActive = true
        val live = mutableListOf<Pair<Long, String>>()
        val phrases = mutableListOf<Pair<Long, String>>()
        val text get() = phrases.map { it.second }.filter { it.isNotEmpty() }.joinToString(" | ")
        override fun onLive(id: Long, text: String) { live.add(id to text) }
        override fun onPhrase(id: Long, text: String) { phrases.add(id to text) }
    }

    private val queue = AudioQueue(msToSamples(120_000))
    private val stats = DictationStats()
    private val worker = SpeechWorker(queue, {
        loads++
        if (lowMemory) throw ModelLoadException(true)
        if (loadFails-- > 0) throw ModelLoadException(false)
        SpeechTools(recognizer, FakeDetector())
    }, { now }, { stats }, { loadStates.add(it) }, loadCleaner = { cleanerLoads++; if (cleanerWorks) cleaner else null })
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
        queue.open()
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
    }

    @Test fun audioBeforeTheModelIsLoadedIsNotLost() {
        queue.open()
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
        var done = 0
        start()
        speak(1, 1000)
        // the tap was 50 ms after the last audio was read
        queue.add(QueueItem.Switch(next) { assertEquals("1 2", receiver.text); done++ }, queue.position + 800)
        assertEquals(0, done)
        speak(2, 1000); speak(0, 600)
        assertEquals("1 2", receiver.text) // 50 ms of the next word are before the tap
        assertEquals(1, done)
        assertEquals("2", next.text)
    }

    @Test fun switchWaitingForAudioIsDoneWhenTheMicrophoneStops() {
        val next = Receiver()
        var done = 0
        start()
        speak(1, 1000)
        queue.add(QueueItem.Switch(next) { assertEquals("1", receiver.text); done++ }, AudioQueue.END)
        stop()
        work()
        assertEquals("1", receiver.text)
        assertEquals(1, done)
        assertEquals("", next.text)
    }

    @Test fun commandForTheEndIsNotForgottenIfTheMicrophoneAlreadyStopped() {
        var done = 0
        start()
        speak(1, 1000)
        stop()
        queue.add(QueueItem.Switch(Receiver()) { done++ }, AudioQueue.END)
        work()
        assertEquals(1, done)
    }

    @Test fun veryShortAudioAfterSwitchingWhileSpeaking() {
        start()
        speak(1, 1500)
        queue.add(QueueItem.Switch(receiver), queue.position)
        work()
        assertTrue(queue.add(ShortArray(1) { 327 }))
        work()
        speak(2, 1000); speak(0, 600)
        assertEquals(SpeechWorker.LoadState.LOADED, worker.loadState)
        assertTrue(receiver.text.endsWith("2"), receiver.text)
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

    @Test fun queueIsBusyUntilTheLastItemWasProcessed() {
        queue.add(QueueItem.Flush)
        assertTrue(queue.isBusy)
        queue.take(0)
        assertTrue(queue.isEmpty)
        assertTrue(queue.isBusy)
        queue.onProcessed()
        assertFalse(queue.isBusy)
    }

    @Test fun workerIsNotBusyAfterAnError() {
        start()
        speak(1, 1000)
        transcriptionFails = true
        stop()
        work()
        assertFalse(queue.isBusy)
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

    @Test fun modelIsNotLoadedAgainAfterUnloading() {
        start()
        speak(1, 1000)
        stop()
        work()
        start() // still loaded
        speak(2, 1000)
        stop()
        work()
        now += 200_000
        work()
        assertEquals(SpeechWorker.LoadState.UNLOADED, worker.loadState)
        assertEquals(1, loads)
    }

    @Test fun errorWhileTranscribingIsReportedAndCanBeRetried() {
        start()
        speak(1, 1000)
        transcriptionFails = true
        speak(0, 600)
        assertEquals(SpeechWorker.LoadState.FAILED, worker.loadState)
        transcriptionFails = false
        audio(2, 1000)
        worker.requestLoad()
        work()
        stop()
        work()
        assertEquals("2", receiver.text)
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

    @Test fun cleanupModelIsNeverLoadedWhenOff() {
        start()
        speak(1, 1000); speak(0, 600)
        clean("text")
        work()
        assertEquals(listOf<String?>(null), cleaned)
        assertEquals(0, cleanerLoads)
    }

    @Test fun cleanupModelIsReadyBeforeTheFirstPhrase() {
        worker.config = worker.config.copy(cleanUp = true)
        start()
        speak(0, 100)
        assertEquals(1, cleanerLoads)
        speak(1, 1000); speak(0, 600)
        clean("text"); clean("slow"); clean("error")
        speak(2, 1000); speak(0, 600) // an error doesn't stop dictation
        assertEquals(listOf("clean text", null, null), cleaned)
        assertEquals("1 | 2", receiver.text)
        assertEquals(1, cleanerLoads)
        assertEquals(1, loads)
        assertEquals(3, stats.cleanups?.count)
        assertEquals(2, stats.failedCleanups)
        stop()
        worker.requestUnload()
        work()
        assertEquals(1, cleanerClosed)
    }

    @Test fun turningCleanupOffFreesItsMemory() {
        worker.config = worker.config.copy(cleanUp = true)
        start()
        speak(1, 1000)
        worker.config = worker.config.copy(cleanUp = false)
        speak(1, 100)
        assertEquals(1, cleanerClosed)
        assertEquals(1, loads) // the speech model stays
        assertEquals(SpeechWorker.LoadState.LOADED, worker.loadState)
    }

    @Test fun lowMemoryFreesTheCleanupModelFirst() {
        worker.config = worker.config.copy(cleanUp = true)
        start()
        speak(1, 1000)
        worker.cleanupPaused = true
        speak(1, 500); speak(0, 600)
        clean("text")
        work()
        assertEquals(1, cleanerClosed)
        assertEquals(listOf<String?>(null), cleaned)
        assertEquals("1", receiver.text)
    }

    @Test fun textCanBeCleanedAfterUnloading() {
        worker.config = worker.config.copy(cleanUp = true)
        clean("text")
        work()
        assertEquals(listOf<String?>("clean text"), cleaned)
        assertEquals(1, cleanerClosed)
        assertEquals(0, loads)
    }

    @Test fun brokenCleanupModelIsOnlyTriedOnce() {
        cleanerWorks = false
        worker.config = worker.config.copy(cleanUp = true)
        start()
        speak(1, 1000); speak(0, 600)
        clean("text"); clean("text")
        work()
        assertEquals(listOf<String?>(null, null), cleaned)
        assertEquals(1, cleanerLoads)
    }
}
