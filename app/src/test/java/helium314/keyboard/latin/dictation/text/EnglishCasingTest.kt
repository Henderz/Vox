// SPDX-License-Identifier: GPL-3.0-only AND MIT
// The cases are from src/dictation/english_casing.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.text

import kotlin.test.Test
import kotlin.test.assertEquals

class EnglishCasingTest {
    private fun changes(vararg cases: Pair<String, String>) = cases.forEach { (heard, written) ->
        assertEquals(written, EnglishCasing.apply(heard), heard)
    }

    private fun keeps(vararg cases: String) = cases.forEach { assertEquals(it, EnglishCasing.apply(it)) }

    @Test fun wordsAfterASentenceGetACapital() = changes(
        "of the other images. and the canvas UI" to "of the other images. And the canvas UI",
        "does that make sense? really" to "does that make sense? Really",
        "check the header. at the top" to "check the header. At the top",
        "keep the fallback. for safety" to "keep the fallback. For safety",
        "ship the patch. when it passes" to "ship the patch. When it passes",
        "did that fail? too" to "did that fail? Too",
        "great job! don't touch it" to "great job! Don't touch it",
        "it passed. it's green now." to "it passed. It's green now.",
        "first line.\nsecond line." to "first line.\nSecond line.",
        "he said \"stop.\" then left" to "he said \"stop.\" Then left",
        "Done. git history is clean." to "Done. Git history is clean.",
    )

    @Test fun abbreviationsNamesPathsAndCodeStay() = keeps(
        "Use e.g. foo and i.e. bar.",
        "Bring apples, pears, etc. and oranges.",
        "Compare a vs. b and c v. d.",
        "Ask Dr. smith and Mr. jones or Ms. lee and Prof. clark.",
        "Meet at 10 a.m. tomorrow or 2 p.m. on Friday.",
        "Check Fig. two, No. five, approx. ten, Dept. six, Inc. and Ltd. or Corp. filings.",
        "Born in Jan. or Feb. or Sept. or Dec. last year.",
        "Wait... and then check again.",
        "Hmm… maybe tomorrow.",
        "Check version 1. iOS is ready.",
        "Ship the build. macOS stays fast.",
        "Test the client. gRPC and eBay work.",
        "Inspect foo.rs bar and baz.ts qux.",
        "Done. foo.rs is clean.",
        "Done. anoma.ly/hex is live.",
        "Done. https://a.b/c works.",
        "Done. v2.3 shipped.",
        "Done. --flag works.",
        "Done. npm install passed.",
        "Done. git status is clean.",
        "Done. git status.",
        "Done. cargo check.",
        "Done. git --version",
        "1. first list item",
        "Run `done. and` now.",
    )

    @Test fun pronounIGetsACapital() = changes(
        "yeah i don't know" to "yeah I don't know",
        "i didn't know that" to "I didn't know that",
        "i'm sure i'll see what i've missed and i'd fix it" to "I'm sure I'll see what I've missed and I'd fix it",
        "i’m ready and i’ll go" to "I’m ready and I’ll go",
        "wait, am i muted?" to "wait, am I muted?",
        "(i think so)" to "(I think so)",
    )

    @Test fun otherUsesOfIStay() = keeps(
        "for i in range",
        "let i = 0",
        "var i = 1",
        "int i = 0;",
        "const i = 2",
        "check arr[i] and matrix[i][j]",
        "pass -i to grep",
        "when i = 0 or i == 1 or i < 10 or i > 0",
        "increment i++ or i-- or i += 1",
        "open a/i/b and foo.i",
        "check `i` and `for i in xs`",
        "char 'i' in ASCII",
        "(i) first clause, (ii) second clause",
        "i. first roman item",
        "object { i: 0 }",
        "say i'",
    )

    @Test fun strayCapitalsInASentenceAreLowered() = changes(
        "could be nicer And sort of clean" to "could be nicer and sort of clean",
        "slopped up With agents today" to "slopped up with agents today",
        "swarms and Just wanted to check" to "swarms and just wanted to check",
        "plan for Maybe you can help" to "plan for maybe you can help",
        "talking About OpenCode With the team" to "talking about OpenCode with the team",
        "I Just wanted to ask" to "I just wanted to ask",
        "done. and Just wanted to check With them" to "done. And just wanted to check with them",
    )

    @Test fun namesTitlesAndMissingPeriodsStay() = keeps(
        "that for them Are we supposed to wait",
        "check the math Do we use floats",
        "bugs or issues Is anyone looking",
        "nothing in here There's an extra file",
        "look at this What do you think",
        "we ship on Monday with OpenCode",
        "watched Gone With the Wind yesterday",
        "built on Ruby On Rails today",
        "watched In Bruges last night",
        "read Into the Wild on vacation",
        "Note: With this flag enabled it passes",
    )

    @Test fun clauseCutOffByAPauseIsJoined() = changes(
        "I want to keep the current layout. Until we confirm the new one works." to "I want to keep the current layout until we confirm the new one works.",
        "leave it running. Unless the build fails" to "leave it running unless the build fails",
        "I skipped the call. Because the agenda moved. Then I wrote the notes." to "I skipped the call because the agenda moved. Then I wrote the notes.",
    )

    @Test fun realSentencesAreNotJoined() = keeps(
        "keep the layout. Until then, we wait.",
        "keep the layout. Until we confirm it, nothing ships.",
        "why did it fail? Because the disk was full.",
        "it stopped! Because the disk was full.",
        "keep the layout. Until when?",
        "keep the layout. Until.",
        "keep the layout.\nUntil we confirm the new one works.",
        "ship it Jan. Until we hear back.",
        "we use the API. Until we confirm the new one works.",
        "keep the layout. Until we confirm\nthe new one works.",
    )

    @Test fun vocabularyKeepsItsCapitals() {
        assertEquals("run Just build in the repo", EnglishCasing.apply("run Just build in the repo", listOf("Just")))
    }
}
