package org.futo.inputmethod.latin.uix.settings.pages.boyboard

/**
 * Boyboard's editors for the `:textproc` replacement dictionary and snippets —
 * the screens upstream Marmalade ships (CleanupLists/DictionaryScreen/
 * SnippetsScreen, v1.2.3, MIT) re-rendered on Boyboard rows and bound directly
 * to [org.futo.voiceinput.shared.BoyboardSpeech].textProcSettings (no
 * ViewModel: settings live in the IME process and the config Flow is the
 * state).
 *
 * Each editor is registered as its own [org.futo.inputmethod.latin.uix.settings.UserSettingsMenu]
 * (SettingsNavigator), like [BoyboardCleanupMenu]: the menu supplies the title
 * bar, back arrow and ScrollableList; the composable below renders list rows
 * and dialogs only.
 *
 * The list rules (one entry per key, merge on import, why-duplicate semantics)
 * live in [CleanupLists], ported verbatim so textproc treats exactly the same
 * entries as duplicates that these editors do.
 */

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.marmalade.stt.textproc.Replacement
import app.marmalade.stt.textproc.Snippet
import app.marmalade.stt.textproc.TextProcConfig
import kotlinx.coroutines.launch
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.USE_SYSTEM_VOICE_INPUT
import org.futo.inputmethod.latin.uix.settings.Tip
import org.futo.inputmethod.latin.uix.settings.UserSetting
import org.futo.inputmethod.latin.uix.settings.UserSettingsMenu
import org.futo.inputmethod.latin.uix.settings.useDataStoreValue
import org.futo.inputmethod.latin.uix.settings.userSettingDecorationOnly
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardRow
import org.futo.inputmethod.latin.uix.theme.Typography
import org.futo.voiceinput.shared.BoyboardSpeech

/** Add-new sentinel for the dialog state (a row index otherwise), rotation-safe via rememberSaveable. */
private const val DIALOG_ADD = -1

// --------------------------------------------------------------------- shared

/**
 * Reads the `:textproc` config through [BoyboardSpeech] and renders [content]
 * with it; a loading tip while settings have not loaded yet (null config means
 * "not yet read", so the list never flashes empty).
 */
private fun WithCleanupConfigIfLoaded(content: @Composable (TextProcConfig) -> Unit): UserSetting =
    userSettingDecorationOnly {
        if (!BoyboardSpeech.isInitialized()) {
            Tip(stringResource(R.string.typing_history_loading))
            return@userSettingDecorationOnly
        }
        val configState by BoyboardSpeech.textProcSettings.config.collectAsState(initial = null)
        val config = configState
        if (config == null) {
            Tip(stringResource(R.string.typing_history_loading))
        } else {
            content(config)
        }
    }

@Composable
private fun SaveButton(enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled) {
        Text(stringResource(R.string.cleanup_save))
    }
}

@Composable
private fun CancelButton(onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(stringResource(R.string.voice_input_settings_cancel)) }
}

@Composable
private fun DeleteButton(onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(stringResource(R.string.user_dict_settings_delete)) }
}

// ------------------------------------------------------- replacement dictionary

/**
 * Settings → Voice input → Text cleanup → Replacement dictionary. Lists the
 * stored `wrong -> right` rules; add/tap to edit (delete from the dialog);
 * import/export as `wrong -> right` text lines via the clipboard.
 */
val BoyboardReplacementDictionaryMenu = UserSettingsMenu(
    title = R.string.cleanup_dictionary,
    navPath = "boyboardCleanupDictionary",
    registerNavPath = true,
    visibilityCheck = { useDataStoreValue(USE_SYSTEM_VOICE_INPUT) == false },
    settings = listOf(
        WithCleanupConfigIfLoaded { config ->
            BoyboardReplacementDictionaryContent(config)
        },
    ),
)

