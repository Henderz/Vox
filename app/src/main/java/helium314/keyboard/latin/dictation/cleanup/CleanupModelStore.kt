// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation.cleanup

import helium314.keyboard.latin.dictation.ImportResult
import helium314.keyboard.latin.dictation.PickedFile
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * Keeps the cleanup model in [dir], which only exists if the import was completed.
 * The supported file is https://github.com/anomalyco/hex/releases/download/model-cleanup-tagger-3/HexCleanupTagger-3-onnx.zip
 */
class CleanupModelStore(
    private val dir: File,
    private val size: Long = 26_975_342,
    private val sha256: String = "e8e468e3e36b45a0c62f6aab136a49ecb0de451e43690f02bffe5303140c42ce",
    private val freeSpace: () -> Long = { dir.parentFile?.usableSpace ?: 0 },
) {
    private val temporary = File(dir.path + ".part")

    val isInstalled get() = dir.isDirectory

    fun delete() = dir.deleteRecursively()

    internal fun load(threads: Int, clock: () -> Long): CleanupModel? = try {
        val config = CleanupConfig.parse(File(dir, CONFIG).readText())
        val tokenizer = File(dir, TOKENIZER).bufferedReader().use(Tokenizer::read)
        val tagger = if (config == null) null else OnnxTagger.load(File(dir, CONVERTED), threads)
        if (tagger == null) null else CleanupModel(config!!, tokenizer, tagger, clock).apply { warmUp() }
    } catch (_: IOException) {
        null
    } catch (_: IllegalStateException) { // tokenizer that is not supported
        null
    }

    fun import(file: PickedFile, isCancelled: () -> Boolean = { false }): ImportResult {
        if (file.size >= 0 && file.size != size) return ImportResult.WrongFiles(listOf(file.name))
        val missingSpace = NEEDED_SPACE - freeSpace()
        if (missingSpace > 0) return ImportResult.NotEnoughSpace(missingSpace)
        try {
            temporary.deleteRecursively()
            temporary.mkdirs()
            val zip = File(temporary, "model.zip")
            if (!copy(file, zip, isCancelled)) return if (isCancelled()) ImportResult.Cancelled else ImportResult.WrongFiles(listOf(file.name))
            extract(zip)
            zip.delete()
            val config = CleanupConfig.parse(File(temporary, CONFIG).readText()) ?: throw IOException(CONFIG)
            val original = File(temporary, MODEL)
            ModelConverter.convert(original, File(temporary, CONVERTED), File(temporary, WEIGHTS), config.quantizedLayers)
            original.delete()
            if (isCancelled()) return ImportResult.Cancelled
            dir.deleteRecursively()
            if (!temporary.renameTo(dir)) return ImportResult.ReadError(file.name)
            return ImportResult.Success
        } catch (_: IOException) {
            return ImportResult.ReadError(file.name)
        } catch (_: SecurityException) { // access to the picked file was lost
            return ImportResult.ReadError(file.name)
        } finally {
            temporary.deleteRecursively()
        }
    }

    /** Returns false if it was cancelled, or is another file. */
    private fun copy(file: PickedFile, target: File, isCancelled: () -> Boolean): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        (file.open() ?: throw IOException()).use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(1 shl 16)
                while (copied <= size) {
                    if (isCancelled()) return false
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                    output.write(buffer, 0, count)
                    copied += count
                }
            }
        }
        return copied == size && digest.digest().joinToString("") { "%02x".format(it) } == sha256
    }

    /** The content is known because of the checksum. Only the expected files are extracted, and never to another place. */
    private fun extract(zip: File) {
        val missing = mutableSetOf(CONFIG, TOKENIZER, MODEL)
        ZipInputStream(zip.inputStream().buffered()).use { input ->
            while (true) {
                val name = (input.nextEntry ?: break).name.substringAfterLast('/')
                if (missing.remove(name)) File(temporary, name).outputStream().use { input.copyTo(it) }
            }
        }
        if (missing.isNotEmpty()) throw IOException("missing $missing")
    }

    companion object {
        private const val CONFIG = "runtime.json"
        private const val TOKENIZER = "tokenizer.json"
        private const val MODEL = "cleanup_tagger_v3.int8.onnx"
        private const val CONVERTED = "cleanup_tagger_v3.float.onnx"
        private const val WEIGHTS = "cleanup_tagger_v3.float.weights"
        private const val NEEDED_SPACE = 250_000_000L // about 75 MB after the import, and don't fill up the phone completely
    }
}
