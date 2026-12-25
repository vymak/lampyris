package cz.vymak.lampyris.ui.rules

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.ManagementRepository
import cz.vymak.lampyris.domain.model.Rule
import cz.vymak.lampyris.domain.model.RuleGroup
import cz.vymak.lampyris.domain.writeOutcomeUnknown
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.DateRangePickerDialog
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.errorMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException

/*
 * "Apply to existing transactions" (POST rules/{id}/trigger, rule-groups/{id}/trigger): irreversible, so it always
 * goes period -> dry run (GET .../test) -> confirmation with the number of matching transactions -> run. Nothing
 * runs without the confirmation. Shared by the rule list, the rule editor and the rule test screen.
 */

/** A rule or a rule group to apply. */
@androidx.compose.runtime.Immutable
data class ApplyTarget(
    val kind: Kind,
    val id: String,
    val title: String,
    /** An active rule of the target deletes transactions (delete_transaction). */
    val deletesTransactions: Boolean,
    /** Why applying would do nothing; null = it can run. */
    val blocked: Blocked?,
) {
    enum class Kind { RULE, GROUP }

    enum class Blocked {
        /** The server skips an inactive rule (POST rules/{id}/trigger returns 204 and changes nothing). */
        INACTIVE_RULE,

        /** The server answers 500 "No rules in this rule group." for a group without active rules. */
        NO_ACTIVE_RULES,
    }

    companion object {
        fun forRule(rule: Rule): ApplyTarget = ApplyTarget(
            kind = Kind.RULE,
            id = rule.id,
            title = rule.title,
            deletesTransactions = rule.deletesTransactions,
            blocked = if (rule.active) null else Blocked.INACTIVE_RULE,
        )

        /** [rules] may contain rules of other groups; only the active rules of [group] count. */
        fun forGroup(group: RuleGroup, rules: List<Rule>): ApplyTarget {
            val active = rules.filter { it.groupId == group.id && it.active }
            return ApplyTarget(
                kind = Kind.GROUP,
                id = group.id,
                title = group.title,
                deletesTransactions = active.any { it.deletesTransactions },
                blocked = if (active.isEmpty()) Blocked.NO_ACTIVE_RULES else null,
            )
        }
    }
}

/** Where the apply flow is. Null in [RuleApplyController.flow] = nothing shown. */
sealed interface ApplyFlow {
    val target: ApplyTarget

    data class PickPeriod(override val target: ApplyTarget, val initial: Period) : ApplyFlow
    data class Checking(override val target: ApplyTarget, val period: Period) : ApplyFlow
    data class Confirm(override val target: ApplyTarget, val period: Period, val count: Int) : ApplyFlow
    data class NothingToDo(override val target: ApplyTarget, val period: Period) : ApplyFlow
    data class Blocked(override val target: ApplyTarget) : ApplyFlow
    data class Running(override val target: ApplyTarget, val period: Period) : ApplyFlow

    /** No answer: the rules may have run or still be running. */
    data class Unknown(override val target: ApplyTarget, val error: Throwable) : ApplyFlow
}

sealed interface ApplyResult {
    data class Done(val target: ApplyTarget, val period: Period) : ApplyResult
    data class Failed(val error: Throwable) : ApplyResult
}

/**
 * Applying rules failed in a way that says nothing about the server: they may have run or still be running, and a second
 * run could repeat what cannot be undone (e.g. money added to a piggy bank). A run that found no connection never left
 * the phone.
 */
internal fun applyOutcomeUnknown(error: Throwable): Boolean {
    if (error !is FireflyException || !error.writeOutcomeUnknown) return false
    val cause = (error as? FireflyException.Network)?.cause ?: return true
    // The HTTP client keeps the failures of its earlier attempts here: one of them may have been sent.
    return (listOf(cause) + cause.suppressed).any {
        it !is UnknownHostException && it !is ConnectException && it !is NoRouteToHostException
    }
}

/**
 * Why the outcome of a run is unknown, or null when there is nothing to add (a timeout). The usual texts of a timeout and
 * of a server error invite to try again, so they are not used here.
 */
