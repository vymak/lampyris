package cz.vymak.lampyris.ui.chat

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.KeyOff
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.ai.ChatRequests
import cz.vymak.lampyris.data.ai.FireflyChatTools
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.ui.common.LocalHasPlanning
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.settings.AiChatConsentDialog
import cz.vymak.lampyris.ui.settings.aiErrorMessage
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import kotlinx.coroutines.flow.first

/**
 * The AI chat: a conversation with the AI about the user's own data (read-only tools over the current data source).
 * It opens from the dashboard's top bar, which offers it only while an AI key and model are set. The conversation
 * lives in a ViewModel of [viewModelStoreOwner] (the dashboard's back stack entry), so it outlasts the screen.
 */
@Composable
fun ChatScreen(
    onBack: () -> Unit,
    viewModelStoreOwner: ViewModelStoreOwner,
    modifier: Modifier = Modifier,
) {
    val container = LocalAppContainer.current
    val offline = !LocalHasPlanning.current
    val viewModel: ChatViewModel = viewModel(viewModelStoreOwner = viewModelStoreOwner) {
        ChatViewModel(
            ai = container.ai,
            repository = container.repository,
            isDemo = { container.settingsRepository.settings.first().connectionMode == ConnectionMode.DEMO },
            // The offline mode searches with the demo's engine, which knows only some operators.
            toolbox = { demo -> FireflyChatTools(container.repository, demo || offline) },
        )
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    ChatContent(
        state = state,
        input = viewModel.input,
        actions = remember(viewModel, onBack) {
            ChatActions(
                onBack = onBack,
                onSendInput = viewModel::sendInput,
                onSuggestion = { viewModel.send(it) },
                onCancel = viewModel::cancel,
                onRetry = viewModel::retry,
                onNewConversation = viewModel::newConversation,
            )
        },
        modifier = modifier,
    )
    if (state.showConsent) {
        AiChatConsentDialog(onAgree = viewModel::onConsentAgreed, onDismiss = viewModel::onConsentDismissed)
    }
}

internal class ChatActions(
    val onBack: () -> Unit,
    val onSendInput: () -> Unit,
    val onSuggestion: (String) -> Unit,
    val onCancel: () -> Unit,
    val onRetry: () -> Unit,
    val onNewConversation: () -> Unit,
) {
    companion object {
        val None = ChatActions(
            onBack = {},
            onSendInput = {},
            onSuggestion = {},
            onCancel = {},
            onRetry = {},
            onNewConversation = {},
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatContent(
    state: ChatUiState,
    input: TextFieldState,
    actions: ChatActions,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.chat_title)) },
                navigationIcon = {
                    IconButton(onClick = actions.onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
                actions = {
                    if (state.messages.isNotEmpty() || state.sending) {
                        IconButton(onClick = actions.onNewConversation) {
                            Icon(Icons.Rounded.AddComment, contentDescription = stringResource(R.string.chat_new))
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (state.aiReady != false) ChatInputBar(state = state, input = input, onSend = actions.onSendInput)
        },
    ) { padding ->
        when {
            state.aiReady == false -> EmptyState(
                icon = Icons.Rounded.KeyOff,
                title = stringResource(R.string.chat_title),
                message = stringResource(R.string.chat_not_ready),
                modifier = Modifier.padding(padding),
            )
            state.messages.isEmpty() && !state.sending && state.error == null -> ChatIntro(
                state = state,
                onSuggestion = actions.onSuggestion,
                modifier = Modifier.padding(padding),
            )
            else -> ChatMessages(state = state, actions = actions, contentPadding = padding)
        }
    }
}

@Composable
private fun ChatIntro(state: ChatUiState, onSuggestion: (String) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircleIcon(
            icon = Icons.Rounded.AutoAwesome,
            contentDescription = null,
            size = 80.dp,
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        Spacer(Modifier.height(20.dp))
        Text(
            text = stringResource(R.string.chat_empty_title),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.chat_empty_text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 480.dp),
        )
        state.modelName?.let { model ->
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.chat_empty_model, model),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.chat_suggestions),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SUGGESTIONS.forEach { res ->
                val text = stringResource(res)
                SuggestionChip(
                    onClick = { onSuggestion(text) },
                    label = { Text(text, modifier = Modifier.padding(vertical = 6.dp)) },
                    // The sparkle marks a question that is sent on tap (a bare outline reads as a passive tag).
                    icon = {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(SuggestionChipDefaults.IconSize),
                        )
                    },
                    enabled = state.canSend,
                    modifier = Modifier.widthIn(max = 480.dp),
                )
            }
        }
    }
}

private val SUGGESTIONS = listOf(
    R.string.chat_suggestion_month,
    R.string.chat_suggestion_categories,
    R.string.chat_suggestion_budgets,
    R.string.chat_suggestion_subscriptions,
)

/**
 * Newest at the bottom; reverse layout keeps the bottom in view when the keyboard opens. A short conversation starts
 * at the top, right under the top bar, instead of hanging from the input.
 */
