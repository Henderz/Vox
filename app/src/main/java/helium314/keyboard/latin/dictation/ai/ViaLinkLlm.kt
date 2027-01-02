// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation.ai

import android.content.Context
import com.via.link.client.Availability
import com.via.link.client.ChatMessage
import com.via.link.client.ChatOptions
import com.via.link.client.ChatResult
import com.via.link.client.LlmClient
import com.via.link.client.LlmStatus
import com.via.link.client.Reason
import com.via.link.client.Role
import com.via.link.client.ViaLink

/**
 * Uses the separate app Via Link, which is the only one that connects to the server. Its library checks before every call that the
 * app is signed with the same key as Vox, and sends nothing otherwise. Thinking is left off, which is Via Link's default.
 */
internal class ViaLinkLlm(private val connect: () -> Connection) : LlmService {
    constructor(context: Context) : this({
        val via = ViaLink(context)
        Connection(via.llm, via::availability, via::close)
    })

    /** After [close] it can't be used any more. */
    class Connection(val llm: LlmClient, val availability: () -> Availability, val close: () -> Unit)

    private var connection: Connection? = null
    private val current get() = connection ?: connect().also { connection = it }

    /** Remembered, because this is needed for every update of the pad. */
    private var availability: Availability? = null

    /** Also true if it's signed with another key, so that the user is told about it. */
    override val isAvailable: Boolean get() {
        val known = availability ?: current.availability().also { availability = it }
        return known == Availability.READY_TO_CONNECT || known == Availability.WRONG_SIGNATURE
    }

    override fun check(onResult: (LlmState) -> Unit) {
        availability = null // could have been installed or removed
        current.llm.status {
            onResult(when (it) {
                LlmStatus.Ready -> LlmState.READY
                LlmStatus.Loading -> LlmState.LOADING
                is LlmStatus.Unavailable -> state(it.reason)
            })
        }
    }

    override fun send(messages: List<LlmMessage>, timeoutMs: Long, onResult: (LlmResult) -> Unit): LlmRequest {
        val options = ChatOptions(replyTimeoutSeconds = (timeoutMs / 1000).toInt().coerceIn(1, 600))
        val call = current.llm.chat(messages.map { ChatMessage(role(it.role), it.text) }, options) {
            when (it) {
                // it was cut off, so it's not a complete message
                is ChatResult.Reply -> onResult(if (it.truncated) LlmResult.TooLong else LlmResult.Reply(it.text))
                is ChatResult.Failed -> onResult(when (it.reason) {
                    Reason.CONVERSATION_TOO_LONG, Reason.TOO_LARGE -> LlmResult.TooLong
                    Reason.TIMEOUT -> LlmResult.TimedOut
                    Reason.NO_ANSWER -> LlmResult.Reply("")
                    else -> LlmResult.Failed(state(it.reason))
                })
                ChatResult.Cancelled -> { }
            }
        }
        return LlmRequest { call.cancel() }
    }

    override fun release() {
        connection?.close?.invoke()
        connection = null
        availability = null
    }

    private fun role(role: LlmMessage.Role) = when (role) {
        LlmMessage.Role.SYSTEM -> Role.SYSTEM
        LlmMessage.Role.USER -> Role.USER
    }

    private fun state(reason: Reason) = when (reason) {
        Reason.NOT_CONFIGURED -> LlmState.NOT_SET_UP
        Reason.MODEL_LOADING -> LlmState.LOADING
        Reason.DNS, Reason.UNREACHABLE, Reason.CONNECTION_LOST, Reason.TIMEOUT -> LlmState.NO_CONNECTION
        Reason.CERTIFICATE -> LlmState.CERTIFICATE_PROBLEM
        Reason.BUSY -> LlmState.BUSY
        Reason.WRONG_SIGNATURE -> LlmState.WRONG_KEY
        Reason.NOT_INSTALLED, Reason.UNSUPPORTED_ANDROID, Reason.VIA_LINK_UNAVAILABLE, Reason.REFUSED,
        Reason.UNSUPPORTED_SERVICE, Reason.DISCONNECTED, Reason.CLOSED -> LlmState.NO_VIA_LINK
        else -> LlmState.SERVER_ERROR
    }
}
