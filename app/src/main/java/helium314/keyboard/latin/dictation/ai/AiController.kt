// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation.ai

import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import androidx.annotation.StringRes
import helium314.keyboard.latin.R
import helium314.keyboard.latin.dictation.DictationDraft
import helium314.keyboard.latin.dictation.EnhanceButton
import helium314.keyboard.latin.dictation.PrivateSession

/** What AI mode needs from dictation. */
internal interface AiHost {
    val context: Context
    val keepAiSessionMs: Long
    val aiReplyTimeoutMs: Long
    val aiPrompt: String
    /** For an instruction. */
    fun newDraft(): DictationDraft
    fun startListening()
    fun stopListening()
    /** Stops the microphone, and calls back when [draft] is complete. */
    fun finish(draft: DictationDraft, done: () -> Unit)
    /** Removes the last word, also if it's still being spoken. */
    fun deleteWord(draft: DictationDraft)
    fun showAiMode()
    fun hideAiMode()
    /** Inserts the viewed version into the app, and ends the session if it worked. */
    fun insertVersion()
    fun onButtonTouched(view: View)
    /** Something that is displayed has changed. */
    fun update()
}

/** AI mode: keeps the session, sends requests and reacts to the buttons. Used on the main thread. */
internal class AiController(private val host: AiHost, private val service: LlmService?) : PrivateSession, AiListener {
    private class Request(val instruction: String, val basedOn: Int, val startedAt: Long) {
        var running: LlmRequest? = null
    }
    private class Failure(@StringRes val reason: Int, val instruction: String, val basedOn: Int)

    var session: AiSession? = null
        private set
    /** What the user says while AI mode is open. */
    var instruction = host.newDraft()
        private set
    var isOpen = false
        private set
    /** Whether the draft in the pad belongs to the session. Otherwise it's another message. */
    private var hasSameDraft = false
    private var request: Request? = null
    private var failure: Failure? = null
    private var notice: Int? = null
    var lastTouchAt = 0L
        private set

    private var state = LlmState.CHECKING
    private var lastCheck = 0L
    private var checks = 0

    val isWaiting get() = request != null
    private val main = Handler(Looper.getMainLooper())
    private val now get() = SystemClock.elapsedRealtime()

    // ---- private session ----

    override val hasContent get() = session != null || request != null || !instruction.isEmpty
    override val keepAfterLeavingMs get() = host.keepAiSessionMs

    override fun erase() {
        cancelRequest()
        failure = null
        notice = null
        session = null
        hasSameDraft = false
        clearInstruction()
        if (isOpen) {
            isOpen = false
            host.hideAiMode()
        }
    }

    /** Ends the session, but returns it so the user can get it back for a moment. */
    fun takeSession(): AiSession? = session.also { erase() }

    fun restore(old: AiSession?) {
        if (old == null) return
        session = old
        hasSameDraft = true
    }

    // ---- connection ----

    private val isAvailable get() = service?.isAvailable == true

    /** Called often while the pad is open, but only asks every 30 seconds. */
    fun checkRegularly() {
        if (isAvailable && now - lastCheck >= CHECK_INTERVAL_MS) check()
    }

    fun onPadOpened() {
        state = LlmState.CHECKING
        if (isAvailable) check()
    }

    fun onPadClosed() {
        isOpen = false
        // an answer that is still on its way is added to the session
        if (!isWaiting) service?.release()
    }

    private fun check() {
        lastCheck = now
        val number = ++checks
        service?.check {
            if (number != checks) return@check
            state = it
            host.update()
        }
    }

    /** The button in the pad, null if there is no model. */
    fun enhanceButton(hasDraft: Boolean): EnhanceButton? = when {
        !isAvailable -> null
        session != null && (hasSameDraft || !hasDraft) -> EnhanceButton(R.string.ai_back_to_session, null, false)
        state == LlmState.READY -> EnhanceButton(R.string.ai_enhance, null, false)
        else -> EnhanceButton(R.string.ai_enhance, state.text, state != LlmState.CHECKING && state != LlmState.LOADING)
    }

