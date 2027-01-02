// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from the tests of src/dictation/cleanup/v2/bpe.rs and ios/HEXMobileTests/CleanupV3Tests.swift in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.cleanup

import helium314.keyboard.latin.dictation.ImportResult
import helium314.keyboard.latin.dictation.PickedFile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class) // for the JSON reader
class CleanupModelTest {
    @get:Rule val folder = TemporaryFolder()

    /** Knows "he", "hel", "hello" and "lo". */
    private fun tokenizerJson(prefixSpace: Boolean = false): String {
        val vocabulary = JSONObject()
        Tokenizer.byteCharacters.forEachIndexed { i, char -> vocabulary.put(char.toString(), i) }
        listOf("he", "hel", "lo", "hello").forEachIndexed { i, token -> vocabulary.put(token, 256 + i) }
        val added = listOf("[CLS]", "[SEP]", "[MASK]", "<asr:parakeet>", "<style:prose>")
            .mapIndexed { i, token -> JSONObject().put("id", 260 + i).put("content", token) }
        return JSONObject()
            .put("added_tokens", JSONArray(added))
            .put("normalizer", JSONObject().put("type", "NFC"))
            .put("pre_tokenizer", JSONObject().put("type", "ByteLevel").put("add_prefix_space", prefixSpace).put("use_regex", true))
            .put("model", JSONObject().put("type", "BPE").put("vocab", vocabulary)
                .put("merges", JSONArray("""[["h", "e"], "he l", ["l", "o"], ["hel", "lo"]]""")))
            .toString()
    }

    private val tokenizer by lazy { Tokenizer.read(tokenizerJson().reader()) }

    @Test fun tokens() {
        fun assertTokens(word: String, vararg tokens: Int) = assertContentEquals(tokens, tokenizer.encode(word))
        assertTokens("hello", 259)
        assertTokens("helo", 257, 'o'.code)
        assertTokens("hello's,", 259, '\''.code, 's'.code, ','.code)
        assertTokens("e\u0301", 0xc3, 0xa9) // one character
        assertTokens("hello[MASK]lo", 259, 262, 258)
        assertFailsWith<IllegalStateException> { Tokenizer.read(tokenizerJson(prefixSpace = true).reader()) }
        assertFailsWith<IllegalStateException> { Tokenizer.read("{}".reader()) }
    }

    @Test fun windows() {
        val windows = tokenizer.windows(listOf("hello", "helo", "hello", "lo"), 5, emptyList(), 0)
        assertEquals(listOf(0, 2), windows.map { it.firstWord })
        assertContentEquals(intArrayOf(260, 259, 257, 111, 261), windows[0].tokens)
        assertContentEquals(intArrayOf(1, 2), windows[0].starts)
        assertContentEquals(intArrayOf(260, 259, 258, 261), windows[1].tokens)
        assertTrue(tokenizer.windows(emptyList(), 512, emptyList(), 0).isEmpty())
        assertEquals(5, tokenizer.windows(listOf("helohelohelo"), 5, emptyList(), 0)[0].tokens.size) // too long, so it's cut
    }

    /** Wants to delete each token of [deleted], and nothing else. */
    private class FakeTagger(private val deleted: Int, private val onRun: (IntArray) -> Unit = { }) : Tagger {
        var isClosed = false
        override fun run(tokens: IntArray): FloatArray {
            onRun(tokens)
            val values = FloatArray(tokens.size * 158)
            for ((i, token) in tokens.withIndex()) values[i * 15 + if (token == deleted) 3 else 0] = 20f
            for (i in tokens.indices) {
                values[tokens.size * 143 + i * 4] = 20f
                values[tokens.size * 147 + i * 11] = 20f
            }
            return values
        }
        override fun close() { isClosed = true }
    }

    private fun model(tagger: Tagger, maxTokens: Int = 512, clock: () -> Long = { 0 }): CleanupModel {
        val config = CleanupConfig.parse(testConfig(hasPrefixTokens = true, maxTokens))!!
        config.punctuation.bias[0] = 20f
        return CleanupModel(config, tokenizer, tagger, clock)
    }

    @Test fun cleansEachLine() {
        val runs = mutableListOf<IntArray>()
        val tagger = FakeTagger(258, runs::add)
        val model = model(tagger)
        assertEquals("hello hello\n\nhello ", model.clean("hello lo hello\n\nlo hello ", ProtectedWords()))
        assertEquals(2, runs.size)
        assertEquals(listOf(260, 263, 264, 259), runs[0].take(4)) // what kind of text it is comes first
        assertEquals("", model.clean("", ProtectedWords()))
        model.close()
        assertTrue(tagger.isClosed)
    }

