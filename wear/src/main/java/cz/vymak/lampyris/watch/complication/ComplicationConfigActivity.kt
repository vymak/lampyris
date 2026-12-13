package cz.vymak.lampyris.watch.complication

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceService
import cz.vymak.lampyris.watch.R
import cz.vymak.lampyris.watch.WatchView
import cz.vymak.lampyris.watch.data.WatchLanguage
import cz.vymak.lampyris.watch.data.WatchStore
import cz.vymak.lampyris.watch.data.WatchSurfaces
import cz.vymak.lampyris.watch.ui.LampyrisWatchTheme
import cz.vymak.lampyris.watch.watchView
import kotlinx.coroutines.launch

/**
 * Opened by the watch face editor when the budget or the account complication is added: lists the budgets or the
 * accounts of the stored snapshot and keeps the chosen name for that complication. Without any (no snapshot yet)
 * Continue adds it showing the first one.
 */
class ComplicationConfigActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WatchLanguage.init(this)
        val id = intent.getIntExtra(ComplicationDataSourceService.EXTRA_CONFIG_COMPLICATION_ID, NO_ID)
        val accounts = intent.action == ACTION_ACCOUNT
        val service: Class<*> =
            if (accounts) AccountBalanceComplicationService::class.java else BudgetComplicationService::class.java
        val store = WatchStore.get(this)
        setResult(RESULT_CANCELED)
        setContent {
            val snapshot by store.snapshots.collectAsStateWithLifecycle(initialValue = null)
            val ready = watchView(snapshot, System.currentTimeMillis()) as? WatchView.Ready
            val names = if (accounts) ready?.accounts?.map { it.name } else ready?.budgets?.map { it.name }
            val title = stringResource(if (accounts) R.string.wear_choose_account else R.string.wear_choose_budget)
            LampyrisWatchTheme {
                AppScaffold {
                    ChoiceScreen(
                        title = title,
                        names = names.orEmpty(),
                        onChoose = { name ->
                            lifecycleScope.launch {
                                if (id != NO_ID) store.setComplicationChoice(id, name)
                                setResult(RESULT_OK)
                                if (id != NO_ID) {
                                    WatchSurfaces.updateComplication(this@ComplicationConfigActivity, service, id)
                                }
                                finish()
                            }
                        },
                    )
                }
            }
        }
    }

    companion object {
        /** Actions in the manifest (PROVIDER_CONFIG_ACTION of each complication service). */
        const val ACTION_BUDGET = "cz.vymak.lampyris.watch.CONFIG_BUDGET_COMPLICATION"
        const val ACTION_ACCOUNT = "cz.vymak.lampyris.watch.CONFIG_ACCOUNT_COMPLICATION"
        private const val NO_ID = -1
    }
}

@Composable
private fun ChoiceScreen(title: String, names: List<String>, onChoose: (String?) -> Unit) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    if (names.isEmpty()) {
        // No snapshot yet: Continue adds the complication, it shows the first one once the phone has sent figures.
        ScreenScaffold(
            scrollState = state,
            edgeButton = { EdgeButton(onClick = { onChoose(null) }) { Text(stringResource(R.string.wear_continue)) } },
        ) { padding ->
            TransformingLazyColumn(state = state, contentPadding = padding) {
                item { ListHeader { Text(title, textAlign = TextAlign.Center) } }
                item {
                    Text(
                        text = stringResource(R.string.wear_choose_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        return
    }
    ScreenScaffold(scrollState = state) { padding ->
        TransformingLazyColumn(state = state, contentPadding = padding) {
            item { ListHeader { Text(title, textAlign = TextAlign.Center) } }
            items(names.size) { index ->
                Button(
                    onClick = { onChoose(names[index]) },
                    label = { Text(names[index], maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    transformation = SurfaceTransformation(spec),
                )
            }
        }
    }
}
