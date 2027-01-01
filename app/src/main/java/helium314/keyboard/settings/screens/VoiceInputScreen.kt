// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import helium314.keyboard.latin.R
import helium314.keyboard.latin.dictation.ImportResult
import helium314.keyboard.latin.dictation.ModelPackage
import helium314.keyboard.latin.dictation.SpeechModel
import helium314.keyboard.latin.permissions.PermissionsUtil
import helium314.keyboard.latin.utils.getActivity
import helium314.keyboard.settings.SearchSettingsScreen
import helium314.keyboard.settings.dialogs.ConfirmationDialog
import helium314.keyboard.settings.preferences.Preference

// temporary plain screen, will be replaced by the complete voice input settings
@Composable
fun VoiceInputScreen(onClickBack: () -> Unit) {
    SearchSettingsScreen(
        onClickBack = onClickBack,
        title = stringResource(R.string.voice_input_screen),
        settings = emptyList(),
    ) {
        Scaffold(contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)) { innerPadding ->
            Column(Modifier.verticalScroll(rememberScrollState()).then(Modifier.padding(innerPadding))) {
                if (!SpeechModel.isSupported)
                    Preference(stringResource(R.string.voice_input_unsupported), onClick = { })
                MicrophonePermissionPreference()
                SpeechModelPreferences()
            }
        }
    }
}

@Composable
private fun MicrophonePermissionPreference() {
    val ctx = LocalContext.current
    fun isGranted() = PermissionsUtil.checkAllPermissionsGranted(ctx, Manifest.permission.RECORD_AUDIO)
    var granted by remember { mutableStateOf(isGranted()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = isGranted() } // may be changed in system settings
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        val activity = ctx.getActivity()
        // Android doesn't ask again after the permission was denied twice
        if (!it && activity != null && !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO))
            activity.startActivity(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))
    }
    Preference(
        name = stringResource(R.string.voice_input_permission),
        description = stringResource(if (granted) R.string.voice_input_permission_granted else R.string.voice_input_permission_missing),
        onClick = { if (!granted) launcher.launch(Manifest.permission.RECORD_AUDIO) }
    )
}

@Composable
private fun SpeechModelPreferences() {
    val ctx = LocalContext.current
    val store = remember { SpeechModel.store(ctx) }
    val importState by SpeechModel.importState.collectAsState()
    var changes by remember { mutableIntStateOf(0) }
    LaunchedEffect(importState is SpeechModel.ImportState.Running) { changes++ }
    val installed = remember(changes) { store.installedPackage() }
    val missing = remember(changes) { store.missingFiles(ModelPackage.SPLIT_ENCODER) }
    val hasFiles = remember(changes) { store.hasAnyFile() }

    Preference(
        name = stringResource(R.string.voice_input_model),
        description = when (installed) {
            ModelPackage.SPLIT_ENCODER -> stringResource(R.string.voice_input_model_split)
            ModelPackage.SINGLE_ENCODER -> stringResource(R.string.voice_input_model_single)
            null -> stringResource(R.string.voice_input_model_missing, missing.filter { it.name != "ort.config" }.joinToString { it.name })
        },
        onClick = { }
    )

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val clip = result.data?.clipData
        val uris = if (clip != null) (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
            else listOfNotNull(result.data?.data)
        SpeechModel.import(ctx, uris)
    }
    val state = importState
    Preference(
        name = stringResource(R.string.voice_input_import),
        description = when (state) {
            SpeechModel.ImportState.Idle -> stringResource(R.string.voice_input_import_summary)
            is SpeechModel.ImportState.Running ->
                stringResource(R.string.voice_input_importing, if (state.total > 0) (state.copied * 100 / state.total).toInt() else 0)
            is SpeechModel.ImportState.Finished -> resultText(ctx, state.result)
        },
        onClick = {
            if (state is SpeechModel.ImportState.Running) SpeechModel.cancelImport()
            else picker.launch(
                Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*")
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            )
        }
    )

    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    if (hasFiles && state !is SpeechModel.ImportState.Running)
        Preference(name = stringResource(R.string.voice_input_delete), onClick = { confirmDelete = true })
    if (confirmDelete)
        ConfirmationDialog(
            onDismissRequest = { confirmDelete = false },
            content = { Text(stringResource(R.string.voice_input_delete_confirm)) },
            onConfirmed = {
                store.delete()
                changes++
            }
        )
}

private fun resultText(ctx: Context, result: ImportResult) = when (result) {
    ImportResult.Success -> ctx.getString(R.string.voice_input_import_done)
    ImportResult.Cancelled -> ctx.getString(R.string.voice_input_import_cancelled)
    is ImportResult.NotEnoughSpace -> ctx.getString(R.string.voice_input_import_space, Formatter.formatShortFileSize(ctx, result.missingBytes))
    is ImportResult.WrongFiles -> ctx.getString(R.string.voice_input_import_wrong, result.names.joinToString())
    is ImportResult.ReadError -> ctx.getString(R.string.voice_input_import_error, result.name)
}