@Composable
private fun BoyboardReplacementDictionaryContent(config: TextProcConfig) {
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    // DIALOG_ADD, a row index, or null (closed). Survives rotation.
    var dialog by rememberSaveable { mutableStateOf<Int?>(null) }
    var importing by rememberSaveable { mutableStateOf(false) }
    val rules = config.replacements

    Tip(stringResource(R.string.cleanup_dictionary_help))
    Row(
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TextButton(onClick = { dialog = DIALOG_ADD }) {
            Text(stringResource(R.string.cleanup_dictionary_add))
        }
        TextButton(onClick = { importing = true }) {
            Text(stringResource(R.string.cleanup_import))
        }
        TextButton(
            onClick = { clipboard.setText(AnnotatedString(Replacement.formatList(rules))) },
            enabled = rules.isNotEmpty(),
        ) { Text(stringResource(R.string.cleanup_export)) }
    }
    HorizontalDivider()
    if (rules.isEmpty()) {
        Tip(stringResource(R.string.cleanup_dictionary_empty))
    } else {
        // Not keyed by left side: an older stored list may repeat one,
        // and duplicate keys would crash the list.
        rules.forEachIndexed { index, rule ->
            BoyboardRow(
                title = rule.from,
                subtitle = rule.to.ifEmpty { stringResource(R.string.cleanup_dictionary_deleted) },
                onClick = { dialog = index },
            )
        }
    }

    val editIndex = dialog?.takeIf { it != DIALOG_ADD }
    // A stale index (the list changed under the dialog) just closes it.
    val original = editIndex?.let { rules.getOrNull(it) }
    if (dialog != null && (dialog == DIALOG_ADD || original != null)) {
        RuleDialog(
            original = original,
            rules = rules,
            editIndex = editIndex,
            onSave = { rule ->
                scope.launch {
                    BoyboardSpeech.textProcSettings.setReplacements(
                        CleanupLists.upsertReplacement(rules, editIndex, rule),
                    )
                }
                dialog = null
            },
            onDelete = original?.let {
                {
                    scope.launch {
                        BoyboardSpeech.textProcSettings.setReplacements(
                            CleanupLists.deleteAt(rules, editIndex!!),
                        )
                    }
                    dialog = null
                }
            },
            onDismiss = { dialog = null },
        )
    }
    if (importing) {
        ImportDialog(
            onImport = { imported ->
                scope.launch {
                    BoyboardSpeech.textProcSettings.setReplacements(
                        CleanupLists.mergeImported(rules, imported),
                    )
                }
                importing = false
            },
            onDismiss = { importing = false },
        )
    }
}

/**
 * Add ([original] null) or edit one rule. The left side must not break the
 * `wrong -> right` text format; the right side may be empty (deletes the
 * phrase). If the left side matches another rule's, a hint says saving
 * replaces it.
 */
