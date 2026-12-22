package cz.vymak.lampyris.ui.search

import android.content.res.Configuration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.ui.common.LocalOfflineData
import cz.vymak.lampyris.ui.common.ReloadOnChangesWhileVisible
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.MoneyText
import cz.vymak.lampyris.ui.components.TransactionTypeIcon
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.amountListItem
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import java.math.BigDecimal

/**
 * Quick search (the magnifier of the Overview): recent items, actions and screens until the user types, then grouped
 * results over actions, screens, records and transactions. [onOpen] gets everything that leads to another screen; the
 * switches and signing out happen here.
 */
@Composable
fun SearchScreen(onBack: () -> Unit, onOpen: (SearchTarget) -> Unit) {
    val container = LocalAppContainer.current
    val viewModel: SearchViewModel = viewModel {
        SearchViewModel(
            cache = container.searchCache,
            recent = container.recentSearches,
            settingsRepository = container.settingsRepository,
            aiReady = container.ai.settings.map { it.isReady },
            systemDark = {
                val uiMode = container.appContext.resources.configuration.uiMode
                uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            },
            signOutSession = container::signOut,
            applicationScope = container.backgroundScope,
            savedState = createSavedStateHandle(),
        )
    }
    ReloadOnChangesWhileVisible(viewModel.changeGate)
    LifecycleStartEffect(viewModel) {
        viewModel.onShown()
        onStopOrDispose { }
    }
    val query by viewModel.query.collectAsStateWithLifecycle()
    val results by viewModel.results.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(message) {
        val error = message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(errorMessage(resources, error))
        viewModel.onMessageShown()
    }

    var confirmSignOut by rememberSaveable { mutableStateOf(false) }

    SearchContent(
        query = query,
        results = results,
        onQueryChange = viewModel::onQueryChange,
        onBack = onBack,
        onRetry = viewModel::retry,
        onSelect = { option ->
            viewModel.remember(option)
            when ((option.target as? SearchTarget.Action)?.action) {
                SearchAction.TOGGLE_AMOUNTS -> viewModel.toggleHideAmounts()
                SearchAction.TOGGLE_THEME -> viewModel.toggleTheme()
                SearchAction.SIGN_OUT -> confirmSignOut = true
                SearchAction.CONNECT_SERVER -> viewModel.signOut()
                else -> onOpen(option.target)
            }
        },
        snackbarHostState = snackbarHostState,
    )

    if (confirmSignOut) {
        ConfirmDialog(
            title = stringResource(R.string.settings_sign_out_title),
            text = stringResource(R.string.settings_sign_out_text),
            confirmLabel = stringResource(R.string.settings_sign_out),
            onConfirm = {
                confirmSignOut = false
                viewModel.signOut()
            },
            onDismiss = { confirmSignOut = false },
            destructive = true,
            icon = Icons.AutoMirrored.Rounded.Logout,
        )
    }
}

/** Stateless content of [SearchScreen] (previewable). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchContent(
    query: String,
    results: SearchResults,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onSelect: (SearchOption) -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    val focusManager = LocalFocusManager.current
    val layoutDirection = LocalLayoutDirection.current
    val listState = rememberLazyListState()

    // Dragging the list hides the keyboard (the programmatic scroll to the top below must not).
    LaunchedEffect(listState) {
        listState.interactionSource.interactions
            .filterIsInstance<DragInteraction.Start>()
            .collect { focusManager.clearFocus() }
    }
    // New results start at the top; coming back from an opened item keeps the position.
    var scrolledQuery by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(results.query) {
        if (results.query != scrolledQuery) {
            scrolledQuery = results.query
            listState.scrollToItem(0)
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    SearchField(
                        query = query,
                        onQueryChange = onQueryChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 12.dp),
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = innerPadding.calculateTopPadding(),
                    start = innerPadding.calculateStartPadding(layoutDirection),
                    end = innerPadding.calculateEndPadding(layoutDirection),
                )
                .consumeWindowInsets(innerPadding)
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(bottom = innerPadding.calculateBottomPadding() + 16.dp),
            ) {
                // First, so the list stays at the top when groups are added above the first one.
                item(key = "count") { ResultCount(results) }
                if (results.query.isNotEmpty() && results.incomplete) {
                    item(key = "incomplete") {
                        SearchNote(text = stringResource(R.string.search_load_failed), error = true, onRetry = onRetry)
                    }
                }
                if (results.query.isNotEmpty() && results.loading) {
                    item(key = "loading") { SearchNote(text = stringResource(R.string.search_loading)) }
                }
                for (group in results.groups) {
                    item(key = "group/${group.key}", contentType = "header") {
                        GroupHeader(stringResource(group.titleRes))
                    }
                    items(
                        items = group.options,
                        key = { "${group.key}/${it.target.key}" },
                        contentType = { "option" },
                    ) { option ->
                        SearchOptionRow(option = option, onClick = { onSelect(option) })
                    }
                }
                val transactionsError = results.transactionsError
                if (results.searchingTransactions) {
                    item(key = "searching") { SearchNote(text = stringResource(R.string.search_searching)) }
                } else if (transactionsError != null) {
                    item(key = "search_error") {
                        SearchNote(
                            text = stringResource(R.string.search_transactions_failed, errorMessage(transactionsError)),
                            error = true,
                            onRetry = onRetry,
                        )
                    }
                }
                if (results.nothingFound) {
                    item(key = "nothing") {
                        EmptyState(
                            icon = Icons.Rounded.SearchOff,
                            title = stringResource(R.string.search_no_results),
                            message = stringResource(
                                when {
                                    !searchesTransactions(results.query) -> R.string.search_type_more
                                    LocalOfflineData.current -> R.string.local_search_no_results_text
                                    else -> R.string.search_no_results_text
                                },
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

/** Takes the focus when the search opens, not when the user comes back to the results. */
@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var focused by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!focused) {
            focused = true
            focusRequester.requestFocus()
        }
    }
    val colors = MaterialTheme.colorScheme
    TextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier.focusRequester(focusRequester),
        textStyle = MaterialTheme.typography.bodyLarge,
        placeholder = {
            Text(text = stringResource(R.string.search_placeholder), maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(
                    onClick = {
                        onQueryChange("")
                        focusRequester.requestFocus()
                    },
                ) {
                    Icon(imageVector = Icons.Rounded.Close, contentDescription = stringResource(R.string.common_clear))
                }
            }
        } else {
            null
        },
        singleLine = true,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = colors.surfaceContainerHigh,
            unfocusedContainerColor = colors.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        // The results are already there: the keyboard's search key only makes room for them.
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
    )
}

