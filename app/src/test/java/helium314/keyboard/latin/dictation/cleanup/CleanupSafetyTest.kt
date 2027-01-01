// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from the tests of src/dictation/cleanup/v2/safety.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.cleanup

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CleanupSafetyTest {
    /**
     * Words in [text] marked with a letter will be deleted: f|um for a filler, r| for a restart, c| for a correction.
     * Returns what is left.
     */
    private fun kept(text: String, isPaired: Boolean = false, terms: List<String> = emptyList()): String {
        val words = text.split(' ').map { it.substringAfter('|') }
        val actions = text.split(' ').mapTo(mutableListOf()) {
            when (it.substringBefore('|', "")) {
                "f" -> CleanupAction.DELETE_FILLER
                "r" -> CleanupAction.DELETE_RESTART
                "c" -> CleanupAction.DELETE_CORRECTION
                else -> CleanupAction.KEEP
            }
        }
        val paired = text.split(' ').map { isPaired && '|' in it }
        CleanupSafety.enforce(words, actions, paired, ProtectedWords(terms))
        return words.filterIndexed { i, _ -> !actions[i].isDelete }.joinToString(" ")
    }

    private fun assertAllKept(text: String, isPaired: Boolean = false, terms: List<String> = emptyList()) =
        assertEquals(text.split(' ').joinToString(" ") { it.substringAfter('|') }, kept(text, isPaired, terms))

    private fun delete(text: String, index: Int, kind: String) =
        kept(text.split(' ').withIndex().joinToString(" ") { (i, word) -> if (i == index) "$kind|$word" else word })

    @Test fun fillersThatAreNone() {
        for ((text, index, isKept) in listOf(
            Triple("that button is grayed out like on the screenshot.", 5, true),
            Triple("Stop suppressing the word like.", 4, true),
            Triple("I had to retype the word like, which you ate", 6, true),
            Triple("behave like that C more", 1, true),
            Triple("Add padding. like the white padding", 2, true),
            Triple("it looks like it works", 2, true),
            Triple("please do it like this.", 3, true),
            Triple("say the word, like, twice", 3, false),
            Triple("it looks like super bad", 2, false),
            Triple("it looks like, fine", 2, false),
            Triple("I put it like on the table", 3, false),
            Triple("We left. Like, the car broke", 2, false),
            Triple("he was like this tall guy", 2, false),
            Triple("I do like the layout", 2, true),
            Triple("I kind of do like being able to test", 4, true),
            Triple("she does like that option", 2, true),
            Triple("we didn't like our draft", 2, true),
            Triple("the clip you actually like it starts fast", 4, true),
            Triple("I really like working on this", 2, true),
            Triple("I don't like know yet", 2, false),
            Triple("let's do like a quick pass", 2, false),
            Triple("it's actually like the same", 2, false),
            Triple("it was really like a mess", 3, false),
            Triple("she was like we should wait", 2, true),
            Triple("it was like super flaky", 2, false),
        )) assertEquals(isKept, delete(text, index, "f") == text, text)
        // other fillers next to it are still deleted
        assertEquals("the word like again", kept("the word f|like f|uh again"))
        assertEquals("behave like that", kept("behave r|like r|that like that"))
    }

    @Test fun sameWordInTheNextClause() {
        for ((text, index, isKept) in listOf(
            Triple("Archive all that, that sounds good", 2, true),
            Triple("Drop it, it really works well", 1, true),
            Triple("Click on it, it opens fast", 2, true),
            Triple("It, it really works well", 0, false),
            Triple("because it, it works well", 1, false),
            Triple("In that, that case we wait", 1, false),
            Triple("I think that, that we should wait", 2, false),
            Triple("living in la la land", 2, true),
        )) assertEquals(isKept, delete(text, index, "r") == text, text)
    }

    @Test fun iMean() {
        assertEquals("When I mean best flight, if we can", kept("When f|I f|mean best flight, f|I f|mean if we can"))
        assertEquals("what I mean is this", kept("what f|I f|mean f|uh is this"))
        assertEquals("I know what you mean, it's hard", kept("I know what you mean, f|I f|mean it's hard"))
        assertEquals("when, we left", kept("when, f|I f|mean, we left"))
    }

    @Test fun negationsAndNumbersStay() {
        for (kind in listOf("f", "r", "c")) for (word in listOf("without", "Without,"))
            assertAllKept("estimates $kind|$word $kind|it, with it")
        assertAllKept("r|remove r|not r|this please")
        assertAllKept("c|15, c|sorry, 50")
        assertEquals("50", kept("c|15, c|sorry, 50", isPaired = true))
        for (word in listOf("--no-verify", "useState", "x@y.test", "https://x.test", "main.rs", "a_b"))
            assertTrue(CleanupSafety.isSurfaceLocked(word), word)
    }

    @Test fun repeated() {
        assertEquals("so I think we should go", kept("so r|I r|think, I think we should go"))
        assertEquals("then we went to the store", kept("then we went r|to r|the, to the store"))
        assertEquals("can't we ship", kept("r|can't r|we f|uh can't we ship"))
        assertAllKept("r|can't r|we f|15 can't we ship")
        assertEquals("but I don't entirely know", kept("but r|I, r|I r|don't, I don't entirely know"))
    }

    @Test fun endOfSentence() {
        assertEquals("Item one of six. Next item", kept("Item one of c|six. f|Uh, c|sorry. Next item", isPaired = true))
        assertAllKept("Wait for r|what? What are you doing?")
        assertEquals("Let's check this today", kept("Let's r|check r|this? check this today"))
        assertEquals("Ship it,", kept("Ship it, f|uh."))
    }

    @Test fun corrections() {
        assertAllKept("Unexpected c|404s c|oh c|no check the logs", isPaired = true)
        assertAllKept("weekly c|digest c|no, product c|news. c|No, archive all", isPaired = true)
        assertEquals("Send it Wednesday.", kept("Send it c|Tuesday, c|no c|wait, Wednesday.", isPaired = true))
        assertEquals("fifty", kept("c|15, c|no c|wait, fifty", isPaired = true))
        assertEquals("meet Wednesday", kept("meet c|Tuesday, c|actually, Wednesday", isPaired = true))
        val terms = listOf("kubectl", "ServiceMesh")
        assertAllKept("replace c|ServiceMesh c|actually. So let's plan", isPaired = true, terms)
        assertAllKept("run c|kubectl c|wait, why did it fail", isPaired = true, terms)
    }

    @Test fun vocabularyAndBackchannels() {
        val terms = listOf("should", "ServiceMesh")
        assertEquals("should we ship", kept("f|Like, r|should should we ship", terms = terms))
        assertEquals("ServiceMesh works", kept("f|Like, r|ServiceMesh works", terms = terms))
        assertEquals("ship now", kept("f|Uh-huh, f|mm-hmm, f|uh-uh, ship now"))
        assertAllKept("send f|follow-up notes")
        assertAllKept("f|um f|uh") // never deletes everything
    }
}
