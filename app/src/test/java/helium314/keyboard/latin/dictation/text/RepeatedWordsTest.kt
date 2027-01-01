// SPDX-License-Identifier: GPL-3.0-only AND MIT
// The cases are from src/dictation/repeats.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.text

import kotlin.test.Test
import kotlin.test.assertEquals

class RepeatedWordsTest {
    private fun changes(vararg cases: Pair<String, String>) = cases.forEach { (heard, written) ->
        assertEquals(written, RepeatedWords.apply(heard), heard)
    }

    private fun keeps(vararg cases: String) = cases.forEach { assertEquals(it, RepeatedWords.apply(it)) }

    @Test fun stuttersAndRepeatsAfterAPauseKeepOneWord() = changes(
        "the the build" to "the build",
        "check the... The design" to "check the design",
        "The the plan works." to "The plan works.",
    )

    @Test fun realRepeatsAndNamesStay() = keeps(
        "he had had enough",
        "that that is fine",
        "an A a few times",
        "so on... On the other hand",
        "the The Hague office",
        "of the of the plan",
        "on and on and on",
    )
}
