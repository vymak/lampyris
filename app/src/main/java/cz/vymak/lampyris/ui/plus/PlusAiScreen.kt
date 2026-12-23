package cz.vymak.lampyris.ui.plus

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.history.InsightCard
import cz.vymak.lampyris.ui.history.NoteText
import cz.vymak.lampyris.ui.settings.AI_STUDIO_KEY_URL
import cz.vymak.lampyris.ui.settings.AiKeySheet
import cz.vymak.lampyris.ui.settings.AiSettingsActions
import cz.vymak.lampyris.ui.settings.AiSettingsViewModel
import cz.vymak.lampyris.ui.theme.LampyrisTheme

private const val GEMINI_PRICING_URL = "https://aistudio.google.com/docs/pricing"

/**
 * The user's own Google AI Studio key. Before the purchase it explains what the key is, why it is needed, that Google
 * charges for it and who may use it; for an owner without a key it is a guide of three steps, which can be put off.
 * [onReady] is called once a key has been saved here.
 */
@Composable
internal fun PlusAiScreen(onBack: () -> Unit, onReady: () -> Unit) {
    val container = LocalAppContainer.current
    val viewModel: AiSettingsViewModel = viewModel { AiSettingsViewModel(container.ai) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = remember(viewModel) { AiSettingsActions.from(viewModel) }
    val snackbarHostState = remember { SnackbarHostState() }
    val openInBrowser = rememberLinkOpener(snackbarHostState)
    var showAbout by rememberSaveable { mutableStateOf(false) }

    // The sheet closes by itself after saving; the settings of the AI with its consents come next.
    val currentOnReady by rememberUpdatedState(onReady)
    val saved = state.event != null && state.sheet == null
    LaunchedEffect(saved) {
        if (saved) {
            viewModel.eventShown()
            currentOnReady()
        }
    }

    val settings = state.settings
    // While the sheet is open the guide stays behind it, also in the moment after the key has been stored.
    val guide = settings?.unlocked == true && (!settings.hasKey || state.sheet != null)
    PlusPage(
        title = stringResource(if (guide) R.string.plus_guide_title else R.string.plus_ai),
        snackbarHostState = snackbarHostState,
        onBack = onBack,
    ) {
        when {
            settings == null -> Unit
            guide -> {
                Guide(
                    onOpenStudio = { openInBrowser(AI_STUDIO_KEY_URL) },
                    onInsertKey = actions.onAddKey,
                    onLater = onBack,
                )
                if (showAbout) {
                    AboutKey(onOpenPricing = { openInBrowser(GEMINI_PRICING_URL) })
                } else {
                    TextButton(onClick = { showAbout = true }) { Text(stringResource(R.string.plus_guide_about)) }
                }
            }
            settings.unlocked -> {
                InfoBanner(text = stringResource(R.string.plus_ai_on), icon = Icons.Rounded.CheckCircle, tone = BannerTone.Success)
                Button(onClick = onReady, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.plus_ai_open_settings)) }
                AboutKey(onOpenPricing = { openInBrowser(GEMINI_PRICING_URL) })
            }
            else -> {
                Text(stringResource(R.string.plus_ai_intro), style = MaterialTheme.typography.bodyLarge)
                InfoBanner(
                    title = stringResource(R.string.plus_ai_key_title),
                    text = stringResource(R.string.plus_ai_key_text),
                    icon = Icons.Rounded.Key,
                )
                AboutKey(onOpenPricing = { openInBrowser(GEMINI_PRICING_URL) })
                Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.plus_ai_back)) }
            }
        }
    }
    state.sheet?.let { sheet ->
        AiKeySheet(sheet = sheet, currentModelId = settings?.modelId, actions = actions, onOpenInBrowser = openInBrowser)
    }
}

@Composable
private fun AboutKey(onOpenPricing: () -> Unit) {
    Question(R.string.plus_ai_what, R.string.plus_ai_what_text)
    Question(R.string.plus_ai_why, R.string.plus_ai_why_text)
    InsightCard(title = stringResource(R.string.plus_ai_cost)) {
        Text(stringResource(R.string.plus_ai_cost_text), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = onOpenPricing) { Text(stringResource(R.string.plus_ai_pricing)) }
    }
    Question(R.string.plus_ai_who, R.string.plus_ai_who_text)
}

@Composable
private fun Question(@StringRes title: Int, @StringRes text: Int) {
    InsightCard(title = stringResource(title)) {
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Guide(onOpenStudio: () -> Unit, onInsertKey: () -> Unit, onLater: () -> Unit) {
    Text(stringResource(R.string.plus_guide_intro), style = MaterialTheme.typography.bodyLarge)
    Step(1, R.string.plus_guide_create, R.string.plus_guide_create_text) {
        OutlinedButton(onClick = onOpenStudio) { Text(stringResource(R.string.ai_open_studio_button)) }
    }
    Step(2, R.string.plus_guide_copy, R.string.plus_guide_copy_text)
    Step(3, R.string.plus_guide_model, R.string.plus_guide_model_text)
    NoteText(stringResource(R.string.plus_guide_note))
    Column {
        Button(onClick = onInsertKey, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.plus_guide_insert)) }
        TextButton(onClick = onLater, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.plus_guide_later)) }
    }
}

@Composable
private fun Step(number: Int, @StringRes title: Int, @StringRes text: Int, action: @Composable () -> Unit = {}) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text("$number", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Column(modifier = Modifier.semantics(mergeDescendants = true) {}) {
                Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            action()
        }
    }
}

@Preview(heightDp = 700)
@Composable
private fun GuidePreview() {
    LampyrisTheme {
        PlusPage(title = "Turn on AI", snackbarHostState = remember { SnackbarHostState() }, onBack = {}) { Guide({}, {}, {}) }
    }
}
