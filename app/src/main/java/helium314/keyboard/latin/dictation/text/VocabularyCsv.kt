// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from src/dictation/vocabulary/csv.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.text

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/**
 * Imports the vocabulary that Hex exports, with the columns "Term (required)", "Sounds like", "Long form of the term (for
 * acronyms)" and "Definition and context". Only the first two are used.
 */
internal object VocabularyCsv {
    private const val MAX_BYTES = 1024 * 1024

    enum class Problem { TOO_LARGE, NOT_TEXT, UNCLOSED_QUOTE, EMPTY }

    sealed interface Result {
        class Failed(val problem: Problem) : Result
        /** The new [list]. [skipped] terms and spellings don't fit in it or can't be used. */
        class Merged(val list: List<VocabularyTerm>, val added: Int, val updated: Int, val skipped: Int) : Result
    }

    fun import(list: List<VocabularyTerm>, input: InputStream): Result {
        val bytes = input.readAtMost(MAX_BYTES + 1)
        if (bytes.size > MAX_BYTES) return Result.Failed(Problem.TOO_LARGE)
        val text = try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            return Result.Failed(Problem.NOT_TEXT)
        }
        val imported = parse(text) ?: return Result.Failed(Problem.UNCLOSED_QUOTE)
        return if (imported.isEmpty()) Result.Failed(Problem.EMPTY) else merge(list, imported)
    }

    private fun InputStream.readAtMost(count: Int): ByteArray {
        val bytes = ByteArray(count)
        var size = 0
        while (size < count) {
            val read = read(bytes, size, count - size)
            if (read < 0) break
            size += read
        }
        return bytes.copyOf(size)
    }

    /** Null if a quoted field doesn't end. */
    fun parse(text: String): List<VocabularyTerm>? {
        val rows = rows(text.removePrefix("\uFEFF"))?.filter { row -> row.any { it.isNotBlank() } } ?: return null
        val hasHeader = rows.firstOrNull()?.first()?.trim()?.lowercase() in setOf("term", "term (required)")
        return rows.drop(if (hasHeader) 1 else 0).filter { it[0].isNotBlank() }
            .map { VocabularyTerm(it[0].trim(), SoundsLike.parse(it.getOrElse(1) { "" })) }
    }

    private fun rows(text: String): List<List<String>>? {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var isQuoted = false
        fun endField() { row.add(field.toString()); field.clear() }
        fun endRow() { endField(); rows.add(row); row = mutableListOf() }
        var i = 0
        while (i < text.length) {
            val char = text[i]
            val next = text.getOrNull(i + 1)
            when {
                isQuoted && char == '"' && next == '"' -> { field.append('"'); i++ }
                isQuoted && char == '"' -> isQuoted = false
                isQuoted -> field.append(char)
                char == '"' && field.isEmpty() -> isQuoted = true
                char == ',' -> endField()
                char == '\r' && next == '\n' -> { }
                char == '\r' || char == '\n' -> endRow()
                else -> field.append(char)
            }
            i++
        }
        if (isQuoted) return null
        if (field.isNotEmpty() || row.isNotEmpty()) endRow()
        return rows
    }

    /** Words that are in [list] already keep their spelling, and get the additional "sounds like" spellings. */
    fun merge(list: List<VocabularyTerm>, imported: List<VocabularyTerm>): Result.Merged {
        val merged = list.toMutableList()
        val updated = mutableSetOf<Int>()
        val refused = mutableSetOf<String>()
        var skippedSpellings = 0
        for (new in imported) {
            val term = WordsText.line(new.term)
            var index = merged.indexOfFirst { VocabularySpelling.isSame(it.term, term) }
            if (index < 0) {
                if (VocabularySpelling.problem(term, merged.map { it.term }) != null) {
                    refused.add(term.lowercase())
                    continue
                }
                merged.add(VocabularyTerm(term))
                index = merged.lastIndex
            }
            val spellings = merged[index].soundsLike.toMutableList()
            for (spelling in new.soundsLike) {
                if (spelling.equals(merged[index].term, true) || spellings.any { it.equals(spelling, true) }) continue
                if (SoundsLike.problem(spellings + spelling) == null) spellings.add(spelling) else skippedSpellings++
            }
            if (spellings.size == merged[index].soundsLike.size) continue
            merged[index] = merged[index].copy(soundsLike = spellings)
            if (index < list.size) updated.add(index)
        }
        return Result.Merged(merged, merged.size - list.size, updated.size, refused.size + skippedSpellings)
    }
}
