// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import helium314.keyboard.compat.isDeviceLocked
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.dictation.ai.AiController
import helium314.keyboard.latin.dictation.ai.AiHost
import helium314.keyboard.latin.dictation.ai.AiSession
import helium314.keyboard.latin.dictation.ai.AiView
import helium314.keyboard.latin.dictation.ai.LlmService
import helium314.keyboard.latin.dictation.ai.createLlmService
import helium314.keyboard.latin.dictation.cleanup.ProtectedWords
import helium314.keyboard.latin.dictation.cleanup.TextCleaner
import helium314.keyboard.latin.dictation.text.TextRules
import helium314.keyboard.latin.permissions.PermissionsUtil
import helium314.keyboard.latin.settings.Settings

/**
 * Connects the keyboard, the dictation pad and the [DictationEngine]. Used on the main thread.
 * The draft never leaves this class, except when it's inserted into the text field.
 */
@RequiresApi(Build.VERSION_CODES.O)
class DictationController internal constructor(
    private val ime: LatinIME,
    private val isModelInstalled: () -> Boolean,
    loadModels: (DictationConfig) -> SpeechTools,
    private val cleansUp: () -> Boolean = { false },
    loadCleaner: (DictationConfig) -> TextCleaner? = { null },
    llmService: LlmService? = null,
) {
    constructor(ime: LatinIME) : this(
        ime,
        { SpeechModel.store(ime).installedPackage() != null },
        { loadSherpaModels(ime.applicationContext, it) },
        { DictationSettings.cleansUp(ime) },
        { CleanupModelFile.store(ime).load(it.threads, SystemClock::elapsedRealtime) },
        createLlmService(ime),
    )

    /** A draft that will be inserted when everything was transcribed. */
    private class PendingInsert(val draft: DictationDraft, val field: Int, val close: Boolean) {
        /** Set when it was cancelled, and the draft is still waiting for phrases. */
        var onTranscribed: (() -> Unit)? = null
        /** Everything was transcribed, but it may still be improved. */
        var isTranscribed = false
    }

    /** What was cleared, or possibly inserted. [aiSession] belongs to the same message. */
    private class Recoverable(val draft: DictationDraft, @StringRes val action: Int, val aiSession: AiSession?)

    /** Waiting for the rest of a draft. */
    private class Finishing(val draft: DictationDraft, val done: () -> Unit) {
        var isTranscribed = false
    }

    private val main = Handler(Looper.getMainLooper())
    private val keyboardSwitcher get() = KeyboardSwitcher.getInstance()
    private val config get() = DictationSettings.config(ime)
    // read when opening the pad
    private var textRules = TextRules.NONE
    private var protectedWords = ProtectedWords()
    private var useCleanup = false

    private var draft = newDraft()
    private var pendingInsert: PendingInsert? = null
    private var recoverable: Recoverable? = null
    private val forgetRecoverable = Runnable {
        recoverable?.draft?.erase()
        recoverable = null
        display()
    }

    private var finishing: Finishing? = null

    private val field = DictationField()
    private var lastInsertAt = 0L
    private var lastInserted: Char? = null // in the current field
    private var pad: DictationPadView? = null
    private var aiView: AiView? = null
    private val textSizeSteps = TextSizeSteps()
    private var isPadOpen = false
    private var wasInAiMode = false
    private var notice: Int? = null // why dictation stopped, or what went wrong
    private var startWhenStopped = false
    private var displayPosted = false

    private val session = object : PrivateSession {
        override val hasContent get() = !draft.isEmpty || finishing != null || pendingInsert != null || recoverable != null
            || engine.isRecording || engine.hasWaitingAudio || engine.isFinishing
        override val keepAfterLeavingMs get() = config.keepDraftMs
        override fun erase() = eraseEverything()
    }
    private val ai: AiController = AiController(object : AiHost {
        override val context get() = ime
        override val keepAiSessionMs get() = config.keepAiSessionMs
        override val aiReplyTimeoutMs get() = config.aiReplyTimeoutMs
        override val aiPrompt get() = DictationSettings.aiPrompt(ime)
        override fun newDraft() = this@DictationController.newDraft()
        override fun startListening() = if (engine.isRecording) engine.stop() else this@DictationController.startListening()
        override fun stopListening() {
            startWhenStopped = false
            finishing = null
            engine.stop()
        }
        override fun finish(draft: DictationDraft, done: () -> Unit) = this@DictationController.finish(draft, done)
        override fun deleteWord(draft: DictationDraft) {
            draft.deleteWord()?.let { engine.discard(it) }
        }
        override fun showAiMode() = keyboardSwitcher.showAiMode()
        override fun hideAiMode() {
            aiView = null
            keyboardSwitcher.hideAiMode()
        }
        override fun insertVersion() = this@DictationController.insertVersion()
        override fun onButtonTouched(view: View) = padListener.onButtonTouched(view)
        override fun update() = this@DictationController.update()
    }, llmService)
    private val checkSessions = Runnable { guard.check() }
    private val guard: SessionGuard = SessionGuard(SystemClock::elapsedRealtime, { isLocked() }) {
        main.removeCallbacks(checkSessions)
        main.postDelayed(checkSessions, it)
    }.apply {
        register(session)
        register(ai)
    }

    private val engine: DictationEngine = DictationEngine(ime, loadModels, loadCleaner, object : DictationEngine.Listener {
        override fun onEngineChanged() {
            // nothing would arrive until the user tries again, so the text must not wait for it
            if (isLoadFailed) {
                cancelPendingInsert()
                finishing?.let(::complete)
            }
            update()
        }
        override fun onLevel(level: Float) {
            if (ai.isOpen) aiView?.setLevel(level) else if (isPadOpen) pad?.setLevel(level)
        }
        override fun onRecordingStopped(reason: StopReason?) {
            AudioAndHapticFeedbackManager.getInstance().vibrateForDictation(false) // the microphone is off, so this is not recorded
            if (reason != null) notice = reason.text
            if (startWhenStopped) startListening()
            update()
        }
    })

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    leave()
                    guard.onScreenOff()
                }
                Intent.ACTION_SCREEN_ON -> guard.onScreenOn()
                Intent.ACTION_USER_PRESENT -> guard.onUnlocked()
            }
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            updateScreenOn()
            ai.checkRegularly()
            if (ai.isWaiting) update() // displays the time
            if (isPadOpen) main.postDelayed(this, 500)
        }
    }

    private val padListener = object : PadListener {
        override fun onPauseOrResume() = when {
            isLoadFailed -> engine.retryLoad()
            engine.isRecording -> engine.stop()
            else -> startListening()
        }

        override fun onNewLine() {
            notice = null
            engine.switchTo(draft, done = draft.addLineBreak())
        }

        override fun onDeleteWord() {
            draft.deleteWord()?.let { engine.discard(it) }
        }

        override fun onClearOrUndo() {
            val previous = recoverable
            if (previous != null) {
                main.removeCallbacks(forgetRecoverable)
                recoverable = null
                draft.putInFront(previous.draft)
                ai.restore(previous.aiSession)
                if (previous.aiSession != null && previous.action == R.string.dictation_put_back) ai.show()
            } else if (!draft.isEmpty) {
                val cleared = draft
                cleared.close()
                draft = newDraft()
                engine.switchTo(draft)
                keepRecoverable(cleared, R.string.dictation_undo, ai.takeSession())
                textSizeSteps.reset()
            }
            notice = null
            update()
        }

        override fun onAsHeard() {
            draft.showsOriginal = !draft.showsOriginal
        }

        override fun onEnhance() {
            notice = ai.problem(hasDraft = !draft.isEmpty)
            if (notice != null) return update()
            val current = draft
            finish(current) {
                if (current === draft) ai.open(current.text())
                if (!ai.isOpen) notice = R.string.ai_say_something // e.g. only fillers
            }
            update()
        }

        override fun onInsert(close: Boolean) = insert(close)
        override fun onClose() = closePad()

        override fun onButtonTouched(view: View) =
            // no sound, it would be recorded
            AudioAndHapticFeedbackManager.getInstance().performHapticFeedback(view, HapticEvent.KEY_PRESS)
    }

    init {
        DictationShared.unloadModel = engine::unload
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(ime, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private val isLoadFailed get() =
        engine.loadState == SpeechWorker.LoadState.FAILED || engine.loadState == SpeechWorker.LoadState.FAILED_LOW_MEMORY

    private fun newDraft(): DictationDraft {
        val clean: (String, (String?) -> Unit) -> Unit = { text, done ->
            // may have been changed in the settings since the draft was created
            if (useCleanup) engine.clean(text, protectedWords, done) else main.post { done(null) }
        }
        return DictationDraft(TextImprover({ textRules.prepare(it) }, { textRules.finish(it) }, clean, ::onImproved)) { update() }
    }

    private fun onImproved() {
        pendingInsert?.let { if (it.isTranscribed && !it.draft.isImproving) finishInsert(it) }
        finishing?.let { if (it.isTranscribed && !it.draft.isImproving) complete(it) }
        update()
    }

    private fun isLocked(): Boolean {
        val keyguard = ime.getSystemService(android.app.KeyguardManager::class.java)
        return keyguard.isKeyguardLocked || isDeviceLocked(ime)
    }

    private fun isPasswordField() = Settings.getValues().mInputAttributes.mIsPasswordField

    fun onMicrophoneKey() {
        if (isPadOpen) return closePad()
        if (isPasswordField() || Settings.getInstance().readShowToolbarOnly() || ime.currentInputConnection == null)
            return keyboardSwitcher.showToast(ime.getString(R.string.dictation_not_here), true)
        if (!guard.onReturned(session) || !guard.onReturned(ai))
            return keyboardSwitcher.showToast(ime.getString(R.string.dictation_locked), true)
        if (!PermissionsUtil.checkAllPermissionsGranted(ime, Manifest.permission.RECORD_AUDIO)
            || !isModelInstalled()
        ) {
            guard.onLeft(session)
            guard.onLeft(ai)
            return ime.launchVoiceInputSettings()
        }
        ime.mInputLogic.finishTyping(Settings.getValues())
        textRules = DictationSettings.textRules(ime)
        protectedWords = ProtectedWords(textRules.terms)
        useCleanup = cleansUp()
        isPadOpen = true
        notice = null
        keyboardSwitcher.showDictationPad()
        ai.onPadOpened()
        // continue where the user left
        if (ai.session != null && (wasInAiMode || draft.isEmpty)) ai.show() else startListening()
        main.removeCallbacks(tick)
        tick.run()
    }

    /** Called when the pad is displayed, which may be a new view for the same pad, e.g. after rotating. */
    fun onPadShown(view: DictationPadView) {
        pad = view
        view.textSizeSteps = textSizeSteps
        view.init(padListener)
        display()
    }

    fun isPadOpen() = isPadOpen

    fun onAiModeShown(view: AiView) {
        aiView = view
        view.init(ai)
        display()
    }

    fun isAiModeOpen() = ai.isOpen

    /** Stops the microphone, and calls [done] when everything said until now is in [draft]. */
    private fun finish(draft: DictationDraft, done: () -> Unit) {
        startWhenStopped = false
        if (isLoadFailed) return done()
        val new = Finishing(draft, done)
        finishing = new
        engine.switchTo(ai.instruction, afterStopping = true) {
            new.isTranscribed = true
            if (!draft.isImproving) complete(new) else main.postDelayed({ complete(new) }, MAX_WAIT_FOR_CLEANUP_MS)
        }
        engine.stop()
    }

    private fun complete(finished: Finishing) {
        if (finishing !== finished) return
        finishing = null
        finished.done()
        update()
    }

    private fun startListening() {
        if (finishing != null) return
        startWhenStopped = engine.isRecording // still stopping
        if (startWhenStopped) return
        notice = null
        val vibrationMs = AudioAndHapticFeedbackManager.getInstance().vibrateForDictation(true)
        engine.start(if (ai.isOpen) ai.instruction else draft, config.copy(cleanUp = useCleanup), vibrationMs)
        update()
    }

    private fun insert(close: Boolean) {
        if (pendingInsert != null) return
        notice = null
        if (isLoadFailed) {
            // the recording has to wait for the next try, but the text doesn't
            return finishInsert(PendingInsert(draft.takeText(), field.number, close))
        }
        val insert = PendingInsert(draft, field.number, close)
        pendingInsert = insert
        draft = newDraft()
        engine.switchTo(draft, afterStopping = close) {
            insert.isTranscribed = true
            if (pendingInsert !== insert) insert.onTranscribed?.invoke()
            else if (!insert.draft.isImproving) finishInsert(insert)
            else main.postDelayed({ if (pendingInsert === insert) finishInsert(insert) }, MAX_WAIT_FOR_CLEANUP_MS)
        }
        if (close) engine.stop()
        update()
    }

    private fun finishInsert(insert: PendingInsert) {
        pendingInsert = null
        insert.draft.close()
        val text = insert.draft.text()
        val result = if (text.isEmpty()) InsertResult.INSERTED
            else if (insert.field != field.number) InsertResult.FAILED
            else insertOnce(ImeTextTarget(ime), text, lastInserted)
        when (result) {
            InsertResult.INSERTED -> {
                insert.draft.erase()
                if (text.isNotEmpty()) ai.erase() // it was for this message
            }
            InsertResult.UNCONFIRMED -> keepRecoverable(insert.draft, R.string.dictation_put_back, ai.takeSession())
            InsertResult.FAILED -> {
                draft.putInFront(insert.draft)
                showNotInserted()
            }
        }
        if (result != InsertResult.FAILED) {
            if (text.isNotEmpty()) {
                lastInsertAt = SystemClock.elapsedRealtime()
                lastInserted = text.last()
            }
            textSizeSteps.reset()
            if (insert.close) return closePad()
        }
        update()
    }

    private fun insertVersion() {
        val text = ai.session?.viewedText ?: return
        ai.stopWork()
        if (insertOnce(ImeTextTarget(ime), text, lastInserted) == InsertResult.FAILED) return ai.showNotice(R.string.dictation_not_inserted)
        lastInsertAt = SystemClock.elapsedRealtime()
        lastInserted = text.last()
        val old = draft
        old.close()
        draft = newDraft()
        textSizeSteps.reset()
        keepRecoverable(old, R.string.dictation_put_back, ai.takeSession())
        notice = null
        update()
    }

    /** The text goes back to the draft. */
    private fun cancelPendingInsert() {
        val insert = pendingInsert ?: return
        pendingInsert = null
        val onTranscribed = draft.putInFront(insert.draft)
        if (insert.isTranscribed) onTranscribed() else insert.onTranscribed = onTranscribed
        showNotInserted()
    }

    private fun showNotInserted() {
        notice = R.string.dictation_not_inserted
        main.postDelayed({
            if (notice == R.string.dictation_not_inserted) notice = null
            update()
        }, 4000)
    }

    private fun keepRecoverable(draft: DictationDraft, @StringRes action: Int, aiSession: AiSession?) {
        recoverable?.draft?.erase()
        recoverable = Recoverable(draft, action, aiSession)
        main.removeCallbacks(forgetRecoverable)
        main.postDelayed(forgetRecoverable, config.undoMs)
    }

    /** Stops listening and shows the keyboard again. The draft is kept for some time. */
    private fun closePad() {
        startWhenStopped = false
        engine.stop()
        finishing = null
        wasInAiMode = ai.isOpen
        ai.onPadClosed()
        isPadOpen = false
        pad = null
        aiView = null
        main.removeCallbacks(tick)
        updateScreenOn()
        keyboardSwitcher.hideDictationPad()
        guard.onLeft(session)
        guard.onLeft(ai)
    }

    /** The text field or the keyboard goes away. */
    private fun leave() {
        if (!isPadOpen && !engine.isRecording) return
        engine.stop(StopReason.LEFT_FIELD)
        cancelPendingInsert()
        closePad()
    }

    private fun eraseEverything() {
        startWhenStopped = false
        engine.stop()
        engine.erase()
        finishing = null
        pendingInsert?.draft?.erase()
        pendingInsert = null
        main.removeCallbacks(forgetRecoverable)
        recoverable?.draft?.erase()
        recoverable = null
        draft.erase()
        draft = newDraft()
        ai.onDraftErased()
        textSizeSteps.reset()
        notice = null
        if (isPadOpen) closePad()
    }

    /** Must be called before the input logic changes its state. */
    fun onStartInput(editorInfo: EditorInfo?, restarting: Boolean) {
        val connection = ime.mInputLogic.mConnection
        val info = DictationField.Info(editorInfo?.packageName, editorInfo?.fieldId ?: 0, editorInfo?.inputType ?: 0,
            editorInfo?.initialSelStart ?: -1, editorInfo?.initialSelEnd ?: -1)
        val same = field.started(info, restarting, connection.expectedSelectionStart to connection.expectedSelectionEnd,
            SystemClock.elapsedRealtime() - lastInsertAt < RESTART_AFTER_INSERT_MS)
        if (same) return
        lastInserted = null
        leave()
    }

    fun onFinishInput() {
        field.finished()
        lastInserted = null
        leave()
    }

    fun onWindowHidden() = leave()

    fun onTrimMemory(level: Int) = engine.onTrimMemory(level)

    fun onDestroy() {
        ime.unregisterReceiver(screenReceiver)
        DictationShared.unloadModel = null
        eraseEverything()
        ai.erase()
        ai.onPadClosed()
        engine.close()
        main.removeCallbacksAndMessages(null)
    }

    /** Several changes at once are displayed together. */
    private fun update() {
        if (displayPosted) return
        displayPosted = true
        main.post {
            displayPosted = false
            display()
        }
    }

    private fun display() {
        // read once, because other threads change it
        val isFinishing = engine.isFinishing
        updateScreenOn(isFinishing)
        val pad = pad ?: return
        if (!isPadOpen) return
        val isListening = engine.isRecording
        val isReady = engine.loadState == SpeechWorker.LoadState.LOADED
        val (state, icon) = when {
            isLoadFailed -> (if (engine.loadState == SpeechWorker.LoadState.FAILED) R.string.dictation_load_failed
                else R.string.dictation_load_failed_memory) to R.drawable.ic_dictation_warning
            pendingInsert != null -> R.string.dictation_inserting to R.drawable.ic_dictation_wait
            notice != null -> notice!! to R.drawable.ic_dictation_warning
            isListening && !isReady -> R.string.dictation_getting_ready to R.drawable.sym_keyboard_voice_rounded
            isListening && engine.isLiveUpdatePaused -> R.string.dictation_listening_hot to R.drawable.sym_keyboard_voice_rounded
            isListening -> R.string.dictation_listening to R.drawable.sym_keyboard_voice_rounded
            isFinishing -> R.string.dictation_finishing to R.drawable.ic_dictation_wait
            else -> R.string.dictation_paused to R.drawable.ic_dictation_pause
        }
        if (ai.isOpen) {
            val isIdle = state == R.string.dictation_paused
            ai.content(isListening, finishing != null, if (isIdle) "" else ime.getString(state))?.let { aiView?.display(it) }
            return
        }
        val waiting = pendingInsert?.draft?.parts().orEmpty()
        val parts = draft.parts()
        pad.display(PadContent(
            state = state,
            stateIcon = icon,
            parts = if (waiting.isEmpty() || parts.isEmpty()) waiting + parts else waiting + DictationDraft.Part(" ", false) + parts,
            isListening = isListening,
            mainAction = if (isLoadFailed) R.string.dictation_retry
                else if (isListening) R.string.dictation_pause
                else R.string.dictation_resume,
            clearAction = recoverable?.action ?: R.string.dictation_clear,
            canInsert = pendingInsert == null && finishing == null,
            asHeard = if (draft.showsOriginal) true else if (draft.isImproved) false else null,
            enhance = ai.enhanceButton(hasDraft = !draft.isEmpty),
        ))
    }

    private fun updateScreenOn(isFinishing: Boolean = engine.isFinishing) {
        val now = SystemClock.elapsedRealtime()
        val keepOn = isPadOpen && if (ai.isOpen) isFinishing || ai.isWaiting || now - maxOf(ai.lastTouchAt, engine.quietSince) < MAX_QUIET_SCREEN_ON_MS
            else keepsScreenOn(engine.isRecording, isFinishing, now - engine.quietSince, config.pauseAfterSilenceMs)
        val window = ime.window?.window ?: return
        if (keepOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private val StopReason.text get() = when (this) {
        StopReason.SILENCE -> R.string.dictation_stopped_silence
        StopReason.CALL_OR_OTHER_AUDIO -> R.string.dictation_stopped_call
        StopReason.MICROPHONE_MUTED -> R.string.dictation_stopped_muted
        StopReason.MICROPHONE_BUSY -> R.string.dictation_stopped_busy
        StopReason.TOO_HOT -> R.string.dictation_stopped_hot
        StopReason.LOW_MEMORY -> R.string.dictation_stopped_memory
        StopReason.LEFT_FIELD -> R.string.dictation_stopped_left
        StopReason.CANT_KEEP_UP -> R.string.dictation_stopped_slow
        StopReason.NOT_READY_IN_TIME -> R.string.dictation_stopped_not_ready
    }

    companion object {
        private const val RESTART_AFTER_INSERT_MS = 1500L
        private const val MAX_WAIT_FOR_CLEANUP_MS = 1000L
    }
}

private class ImeTextTarget(private val ime: LatinIME) : TextTarget {
    private val inputType = ime.currentInputEditorInfo?.inputType ?: 0
    private val connection = ime.mInputLogic.mConnection

    // terminals: the field has no text that can be read
    private val isReadable = inputType != InputType.TYPE_NULL
    override val isConnected get() = ime.currentInputConnection != null
    override val isPassword get() = Settings.getValues().mInputAttributes.mIsPasswordField
    override val allowsLineBreaks get() = inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT
        && inputType and (InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_IME_MULTI_LINE) != 0

    override fun finishTyping() = ime.mInputLogic.finishTyping(Settings.getValues())
    override fun textBefore(length: Int) =
        if (isReadable) ime.currentInputConnection?.getTextBeforeCursor(length, 0)?.toString() else null
    override fun textAfter(length: Int) =
        if (isReadable) ime.currentInputConnection?.getTextAfterCursor(length, 0)?.toString() else null

    override fun commit(text: String): Boolean {
        connection.beginBatchEdit()
        try {
            return connection.commitText(text, 1)
        } finally {
            connection.endBatchEdit()
        }
    }
}
