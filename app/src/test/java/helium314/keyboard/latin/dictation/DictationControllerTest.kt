// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import android.Manifest
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import helium314.keyboard.ShadowInputMethodManager2
import helium314.keyboard.ShadowInputMethodService
import helium314.keyboard.ShadowLocaleManagerCompat
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.dictation.ai.AiPrompt
import helium314.keyboard.latin.dictation.ai.LlmMessage
import helium314.keyboard.latin.dictation.ai.LlmRequest
import helium314.keyboard.latin.dictation.ai.LlmResult
import helium314.keyboard.latin.dictation.ai.LlmService
import helium314.keyboard.latin.dictation.ai.LlmState
import helium314.keyboard.latin.dictation.cleanup.ProtectedWords
import helium314.keyboard.latin.dictation.cleanup.TextCleaner
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.shadows.ShadowLog
import java.time.Duration
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Uses the real keyboard, controller, threads and pad. Only microphone, speech recognizer and text field are replaced. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowLocaleManagerCompat::class, ShadowInputMethodManager2::class, ShadowInputMethodService::class])
class DictationControllerTest {
    private lateinit var ime: LatinIME
    private lateinit var controller: DictationController
    private lateinit var inputView: View
    private val microphone = LinkedBlockingQueue<ShortArray>()
    private var modelInstalled = true
    @Volatile private var loadFails = false
    @Volatile private var loadAllowed = true
    @Volatile private var transcriptionAllowed = true
    private var cleansUp = false
    private val llm = ScriptedLlm()
    @Volatile private var cleanupAllowed = true

    @BeforeTest fun setUp() {
        ShadowInputMethodService.reset()
        ShadowInputMethodService.currentInputType = MULTI_LINE
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowAudioRecord.setSource(object : ShadowAudioRecord.AudioRecordSource {
            override fun readInShortArray(data: ShortArray, offset: Int, size: Int, isBlocking: Boolean): Int {
                // almost nothing, so waiting is not silence
                val block = microphone.poll(20, TimeUnit.MILLISECONDS) ?: ShortArray(1)
                block.copyInto(data, offset)
                return block.size
            }
        })
        ime = Robolectric.setupService(LatinIME::class.java)
        inputView = KeyboardSwitcher.getInstance().onCreateInputView(ime, true)
        controller = DictationController(ime, { modelInstalled }, {
            while (!loadAllowed) Thread.sleep(5)
            if (loadFails) throw ModelLoadException(false)
            SpeechTools(FakeRecognizer({ while (!transcriptionAllowed) Thread.sleep(2) }), FakeDetector())
        }, { cleansUp }, {
            object : TextCleaner {
                override fun clean(text: String, terms: ProtectedWords): String {
                    while (!cleanupAllowed) Thread.sleep(2)
                    return text.replace("13", "").trim()
                }
                override fun close() { }
            }
        }, llm)
        // the keyboard has none, because the test device is not supported
        LatinIME::class.java.getDeclaredField("mDictation").apply { isAccessible = true }.set(ime, controller)
        controller.onStartInput(editorInfo(), false)
    }

    @AfterTest fun tearDown() {
        loadAllowed = true
        transcriptionAllowed = true
        cleanupAllowed = true
        controller.onDestroy()
    }

    private fun editorInfo(app: String = "app", selection: Int = ShadowInputMethodService.selectionStart) = EditorInfo().apply {
        packageName = app
        inputType = ShadowInputMethodService.currentInputType
        initialSelStart = selection
        initialSelEnd = selection
    }

