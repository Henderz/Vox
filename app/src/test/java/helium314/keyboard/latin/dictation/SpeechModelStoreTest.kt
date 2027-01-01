// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull

class SpeechModelStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private fun content(seed: Int, size: Int) = ByteArray(size) { (it * 7 + seed).toByte() }
    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun modelFile(name: String, bytes: ByteArray, storedName: String = name) = ModelFile(name, bytes.size.toLong(), sha(bytes), storedName)

    private val graph = content(1, 1000)
    private val weights = content(2, 300_000)
    private val single = content(3, 310_000)
    private val shared = content(4, 500)
    private val config = "SessionConfig.session.disable_prepacking=1\n".toByteArray()

    private val packages = listOf(
        SpeechModelStore.ModelPackageFiles(ModelPackage.SPLIT_ENCODER, listOf(modelFile("encoder.int8.onnx", graph),
            modelFile("encoder.int8.weights", weights), modelFile("tokens.txt", shared), modelFile("ort.config", config))),
        SpeechModelStore.ModelPackageFiles(ModelPackage.SINGLE_ENCODER,
            listOf(modelFile("encoder.int8.onnx", single, "encoder-single.int8.onnx"), modelFile("tokens.txt", shared))),
    )
    private val dir by lazy { File(folder.root, "model") }
    private fun store(free: Long = Long.MAX_VALUE / 2) = SpeechModelStore(dir, packages) { free }
    private fun picked(name: String, bytes: ByteArray, size: Long = bytes.size.toLong()) = PickedFile(name, size) { bytes.inputStream() }

    @Test fun splitPackageIsCompleteWithoutImportingTheConfig() {
        val store = store()
        assertEquals(ImportResult.Success, store.import(listOf(picked("a", graph), picked("b", weights), picked("c", shared))))
        assertEquals(ModelPackage.SPLIT_ENCODER, store.installedPackage())
        assertContentEquals(config, File(dir, "ort.config").readBytes())
        // the encoder finds the weights by this name
        assertContentEquals(weights, File(dir, "encoder.int8.weights").readBytes())
    }

    @Test fun singlePackageIsTheFallback() {
        val store = store()
        store.import(listOf(picked("encoder.int8.onnx", single), picked("tokens.txt", shared)))
        assertEquals(ModelPackage.SINGLE_ENCODER, store.installedPackage())
        store.import(listOf(picked("encoder.int8.onnx", graph), picked("encoder.int8.weights", weights)))
        assertEquals(ModelPackage.SPLIT_ENCODER, store.installedPackage())
        assertContentEquals(single, File(dir, "encoder-single.int8.onnx").readBytes())
    }

    @Test fun missingWeightsAreReported() {
        val store = store()
        assertEquals(ImportResult.Success, store.import(listOf(picked("encoder.int8.onnx", graph), picked("tokens.txt", shared))))
        assertNull(store.installedPackage())
        assertEquals(listOf("encoder.int8.weights"), store.missingFiles(ModelPackage.SPLIT_ENCODER).map { it.name })
    }

    @Test fun wrongChecksumAndWrongSizeAreNotKept() {
        val store = store()
        val sameSize = weights.copyOf().also { it[1234] = (it[1234] + 1).toByte() }
        val result = store.import(listOf(picked("bad.weights", sameSize), picked("photo.jpg", content(9, 77)), picked("tokens.txt", shared)))
        assertEquals(setOf("bad.weights", "photo.jpg"), assertIs<ImportResult.WrongFiles>(result).names.toSet())
        assertEquals(setOf("tokens.txt", "ort.config"), dir.list()!!.toSet())
    }

    @Test fun unknownSizeIsRecognizedByContent() {
        val store = store()
        assertEquals(ImportResult.Success, store.import(listOf(picked("x", shared, size = -1))))
        assertFalse(store.missingFiles(ModelPackage.SPLIT_ENCODER).any { it.name == "tokens.txt" })
    }

    @Test fun notEnoughSpaceCopiesNothing() {
        val store = store(free = 100_000_000L + weights.size - 1)
        assertEquals(ImportResult.NotEnoughSpace(1), store.import(listOf(picked("w", weights))))
        assertEquals(0, dir.list()!!.size)
    }

    @Test fun cancelledAndFailedImportsLeaveNoPartialFile() {
        val store = store()
        var reads = 0
        assertEquals(ImportResult.Cancelled, store.import(listOf(picked("w", weights)), { ++reads > 1 }))
        assertEquals(0, dir.list()!!.size)
        val broken = PickedFile("w", weights.size.toLong()) {
            object : InputStream() {
                private var left = 1000
                override fun read() = if (left-- > 0) 1 else throw IOException()
            }
        }
        assertEquals(ImportResult.ReadError("w"), store.import(listOf(broken)))
        assertEquals(0, dir.list()!!.size)
    }

    @Test fun pinnedFilesCanBeToldApart() {
        val files = ModelPackage.entries.flatMap { it.files }.distinctBy { it.sha256 }
        assertEquals(files.size, files.distinctBy { it.size }.size)
        assertEquals(files.size, files.distinctBy { it.storedName }.size)
        assertEquals(663_067_841, ModelPackage.SPLIT_ENCODER.files.sumOf { it.size })
        assertEquals(663_043_117, ModelPackage.SINGLE_ENCODER.files.sumOf { it.size })
    }
}
