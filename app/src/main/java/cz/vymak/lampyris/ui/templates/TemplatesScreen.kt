package cz.vymak.lampyris.ui.templates

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cz.vymak.lampyris.R
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.model.TransactionTemplate
import cz.vymak.lampyris.ui.common.LocalOfflineData
import cz.vymak.lampyris.ui.components.ConfirmDialog
import cz.vymak.lampyris.ui.components.EmptyState
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.shell.TemplateShortcuts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * "Šablony": the transaction templates of the current data source. A tap opens a new transaction filled from the
 * template ([onUseTemplate]); the menu renames, deletes or pins it to the home screen. Templates are made in the
 * transaction detail ("Uložit jako šablonu").
 */
@Composable
fun TemplatesScreen(
    onBack: () -> Unit,
    onUseTemplate: (TransactionTemplate) -> Unit,
) {
    val container = LocalAppContainer.current
    val templates by container.templates.templates.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbarHostState = remember { SnackbarHostState() }
    /** Runs a write; a failure (an unreadable DataStore) shows its message instead of crashing. */
    val write: (suspend () -> Unit) -> Unit = { block ->
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                snackbarHostState.showSnackbar(errorMessage(resources, e))
            }
        }
    }
    suspend fun sourceKey(): String? = container.settingsRepository.settings.first().dataSourceKey
    TemplatesContent(
        templates = templates,
        snackbarHostState = snackbarHostState,
        canPin = remember(context) { TemplateShortcuts.canPin(context) },
        onBack = onBack,
        onUse = onUseTemplate,
        onRename = { template, typed ->
            write {
                val name = typed.trim().take(TransactionTemplate.MAX_NAME_LENGTH)
                container.templates.rename(template.id, name)
                sourceKey()?.let { TemplateShortcuts.rename(context, template.copy(name = name), it) }
            }
        },
        onDelete = { template ->
            write {
                container.templates.delete(template.id)
                TemplateShortcuts.disable(context, listOf(template.id))
            }
        },
        onPin = { template ->
            write {
                val key = sourceKey()
                val pinned = key != null && TemplateShortcuts.pin(context, template, key)
                if (!pinned) snackbarHostState.showSnackbar(resources.getString(R.string.templates_pin_unsupported))
            }
        },
    )
}

/** Stateless content of [TemplatesScreen]; [templates] null while they are read. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TemplatesContent(
    templates: List<TransactionTemplate>?,
    snackbarHostState: SnackbarHostState,
    canPin: Boolean,
    onBack: () -> Unit,
    onUse: (TransactionTemplate) -> Unit,
    onRename: (TransactionTemplate, String) -> Unit,
    onDelete: (TransactionTemplate) -> Unit,
    onPin: (TransactionTemplate) -> Unit,
    modifier: Modifier = Modifier,
) {
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    val note = stringResource(if (LocalOfflineData.current) R.string.local_templates_note else R.string.templates_local_note)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.templates_title)) },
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
    ) { padding ->
        when {
            templates == null -> Box(Modifier.padding(padding))
            templates.isEmpty() -> Box(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize(),
            ) {
                EmptyState(
                    icon = Icons.Rounded.Bookmarks,
                    title = stringResource(R.string.templates_empty_title),
                    message = stringResource(R.string.templates_empty_text) + "\n\n" +
                        note,
                )
            }
            else -> LazyColumn(
                contentPadding = PaddingValues(
                    top = padding.calculateTopPadding(),
                    bottom = padding.calculateBottomPadding() + 16.dp,
                ),
            ) {
                items(templates, key = { it.id }) { template ->
                    TemplateListRow(
                        template = template,
                        onClick = { onUse(template) },
                        modifier = Modifier.padding(horizontal = 8.dp),
                    ) {
                        TemplateMenu(
                            canPin = canPin,
                            onRename = { renaming = template.id },
                            onDelete = { deleting = template.id },
                            onPin = { onPin(template) },
                        )
                    }
                }
                item(key = "note") {
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                    )
                }
            }
        }
    }

    templates?.firstOrNull { it.id == renaming }?.let { template ->
        TemplateNameDialog(
            title = stringResource(R.string.templates_rename_title),
            initial = template.name,
            onConfirm = { name ->
                renaming = null
                onRename(template, name)
            },
            onDismiss = { renaming = null },
        )
    }
    templates?.firstOrNull { it.id == deleting }?.let { template ->
        ConfirmDialog(
            title = stringResource(R.string.templates_delete_title),
            text = stringResource(R.string.templates_delete_text, template.name),
            confirmLabel = stringResource(R.string.common_delete),
            onConfirm = {
                deleting = null
                onDelete(template)
            },
            onDismiss = { deleting = null },
            destructive = true,
            icon = Icons.Rounded.DeleteOutline,
        )
    }
}

@Composable
private fun TemplateMenu(canPin: Boolean, onRename: () -> Unit, onDelete: () -> Unit, onPin: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(imageVector = Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.common_more_options))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, shape = MaterialTheme.shapes.large) {
            if (canPin) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.templates_pin)) },
                    onClick = {
                        expanded = false
                        onPin()
                    },
                    leadingIcon = { Icon(imageVector = Icons.Rounded.AddToHomeScreen, contentDescription = null) },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.templates_rename)) },
                onClick = {
                    expanded = false
                    onRename()
                },
                leadingIcon = { Icon(imageVector = Icons.Rounded.DriveFileRenameOutline, contentDescription = null) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.common_delete)) },
                onClick = {
                    expanded = false
                    onDelete()
                },
                leadingIcon = { Icon(imageVector = Icons.Rounded.DeleteOutline, contentDescription = null) },
                colors = MenuDefaults.itemColors(
                    textColor = MaterialTheme.colorScheme.error,
                    leadingIconColor = MaterialTheme.colorScheme.error,
                ),
            )
        }
    }
}
