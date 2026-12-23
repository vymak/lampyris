package cz.vymak.lampyris.ui.plus

import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Celebration
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.billing.CopySource
import cz.vymak.lampyris.billing.PlusAccess
import cz.vymak.lampyris.billing.PlusNotice
import cz.vymak.lampyris.billing.PlusUnlockState
import cz.vymak.lampyris.billing.PurchaseProblem
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ai.AiSettings
import cz.vymak.lampyris.ui.common.LocalOfflineData
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.HeroCard
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.history.NoteText
import cz.vymak.lampyris.ui.settings.SettingsItem
import cz.vymak.lampyris.ui.settings.SettingsSection
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** The app on Google Play; also from a debug build, whose own id is not there. */
private const val STORE_URL = "https://play.google.com/store/apps/details?id=cz.vymak.lampyris"

/** What the rows of the Plus screen open. */
internal class PlusLinks(
    val onOpenOutlook: () -> Unit,
    val onOpenPaymentMonitor: () -> Unit,
    val onOpenReserve: () -> Unit,
    val onOpenYear: () -> Unit,
    val onOpenMonthly: () -> Unit,
    val onOpenCalendar: () -> Unit,
    /** The page about the user's own AI key, which is also the guide after the purchase. */
    val onOpenAi: () -> Unit,
    val onOpenAiSettings: () -> Unit,
    /** A function with sample data, also for those whose own data are too few to show anything yet. */
    val onOpenExample: (PlusFunction) -> Unit,
)