    /** Returns why AI mode can't be opened now, or null if it can. */
    fun problem(hasDraft: Boolean): Int? {
        val problem = enhanceButton(hasDraft)?.problem
        if (problem != null) check()
        return problem ?: if (session == null && !hasDraft) R.string.ai_say_something else null
    }

    // ---- opening and closing ----

    /** [draft] is the text of the pad. Continues the session if it's the same message, every other one starts a new session. */
    fun open(draft: String) {
        val old = session
        if (old == null || !hasSameDraft && draft.isNotBlank()) {
            if (draft.isBlank()) return
            erase()
            session = AiSession(draft)
        } else {
            old.updateDraft(draft)
        }
        hasSameDraft = draft.isNotBlank()
        show()
    }

    /** Shows the session again, without using the draft. */
    fun show() {
        if (session == null) return
        isOpen = true
        notice = null
        lastTouchAt = now
        host.showAiMode()
        host.update()
    }

    fun onDraftErased() {
        hasSameDraft = false
    }

    override fun onClose() {
        host.stopListening()
        isOpen = false
        host.hideAiMode()
        host.update()
    }

    // ---- versions ----

    override fun onBack() = onSession { it.goBack() }
    override fun onForward() = onSession { it.goForward() }
    override fun onScrolled(position: Int) { session?.scrollPosition = position }

    private fun onSession(action: (AiSession) -> Unit) {
        notice = null
        session?.let(action)
        host.update()
    }

    override fun onAddCopied() = onSession {
        // only the text itself, never something that another app would have to provide for it
        val text = host.context.getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { clip -> clip.itemCount > 0 }
            ?.getItemAt(0)?.text?.toString()
        if (text.isNullOrBlank()) notice = R.string.ai_nothing_copied else it.copiedMessage = text
    }

    override fun onRemoveCopied() = onSession { it.copiedMessage = null }

    override fun onInsert() = host.insertVersion()

    fun showNotice(@StringRes text: Int) {
        notice = text
        host.update()
    }

    // ---- instructions ----

    override fun onSpeakOrPause() = host.startListening()

    override fun onDeleteWord() = host.deleteWord(instruction)

    private fun clearInstruction() {
        instruction.erase()
        instruction = host.newDraft()
    }

    override fun onRedo() {
        host.stopListening()
        clearInstruction()
        host.startListening()
    }

    override fun onCancelInstruction() {
        host.stopListening()
        clearInstruction()
        host.update()
    }

    override fun onSend() {
        val draft = instruction
        host.finish(draft) {
            val text = draft.text().trim()
            if (isOpen && draft === instruction && text.isNotEmpty()) send(text)
        }
        host.update()
    }

    override fun onQuick(instruction: QuickInstruction) {
        host.stopListening()
        send(instruction.text)
    }

    private fun send(instruction: String, basedOn: Int? = null) {
        val session = session ?: return
        if (isWaiting || service == null) return
        notice = null
        failure = null
        val request = Request(instruction, basedOn ?: session.viewed, now)
        this.request = request
        fun onResult(result: LlmResult) {
            if (this.request !== request) return // erased, cancelled or too late
            this.request = null
            val message = (result as? LlmResult.Reply)?.let { AiPrompt.message(it.text) }
            if (message != null) {
                session.add(message, instruction, request.basedOn)
                state = LlmState.READY
                if (this.instruction.text().trim() == instruction) clearInstruction()
            } else {
                if (result is LlmResult.Failed) state = result.state
                val reason = when (result) {
                    is LlmResult.Failed -> result.state.text
                    LlmResult.TooLong -> R.string.ai_too_long
                    LlmResult.TimedOut -> R.string.ai_timed_out
                    is LlmResult.Reply -> R.string.ai_empty_reply
                }
                failure = Failure(reason, instruction, request.basedOn)
            }
            if (!isOpen) service.release()
            host.update()
        }
        val timeout = host.aiReplyTimeoutMs
        request.running = service.send(AiPrompt.messages(session, instruction, request.basedOn, host.aiPrompt), timeout, ::onResult)
        // never wait forever, even if the other app doesn't answer at all
        main.postDelayed({
            if (this.request === request) {
                request.running?.cancel()
                onResult(LlmResult.TimedOut)
            }
        }, timeout + TIMEOUT_RESERVE_MS)
        host.update()
    }

