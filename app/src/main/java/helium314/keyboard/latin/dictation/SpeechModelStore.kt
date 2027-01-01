// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** One file of a speech model. The encoders of both packages have the same [name], so they are [storedName] differently. */
class ModelFile(val name: String, val size: Long, val sha256: String, val storedName: String = name)

private val decoder = ModelFile("decoder.int8.onnx", 7_257_753, "a5e223392c90e75f8144cdb5eb95af7625db389e39edef2bd1a9c872b3298fe6")
private val joiner = ModelFile("joiner.int8.onnx", 1_735_860, "869f43f7d24595c55581ad3bf249a935fb8a71389fbdaa7504b9f46f93140f8a")
private val tokens = ModelFile("tokens.txt", 8_952, "dc0b4584ab2e4ddbf888425c076c61b736e7356a015250db7d307e6f1a8188ff")

/**
 * The supported packages of Parakeet Unified English 0.6B int8 (non-streaming), pinned to revisions of
 * https://huggingface.co/csukuangfj2/sherpa-onnx-nemo-parakeet-unified-en-0.6b-int8-non-streaming
 */
enum class ModelPackage(val encoder: ModelFile, val otherFiles: List<ModelFile>, val config: ModelFile?) {
    /** December 2026, revision 8a99bd99ad2c56dae89215b4523bfa090521a173. The encoder finds its weights by file name. */
    SPLIT_ENCODER(
        ModelFile("encoder.int8.onnx", 42_573_649, "8bc29bba33af21aabbfb181a1e256bf70af9e0865294653b6beb2623bb711e4c"),
        listOf(
            ModelFile("encoder.int8.weights", 611_491_584, "f1cf4caab697aaa20988a590f8c85f9ad9f45858f5f80a5715e1aed758198523"),
            decoder, joiner, tokens
        ),
        ModelFile("ort.config", 43, "50e7833bd35c72db4196a611dfa432ad0446a7c2fa06dbaa93b6d4ae2c864b14")
    ),
    /** April 2026, revision 8c3a10fb13408c7a7054f6898958bf1c64a8d6c7. */
    SINGLE_ENCODER(
        ModelFile("encoder.int8.onnx", 654_040_552, "6716910b7a0833997fec7a410494c995d70124001a0e9b66d6370d6aced577e0",
            storedName = "encoder-single.int8.onnx"),
        listOf(decoder, joiner, tokens),
        null
    );

    val files get() = listOf(encoder) + otherFiles + listOfNotNull(config)
}

/** A file picked by the user. [size] is -1 if the provider does not tell it. */
class PickedFile(val name: String, val size: Long, val open: () -> InputStream?)

sealed interface ImportResult {
    /** All files were imported. This does not mean that a package is complete, see [SpeechModelStore.installedPackage]. */
    data object Success : ImportResult
    data object Cancelled : ImportResult
    data class NotEnoughSpace(val missingBytes: Long) : ImportResult
    /** [names] are not files of a supported package: wrong size or checksum. Nothing of them is kept, other files are. */
    data class WrongFiles(val names: List<String>) : ImportResult
    data class ReadError(val name: String) : ImportResult
}

/**
 * Keeps the speech model in [dir]. Files are only stored after their checksum was verified, so it is sufficient to check
 * the size when using them.
 */
