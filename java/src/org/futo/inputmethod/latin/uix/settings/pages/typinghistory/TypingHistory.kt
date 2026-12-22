package org.futo.inputmethod.latin.uix.settings.pages.typinghistory

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.futo.inputmethod.engine.GlobalIMEMessage
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.settings.Settings
import org.futo.inputmethod.latin.toLocale
import org.futo.inputmethod.latin.spelling.TypingHistorySkipLog
import org.futo.inputmethod.latin.uix.settings.Route
import org.futo.inputmethod.latin.uix.settings.ScreenTitle
import org.futo.inputmethod.latin.uix.settings.ScrollableList
import org.futo.inputmethod.latin.uix.settings.Tip
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardRadioGroup
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardRow
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardRowIcon
import org.futo.inputmethod.latin.uix.settings.useSharedPrefsInt
import org.futo.inputmethod.latin.uix.theme.Typography
import java.text.DateFormat
import java.util.Date

/**
 * Typing history — Boyboard's transparency page for the keyboard's
 * learned dictionary (see docs/boyboard-settings-ui.md and the Personal
 * dictionary page for the row/refresh patterns it reuses).
 *
 * The page has three jobs:
 *  1. list the per-locale learned dictionaries and drill into their words;
 *  2. show the words the misspelling gate refused to learn ("skipped
 *     words"), read-only, with a bulk forget action;
 *  3. offer the destructive clear-all, behind a confirmation.
 *
 * Refresh follows the personal dictionary page: a counter bumped by
 * [GlobalIMEMessage] and by ON_RESUME, with the data re-read through
 * [remember].
 */

