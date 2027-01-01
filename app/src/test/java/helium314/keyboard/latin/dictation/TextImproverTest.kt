// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TextImproverTest {
    private val requests = mutableListOf<Pair<String, (String?) -> Unit>>()
    private var improved = 0
    private fun newImprover() = TextImprover({ it.replace("um ", "") }, { it.replaceFirstChar(Char::uppercase) },
        { text, done -> requests.add(text to done) }, { improved++ })
    private val draft = DictationDraft(newImprover())

    /** the "model" deletes words starting with x */
    private fun answer(index: Int = requests.lastIndex) =
        requests[index].let { (text, done) -> done(text.split(' ').filterNot { it.startsWith("x") }.joinToString(" ")) }

    @Test fun textIsImprovedLater() {
        draft.onPhrase(1, "um one xtwo three")
        assertEquals("One xtwo three", draft.text())
        assertTrue(draft.isImproving)
        assertEquals(listOf("one xtwo three"), requests.map { it.first })
        answer()
        assertEquals("One three", draft.text())
        assertFalse(draft.isImproving)
        assertEquals(1, improved)
        assertEquals(1, requests.size) // only once
        draft.showsOriginal = true
        assertEquals("um one xtwo three", draft.text())
        assertFalse(draft.isImproving)
    }

    @Test fun failedCleanupKeepsTheText() {
        draft.onPhrase(1, "um one xtwo")
        draft.text()
        requests.single().second(null)
        assertEquals("One xtwo", draft.text())
        assertFalse(draft.isImproving)
        assertEquals(1, requests.size)
    }

    @Test fun nextPhraseDoesNotBringDeletedWordsBack() {
        draft.onPhrase(1, "one xtwo")
        draft.text()
        answer()
        draft.onPhrase(2, "um three")
        assertEquals("One Three", draft.text()) // until the result for both is there
        assertEquals("one xtwo three", requests.last().first)
        answer()
        assertEquals("One three", draft.text())
    }

    @Test fun lateResultsAreIgnored() {
        draft.onPhrase(1, "one xtwo three")
        draft.text()
        draft.deleteWord()
        assertEquals("One xtwo", draft.text())
        answer(0)
        assertEquals("One xtwo", draft.text()) // edited
        draft.erase()
        assertEquals("", draft.text())
    }

    @Test fun erasedTextDoesNotComeBack() {
        val improver = newImprover()
        improver.improve("one")
        improver.erase()
        answer()
        assertEquals(0, improved)
    }

    @Test fun longDraftIsImprovedInParts() {
        val sentence = "word ".repeat(40) + "end."
        for (i in 1L..8L) { draft.onPhrase(i, sentence); draft.text(); answer() }
        assertTrue(requests.all { it.first.length < 1000 })
        assertEquals(List(8) { sentence }.joinToString(" ").lowercase(), draft.text().lowercase())
        // the parts before the last one don't change any more
        val count = requests.size
        draft.onPhrase(9, "last")
        draft.text()
        assertEquals(count + 1, requests.size)
        // without the end of a sentence too
        val other = DictationDraft(newImprover())
        for (i in 1L..20L) other.onPhrase(i, "word ".repeat(40).trim())
        other.text()
        assertTrue(requests.last().first.length < 2000)
    }
}
