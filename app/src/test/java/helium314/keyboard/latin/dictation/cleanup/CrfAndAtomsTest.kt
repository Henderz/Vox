// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from the tests of src/dictation/cleanup/v2/crf.rs and atoms.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.cleanup

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CrfAndAtomsTest {
    private val impossible = Double.NEGATIVE_INFINITY

    @Test fun onlyCompleteDeletions() {
        val crf = Crf.forActions(Crf.zeros(15), 0.0)
        for ((begin, inside, end) in listOf(Triple(4, 5, 6), Triple(8, 9, 10), Triple(11, 12, 13))) {
            val emissions = List(3) { FloatArray(15) }
            emissions[0][begin] = 20f
            emissions[1][inside] = 20f
            emissions[2][0] = 10f
            assertContentEquals(intArrayOf(begin, inside, end), crf.viterbi(emissions))
            assertEquals(impossible, crf.end[begin])
        }
        assertEquals(impossible, crf.start[13])
        assertContentEquals(intArrayOf(0), Crf.forSpans.viterbi(listOf(FloatArray(11).also { it[2] = 9f })))
    }

    @Test fun deletionIsOnlyLikelyAsAWhole() {
        // each word has 62 %, both together only 39 %
        val emissions = listOf(floatArrayOf(0f, 0.5f), floatArrayOf(0f, 0.5f), floatArrayOf(5f, 0f))
        val crf = Crf.zeros(2)
        assertContentEquals(intArrayOf(1, 1, 0), crf.viterbi(emissions))
        assertContentEquals(intArrayOf(0, 0, 0), crf.gated(emissions, 0.5))
        assertContentEquals(intArrayOf(1, 1, 0), crf.gated(emissions, 0.38))
    }

    @Test fun findsTheBestSequence() {
        val crf = Crf.forActions(Crf.zeros(15), 0.7)
        val emissions = List(3) { t -> FloatArray(15) { (t * 17 + it * 7) % 23 / 7f } }
        fun score(path: IntArray) = crf.start[path[0]] + crf.end[path[2]] + path.indices.sumOf { emissions[it][path[it]].toDouble() } +
            crf.trans[path[0]][path[1]] + crf.trans[path[1]][path[2]]
        val best = (0 until 15 * 15 * 15).maxOf { score(intArrayOf(it / 225, it / 15 % 15, it % 15)) }
        assertTrue(abs(score(crf.viterbi(emissions)) - best) < 1e-9)
    }

    @Test fun spansAreIndependent() {
        fun emission(vararg values: Pair<Int, Float>) = FloatArray(11) { -20f }.also { row -> values.forEach { (i, value) -> row[i] = value } }
        val unlikely = listOf(emission(0 to 1f, 7 to 0.8f), emission(0 to 0.8f, 8 to 1.1f))
        assertContentEquals(intArrayOf(7, 8), Crf.forSpans.viterbi(unlikely))
        assertContentEquals(intArrayOf(0, 0), Crf.forSpans.gatedSpans(unlikely, 0.5))
        assertContentEquals(intArrayOf(7, 8), Crf.forSpans.gatedSpans(unlikely, 0.35))
        val number = listOf(emission(1 to 8f), emission(2 to 8f))
        assertContentEquals(intArrayOf(1, 2, 0, 0), Crf.forSpans.gatedSpans(number + unlikely, 0.5))
    }

    @Test fun atoms() {
        for ((text, words) in listOf(
            "So—um—the" to listOf("So", "um", "the"),
            "嗯，useState很好。" to listOf("嗯", "，", "useState", "很", "好", "。"),
            "a--um–b" to listOf("a", "um", "b"),
            "--no-verify follow-up" to listOf("--no-verify", "follow-up"),
            "https://x.test/a--b?q=中 a@b.test" to listOf("https://x.test/a--b?q=中", "a@b.test"),
            "  “hello,”\tworld!  " to listOf("“hello,”", "world!"),
            "   \t  " to emptyList(),
            "" to emptyList(),
        )) {
            val atoms = Atoms(text)
            assertEquals(words, atoms.items.map { it.core })
            assertEquals(text, atoms.leading + atoms.items.joinToString("") { it.core + it.separator })
        }
        assertEquals(listOf("你", "好", "，", "world—", "um"), Atoms("  你好，world—um  ").modelWords())
    }

    @Test fun atomsLoseNothing() {
        for (codePoint in (0..0x10ffff).filter { it !in 0xd800..0xdfff }) {
            val char = String(Character.toChars(codePoint))
            val text = " \t甲$char—x--$char\n"
            val atoms = Atoms(text)
            assertEquals(text, atoms.leading + atoms.items.joinToString("") { it.core + it.separator })
        }
    }
}
