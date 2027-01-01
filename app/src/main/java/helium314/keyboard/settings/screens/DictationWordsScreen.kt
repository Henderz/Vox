// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import helium314.keyboard.latin.R
import helium314.keyboard.latin.dictation.DictationSettings
import helium314.keyboard.latin.dictation.text.SoundsLike
import helium314.keyboard.latin.dictation.text.VocabularySpelling
import helium314.keyboard.latin.dictation.text.VocabularyTerm
import helium314.keyboard.latin.dictation.text.WordReplacement
import helium314.keyboard.latin.dictation.text.WordReplacements
import helium314.keyboard.latin.dictation.text.WordsText
import helium314.keyboard.settings.SearchScreen
import helium314.keyboard.settings.dialogs.ThreeButtonAlertDialog

@Composable
fun WordReplacementsScreen(onClickBack: () -> Unit) {
    val ctx = LocalContext.current
    var list by remember { mutableStateOf(DictationSettings.replacements(ctx)) }
    fun save(new: List<WordReplacement>) {
        list = new
        DictationSettings.saveReplacements(ctx, new)
    }
    WordsScreen(
        onClickBack = onClickBack,
        title = R.string.dictation_replacements,
        words = list.map { it.heard to it.write },
        secondField = R.string.dictation_replacements_write,
        firstField = R.string.dictation_replacements_heard,
        problem = { heard, write, index ->
            when (WordReplacements.problem(WordReplacements.cleaned(heard, write), list, index)) {
                WordReplacements.Problem.NO_LETTERS -> R.string.dictation_word_no_letters
                WordReplacements.Problem.HIDDEN_CHARACTERS -> R.string.dictation_word_hidden
                WordReplacements.Problem.TOO_LONG -> R.string.dictation_word_long
                WordReplacements.Problem.TOO_MANY_WORDS -> R.string.dictation_word_many
                WordReplacements.Problem.BLANK -> R.string.dictation_word_blank
                WordReplacements.Problem.DUPLICATE -> R.string.dictation_word_duplicate
                WordReplacements.Problem.FULL -> R.string.dictation_word_full
                null -> null
            }
        },
        onSave = { heard, write, index -> save(list.with(index, WordReplacements.cleaned(heard, write))) },
        onDelete = { save(list.filterIndexed { i, _ -> i != it }) }
    )
}

@Composable
fun VocabularyScreen(onClickBack: () -> Unit) {
    val ctx = LocalContext.current
    var list by remember { mutableStateOf(DictationSettings.vocabulary(ctx)) }
    fun save(new: List<VocabularyTerm>) {
        list = new
        DictationSettings.saveVocabulary(ctx, new)
    }
    WordsScreen(
        onClickBack = onClickBack,
        title = R.string.dictation_vocabulary,
        words = list.map { it.term to it.soundsLike.joinToString(", ") },
        firstField = R.string.dictation_vocabulary_term,
        secondField = R.string.dictation_vocabulary_sounds_like,
        problem = { term, soundsLike, index ->
            when (VocabularySpelling.problem(WordsText.line(term), list.map { it.term }, index)) {
                VocabularySpelling.Problem.HIDDEN_CHARACTERS -> R.string.dictation_word_hidden
                VocabularySpelling.Problem.TOO_SHORT -> R.string.dictation_word_short
                VocabularySpelling.Problem.TOO_LONG -> R.string.dictation_word_long
                VocabularySpelling.Problem.DUPLICATE -> R.string.dictation_word_duplicate
                VocabularySpelling.Problem.FULL -> R.string.dictation_word_full
                null -> when (SoundsLike.problem(SoundsLike.parse(soundsLike))) {
                    SoundsLike.Problem.HIDDEN_CHARACTERS -> R.string.dictation_word_hidden
                    SoundsLike.Problem.TOO_SHORT -> R.string.dictation_sounds_like_short
                    SoundsLike.Problem.TOO_LONG -> R.string.dictation_sounds_like_long
                    SoundsLike.Problem.FULL -> R.string.dictation_sounds_like_many
                    null -> null
                }
            }
        },
        onSave = { term, soundsLike, index -> save(list.with(index, VocabularyTerm(WordsText.line(term), SoundsLike.parse(soundsLike)))) },
        onDelete = { save(list.filterIndexed { i, _ -> i != it }) }
    )
}

/** Replaces the entry at [index], or adds it if that's [NEW]. */
private fun <T> List<T>.with(index: Int, entry: T) =
    if (index == NEW) this + entry else mapIndexed { i, old -> if (i == index) entry else old }

private const val NEW = -1

@Composable
private fun WordsScreen(
    onClickBack: () -> Unit,
    @StringRes title: Int,
    words: List<Pair<String, String>>,
    @StringRes firstField: Int,
    @StringRes secondField: Int,
    problem: (String, String, Int) -> Int?,
    onSave: (String, String, Int) -> Unit,
    onDelete: (Int) -> Unit,
) {
    var editing: Int? by remember { mutableStateOf(null) }
    SearchScreen(
        onClickBack = onClickBack,
        title = {
            Column {
                Text(stringResource(title))
                Text(
                    stringResource(R.string.dictation_entries_count, words.size),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        filteredItems = { term ->
            words.withIndex().filter { (_, word) -> word.first.contains(term, true) || word.second.contains(term, true) }
                .sortedBy { it.value.first.lowercase() }
        },
        itemContent = { (index, word) ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { editing = index }
                    .heightIn(min = 44.dp)
                    .padding(vertical = 6.dp, horizontal = 16.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(word.first, style = MaterialTheme.typography.bodyLarge)
                    if (word.second.isNotEmpty())
                        Text(word.second, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(painterResource(R.drawable.ic_edit), null)
            }
        }
    )
    ExtendedFloatingActionButton(
        onClick = { editing = NEW },
        text = { Text(stringResource(R.string.add)) },
        icon = { Icon(painterResource(R.drawable.ic_plus), null) },
        modifier = Modifier.wrapContentSize(Alignment.BottomEnd).padding(all = 12.dp).then(Modifier.safeDrawingPadding())
    )
    val index = editing ?: return
    val old = words.getOrNull(index) ?: ("" to "")
    var first by remember(index) { mutableStateOf(old.first) }
    var second by remember(index) { mutableStateOf(old.second) }
    val error = problem(first, second, index)
    val focusRequester = remember { FocusRequester() }
    ThreeButtonAlertDialog(
        onDismissRequest = { editing = null },
        onConfirmed = { onSave(first, second, index) },
        checkOk = { error == null },
        confirmButtonText = stringResource(R.string.save),
        neutralButtonText = if (index == NEW) null else stringResource(R.string.delete),
        onNeutral = {
            editing = null
            onDelete(index)
        },
        title = { Text(stringResource(title)) },
        content = {
            LaunchedEffect(index) { if (index == NEW) focusRequester.requestFocus() }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextField(
                    value = first,
                    onValueChange = { first = it },
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                    singleLine = true,
                    label = { Text(stringResource(firstField)) },
                )
                TextField(
                    value = second,
                    onValueChange = { second = it },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 5,
                    label = { Text(stringResource(secondField)) },
                )
                // an empty new entry needs no error
                if (error != null && first.isNotEmpty())
                    Text(stringResource(error), color = MaterialTheme.colorScheme.error)
            }
        }
    )
}
