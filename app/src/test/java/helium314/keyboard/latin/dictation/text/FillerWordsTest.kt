// SPDX-License-Identifier: GPL-3.0-only AND MIT
// The cases are from src/dictation/filler_words.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.text

import kotlin.test.Test
import kotlin.test.assertEquals

class FillerWordsTest {
    private fun changes(vararg cases: Pair<String, String>) = cases.forEach { (heard, written) ->
        assertEquals(written, FillerWords.apply(heard), heard)
    }

    private fun keeps(vararg cases: String) = cases.forEach { assertEquals(it, FillerWords.apply(it)) }

    @Test fun fillersLeaveWithTheirCommasAndSpaces() = changes(
        "So, um, we should go." to "So, we should go.",
        "I think uh we should go." to "I think we should go.",
        "I think, um." to "I think.",
        "Well umm... maybe" to "Well maybe",
        "It was, er, erm, fine" to "It was, fine",
        "Done, uh" to "Done",
        "(um, aside)" to "(aside)",
    )

    @Test fun fillerAtTheStartHandsOnItsCapital() = changes(
        "Um, so I think" to "So I think",
        "Hello. Uh, we left. Ah. Then" to "Hello. We left. Then",
        "Uh, um, okay" to "Okay",
    )

    @Test fun lineBreaksAreKept() = changes(
        "First line.\nUm, second" to "First line.\nSecond",
        "one um\ntwo" to "one\ntwo",
    )

    @Test fun otherWordsStay() = keeps(
        "The umbrella is ahead of the error.",
        "Uhura said uh-huh.",
        "Take him to the ER.",
        "UM is a university.",
        "drum, Ahab, ermine",
        "Plain text, nothing to do.",
        "",
    )
}
