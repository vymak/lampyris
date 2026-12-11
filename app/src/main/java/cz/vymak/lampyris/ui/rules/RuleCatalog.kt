package cz.vymak.lampyris.ui.rules

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.automirrored.rounded.ShortText
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import cz.vymak.lampyris.R

/*
 * Catalogue of Firefly III v6.7.15 rule triggers and actions (docs/API_MANAGEMENT_NOTES.md, sections 3 and 4).
 *
 * Only the 144 canonical trigger keys (the list the web UI offers, without the internal `user_action`) and the 23
 * action keys are offered for new conditions and actions. Keys coming from the server that are not in the catalogue
 * (aliases such as `amount_exactly`, or keys of a newer server) are never dropped: the editor shows them with their
 * raw key as the label and sends them back unchanged.
 */

/** What kind of value a trigger or an action takes; picks the input (keyboard, autocomplete, date picker). */
enum class RuleValueKind {
    /** No value: triggers send "true", actions send "". */
    NONE,
    TEXT,

    /** Positive decimal number, sent with a dot ("125.50"). */
    AMOUNT,

    /** YYYY-MM-DD; triggers also accept the server's keywords and relative dates (today, -1m, 2026-xx-xx). */
    DATE,

    /** Account name, suggested through the account autocomplete. */
    ACCOUNT,
    CATEGORY,
    BUDGET,
    TAG,

    /** Subscription (formerly bill) name. */
    SUBSCRIPTION,

    /** Currency code (CZK) or name. */
    CURRENCY,

    /** withdrawal, deposit, transfer, ... (lowercase English, as the server expects). */
    TRANSACTION_TYPE,
    PIGGY_BANK,

    /** Numeric id; some triggers accept a comma separated list. */
    ID,
}

/** Group of the picker; shared by triggers and actions. */
enum class RuleCategory(@StringRes val labelRes: Int, val icon: ImageVector) {
    DESCRIPTION(R.string.rules_category_description, Icons.AutoMirrored.Rounded.ShortText),
    AMOUNT(R.string.rules_category_amount, Icons.Rounded.Payments),
    ACCOUNTS(R.string.rules_category_accounts, Icons.Rounded.AccountBalance),
    DATE(R.string.rules_category_date, Icons.Rounded.Event),
    CATEGORY_BUDGET(R.string.rules_category_category_budget, Icons.Rounded.Category),
    TAGS(R.string.rules_category_tags, Icons.Rounded.Sell),
    NOTES(R.string.rules_category_notes, Icons.AutoMirrored.Rounded.Notes),
    SUBSCRIPTION(R.string.rules_category_subscription, Icons.Rounded.EventRepeat),
    ATTACHMENTS(R.string.rules_category_attachments, Icons.Rounded.AttachFile),
    TYPE(R.string.rules_category_type, Icons.Rounded.SwapHoriz),
    PIGGY_BANK(R.string.rules_category_piggy_bank, Icons.Rounded.Savings),
    OTHER(R.string.rules_category_other, Icons.Rounded.MoreHoriz),
}

/** A condition type ("description_contains"). */
@Immutable
data class RuleTriggerSpec(
    val key: String,
    @StringRes val labelRes: Int,
    val category: RuleCategory,
    val kind: RuleValueKind,
)

/** An action type ("set_category"). [summaryRes] is the short form for rule summaries ("kategorie %1$s"). */
@Immutable
data class RuleActionSpec(
    val key: String,
    @StringRes val labelRes: Int,
    @StringRes val summaryRes: Int,
    val category: RuleCategory,
    val kind: RuleValueKind,
    /** The value may be left empty (convert_withdrawal / convert_deposit: named after the original account). */
    val valueOptional: Boolean = false,
    /** API display types offered by the account autocomplete for [RuleValueKind.ACCOUNT]. */
    val accountTypes: List<String> = emptyList(),
    /** The action deletes data (delete_transaction): the UI warns before applying it. */
    val destructive: Boolean = false,
)

object RuleCatalog {

    /** Value of a trigger without a value (also when negated). */
    const val NO_VALUE_TRIGGER: String = "true"

    /** Value of an action without a value; the key must still be sent. */
    const val NO_VALUE_ACTION: String = ""