    private fun idle(ms: Long = 20) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 2_000_000_000
        while (!condition()) {
            if (System.nanoTime() > end) throw AssertionError("did not happen: $what, pad: '$padText', state: '$state', field: '$fieldText'")
            Thread.sleep(2)
            idle()
        }
    }

    private fun speak(level: Int, ms: Int) = repeat(ms / 100) { microphone.add(ShortArray(1600) { (level * 327.68).toInt().toShort() }) }

    private fun view(id: Int): TextView = inputView.findViewById(id)
    private val pad: View? get() = inputView.findViewById(R.id.dictation_pad)
    private val isPadVisible get() = pad?.visibility == View.VISIBLE
    private val padText get() = if (isPadVisible) view(R.id.dictation_text).text.toString() else ""
    private val state get() = if (isPadVisible) view(R.id.dictation_state).text.toString() else ""
    private val fieldText get() = ShadowInputMethodService.text
    private val keepsScreenOn get() =
        ime.window.window!!.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0
    private fun click(id: Int) { inputView.findViewById<View>(id).performClick(); idle() }
    /** a real microphone continues after the tap */
    private fun insert() { click(R.id.dictation_insert); speak(0, 300) }
    private fun string(id: Int) = ime.getString(id)

    /** Answers when the test wants it. */
    private class ScriptedLlm : LlmService {
        override var isAvailable = false // most tests are without AI
        var state = LlmState.READY
        var checks = 0
        var isReleased = false
        val requests = mutableListOf<Pair<List<LlmMessage>, (LlmResult) -> Unit>>()
        var cancelled = 0
        override fun check(onResult: (LlmState) -> Unit) { checks++; onResult(state) }
        var timeoutMs = 0L
        override fun send(messages: List<LlmMessage>, timeoutMs: Long, onResult: (LlmResult) -> Unit): LlmRequest {
            this.timeoutMs = timeoutMs
            requests.add(messages to onResult)
            return LlmRequest { cancelled++ }
        }
        override fun release() { isReleased = true }
        fun reply(text: String) = requests.last().second(LlmResult.Reply(text))
        val lastRequest get() = requests.last().first.last().text
    }

    private val aiView: View? get() = inputView.findViewById(R.id.ai_mode)
    private val isAiVisible get() = aiView?.visibility == View.VISIBLE
    private val version get() = view(R.id.ai_version).text.toString()
    private val aiText get() = view(R.id.ai_text).text.toString()
    private val aiStatus get() = if (view(R.id.ai_status).isShownInAi()) view(R.id.ai_status).text.toString() else ""
    private fun View.isShownInAi() = (parent as View).visibility == View.VISIBLE
    private fun version(number: Int, count: Int) = ime.getString(R.string.ai_version, number, count)

    /** Dictates "1 2" and opens AI mode. */
    private fun enhance() {
        llm.isAvailable = true
        open()
        speak(1, 600); speak(2, 600)
        waitFor("live text") { padText == "1 2" }
        click(R.id.dictation_enhance)
        waitFor("AI mode") { isAiVisible }
    }

    private fun open() {
        controller.onMicrophoneKey()
        idle()
        assertTrue(isPadVisible)
        // a real microphone always has some noise, and the first moment is ignored because of the vibration
        microphone.add(ShortArray(1600) { (it % 3).toShort() })
        speak(0, 200)
    }

    @Test fun textStaysInThePadUntilItIsInserted() {
        open()
        speak(1, 1000); speak(2, 600)
        waitFor("live text") { padText == "1 2" }
        assertEquals("", fieldText)
        speak(0, 600); speak(3, 800)
        waitFor("second phrase") { padText == "1 2 3" }
        assertEquals("", fieldText)
        insert()
        waitFor("inserted") { fieldText == "1 2 3" }
        waitFor("pad is empty") { padText == "" }
        // still listening, and the next insert gets a space
        speak(0, 600); speak(4, 600); speak(0, 600)
        waitFor("next draft") { padText == "4" }
        insert()
        waitFor("inserted") { fieldText == "1 2 3 4" }
        assertTrue(isPadVisible)
        assertEquals(string(R.string.dictation_listening), state)
    }

    @Test fun insertAndCloseInsertsTheUnfinishedPhrase() {
        open()
        speak(5, 700)
        waitFor("live text") { padText == "5" }
        click(R.id.dictation_insert_close)
        waitFor("inserted") { fieldText == "5" }
        waitFor("closed") { !isPadVisible }
        idle(1000)
        assertEquals("5", fieldText)
        assertFalse(keepsScreenOn)
    }

    @Test fun closingKeepsTheDraftForSomeTime() {
        open()
        speak(6, 700)
        waitFor("live text") { padText == "6" }
        click(R.id.dictation_close)
        assertFalse(isPadVisible)
        assertEquals("", fieldText)
        idle(60_000)
        open()
        waitFor("draft is back") { padText == "6" }
        click(R.id.dictation_close)
        idle(121_000)
        open()
        idle(200)
        assertEquals("", padText)
    }

    @Test fun anotherFieldNeverGetsTheText() {
        open()
        speak(7, 700)
        waitFor("live text") { padText == "7" }
        transcriptionAllowed = false
        insert()
        assertEquals(string(R.string.dictation_inserting), state)
        controller.onStartInput(editorInfo("other"), false)
        transcriptionAllowed = true // the text is ready now, but it's too late
        waitFor("closed") { !isPadVisible }
        idle(1000)
        assertEquals("", fieldText)
        open()
        waitFor("draft is kept") { padText == "7" }
        assertEquals("", fieldText)
    }

    @Test fun restartAfterInsertingDoesNotStopDictation() {
        open()
        speak(1, 600); speak(0, 600)
        waitFor("text") { padText == "1" }
        insert()
        waitFor("inserted") { fieldText == "1" }
        controller.onStartInput(editorInfo(selection = 0), true) // like some browsers, with the wrong position
        speak(2, 600); speak(0, 600)
        waitFor("still listening") { padText == "2" }
    }

    @Test fun padSurvivesANewKeyboardView() {
        open()
        speak(1, 600); speak(0, 600)
        waitFor("text") { padText == "1" }
        inputView = KeyboardSwitcher.getInstance().onCreateInputView(ime, true) // e.g. after rotating
        waitFor("pad is back") { padText == "1" }
        speak(2, 600); speak(0, 600)
        waitFor("still listening") { padText == "1 2" }
    }

    @Test fun lockErasesTheDraftAndScreenOffDoesNot() {
        open()
        speak(8, 700)
        waitFor("live text") { padText == "8" }
        val app = RuntimeEnvironment.getApplication()
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        idle()
        assertFalse(isPadVisible)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
        idle()
        open()
        waitFor("draft is kept") { padText.startsWith("8") }

        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        idle()
        val keyguard = shadowOf(app.getSystemService(KeyguardManager::class.java))
        keyguard.setKeyguardLocked(true)
        idle(2000)
        // the pad is not available until the phone is unlocked
        controller.onMicrophoneKey()
        idle()
        assertFalse(isPadVisible)
        keyguard.setKeyguardLocked(false)
        open()
        idle(500)
        assertEquals("", padText)
    }

    @Test fun passwordFieldsHaveNoPad() {
        ShadowInputMethodService.currentInputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        ime.mHandler.onStartInput(editorInfo(), false)
        ime.mHandler.onStartInputView(editorInfo(), false)
        controller.onMicrophoneKey()
        idle()
        assertFalse(isPadVisible)
    }

    @Test fun speechBeforeTheModelIsReadyIsNotLost() {
        loadAllowed = false
        open()
        speak(1, 800); speak(0, 600); speak(2, 800)
        waitFor("recorded") { microphone.isEmpty() }
        assertEquals(string(R.string.dictation_getting_ready), state)
        loadAllowed = true
        waitFor("caught up") { padText.startsWith("1") }
        speak(3, 300)
        waitFor("live again") { padText == "1 2 3" }
    }

    @Test fun failedLoadingKeepsTheRecording() {
        loadFails = true
        open()
        speak(1, 800); speak(0, 600)
        waitFor("failed") { state == string(R.string.dictation_load_failed) }
        assertEquals(string(R.string.dictation_retry), view(R.id.dictation_pause).contentDescription)
        waitFor("recorded") { microphone.isEmpty() }
        loadFails = false
        click(R.id.dictation_pause)
        waitFor("transcribed") { padText == "1" }
    }

    @Test fun deletedWordsDoNotComeBack() {
        open()
        speak(1, 500); speak(2, 500)
        waitFor("live text") { padText == "1 2" }
        click(R.id.dictation_delete)
        waitFor("deleted") { padText == "1" }
        speak(0, 600)
        waitFor("recorded") { microphone.isEmpty() }
        idle(300)
        Thread.sleep(50)
        idle(300)
        assertEquals("1", padText)
    }

    @Test fun clearCanBeUndoneForAShortTime() {
        open()
        speak(1, 600); speak(0, 600)
        waitFor("text") { padText == "1" }
        click(R.id.dictation_clear)
        waitFor("cleared") { padText == "" }
        click(R.id.dictation_clear)
        waitFor("undone") { padText == "1" }
        click(R.id.dictation_clear)
        waitFor("cleared") { padText == "" }
        assertEquals(string(R.string.dictation_undo), view(R.id.dictation_clear).contentDescription)
        idle(5100)
        assertEquals(string(R.string.dictation_clear), view(R.id.dictation_clear).contentDescription)
    }

    @Test fun screenStaysOnWhileListeningOnly() {
        open()
        speak(1, 600); speak(0, 600)
        waitFor("text") { padText == "1" }
        assertTrue(keepsScreenOn)
        idle(60_000) // longer than most screen timeouts
        assertTrue(keepsScreenOn)
        click(R.id.dictation_pause)
        waitFor("paused") { state == string(R.string.dictation_paused) }
        assertFalse(keepsScreenOn)
        click(R.id.dictation_pause)
        speak(2, 600); speak(0, 600)
        waitFor("listening") { state == string(R.string.dictation_listening) && padText == "1 2" }
        assertTrue(keepsScreenOn)
        idle(121_000)
        waitFor("stopped") { state == string(R.string.dictation_stopped_silence) }
        assertFalse(keepsScreenOn)
    }

    @Test fun mutedMicrophoneIsReported() {
        controller.onMicrophoneKey()
        speak(0, 1500)
        waitFor("reported") { state == string(R.string.dictation_stopped_muted) }
    }

    @Test fun terminalGetsNoLineBreak() {
        ShadowInputMethodService.currentInputType = InputType.TYPE_NULL
        controller.onStartInput(editorInfo("terminal"), false)
        open()
        speak(1, 600); speak(0, 600)
        waitFor("text") { padText == "1" }
        click(R.id.dictation_new_line)
        speak(2, 600); speak(0, 600)
        waitFor("text") { padText == "1\n2" }
        insert()
        waitFor("inserted") { fieldText == "1 2" }
        // the terminal doesn't tell whether it worked
        waitFor("offered") { view(R.id.dictation_clear).contentDescription == string(R.string.dictation_put_back) }
    }

    @Test fun missingModelOpensTheSettings() {
        modelInstalled = false
        controller.onMicrophoneKey()
        idle()
        assertFalse(isPadVisible)
        assertEquals("voice_input", shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity.getStringExtra("screen"))
    }

    @Test fun finishedPhrasesAreCleanedUp() {
        cleansUp = true
        open()
        speak(13, 800); speak(1, 600); speak(0, 600)
        waitFor("cleaned") { padText == "1" }
        click(R.id.dictation_as_heard)
        assertEquals("13 1", padText)
        click(R.id.dictation_as_heard)
        assertEquals("1", padText)
        insert()
        waitFor("inserted") { fieldText == "1" }
    }

    @Test fun insertWaitsForTheCleanup() {
        cleansUp = true
        open()
        speak(1, 600); speak(13, 600)
        waitFor("live text") { padText == "1 13" }
        cleanupAllowed = false
        insert()
        idle(500)
        assertEquals("", fieldText)
        assertEquals(string(R.string.dictation_inserting), state)
        cleanupAllowed = true
        waitFor("inserted") { fieldText == "1" }
    }

    @Test fun insertDoesNotWaitForASlowCleanup() {
        cleansUp = true
        open()
        speak(1, 600); speak(13, 600)
        waitFor("live text") { padText == "1 13" }
        cleanupAllowed = false
        insert()
        waitFor("inserted") { fieldText == "1 13" } // waitFor moves the clock too
        cleanupAllowed = true
        speak(2, 600); speak(0, 600)
        waitFor("next") { padText == "2" }
        assertEquals("1 13", fieldText)
    }

    @Test fun leavingWhileCleaningKeepsTheText() {
        cleansUp = true
        open()
        speak(1, 600); speak(13, 600)
        waitFor("live text") { padText == "1 13" }
        cleanupAllowed = false
        insert()
        idle(200)
        controller.onStartInput(editorInfo("other"), false)
        cleanupAllowed = true
        idle(2000)
        assertEquals("", fieldText)
        open()
        waitFor("draft is kept") { padText == "1" }
    }

    @Test fun enhanceIsHiddenWithoutModel() {
        open()
        speak(1, 600)
        waitFor("text") { padText == "1" }
        assertEquals(View.GONE, view(R.id.dictation_enhance).visibility)
        assertEquals(0, llm.checks)
    }

    @Test fun changedPromptIsUsedForTheNextRequest() {
        enhance()
        click(R.id.ai_friendlier)
        assertEquals(AiPrompt.DEFAULT, llm.requests.last().first.first().text)
        llm.reply("Dear 1 2")
        idle()
        DictationSettings.saveAiPrompt(ime, "Only rhymes.")
        click(R.id.ai_shorter)
        assertEquals("Only rhymes.", llm.requests.last().first.first().text)
        assertTrue("Make it shorter." in llm.lastRequest)
        DictationSettings.saveAiPrompt(ime, null)
    }

    @Test fun versionsAreAddedAndInserted() {
        enhance()
        assertEquals("1 2", aiText)
        assertEquals(string(R.string.ai_original), version)
        assertFalse(pad!!.visibility == View.VISIBLE)
        assertEquals(0, llm.requests.size) // nothing is sent by opening it
        click(R.id.ai_friendlier)
        assertTrue("Make it friendlier." in llm.lastRequest)
        assertEquals(ime.getString(R.string.ai_waiting, 0), aiStatus)
        llm.reply("<think>hmm</think>\nDear 1 2")
        idle()
        assertEquals(version(1, 1), version)
        assertEquals("Dear 1 2", aiText)

        // a dictated instruction, based on the viewed version
        click(R.id.ai_back)
        assertEquals("1 2", aiText)
        click(R.id.ai_mic)
        speak(0, 200); speak(7, 600)
        waitFor("instruction") { view(R.id.ai_instruction).text.toString() == "7" }
        assertEquals(1, llm.requests.size)
        click(R.id.ai_send)
        waitFor("sent") { llm.requests.size == 2 }
        assertTrue("Dear 1 2" in llm.lastRequest)
        assertTrue("The user is viewing: original" in llm.lastRequest)
        llm.reply("Second")
        idle()
        assertEquals(version(2, 2), version)
        assertEquals("", view(R.id.ai_instruction).text.toString())
        assertEquals("", fieldText)

        click(R.id.ai_back)
        assertEquals("Dear 1 2", aiText)
        click(R.id.ai_insert)
        waitFor("inserted") { fieldText == "Dear 1 2" }
        assertFalse(isAiVisible)
        assertEquals("", padText)
        // everything can be brought back for a moment
        assertEquals(string(R.string.dictation_put_back), view(R.id.dictation_clear).contentDescription)
        click(R.id.dictation_clear)
        assertTrue(isAiVisible)
        assertEquals(version(1, 2), version)
        click(R.id.ai_close)
        assertEquals("1 2", padText)
        click(R.id.dictation_clear)
        idle(6000)
        assertEquals(string(R.string.ai_enhance), view(R.id.dictation_enhance).text.toString())
    }

    @Test fun failedRequestKeepsEverything() {
        enhance()
        click(R.id.ai_shorter)
        llm.requests.last().second(LlmResult.TooLong)
        idle()
        assertEquals(string(R.string.ai_too_long), aiStatus)
        assertEquals("1 2", aiText)
        click(R.id.ai_status_action) // retry
        assertEquals(2, llm.requests.size)
        assertTrue("Make it shorter." in llm.lastRequest)
        click(R.id.ai_status_action) // cancel
        assertEquals(1, llm.cancelled)
        llm.reply("too late")
        idle()
        assertEquals("1 2", aiText)
        assertEquals("", aiStatus)
    }

    @Test fun neverWaitsForever() {
        enhance()
        click(R.id.ai_friendlier)
        assertEquals(120_000, llm.timeoutMs)
        idle(115_000)
        assertEquals(0, llm.cancelled)
        idle(10_000)
        assertEquals(1, llm.cancelled)
        assertEquals(string(R.string.ai_timed_out), aiStatus)
        llm.reply("too late")
        idle()
        assertEquals("1 2", aiText)
        // a timer of an older request must not stop the next one
        click(R.id.ai_friendlier)
        idle(60_000)
        llm.reply("one")
        idle()
        click(R.id.ai_friendlier)
        idle(70_000)
        assertEquals(1, llm.cancelled)
        llm.reply("two")
        idle()
        assertEquals("two", aiText)
    }

    @Test fun closingKeepsTheVersions() {
        enhance()
        click(R.id.ai_friendlier)
        llm.reply("Version one")
        idle()
        click(R.id.ai_close)
        assertEquals("1 2", padText)
        assertEquals(string(R.string.ai_back_to_session), view(R.id.dictation_enhance).text.toString())
        // the changed draft is a new version
        click(R.id.dictation_pause)
        speak(0, 200); speak(3, 600); speak(0, 600)
        waitFor("more text") { padText == "1 2 3" }
        click(R.id.dictation_enhance)
        waitFor("AI mode") { isAiVisible }
        assertEquals(version(2, 2), version)
        assertEquals("1 2 3", aiText)
    }

    @Test fun aiSessionIsKeptLongerThanTheDraftButNotForever() {
        enhance()
        click(R.id.ai_friendlier)
        controller.onWindowHidden()
        assertFalse(isPadVisible || isAiVisible)
        llm.reply("Answer after leaving")
        idle(14 * 60_000)
        controller.onMicrophoneKey()
        idle()
        assertTrue(isAiVisible)
        assertEquals("Answer after leaving", aiText)
        controller.onWindowHidden()
        idle(15 * 60_000 + 1000)
        controller.onMicrophoneKey()
        idle()
        assertFalse(isAiVisible)
        assertTrue(isPadVisible)
    }

    @Test fun lockErasesTheAiSessionAndCancelsTheRequest() {
        enhance()
        click(R.id.ai_friendlier)
        assertTrue(keepsScreenOn)
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        idle()
        assertEquals(1, llm.cancelled)
        assertFalse(isAiVisible)
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
        llm.reply("late")
        controller.onMicrophoneKey()
        idle()
        assertTrue(isPadVisible)
        assertEquals("", padText)
    }

    @Test fun unavailableModelIsExplained() {
        llm.isAvailable = true
        llm.state = LlmState.NO_CONNECTION
        open()
        speak(1, 600)
        waitFor("text") { padText == "1" }
        val button = view(R.id.dictation_enhance)
        assertTrue(button.paintFlags and android.graphics.Paint.STRIKE_THRU_TEXT_FLAG != 0)
        val checks = llm.checks
        llm.state = LlmState.READY
        click(R.id.dictation_enhance)
        assertFalse(isAiVisible)
        assertEquals(string(R.string.ai_no_connection), state)
        assertEquals(checks + 1, llm.checks) // tapping it also checks again
        assertTrue(button.paintFlags and android.graphics.Paint.STRIKE_THRU_TEXT_FLAG == 0)
        idle(31_000)
        assertEquals(checks + 2, llm.checks)
        assertEquals(0, llm.requests.size)
    }

    @Test fun copiedMessageIsOnlyReadWhenAsked() {
        ime.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", "Are you coming?"))
        enhance()
        click(R.id.ai_friendlier)
        assertFalse("Are you coming?" in llm.lastRequest)
        llm.reply("Hi")
        idle()
        click(R.id.ai_add_copied)
        assertTrue("Are you coming?" in view(R.id.ai_copied_text).text)
        click(R.id.ai_friendlier)
        assertTrue("Are you coming?" in llm.lastRequest)
        llm.reply("Hi")
        idle()
        click(R.id.ai_copied_remove)
        click(R.id.ai_friendlier)
        assertFalse("Are you coming?" in llm.lastRequest)
    }

    @Test fun anotherMessageStartsAnotherSession() {
        enhance()
        click(R.id.ai_friendlier)
        llm.reply("Version one")
        idle()
        click(R.id.ai_close)
        click(R.id.dictation_clear) // also ends the session
        idle(6000)
        click(R.id.dictation_pause)
        speak(0, 200); speak(5, 600)
        waitFor("text") { padText == "5" }
        click(R.id.dictation_enhance)
        waitFor("AI mode") { isAiVisible }
        assertEquals("5", aiText)
        click(R.id.ai_friendlier)
        assertFalse("Version one" in llm.lastRequest)
    }

    @Test fun padIsAsHighAsTheKeyboardAndAiModeAsTheWindow() {
        KeyboardSwitcher.getInstance().reloadMainKeyboard()
        enhance()
        click(R.id.ai_close)
        fun layout() = repeat(2) {
            inputView.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1500, View.MeasureSpec.EXACTLY))
            inputView.layout(0, 0, 720, 1500)
        }
        layout()
        val keyboard = inputView.findViewById<View>(R.id.main_keyboard_frame)
        assertTrue(keyboard.height in 1..1499)
        assertEquals(keyboard.top to keyboard.bottom, pad!!.top to pad!!.bottom)
        click(R.id.dictation_enhance)
        waitFor("AI mode") { isAiVisible }
        layout()
        assertEquals(0 to 1500, aiView!!.top to aiView!!.bottom)
    }

    @Test fun dictatedTextIsNeverLogged() {
        ShadowLog.clear()
        open()
        speak(77, 800); speak(0, 600)
        waitFor("text") { padText == "77" }
        click(R.id.dictation_insert_close)
        waitFor("inserted") { fieldText == "77" }
        assertFalse(ShadowLog.getLogs().any { Regex("\\b77\\b").containsMatchIn(it.msg.orEmpty()) })
    }

    companion object {
        private const val MULTI_LINE = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
    }
}