    @Test fun longTextInSeveralParts() {
        var runs = 0
        val model = model(FakeTagger(258) { runs++; assertTrue(it.size <= 36) }, maxTokens = 36)
        assertEquals("hello ".repeat(63) + "hello", model.clean("lo " + "hello ".repeat(63) + "hello", ProtectedWords()))
        assertEquals(4, runs)
    }

    @Test fun tooSlow() {
        var time = 0L
        assertEquals("hello", model(FakeTagger(258) { time += 1000 }, clock = { time }).clean("hello", ProtectedWords()))
        assertNull(model(FakeTagger(258) { time += 1001 }, clock = { time }).clean("hello", ProtectedWords()))
    }

    @Test fun correctionAfterAPause() {
        val runs = mutableListOf<IntArray>()
        val model = model(FakeTagger(258, runs::add))
        // nothing of the correction was deleted, so it's done again with the original sentences
        assertEquals("hello. No wait, hello", model.clean("hello. No wait, hello", ProtectedWords()))
        assertEquals(2, runs.size)
        assertEquals("hello. hello", model.clean("hello. lo hello", ProtectedWords())) // no correction
        assertEquals(3, runs.size)

        assertEquals("on Tuesday, no wait, Wednesday.", model.joinCorrections("on Tuesday. No wait, Wednesday."))
        assertEquals("on Tuesday, no, wait, Wednesday. Thanks.", model.joinCorrections("on Tuesday. No, wait. Wednesday. Thanks."))
        assertEquals("Call Anna, no sorry, call Maria.", model.joinCorrections("Call Anna. No sorry, call Maria."))
        for (text in listOf("I like this one. No wait, I don't.", "Hold it there. No, wait for me.", "He said no. Wait, no, he said yes.",
            "We can go. No wait, the shop is closed on Sunday.", "Is it there? No, wait, here.", "on Tuesday.\nNo wait, Wednesday."))
            assertEquals(text, model.joinCorrections(text))
    }

    @Test fun modelDoesNotWork() {
        val tagger = object : Tagger {
            override fun run(tokens: IntArray): FloatArray? = null
            override fun close() { }
        }
        assertNull(model(tagger).clean("hello", ProtectedWords()))
    }

    // ---- the file format of the model, as far as it's necessary for one layer ----

    private fun message(vararg fields: Pair<Int, Any>) = ByteArrayOutputStream().apply {
        fun varint(number: Long) {
            var rest = number
            do {
                write((rest and 0x7f).toInt() or if (rest ushr 7 != 0L) 0x80 else 0)
                rest = rest ushr 7
            } while (rest != 0L)
        }
        for ((number, value) in fields) {
            if (value is Int) { varint(number * 8L); varint(value.toLong()); continue }
            val bytes = when (value) { is String -> value.toByteArray(); is ByteArray -> value; else -> error("type") }
            varint(number * 8L + 2); varint(bytes.size.toLong()); write(bytes)
        }
    }.toByteArray()

    private fun node(type: String, inputs: List<String>, outputs: List<String>) =
        1 to message(*(inputs.map { 1 to it } + outputs.map { 2 to it } + (4 to type)).toTypedArray<Pair<Int, Any>>())

    private fun floats(vararg values: Float) =
        ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { values.forEach(::putFloat) }.array()

    private val largeWeights = ByteArray(5000) { it.toByte() }

    /** (x * weights) with two columns, which have different scales */
    private val quantizedModel = message(
        1 to 8,
        7 to message(
            node("DynamicQuantizeLinear", listOf("x"), listOf("xq", "xs", "xz")),
            node("MatMulInteger", listOf("xq", "w", "xz", "wz"), listOf("product")),
            node("Cast", listOf("product"), listOf("cast")),
            node("Mul", listOf("xs", "ws"), listOf("scale")),
            node("Mul", listOf("cast", "scale"), listOf("y")),
            node("Relu", listOf("y", "large"), listOf("result")),
            5 to message(1 to 2, 1 to 2, 2 to 3, 8 to "w", 9 to byteArrayOf(1, 2, -3, 4)),
            5 to message(1 to 2, 2 to 3, 5 to byteArrayOf(1, -1, -1, -1, -1, -1, -1, -1, -1, -1, 1), 8 to "wz"), // 1 and -1
            5 to message(1 to 5000, 2 to 3, 8 to "large", 9 to largeWeights),
            5 to message(1 to 2, 2 to 1, 4 to floats(0.5f, 2f), 8 to "ws"),
            12 to message(1 to "result"),
        ),
    )

