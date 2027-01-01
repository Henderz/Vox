// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from android/app/src/test/java/ly/anoma/hex/speech/SilencedTest.kt in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SilencedTest {
    private val block = 640

    /** Feeds [blocks] 40 ms blocks of [sample]'s pattern, true once the recording counts as muted. */
    private fun feed(silenced: Silenced, blocks: Int, sample: (Int) -> Short): Boolean {
        val pcm = ShortArray(block) { sample(it) }
        var muted = false
        repeat(blocks) { if (silenced.block(pcm, 0, block)) muted = true }
        return muted
    }

    @Test fun onlyZerosForASecondIsMuted() {
        val silenced = Silenced()
        assertFalse(feed(silenced, 24) { 0 })
        assertTrue(feed(silenced, 1) { 0 })
    }

    @Test fun aQuietRoomsNoiseIsNeverMuted() {
        val silenced = Silenced()
        assertFalse(feed(silenced, 100) { if (it % 7 == 0) 3 else -2 })
    }

    @Test fun zerosAfterLiveAudioAreSilenceNotMuting() {
        val silenced = Silenced()
        assertFalse(feed(silenced, 2) { if (it == 5) 1 else 0 })
        assertFalse(feed(silenced, 100) { 0 })
    }
}
