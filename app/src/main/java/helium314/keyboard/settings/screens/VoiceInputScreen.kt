// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.ActivityCompat
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.TextField
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import helium314.keyboard.latin.dictation.DictationOption
import helium314.keyboard.latin.dictation.OPTION_NEVER
import helium314.keyboard.latin.dictation.text.TextRules
import helium314.keyboard.latin.dictation.text.VocabularyCsv
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.NextScreenIcon
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.settings.SettingsActivity
import helium314.keyboard.settings.SettingsDestination
import helium314.keyboard.settings.dialogs.ListPickerDialog
import helium314.keyboard.settings.preferences.PreferenceCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import helium314.keyboard.latin.R
import helium314.keyboard.latin.dictation.CleanupModelFile
import helium314.keyboard.latin.dictation.DictationSettings
import helium314.keyboard.latin.dictation.DictationShared
import helium314.keyboard.latin.dictation.DictationStats
import helium314.keyboard.latin.dictation.ImportResult
import helium314.keyboard.latin.dictation.ModelImporter
import helium314.keyboard.latin.dictation.ModelPackage
import helium314.keyboard.latin.dictation.SpeechModel
import helium314.keyboard.latin.dictation.ai.AiPrompt
import helium314.keyboard.latin.permissions.PermissionsUtil
import helium314.keyboard.latin.utils.getActivity
import helium314.keyboard.settings.SearchSettingsScreen
import helium314.keyboard.settings.dialogs.ConfirmationDialog
import helium314.keyboard.settings.dialogs.TextInputDialog
import helium314.keyboard.settings.preferences.Preference
import helium314.keyboard.settings.preferences.SwitchPreference

@Composable
fun VoiceInputScreen(onClickBack: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = ctx.prefs()
    val b = (ctx.getActivity() as? SettingsActivity)?.prefChanged?.collectAsState()
    if ((b?.value ?: 0) < 0)
        Log.v("irrelevant", "stupid way to trigger recomposition on preference change")
    var showAdvanced by rememberSaveable { mutableStateOf(false) }
    SearchSettingsScreen(
        onClickBack = onClickBack,
        title = stringResource(R.string.voice_input_screen),
        settings = emptyList(),
    ) {
        Scaffold(contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)) { innerPadding ->
            Column(Modifier.verticalScroll(rememberScrollState()).then(Modifier.padding(innerPadding))) {
                PreferenceCategory(stringResource(R.string.dictation_category_setup))
                if (!SpeechModel.isSupported)
                    Preference(stringResource(R.string.voice_input_unsupported), onClick = { })
                MicrophonePermissionPreference()
                SpeechModelPreferences()

                PreferenceCategory(stringResource(R.string.dictation_category_text))
                TextRulePreferences()

                PreferenceCategory(stringResource(R.string.dictation_category_cleanup))
                CleanupPreferences()

                PreferenceCategory(stringResource(R.string.dictation_category_ai))
                AiPromptPreference()

                PreferenceCategory(stringResource(R.string.dictation_category_timing))
                DictationOption.basic.forEach { OptionPreference(it) }

                PreferenceCategory(stringResource(R.string.dictation_category_model))
                Preference(
                    name = stringResource(R.string.dictation_unload_now),
                    description = stringResource(R.string.dictation_unload_now_summary),
                    onClick = { DictationShared.unloadModel() }
                )
                MeasurementPreferences()

                PreferenceCategory(stringResource(R.string.dictation_category_advanced))
                if (showAdvanced) {
                    DictationOption.advanced.forEach { OptionPreference(it) }
                    SwitchPreference(
                        name = stringResource(R.string.voice_input_faster),
                        description = stringResource(R.string.voice_input_faster_summary),
                        key = DictationSettings.PREF_FASTER,
                        default = false,
                    )
                } else {
                    Preference(stringResource(R.string.dictation_advanced_show), onClick = { showAdvanced = true })
                }
                Preference(
                    name = stringResource(R.string.dictation_reset_options),
                    description = stringResource(R.string.dictation_reset_options_summary),
                    onClick = {
                        DictationOption.entries.forEach { it.write(prefs, it.recommended) }
                        prefs.edit { remove(DictationSettings.PREF_FASTER) }
                    }
                )
            }
        }
    }
}