    /** Trigger and action values are varchar(255) in the database. */
    const val MAX_VALUE_LENGTH: Int = 255

    /** Rule and rule group titles (server validation max:100). */
    const val MAX_TITLE_LENGTH: Int = 100

    const val MAX_DESCRIPTION_LENGTH: Int = 32768

    /** The action key that deletes transactions. */
    const val DELETE_TRANSACTION: String = "delete_transaction"

    /** Account autocomplete types for account-name triggers (any account). */
    val ALL_ACCOUNT_TYPES: List<String> =
        listOf("Asset account", "Expense account", "Revenue account", "Loan", "Debt", "Mortgage")

    /** Values of the transaction_type trigger (ucfirst(value) must be a Firefly III transaction type). */
    val TRANSACTION_TYPE_VALUES: List<String> =
        listOf("withdrawal", "deposit", "transfer", "opening balance", "reconciliation", "liability credit")

    /** Id triggers that accept exactly one id (the others accept a comma separated list). */
    val SINGLE_ID_TRIGGERS: Set<String> = setOf("source_account_id", "destination_account_id", "recurrence_id")

    /** The 144 canonical trigger keys of Firefly III v6.7.15 (the web UI list), in picker order. */
    val triggers: List<RuleTriggerSpec> = listOf(
        RuleTriggerSpec("reconciled", R.string.rules_trigger_reconciled, RuleCategory.TYPE, RuleValueKind.NONE),
        RuleTriggerSpec("has_attachments", R.string.rules_trigger_has_attachments, RuleCategory.ATTACHMENTS, RuleValueKind.NONE),
        RuleTriggerSpec("has_no_attachments", R.string.rules_trigger_has_no_attachments, RuleCategory.ATTACHMENTS, RuleValueKind.NONE),
        RuleTriggerSpec("has_any_category", R.string.rules_trigger_has_any_category, RuleCategory.CATEGORY_BUDGET, RuleValueKind.NONE),
        RuleTriggerSpec("has_no_category", R.string.rules_trigger_has_no_category, RuleCategory.CATEGORY_BUDGET, RuleValueKind.NONE),
        RuleTriggerSpec("has_any_budget", R.string.rules_trigger_has_any_budget, RuleCategory.CATEGORY_BUDGET, RuleValueKind.NONE),
        RuleTriggerSpec("has_no_budget", R.string.rules_trigger_has_no_budget, RuleCategory.CATEGORY_BUDGET, RuleValueKind.NONE),
        RuleTriggerSpec("has_any_bill", R.string.rules_trigger_has_any_bill, RuleCategory.SUBSCRIPTION, RuleValueKind.NONE),
        RuleTriggerSpec("has_no_bill", R.string.rules_trigger_has_no_bill, RuleCategory.SUBSCRIPTION, RuleValueKind.NONE),
        RuleTriggerSpec("has_any_tag", R.string.rules_trigger_has_any_tag, RuleCategory.TAGS, RuleValueKind.NONE),
        RuleTriggerSpec("has_no_tag", R.string.rules_trigger_has_no_tag, RuleCategory.TAGS, RuleValueKind.NONE),
        RuleTriggerSpec("any_notes", R.string.rules_trigger_any_notes, RuleCategory.NOTES, RuleValueKind.NONE),
        RuleTriggerSpec("no_notes", R.string.rules_trigger_no_notes, RuleCategory.NOTES, RuleValueKind.NONE),
        RuleTriggerSpec("any_external_url", R.string.rules_trigger_any_external_url, RuleCategory.OTHER, RuleValueKind.NONE),
        RuleTriggerSpec("no_external_url", R.string.rules_trigger_no_external_url, RuleCategory.OTHER, RuleValueKind.NONE),
        RuleTriggerSpec("any_external_id", R.string.rules_trigger_any_external_id, RuleCategory.OTHER, RuleValueKind.NONE),
        RuleTriggerSpec("no_external_id", R.string.rules_trigger_no_external_id, RuleCategory.OTHER, RuleValueKind.NONE),
        RuleTriggerSpec("source_is_cash", R.string.rules_trigger_source_is_cash, RuleCategory.ACCOUNTS, RuleValueKind.NONE),
        RuleTriggerSpec("destination_is_cash", R.string.rules_trigger_destination_is_cash, RuleCategory.ACCOUNTS, RuleValueKind.NONE),
        RuleTriggerSpec("account_is_cash", R.string.rules_trigger_account_is_cash, RuleCategory.ACCOUNTS, RuleValueKind.NONE),
        RuleTriggerSpec("has_foreign_amount", R.string.rules_trigger_has_foreign_amount, RuleCategory.AMOUNT, RuleValueKind.NONE),
        RuleTriggerSpec("exists", R.string.rules_trigger_exists, RuleCategory.TYPE, RuleValueKind.NONE),
        RuleTriggerSpec("description_is", R.string.rules_trigger_description_is, RuleCategory.DESCRIPTION, RuleValueKind.TEXT),
        RuleTriggerSpec("description_contains", R.string.rules_trigger_description_contains, RuleCategory.DESCRIPTION, RuleValueKind.TEXT),
        RuleTriggerSpec("description_starts", R.string.rules_trigger_description_starts, RuleCategory.DESCRIPTION, RuleValueKind.TEXT),
        RuleTriggerSpec("description_ends", R.string.rules_trigger_description_ends, RuleCategory.DESCRIPTION, RuleValueKind.TEXT),
        RuleTriggerSpec("notes_is", R.string.rules_trigger_notes_is, RuleCategory.NOTES, RuleValueKind.TEXT),
        RuleTriggerSpec("notes_contains", R.string.rules_trigger_notes_contains, RuleCategory.NOTES, RuleValueKind.TEXT),
        RuleTriggerSpec("notes_starts", R.string.rules_trigger_notes_starts, RuleCategory.NOTES, RuleValueKind.TEXT),
        RuleTriggerSpec("notes_ends", R.string.rules_trigger_notes_ends, RuleCategory.NOTES, RuleValueKind.TEXT),
        RuleTriggerSpec("source_account_is", R.string.rules_trigger_source_account_is, RuleCategory.ACCOUNTS, RuleValueKind.ACCOUNT),
        RuleTriggerSpec("source_account_contains", R.string.rules_trigger_source_account_contains, RuleCategory.ACCOUNTS, RuleValueKind.TEXT),
        RuleTriggerSpec("source_account_starts", R.string.rules_trigger_source_account_starts, RuleCategory.ACCOUNTS, RuleValueKind.TEXT),
        RuleTriggerSpec("source_account_ends", R.string.rules_trigger_source_account_ends, RuleCategory.ACCOUNTS, RuleValueKind.TEXT),
        RuleTriggerSpec("destination_account_is", R.string.rules_trigger_destination_account_is, RuleCategory.ACCOUNTS, RuleValueKind.ACCOUNT),
        RuleTriggerSpec("destination_account_contains", R.string.rules_trigger_destination_account_contains, RuleCategory.ACCOUNTS, RuleValueKind.TEXT),
        RuleTriggerSpec("destination_account_starts", R.string.rules_trigger_destination_account_starts, RuleCategory.ACCOUNTS, RuleValueKind.TEXT),
        RuleTriggerSpec("destination_account_ends", R.string.rules_trigger_destination_account_ends, RuleCategory.ACCOUNTS, RuleValueKind.TEXT),
        RuleTriggerSpec("account_is", R.string.rules_trigger_account_is, RuleCategory.ACCOUNTS, RuleValueKind.ACCOUNT),
        RuleTriggerSpec("account_contains", R.string.rules_trigger_account_contains, RuleCategory.ACCOUNTS, RuleValueKind.TEXT),
        RuleTriggerSpec("account_starts", R.string.rules_trigger_account_starts, RuleCategory.ACCOUNTS, RuleValueKind.TEXT),
        RuleTriggerSpec("account_ends", R.string.rules_trigger_account_ends, RuleCategory.ACCOUNTS, RuleValueKind.TEXT),
        RuleTriggerSpec("source_account_nr_is", R.string.rules_trigger_source_account_nr_is, RuleCategory.ACCOUNTS, RuleValueKind.TEXT),
        RuleTriggerSpec("source_account_nr_contains", R.string.rules_trigger_source_account_nr_contains, RuleCategory.ACCOUNTS, RuleValueKind.TEXT),
        RuleTriggerSpec("source_account_nr_starts", R.string.rules_trigger_source_account_nr_starts, RuleCategory.ACCOUNTS, RuleValueKind.TEXT),
        RuleTriggerSpec("source_account_nr_ends", R.string.rules_trigger_source_account_nr_ends, RuleCategory.ACCOUNTS, RuleValueKind.TEXT),
        RuleTriggerSpec("destination_account_nr_is", R.string.rules_trigger_destination_account_nr_is, RuleCategory.ACCOUNTS, RuleValueKind.TEXT),
        RuleTriggerSpec("destination_account_nr_contains", R.string.rules_trigger_destination_account_nr_contains, RuleCategory.ACCOUNTS, RuleValueKind.TEXT),
        RuleTriggerSpec("destination_account_nr_starts", R.string.rules_trigger_destination_account_nr_starts, RuleCategory.ACCOUNTS, RuleValueKind.TEXT),
        RuleTriggerSpec("destination_account_nr_ends", R.string.rules_trigger_destination_account_nr_ends, RuleCategory.ACCOUNTS, RuleValueKind.TEXT),
        RuleTriggerSpec("account_nr_is", R.string.rules_trigger_account_nr_is, RuleCategory.ACCOUNTS, RuleValueKind.TEXT),
        RuleTriggerSpec("account_nr_contains", R.string.rules_trigger_account_nr_contains, RuleCategory.ACCOUNTS, RuleValueKind.TEXT),
        RuleTriggerSpec("account_nr_starts", R.string.rules_trigger_account_nr_starts, RuleCategory.ACCOUNTS, RuleValueKind.TEXT),
        RuleTriggerSpec("account_nr_ends", R.string.rules_trigger_account_nr_ends, RuleCategory.ACCOUNTS, RuleValueKind.TEXT),
        RuleTriggerSpec("category_is", R.string.rules_trigger_category_is, RuleCategory.CATEGORY_BUDGET, RuleValueKind.CATEGORY),
        RuleTriggerSpec("category_contains", R.string.rules_trigger_category_contains, RuleCategory.CATEGORY_BUDGET, RuleValueKind.TEXT),
        RuleTriggerSpec("category_starts", R.string.rules_trigger_category_starts, RuleCategory.CATEGORY_BUDGET, RuleValueKind.TEXT),
        RuleTriggerSpec("category_ends", R.string.rules_trigger_category_ends, RuleCategory.CATEGORY_BUDGET, RuleValueKind.TEXT),
        RuleTriggerSpec("budget_is", R.string.rules_trigger_budget_is, RuleCategory.CATEGORY_BUDGET, RuleValueKind.BUDGET),
        RuleTriggerSpec("budget_contains", R.string.rules_trigger_budget_contains, RuleCategory.CATEGORY_BUDGET, RuleValueKind.TEXT),
        RuleTriggerSpec("budget_starts", R.string.rules_trigger_budget_starts, RuleCategory.CATEGORY_BUDGET, RuleValueKind.TEXT),
        RuleTriggerSpec("budget_ends", R.string.rules_trigger_budget_ends, RuleCategory.CATEGORY_BUDGET, RuleValueKind.TEXT),
        RuleTriggerSpec("bill_is", R.string.rules_trigger_bill_is, RuleCategory.SUBSCRIPTION, RuleValueKind.SUBSCRIPTION),
        RuleTriggerSpec("bill_contains", R.string.rules_trigger_bill_contains, RuleCategory.SUBSCRIPTION, RuleValueKind.TEXT),
        RuleTriggerSpec("bill_starts", R.string.rules_trigger_bill_starts, RuleCategory.SUBSCRIPTION, RuleValueKind.TEXT),
        RuleTriggerSpec("bill_ends", R.string.rules_trigger_bill_ends, RuleCategory.SUBSCRIPTION, RuleValueKind.TEXT),
        RuleTriggerSpec("tag_is", R.string.rules_trigger_tag_is, RuleCategory.TAGS, RuleValueKind.TAG),
        RuleTriggerSpec("tag_contains", R.string.rules_trigger_tag_contains, RuleCategory.TAGS, RuleValueKind.TEXT),
        RuleTriggerSpec("tag_starts", R.string.rules_trigger_tag_starts, RuleCategory.TAGS, RuleValueKind.TEXT),
        RuleTriggerSpec("tag_ends", R.string.rules_trigger_tag_ends, RuleCategory.TAGS, RuleValueKind.TEXT),
        RuleTriggerSpec("external_id_is", R.string.rules_trigger_external_id_is, RuleCategory.OTHER, RuleValueKind.TEXT),
        RuleTriggerSpec("external_id_contains", R.string.rules_trigger_external_id_contains, RuleCategory.OTHER, RuleValueKind.TEXT),
        RuleTriggerSpec("external_id_starts", R.string.rules_trigger_external_id_starts, RuleCategory.OTHER, RuleValueKind.TEXT),
        RuleTriggerSpec("external_id_ends", R.string.rules_trigger_external_id_ends, RuleCategory.OTHER, RuleValueKind.TEXT),
        RuleTriggerSpec("internal_reference_is", R.string.rules_trigger_internal_reference_is, RuleCategory.OTHER, RuleValueKind.TEXT),
        RuleTriggerSpec("internal_reference_contains", R.string.rules_trigger_internal_reference_contains, RuleCategory.OTHER, RuleValueKind.TEXT),
        RuleTriggerSpec("internal_reference_starts", R.string.rules_trigger_internal_reference_starts, RuleCategory.OTHER, RuleValueKind.TEXT),
        RuleTriggerSpec("internal_reference_ends", R.string.rules_trigger_internal_reference_ends, RuleCategory.OTHER, RuleValueKind.TEXT),
        RuleTriggerSpec("external_url_is", R.string.rules_trigger_external_url_is, RuleCategory.OTHER, RuleValueKind.TEXT),
        RuleTriggerSpec("external_url_contains", R.string.rules_trigger_external_url_contains, RuleCategory.OTHER, RuleValueKind.TEXT),
        RuleTriggerSpec("external_url_starts", R.string.rules_trigger_external_url_starts, RuleCategory.OTHER, RuleValueKind.TEXT),
        RuleTriggerSpec("external_url_ends", R.string.rules_trigger_external_url_ends, RuleCategory.OTHER, RuleValueKind.TEXT),
        RuleTriggerSpec("attachment_name_is", R.string.rules_trigger_attachment_name_is, RuleCategory.ATTACHMENTS, RuleValueKind.TEXT),
        RuleTriggerSpec("attachment_name_contains", R.string.rules_trigger_attachment_name_contains, RuleCategory.ATTACHMENTS, RuleValueKind.TEXT),
        RuleTriggerSpec("attachment_name_starts", R.string.rules_trigger_attachment_name_starts, RuleCategory.ATTACHMENTS, RuleValueKind.TEXT),
        RuleTriggerSpec("attachment_name_ends", R.string.rules_trigger_attachment_name_ends, RuleCategory.ATTACHMENTS, RuleValueKind.TEXT),
        RuleTriggerSpec("attachment_notes_are", R.string.rules_trigger_attachment_notes_are, RuleCategory.ATTACHMENTS, RuleValueKind.TEXT),
        RuleTriggerSpec("attachment_notes_contains", R.string.rules_trigger_attachment_notes_contains, RuleCategory.ATTACHMENTS, RuleValueKind.TEXT),
        RuleTriggerSpec("attachment_notes_starts", R.string.rules_trigger_attachment_notes_starts, RuleCategory.ATTACHMENTS, RuleValueKind.TEXT),
        RuleTriggerSpec("attachment_notes_ends", R.string.rules_trigger_attachment_notes_ends, RuleCategory.ATTACHMENTS, RuleValueKind.TEXT),
        RuleTriggerSpec("tag_is_not", R.string.rules_trigger_tag_is_not, RuleCategory.TAGS, RuleValueKind.TAG),
        RuleTriggerSpec("account_id", R.string.rules_trigger_account_id, RuleCategory.ACCOUNTS, RuleValueKind.ID),
        RuleTriggerSpec("source_account_id", R.string.rules_trigger_source_account_id, RuleCategory.ACCOUNTS, RuleValueKind.ID),
        RuleTriggerSpec("destination_account_id", R.string.rules_trigger_destination_account_id, RuleCategory.ACCOUNTS, RuleValueKind.ID),
        RuleTriggerSpec("id", R.string.rules_trigger_id, RuleCategory.OTHER, RuleValueKind.ID),
        RuleTriggerSpec("journal_id", R.string.rules_trigger_journal_id, RuleCategory.OTHER, RuleValueKind.ID),
        RuleTriggerSpec("recurrence_id", R.string.rules_trigger_recurrence_id, RuleCategory.OTHER, RuleValueKind.ID),
        RuleTriggerSpec("transaction_type", R.string.rules_trigger_transaction_type, RuleCategory.TYPE, RuleValueKind.TRANSACTION_TYPE),
        RuleTriggerSpec("currency_is", R.string.rules_trigger_currency_is, RuleCategory.AMOUNT, RuleValueKind.CURRENCY),
        RuleTriggerSpec("foreign_currency_is", R.string.rules_trigger_foreign_currency_is, RuleCategory.AMOUNT, RuleValueKind.CURRENCY),
        RuleTriggerSpec("sepa_ct_is", R.string.rules_trigger_sepa_ct_is, RuleCategory.OTHER, RuleValueKind.TEXT),
        RuleTriggerSpec("date_on", R.string.rules_trigger_date_on, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("date_before", R.string.rules_trigger_date_before, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("date_after", R.string.rules_trigger_date_after, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("interest_date_on", R.string.rules_trigger_interest_date_on, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("interest_date_before", R.string.rules_trigger_interest_date_before, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("interest_date_after", R.string.rules_trigger_interest_date_after, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("book_date_on", R.string.rules_trigger_book_date_on, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("book_date_before", R.string.rules_trigger_book_date_before, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("book_date_after", R.string.rules_trigger_book_date_after, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("process_date_on", R.string.rules_trigger_process_date_on, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("process_date_before", R.string.rules_trigger_process_date_before, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("process_date_after", R.string.rules_trigger_process_date_after, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("due_date_on", R.string.rules_trigger_due_date_on, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("due_date_before", R.string.rules_trigger_due_date_before, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("due_date_after", R.string.rules_trigger_due_date_after, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("payment_date_on", R.string.rules_trigger_payment_date_on, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("payment_date_before", R.string.rules_trigger_payment_date_before, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("payment_date_after", R.string.rules_trigger_payment_date_after, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("invoice_date_on", R.string.rules_trigger_invoice_date_on, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("invoice_date_before", R.string.rules_trigger_invoice_date_before, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("invoice_date_after", R.string.rules_trigger_invoice_date_after, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("created_at_on", R.string.rules_trigger_created_at_on, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("created_at_before", R.string.rules_trigger_created_at_before, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("created_at_after", R.string.rules_trigger_created_at_after, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("updated_at_on", R.string.rules_trigger_updated_at_on, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("updated_at_before", R.string.rules_trigger_updated_at_before, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("updated_at_after", R.string.rules_trigger_updated_at_after, RuleCategory.DATE, RuleValueKind.DATE),
        RuleTriggerSpec("amount_is", R.string.rules_trigger_amount_is, RuleCategory.AMOUNT, RuleValueKind.AMOUNT),
        RuleTriggerSpec("amount_less", R.string.rules_trigger_amount_less, RuleCategory.AMOUNT, RuleValueKind.AMOUNT),
        RuleTriggerSpec("amount_more", R.string.rules_trigger_amount_more, RuleCategory.AMOUNT, RuleValueKind.AMOUNT),
        RuleTriggerSpec("foreign_amount_is", R.string.rules_trigger_foreign_amount_is, RuleCategory.AMOUNT, RuleValueKind.AMOUNT),
        RuleTriggerSpec("foreign_amount_less", R.string.rules_trigger_foreign_amount_less, RuleCategory.AMOUNT, RuleValueKind.AMOUNT),
        RuleTriggerSpec("foreign_amount_more", R.string.rules_trigger_foreign_amount_more, RuleCategory.AMOUNT, RuleValueKind.AMOUNT),
        RuleTriggerSpec("source_balance_gte", R.string.rules_trigger_source_balance_gte, RuleCategory.AMOUNT, RuleValueKind.AMOUNT),
        RuleTriggerSpec("source_balance_gt", R.string.rules_trigger_source_balance_gt, RuleCategory.AMOUNT, RuleValueKind.AMOUNT),
        RuleTriggerSpec("source_balance_lte", R.string.rules_trigger_source_balance_lte, RuleCategory.AMOUNT, RuleValueKind.AMOUNT),
        RuleTriggerSpec("source_balance_lt", R.string.rules_trigger_source_balance_lt, RuleCategory.AMOUNT, RuleValueKind.AMOUNT),
        RuleTriggerSpec("source_balance_is", R.string.rules_trigger_source_balance_is, RuleCategory.AMOUNT, RuleValueKind.AMOUNT),
        RuleTriggerSpec("destination_balance_gte", R.string.rules_trigger_destination_balance_gte, RuleCategory.AMOUNT, RuleValueKind.AMOUNT),
        RuleTriggerSpec("destination_balance_gt", R.string.rules_trigger_destination_balance_gt, RuleCategory.AMOUNT, RuleValueKind.AMOUNT),
        RuleTriggerSpec("destination_balance_lte", R.string.rules_trigger_destination_balance_lte, RuleCategory.AMOUNT, RuleValueKind.AMOUNT),
        RuleTriggerSpec("destination_balance_lt", R.string.rules_trigger_destination_balance_lt, RuleCategory.AMOUNT, RuleValueKind.AMOUNT),
        RuleTriggerSpec("destination_balance_is", R.string.rules_trigger_destination_balance_is, RuleCategory.AMOUNT, RuleValueKind.AMOUNT),
    )

    /** The 23 action keys of Firefly III v6.7.15 (config/firefly.php rule-actions). */
    val actions: List<RuleActionSpec> = listOf(
        RuleActionSpec("set_category", R.string.rules_action_set_category, R.string.rules_action_summary_set_category, RuleCategory.CATEGORY_BUDGET, RuleValueKind.CATEGORY),
        RuleActionSpec("clear_category", R.string.rules_action_clear_category, R.string.rules_action_summary_clear_category, RuleCategory.CATEGORY_BUDGET, RuleValueKind.NONE),
        RuleActionSpec("set_budget", R.string.rules_action_set_budget, R.string.rules_action_summary_set_budget, RuleCategory.CATEGORY_BUDGET, RuleValueKind.BUDGET),
        RuleActionSpec("clear_budget", R.string.rules_action_clear_budget, R.string.rules_action_summary_clear_budget, RuleCategory.CATEGORY_BUDGET, RuleValueKind.NONE),
        RuleActionSpec("add_tag", R.string.rules_action_add_tag, R.string.rules_action_summary_add_tag, RuleCategory.TAGS, RuleValueKind.TAG),
        RuleActionSpec("remove_tag", R.string.rules_action_remove_tag, R.string.rules_action_summary_remove_tag, RuleCategory.TAGS, RuleValueKind.TAG),
        RuleActionSpec("remove_all_tags", R.string.rules_action_remove_all_tags, R.string.rules_action_summary_remove_all_tags, RuleCategory.TAGS, RuleValueKind.NONE),
        RuleActionSpec("set_description", R.string.rules_action_set_description, R.string.rules_action_summary_set_description, RuleCategory.DESCRIPTION, RuleValueKind.TEXT),
        RuleActionSpec("set_source_account", R.string.rules_action_set_source_account, R.string.rules_action_summary_set_source_account, RuleCategory.ACCOUNTS, RuleValueKind.ACCOUNT, accountTypes = listOf("Asset account", "Revenue account", "Loan", "Debt", "Mortgage")),
        RuleActionSpec("set_destination_account", R.string.rules_action_set_destination_account, R.string.rules_action_summary_set_destination_account, RuleCategory.ACCOUNTS, RuleValueKind.ACCOUNT, accountTypes = listOf("Asset account", "Expense account", "Loan", "Debt", "Mortgage")),
        RuleActionSpec("set_source_to_cash", R.string.rules_action_set_source_to_cash, R.string.rules_action_summary_set_source_to_cash, RuleCategory.ACCOUNTS, RuleValueKind.NONE),
        RuleActionSpec("set_destination_to_cash", R.string.rules_action_set_destination_to_cash, R.string.rules_action_summary_set_destination_to_cash, RuleCategory.ACCOUNTS, RuleValueKind.NONE),
        RuleActionSpec("switch_accounts", R.string.rules_action_switch_accounts, R.string.rules_action_summary_switch_accounts, RuleCategory.ACCOUNTS, RuleValueKind.NONE),
        RuleActionSpec("set_notes", R.string.rules_action_set_notes, R.string.rules_action_summary_set_notes, RuleCategory.NOTES, RuleValueKind.TEXT),
        RuleActionSpec("clear_notes", R.string.rules_action_clear_notes, R.string.rules_action_summary_clear_notes, RuleCategory.NOTES, RuleValueKind.NONE),
        RuleActionSpec("link_to_bill", R.string.rules_action_link_to_bill, R.string.rules_action_summary_link_to_bill, RuleCategory.SUBSCRIPTION, RuleValueKind.SUBSCRIPTION),
        RuleActionSpec("convert_withdrawal", R.string.rules_action_convert_withdrawal, R.string.rules_action_summary_convert_withdrawal, RuleCategory.TYPE, RuleValueKind.ACCOUNT, valueOptional = true, accountTypes = listOf("Expense account")),
        RuleActionSpec("convert_deposit", R.string.rules_action_convert_deposit, R.string.rules_action_summary_convert_deposit, RuleCategory.TYPE, RuleValueKind.ACCOUNT, valueOptional = true, accountTypes = listOf("Revenue account")),
        RuleActionSpec("convert_transfer", R.string.rules_action_convert_transfer, R.string.rules_action_summary_convert_transfer, RuleCategory.TYPE, RuleValueKind.ACCOUNT, accountTypes = listOf("Asset account", "Loan", "Debt", "Mortgage")),
        RuleActionSpec("set_amount", R.string.rules_action_set_amount, R.string.rules_action_summary_set_amount, RuleCategory.AMOUNT, RuleValueKind.AMOUNT),
        RuleActionSpec("set_transaction_date", R.string.rules_action_set_transaction_date, R.string.rules_action_summary_set_transaction_date, RuleCategory.DATE, RuleValueKind.DATE),
        RuleActionSpec("update_piggy", R.string.rules_action_update_piggy, R.string.rules_action_summary_update_piggy, RuleCategory.PIGGY_BANK, RuleValueKind.PIGGY_BANK),
        RuleActionSpec("delete_transaction", R.string.rules_action_delete_transaction, R.string.rules_action_summary_delete_transaction, RuleCategory.OTHER, RuleValueKind.NONE, destructive = true),
    )

    private val triggerByKey: Map<String, RuleTriggerSpec> = triggers.associateBy { it.key }
    private val actionByKey: Map<String, RuleActionSpec> = actions.associateBy { it.key }

    /** Triggers in picker order: by category, valued ones before the ones without a value. */
    val triggersForPicker: List<RuleTriggerSpec> =
        triggers.sortedWith(compareBy<RuleTriggerSpec>({ it.category.ordinal }, { it.kind == RuleValueKind.NONE }))

    /** Actions in picker order: by category, then catalogue order. */
    val actionsForPicker: List<RuleActionSpec> = actions.sortedBy { it.category.ordinal }

    /** The catalogue entry of a canonical trigger key, or null for an alias or an unknown key. */
    fun trigger(key: String): RuleTriggerSpec? = triggerByKey[key]

    fun action(key: String): RuleActionSpec? = actionByKey[key]

    /** The value a newly added trigger starts with. */
    fun initialTriggerValue(spec: RuleTriggerSpec): String =
        if (spec.kind == RuleValueKind.NONE) NO_VALUE_TRIGGER else ""
}

/** Czech label of a trigger key; the raw key for keys the app does not know. */
@Composable
fun triggerLabel(key: String): String = RuleCatalog.trigger(key)?.let { stringResource(it.labelRes) } ?: key

/** Czech label of an action key; the raw key for keys the app does not know. */
@Composable
fun actionLabel(key: String): String = RuleCatalog.action(key)?.let { stringResource(it.labelRes) } ?: key

fun triggerLabel(resources: Resources, key: String): String =
    RuleCatalog.trigger(key)?.let { resources.getString(it.labelRes) } ?: key

fun actionLabel(resources: Resources, key: String): String =
    RuleCatalog.action(key)?.let { resources.getString(it.labelRes) } ?: key
