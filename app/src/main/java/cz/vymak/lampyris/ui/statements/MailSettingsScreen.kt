package cz.vymak.lampyris.ui.statements

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.imap.MailProvider
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.statements.mail.CardPayments
import cz.vymak.lampyris.statements.mail.MailRule
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.LoadingState
import cz.vymak.lampyris.ui.permissions.needsLocalNetworkPermission
import cz.vymak.lampyris.ui.permissions.rememberLocalNetworkPermission
import cz.vymak.lampyris.ui.settings.SettingsItem
import cz.vymak.lampyris.ui.settings.SettingsSection
import kotlinx.coroutines.flow.map

/** Settings → E-mailové výpisy: the mailbox the statements come to and the rules that pick them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MailSettingsScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val viewModel: MailSettingsViewModel = viewModel {
        MailSettingsViewModel(
            store = container.mailImport,
            client = container.mailbox,
            aiReady = container.ai.settings.map { it.isReady && it.mailConsentGiven },
        )
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    var removing by rememberSaveable { mutableStateOf(false) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.imap_section)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        val setup = state.setup
        if (setup == null) {
            LoadingState(modifier = Modifier.fillMaxSize())
            return@Scaffold
        }
        val layoutDirection = LocalLayoutDirection.current
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = innerPadding.calculateStartPadding(layoutDirection) + 16.dp,
                end = innerPadding.calculateEndPadding(layoutDirection) + 16.dp,
                top = innerPadding.calculateTopPadding() + 8.dp,
                bottom = innerPadding.calculateBottomPadding() + 32.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            item(key = "intro") { Note(stringResource(R.string.imap_setup_supporting)) }
            val failure = (state.test as? MailTest.Failed)?.takeIf { state.mailbox == null && state.rule == null }
            if (failure != null) {
                item(key = "failure") {
                    InfoBanner(text = stringResource(imapErrorText(failure.error)), tone = BannerTone.Error)
                }
            }
            item(key = "mailbox") {
                SettingsSection(title = stringResource(R.string.imap_mailbox)) {
                    SettingsItem(
                        title = setup.mailbox?.user ?: stringResource(R.string.imap_setup),
                        icon = Icons.Rounded.Email,
                        supporting = setup.mailbox?.host,
                        onClick = viewModel::openMailbox,
                        trailing = { Chevron() },
                    )
                    if (setup.mailbox != null) {
                        SettingsItem(
                            title = stringResource(R.string.imap_remove),
                            icon = Icons.Rounded.Delete,
                            onClick = { removing = true },
                            titleColor = MaterialTheme.colorScheme.error,
                            iconContainerColor = MaterialTheme.colorScheme.errorContainer,
                            iconContentColor = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
                setup.keywords?.let { keywords ->
                    Note(
                        text = stringResource(if (keywords) R.string.imap_keywords_on else R.string.imap_keywords_off),
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
            if (setup.mailbox != null) {
                item(key = "rules") {
                    SettingsSection(title = stringResource(R.string.imap_rules)) {
                        setup.rules.forEach { rule ->
                            SettingsItem(
                                title = rule.from,
                                icon = Icons.Rounded.FilterAlt,
                                supporting = ruleSummary(rule),
                                onClick = { viewModel.openRule(rule) },
                                trailing = { Chevron() },
                            )
                        }
                        if (setup.rules.size < MailRule.MAX_RULES) {
                            SettingsItem(
                                title = stringResource(R.string.imap_rule_add),
                                icon = Icons.Rounded.Add,
                                supporting = if (setup.rules.isEmpty()) stringResource(R.string.imap_rules_none) else null,
                                onClick = { viewModel.openRule(null) },
                            )
                        }
                    }
                    Note(stringResource(R.string.imap_rules_intro), modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }

    state.mailbox?.let { form -> MailboxSheet(form, state, viewModel) }
    state.rule?.let { form -> RuleSheet(form, state, viewModel) }
    if (removing) {
        ConfirmDialog(
            title = stringResource(R.string.imap_remove_title),
            text = stringResource(R.string.imap_remove_text),
            confirmLabel = stringResource(R.string.imap_remove),
            onConfirm = {
                removing = false
                viewModel.removeMailbox()
            },
            onDismiss = { removing = false },
            destructive = true,
            icon = Icons.Rounded.Delete,
        )
    }
}

@Composable
private fun ruleSummary(rule: MailRule): String = listOfNotNull(
    rule.subject.takeIf { it.isNotEmpty() },
    rule.folder.takeIf { it != MailRule.INBOX },
    rule.extensions.joinToString(", ") { it.uppercase() }.takeIf { it.isNotEmpty() },
    if (rule.cardPayments == CardPayments.OFF) null else stringResource(R.string.imap_rule_card),
).joinToString(" · ")

@Composable
private fun Note(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(horizontal = 16.dp),
    )
}

@Composable
private fun Chevron() {
    Icon(imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
}

private fun providerLabel(provider: MailProvider): Int = when (provider) {
    MailProvider.GMAIL -> R.string.imap_preset_gmail
    MailProvider.SEZNAM -> R.string.imap_preset_seznam
    MailProvider.ICLOUD -> R.string.imap_preset_icloud
    MailProvider.OUTLOOK -> R.string.imap_preset_outlook
    MailProvider.CUSTOM -> R.string.imap_preset_custom
}

private fun providerHint(provider: MailProvider): Int = when (provider) {
    MailProvider.GMAIL -> R.string.imap_hint_gmail
    MailProvider.SEZNAM -> R.string.imap_hint_seznam
    MailProvider.ICLOUD -> R.string.imap_hint_icloud
    MailProvider.OUTLOOK -> R.string.imap_hint_outlook
    MailProvider.CUSTOM -> R.string.imap_hint_custom
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FormSheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            content()
        }
    }
}

@Composable
private fun SheetButtons(onDismiss: () -> Unit, onSave: () -> Unit, canSave: Boolean = true) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
    ) {
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        Button(onClick = onSave, enabled = canSave) { Text(stringResource(R.string.common_save)) }
    }
}

@Composable
private fun FormField(
    value: String,
    onValueChange: (String) -> Unit,
    label: Int,
    modifier: Modifier = Modifier,
    error: Int? = null,
    supporting: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    secret: Boolean = false,
) {
    val bottom = error?.let { stringResource(it) } ?: supporting
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(stringResource(label)) },
        isError = error != null,
        supportingText = bottom?.let { { Text(it) } },
        singleLine = true,
        visualTransformation = if (secret) {
            PasswordVisualTransformation()
        } else {
            androidx.compose.ui.text.input.VisualTransformation.None
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            autoCorrectEnabled = false,
            imeAction = ImeAction.Next,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun CheckRow(text: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProviderField(selected: MailProvider, onSelect: (MailProvider) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = stringResource(providerLabel(selected)),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(stringResource(R.string.imap_provider)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            MailProvider.entries.forEach { provider ->
                DropdownMenuItem(
                    text = { Text(stringResource(providerLabel(provider))) },
                    onClick = {
                        onSelect(provider)
                        expanded = false
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MailboxSheet(form: MailboxForm, state: MailSettingsUiState, viewModel: MailSettingsViewModel) {
    val submitted = state.submitted
    val change = viewModel::changeMailbox
    // A mail server at home: Android 17+ blocks the local network until the user allows it (a denied test says so by
    // its timeout).
    val context = LocalContext.current
    val localNetwork = rememberLocalNetworkPermission { viewModel.test() }
    val onTest = {
        if (needsLocalNetworkPermission(context, "https://${form.host.trim()}")) localNetwork.request() else viewModel.test()
    }
    FormSheet(stringResource(R.string.imap_mailbox_title), onDismiss = viewModel::closeSheets) {
        ProviderField(form.provider, onSelect = { provider -> change { it.with(provider) } })
        InfoBanner(
            text = stringResource(providerHint(form.provider)),
            tone = if (form.provider.supported) BannerTone.Info else BannerTone.Warning,
        )
        if (form.provider.supported) {
            if (form.provider == MailProvider.CUSTOM) {
                FormField(
                    value = form.host,
                    onValueChange = { text -> change { it.copy(host = text) } },
                    label = R.string.imap_host,
                    error = form.hostError.takeIf { submitted },
                    keyboardType = KeyboardType.Uri,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(false to "TLS", true to "STARTTLS").forEach { (startTls, name) ->
                        FilterChip(
                            selected = form.startTls == startTls,
                            onClick = { change { it.withStartTls(startTls) } },
                            label = { Text(name) },
                        )
                    }
                }
                FormField(
                    value = form.port,
                    onValueChange = { text -> change { it.copy(port = text.filter(Char::isDigit)) } },
                    label = R.string.imap_port,
                    error = form.portError.takeIf { submitted },
                    keyboardType = KeyboardType.Number,
                )
            }
            FormField(
                value = form.user,
                onValueChange = { text -> change { it.copy(user = text) } },
                label = R.string.imap_user,
                error = form.userError.takeIf { submitted },
                keyboardType = KeyboardType.Email,
            )
            FormField(
                value = form.password,
                onValueChange = { text -> change { it.copy(password = text) } },
                label = R.string.imap_password,
                error = form.passwordError.takeIf { submitted },
                supporting = stringResource(
                    if (form.hasPassword) R.string.imap_password_keep else R.string.imap_password_note,
                ),
                keyboardType = KeyboardType.Password,
                secret = true,
            )
            FormField(
                value = form.sinceDays,
                onValueChange = { text -> change { it.copy(sinceDays = text.filter(Char::isDigit)) } },
                label = R.string.imap_since,
                error = form.sinceError.takeIf { submitted },
                keyboardType = KeyboardType.Number,
            )
            CheckRow(stringResource(R.string.imap_mark_seen), form.markSeen) { on -> change { it.copy(markSeen = on) } }
            val defaultFolder = stringResource(R.string.imap_move_default)
            CheckRow(stringResource(R.string.imap_move), form.move) { on ->
                change { it.copy(move = on, moveTo = it.moveTo.ifEmpty { if (on) defaultFolder else "" }) }
            }
            if (form.move) {
                FormField(
                    value = form.moveTo,
                    onValueChange = { text -> change { it.copy(moveTo = text) } },
                    label = R.string.imap_move_folder,
                    error = form.moveError.takeIf { submitted },
                )
            }
            when (val test = state.test) {
                is MailTest.Ok -> InfoBanner(
                    text = stringResource(R.string.imap_test_ok, test.folders),
                    tone = BannerTone.Success,
                )
                is MailTest.Failed -> InfoBanner(
                    text = stringResource(imapErrorText(test.error)),
                    tone = BannerTone.Error,
                )
                MailTest.Running, null -> Unit
            }
            OutlinedButton(
                onClick = onTest,
                enabled = state.test != MailTest.Running,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (state.test == MailTest.Running) ButtonProgress()
                Text(stringResource(R.string.imap_test))
            }
        }
        SheetButtons(
            onDismiss = viewModel::closeSheets,
            onSave = viewModel::saveMailbox,
            canSave = form.provider.supported,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RuleSheet(form: RuleForm, state: MailSettingsUiState, viewModel: MailSettingsViewModel) {
    val rule = form.rule
    val submitted = state.submitted
    fun change(update: (MailRule) -> MailRule) = viewModel.changeRule { it.copy(rule = update(it.rule)) }
    FormSheet(
        title = stringResource(if (form.isNew) R.string.imap_rule_new else R.string.imap_rule_edit),
        onDismiss = viewModel::closeSheets,
    ) {
        FormField(
            value = rule.from,
            onValueChange = { text -> change { it.copy(from = text) } },
            label = R.string.imap_rule_from,
            error = form.fromError.takeIf { submitted },
            supporting = stringResource(R.string.imap_rule_from_hint),
            keyboardType = KeyboardType.Email,
        )
        FormField(
            value = rule.subject,
            onValueChange = { text -> change { it.copy(subject = text) } },
            label = R.string.imap_rule_subject,
        )
        FormField(
            value = rule.folder,
            onValueChange = { text -> change { it.copy(folder = text) } },
            label = R.string.imap_rule_folder,
        )
        val folders = state.setup?.folders.orEmpty().filter { it != rule.folder }
        if (folders.isNotEmpty() && folders.size <= MAX_FOLDER_CHIPS) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                folders.forEach { folder ->
                    FilterChip(
                        selected = false,
                        onClick = { change { it.copy(folder = folder) } },
                        label = { Text(folder) },
                    )
                }
            }
        }
        Text(stringResource(R.string.imap_rule_types), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MailRule.OFFERED_EXTENSIONS.forEach { extension ->
                val selected = extension in rule.extensions
                FilterChip(
                    selected = selected,
                    onClick = {
                        change {
                            it.copy(extensions = if (selected) it.extensions - extension else it.extensions + extension)
                        }
                    },
                    label = { Text(extension.uppercase()) },
                )
            }
        }
        form.typesError?.takeIf { submitted }?.let {
            Text(
                text = stringResource(it),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Text(stringResource(R.string.imap_rule_card), style = MaterialTheme.typography.titleSmall)
        Column(modifier = Modifier.selectableGroup()) {
            CardPayments.entries.forEach { option ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(
                            selected = rule.cardPayments == option,
                            role = Role.RadioButton,
                            onClick = { change { it.copy(cardPayments = option) } },
                        )
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    RadioButton(selected = rule.cardPayments == option, onClick = null)
                    Text(
                        stringResource(
                            when (option) {
                                CardPayments.OFF -> R.string.imap_rule_card_off
                                CardPayments.CSOB -> R.string.imap_rule_card_csob
                                CardPayments.AI -> R.string.imap_rule_card_ai
                            },
                        ),
                    )
                }
            }
        }
        when (rule.cardPayments) {
            CardPayments.OFF -> Unit
            CardPayments.CSOB -> InfoBanner(text = stringResource(R.string.imap_rule_card_csob_hint))
            CardPayments.AI -> InfoBanner(
                text = stringResource(
                    if (state.aiReady) R.string.imap_rule_card_ai_hint else R.string.imap_ai_not_ready,
                ),
                tone = if (state.aiReady) BannerTone.Info else BannerTone.Warning,
            )
        }
        val savedPassword = rule.hasZipPassword && !form.removeZipPassword
        FormField(
            value = form.zipPassword,
            onValueChange = { text -> viewModel.changeRule { it.copy(zipPassword = text) } },
            label = R.string.imap_rule_zip_password,
            supporting = if (savedPassword) stringResource(R.string.imap_rule_zip_password_saved) else null,
            keyboardType = KeyboardType.Password,
            secret = true,
        )
        if (savedPassword) {
            TextButton(onClick = { viewModel.changeRule { it.copy(removeZipPassword = true) } }) {
                Text(stringResource(R.string.imap_rule_zip_password_remove))
            }
        }
        if (!form.isNew) {
            TextButton(onClick = viewModel::removeRule) {
                Text(stringResource(R.string.imap_rule_delete), color = MaterialTheme.colorScheme.error)
            }
        }
        (state.test as? MailTest.Failed)?.let {
            InfoBanner(text = stringResource(imapErrorText(it.error)), tone = BannerTone.Error)
        }
        SheetButtons(onDismiss = viewModel::closeSheets, onSave = viewModel::saveRule)
    }
}

private const val MAX_FOLDER_CHIPS = 12
