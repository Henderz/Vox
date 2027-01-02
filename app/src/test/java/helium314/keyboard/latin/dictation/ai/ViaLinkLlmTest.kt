// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation.ai

import androidx.core.content.edit
import com.via.link.client.Availability
import com.via.link.client.ChatMessage
import com.via.link.client.ChatOptions
import com.via.link.client.ChatResult
import com.via.link.client.LlmClient
import com.via.link.client.LlmStatus
import com.via.link.client.Reason
import com.via.link.client.Role
import com.via.link.client.ViaCall
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.latin.BuildConfig
import helium314.keyboard.latin.settings.DebugSettings
import helium314.keyboard.latin.utils.prefs
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowLocaleManagerCompat::class])
class ViaLinkLlmTest {
    private class Client : LlmClient {
        var status: (LlmStatus) -> Unit = { }
        var chat: (ChatResult) -> Unit = { }
        var messages = emptyList<ChatMessage>()
        var options = ChatOptions()
        var isCancelled = false
        private val call = object : ViaCall { override fun cancel() { isCancelled = true } }
        override fun status(onResult: (LlmStatus) -> Unit) = call.also { status = onResult }
        override fun chat(messages: List<ChatMessage>, options: ChatOptions, onResult: (ChatResult) -> Unit): ViaCall {
            this.messages = messages
            this.options = options
            chat = onResult
            return call
        }
    }

    private val client = Client()
    private var availability = Availability.READY_TO_CONNECT
    private var lookups = 0
    private var opened = 0
    private var closed = 0
    private val llm = ViaLinkLlm { opened++; ViaLinkLlm.Connection(client, { lookups++; availability }, { closed++ }) }
    private val messages = listOf(LlmMessage(LlmMessage.Role.SYSTEM, "rules"), LlmMessage(LlmMessage.Role.USER, "text"))

    private fun stateFor(status: LlmStatus): LlmState {
        lateinit var state: LlmState
        llm.check { state = it }
        client.status(status)
        return state
    }

    private fun resultFor(result: ChatResult): LlmResult? {
        var received: LlmResult? = null
        llm.send(messages, 120_000) { received = it }
        client.chat(result)
        return received
    }

    @Test fun enhanceIsOnlyHiddenIfViaLinkIsNotInstalled() {
        val expected = mapOf(Availability.READY_TO_CONNECT to true, Availability.WRONG_SIGNATURE to true,
            Availability.NOT_INSTALLED to false, Availability.UNSUPPORTED_ANDROID to false)
        assertEquals(Availability.entries.toSet(), expected.keys)
        for ((value, visible) in expected) {
            llm.release()
            availability = value
            assertEquals(visible, llm.isAvailable, "$value")
        }
    }

    @Test fun installationIsLookedUpAgainOnlyForChecks() {
        repeat(10) { llm.isAvailable }
        assertEquals(1, lookups)
        availability = Availability.NOT_INSTALLED
        llm.check { }
        assertFalse(llm.isAvailable)
        assertEquals(2, lookups)
    }

    @Test fun everyStatusHasAMessage() {
        assertEquals(LlmState.READY, stateFor(LlmStatus.Ready))
        assertEquals(LlmState.LOADING, stateFor(LlmStatus.Loading))
        val expected = mapOf(
            Reason.NOT_CONFIGURED to LlmState.NOT_SET_UP,
            Reason.MODEL_LOADING to LlmState.LOADING,
            Reason.DNS to LlmState.NO_CONNECTION,
            Reason.UNREACHABLE to LlmState.NO_CONNECTION,
            Reason.TIMEOUT to LlmState.NO_CONNECTION,
            Reason.CERTIFICATE to LlmState.CERTIFICATE_PROBLEM,
            Reason.BUSY to LlmState.BUSY,
            Reason.WRONG_SIGNATURE to LlmState.WRONG_KEY,
            Reason.VIA_LINK_UNAVAILABLE to LlmState.NO_VIA_LINK,
            Reason.DISCONNECTED to LlmState.NO_VIA_LINK,
            Reason.SERVER_ERROR to LlmState.SERVER_ERROR,
            Reason.UNKNOWN to LlmState.SERVER_ERROR,
        )
        for ((reason, state) in expected) assertEquals(state, stateFor(LlmStatus.Unavailable(reason)), "$reason")
        // a problem must never look like it's fine
        for (reason in Reason.entries) assertTrue(stateFor(LlmStatus.Unavailable(reason)) !in listOf(LlmState.READY, LlmState.CHECKING), "$reason")
    }

    @Test fun resultsOfChats() {
        assertEquals("answer", assertIs<LlmResult.Reply>(resultFor(ChatResult.Reply("answer", false))).text)
        assertEquals(LlmResult.TooLong, resultFor(ChatResult.Reply("incompl", true)))
        assertEquals(LlmResult.TooLong, resultFor(ChatResult.Failed(Reason.CONVERSATION_TOO_LONG)))
        assertEquals(LlmResult.TooLong, resultFor(ChatResult.Failed(Reason.TOO_LARGE)))
        assertEquals(LlmResult.TimedOut, resultFor(ChatResult.Failed(Reason.TIMEOUT)))
        assertEquals("", assertIs<LlmResult.Reply>(resultFor(ChatResult.Failed(Reason.NO_ANSWER))).text) // shown as an empty reply
        assertEquals(LlmState.NO_CONNECTION, assertIs<LlmResult.Failed>(resultFor(ChatResult.Failed(Reason.CONNECTION_LOST))).state)
        assertNull(resultFor(ChatResult.Cancelled))
    }

    @Test fun sendsEverythingWithTimeLimitAndDefaultThinking() {
        llm.send(messages, 120_000) { }
        assertEquals(listOf(Role.SYSTEM to "rules", Role.USER to "text"), client.messages.map { it.role to it.text })
        assertEquals(ChatOptions(replyTimeoutSeconds = 120), client.options)
        for ((ms, seconds) in listOf(30_000L to 30, 600_000L to 600, 900_000L to 600, 1L to 1)) {
            llm.send(messages, ms) { }
            assertEquals(seconds, client.options.replyTimeoutSeconds)
        }
    }

    @Test fun cancelAndRelease() {
        llm.send(messages, 1000) { }.cancel()
        assertTrue(client.isCancelled)
        llm.release()
        assertEquals(1, closed)
        llm.release()
        assertEquals(1, closed)
        assertTrue(llm.isAvailable) // can be used again
        assertEquals(2, opened)
    }

    @Test fun fakeIsOnlyUsedIfTurnedOn() {
        val context = RuntimeEnvironment.getApplication()
        assertIs<ViaLinkLlm>(createLlmService(context))
        assertFalse(createLlmService(context).isAvailable) // not installed here
        context.prefs().edit { putBoolean(DebugSettings.PREF_FAKE_AI, true) }
        // and never in other builds
        assertEquals(BuildConfig.DEBUG, createLlmService(context) is FakeLlm)
    }
}
