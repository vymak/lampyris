package cz.vymak.lampyris.ui.transactions

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.LabelOff
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DonutLarge
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.BulkChange
import cz.vymak.lampyris.domain.BulkSkipReason
import cz.vymak.lampyris.domain.BulkStatus
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.ui.components.BannerTone
import cz.vymak.lampyris.ui.components.InfoBanner
import cz.vymak.lampyris.ui.components.errorMessage
import cz.vymak.lampyris.ui.editor.AutocompleteField
import cz.vymak.lampyris.ui.editor.BudgetField
import cz.vymak.lampyris.ui.editor.SuggestionItem
import cz.vymak.lampyris.ui.editor.TagsField
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.financeColors

internal fun bulkIcon(kind: BulkKind): ImageVector = when (kind) {
    BulkKind.CATEGORY -> Icons.Rounded.Category
    BulkKind.BUDGET -> Icons.Rounded.DonutLarge
    BulkKind.ADD_TAGS -> Icons.Rounded.Sell
    BulkKind.REMOVE_TAGS -> Icons.AutoMirrored.Rounded.LabelOff
    BulkKind.DELETE -> Icons.Rounded.DeleteOutline
}

@Composable
internal fun bulkLabel(kind: BulkKind): String = stringResource(
    when (kind) {
        BulkKind.CATEGORY -> R.string.tx_bulk_category
        BulkKind.BUDGET -> R.string.tx_bulk_budget
        BulkKind.ADD_TAGS -> R.string.tx_bulk_add_tags
        BulkKind.REMOVE_TAGS -> R.string.tx_bulk_remove_tags
        BulkKind.DELETE -> R.string.common_delete
    },
)

/** The callbacks of the dialog, so it can be previewed without a [BulkEditController]. */
internal class BulkEditActions(
    val onCategoryChange: (String) -> Unit = {},
    val onBudgetChange: (Suggestion?) -> Unit = {},
    val onTagInputChange: (String) -> Unit = {},
    val onTagInputCommit: () -> Unit = {},
    val onTagPick: (String) -> Unit = {},
    val onTagRemove: (String) -> Unit = {},
    val onRemovedTagToggle: (String) -> Unit = {},
    val onRun: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onDismiss: () -> Unit = {},
)

@Composable
internal fun BulkEditDialog(state: BulkEditState, controller: BulkEditController) {
    val actions = remember(controller) {
        BulkEditActions(
            onCategoryChange = controller::onCategoryChange,
            onBudgetChange = controller::onBudgetChange,
            onTagInputChange = controller::onTagInputChange,
            onTagInputCommit = controller::onTagInputCommit,
            onTagPick = controller::onTagPick,
            onTagRemove = controller::onTagRemove,
            onRemovedTagToggle = controller::onRemovedTagToggle,
            onRun = controller::run,
            onStop = controller::stop,
            onDismiss = controller::dismiss,
        )
    }
    BulkEditDialog(state, actions)
}

/**
 * The bulk edit dialog. One window for its three phases, so it does not blink when the phase changes: the value with
 * a sentence about what will happen (or the delete confirmation), the progress (only "Zastavit" ends it) and the
 * result with everything that was not applied and why.
 */
@Composable
internal fun BulkEditDialog(state: BulkEditState, actions: BulkEditActions) {
    val deleting = state.kind == BulkKind.DELETE
    val phase = state.phase
    val summary = (phase as? BulkPhase.Result)?.summary
    val danger = if (summary != null) summary.failed > 0 else deleting
    AlertDialog(
        // Back or an outside tap never ends a run.
        onDismissRequest = { if (phase !is BulkPhase.Running) actions.onDismiss() },
        icon = {
            Icon(
                imageVector = when {
                    summary == null -> bulkIcon(state.kind)
                    danger -> Icons.Rounded.ErrorOutline
                    else -> Icons.Rounded.TaskAlt
                },
                contentDescription = null,
                tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
            )
        },
        title = {
            Text(
                when {
                    summary != null && deleting -> stringResource(R.string.tx_bulk_delete_result_title)
                    summary != null -> stringResource(R.string.tx_bulk_result_title)
                    deleting -> stringResource(R.string.tx_bulk_delete_title, state.groups.size)
                    else -> bulkLabel(state.kind)
                },
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (phase) {
                    BulkPhase.Input -> if (deleting) {
                        if (state.hasParts) InfoBanner(text = stringResource(R.string.tx_bulk_delete_parts), tone = BannerTone.Warning)
                        Text(stringResource(R.string.tx_bulk_delete_text))
                        Text(stringResource(R.string.tx_bulk_delete_one_by_one))
                    } else {
                        InputContent(state, actions)
                    }
                    is BulkPhase.Running -> RunningContent(phase)
                    is BulkPhase.Result -> ResultContent(phase.summary, deleting)
                }
            }
        },
        confirmButton = {
            when (phase) {
                BulkPhase.Input -> if (deleting) {
                    TextButton(
                        onClick = actions.onRun,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) {
                        Text(stringResource(R.string.common_delete))
                    }
                } else {
                    TextButton(
                        onClick = actions.onRun,
                        enabled = state.change != null,
                        colors = if (state.isRemoval) {
                            ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        } else {
                            ButtonDefaults.textButtonColors()
                        },
                    ) {
                        // An empty field clears it in every transaction: the button must not just say "Apply".
                        Text(
                            stringResource(
                                when {
                                    !state.isRemoval -> R.string.common_apply
                                    state.kind == BulkKind.BUDGET -> R.string.tx_bulk_budget_remove
                                    else -> R.string.tx_bulk_category_remove
                                },
                            ),
                        )
                    }
                }
                is BulkPhase.Running -> TextButton(onClick = actions.onStop, enabled = !phase.stopping) {
                    Text(stringResource(R.string.tx_bulk_stop))
                }
                is BulkPhase.Result -> TextButton(onClick = actions.onDismiss) {
                    Text(stringResource(R.string.common_close))
                }
            }
        },
        dismissButton = if (phase == BulkPhase.Input) {
            { TextButton(onClick = actions.onDismiss) { Text(stringResource(R.string.common_cancel)) } }
        } else {
            null
        },
    )
}