    private fun cancelRequest() {
        val old = request ?: return
        request = null
        old.running?.cancel()
    }

    /** The viewed version will be inserted, so nothing else is needed any more. */
    fun stopWork() {
        host.stopListening()
        cancelRequest()
    }

    /** Cancel or retry. */
    override fun onStatusAction() {
        val failure = failure
        if (isWaiting) cancelRequest()
        else if (failure != null) send(failure.instruction, failure.basedOn)
        host.update()
    }

    override fun onTouched() {
        lastTouchAt = now
    }

    override fun onButtonTouched(view: View) = host.onButtonTouched(view)

    // ---- display ----

    /** [dictationState] tells something about the microphone, e.g. why it stopped. */
    fun content(isListening: Boolean, isFinishing: Boolean, dictationState: String): AiContent? {
        val session = session ?: return null
        val request = request
        val failure = failure
        val context = host.context
        val version = session.versions.getOrNull(session.viewed - 1)
        return AiContent(
            number = session.viewed,
            title = if (version == null) context.getString(R.string.ai_original)
                else context.getString(R.string.ai_version, session.viewed, session.versions.size),
            caption = when {
                version == null -> ""
                version.instruction == null -> context.getString(R.string.ai_from_pad)
                version.basedOn == 0 -> context.getString(R.string.ai_based_on_original, version.instruction)
                else -> context.getString(R.string.ai_based_on_version, version.basedOn, version.instruction)
            },
            text = session.viewedText,
            scrollPosition = session.scrollPosition,
            canGoBack = session.canGoBack,
            canGoForward = session.canGoForward,
            copiedMessage = session.copiedMessage?.let { context.getString(R.string.ai_copied, it) },
            status = when {
                request != null -> context.getString(R.string.ai_waiting, (now - request.startedAt) / 1000)
                notice != null -> context.getString(notice!!)
                failure != null -> context.getString(failure.reason)
                else -> null
            },
            statusAction = when {
                request != null -> R.string.ai_cancel
                notice == null && failure != null -> R.string.dictation_retry
                else -> null
            },
            isWaiting = request != null,
            instruction = instruction.parts(),
            isListening = isListening,
            micState = dictationState,
            canSend = request == null && !isFinishing && !instruction.isEmpty,
            insertLabel = if (version == null) context.getString(R.string.ai_insert_original)
                else context.getString(R.string.ai_insert_version, session.viewed),
        )
    }

    private val LlmState.text get() = when (this) {
        LlmState.CHECKING, LlmState.READY -> R.string.ai_checking
        LlmState.LOADING -> R.string.ai_loading
        LlmState.NOT_SET_UP -> R.string.ai_not_set_up
        LlmState.NO_CONNECTION -> R.string.ai_no_connection
        LlmState.CERTIFICATE_PROBLEM -> R.string.ai_certificate
        LlmState.SERVER_ERROR -> R.string.ai_server_error
        LlmState.BUSY -> R.string.ai_busy
        LlmState.WRONG_KEY -> R.string.ai_wrong_key
        LlmState.NO_VIA_LINK -> R.string.ai_no_via_link
    }

    companion object {
        private const val CHECK_INTERVAL_MS = 30_000L
        private const val TIMEOUT_RESERVE_MS = 2_000L
    }
}
