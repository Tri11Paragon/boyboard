package org.futo.inputmethod.latin.uix.settings.pages.boyboard

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.settings.Tip
import org.futo.inputmethod.latin.uix.settings.UserSettingsMenu
import org.futo.inputmethod.latin.uix.settings.userSettingDecorationOnly
import org.futo.voiceinput.shared.BoyboardSpeech
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardRow
import org.futo.inputmethod.latin.uix.settings.useDataStoreValue
import org.futo.inputmethod.latin.uix.USE_SYSTEM_VOICE_INPUT
import java.text.DateFormat
import java.util.Date

/**
 * Boyboard: the personal-word bias list, read-only — which words are
 * actually being sent to the recognizer this session, each with its typed
 * frequency, boost score and last-typed date. Shows the active engine's
 * sticky list as a session selects it: most recently used first, within
 * the cap. Words join from the typing history (Personal words toggle),
 * never leave, and only the newest [BiasList.DEFAULT_CAP] go out.
 */
val BiasListViewerMenu = UserSettingsMenu(
    title = R.string.bias_viewer_title,
    navPath = "boyboardBiasList",
    registerNavPath = true,
    visibilityCheck = { useDataStoreValue(USE_SYSTEM_VOICE_INPUT) == false },
    settings = listOf(
        userSettingDecorationOnly {
            BiasListViewerContent()
        },
    ),
)

@Composable
private fun BiasListViewerContent() {
    val context = LocalContext.current
    var engineId by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<List<BiasList.Entry>>(emptyList()) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val id = BoyboardSpeech.activeEngineIdBlocking()
            val json = BiasListStore.readListJson(context, id)
            val cap = BiasListStore.getCapSuspend(context)
            engineId = id
            selected = BiasList.fromJson(json).select(cap)
        }
    }

    if (!BoyboardSpeech.isInitialized()) {
        Tip(stringResource(R.string.bias_viewer_loading))
        return
    }
    Tip(stringResource(R.string.bias_viewer_tip))

    BoyboardRow(
        title = stringResource(R.string.bias_viewer_engine),
        subtitle = engineId ?: stringResource(R.string.bias_viewer_loading),
    )
    BoyboardRow(
        title = stringResource(R.string.bias_viewer_count, selected.size),
        subtitle = stringResource(R.string.bias_viewer_count_desc),
    )

    for (entry in selected) {
        val date = DateFormat.getDateInstance(DateFormat.SHORT).format(Date(entry.lastUsed * 1000L))
        BoyboardRow(
            title = entry.word,
            subtitle = stringResource(R.string.bias_viewer_entry, entry.frequencyAtJoin, entry.score, date),
        )
    }
}
