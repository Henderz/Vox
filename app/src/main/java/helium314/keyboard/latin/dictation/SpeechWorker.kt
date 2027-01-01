// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import helium314.keyboard.latin.dictation.cleanup.TextCleaner

/** The loaded models. */
internal class SpeechTools(val recognizer: SpeechRecognizer, val detector: SpeechDetector) : AutoCloseable {
    override fun close() {
        recognizer.close()
        detector.close()
    }
}

/** Thrown by the loader, [lowMemory] if Android reported low memory before loading. */
internal class ModelLoadException(val lowMemory: Boolean, cause: Throwable? = null) : Exception("could not load speech model", cause)

/**
 * Loads and unloads the models and transcribes what is in the [queue]. Runs on a single thread, which calls [step] repeatedly.
 * Audio that arrives before the model is loaded, or while it's busy, waits in the queue.
 */
internal class SpeechWorker(
    private val queue: AudioQueue,
    private val load: (DictationConfig) -> SpeechTools,
    private val clock: () -> Long,
    private val stats: (DictationConfig) -> DictationStats,
    private val onLoadStateChanged: (LoadState) -> Unit,
    private val onPhraseFinished: () -> Unit = {},
    /** Null if the cleanup model can't be used. */
    private val loadCleaner: (DictationConfig) -> TextCleaner? = { null },
) {
    enum class LoadState { UNLOADED, LOADING, LOADED, FAILED, FAILED_LOW_MEMORY }

    @Volatile var loadState = LoadState.UNLOADED
        private set(value) {
            field = value
            onLoadStateChanged(value)
        }
    /** Set while the microphone is on, the model stays loaded then. */
    @Volatile var isRecording = false
        set(value) {
            field = value
            lastUse = clock()
            queue.wake()
        }
    /** If this changes more than the unload time, the model is loaded again before the next recording is transcribed. */
    @Volatile var config = DictationConfig()
        set(value) {
            fun speechModel(config: DictationConfig) = config.copy(keepModelMs = null, cleanUp = false)
            if (speechModel(value) != speechModel(field)) reloadWanted = true
            field = value
            queue.wake()
        }
    /** Only transcribe finished phrases, to reduce the load on a hot phone. */
    @Volatile var livePaused = false
    /** Free the memory of the cleanup model and don't load it again, so there is more for speech. */
    @Volatile var cleanupPaused = false
        set(value) {
            field = value
            queue.wake()
        }
    private var cleaner: TextCleaner? = null
    private var cleanerFailed = false
    /** Time of the last detected speech, 0 if there was none since loading. */
    val lastSpeechAt get() = processor?.lastSpeechAt ?: 0L

    @Volatile private var processor: PhraseProcessor? = null
    private var tools: SpeechTools? = null
    private var receiver: PhraseReceiver? = null
    private var phraseIds = 0L
    @Volatile private var loadWanted = false
    @Volatile private var unloadWanted = false
    @Volatile private var lastUse = 0L
    @Volatile private var reloadWanted = false

    /** True while audio or commands are being worked on or waiting, but not if they have to wait for [requestLoad]. */
    val isBusy get() = queue.isBusy && loadState != LoadState.FAILED && loadState != LoadState.FAILED_LOW_MEMORY

    /** Load the model now, and again if it failed before. */
    fun requestLoad() {
        loadWanted = true
        unloadWanted = false
        queue.wake()
    }

    /** Unload the model as soon as nothing is waiting to be transcribed. */
    fun requestUnload() {
        unloadWanted = true
        loadWanted = false
        queue.wake()
    }

    /** True if there is nothing to do with the model any more. */
    private val isIdle get() = !isRecording && queue.isEmpty

    /** Does one piece of work, waiting for it if [wait]. Returns false if there was nothing to do. */
    fun step(wait: Boolean = true): Boolean {
        if (tools != null) loadWanted = false // otherwise it would be loaded again after unloading
        if (reloadWanted && (tools == null || processor?.isEmpty == true)) {
            reloadWanted = false
            if (tools != null) {
                unload()
                loadWanted = !isIdle
                return true
            }
        }
        if (cleaner != null && (!mayCleanUp || tools == null && queue.isEmpty)) {
            closeCleaner()
            return true
        }
        // audio must never be taken from the queue without a model
        if (tools == null && (loadWanted || loadState == LoadState.UNLOADED && queue.waitingSamples > 0)) {
            loadWanted = false
            loadModel()
            return true
        }
        if (tools != null && isIdle && (unloadWanted || unusedTimeLeft() == 0L)) {
            unload()
            return true
        }
        if (tools == null && loadState != LoadState.UNLOADED) {
            // audio has to wait for the next try
            if (wait) queue.waitForWake()
            return false
        }
        // load it when there is nothing else to do, so it's ready for the first phrase
        if (isRecording && queue.isEmpty && processor?.isInPhrase == false && cleaner == null && mayCleanUp && !cleanerFailed) {
            openCleaner()
            return true
        }
        val item = queue.take(if (!wait) 0 else if (tools != null && isIdle) unusedTimeLeft() else null) ?: return false
        try {
            process(item)
        } catch (_: RuntimeException) {
            // error in the native library. The keyboard must survive this, and the user can try again. Never log it,
            // because we can't know what the message contains.
            runCatching { unload() }
            processor = null
            tools = null
            loadState = LoadState.FAILED
        } finally {
            queue.onProcessed()
        }
        if (item !is QueueItem.Audio) onPhraseFinished()
        return true
    }

    private fun process(item: QueueItem) {
        val processor = processor
        when (item) {
            is QueueItem.Audio -> {
                processor?.accept(item.pcm, receiver)
                item.pcm.fill(0)
                // only when there is nothing else to do, so updates are skipped instead of piling up
                if (queue.isEmpty && !livePaused) processor?.updateLive(receiver)
            }
            is QueueItem.Switch -> {
                processor?.finish(receiver)
                item.done()
                receiver = item.receiver
            }
            is QueueItem.Discard -> processor?.discard(item.phraseId)
            is QueueItem.Clean -> item.done(clean(item))
            QueueItem.Flush -> {
                processor?.finish(receiver)
                processor?.reset()
            }
            QueueItem.Reset -> {
                processor?.reset()
                receiver = null
            }
        }
        lastUse = clock()
    }

    private val mayCleanUp get() = config.cleanUp && !cleanupPaused

    private fun openCleaner() {
        val startTime = clock()
        cleaner = runCatching { loadCleaner(config) }.getOrNull()
        cleanerFailed = cleaner == null
        if (!cleanerFailed) stats(config).cleanupLoadMs = clock() - startTime
    }

    private fun closeCleaner() {
        cleaner?.close()
        cleaner = null
    }

    private fun clean(item: QueueItem.Clean): String? {
        if (!mayCleanUp) return null
        if (cleaner == null && !cleanerFailed) openCleaner()
        val cleaner = cleaner ?: return null
        val startTime = clock()
        // the text can always be used as it is, so an error here must not stop dictation
        val cleaned = runCatching { cleaner.clean(item.text, item.terms) }.getOrNull()
        stats(config).addCleanup(clock() - startTime, cleaned != null)
        return cleaned
    }

    private fun unusedTimeLeft(): Long? {
        val keep = config.keepModelMs ?: return null
        return (lastUse + keep - clock()).coerceAtLeast(0)
    }

    private fun loadModel() {
        loadState = LoadState.LOADING
        val startTime = clock()
        try {
            val config = config
            val loaded = load(config)
            tools = loaded
            val stats = stats(config)
            stats.loadMs = clock() - startTime
            processor = PhraseProcessor(config, loaded.detector, loaded.recognizer, clock, stats) { ++phraseIds }
            lastUse = clock()
            loadState = LoadState.LOADED
        } catch (e: ModelLoadException) {
            loadState = if (e.lowMemory) LoadState.FAILED_LOW_MEMORY else LoadState.FAILED
        }
    }

    private fun unload() {
        unloadWanted = false
        closeCleaner()
        cleanerFailed = false
        processor?.reset()
        processor = null
        tools?.close()
        tools = null
        loadState = LoadState.UNLOADED
    }
}
