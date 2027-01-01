// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from src/dictation/cleanup/v2/crf.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.cleanup

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln1p
import kotlin.math.max

private const val IMPOSSIBLE = Double.NEGATIVE_INFINITY

/**
 * Finds the most likely sequence of labels (conditional random field). [trans] is from, to. Label 0 means that nothing is done.
 * What is not likely enough as a whole is not done, which is more careful than looking at each word.
 */
@Serializable
internal class Crf(val start: DoubleArray, val end: DoubleArray, val trans: List<DoubleArray>) {
    private val size get() = start.size

    fun isValid(size: Int) = start.size == size && end.size == size && trans.size == size && trans.all { it.size == size }
        && (trans + start + end).all { row -> row.all { it.isFinite() } }

    fun viterbi(emissions: List<FloatArray>): IntArray {
        if (emissions.isEmpty()) return IntArray(0)
        var previous = DoubleArray(size) { start[it] + emissions[0][it] }
        val back = Array(emissions.size) { IntArray(size) }
        for (t in 1 until emissions.size) {
            previous = DoubleArray(size) { to ->
                val from = best { previous[it] + trans[it][to] }
                back[t][to] = from
                previous[from] + trans[from][to] + emissions[t][to]
            }
        }
        val path = IntArray(emissions.size)
        path[path.lastIndex] = best { previous[it] + end[it] }
        for (t in path.lastIndex downTo 1) path[t - 1] = back[t][path[t]]
        return path
    }

    private inline fun best(score: (Int) -> Double): Int {
        var best = 0
        var bestScore = IMPOSSIBLE
        for (i in 0 until size) {
            val value = score(i)
            if (value > bestScore) { best = i; bestScore = value }
        }
        return best
    }

    private class Posteriors(val alpha: List<DoubleArray>, val beta: List<DoubleArray>, val total: Double)

    private fun forward(emission: FloatArray, previous: DoubleArray, onlyDeleted: Boolean) = DoubleArray(size) { to ->
        if (onlyDeleted && to == 0) IMPOSSIBLE
        else emission[to] + logSum(size) { previous[it] + trans[it][to] }
    }

    private fun posteriors(emissions: List<FloatArray>): Posteriors? {
        val alpha = ArrayList<DoubleArray>(emissions.size)
        alpha.add(DoubleArray(size) { start[it] + emissions[0][it] })
        for (t in 1 until emissions.size) alpha.add(forward(emissions[t], alpha[t - 1], false))
        val beta = MutableList(emissions.size) { end }
        for (t in emissions.size - 2 downTo 0)
            beta[t] = DoubleArray(size) { from -> logSum(size) { trans[from][it] + emissions[t + 1][it] + beta[t + 1][it] } }
        val total = logSum(size) { alpha.last()[it] + end[it] }
        return if (total.isFinite()) Posteriors(alpha, beta, total) else null
    }

    /** Only keeps deletions if the probability that everything between two kept words is deleted is at least [floor]. */
    fun gated(emissions: List<FloatArray>, floor: Double): IntArray {
        val path = viterbi(emissions)
        if (path.isEmpty()) return path
        val posteriors = posteriors(emissions) ?: return IntArray(path.size)
        var from = 0
        while (from < path.size) {
            if (path[from] == 0) { from++; continue }
            var to = from
            while (to < path.size && path[to] != 0) to++
            var restricted = posteriors.alpha[from].copyOf().also { it[0] = IMPOSSIBLE }
            for (t in from + 1 until to) restricted = forward(emissions[t], restricted, true)
            val mass = logSum(size - 1) { restricted[it + 1] + posteriors.beta[to - 1][it + 1] }
            if (exp(mass - posteriors.total) < floor) path.fill(0, from, to)
            from = to
        }
        return path
    }

    /** Only keeps spans (an odd label, followed by the next one) with a probability of at least [floor]. */
    fun gatedSpans(emissions: List<FloatArray>, floor: Double): IntArray {
        val path = viterbi(emissions)
        if (path.isEmpty()) return path
        val posteriors = posteriors(emissions) ?: return IntArray(path.size)
        var from = 0
        while (from < path.size) {
            if (path[from] % 2 == 0) { path[from++] = 0; continue }
            val inside = path[from] + 1
            var to = from + 1
            var internal = 0.0
            while (to < path.size && path[to] == inside) {
                internal += trans[path[to - 1]][inside] + emissions[to][inside]
                to++
            }
            val mass = posteriors.alpha[from][path[from]] + internal + posteriors.beta[to - 1][path[to - 1]]
            if (exp(mass - posteriors.total) < floor) path.fill(0, from, to)
            from = to
        }
        return path
    }

    companion object {
        fun zeros(size: Int) = Crf(DoubleArray(size), DoubleArray(size), List(size) { DoubleArray(size) })

        private fun begins(label: Int) = label in intArrayOf(0, 1, 3, 4, 7, 8, 11)

        private fun isAllowed(from: Int, to: Int) = when (from) {
            4, 5 -> to == 5 || to == 6
            8, 9 -> to == 9 || to == 10
            11, 12 -> to == 12 || to == 13
            1, 2 -> to == 2 || begins(to)
            13, 14 -> to == 14 || begins(to)
            else -> begins(to)
        }

        /** Only allows complete deletions, and makes each one less likely by [keepBias]. */
        fun forActions(weights: Crf, keepBias: Double) = Crf(
            DoubleArray(15) { if (!begins(it)) IMPOSSIBLE else weights.start[it] - if (it != 0) keepBias else 0.0 },
            DoubleArray(15) { if (it in intArrayOf(4, 5, 8, 9, 11, 12)) IMPOSSIBLE else weights.end[it] },
            List(15) { from -> DoubleArray(15) { to ->
                if (!isAllowed(from, to)) IMPOSSIBLE
                else weights.trans[from][to] - if (from == 0 && to != 0) keepBias else 0.0
            } }
        )

        val forSpans = zeros(11).also { crf ->
            for (to in 2 until 11 step 2) {
                crf.start[to] = IMPOSSIBLE
                for (from in 0 until 11) if (from != to && from != to - 1) crf.trans[from][to] = IMPOSSIBLE
            }
        }

        private inline fun logSum(count: Int, value: (Int) -> Double): Double {
            var sum = IMPOSSIBLE
            for (i in 0 until count) {
                val next = value(i)
                sum = if (sum == IMPOSSIBLE) next else if (next == IMPOSSIBLE) sum else max(sum, next) + ln1p(exp(-abs(sum - next)))
            }
            return sum
        }
    }
}