/** "Lampyris Plus": what it adds, its price (nowhere else in the app) and, for an owner, the way to all of it. */
@Composable
internal fun PlusScreen(onBack: () -> Unit, links: PlusLinks) {
    val container = LocalAppContainer.current
    val viewModel: PlusViewModel = viewModel { PlusViewModel(container.plusUnlock) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val aiSettings = container.ai.settings
    // Null until it is read: neither "add a key" nor "on" may flash first.
    val aiReady: Boolean? by remember(aiSettings) {
        aiSettings.map<AiSettings, Boolean?> { it.isReady }.catch { emit(false) }
    }.collectAsStateWithLifecycle(initialValue = null)
    PlusContent(
        state = state,
        demo = rememberPlusAccess() == PlusAccess.DEMO,
        aiReady = aiReady,
        links = links,
        onBack = onBack,
        onPurchase = viewModel::purchase,
        onCheckAgain = viewModel::checkAgain,
        onBoughtShown = viewModel::boughtShown,
        onProblemShown = viewModel::problemShown,
        onUnchangedShown = viewModel::unchangedShown,
        onLockForTesting = viewModel::lockForTesting,
    )
}

/** Stateless Plus screen (previewable). */
@Composable
internal fun PlusContent(
    state: PlusUiState,
    demo: Boolean,
    aiReady: Boolean?,
    links: PlusLinks,
    onBack: () -> Unit,
    onPurchase: (Activity) -> Unit,
    onCheckAgain: () -> Unit,
    onBoughtShown: () -> Unit,
    onProblemShown: () -> Unit,
    onUnchangedShown: () -> Unit,
    onLockForTesting: () -> Unit,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val openInBrowser = rememberLinkOpener(snackbarHostState)
    val activity = LocalActivity.current
    LaunchedEffect(state.justBought) {
        if (state.justBought) {
            snackbarHostState.showSnackbar(resources.getString(R.string.plus_bought))
            onBoughtShown()
        }
    }
    LaunchedEffect(state.problem) {
        val problem = state.problem ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(
            resources.getString(
                when (problem) {
                    PurchaseProblem.NOT_AVAILABLE -> R.string.plus_problem_not_available
                    PurchaseProblem.NETWORK -> R.string.plus_problem_network
                    PurchaseProblem.ALREADY_OWNED -> R.string.plus_problem_already_owned
                    PurchaseProblem.FAILED -> R.string.plus_problem_failed
                },
            ),
        )
        onProblemShown()
    }
    LaunchedEffect(state.unchanged) {
        if (state.unchanged) {
            val text = when (state.unlock) {
                PlusUnlockState.Pending -> R.string.plus_unchanged_pending
                PlusUnlockState.Unreachable -> R.string.plus_problem_network
                else -> R.string.plus_unchanged
            }
            snackbarHostState.showSnackbar(resources.getString(text))
            onUnchangedShown()
        }
    }
    PlusPage(title = stringResource(R.string.plus_title), snackbarHostState = snackbarHostState, onBack = onBack) {
        val owned = state.owned ?: return@PlusPage
        state.notice?.let { notice ->
            InfoBanner(
                text = stringResource(if (notice == PlusNotice.MISSING) R.string.plus_notice_missing else R.string.plus_notice_lost),
                tone = BannerTone.Warning,
            )
        }
        if (owned) {
            OwnerPlaque()
        } else {
            Intro()
            if (demo) InfoBanner(text = stringResource(R.string.plus_demo_text), icon = Icons.Rounded.Science)
            // Above the list: with seven rows the price would be two screens down.
            Purchase(
                state = state,
                onBuy = { activity?.let(onPurchase) },
                onCheckAgain = onCheckAgain,
                onOpenStore = { openInBrowser(STORE_URL) },
                onOpenAi = links.onOpenAi,
            )
        }
        Features(owned = owned, examples = !owned && !demo, aiReady = aiReady, links = links)
        if (owned && state.canLockForTesting) {
            SettingsItem(
                title = stringResource(R.string.plus_debug_lock),
                icon = Icons.Rounded.Lock,
                supporting = stringResource(R.string.plus_debug_lock_text),
                onClick = onLockForTesting,
            )
        }
    }
}

@Composable
private fun Intro() {
    HeroCard(modifier = Modifier.fillMaxWidth()) {
        Text(
            stringResource(R.string.plus_intro_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.plus_intro_text), style = MaterialTheme.typography.bodyLarge)
    }
}

/** Instead of the price. Says neither "paid" nor when: Plus may also come from a promo code. */
@Composable
private fun OwnerPlaque() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_notification_lampyris),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(64.dp),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.plus_owned_title),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.plus_owned_text),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Every row opens its screen, also before the purchase: the free part is there to be tried. */
@Composable
private fun Features(owned: Boolean, examples: Boolean, aiReady: Boolean?, links: PlusLinks) {
    @Composable
    fun Row(title: Int, text: Int, icon: ImageVector, function: PlusFunction, onOpen: () -> Unit) = FeatureRow(
        title = title,
        text = text.takeUnless { owned },
        icon = icon,
        onClick = onOpen,
        onExample = if (examples) ({ links.onOpenExample(function) }) else null,
    )
    SettingsSection(title = stringResource(if (owned) R.string.plus_owned_features else R.string.plus_features)) {
        Row(R.string.outlook_title, R.string.plus_outlook, Icons.Rounded.Timeline, PlusFunction.OUTLOOK, links.onOpenOutlook)
        Row(R.string.regular_title, R.string.plus_monitor, Icons.Rounded.Radar, PlusFunction.PAYMENT_MONITOR, links.onOpenPaymentMonitor)
        Row(R.string.reserve_title, R.string.plus_reserve, Icons.Rounded.HealthAndSafety, PlusFunction.RESERVE, links.onOpenReserve)
        Row(R.string.year_title, R.string.plus_year, Icons.Rounded.Celebration, PlusFunction.YEAR, links.onOpenYear)
        Row(R.string.months_title, R.string.plus_monthly, Icons.Rounded.BarChart, PlusFunction.MONTHLY, links.onOpenMonthly)
        Row(R.string.spending_calendar_title, R.string.plus_calendar, Icons.Rounded.CalendarMonth, PlusFunction.CALENDAR, links.onOpenCalendar)
        FeatureRow(
            title = R.string.plus_ai,
            text = when {
                !owned -> R.string.plus_ai_text
                aiReady == null -> null
                aiReady -> R.string.plus_ai_ready
                else -> R.string.plus_ai_no_key
            },
            icon = Icons.Rounded.AutoAwesome,
            onClick = if (owned && aiReady == true) links.onOpenAiSettings else links.onOpenAi,
        )
    }
    if (!owned) NoteText(stringResource(R.string.plus_free), modifier = Modifier.padding(horizontal = 16.dp))
}

@Composable
private fun FeatureRow(title: Int, text: Int?, icon: ImageVector, onClick: () -> Unit, onExample: (() -> Unit)? = null) {
    SettingsItem(
        title = stringResource(title),
        icon = icon,
        supporting = text?.let { stringResource(it) },
        onClick = onClick,
        iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
        iconContentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        trailing = {
            if (onExample == null) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
            } else {
                val description = stringResource(R.string.plus_example_of, stringResource(title))
                TextButton(onClick = onExample, modifier = Modifier.semantics { contentDescription = description }) {
                    Text(stringResource(R.string.plus_example))
                }
            }
        },
    )
}