class SpeechModelStore(
    private val dir: File,
    private val packages: List<ModelPackageFiles> = ModelPackage.entries.map { ModelPackageFiles(it, it.files) },
    private val freeSpace: () -> Long = { dir.usableSpace },
) {
    /** exists so tests can use small files */
    class ModelPackageFiles(val modelPackage: ModelPackage, val files: List<ModelFile>)

    fun file(modelFile: ModelFile) = File(dir, modelFile.storedName)

    private fun isStored(modelFile: ModelFile) = file(modelFile).length() == modelFile.size

    fun missingFiles(modelPackage: ModelPackage) =
        packages.first { it.modelPackage == modelPackage }.files.filterNot(::isStored)

    /** The complete package to use, the newer one if both are complete. */
    fun installedPackage(): ModelPackage? = packages.firstOrNull { it.files.all(::isStored) }?.modelPackage

    fun hasAnyFile() = dir.listFiles()?.isNotEmpty() == true

    fun delete() = dir.deleteRecursively()

    /**
     * Copies [picked] files that belong to a package. Files are recognized by content, because downloads may be renamed.
     * [onProgress] gets the copied and total number of bytes.
     */
    fun import(picked: List<PickedFile>, isCancelled: () -> Boolean = { false }, onProgress: (Long, Long) -> Unit = { _, _ -> }): ImportResult {
        dir.mkdirs()
        deleteTemporaryFiles()
        val known = packages.flatMap { it.files }.distinctBy { it.sha256 }
        // the size is checked first, so a wrong file is found before copying hundreds of MB
        val (possible, wrong) = picked.partition { file -> file.size < 0 || known.any { it.size == file.size } }
        val wrongNames = wrong.map { it.name }.toMutableList()
        val toCopy = possible.filterNot { file -> known.any { it.size == file.size && isStored(it) } }
        val total = toCopy.sumOf { file -> if (file.size < 0) known.maxOf { it.size } else file.size }
        val missingSpace = total + RESERVED_SPACE - freeSpace()
        if (toCopy.isNotEmpty() && missingSpace > 0) return ImportResult.NotEnoughSpace(missingSpace)

        var done = 0L
        try {
            for (file in toCopy) {
                val temporary = File(dir, "import$TEMPORARY_SUFFIX")
                val limit = known.maxOf { it.size }
                val sha256 = try {
                    val input = file.open() ?: return ImportResult.ReadError(file.name)
                    input.use { copy(it, temporary, limit, isCancelled) { bytes -> done += bytes; onProgress(done, total) } }
                } catch (_: IOException) {
                    return ImportResult.ReadError(file.name)
                } catch (_: SecurityException) { // access to the picked file was lost
                    return ImportResult.ReadError(file.name)
                }
                if (isCancelled()) return ImportResult.Cancelled
                val modelFile = known.firstOrNull { it.sha256 == sha256 && it.size == temporary.length() }
                if (modelFile == null) {
                    wrongNames.add(file.name)
                } else {
                    val target = file(modelFile)
                    target.delete()
                    if (!temporary.renameTo(target)) return ImportResult.ReadError(file.name)
                }
                temporary.delete()
            }
        } finally {
            deleteTemporaryFiles()
        }
        writeConfigIfNecessary()
        return if (wrongNames.isEmpty()) ImportResult.Success else ImportResult.WrongFiles(wrongNames)
    }

    /** ort.config is a single line we know, so it does not need to be imported. */
    private fun writeConfigIfNecessary() {
        val config = packages.flatMap { it.files }.firstOrNull { it.name == "ort.config" } ?: return
        if (isStored(config)) return
        val content = ORT_CONFIG.toByteArray()
        if (MessageDigest.getInstance("SHA-256").digest(content).toHex() == config.sha256)
            file(config).writeBytes(content)
    }

    private fun deleteTemporaryFiles() {
        dir.listFiles { file -> file.name.endsWith(TEMPORARY_SUFFIX) }?.forEach { it.delete() }
    }

    /** Returns the SHA-256 of what was copied. Stops when cancelled or when reading more than [limit] bytes. */
    private fun copy(input: InputStream, target: File, limit: Long, isCancelled: () -> Boolean, onBytes: (Int) -> Unit): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1 shl 18)
        var copied = 0L
        FileOutputStream(target).use { output ->
            while (!isCancelled() && copied <= limit) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
                output.write(buffer, 0, count)
                copied += count
                onBytes(count)
            }
            output.fd.sync()
        }
        return digest.digest().toHex()
    }

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

    companion object {
        private const val TEMPORARY_SUFFIX = ".part"
        private const val ORT_CONFIG = "SessionConfig.session.disable_prepacking=1\n"
        private const val RESERVED_SPACE = 100_000_000L // don't fill up the phone completely
    }
}