@Composable
private fun RuleDialog(
    original: Replacement?,
    rules: List<Replacement>,
    editIndex: Int?,
    onSave: (Replacement) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var from by rememberSaveable { mutableStateOf(original?.from.orEmpty()) }
    var to by rememberSaveable { mutableStateOf(original?.to.orEmpty()) }
    val problem = CleanupLists.leftSideProblem(from)
    val replaces = remember(from, rules, editIndex) {
        CleanupLists.indexOfKey(rules, CleanupLists.cleanupKey(from), editIndex) { it.from }
            ?.let { rules[it].from }
    }
    val save = { if (problem == null) onSave(Replacement(from, to)) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val breaksExportText = stringResource(R.string.cleanup_dictionary_from_breaks_export)
    val hint = when {
        problem == CleanupLists.LeftSideProblem.BREAKS_EXPORT -> breaksExportText
        replaces != null -> stringResource(R.string.cleanup_dictionary_replaces, replaces)
        else -> null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(
                    if (original == null) R.string.cleanup_dictionary_add
                    else R.string.cleanup_dictionary_edit,
                ),
                modifier = Modifier.semantics { heading() },
            )
        },
        text = {
            androidx.compose.foundation.layout.Column {
                OutlinedTextField(
                    value = from,
                    onValueChange = { from = it },
                    label = { Text(stringResource(R.string.cleanup_dictionary_from)) },
                    singleLine = true,
                    isError = problem == CleanupLists.LeftSideProblem.BREAKS_EXPORT,
                    supportingText = if (hint != null) {
                        { Text(hint) }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = to,
                    onValueChange = { to = it },
                    label = { Text(stringResource(R.string.cleanup_dictionary_to)) },
                    singleLine = true,
                    supportingText = { Text(stringResource(R.string.cleanup_dictionary_to_hint)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { SaveButton(enabled = problem == null) { save() } },
        dismissButton = {
            Row {
                onDelete?.let { DeleteButton(it) }
                CancelButton(onDismiss)
            }
        },
    )
}

/** Paste `wrong -> right` lines; the preview shows what would be imported. */
@Composable
private fun ImportDialog(onImport: (List<Replacement>) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val preview = remember(text) { CleanupLists.previewImport(text) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.cleanup_import_title), modifier = Modifier.semantics { heading() }) },
        text = {
            androidx.compose.foundation.layout.Column {
                Text(stringResource(R.string.cleanup_import_help), style = Typography.Body.Medium)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(stringResource(R.string.cleanup_import_field)) },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                val found = preview.rules.size
                Text(
                    text = if (found == 0) {
                        stringResource(R.string.cleanup_import_none)
                    } else {
                        stringResource(R.string.cleanup_import_found, found)
                    },
                    style = Typography.Body.Medium,
                )
                if (preview.skippedLines > 0) {
                    Text(
                        text = stringResource(R.string.cleanup_import_skipped, preview.skippedLines),
                        style = Typography.SmallMl,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            SaveButton(enabled = preview.rules.isNotEmpty()) { onImport(preview.rules) }
        },
        dismissButton = { CancelButton(onDismiss) },
    )
}

// ------------------------------------------------------------------- snippets

/**
 * Settings → Voice input → Text cleanup → Snippets: trigger phrases that
 * insert saved text verbatim. Same shape as the replacement dictionary,
 * without import/export (as upstream).
 */
val BoyboardSnippetsMenu = UserSettingsMenu(
    title = R.string.cleanup_snippets,
    navPath = "boyboardCleanupSnippets",
    registerNavPath = true,
    visibilityCheck = { useDataStoreValue(USE_SYSTEM_VOICE_INPUT) == false },
    settings = listOf(
        WithCleanupConfigIfLoaded { config ->
            BoyboardSnippetsContent(config)
        },
    ),
)

@Composable
private fun BoyboardSnippetsContent(config: TextProcConfig) {
    val scope = rememberCoroutineScope()
    var dialog by rememberSaveable { mutableStateOf<Int?>(null) }
    val snippets = config.snippets

    Tip(stringResource(R.string.cleanup_snippets_help))
    Row(
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TextButton(onClick = { dialog = DIALOG_ADD }) {
            Text(stringResource(R.string.cleanup_snippets_add))
        }
    }
    HorizontalDivider()
    if (snippets.isEmpty()) {
        Tip(stringResource(R.string.cleanup_snippets_empty))
    } else {
        snippets.forEachIndexed { index, snippet ->
            BoyboardRow(
                title = snippet.trigger,
                subtitle = snippet.text,
                onClick = { dialog = index },
            )
        }
    }

    val editIndex = dialog?.takeIf { it != DIALOG_ADD }
    val original = editIndex?.let { snippets.getOrNull(it) }
    if (dialog != null && (dialog == DIALOG_ADD || original != null)) {
        SnippetDialog(
            original = original,
            snippets = snippets,
            editIndex = editIndex,
            onSave = { snippet ->
                scope.launch {
                    BoyboardSpeech.textProcSettings.setSnippets(
                        CleanupLists.upsertSnippet(snippets, editIndex, snippet),
                    )
                }
                dialog = null
            },
            onDelete = original?.let {
                {
                    scope.launch {
                        BoyboardSpeech.textProcSettings.setSnippets(
                            CleanupLists.deleteAt(snippets, editIndex!!),
                        )
                    }
                    dialog = null
                }
            },
            onDismiss = { dialog = null },
        )
    }
}

/**
 * Add ([original] null) or edit one snippet. The trigger is one line and must
 * be non-blank; the text is multi-line and saved exactly as typed. If the
 * trigger matches another snippet's, a hint says saving replaces it.
 */
@Composable
private fun SnippetDialog(
    original: Snippet?,
    snippets: List<Snippet>,
    editIndex: Int?,
    onSave: (Snippet) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var trigger by rememberSaveable { mutableStateOf(original?.trigger.orEmpty()) }
    var text by rememberSaveable { mutableStateOf(original?.text.orEmpty()) }
    val replaces = remember(trigger, snippets, editIndex) {
        CleanupLists.indexOfKey(snippets, CleanupLists.cleanupKey(trigger), editIndex) { it.trigger }
            ?.let { snippets[it].trigger }
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val hint = replaces?.let { stringResource(R.string.cleanup_snippets_replaces, it) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(
                    if (original == null) R.string.cleanup_snippets_add
                    else R.string.cleanup_snippets_edit,
                ),
                modifier = Modifier.semantics { heading() },
            )
        },
        text = {
            androidx.compose.foundation.layout.Column {
                OutlinedTextField(
                    value = trigger,
                    onValueChange = { trigger = it },
                    label = { Text(stringResource(R.string.cleanup_snippets_trigger)) },
                    singleLine = true,
                    supportingText = hint?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus),
                )
                Spacer(Modifier.height(8.dp))
                // Enter inserts a line break: line breaks are part of the snippet.
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(stringResource(R.string.cleanup_snippets_text)) },
                    minLines = 3,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            SaveButton(enabled = CleanupLists.isValidSnippet(trigger, text)) {
                onSave(Snippet(trigger, text))
            }
        },
        dismissButton = {
            Row {
                onDelete?.let { DeleteButton(it) }
                CancelButton(onDismiss)
            }
        },
    )
}