    @Test fun convertsWeights() {
        val source = folder.newFile().apply { writeBytes(quantizedModel) }
        val target = folder.newFile()
        val weights = folder.newFile("weights")
        ModelConverter.convert(source, target, weights, 1)
        fun external(key: String, value: String) = 13 to message(1 to key, 2 to value)
        assertContentEquals(message(
            1 to 8,
            7 to message(
                1 to message(1 to "x", 1 to "w_float", 2 to "y", 4 to "MatMul"),
                node("Relu", listOf("y", "large"), listOf("result")),
                5 to message(1 to 5000, 2 to 3, 8 to "large", external("location", "weights"), external("offset", "0"), external("length", "5000"), 14 to 1),
                12 to message(1 to "result"),
                5 to message(1 to 2, 1 to 2, 2 to 1, 8 to "w_float", external("location", "weights"), external("offset", "8192"), external("length", "16"), 14 to 1),
            ),
        ), target.readBytes())
        assertContentEquals(largeWeights + ByteArray(3192) + floats(0f, 6f, -2f, 10f), weights.readBytes())
        assertFailsWith<IOException> { ModelConverter.convert(source, target, weights, 2) }
        source.writeBytes(quantizedModel.copyOf(quantizedModel.size - 20))
        assertFailsWith<IOException> { ModelConverter.convert(source, target, weights, 1) }
    }

    private fun zip(vararg files: Pair<String, ByteArray>) = ByteArrayOutputStream().also { output ->
        ZipOutputStream(output).use { for ((name, content) in files) { it.putNextEntry(ZipEntry(name)); it.write(content) } }
    }.toByteArray()

    private fun store(zip: ByteArray, freeSpace: Long = 1_000_000_000) = CleanupModelStore(File(folder.root, "cleanup"), zip.size.toLong(),
        MessageDigest.getInstance("SHA-256").digest(zip).joinToString("") { "%02x".format(it) }) { freeSpace }

    private val completeZip by lazy {
        zip("cleanup-v3/runtime.json" to testConfig().toByteArray(), "cleanup-v3/../../tokenizer.json" to tokenizerJson().toByteArray(),
            "cleanup-v3/cleanup_tagger_v3.int8.onnx" to quantizedModel, "other.txt" to ByteArray(3))
    }

    private fun picked(content: ByteArray, size: Long = content.size.toLong()) = PickedFile("model.zip", size) { content.inputStream() }

    @Test fun import() {
        val store = store(completeZip)
        assertFalse(store.isInstalled)
        assertEquals(ImportResult.Success, store.import(picked(completeZip, -1)))
        assertTrue(store.isInstalled)
        assertEquals(setOf("runtime.json", "tokenizer.json", "cleanup_tagger_v3.float.onnx", "cleanup_tagger_v3.float.weights"), File(folder.root, "cleanup").list()!!.toSet())
        assertEquals(listOf("cleanup"), folder.root.list()!!.toList())
        store.delete()
        assertFalse(store.isInstalled)
    }

    @Test fun importOnlyTheRightFile() {
        val store = store(completeZip)
        val changed = completeZip.copyOf().also { it[50]++ }
        for (file in listOf(picked(changed), picked(changed.copyOf(100)), picked(changed.copyOf(100), -1)))
            assertEquals(ImportResult.WrongFiles(listOf("model.zip")), store.import(file))
        assertEquals(ImportResult.Cancelled, store.import(picked(completeZip)) { true })
        assertEquals(ImportResult.ReadError("model.zip"), store.import(PickedFile("model.zip", -1) { null }))
        assertEquals(ImportResult.NotEnoughSpace(249_999_999), store(completeZip, 1).import(picked(completeZip)))
        val incomplete = zip("runtime.json" to testConfig().toByteArray())
        assertEquals(ImportResult.ReadError("model.zip"), store(incomplete).import(picked(incomplete)))
        assertFalse(store.isInstalled)
        assertTrue(folder.root.list()!!.isEmpty())
    }
}