@Composable
private fun TextRulePreferences() {
    val ctx = LocalContext.current
    val default = remember { TextRules() }
    Preference(
        name = stringResource(R.string.dictation_replacements),
        description = stringResource(R.string.dictation_replacements_summary),
        onClick = { SettingsDestination.navigateTo(SettingsDestination.WordReplacements) }
    ) { NextScreenIcon() }
    SwitchPreference(stringResource(R.string.dictation_replacements_use), key = DictationSettings.PREF_REPLACE_WORDS, default = default.replaceWords)
    Preference(
        name = stringResource(R.string.dictation_vocabulary),
        description = stringResource(R.string.dictation_vocabulary_summary),
        onClick = { SettingsDestination.navigateTo(SettingsDestination.Vocabulary) }
    ) { NextScreenIcon() }
    VocabularyImportPreference()
    SwitchPreference(stringResource(R.string.dictation_vocabulary_use), key = DictationSettings.PREF_USE_VOCABULARY, default = default.useVocabulary)
    SwitchPreference(stringResource(R.string.dictation_fix_capitals), key = DictationSettings.PREF_FIX_CAPITALS,
        default = default.fixCapitals, description = stringResource(R.string.dictation_fix_capitals_summary))
    SwitchPreference(stringResource(R.string.dictation_remove_fillers), key = DictationSettings.PREF_REMOVE_FILLERS,
        default = default.removeFillers, description = stringResource(R.string.dictation_remove_fillers_summary))
    SwitchPreference(stringResource(R.string.dictation_spoken_formatting), key = DictationSettings.PREF_SPOKEN_FORMATTING,
        default = default.spokenFormatting, description = stringResource(R.string.dictation_spoken_formatting_summary))

    // not rememberSaveable, because the system would store the text
    var text by remember { mutableStateOf("") }
    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
        TextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.dictation_try_it)) },
            placeholder = { Text(stringResource(R.string.dictation_try_it_hint)) },
        )
        if (text.isNotEmpty())
            Text(
                stringResource(R.string.dictation_try_it_result, DictationSettings.textRules(ctx).apply(text)),
                Modifier.padding(top = 8.dp)
            )
    }
}

@Composable
private fun AiPromptPreference() {
    val ctx = LocalContext.current
    var prompt by remember { mutableStateOf(DictationSettings.aiPrompt(ctx)) }
    var showDialog by rememberSaveable { mutableStateOf(false) }
    fun save(new: String?) {
        DictationSettings.saveAiPrompt(ctx, new)
        prompt = DictationSettings.aiPrompt(ctx)
    }
    Preference(
        name = stringResource(R.string.ai_prompt),
        description = stringResource(if (prompt == AiPrompt.DEFAULT) R.string.ai_prompt_default else R.string.ai_prompt_changed),
        onClick = { showDialog = true }
    )
    if (showDialog)
        TextInputDialog(
            onDismissRequest = { showDialog = false },
            onConfirmed = { save(it) },
            initialText = prompt,
            singleLine = false,
            title = { Text(stringResource(R.string.ai_prompt)) },
            description = { Text(stringResource(R.string.ai_prompt_explanation)) },
            neutralButtonText = if (prompt == AiPrompt.DEFAULT) null else stringResource(R.string.button_default),
            onNeutral = { save(null) },
            checkTextValid = { it.isNotBlank() && it.length <= DictationSettings.MAX_AI_PROMPT_LENGTH },
        )
}

/** The cleanup model is optional, dictation works without it. */
@Composable
private fun CleanupPreferences() {
    val ctx = LocalContext.current
    val store = remember { CleanupModelFile.store(ctx) }
    val state by CleanupModelFile.importer.state.collectAsState()
    var changes by remember { mutableIntStateOf(0) }
    LaunchedEffect(state is ModelImporter.State.Running) { changes++ }
    val isInstalled = remember(changes) { store.isInstalled }

    if (isInstalled)
        SwitchPreference(
            name = stringResource(R.string.dictation_clean_up),
            description = stringResource(R.string.dictation_clean_up_summary),
            key = DictationSettings.PREF_CLEAN_UP,
            default = true,
        ) { if (!it) DictationShared.unloadModel() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) CleanupModelFile.import(ctx, uri)
    }
    val importState = state
    if (!isInstalled || importState is ModelImporter.State.Running)
        Preference(
            name = stringResource(R.string.dictation_cleanup_import),
            description = when (importState) {
                is ModelImporter.State.Running -> stringResource(R.string.dictation_cleanup_importing)
                is ModelImporter.State.Finished if importState.result != ImportResult.Success -> resultText(ctx, importState.result)
                else -> stringResource(R.string.dictation_cleanup_import_summary)
            },
            onClick = { if (importState is ModelImporter.State.Running) CleanupModelFile.importer.cancel() else picker.launch(arrayOf("*/*")) }
        )
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    if (isInstalled && importState !is ModelImporter.State.Running)
        Preference(name = stringResource(R.string.dictation_cleanup_delete), onClick = { confirmDelete = true })
    if (confirmDelete)
        ConfirmationDialog(
            onDismissRequest = { confirmDelete = false },
            content = { Text(stringResource(R.string.dictation_cleanup_delete_confirm)) },
            onConfirmed = {
                DictationShared.unloadModel()
                store.delete()
                changes++
            }
        )
}

