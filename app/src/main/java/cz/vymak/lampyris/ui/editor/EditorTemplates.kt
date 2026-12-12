package cz.vymak.lampyris.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.ui.templates.TemplateListRow
import kotlinx.coroutines.launch

/**
 * "Šablony" under the amount of a new (or copied) transaction without splits, once at least one template exists: opens
 * a sheet with the templates of the current data source; picking one fills the form (undo in the snackbar).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TemplateRow(state: EditorUiState, onPick: (String) -> Unit) {
    val offered = state.templates.isNotEmpty() && state.mode != EditorMode.EDIT &&
        state.form.isFullyEditable && !state.form.isSplit
    if (!offered) return
    var sheetOpen by rememberSaveable { mutableStateOf(false) }
    OutlinedButton(
        onClick = { sheetOpen = true },
        enabled = !state.saving && !state.applyingTemplate && !state.scanningReceipt && !state.parsingSentence,
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (state.applyingTemplate) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        } else {
            Icon(imageVector = Icons.Rounded.Bookmarks, contentDescription = null, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.templates_row))
    }
    if (sheetOpen) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val scope = rememberCoroutineScope()
        ModalBottomSheet(onDismissRequest = { sheetOpen = false }, sheetState = sheetState) {
            Column(modifier = Modifier.padding(bottom = 24.dp)) {
                Text(
                    text = stringResource(R.string.templates_sheet_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier
                        .padding(horizontal = 24.dp)
                        .semantics { heading() },
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.fillMaxWidth()) {
                    items(state.templates, key = { it.id }) { template ->
                        TemplateListRow(
                            template = template,
                            onClick = {
                                scope.launch { sheetState.hide() }.invokeOnCompletion {
                                    sheetOpen = false
                                    onPick(template.id)
                                }
                            },
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                }
            }
        }
    }
}
