// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/** Access to the imported speech model. Importing continues when the settings are left, but not when the process is killed. */
object SpeechModel {
    sealed interface ImportState {
        data object Idle : ImportState
        data class Running(val copied: Long, val total: Long) : ImportState
        data class Finished(val result: ImportResult) : ImportState
    }

    private val scope = CoroutineScope(Dispatchers.IO)
    private val _importState = MutableStateFlow<ImportState>(ImportState.Idle)
    val importState: StateFlow<ImportState> = _importState
    @Volatile private var cancelled = false

    /** sherpa-onnx is only included for arm64, and recording needs Android 8 */
    val isSupported get() = Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O

    // noBackupFilesDir is private to the app, and never part of a backup
    fun store(context: Context) = SpeechModelStore(File(context.noBackupFilesDir, "speech_model"))

    fun import(context: Context, uris: List<Uri>) {
        if (uris.isEmpty() || _importState.value is ImportState.Running) return
        cancelled = false
        _importState.value = ImportState.Running(0, 0)
        val appContext = context.applicationContext
        scope.launch {
            var lastUpdate = 0L
            val result = runCatching {
                store(appContext).import(uris.map { pickedFile(appContext, it) }, { cancelled }) { copied, total ->
                    if (copied - lastUpdate > 2_000_000) {
                        lastUpdate = copied
                        _importState.value = ImportState.Running(copied, total)
                    }
                }
            }.getOrElse { ImportResult.ReadError("") }
            _importState.value = ImportState.Finished(result)
        }
    }

    fun cancelImport() {
        cancelled = true
    }

    private fun pickedFile(context: Context, uri: Uri): PickedFile {
        var name = uri.lastPathSegment.orEmpty()
        var size = -1L
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                if (!it.moveToFirst()) return@use
                it.getString(0)?.let { displayName -> name = displayName }
                if (!it.isNull(1)) size = it.getLong(1)
            }
        }
        return PickedFile(name, size) { context.contentResolver.openInputStream(uri) }
    }
}
