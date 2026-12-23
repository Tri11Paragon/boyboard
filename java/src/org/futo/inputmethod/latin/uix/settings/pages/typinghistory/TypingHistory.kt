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
import androidx.compose.material3.LocalContentColor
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.futo.inputmethod.engine.GlobalIMEMessage
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.settings.Settings
import org.futo.inputmethod.latin.toLocale
import org.futo.inputmethod.latin.spelling.TypingHistorySkipLog
import org.futo.inputmethod.latin.uix.settings.DataStoreItem
import org.futo.inputmethod.latin.uix.PersonalWord
import org.futo.inputmethod.latin.uix.PersonalWordStore
import org.futo.inputmethod.latin.uix.settings.Route
import org.futo.inputmethod.latin.uix.settings.ScreenTitle
import org.futo.inputmethod.latin.uix.settings.ScrollableList
import org.futo.inputmethod.latin.uix.settings.Tip
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardRadioGroup
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardRow
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardRowIcon
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardToggleRow
import org.futo.inputmethod.latin.uix.settings.useSharedPrefsInt
import org.futo.inputmethod.latin.uix.theme.Typography
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * Typing history — Boyboard's transparency page for the keyboard's
 * learned dictionary (see docs/boyboard-settings-ui.md and the Personal
 * dictionary page for the row/refresh patterns it reuses).
 *
 * The page has three jobs:
 *  1. list the per-locale learned dictionaries and drill into their words;
 *  2. link to the blocked-words submenu (words the misspelling gate
 *     refused to learn), where they can be kept anyway via the personal
 *     dictionary;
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

    // Per-locale totals (total vs personal words) and the blocked-words
    // count load on a background thread: the personal count needs the main
    // dictionary for each locale, which is heavier than a directory listing.
    var summaries by remember { mutableStateOf<List<TypingHistoryLocaleSummary>?>(null) }
    var blockedWords by remember { mutableStateOf<List<TypingHistorySkipLog.SkippedWord>?>(null) }
    LaunchedEffect(refreshCounter.intValue) {
        val loadedSummaries: List<TypingHistoryLocaleSummary>
        val loadedBlocked: List<TypingHistorySkipLog.SkippedWord>
        withContext(Dispatchers.IO) {
            // The skip log normally lives in the keyboard service; settings
            // can open before it, so make sure it is loaded before first read.
            TypingHistorySkipLog.init(context.filesDir)
            loadedSummaries = TypingHistoryStore.localeSummaries(context)
            loadedBlocked = TypingHistorySkipLog.getAll()
        }
        summaries = loadedSummaries
        blockedWords = loadedBlocked
    }
    // Boyboard typing history: the misspelling gate's blocking level. Written
    // to the same SharedPreferences the keyboard reads, so a change here takes
    // effect on the very next committed word (Settings rebuilds SettingsValues
    // on any pref change).
    val sensitivity = useSharedPrefsInt(
        Settings.PREF_TYPING_HISTORY_GATE_SENSITIVITY,
        Settings.TYPING_HISTORY_GATE_SENSITIVITY_BALANCED,
    )
    var showClearDialog by remember { mutableStateOf(false) }

    ScrollableList {
        ScreenTitle(stringResource(R.string.typing_history_title), showBack = true, navController = navController)
        Tip(stringResource(R.string.typing_history_explanation))

        val loadedSummaries = summaries
        if (loadedSummaries == null) {
            Tip(stringResource(R.string.typing_history_loading))
        } else {
            loadedSummaries.forEach { summary ->
                BoyboardRow(
                    title = summary.locale.getDisplayName(LocalConfiguration.current.locale),
                    subtitle = if (summary.classificationAvailable && summary.totalWords > 0) {
                        stringResource(
                            R.string.typing_history_word_counts,
                            summary.totalWords,
                            summary.personalWords,
                        )
                    } else {
                        null
                    },
                    icon = { BoyboardRowIcon(R.drawable.history) },
                    onClick = {
                        navController.navigate(Route.TypingHistoryWords(summary.locale.toString()))
                    },
                ) {
                    Icon(Icons.Default.ArrowForward, contentDescription = null)
                }
            }
            if (loadedSummaries.isEmpty()) {
                Tip(stringResource(R.string.typing_history_empty))
            }
        }

        // Blocked words moved to their own submenu (they drowned out the
        // typing-history content when listed inline here).
        BoyboardRow(
            title = stringResource(R.string.typing_history_blocklist_title),
            subtitle = blockedWords?.let {
                stringResource(R.string.typing_history_blocklist_count, it.size)
            },
            icon = { BoyboardRowIcon(R.drawable.close) },
            onClick = { navController.navigate("typingHistoryBlocked") },
        ) {
            Icon(Icons.Default.ArrowForward, contentDescription = null)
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

}

/**
 * The per-locale word list: words learned for [localeTag], sorted by use
 * count by default (most-typed first — the decayed stored count is the
 * best available signal of how much a word matters), with recent and
 * alphabetical alternatives selectable on the page. Rows show the use
 * count, last-used date, and — for words the gate flagged as likely
 * misspellings — the word they are one letter away from.
 *
 * Dictionary words (already known to the main dictionaries — most of the
 * learned list, since it feeds frequency adaptation) are hidden by
 * default behind "Show dictionary words"; the personal words the
 * transparency page exists for stand out on their own. The X forgets a
 * word immediately (the blacklist page's row action, no confirmation:
 * re-learning a word costs one typing of it).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TypingHistoryWordsScreen(
    navController: NavHostController,
    backStackEntry: NavBackStackEntry,
    localeTag: String,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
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

    var wordList by remember { mutableStateOf<TypingHistoryWordList?>(null) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(localeTag, refreshCounter.intValue) {
        loading = true
        wordList = withContext(Dispatchers.IO) { TypingHistoryStore.loadWords(context, locale) }
        loading = false
    }
    val skipFlags = remember(refreshCounter.intValue) {
        TypingHistorySkipLog.getAll().associateBy { it.word }
    }
    // Session-scoped on purpose: the page is a review surface, not a
    // settings surface — each visit starts with dictionary words hidden.
    var showDictionaryWords by rememberSaveable { mutableStateOf(false) }
    // Sort is session-scoped like the toggle: a review-surface view choice,
    // not a setting. Re-sorting the loaded list is instant — no re-scan,
    // no re-classification.
    var sortMode by rememberSaveable {
        mutableStateOf(TypingHistorySortMode.USES)
    }
    var filter by remember { mutableStateOf("") }
    val loaded = wordList
    val visibleWords = if (loaded == null) {
        emptyList()
    } else {
        loaded.words
            .filter { showDictionaryWords || !it.isDictionaryWord }
            .filter { it.word.contains(filter, ignoreCase = true) }
            .sortedByMode(sortMode)
    }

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
        } else if (loaded != null && loaded.scanTimedOut) {
            Tip(stringResource(R.string.typing_history_scan_timeout))
        } else {
            if (loaded != null && !loaded.classificationAvailable) {
                Tip(stringResource(R.string.typing_history_classification_unavailable))
            }
            BoyboardToggleRow(
                title = stringResource(R.string.typing_history_show_dictionary_words),
                checked = showDictionaryWords,
                enabled = loaded != null && loaded.classificationAvailable,
                onChange = { showDictionaryWords = it },
            )
            BoyboardRadioGroup(
                title = stringResource(R.string.typing_history_sort_title),
                options = TypingHistorySortMode.entries,
                optionNames = listOf(
                    stringResource(R.string.typing_history_sort_uses),
                    stringResource(R.string.typing_history_sort_recent),
                    stringResource(R.string.typing_history_sort_alphabetical),
                ),
                setting = DataStoreItem(sortMode) { sortMode = it },
            )
            if (visibleWords.isEmpty()) {
                Tip(
                    stringResource(
                        when {
                            loaded == null -> R.string.typing_history_loading
                            loaded.words.isEmpty() -> R.string.typing_history_empty_language
                            filter.isNotEmpty() -> R.string.typing_history_filter_none
                            // Personal view with nothing in it: the interesting
                            // "everything typed so far is a dictionary word" case.
                            !showDictionaryWords && loaded.classificationAvailable ->
                                R.string.typing_history_no_personal
                            else -> R.string.typing_history_filter_none
                        }
                    )
                )
            }
            visibleWords.forEach { entry ->
                // Tap opens the personal-dictionary dialog prefilled with the
                // EXACT stored string (keep permanently). The X is the row's
                // only button: two adjacent touch targets, one destructive,
                // was a mis-tap waiting to happen — and BoyboardRow's trailing
                // content is a Box, so a second button STACKED on the first.
                BoyboardRow(
                    title = TypingHistoryStore.displayWord(entry.word),
                    subtitle = wordSubtitle(entry, skipFlags[entry.word]),
                    onClick = {
                        navController.navigate(
                            Route.PersonalDictWord(
                                locale.toLanguageTag(),
                                Json.encodeToString(
                                    PersonalWordStore.newPersonalWord(
                                        word = entry.word,
                                        locale = locale,
                                    )
                                ),
                            )
                        )
                    },
                ) {
                    IconButton(onClick = {
                        // forgetWord suspends (blank tokens need a dictionary
                        // scan); the row drops only after the removal is
                        // queued — optimistic hiding previously masked a
                        // failed remove (a blank entry that survived its X).
                        scope.launch {
                            TypingHistoryStore.forgetWord(context, locale, entry.word)
                            val current = wordList
                            if (current != null) {
                                wordList = current.copy(
                                    words = current.words.filterNot { w -> w.word == entry.word }
                                )
                            }
                        }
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
    val parts = mutableListOf<String>()
    if (entry.useCount != null) {
        // The forgetting curve decays stored counts over time, so treat this
        // as how often the word has been typed recently, not a lifetime tally.
        parts.add(stringResource(R.string.typing_history_use_count, entry.useCount))
    }
    parts.add(
        if (entry.lastUsedSeconds != null) {
            stringResource(
                R.string.typing_history_last_used,
                DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(entry.lastUsedSeconds * 1000)),
            )
        } else {
            stringResource(R.string.typing_history_last_used_unknown)
        }
    )
    if (flag != null) {
        parts.add(stringResource(R.string.typing_history_misspelling_hint, flag.closestMatch))
    }
    return parts.joinToString(" · ")
}

/**
 * Blocked words — the words the misspelling gate refused to learn — in
 * their own submenu instead of inline on the typing-history page, where
 * they drowned out the learned-word content. Tapping a word opens the
 * personal-dictionary add dialog prefilled with it, so a word the user
 * actually meant (and the gate misjudged) can be kept permanently; the
 * trailing icon shows whether it is already kept.
 */
@Composable
fun TypingHistoryBlockedScreen(
    navController: NavHostController,
    backStackEntry: NavBackStackEntry,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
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

    var skipped by remember { mutableStateOf<List<TypingHistorySkipLog.SkippedWord>?>(null) }
    LaunchedEffect(refreshCounter.intValue) {
        skipped = withContext(Dispatchers.IO) {
            TypingHistorySkipLog.init(context.filesDir)
            TypingHistorySkipLog.getAll()
        }
    }
    // Words already kept in the personal dictionary, so their rows show
    // "already kept" instead of offering a duplicate add.
    val personalWords = remember(refreshCounter.intValue) {
        PersonalWordStore.keptWordSet(context)
    }
    var showForgetFlaggedDialog by remember { mutableStateOf(false) }

    ScrollableList {
        ScreenTitle(
            stringResource(R.string.typing_history_blocklist_title),
            showBack = true,
            navController = navController,
        )
        val loadedSkipped = skipped
        if (loadedSkipped == null) {
            Tip(stringResource(R.string.typing_history_loading))
        } else if (loadedSkipped.isEmpty()) {
            Tip(stringResource(R.string.typing_history_blocklist_none))
        } else {
            Tip(stringResource(R.string.typing_history_blocklist_explanation))
            BoyboardRow(
                title = stringResource(R.string.typing_history_forget_flagged, loadedSkipped.size),
                icon = { BoyboardRowIcon(R.drawable.trash) },
                onClick = { showForgetFlaggedDialog = true },
            )
            loadedSkipped.forEach { entry ->
                val inPersonal = entry.word in personalWords
                BoyboardRow(
                    title = entry.word,
                    subtitle = stringResource(
                        R.string.typing_history_skipped_entry,
                        entry.closestMatch,
                        entry.count,
                    ),
                    onClick = {
                        if (!inPersonal) {
                            // Prefilled personal-dictionary dialog: the word
                            // and locale fields are already set; the user can
                            // add a shortcut before confirming.
                            navController.navigate(
                                Route.PersonalDictWord(
                                    null,
                                    Json.encodeToString(
                                        // Locale-driven now: the skip log records
                                        // the locale the gate saw, so keep targets
                                        // that locale; pre-field entries fall back
                                        // to all-languages (the old behavior).
                                        PersonalWordStore.newPersonalWord(
                                            word = entry.word,
                                            locale = entry.locale?.let {
                                                Locale.forLanguageTag(it.replace('_', '-'))
                                            },
                                        )
                                    ),
                                )
                            )
                        }
                    },
                ) {
                    Icon(
                        painter = painterResource(
                            if (inPersonal) R.drawable.check_circle else R.drawable.plus_circle
                        ),
                        contentDescription = stringResource(
                            if (inPersonal) R.string.typing_history_already_in_dictionary
                            else R.string.typing_history_add_to_dictionary
                        ),
                        tint = if (inPersonal) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                    )
                }
            }
        }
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
