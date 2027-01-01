// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import android.content.Context
import android.net.Uri
import android.os.Build
import helium314.keyboard.latin.dictation.cleanup.CleanupModelStore
import java.io.File

/** Access to the imported models. noBackupFilesDir is private to the app, and never part of a backup. */
object SpeechModel {
    val importer = ModelImporter()

    /** sherpa-onnx is only included for arm64, and recording needs Android 8 */
    val isSupported get() = Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O

    fun store(context: Context) = SpeechModelStore(File(context.noBackupFilesDir, "speech_model"))

    fun import(context: Context, uris: List<Uri>) = importer.start(context, uris) { files, isCancelled, onProgress ->
        store(context.applicationContext).import(files, isCancelled, onProgress)
    }
}

/** The optional model that cleans up finished phrases. */
object CleanupModelFile {
    val importer = ModelImporter()

    fun store(context: Context) = CleanupModelStore(File(context.noBackupFilesDir, "cleanup_model"))

    fun import(context: Context, uri: Uri) = importer.start(context, listOf(uri)) { files, isCancelled, _ ->
        store(context.applicationContext).import(files.single(), isCancelled)
    }
}