@Composable
private fun ChatMessages(state: ChatUiState, actions: ChatActions, contentPadding: PaddingValues) {
    val listState = rememberLazyListState()
    LaunchedEffect(state.messages.size, state.sending, state.error != null) {
        listState.animateScrollToItem(0)
    }
    LazyColumn(
        state = listState,
        reverseLayout = true,
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 8.dp,
            start = 12.dp,
            end = 12.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Top),
        modifier = Modifier.fillMaxSize(),
    ) {
        when {
            state.sending -> item(key = "pending") { PendingBubble(activeTool = state.activeTool, onCancel = actions.onCancel) }
            state.error != null -> item(key = "error") { ErrorBubble(error = state.error, onRetry = actions.onRetry) }
        }
        items(state.messages.asReversed(), key = { it.id }) { message -> MessageBubble(message) }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage) {
    val user = message.fromUser
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (user) 48.dp else 0.dp, end = if (user) 0.dp else 32.dp),
        horizontalArrangement = if (user) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            color = if (user) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = if (user) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            shape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = if (user) 20.dp else 4.dp,
                bottomEnd = if (user) 4.dp else 20.dp,
            ),
            modifier = Modifier.widthIn(max = 640.dp),
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                SelectionContainer {
                    Text(
                        text = if (user) AnnotatedString(message.text) else chatMarkdown(message.text),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                if (!user && message.toolsUsed.isNotEmpty()) {
                    val labels = message.toolsUsed.map { stringResource(toolLabelRes(it)) }.distinct()
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.chat_used, labels.joinToString(", ")),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun PendingBubble(activeTool: String?, onCancel: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(12.dp))
        Text(
            text = if (activeTool == null) {
                stringResource(R.string.chat_thinking)
            } else {
                stringResource(R.string.chat_reading, stringResource(toolLabelRes(activeTool)))
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onCancel) { Text(stringResource(R.string.chat_stop)) }
    }
}

@Composable
private fun ErrorBubble(error: Throwable, onRetry: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(modifier = Modifier.padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 4.dp)) {
            Text(text = aiErrorMessage(error), style = MaterialTheme.typography.bodyMedium)
            TextButton(
                onClick = onRetry,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer),
                modifier = Modifier.align(Alignment.End),
            ) {
                Text(stringResource(R.string.chat_retry))
            }
        }
    }
}

@Composable
private fun ChatInputBar(state: ChatUiState, input: TextFieldState, onSend: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                // No bottom bar under the chat: keep clear of the keyboard and of the system navigation bar.
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            OutlinedTextField(
                state = input,
                modifier = Modifier.weight(1f),
                placeholder = { Text(stringResource(R.string.chat_input_hint)) },
                lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = 5),
                inputTransformation = InputTransformation.maxLength(ChatRequests.MAX_MESSAGE_LENGTH),
                shape = RoundedCornerShape(24.dp),
                enabled = state.aiReady == true,
            )
            Spacer(Modifier.width(8.dp))
            FilledIconButton(
                onClick = onSend,
                enabled = state.canSend && input.text.isNotBlank(),
                modifier = Modifier
                    .padding(bottom = 4.dp)
                    .size(48.dp),
            ) {
                Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = stringResource(R.string.chat_send))
            }
        }
    }
}

@StringRes
private fun toolLabelRes(name: String): Int = when (name) {
    FireflyChatTools.LIST_ACCOUNTS -> R.string.chat_tool_list_accounts
    FireflyChatTools.GET_SUMMARY -> R.string.chat_tool_get_summary
    FireflyChatTools.EXPENSES_BY_CATEGORY -> R.string.chat_tool_get_expenses_by_category
    FireflyChatTools.EXPENSES_BY_BUDGET -> R.string.chat_tool_get_expenses_by_budget
    FireflyChatTools.INCOME_EXPENSE_HISTORY -> R.string.chat_tool_get_income_expense_history
    FireflyChatTools.LIST_BUDGETS -> R.string.chat_tool_list_budgets
    FireflyChatTools.LIST_CATEGORIES -> R.string.chat_tool_list_categories
    FireflyChatTools.LIST_TRANSACTIONS -> R.string.chat_tool_list_transactions
    FireflyChatTools.SEARCH_TRANSACTIONS -> R.string.chat_tool_search_transactions
    FireflyChatTools.LIST_SUBSCRIPTIONS -> R.string.chat_tool_list_subscriptions
    FireflyChatTools.LIST_PIGGY_BANKS -> R.string.chat_tool_list_piggy_banks
    FireflyChatTools.LIST_TAGS -> R.string.chat_tool_list_tags
    else -> R.string.chat_tool_other
}

@Preview(name = "Chat, intro", showBackground = true, heightDp = 760)
@Composable
private fun ChatIntroPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
        ChatContent(
            state = ChatUiState(aiReady = true, modelName = "Gemini 3.5 Flash"),
            input = remember { TextFieldState() },
            actions = ChatActions.None,
        )
    }
}

@Preview(name = "Chat, conversation", showBackground = true, heightDp = 760)
@Composable
private fun ChatConversationPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
        ChatContent(
            state = ChatUiState(
                aiReady = true,
                messages = listOf(
                    ChatMessage(1, fromUser = true, text = "Kolik jsem tento měsíc utratil?"),
                    ChatMessage(
                        2,
                        fromUser = false,
                        text = "Od 1. do 11. prosince jste utratil **18 450 Kč**. Nejvíc šlo na:\n" +
                            "- Potraviny: 6 230 Kč\n- Bydlení: 5 900 Kč\n- Doprava: 2 140 Kč",
                        toolsUsed = listOf(FireflyChatTools.GET_SUMMARY, FireflyChatTools.EXPENSES_BY_CATEGORY),
                    ),
                    ChatMessage(3, fromUser = true, text = "A kolik loni ve stejném období?"),
                ),
                sending = true,
                activeTool = FireflyChatTools.GET_SUMMARY,
            ),
            input = remember { TextFieldState() },
            actions = ChatActions.None,
        )
    }
}
