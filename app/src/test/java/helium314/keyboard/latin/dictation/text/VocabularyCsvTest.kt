// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from the tests of src/dictation/vocabulary.rs and vocabulary/csv.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.text

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class VocabularyCsvTest {
    private fun term(term: String, vararg soundsLike: String) = VocabularyTerm(term, soundsLike.toList())
    private fun correct(text: String, vararg vocabulary: VocabularyTerm) = SoundsLike.apply(vocabulary.toList(), text)

    @Test fun soundsLike() {
        val words = arrayOf(term("GitHub", "JetHub", "гитхаб"), term("OpenCode", "open code"))
        for ((heard, written) in listOf(
            "push to JetHub" to "push to GitHub",
            "jethub" to "GitHub",
            "JETHUB, jEtHuB." to "GitHub, GitHub.",
            "запушить в гитхаб" to "запушить в GitHub",
            "open code" to "OpenCode",
            "JetHubber" to "JetHubber",
            "Jet Hub" to "Jet Hub",
            "GITHUB" to "GITHUB",
        )) assertEquals(written, correct(heard, *words))
    }

    @Test fun wordsAreNotChangedByTheirSpellings() {
        val next = term("Next.js", "next")
        assertEquals("deploy Next.js now", correct("deploy Next.js now", next))
        assertEquals("next.js", correct("next.js", next))
        assertEquals("wait for Next.js week", correct("wait for next week", next))
        val hub = term("Open Code Hub", "open code")
        assertEquals("Open Code Hub", correct("Open Code Hub", hub))
        assertEquals("Open Code Hub", correct("open code", hub))
        // other words of the vocabulary neither
        assertEquals("next.js", correct("next.js", term("Next.js"), term("Nest", "next")))
        assertEquals("wait for Nest", correct("wait for next", term("Next.js"), term("Nest", "next")))
    }

    @Test fun tooShortSpellings() {
        assertEquals("I think", correct("I think", term("AI", "I")))
        assertEquals("a. test", correct("a. test", term("AI", "a.")))
        assertEquals("AI test", correct("a.b test", term("AI", "a.b")))
    }

    @Test fun soundsLikeComesFirst() {
        val rules = TextRules(vocabulary = listOf(term("GitHub", "jet hub")), replacements = listOf(WordReplacement("github link", "my page")))
        assertEquals("open My page", rules.apply("open jet hub link"))
        assertEquals("open jet hub", rules.copy(useVocabulary = false).apply("open jet hub"))
    }

    @Test fun rowsWithoutWord() {
        val text = "Term (required),Sounds like\ncappuccino,\"capuchin, cap a chino\"\n\n,orphan spelling\nRune,roon\nterms,,too,ignored\n"
        assertEquals(listOf(term("cappuccino", "capuchin", "cap a chino"), term("Rune", "roon"), term("terms")), VocabularyCsv.parse(text))
        assertEquals(listOf(term("Rune", "roon")), VocabularyCsv.parse("term,sounds like\nRune,roon\n"))
        assertEquals(listOf(term("Rune", "roon")), VocabularyCsv.parse("\uFEFFTERM,SOUNDS LIKE\r\nRune,roon\r\n"))
        assertEquals(listOf(term("Rune", "roon"), term("Term", "not a header")), VocabularyCsv.parse("Rune,roon\nTerm,not a header\n"))
        assertEquals(emptyList(), VocabularyCsv.parse("\n\r\n , , \n"))
    }

    @Test fun quotes() {
        assertNull(VocabularyCsv.parse("Rune,\"roon\nOpenCode,open code\n"))
        val text = "Term (required),Sounds like,Long form,Definition\r\n\"Dax, Inc.\",\"\"\"the\"\" boss\",,\"Says \"\"hi\"\" and bye\"\r\n" +
            "\"multi\nline\",one,,two\r\n"
        assertEquals(listOf(term("Dax, Inc.", "\"the\" boss"), term("multi\nline", "one")), VocabularyCsv.parse(text))
    }

    private fun assertMerged(result: VocabularyCsv.Result, added: Int, updated: Int, skipped: Int): List<VocabularyTerm> {
        assertIs<VocabularyCsv.Result.Merged>(result)
        assertEquals(listOf(added, updated, skipped), listOf(result.added, result.updated, result.skipped))
        return result.list
    }

    @Test fun merging() {
        val list = listOf(term("Rune", "roon"), term("OpenCode"))
        val imported = listOf(term("  Rune ", "roon", "RUNE", "ruin"), term("Cappuccino", "capuchin", "cap a chino"), term("opencode", "open code"))
        assertEquals(listOf(term("Rune", "roon", "ruin"), term("OpenCode", "open code"), term("Cappuccino", "capuchin", "cap a chino")),
            assertMerged(VocabularyCsv.merge(list, imported), 1, 2, 0))
        // several rows for one word
        assertEquals(listOf(term("Rune", "roon", "ruin"), term("open code")),
            assertMerged(VocabularyCsv.merge(emptyList(), listOf(term("Rune", "roon"), term("Rune", "ruin"), term("open code"))), 2, 0, 0))
        assertMerged(VocabularyCsv.merge(listOf(term("Rune")), listOf(term("Rune", "roon"), term("Rune", "ruin"))), 0, 1, 0)
    }

    @Test fun limits() {
        val long = "x".repeat(65)
        val spellings = Array(20) { "spelling $it" }
        val list = assertMerged(VocabularyCsv.merge(listOf(term("Rune")), listOf(term(long), term("Rune", *spellings), term("Rune", long))), 0, 1, 6)
        assertEquals(spellings.take(16), list[0].soundsLike)
        val full = List(500) { term("term $it") }
        val merged = assertMerged(VocabularyCsv.merge(full, listOf(term("one more"), term("ONE MORE"), term("term 0", "zero"))), 0, 1, 1)
        assertEquals(500, merged.size)
        assertEquals(listOf("zero"), merged[0].soundsLike)
    }

    @Test fun files() {
        fun import(bytes: ByteArray) = VocabularyCsv.import(emptyList(), bytes.inputStream())
        fun assertProblem(problem: VocabularyCsv.Problem, bytes: ByteArray) = assertEquals(problem, assertIs<VocabularyCsv.Result.Failed>(import(bytes)).problem)
        assertEquals(listOf(term("Rune")), assertMerged(import("Term (required)\nRune\n".toByteArray()), 1, 0, 0))
        assertProblem(VocabularyCsv.Problem.TOO_LARGE, ByteArray(1024 * 1024 + 1) { 'a'.code.toByte() })
        assertProblem(VocabularyCsv.Problem.NOT_TEXT, byteArrayOf(-1, -2))
        assertProblem(VocabularyCsv.Problem.UNCLOSED_QUOTE, "Rune,\"roon\n".toByteArray())
        assertProblem(VocabularyCsv.Problem.EMPTY, "Term (required)\n".toByteArray())
    }
}
