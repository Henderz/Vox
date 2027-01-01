// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from src/dictation/cleanup/v2/bpe.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.cleanup

import android.util.JsonReader
import android.util.JsonToken
import java.io.IOException
import java.io.Reader
import java.text.Normalizer

/** Splits words into the tokens the model knows, for a tokenizer.json with byte-level byte pair encoding. */
internal class Tokenizer private constructor(
    private val byteTokens: IntArray,
    /** Two tokens that can be merged, sorted. The ranks and results are at the same index. */
    private val pairs: LongArray,
    private val ranks: IntArray,
    private val results: IntArray,
    /** Longest first. */
    private val addedTokens: List<Pair<String, Int>>,
) {
    /** Tokens of the words from [firstWord], which starts at the token [starts]\[0] and so on. */
    class Window(val firstWord: Int, val tokens: IntArray, val starts: IntArray)

    private val start = addedToken("[CLS]")
    private val end = addedToken("[SEP]")

    fun addedToken(text: String) = addedTokens.firstOrNull { it.first == text }?.second ?: throw IOException("token $text missing")

    fun encode(word: String): IntArray {
        var rest = Normalizer.normalize(word, Normalizer.Form.NFC)
        val tokens = IntList()
        while (rest.isNotEmpty()) {
            val next = addedTokens.map { it to rest.indexOf(it.first) }.filter { it.second >= 0 }.minByOrNull { it.second }
            if (next == null) {
                encodeText(rest, tokens)
                break
            }
            val (token, index) = next
            encodeText(rest.substring(0, index), tokens)
            tokens.add(token.second)
            rest = rest.substring(index + token.first.length)
        }
        return tokens.toArray()
    }

    /** Parts of at most [maxTokens], each starting with [prefix] and [overlap] words of the part before. Words are never split. */
    fun windows(words: List<String>, maxTokens: Int, prefix: List<Int>, overlap: Int): List<Window> {
        val room = (maxTokens - 2 - prefix.size).coerceAtLeast(1)
        val encoded = words.map { word -> encode(word).let { if (it.size > room) it.copyOf(room) else it } }
        val windows = mutableListOf<Window>()
        var from = 0
        while (from < words.size) {
            val tokens = IntList()
            tokens.add(start)
            prefix.forEach(tokens::add)
            val starts = IntList()
            var to = from
            var used = 0
            while (to < words.size && used + encoded[to].size <= room) {
                starts.add(tokens.size)
                encoded[to].forEach(tokens::add)
                used += encoded[to].size
                to++
            }
            tokens.add(end)
            windows.add(Window(from, tokens.toArray(), starts.toArray()))
            if (to == words.size) break
            from = maxOf(from + 1, to - minOf(overlap, (to - from - 1).coerceAtLeast(0)))
        }
        return windows
    }

    private fun encodeText(text: String, tokens: IntList) {
        for (piece in pieces.findAll(text)) {
            val symbols = piece.value.toByteArray().map { byteTokens[it.toInt() and 0xff] }.filter { it >= 0 }.toMutableList()
            while (symbols.size >= 2) {
                var best = -1
                var bestAt = 0
                for (i in 0 until symbols.size - 1) {
                    val pair = pairs.binarySearch(pairOf(symbols[i], symbols[i + 1]))
                    if (pair >= 0 && (best < 0 || ranks[pair] < ranks[best])) { best = pair; bestAt = i }
                }
                if (best < 0) break
                symbols[bestAt] = results[best]
                symbols.removeAt(bestAt + 1)
            }
            symbols.forEach(tokens::add)
        }
    }

    private class IntList {
        private var array = IntArray(64)
        var size = 0
            private set
        fun add(value: Int) {
            if (size == array.size) array = array.copyOf(size * 2)
            array[size++] = value
        }
        fun toArray() = array.copyOf(size)
    }

    companion object {
        // all white space is listed, because \s is only ASCII on some versions of Android
        private const val SPACE = "\\s\\x{85}\\p{Z}"
        private val pieces = Regex("'s|'t|'re|'ve|'m|'ll|'d| ?\\p{L}+| ?\\p{N}+| ?[^$SPACE\\p{L}\\p{N}]+|[$SPACE]+")

        private fun pairOf(left: Int, right: Int) = left.toLong() shl 32 or right.toLong()

        /** The character that stands for each byte in the vocabulary. */
        val byteCharacters = run {
            var next = 256
            CharArray(256) { if (it in 0x21..0x7e || it in 0xa1..0xac || it in 0xae..0xff) it.toChar() else (next++).toChar() }
        }

        /** Throws [IOException] or [IllegalStateException] if it's not a tokenizer that is supported here. */
        fun read(input: Reader): Tokenizer {
            val reader = JsonReader(input)
            val addedTokens = mutableListOf<Pair<String, Int>>()
            val vocabulary = HashMap<String, Int>(70_000)
            val merges = ArrayList<Pair<String, String>>(50_000)
            var hasPreTokenizer = false
            reader.readObject { name ->
                when (name) {
                    "added_tokens" -> reader.readArray {
                        var content = ""
                        var id = 0
                        reader.readObject { key ->
                            when (key) {
                                "content" -> content = reader.nextString()
                                "id" -> id = reader.nextInt()
                                else -> reader.skipValue()
                            }
                        }
                        if (content.isNotBlank()) addedTokens.add(content to id)
                    }
                    "normalizer" -> if (!reader.skipNull()) reader.readObject { key ->
                        if (key == "type") check(reader.nextString() == "NFC") else reader.skipValue()
                    }
                    "pre_tokenizer" -> reader.readObject { key ->
                        when (key) {
                            "type" -> { check(reader.nextString() == "ByteLevel"); hasPreTokenizer = true }
                            "add_prefix_space" -> check(!reader.nextBoolean())
                            "use_regex" -> check(reader.nextBoolean())
                            else -> reader.skipValue()
                        }
                    }
                    "model" -> reader.readObject { key ->
                        when (key) {
                            "type" -> check(reader.nextString() == "BPE")
                            "vocab" -> reader.readObject { vocabulary[it] = reader.nextInt() }
                            "merges" -> reader.readArray {
                                if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                    reader.beginArray()
                                    merges.add(reader.nextString() to reader.nextString())
                                    reader.endArray()
                                } else {
                                    val (left, right) = reader.nextString().split(' ', limit = 2)
                                    merges.add(left to right)
                                }
                            }
                            else -> reader.skipValue()
                        }
                    }
                    else -> reader.skipValue()
                }
            }
            check(hasPreTokenizer)
            return create(vocabulary, merges, addedTokens)
        }

        private fun create(vocabulary: Map<String, Int>, merges: List<Pair<String, String>>, addedTokens: List<Pair<String, Int>>): Tokenizer {
            val byteTokens = IntArray(256) { vocabulary[byteCharacters[it].toString()] ?: -1 }
            check((0 until 0x80).all { byteTokens[it] >= 0 })
            class Merge(val pair: Long, val rank: Int, val result: Int)
            val known = merges.mapIndexedNotNull { rank, (left, right) ->
                Merge(pairOf(vocabulary[left] ?: return@mapIndexedNotNull null, vocabulary[right] ?: return@mapIndexedNotNull null),
                    rank, vocabulary[left + right] ?: return@mapIndexedNotNull null)
            }.distinctBy { it.pair }.sortedBy { it.pair }
            return Tokenizer(
                byteTokens,
                LongArray(known.size) { known[it].pair },
                IntArray(known.size) { known[it].rank },
                IntArray(known.size) { known[it].result },
                addedTokens.sortedByDescending { it.first.toByteArray().size }
            )
        }

        private inline fun JsonReader.readObject(onName: (String) -> Unit) {
            beginObject()
            while (hasNext()) onName(nextName())
            endObject()
        }

        private inline fun JsonReader.readArray(onEntry: () -> Unit) {
            beginArray()
            while (hasNext()) onEntry()
            endArray()
        }

        private fun JsonReader.skipNull(): Boolean {
            if (peek() != JsonToken.NULL) return false
            nextNull()
            return true
        }
    }
}
