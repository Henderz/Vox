// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.RequiresApi
import helium314.keyboard.latin.dictation.cleanup.ProtectedWords
import helium314.keyboard.latin.dictation.cleanup.TextCleaner
import kotlin.concurrent.thread

/**
 * Turns speech into phrases for a [PhraseReceiver]. Used on the main thread, and calls back there.
 * Recording and transcribing have their own threads.
 */
@RequiresApi(Build.VERSION_CODES.O)
internal class DictationEngine(
    context: Context,
    loadModels: (DictationConfig) -> SpeechTools,
    loadCleaner: (DictationConfig) -> TextCleaner?,
    private val listener: Listener
) {
    interface Listener {
        /** The microphone, the model or the amount of waiting work changed. */
        fun onEngineChanged()
        fun onLevel(level: Float)
        fun onRecordingStopped(reason: StopReason?)
    }

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val queue = AudioQueue(msToSamples(DictationConfig().maxWaitingAudioMs))
    private val worker = SpeechWorker(
        queue = queue,
        load = loadModels,
        clock = SystemClock::elapsedRealtime,
        stats = DictationShared::stats,
        onLoadStateChanged = { main.post(listener::onEngineChanged) },
        onPhraseFinished = {
            measureMemory()
            main.post(listener::onEngineChanged)
        },
        loadCleaner = loadCleaner,
    )
    private val recorder: MicRecorder = MicRecorder(appContext, queue, worker, object : MicRecorder.Listener {
        override fun onLevel(level: Float) = listener.onLevel(level)
        override fun onRecordingStopped(reason: StopReason?) {
            main.removeCallbacks(silenceCheck)
            listener.onRecordingStopped(reason)
        }
    })

    @Volatile private var closed = false
    private var currentReceiver: PostingReceiver? = null
    private var nextMemoryMeasurement = 0L

    private var heardAt = 0L
    /** The last time something was heard, or may have been because it is not transcribed yet. Initially the start. */
    val quietSince: Long get() {
        if (worker.loadState == SpeechWorker.LoadState.LOADED && queue.waitingSamples > SAMPLE_RATE)
            heardAt = SystemClock.elapsedRealtime()
        return maxOf(heardAt, worker.lastSpeechAt)
    }
    private val silenceCheck: Runnable = object : Runnable {
        override fun run() {
            val limit = worker.config.pauseAfterSilenceMs
            if (limit != null && SystemClock.elapsedRealtime() - quietSince >= limit) recorder.stop(StopReason.SILENCE)
            else main.postDelayed(this, 500)
        }
    }

    val isRecording get() = recorder.isRecording
    val loadState get() = worker.loadState
    /** The microphone is off, but something is still being transcribed. */
    val isFinishing get() = !isRecording && worker.isBusy
    val hasWaitingAudio get() = queue.waitingSamples > 0
    val isLiveUpdatePaused get() = worker.livePaused

    init {
        thread(name = "Dictation speech", priority = Thread.NORM_PRIORITY) {
            while (!closed) worker.step()
            worker.requestUnload()
            while (worker.step(wait = false)) { /* unload */ }
        }
    }

    /** Starts the microphone immediately, and loads the model if necessary. */
    fun start(receiver: PhraseReceiver, config: DictationConfig, muteMs: Int) {
        if (isRecording) return
        worker.config = config
        queue.maxSamples = msToSamples(config.maxWaitingAudioMs)
        worker.livePaused = false
        worker.cleanupPaused = false
        switchTo(receiver)
        heardAt = SystemClock.elapsedRealtime()
        recorder.start(muteMs)
        worker.requestLoad()
        main.removeCallbacks(silenceCheck)
        main.postDelayed(silenceCheck, 500)
    }

    fun stop(reason: StopReason? = null) = recorder.stop(reason)

    /**
     * What is said from now on is for [receiver], or if [afterStopping] only what is said after the microphone stopped.
     * The previous one still gets everything said before, and [done] is called after that.
     */
    fun switchTo(receiver: PhraseReceiver, afterStopping: Boolean = false, done: (() -> Unit)? = null) {
        if (currentReceiver?.receiver === receiver && done == null) return
        val posting = currentReceiver?.takeIf { it.receiver === receiver } ?: PostingReceiver(receiver)
        currentReceiver = posting
        queue.add(QueueItem.Switch(posting) { if (done != null) main.post(done) },
            if (afterStopping) AudioQueue.END else recorder.positionNow)
    }

    /** Forgets the phrase if it's still being spoken. What is said from now on is a new phrase. */
    fun discard(phraseId: Long) = queue.add(QueueItem.Discard(phraseId), recorder.positionNow)

    /** Improves finished phrases with the cleanup model when everything recorded until now was transcribed. */
    fun clean(text: String, terms: ProtectedWords, done: (String?) -> Unit) =
        queue.add(QueueItem.Clean(text, terms) { main.post { done(it) } })

    /** Does nothing while the model is used. */
    fun unload() {
        if (!isRecording) worker.requestUnload()
    }

    fun retryLoad() = worker.requestLoad()

    /** Forgets all audio. Receivers must not be active any more, so the transcription in progress is ignored too. */
    fun erase() {
        currentReceiver = null
        queue.erase()
        if (worker.loadState == SpeechWorker.LoadState.FAILED || worker.loadState == SpeechWorker.LoadState.FAILED_LOW_MEMORY)
            worker.requestUnload()
    }

    fun onTrimMemory(level: Int) {
        @Suppress("DEPRECATION") // not sent on newer Android versions, but the others still are
        val isLow = level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN && level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
        @Suppress("DEPRECATION")
        val isCritical = level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        if (!isLow) return
        if (isRecording) {
            worker.cleanupPaused = true // dictation is more important
            if (!isCritical) return
            recorder.stop(StopReason.LOW_MEMORY)
        }
        worker.requestUnload()
    }

    fun close() {
        recorder.close()
        erase()
        closed = true
        queue.wake()
    }

    private fun measureMemory() {
        val now = SystemClock.elapsedRealtime()
        if (now < nextMemoryMeasurement) return // takes some time
        nextMemoryMeasurement = now + 5000
        val info = Debug.MemoryInfo()
        Debug.getMemoryInfo(info)
        val swapped = info.getMemoryStat("summary.total-swap")?.toIntOrNull() ?: 0
        DictationShared.stats(worker.config).addMemory((info.totalPss) / 1024, (info.totalPrivateDirty + swapped) / 1024)
    }

    private inner class PostingReceiver(val receiver: PhraseReceiver) : PhraseReceiver {
        override val isActive get() = receiver.isActive
        override fun onLive(id: Long, text: String) = post { onLive(id, text) }
        override fun onPhrase(id: Long, text: String) = post { onPhrase(id, text) }
        private fun post(action: PhraseReceiver.() -> Unit) {
            main.post { if (receiver.isActive) receiver.action() }
        }
    }
}

/** What the keyboard and the settings share, they run in the same process. */
object DictationShared {
    private val normalStats = DictationStats()
    private val fasterStats = DictationStats()

    /** Set while the keyboard is running. */
    internal var unloadModel: (() -> Unit)? = null
    fun unloadModel() = unloadModel?.invoke()

    fun stats(config: DictationConfig) = stats(config.fasterMoreMemory)
    fun stats(fasterMoreMemory: Boolean) = if (fasterMoreMemory) fasterStats else normalStats
}