/** By what Google Play answers. The need for an own AI key is said right here, before the purchase. */
@Composable
private fun Purchase(
    state: PlusUiState,
    onBuy: () -> Unit,
    onCheckAgain: () -> Unit,
    onOpenStore: () -> Unit,
    onOpenAi: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val wide = Modifier.fillMaxWidth()
            when (val unlock = state.unlock) {
                is PlusUnlockState.Locked -> {
                    Button(onClick = onBuy, enabled = !state.purchasing, modifier = wide) {
                        if (state.purchasing) Progress() else Text(stringResource(R.string.plus_buy, unlock.price))
                    }
                    NoteText(stringResource(R.string.plus_buy_note))
                    TextButton(onClick = onCheckAgain, enabled = !state.checking, contentPadding = PaddingValues(0.dp)) {
                        Text(stringResource(R.string.plus_already_bought))
                    }
                }
                PlusUnlockState.Pending -> {
                    Answer(R.string.plus_pending, R.string.plus_pending_text)
                    OutlinedButton(onClick = onCheckAgain, enabled = !state.checking, modifier = wide) { CheckAgain(state.checking) }
                }
                PlusUnlockState.NotOffered -> {
                    NotOffered(state.copySource)
                    if (state.copySource == CopySource.ELSEWHERE) {
                        Button(onClick = onOpenStore, modifier = wide) { Text(stringResource(R.string.plus_get)) }
                        TextButton(onClick = onCheckAgain, enabled = !state.checking, modifier = wide) { CheckAgain(state.checking) }
                    } else if (state.copySource == CopySource.GOOGLE_PLAY) {
                        Button(onClick = onCheckAgain, enabled = !state.checking, modifier = wide) { CheckAgain(state.checking) }
                    }
                }
                PlusUnlockState.Unreachable -> {
                    Answer(R.string.plus_unreachable, R.string.plus_unreachable_text)
                    Button(onClick = onCheckAgain, enabled = !state.checking, modifier = wide) { CheckAgain(state.checking) }
                }
                // Unlocked counts at once (PlayPlusUnlock.unlocked), so it is here for a frame at most.
                PlusUnlockState.Checking, PlusUnlockState.Unlocked ->
                    Button(onClick = {}, enabled = false, modifier = wide) { Text(stringResource(R.string.plus_checking)) }
            }
            HorizontalDivider(modifier = Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Text(stringResource(R.string.plus_key_note) + " " + stringResource(R.string.plus_ai_key_text_rest), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
            TextButton(onClick = onOpenAi, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.plus_key_more)) }
        }
    }
}

/** Why Google Play does not sell here, and what can be done about it. */
@Composable
private fun NotOffered(source: CopySource) {
    when (source) {
        CopySource.GOOGLE_PLAY -> Answer(R.string.plus_not_offered_play, R.string.plus_not_offered_play_text)
        CopySource.NO_PLAY_STORE -> Answer(R.string.plus_not_offered_no_store, R.string.plus_not_offered_no_store_text)
        CopySource.ELSEWHERE -> Answer(
            R.string.plus_not_offered,
            // Uninstalling would delete the only copy of the data.
            if (LocalOfflineData.current) R.string.plus_not_offered_text_offline else R.string.plus_not_offered_text,
        )
    }
}

@Composable
private fun CheckAgain(checking: Boolean) {
    if (checking) Progress() else Text(stringResource(R.string.plus_check_again))
}

@Composable
private fun Answer(title: Int, text: Int) {
    Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Progress() {
    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
}

/** Opens a link in the browser, or says in the snackbar that nothing can. */
@Composable
internal fun rememberLinkOpener(snackbarHostState: SnackbarHostState): (url: String) -> Unit {
    val uriHandler = LocalUriHandler.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    return { url ->
        // Throws when no app can open the URL (no browser installed or all disabled).
        runCatching { uriHandler.openUri(url) }.onFailure {
            scope.launch { snackbarHostState.showSnackbar(resources.getString(R.string.plus_browser_unavailable)) }
        }
    }
}

/** The common frame of the Plus screens: a title with Back above one scrolling column. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlusPage(
    title: String,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(innerPadding)
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                content = content,
            )
        }
    }
}

private val PreviewLinks = PlusLinks({}, {}, {}, {}, {}, {}, {}, {}, {})

@Composable
private fun PreviewPlus(state: PlusUiState) {
    LampyrisTheme {
        PlusContent(state, demo = false, aiReady = false, PreviewLinks, {}, {}, {}, {}, {}, {}, {})
    }
}

@Preview(name = "Plus on sale", heightDp = 1100)
@Composable
private fun PlusLockedPreview() = PreviewPlus(PlusUiState(owned = false, unlock = PlusUnlockState.Locked("249,00 Kč")))

@Preview(name = "Plus not sold here", heightDp = 1100)
@Composable
private fun PlusNotOfferedPreview() = PreviewPlus(PlusUiState(owned = false, unlock = PlusUnlockState.NotOffered))

@Preview(name = "Plus owned", heightDp = 900)
@Composable
private fun PlusOwnedPreview() = PreviewPlus(PlusUiState(owned = true, unlock = PlusUnlockState.Unlocked))
