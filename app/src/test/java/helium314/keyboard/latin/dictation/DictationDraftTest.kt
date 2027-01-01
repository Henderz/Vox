// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import helium314.keyboard.latin.dictation.text.TextRules
import helium314.keyboard.latin.dictation.text.VocabularyTerm
import helium314.keyboard.latin.dictation.text.splitByPhrases
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DictationDraftTest {
    private val draft = DictationDraft()
    private val changing get() = draft.parts().filter { it.changing }.joinToString("") { it.text }

    @Test fun livePhraseIsReplacedAndNeverDuplicated() {
        draft.onPhrase(1, "First.")
        draft.onLive(2, "see")
        draft.onLive(2, "see you")
        assertEquals("First. see you", draft.text())
        assertEquals("see you", changing)
        draft.onPhrase(2, "See you soon.")
        assertEquals("First. See you soon.", draft.text())
        assertEquals("", changing)
    }

    @Test fun nothingUnderstoodRemovesTheLivePhrase() {
        draft.onLive(1, "uh")
        draft.onPhrase(1, "")
        assertTrue(draft.isEmpty)
    }

    @Test fun backspaceLocksTheLivePhrase() {
        draft.onLive(1, "send the blue one")
        assertEquals(1L, draft.deleteWord())
        assertEquals("send the blue", draft.text())
        assertEquals("", changing)
        // results that were on their way must not bring the word back
        draft.onLive(1, "send the blue one")
        draft.onPhrase(1, "Send the blue one.")
        assertEquals("send the blue", draft.text())
        draft.onLive(2, "ones please")
        assertEquals("send the blue ones please", draft.text())
    }

    @Test fun backspaceGoesThroughPhrasesAndLineBreaks() {
        draft.onPhrase(1, "One two.")
        draft.addLineBreak()()
        draft.onPhrase(2, "Three.")
        assertNull(draft.deleteWord())
        assertEquals("One two.\n", draft.text())
        draft.deleteWord()
        assertEquals("One two.", draft.text())
        draft.deleteWord()
        assertEquals("One", draft.text())
        draft.deleteWord()
        assertTrue(draft.isEmpty)
        assertNull(draft.deleteWord())
    }

    @Test fun wordsSaidBeforeALineBreakStayBeforeIt() {
        draft.onLive(1, "first line")
        val done = draft.addLineBreak()
        draft.onPhrase(1, "First line.")
        draft.onPhrase(2, "Still before.") // said before the tap, but not displayed yet
        done()
        draft.onLive(3, "after")
        assertEquals("First line. Still before.\nafter", draft.text())
    }

    @Test fun severalLineBreaksWhileTranscribingIsBehind() {
        val first = draft.addLineBreak()
        val second = draft.addLineBreak()
        draft.onPhrase(1, "a")
        first()
        draft.onPhrase(2, "b")
        second()
        draft.onPhrase(3, "c")
        assertEquals("a\nb\nc", draft.text())
    }

    @Test fun deletedLineBreakDoesNotConfuseTheOrder() {
        draft.onPhrase(1, "a")
        val first = draft.addLineBreak()
        draft.deleteWord()
        val second = draft.addLineBreak()
        draft.onPhrase(2, "b")
        first()
        second()
        draft.onPhrase(3, "c")
        assertEquals("a b\nc", draft.text())
    }

    @Test fun undoingClearPutsTheTextInFrontOfWhatWasSaidSince() {
        draft.onPhrase(1, "Old text.")
        draft.onLive(2, "unfinished")
        draft.close()
        assertFalse(draft.isActive)
        val next = DictationDraft()
        next.onPhrase(3, "New.")
        draft.onPhrase(2, "Unfinished result that comes too late.")
        next.putInFront(draft)
        assertEquals("Old text. unfinished New.", next.text())
        next.onPhrase(2, "Late.")
        assertEquals("Old text. unfinished New.", next.text())
    }

    @Test fun cancelledInsertReturnsTheTextAndItsLatePhrases() {
        draft.onPhrase(1, "One.")
        draft.onLive(2, "two")
        // insert was tapped, later speech is for the next draft
        val next = DictationDraft()
        next.onLive(4, "five")
        val done = next.putInFront(draft)
        draft.onPhrase(2, "Two.")
        draft.onPhrase(3, "Three.")
        done()
        next.onPhrase(4, "Five.")
        assertEquals("One. Two. Three. Five.", next.text())
        assertTrue(draft.isActive) // still gets phrases for the other one
    }

    @Test fun lineBreakWorksAfterMovingTheText() {
        draft.onPhrase(1, "One.")
        val breakDone = draft.addLineBreak()
        val next = DictationDraft()
        val moveDone = next.putInFront(draft)
        draft.onPhrase(2, "Before the break.")
        breakDone()
        draft.onPhrase(3, "After.")
        moveDone()
        next.onPhrase(4, "Last.")
        assertEquals("One. Before the break.\nAfter. Last.", next.text())
    }

    @Test fun erasedDraftStaysEmpty() {
        draft.onPhrase(1, "secret")
        draft.onLive(2, "more")
        draft.erase()
        draft.onPhrase(2, "more secrets")
        draft.onLive(3, "even more")
        assertTrue(draft.isEmpty)
        assertEquals("", draft.text())
        assertFalse(draft.isActive)
    }

    private val rules = TextRules(vocabulary = listOf(VocabularyTerm("OpenCode")))
    private val improved = DictationDraft(rules::apply)

    @Test fun neighboringPhrasesAreProcessedTogether() {
        improved.onPhrase(1, "Um, keep the layout.")
        assertEquals("Keep the layout.", improved.text())
        improved.onLive(2, "Until um we")
        assertEquals("Keep the layout. Until um we", improved.text()) // not finished yet
        improved.onPhrase(2, "Until um we confirm it in open code.")
        assertEquals("Keep the layout until we confirm it in OpenCode.", improved.text())
    }

    @Test fun lineBreakSeparatesSentences() {
        improved.onPhrase(1, "keep the layout.")
        improved.addLineBreak()()
        improved.onPhrase(2, "Until um we confirm it.")
        assertEquals("keep the layout.\nUntil we confirm it.", improved.text())
    }

    @Test fun asHeardShowsTheOriginalExceptForEditedPhrases() {
        improved.onPhrase(1, "Um, first one.")
        improved.onPhrase(2, "Uh, second one.")
        improved.deleteWord()
        assertEquals("First one. Second", improved.text())
        improved.onPhrase(3, "Er, third one.")
        assertEquals("First one. Second Third one.", improved.text())
        assertTrue(improved.isImproved)
        improved.showsOriginal = true
        assertEquals("Um, first one. Second Er, third one.", improved.text())
        improved.deleteWord()
        assertEquals("Um, first one. Second Er, third", improved.text())
        improved.showsOriginal = false
        assertEquals("First one. Second Er, third", improved.text())
    }

    @Test fun editingDoesNotChangeTheTextBefore() {
        improved.onPhrase(1, "Keep the layout.")
        improved.onPhrase(2, "Until we confirm it.")
        assertEquals("Keep the layout until we confirm it.", improved.text())
        improved.deleteWord()
        assertEquals("Keep the layout until we confirm", improved.text())
        repeat(4) { improved.deleteWord() }
        assertEquals("Keep the", improved.text())
        improved.onPhrase(3, "Old one.")
        assertEquals("Keep the Old one.", improved.text())
    }

    @Test fun phraseOfFillersIsNotDisplayed() {
        improved.onPhrase(1, "First.")
        improved.onPhrase(2, "Um.")
        assertEquals("First.", improved.text())
        improved.deleteWord()
        assertEquals("", improved.text())
        assertTrue(improved.isEmpty)
    }

    @Test fun spokenLineBreaks() {
        val draft = DictationDraft(TextRules(spokenFormatting = true)::apply)
        draft.onPhrase(1, "Hello. New line.")
        draft.onPhrase(2, "Next one.")
        assertEquals("Hello.\nNext one.", draft.text())
        draft.deleteWord(); draft.deleteWord()
        assertEquals("Hello.\n", draft.text())
        draft.deleteWord()
        assertEquals("Hello.", draft.text())
    }

    @Test fun unchangedTextNeedsNoAsHeard() {
        improved.onPhrase(1, "Nothing to do.")
        assertFalse(improved.isImproved)
    }

    @Test fun partsOfProcessedTextAreComplete() {
        for (phrases in listOf(
            listOf("Um, keep the layout.", "Until we, uh, confirm it.", "Um.", "i think so"),
            listOf("the the", "the build is done. and", "Just wait"),
            listOf("new line", "a new line new paragraph b", "c"),
            listOf("open", "code is great"),
        )) {
            val text = TextRules(spokenFormatting = true, vocabulary = listOf(VocabularyTerm("OpenCode"))).apply(phrases.joinToString(" "))
            val parts = splitByPhrases(phrases, text)!!
            assertEquals(phrases.size, parts.size)
            var joined = ""
            for (part in parts) if (part.isNotEmpty())
                joined += (if (joined.isEmpty() || joined.endsWith('\n') || part.startsWith('\n')) "" else " ") + part
            assertEquals(text, joined)
        }
    }

    @Test fun contentIsNotPrinted() {
        draft.onPhrase(1, "secret")
        assertFalse("secret" in draft.toString())
    }
}