@Composable
private fun VocabularyImportPreference() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<VocabularyCsv.Result?>(null) }
    var failed by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            // the message could contain something of the file, so the error is not logged
            result = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openInputStream(uri)?.use { VocabularyCsv.import(DictationSettings.vocabulary(ctx), it) } }.getOrNull()
            }
            failed = result == null
            (result as? VocabularyCsv.Result.Merged)?.let { DictationSettings.saveVocabulary(ctx, it.list) }
        }
    }
    val current = result
    Preference(
        name = stringResource(R.string.dictation_vocabulary_import),
        description = when {
            failed -> stringResource(R.string.dictation_vocabulary_import_error)
            current is VocabularyCsv.Result.Merged ->
                stringResource(R.string.dictation_vocabulary_import_done, current.added, current.updated, current.skipped)
            current is VocabularyCsv.Result.Failed -> stringResource(when (current.problem) {
                VocabularyCsv.Problem.TOO_LARGE -> R.string.dictation_vocabulary_import_large
                VocabularyCsv.Problem.NOT_TEXT, VocabularyCsv.Problem.UNCLOSED_QUOTE -> R.string.dictation_vocabulary_import_damaged
                VocabularyCsv.Problem.EMPTY -> R.string.dictation_vocabulary_import_empty
            })
            else -> stringResource(R.string.dictation_vocabulary_import_summary)
        },
        onClick = { picker.launch(arrayOf("*/*")) } // file managers don't agree on the type of CSV files
    )
}

@Composable
private fun OptionPreference(option: DictationOption) {
    val ctx = LocalContext.current
    val prefs = ctx.prefs()
    val value = option.read(prefs)
    var showDialog by rememberSaveable { mutableStateOf(false) }
    Preference(
        name = stringResource(option.title),
        description = option.valueText(ctx, value),
        onClick = { showDialog = true }
    )
    if (showDialog)
        ListPickerDialog(
            onDismissRequest = { showDialog = false },
            items = option.values,
            onItemSelected = { option.write(prefs, it) },
            title = { Text(stringResource(option.title)) },
            selectedItem = value,
            getItemName = { option.valueText(ctx, it) },
            description = stringResource(option.explanation),
            onDefault = if (value == option.recommended) null else ({ option.write(prefs, option.recommended) }),
        )
}

private fun DictationOption.valueText(ctx: Context, value: Int): String {
    fun seconds(number: Double) = ctx.getString(R.string.dictation_duration_seconds, NumberFormat.getInstance().format(number))
    val text = when {
        value == OPTION_NEVER && this == DictationOption.KEEP_MODEL -> ctx.getString(R.string.dictation_until_memory_needed)
        value == OPTION_NEVER -> ctx.getString(R.string.dictation_only_when_closing)
        value == 0 && this == DictationOption.KEEP_MODEL -> ctx.getString(R.string.dictation_immediately)
        unit == DictationOption.Unit.SECONDS && value >= 60 -> ctx.getString(R.string.dictation_duration_minutes, (value / 60).toString())
        unit == DictationOption.Unit.SECONDS -> seconds(value.toDouble())
        unit == DictationOption.Unit.MILLISECONDS -> seconds(value / 1000.0)
        unit == DictationOption.Unit.PERCENT -> "$value %"
        else -> value.toString()
    }
    return if (value == recommended) ctx.getString(R.string.dictation_recommended, text) else text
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
        name = setupStep(stringResource(R.string.voice_input_permission), granted),
        description = stringResource(if (granted) R.string.voice_input_permission_granted else R.string.voice_input_permission_missing),
        onClick = { if (!granted) launcher.launch(Manifest.permission.RECORD_AUDIO) }
    )
}