// ---- Input ----

/** Suggestions shown at once in a dropdown. */
private const val MAX_SUGGESTIONS = 30

private fun matchingSuggestions(
    all: List<Suggestion>?,
    query: String,
    except: List<String> = emptyList(),
): List<SuggestionItem> = all.orEmpty().asSequence()
    .filter { it.name.contains(query.trim(), ignoreCase = true) }
    .filter { suggestion -> except.none { it.equals(suggestion.name, ignoreCase = true) } }
    .take(MAX_SUGGESTIONS)
    .map { SuggestionItem(id = it.id, name = it.name) }
    .toList()

@Composable
private fun InputContent(state: BulkEditState, actions: BulkEditActions) {
    when (state.kind) {
        BulkKind.CATEGORY -> AutocompleteField(
            value = state.categoryText,
            onValueChange = actions.onCategoryChange,
            label = stringResource(R.string.common_category),
            suggestions = remember(state.suggestions, state.categoryText) {
                matchingSuggestions(state.suggestions, state.categoryText)
            },
            onSuggestionPick = { actions.onCategoryChange(it.name) },
            onFocusChange = {},
            leadingIcon = Icons.Rounded.Category,
            suggestionIcon = Icons.Rounded.Category,
            supportingText = if (state.isNewCategory) stringResource(R.string.tx_bulk_new_category) else null,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Done,
            ),
        )
        BulkKind.BUDGET -> BudgetField(
            budgetId = state.budget?.id,
            budgetName = state.budget?.name,
            budgets = state.suggestions.orEmpty(),
            onSelect = actions.onBudgetChange,
            onOpen = {},
        )
        BulkKind.ADD_TAGS -> TagsField(
            tags = state.tags,
            input = state.tagInput,
            onInputChange = actions.onTagInputChange,
            onCommit = actions.onTagInputCommit,
            onRemove = actions.onTagRemove,
            suggestions = remember(state.suggestions, state.tagInput, state.tags) {
                matchingSuggestions(state.suggestions, state.tagInput, except = state.tags)
            },
            onSuggestionPick = { actions.onTagPick(it.name) },
            onFocusChange = {},
        )
        BulkKind.REMOVE_TAGS -> RemovedTagsInput(state, actions.onRemovedTagToggle)
        BulkKind.DELETE -> Unit
    }
    if (state.kind != BulkKind.REMOVE_TAGS || state.presentTags.isNotEmpty()) {
        InfoBanner(text = whatHappens(state), icon = Icons.Rounded.Info)
    }
    Text(text = stringResource(R.string.tx_bulk_one_by_one), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun RemovedTagsInput(state: BulkEditState, onToggle: (String) -> Unit) {
    if (state.presentTags.isEmpty()) {
        Text(stringResource(R.string.tx_bulk_remove_tags_none))
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        state.presentTags.forEach { tag ->
            val picked = tag in state.removedTags
            FilterChip(
                selected = picked,
                onClick = { onToggle(tag) },
                label = { Text(text = tag, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = {
                    Icon(
                        imageVector = if (picked) Icons.Rounded.Check else Icons.Rounded.Sell,
                        contentDescription = null,
                        modifier = Modifier.size(FilterChipDefaults.IconSize),
                    )
                },
            )
        }
    }
}

/** The sentence that says what "Použít" will do. */
@Composable
private fun whatHappens(state: BulkEditState): String {
    val count = state.groups.size
    val text = when (val change = state.change) {
        is BulkChange.SetCategory -> {
            val name = change.categoryName
            if (name != null) {
                stringResource(if (state.hasParts) R.string.tx_bulk_category_parts_text else R.string.tx_bulk_category_text, name, count)
            } else {
                stringResource(R.string.tx_bulk_category_remove_text, count)
            }
        }
        is BulkChange.SetBudget -> {
            val applicable = budgetApplicableCount(state.groups)
            val budget = state.budget
            val text = if (budget != null) {
                stringResource(R.string.tx_bulk_budget_text, budget.name, applicable, count)
            } else {
                stringResource(R.string.tx_bulk_budget_remove_text, applicable, count)
            }
            text + " " + stringResource(R.string.tx_bulk_budget_note)
        }
        is BulkChange.AddTags -> stringResource(R.string.tx_bulk_add_tags_text, quoted(change.tags), count)
        is BulkChange.RemoveTags -> stringResource(R.string.tx_bulk_remove_tags_text, quoted(change.tags), count)
        // Reconciling has its own screen (ui/reconcile), never this dialog.
        is BulkChange.SetReconciled, null -> stringResource(
            if (state.kind == BulkKind.REMOVE_TAGS) R.string.tx_bulk_remove_tags_pick else R.string.tx_bulk_tags_empty,
        )
    }
    return if (state.hasParts && state.change != null) text + " " + stringResource(R.string.tx_bulk_parts_note) else text
}

@Composable
private fun quoted(tags: List<String>): String =
    tags.map { stringResource(R.string.tx_bulk_quoted_tag, it) }.joinToString(", ")

// ---- Progress and result ----

@Composable
private fun RunningContent(phase: BulkPhase.Running) {
    val text = stringResource(R.string.tx_bulk_progress, phase.finished, phase.total)
    LinearProgressIndicator(
        progress = { if (phase.total > 0) phase.finished.toFloat() / phase.total else 0f },
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = text },
    )
    Text(text = text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    if (phase.stopping) Text(stringResource(R.string.tx_bulk_stopping))
}

@Composable
private fun ResultContent(summary: BulkSummary, deleting: Boolean) {
    val neutral = MaterialTheme.colorScheme.onSurface
    val lines: List<Triple<Int, Int, Color>> = listOf(
        Triple(
            if (deleting) R.string.tx_bulk_result_deleted else R.string.tx_bulk_result_done,
            summary.done,
            MaterialTheme.financeColors.income,
        ),
        Triple(R.string.tx_bulk_result_unchanged, summary.unchanged, neutral),
        Triple(R.string.tx_bulk_result_skipped, summary.skipped, neutral),
        Triple(R.string.tx_bulk_result_failed, summary.failed, MaterialTheme.colorScheme.error),
        Triple(R.string.tx_bulk_result_cancelled, summary.cancelled, neutral),
    )
    Column(
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        lines.forEachIndexed { index, (text, count, color) ->
            if (index == 0 || count > 0) {
                Text(text = stringResource(text, count), style = MaterialTheme.typography.bodyLarge, color = color)
            }
        }
    }
    if (summary.problems.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.tx_bulk_result_problems),
                style = MaterialTheme.typography.titleSmall,
                color = neutral,
                modifier = Modifier.semantics { heading() },
            )
            summary.problems.forEach { ProblemRow(it) }
        }
    }
    if (summary.keepSelected.isNotEmpty()) {
        Text(text = stringResource(R.string.tx_bulk_result_kept_selected), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ProblemRow(problem: BulkProblem) {
    val failed = problem.status == BulkStatus.FAILED
    val reason = problemText(problem)
    Row(modifier = Modifier.semantics(mergeDescendants = true) {}) {
        Icon(
            imageVector = if (failed) Icons.Rounded.ErrorOutline else Icons.Rounded.Info,
            contentDescription = null,
            tint = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(top = 1.dp)
                .size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(problem.title) }
                append(": ")
                append(reason)
            },
        )
    }
}

@Composable
private fun problemText(problem: BulkProblem): String = when (problem.status) {
    BulkStatus.CANCELLED -> stringResource(R.string.tx_bulk_reason_cancelled)
    BulkStatus.SKIPPED -> stringResource(
        if (problem.reason == BulkSkipReason.ALREADY_DELETED) {
            R.string.tx_bulk_reason_already_deleted
        } else {
            R.string.tx_bulk_reason_no_withdrawal
        },
    )
    else -> errorMessage(problem.error ?: IllegalStateException())
}

// ---- Previews ----

@Preview(name = "Category")
@Composable
private fun BulkCategoryPreview() {
    LampyrisTheme(dynamicColor = false) {
        BulkEditDialog(
            BulkEditState(BulkKind.CATEGORY, previewGroups(), suggestions = emptyList(), categoryText = "Domácnost"),
            BulkEditActions(),
        )
    }
}

@Preview(name = "Result")
@Composable
private fun BulkResultPreview() {
    val problems = listOf(
        BulkProblem("38", "Netflix", BulkStatus.FAILED, error = FireflyException.Server(500, "error")),
        BulkProblem("39", "Spoření", BulkStatus.SKIPPED, BulkSkipReason.NO_WITHDRAWAL),
    )
    LampyrisTheme(dynamicColor = false) {
        BulkEditDialog(
            BulkEditState(
                kind = BulkKind.BUDGET,
                groups = previewGroups(),
                phase = BulkPhase.Result(
                    BulkSummary(done = 4, skipped = 1, failed = 1, problems = problems, keepSelected = setOf("38")),
                ),
            ),
            BulkEditActions(),
        )
    }
}
