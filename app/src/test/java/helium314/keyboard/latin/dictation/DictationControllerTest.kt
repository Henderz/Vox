// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import android.Manifest
import android.app.KeyguardManager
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
        })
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