private fun applyUnknownCause(resources: Resources, error: Throwable): String? = when {
    error is FireflyException.Network ->
        if (error.cause is InterruptedIOException) null else resources.getString(R.string.common_error_network)
    error is FireflyException.Server && error.code > 0 -> resources.getString(R.string.rules_apply_unknown_code, error.code)
    else -> errorMessage(resources, error)
}

/** Default range of tests and applies: the last three months up to today. */
fun defaultRulePeriod(today: LocalDate): Period = Period(today.minusMonths(3), today)

/** Drives [ApplyFlow] in a ViewModel's [scope]. */
class RuleApplyController(
    private val management: ManagementRepository,
    private val scope: CoroutineScope,
    private val today: () -> LocalDate = { LocalDate.now() },
) {
    private val _flow = MutableStateFlow<ApplyFlow?>(null)
    val flow: StateFlow<ApplyFlow?> = _flow.asStateFlow()

    private val _results = Channel<ApplyResult>(Channel.BUFFERED)

    /** One-off outcomes for a snackbar. */
    val results: Flow<ApplyResult> = _results.receiveAsFlow()

    private var job: Job? = null

    /** Starts with the period picker (or explains why there is nothing to apply). */
    fun begin(target: ApplyTarget, initial: Period = defaultRulePeriod(today())) {
        if (_flow.value is ApplyFlow.Running) return
        job?.cancel()
        _flow.value = if (target.blocked != null) ApplyFlow.Blocked(target) else ApplyFlow.PickPeriod(target, initial)
    }

    /** The user picked the period: dry run to count the matching transactions, then ask. */
    fun onPeriodPicked(period: Period) {
        val target = (_flow.value as? ApplyFlow.PickPeriod)?.target ?: return
        _flow.value = ApplyFlow.Checking(target, period)
        job?.cancel()
        job = scope.launch {
            try {
                val matches = when (target.kind) {
                    ApplyTarget.Kind.RULE -> management.testRule(target.id, period.start, period.end)
                    ApplyTarget.Kind.GROUP -> management.testRuleGroup(target.id, period.start, period.end)
                }
                val count = matches.distinctBy { it.id }.size
                if (_flow.value is ApplyFlow.Checking) {
                    _flow.value = if (count == 0) {
                        ApplyFlow.NothingToDo(target, period)
                    } else {
                        ApplyFlow.Confirm(target, period, count)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _flow.value = null
                _results.trySend(ApplyResult.Failed(e))
            }
        }
    }

    /** Asks for confirmation with a count that is already known (the test screen has just run the dry run). */
    fun confirmKnown(target: ApplyTarget, period: Period, count: Int) {
        if (_flow.value is ApplyFlow.Running) return
        job?.cancel()
        _flow.value = when {
            target.blocked != null -> ApplyFlow.Blocked(target)
            count == 0 -> ApplyFlow.NothingToDo(target, period)
            else -> ApplyFlow.Confirm(target, period, count)
        }
    }

    /** The user confirmed: runs the rule(s) on the server (synchronous, may take a while). */
    fun confirm() {
        val confirm = _flow.value as? ApplyFlow.Confirm ?: return
        _flow.value = ApplyFlow.Running(confirm.target, confirm.period)
        job = scope.launch {
            try {
                when (confirm.target.kind) {
                    ApplyTarget.Kind.RULE ->
                        management.applyRule(confirm.target.id, confirm.period.start, confirm.period.end)
                    ApplyTarget.Kind.GROUP ->
                        management.applyRuleGroup(confirm.target.id, confirm.period.start, confirm.period.end)
                }
                _flow.value = null
                _results.trySend(ApplyResult.Done(confirm.target, confirm.period))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (applyOutcomeUnknown(e)) {
                    _flow.value = ApplyFlow.Unknown(confirm.target, e)
                } else {
                    _flow.value = null
                    _results.trySend(ApplyResult.Failed(e))
                }
            }
        }
    }

    /** Closes the flow; a running apply cannot be dismissed (it is already on its way to the server). */
    fun dismiss() {
        if (_flow.value is ApplyFlow.Running) return
        job?.cancel()
        _flow.value = null
    }
}

/** The dialogs of [flow]: period picker, dry-run progress, confirmation, "nothing to do", progress while running. */
@Composable
fun RuleApplyDialogs(
    flow: ApplyFlow?,
    onPeriodPicked: (Period) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    when (flow) {
        null -> Unit
        is ApplyFlow.PickPeriod -> DateRangePickerDialog(
            initial = flow.initial,
            onDismiss = onDismiss,
            onConfirm = onPeriodPicked,
        )
        is ApplyFlow.Checking -> ProgressDialog(
            text = stringResource(R.string.rules_apply_checking, flow.period.label),
            onCancel = onDismiss,
        )
        is ApplyFlow.Confirm -> ApplyConfirmDialog(flow = flow, onConfirm = onConfirm, onDismiss = onDismiss)
        is ApplyFlow.NothingToDo -> InfoDialog(
            icon = Icons.Rounded.Info,
            title = stringResource(R.string.rules_apply_nothing_title),
            text = stringResource(R.string.rules_apply_nothing_text, flow.period.label),
            onDismiss = onDismiss,
        )
        is ApplyFlow.Blocked -> InfoDialog(
            icon = Icons.Rounded.Block,
            title = stringResource(
                when (flow.target.blocked) {
                    ApplyTarget.Blocked.NO_ACTIVE_RULES -> R.string.rules_apply_no_active_rules_title
                    else -> R.string.rules_apply_inactive_rule_title
                },
            ),
            text = when (flow.target.blocked) {
                ApplyTarget.Blocked.NO_ACTIVE_RULES ->
                    stringResource(R.string.rules_apply_no_active_rules_text, flow.target.title)
                else -> stringResource(R.string.rules_apply_inactive_rule_text, flow.target.title)
            },
            onDismiss = onDismiss,
        )
        is ApplyFlow.Running -> ProgressDialog(
            text = stringResource(R.string.rules_apply_running),
            onCancel = null,
        )
        is ApplyFlow.Unknown -> ApplyUnknownDialog(error = flow.error, onDismiss = onDismiss)
    }
}

/** The server has not confirmed a run: check the transactions first, not "try again". */
@Composable
internal fun ApplyUnknownDialog(error: Throwable, onDismiss: () -> Unit) {
    val resources = LocalResources.current
    InfoDialog(
        icon = Icons.Rounded.Warning,
        title = stringResource(R.string.rules_apply_unknown_title),
        text = listOfNotNull(stringResource(R.string.rules_apply_unknown_text), applyUnknownCause(resources, error))
            .joinToString("\n\n"),
        onDismiss = onDismiss,
    )
}

@Composable
private fun ApplyConfirmDialog(flow: ApplyFlow.Confirm, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val target = flow.target
    val isGroup = target.kind == ApplyTarget.Kind.GROUP
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(imageVector = Icons.Rounded.AutoFixHigh, contentDescription = null) },
        title = {
            Text(stringResource(if (isGroup) R.string.rules_apply_title_group else R.string.rules_apply_title_rule))
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(
                        if (isGroup) R.string.rules_apply_text_group else R.string.rules_apply_text_rule,
                        target.title,
                        flow.period.label,
                        flow.count,
                    ),
                )
                Text(
                    text = stringResource(R.string.rules_apply_irreversible),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                if (target.deletesTransactions) {
                    InfoBanner(
                        text = stringResource(R.string.rules_apply_delete_warning),
                        icon = Icons.Rounded.Warning,
                        tone = BannerTone.Error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(
                    stringResource(
                        if (target.deletesTransactions) R.string.rules_apply_confirm_delete else R.string.rules_apply_confirm,
                    ),
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

@Composable
private fun InfoDialog(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    text: String,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(imageVector = icon, contentDescription = null) },
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_ok)) }
        },
    )
}

/** A blocking progress dialog; [onCancel] null = it cannot be dismissed. */
@Composable
private fun ProgressDialog(text: String, onCancel: (() -> Unit)?) {
    AlertDialog(
        onDismissRequest = { onCancel?.invoke() },
        properties = DialogProperties(
            dismissOnBackPress = onCancel != null,
            dismissOnClickOutside = false,
        ),
        text = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(32.dp))
                Text(text = text, style = MaterialTheme.typography.bodyLarge)
            }
        },
        confirmButton = {
            if (onCancel != null) {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel)) }
            }
        },
    )
}
