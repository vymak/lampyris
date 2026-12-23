package cz.vymak.lampyris.ui.local

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EventBusy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cz.vymak.lampyris.R
import cz.vymak.lampyris.data.local.LocalDateDoubt
import cz.vymak.lampyris.di.LocalAppContainer
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.format.formatDate
import kotlinx.coroutines.launch

/**
 * Offline mode: asks about the phone's date while it is earlier than the data ([LocalDateDoubt]), once for each pair of
 * days. Put off, it stays in the header of More. It goes by itself when the date gets right.
 */
@Composable
internal fun DateQuestion() {
    val repository = LocalAppContainer.current.localRepository
    val doubt by repository.dateDoubt.collectAsStateWithLifecycle()
    var putOff by rememberSaveable { mutableStateOf<String?>(null) }
    val asked = doubt ?: return
    if (putOff != asked.key) DateQuestionDialog(asked, onDismiss = { putOff = asked.key })
}

/** For the saved state: which question somebody has put off or opened. Another day is another question. */
internal val LocalDateDoubt.key: String get() = "$today/$through"

@Composable
internal fun DateQuestionDialog(doubt: LocalDateDoubt, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val repository = LocalAppContainer.current.localRepository
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<FireflyException?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.EventBusy, contentDescription = null) },
        title = { Text(stringResource(R.string.local_date_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                error?.let { InfoBanner(text = errorMessage(it), tone = BannerTone.Warning) }
                Text(stringResource(R.string.local_date_text, formatDate(doubt.today), formatDate(doubt.through)))
                Text(stringResource(R.string.local_date_wrong))
                FilledTonalButton(
                    onClick = {
                        try {
                            context.startActivity(Intent(Settings.ACTION_DATE_SETTINGS))
                        } catch (_: ActivityNotFoundException) {
                            // No such screen on this device: the text says what to do.
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.local_date_settings)) }
                Text(stringResource(R.string.local_date_right))
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            repository.confirmToday(doubt)
                            onDismiss()
                        } catch (e: FireflyException) {
                            error = e
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text(stringResource(R.string.local_date_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.local_date_later)) } },
    )
}