/** Invisible: tells a screen reader how many results there are once they settle. */
@Composable
private fun ResultCount(results: SearchResults) {
    val settled = results.query.isNotEmpty() && !results.loading && !results.searchingTransactions
    val text = if (settled) pluralStringResource(R.plurals.search_result_count, results.count, results.count) else null
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .then(
                if (text != null) {
                    Modifier.semantics {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = text
                    }
                } else {
                    Modifier
                },
            ),
    )
}

@Composable
private fun GroupHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
            .semantics { heading() },
    )
}

@Composable
private fun SearchOptionRow(option: SearchOption, onClick: () -> Unit) {
    val subtitle = option.subtitle
    val money = option.money
    val type = option.transactionType
    ListItem(
        headlineContent = {
            Text(text = highlighted(option.title, option.ranges), maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        modifier = Modifier.clickable(onClick = onClick),
        supportingContent = if (subtitle != null) {
            { Text(text = subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        } else {
            null
        },
        leadingContent = {
            if (type != null) {
                TransactionTypeIcon(type = type)
            } else {
                CircleIcon(icon = option.icon, contentDescription = null)
            }
        },
        trailingContent = if (money != null) {
            { MoneyText(money = money, type = type, style = MaterialTheme.typography.amountListItem) }
        } else {
            null
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
private fun highlighted(text: String, ranges: List<IntRange>) = buildAnnotatedString {
    val mark = SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
    for (part in highlightParts(text, ranges)) {
        if (part.mark) withStyle(mark) { append(part.text) } else append(part.text)
    }
}

/** A line about loading (a spinner) or an [error] with "Try again". */
@Composable
private fun SearchNote(text: String, error: Boolean = false, onRetry: (() -> Unit)? = null) {
    val color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (error) {
            Icon(imageVector = Icons.Rounded.ErrorOutline, contentDescription = null, tint = color)
        } else {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        }
        Text(text = text, style = MaterialTheme.typography.bodyMedium, color = color, modifier = Modifier.weight(1f))
        if (onRetry != null) {
            TextButton(onClick = onRetry) { Text(stringResource(R.string.common_retry)) }
        }
    }
}

@Preview(name = "Quick search", showBackground = true)
@Composable
private fun SearchContentPreview() {
    val czk = Currency(id = "1", code = "CZK", symbol = "Kč")
    LampyrisTheme(dynamicColor = false) {
        SearchContent(
            query = "spo",
            results = SearchResults(
                query = "spo",
                groups = listOf(
                    SearchGroup(
                        key = "account",
                        titleRes = R.string.common_accounts,
                        options = listOf(
                            SearchOption(
                                target = SearchTarget.Record(SearchEntityKind.ACCOUNT, "1"),
                                title = "Spořicí účet",
                                icon = Icons.Rounded.AccountBalance,
                                ranges = listOf(0..2),
                                money = Money(BigDecimal("116397.50"), czk),
                            ),
                        ),
                    ),
                    SearchGroup(
                        key = "category",
                        titleRes = R.string.common_categories,
                        options = listOf(
                            SearchOption(
                                target = SearchTarget.Record(SearchEntityKind.CATEGORY, "2"),
                                title = "Sport",
                                icon = Icons.Rounded.Category,
                                ranges = listOf(0..2),
                            ),
                        ),
                    ),
                ),
                searchingTransactions = true,
            ),
            onQueryChange = {},
            onBack = {},
            onRetry = {},
            onSelect = {},
        )
    }
}
