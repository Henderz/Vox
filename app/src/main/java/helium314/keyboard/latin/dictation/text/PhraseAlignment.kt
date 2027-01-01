// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation.text

/**
 * Finds out which part of [processed] belongs to which of [phrases], which were processed together. The parts are complete:
 * joined with spaces, or nothing after a line break, they are the same text as [processed].
 * Returns null if there is too much text to compare.
 */
internal fun splitByPhrases(phrases: List<String>, processed: String): List<String>? {
    if (phrases.size == 1) return listOf(processed)
    val word = Regex("\\S+")
    val heard = phrases.flatMapIndexed { index, phrase -> word.findAll(phrase).map { index to key(it.value) } }
    val written = word.findAll(processed).toList()
    if (heard.size.toLong() * written.size > MAX_COMPARISONS) return null

    // longest common subsequence of the words
    val length = Array(heard.size + 1) { IntArray(written.size + 1) }
    val keys = written.map { key(it.value) }
    for (h in heard.indices.reversed()) for (w in written.indices.reversed())
        length[h][w] = if (heard[h].second == keys[w]) length[h + 1][w + 1] + 1 else maxOf(length[h + 1][w], length[h][w + 1])

    // the phrase of every written word. Words that were changed belong to the phrase whose words are missing there.
    val phraseOf = IntArray(written.size)
    var h = 0
    var w = 0
    while (w < written.size) {
        if (h < heard.size && heard[h].second == keys[w]) phraseOf[w++] = heard[h++].first
        else if (h < heard.size && length[h + 1][w] >= length[h][w + 1]) h++
        else phraseOf[w++] = heard[(h - 1).coerceAtLeast(0)].first
    }

    val parts = ArrayList<String>()
    var start = 0
    for (phrase in phrases.indices) {
        val last = phraseOf.indexOfLast { it <= phrase }
        var end = if (last < 0) 0 else maxOf(start, written[last].range.last + 1)
        if (phrase == phrases.lastIndex) end = processed.length
        else while (end < processed.length && processed[end] == '\n') end++ // a line break stays with the phrase before it
        parts.add(processed.substring(start, end))
        start = if (end < processed.length && processed[end] == ' ') end + 1 else end
    }
    return parts
}

private fun key(word: String) = word.filter { it.isLetterOrDigit() }.lowercase()

private const val MAX_COMPARISONS = 1_000_000L
