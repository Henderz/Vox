// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation.ai

import android.os.Handler
import android.os.Looper

/**
 * Stands in for the real model if it's turned on in the debug settings of a debug build, and always says so. It understands these instructions:
 * "test failure", "test too long", "test timeout" and "test offline", which also makes it unavailable for the next check.
 */
internal class FakeLlm : LlmService {
    private val main = Handler(Looper.getMainLooper())
    private var isOffline = false

    override val isAvailable get() = true

    override fun check(onResult: (LlmState) -> Unit) {
        val state = if (isOffline) LlmState.NO_CONNECTION else LlmState.READY
        isOffline = false
        main.postDelayed({ onResult(state) }, 300)
    }

    override fun send(messages: List<LlmMessage>, timeoutMs: Long, onResult: (LlmResult) -> Unit): LlmRequest {
        val instruction = AiPrompt.instruction(messages)
        val result = when {
            "test failure" in instruction.lowercase() -> LlmResult.Failed(LlmState.SERVER_ERROR)
            "test too long" in instruction.lowercase() -> LlmResult.TooLong
            "test offline" in instruction.lowercase() -> LlmResult.Failed(LlmState.NO_CONNECTION).also { isOffline = true }
            else -> LlmResult.Reply("This is a test reply. No AI is connected yet.\n\nYour instruction was: $instruction" +
                "\n\nThis is filler text, so there is something to scroll.".repeat(if ("shorter" in instruction.lowercase()) 0 else 12))
        }
        val answer = Runnable { onResult(result) }
        if ("test timeout" !in instruction.lowercase()) main.postDelayed(answer, 2000)
        return LlmRequest { main.removeCallbacks(answer) }
    }

    override fun release() { }
}
