// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Imports picked files in the background. Continues when the settings are left, but not when the process is killed. */
class ModelImporter {
    sealed interface State {
        data object Idle : State
        /** [total] is 0 if the progress is not known. */
        data class Running(val copied: Long, val total: Long) : State
        data class Finished(val result: ImportResult) : State
    }

    private val scope = CoroutineScope(Dispatchers.IO)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    @Volatile private var cancelled = false

    /** [import] gets the files, a function that tells if it was cancelled, and one for the copied and total number of bytes. */
    fun start(context: Context, uris: List<Uri>, import: (List<PickedFile>, () -> Boolean, (Long, Long) -> Unit) -> ImportResult) {
        if (uris.isEmpty() || _state.value is State.Running) return
        cancelled = false
        _state.value = State.Running(0, 0)
        val appContext = context.applicationContext
        scope.launch {
            var lastUpdate = 0L
            val result = runCatching {
                import(uris.map { pickedFile(appContext, it) }, { cancelled }) { copied, total ->
                    if (copied - lastUpdate > 2_000_000) {
                        lastUpdate = copied
                        _state.value = State.Running(copied, total)
                    }
                }
            }.getOrElse { ImportResult.ReadError("") }
            _state.value = State.Finished(result)
        }
    }

    fun cancel() {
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
