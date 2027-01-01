// SPDX-License-Identifier: GPL-3.0-only AND MIT
// The cases are from ios/HEXMobileTests/CustomVocabularyTests.swift, and DictationLearningTest.kt and SpeechAndTypingAuditFixesTest.kt
// in android/app/src/test/java/ly/anoma/hex/speech, in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.text

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WordListsTest {
    private fun spell(expected: String, text: String, vararg terms: String) =
        assertEquals(expected, VocabularySpelling.apply(terms.toList(), text), text)

    @Test fun vocabulary() {
        spell("i use Claude in OpenCode.", "i use claude in open code.", "Claude", "OpenCode")
        spell("OpenCode is great", "Open-Code is great", "OpenCode")
        spell("open, code", "open, code", "OpenCode")
        spell("hexagon", "hexagon", "Hex")
        spell("Hex", "hex", "Hex")
        spell("Claude's idea", "claude's idea", "Claude")
        spell("Claude’s idea", "claude’s idea", "Claude")
        spell("a cloud", "a cloud", "Claude")
        spell("i use claude in open code.", "i use claude in open code.")
        spell("i use claude in open code.", "i use claude in open code.", "a")
        spell("my iPhone 17 broke", "my iphone 17 broke", "iPhone 17")
        spell("my iPhone 7 broke", "my iphone 7 broke", "iPhone 7")
        spell("go with Plan B", "go with plan b", "Plan B")
        spell("the Formula 1 race", "the formula 1 race", "Formula 1")
        spell("an X-ray today", "an x-ray today", "X-ray")
        spell("an X-ray", "an x ray", "X-ray")
        spell("message me on WeChat", "message me on we chat", "WeChat")
        spell("OpenCode", "open code", "Open", "OpenCode")
        spell("live in a house", "live in a house", "Ina")
        spell("this is a test", "this is a test", "Isa")
        spell("go for a run", "go for a run", "Arun")
        spell("she'll come", "she'll come", "Shell")
        spell("we'll go", "we'll go", "Well")
        spell("open\n\ncode", "open\n\ncode", "OpenCode")
        spell("'Claude'", "'claude'", "Claude")
        spell("‘Claude’", "‘claude’", "Claude")
    }

    @Test fun vocabularyProblems() {
        val list = listOf("OpenCode")
        assertEquals(VocabularySpelling.Problem.DUPLICATE, VocabularySpelling.problem("open code", list))
        assertNull(VocabularySpelling.problem("open code", list, replacing = 0))
        assertEquals(VocabularySpelling.Problem.TOO_SHORT, VocabularySpelling.problem("a!", list))
        assertEquals(VocabularySpelling.Problem.TOO_LONG, VocabularySpelling.problem("a".repeat(65), list))
        assertEquals(VocabularySpelling.Problem.FULL, VocabularySpelling.problem("new", List(500) { "term$it" }))
        assertNull(VocabularySpelling.problem("Kubernetes", list))
    }

    @Test fun replacementsMatchUpToEightWholeWordsAndFollowCase() {
        val list = listOf(WordReplacement("one two three four five six seven eight", "8"), WordReplacement("jet hub", "github"))
        assertEquals("8 nine", WordReplacements.apply(list, "one two three four five six seven eight nine"))
        assertEquals("Github and GITHUB, not jet hubs", WordReplacements.apply(list, "Jet hub and JET HUB, not jet hubs"))
    }

    @Test fun replacementsPreserveSymbolsAndStandaloneLetters() {
        val list = listOf(WordReplacement("c++", "C++"), WordReplacement("c#", "C#"), WordReplacement("e-mail", "email"),
            WordReplacement("next.js", "Next.js"))
        assertEquals("Plan C and vitamin c", WordReplacements.apply(list, "Plan C and vitamin c"))
        assertEquals("We write C++ and C#.", WordReplacements.apply(list, "We write c++ and c#."))
        assertEquals("Send an email about Next.js.", WordReplacements.apply(list, "Send an e-mail about next.js."))
    }

    @Test fun replacementProblems() {
        val list = listOf(WordReplacement("jet hub", "GitHub"))
        fun problem(heard: String, write: String) = WordReplacements.problem(WordReplacements.cleaned(heard, write), list)
        assertEquals(WordReplacements.Problem.BLANK, problem("um", " "))
        assertEquals(WordReplacements.Problem.DUPLICATE, problem("Jet  Hub", "x"))
        assertEquals(WordReplacements.Problem.TOO_MANY_WORDS, problem("a b c d e f g h i", "x"))
        assertEquals(WordReplacements.Problem.NO_LETTERS, problem(":)", "🙂"))
        assertEquals(WordReplacements.Problem.HIDDEN_CHARACTERS, problem("a\u200Bb", "x"))
        assertNull(problem(" sign  off ", "Best,\r\nRyan"))
        assertEquals(1, WordReplacements.valid(list + list + WordReplacement("", "x")).size)
    }
}
