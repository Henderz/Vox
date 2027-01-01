// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from src/dictation/cleanup/v2/atoms.rs and v3/config.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.cleanup

import java.util.Locale

internal const val CLOSING_WRAPPERS = "\"'”’)]}"
internal const val CLAUSE_MARKS = ",.?!;:"

internal fun words(list: String) = list.split(' ', '\n').filter { it.isNotBlank() }.map { it.trim() }.toHashSet()

internal fun Int.isCjk() = this in 0x3400..0x4dbf || this in 0x4e00..0x9fff || this in 0xf900..0xfaff
    || this in 0x20000..0x323af || this in 0x3000..0x303f || this in 0xff01..0xff60 || this in 0xffe0..0xffee

internal fun Int.isNumeric() = when (Character.getType(this).toByte()) {
    Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
    else -> false
}

internal fun Int.isAlphanumeric() = Character.isAlphabetic(this) || isNumeric()

internal fun String.codePointList(): List<Int> = codePoints().toArray().asList()
internal fun String.hasCjk() = codePointList().any { it.isCjk() }
internal fun String.hasNumeric() = codePointList().any { it.isNumeric() }
internal fun String.endsAlphanumeric() = isNotEmpty() && codePointBefore(length).isAlphanumeric()
/** Whether a lowercase letter is followed by a capital, as in "useState". */
internal fun String.hasInnerCapital() = codePointList().zipWithNext().any { (a, b) -> Character.isLowerCase(a) && Character.isUpperCase(b) }
internal fun String.trimEndOf(chars: String) = trimEnd { it in chars }
internal fun String.trimStartOf(chars: String) = trimStart { it in chars }
internal fun String.endsWithAny(chars: String) = isNotEmpty() && last() in chars
internal fun String.lower() = lowercase(Locale.ROOT)
internal fun String.isAsciiDigits() = isNotEmpty() && all { it in '0'..'9' }

/** A word as the model gets it: [core] is the word with its punctuation, [separator] are the spaces and dashes after it. */
internal class Atom(val core: String, val separator: String)

/**
 * Splits text without losing anything: [leading] and all atoms together are the original text again. Chinese and Japanese
 * characters are separate atoms. Links, email addresses and command line flags are never split.
 */
internal class Atoms(text: String) {
    val leading: String
    val items: List<Atom>

    init {
        val first = text.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) text.length else it }
        leading = text.substring(0, first)
        val atoms = mutableListOf<Atom>()
        var position = first
        while (position < text.length) {
            val start = position
            var end = start
            while (end < text.length && !text[end].isWhitespace()) end++
            val token = text.substring(start, end)
            if ("://" in token || '@' in token || token.startsWith("--")) {
                position = end
            } else {
                val character = text.codePointAt(position)
                position += Character.charCount(character)
                if (!character.isCjk()) while (position < end) {
                    val next = text.codePointAt(position)
                    if (next.isCjk() || isDash(text[position]) || text.startsWith("--", position)) break
                    position += Character.charCount(next)
                }
            }
            val coreEnd = position
            while (position < text.length) {
                if (text[position].isWhitespace() || isDash(text[position])) position++
                else if (position == coreEnd && text.startsWith("--", position)) position += 2
                else break
            }
            atoms.add(Atom(text.substring(start, coreEnd), text.substring(coreEnd, position)))
        }
        items = atoms
    }

    fun modelWords() = items.map { it.core + it.separator.trimEnd() }

    private fun isDash(char: Char) = char == '—' || char == '–'
}

internal enum class CleanupAction {
    KEEP, DELETE_OPENER, DELETE_FILLER, DELETE_RESTART, DELETE_CORRECTION;

    val isDelete get() = this != KEEP

    companion object {
        /** [state] is an index of [CleanupConfig.ACTION_LABELS]. */
        fun of(state: Int) = when (state) {
            0 -> KEEP
            1, 2 -> DELETE_OPENER
            in 3..6 -> DELETE_FILLER
            in 7..10 -> DELETE_RESTART
            else -> DELETE_CORRECTION
        }
    }
}

/** What the model says about one atom. */
internal class Logits(
    val action: FloatArray = FloatArray(15),
    val left: FloatArray = FloatArray(64),
    val right: FloatArray = FloatArray(64),
    val case: FloatArray = FloatArray(4),
    val span: FloatArray = FloatArray(11),
) {
    companion object {
        /** Number of values for each token in the outputs of the model, in this order. */
        val WIDTHS = intArrayOf(15, 64, 64, 4, 11)

        /** [values] has all outputs one after the other. Null if they are not valid. */
        fun fromOutputs(values: FloatArray, tokens: Int): List<Logits>? {
            if (values.size != tokens * WIDTHS.sum() || values.any { !it.isFinite() }) return null
            fun row(output: Int, token: Int): FloatArray {
                val width = WIDTHS[output]
                val start = tokens * WIDTHS.take(output).sum() + token * width
                return values.copyOfRange(start, start + width)
            }
            return List(tokens) { Logits(row(0, it), row(1, it), row(2, it), row(3, it), row(4, it)) }
        }
    }
}