@Composable
fun TypingHistoryScreen(
    navController: NavHostController,
    backStackEntry: NavBackStackEntry,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val refreshCounter = remember { mutableIntStateOf(0) }

    // The skip log normally lives in the keyboard service; settings can
    // open before it, so make sure it is loaded before first read.
    LaunchedEffect(Unit) {
        TypingHistorySkipLog.init(context.filesDir)
        refreshCounter.intValue += 1
    }
    LaunchedEffect(Unit) {
        GlobalIMEMessage.collect {
            refreshCounter.intValue += 1
        }
    }
    DisposableEffect(backStackEntry) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshCounter.intValue += 1
            }
        }
        backStackEntry.lifecycle.addObserver(observer)
        onDispose {
            backStackEntry.lifecycle.removeObserver(observer)
        }
    }

    val locales = remember(refreshCounter.intValue) { TypingHistoryStore.listLocales(context) }
    val skipped = remember(refreshCounter.intValue) { TypingHistorySkipLog.getAll() }
    // Boyboard typing history: the misspelling gate's blocking level. Written
    // to the same SharedPreferences the keyboard reads, so a change here takes
    // effect on the very next committed word (Settings rebuilds SettingsValues
    // on any pref change).
    val sensitivity = useSharedPrefsInt(
        Settings.PREF_TYPING_HISTORY_GATE_SENSITIVITY,
        Settings.TYPING_HISTORY_GATE_SENSITIVITY_BALANCED,
    )
    var showClearDialog by remember { mutableStateOf(false) }
    var showForgetFlaggedDialog by remember { mutableStateOf(false) }

    ScrollableList {
        ScreenTitle(stringResource(R.string.typing_history_title), showBack = true, navController = navController)
        Tip(stringResource(R.string.typing_history_explanation))

        locales.forEach { locale ->
            BoyboardRow(
                title = locale.getDisplayName(LocalConfiguration.current.locale),
                icon = { BoyboardRowIcon(R.drawable.history) },
                onClick = {
                    navController.navigate(Route.TypingHistoryWords(locale.toString()))
                },
            ) {
                Icon(Icons.Default.ArrowForward, contentDescription = null)
            }
        }
        if (locales.isEmpty()) {
            Tip(stringResource(R.string.typing_history_empty))
        }

        BoyboardRadioGroup(
            title = stringResource(R.string.typing_history_sensitivity_title),
            options = listOf(
                Settings.TYPING_HISTORY_GATE_SENSITIVITY_LENIENT,
                Settings.TYPING_HISTORY_GATE_SENSITIVITY_BALANCED,
                Settings.TYPING_HISTORY_GATE_SENSITIVITY_STRICT,
            ),
            optionNames = listOf(
                stringResource(R.string.typing_history_sensitivity_lenient),
                stringResource(R.string.typing_history_sensitivity_balanced),
                stringResource(R.string.typing_history_sensitivity_strict),
            ),
            setting = sensitivity,
            subcontent = listOf(
                { SensitivityDescription(stringResource(R.string.typing_history_sensitivity_lenient_desc)) },
                { SensitivityDescription(stringResource(R.string.typing_history_sensitivity_balanced_desc)) },
                { SensitivityDescription(stringResource(R.string.typing_history_sensitivity_strict_desc)) },
            ),
        )

        ScreenTitle(stringResource(R.string.typing_history_skipped_title), showBack = false)
        if (skipped.isEmpty()) {
            Tip(stringResource(R.string.typing_history_skipped_none))
        } else {
            Tip(stringResource(R.string.typing_history_skipped_explanation))
            BoyboardRow(
                title = stringResource(R.string.typing_history_forget_flagged, skipped.size),
                icon = { BoyboardRowIcon(R.drawable.trash) },
                onClick = { showForgetFlaggedDialog = true },
            )
            skipped.forEach { entry ->
                BoyboardRow(
                    title = entry.word,
                    subtitle = stringResource(R.string.typing_history_skipped_entry, entry.closestMatch, entry.count),
                )
            }
        }

        BoyboardRow(
            title = stringResource(R.string.typing_history_clear_all),
            icon = { BoyboardRowIcon(R.drawable.trash) },
            onClick = { showClearDialog = true },
        )
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text(stringResource(R.string.typing_history_clear_all_confirm_title)) },
            text = { Text(stringResource(R.string.typing_history_clear_all_confirm_body)) },
            confirmButton = {
                TextButton(onClick = {
                    showClearDialog = false
                    scope.launch {
                        withContext(Dispatchers.IO) { TypingHistoryStore.clearAll(context) }
                        refreshCounter.intValue += 1
                    }
                }) {
                    Text(stringResource(R.string.user_dict_settings_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (showForgetFlaggedDialog) {
        AlertDialog(
            onDismissRequest = { showForgetFlaggedDialog = false },
            title = { Text(stringResource(R.string.typing_history_forget_flagged_confirm_title)) },
            text = { Text(stringResource(R.string.typing_history_forget_flagged_confirm_body)) },
            confirmButton = {
                TextButton(onClick = {
                    showForgetFlaggedDialog = false
                    scope.launch {
                        withContext(Dispatchers.IO) { TypingHistoryStore.forgetFlagged(context) }
                        refreshCounter.intValue += 1
                    }
                }) {
                    Text(stringResource(R.string.user_dict_settings_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showForgetFlaggedDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

/**
 * The per-locale word list: every word learned for [localeTag], newest
 * first, with its last-used date and — for words the gate flagged as
 * likely misspellings — the word they are one letter away from. The X
 * forgets a word immediately (the blacklist page's row action, no
 * confirmation: re-learning a word costs one typing of it).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TypingHistoryWordsScreen(
    navController: NavHostController,
    backStackEntry: NavBackStackEntry,
    localeTag: String,
) {
    val context = LocalContext.current
    val locale = localeTag.toLocale()
    val refreshCounter = remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        GlobalIMEMessage.collect {
            refreshCounter.intValue += 1
        }
    }
    DisposableEffect(backStackEntry) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshCounter.intValue += 1
            }
        }
        backStackEntry.lifecycle.addObserver(observer)
        onDispose {
            backStackEntry.lifecycle.removeObserver(observer)
        }
    }

    var words by remember { mutableStateOf<List<TypingHistoryWord>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(localeTag, refreshCounter.intValue) {
        loading = true
        val loaded = withContext(Dispatchers.IO) { TypingHistoryStore.loadWords(context, locale) }
        words = loaded
        loading = false
    }
    val skipFlags = remember(refreshCounter.intValue) {
        TypingHistorySkipLog.getAll().associateBy { it.word }
    }
    var filter by remember { mutableStateOf("") }
    val filtered = words.filter { it.word.contains(filter, ignoreCase = true) }

    ScrollableList {
        ScreenTitle(
            locale.getDisplayName(LocalConfiguration.current.locale),
            showBack = true,
            navController = navController,
        )

        Row(modifier = Modifier.padding(16.dp, 16.dp, 0.dp, 0.dp)) {
            TextField(
                value = filter,
                onValueChange = { filter = it },
                modifier = Modifier.weight(1.0f),
                label = { Text(stringResource(R.string.typing_history_filter_hint)) },
            )
        }

        if (loading) {
            Tip(stringResource(R.string.typing_history_loading))
        } else if (filtered.isEmpty()) {
            Tip(
                stringResource(
                    if (words.isEmpty()) R.string.typing_history_empty_language
                    else R.string.typing_history_filter_none
                )
            )
        }
        filtered.forEach { entry ->
            BoyboardRow(
                title = entry.word,
                subtitle = wordSubtitle(entry, skipFlags[entry.word]),
            ) {
                IconButton(onClick = {
                    TypingHistoryStore.forgetWord(context, locale, entry.word)
                    // Optimistic removal: the dictionary edit is queued on
                    // the keyboard executor; drop the row now so the list
                    // never races the queue.
                    words = words.filterNot { it.word == entry.word }
                }) {
                    Icon(
                        Icons.Default.Clear,
                        contentDescription = stringResource(R.string.typing_history_remove_word),
                    )
                }
            }
        }
    }
}

/**
 * One line under a sensitivity option explaining what the level does, styled
 * like a row subtitle so the radio group reads like the rest of the page.
 */
@Composable
private fun SensitivityDescription(text: String) {
    Text(
        text,
        style = Typography.SmallMl,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun wordSubtitle(entry: TypingHistoryWord, flag: TypingHistorySkipLog.SkippedWord?): String {
    val lastUsed = if (entry.lastUsedSeconds != null) {
        stringResource(
            R.string.typing_history_last_used,
            DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(entry.lastUsedSeconds * 1000)),
        )
    } else {
        stringResource(R.string.typing_history_last_used_unknown)
    }
    if (flag == null) return lastUsed
    val hint = stringResource(R.string.typing_history_misspelling_hint, flag.closestMatch)
    return "$lastUsed · $hint"
}