@Composable
private fun setupStep(name: String, done: Boolean) =
    stringResource(if (done) R.string.dictation_setup_done else R.string.dictation_setup_todo, name)

@Composable
private fun SpeechModelPreferences() {
    val ctx = LocalContext.current
    val store = remember { SpeechModel.store(ctx) }
    val importState by SpeechModel.importer.state.collectAsState()
    var changes by remember { mutableIntStateOf(0) }
    LaunchedEffect(importState is ModelImporter.State.Running) {
        changes++
        if (importState is ModelImporter.State.Finished) DictationShared.unloadModel() // there may be a better one now
    }
    val installed = remember(changes) { store.installedPackage() }
    val missing = remember(changes) { store.missingFiles(ModelPackage.SPLIT_ENCODER) }
    val hasFiles = remember(changes) { store.hasAnyFile() }

    Preference(
        name = setupStep(stringResource(R.string.voice_input_model), installed != null),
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
            ModelImporter.State.Idle -> stringResource(R.string.voice_input_import_summary)
            is ModelImporter.State.Running ->
                stringResource(R.string.voice_input_importing, if (state.total > 0) (state.copied * 100 / state.total).toInt() else 0)
            is ModelImporter.State.Finished -> resultText(ctx, state.result)
        },
        onClick = {
            if (state is ModelImporter.State.Running) SpeechModel.importer.cancel()
            else picker.launch(
                Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*")
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            )
        }
    )

    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    if (hasFiles && state !is ModelImporter.State.Running)
        Preference(name = stringResource(R.string.voice_input_delete), onClick = { confirmDelete = true })
    if (confirmDelete)
        ConfirmationDialog(
            onDismissRequest = { confirmDelete = false },
            content = { Text(stringResource(R.string.voice_input_delete_confirm)) },
            onConfirmed = {
                DictationShared.unloadModel()
                store.delete()
                changes++
            }
        )
}

@Composable
private fun MeasurementPreferences() {
    val ctx = LocalContext.current
    var changes by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { changes++ }
    val text = remember(changes) { measurements() }
    Preference(
        name = stringResource(R.string.voice_input_measurements),
        description = stringResource(R.string.voice_input_measurements_summary) + "\n\n" + text,
        onClick = {
            ctx.getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(ClipData.newPlainText(ctx.getString(R.string.voice_input_measurements), text))
        }
    )
    Preference(
        name = stringResource(R.string.voice_input_measurements_clear),
        onClick = {
            DictationShared.stats(false).clear()
            DictationShared.stats(true).clear()
            changes++
        }
    )
}

// not translated, it's meant to be sent to the developer
private fun measurements(): String {
    val chip = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE
    return "Phone: ${Build.MODEL}, chip: $chip, Android ${Build.VERSION.RELEASE}" + listOf(false, true).joinToString("") { faster ->
        val stats = DictationShared.stats(faster)
        fun DictationStats.Times?.text() = if (this == null) "-" else "$averageMs ms average, $longestMs ms longest, $count times"
        """

            |Faster, uses more memory: ${if (faster) "on" else "off"}
            |Load time: ${stats.loadMs?.let { "$it ms" } ?: "-"}
            |Update, up to 3 s of speech: ${stats.shortPhrases.text()}
            |Update, 6 s or more: ${stats.longPhrases.text()}
            |Skipped updates: ${stats.skippedUpdates}
            |Cleanup load time: ${stats.cleanupLoadMs?.let { "$it ms" } ?: "-"}
            |Cleanup: ${stats.cleanups.text()}, not cleaned ${stats.failedCleanups} times
            |Peak memory: ${stats.peakMemoryMb} MB, not reclaimable: ${stats.peakUnreclaimableMb} MB
        """.trimMargin().trim().let { "\n\n$it" }
    }
}

private fun resultText(ctx: Context, result: ImportResult) = when (result) {
    ImportResult.Success -> ctx.getString(R.string.voice_input_import_done)
    ImportResult.Cancelled -> ctx.getString(R.string.voice_input_import_cancelled)
    is ImportResult.NotEnoughSpace -> ctx.getString(R.string.voice_input_import_space, Formatter.formatShortFileSize(ctx, result.missingBytes))
    is ImportResult.WrongFiles -> ctx.getString(R.string.voice_input_import_wrong, result.names.joinToString())
    is ImportResult.ReadError -> ctx.getString(R.string.voice_input_import_error, result.name)
}
