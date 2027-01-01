// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation.ai

import helium314.keyboard.latin.BuildConfig

/**
 * A language model that runs somewhere else. Vox has no access to the network, so another app has to do this.
 * Everything is used on the main thread and calls back there. Implementations must never store or log any text.
 */
internal interface LlmService {
    /** False if AI mode must not be offered: the other app is missing, or it's not the one we trust. */
    val isAvailable: Boolean

    /** Asks whether the model can be used now. Never sends any text. */
    fun check(onResult: (LlmState) -> Unit)

    /**
     * The messages are only for this request, so they must contain everything the model has to know. Calls back once, unless
     * cancelled, and at the latest after [timeoutMs].
     */
    fun send(messages: List<LlmMessage>, timeoutMs: Long, onResult: (LlmResult) -> Unit): LlmRequest

    /** Nothing will be needed for some time, e.g. because the keyboard is closed. Can be used again later. */
    fun release()
}

internal fun interface LlmRequest {
    /** Also stops the work on the other side. */
    fun cancel()
}

internal class LlmMessage(val role: Role, val text: String) {
    enum class Role { SYSTEM, USER }
}

internal enum class LlmState {
    /** Not known yet. */
    CHECKING,
    READY,
    /** The server is there, but the model is still loading. */
    LOADING,
    NOT_SET_UP,
    NO_CONNECTION,
    CERTIFICATE_PROBLEM,
    SERVER_ERROR
}

internal sealed interface LlmResult {
    /** The complete answer. An answer that was cut off must not be reported as this. */
    class Reply(val text: String) : LlmResult
    /** The messages and the answer don't fit into the context of the model. */
    data object TooLong : LlmResult
    data object TimedOut : LlmResult
    class Failed(val state: LlmState) : LlmResult
}

/** Null if there is none. The real one will be connected here, until then there is only a fake one for trying AI mode. */
internal fun createLlmService(): LlmService? = if (BuildConfig.DEBUG) FakeLlm() else null
