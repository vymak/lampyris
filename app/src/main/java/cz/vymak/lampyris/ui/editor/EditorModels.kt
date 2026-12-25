package cz.vymak.lampyris.ui.editor

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import cz.vymak.lampyris.domain.ai.AiSettings
import cz.vymak.lampyris.domain.model.AccountSuggestion
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Suggestion
import cz.vymak.lampyris.domain.model.TransactionTemplate
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.common.LoadState
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/*
 * State of the transaction editor. The form is plain immutable data (texts exactly as typed); parsing, validation
 * and the mapping to a TransactionDraft live in EditorLogic.kt so they can be unit tested without Android.
 */

/** What the editor does: a new transaction, an edit of an existing one, or a copy of an existing one. */
enum class EditorMode { NEW, EDIT, DUPLICATE }

/** API display types of `/autocomplete/accounts` used by the pickers. */
internal const val API_TYPE_ASSET = "Asset account"
internal const val API_TYPE_EXPENSE = "Expense account"
internal const val API_TYPE_REVENUE = "Revenue account"
internal const val API_TYPE_CASH = "Cash account"
internal val API_LIABILITY_TYPES = listOf("Loan", "Debt", "Mortgage")

/** Own accounts: source of a withdrawal or transfer, destination of a deposit. */
internal val API_OWN_ACCOUNT_TYPES = listOf(API_TYPE_ASSET) + API_LIABILITY_TYPES

/** Types the editor can create and fully edit, in the order of the type selector. */
internal val EDITABLE_TYPES = listOf(TransactionType.WITHDRAWAL, TransactionType.DEPOSIT, TransactionType.TRANSFER)

/**
 * An account in the form. [id] is set when the account was picked from suggestions (or loaded from the server) and
 * is dropped as soon as the user edits [text]; a counterparty without an id is sent by name and the server finds or
 * creates it.
 */
@Immutable
data class AccountField(
    val text: String = "",
    val id: String? = null,
    /** API display type, e.g. "Asset account", "Loan", "Expense account". */
    val type: String? = null,
    val currency: Currency? = null,
    /** Balance as the server formatted it in an autocomplete suggestion ("1 234,00 Kč"), display only. */
    val balanceLabel: String? = null,
    /** Balance when the account was loaded with `repository.account(id)`. */
    val balance: BigDecimal? = null,
) {
    val isBlank: Boolean get() = id == null && text.isBlank()

    /** Free-text edit: a different text forgets the picked account. */
    fun withText(newText: String): AccountField = if (newText == text) this else AccountField(text = newText)
}

/** The amounts of a split before its foreign amount became the amount [filled] in ([withPickedAccount]). */
@Immutable
data class ReplacedAmount(
    val filled: String,
    /** Currency of the own account at that time; null = there was none yet. */
    val currencyCode: String?,
    val amount: String,
    val templateAmount: String?,
    val foreignAmount: String,
    val foreignCurrencyCode: String,
    val knownForeignCurrency: Currency?,
)

/** One split (transaction journal) as typed in the form. */
@Immutable
data class SplitForm(
    /** Stable identity inside the editor (for keys, focus and error mapping); not sent to the server. */
    val key: Long,
    /** Journal id of an existing split (edit mode); null for a new split. */
    val journalId: String? = null,
    val amount: String = "",
    /** What a template filled into [amount]; null once the user or the AI changed it. The next template replaces it. */
    val templateAmount: String? = null,
    /** What picking an account in the foreign currency replaced; it comes back with an account in the former one. */
    val replaced: ReplacedAmount? = null,
    val description: String = "",
    /** Destination of a withdrawal, source of a deposit; unused for transfers. */
    val counterparty: AccountField = AccountField(),
    val category: String = "",
    val budgetId: String? = null,
    val budgetName: String? = null,
    val tags: List<String> = emptyList(),
    /** Tag being typed; committed on Enter, comma or save. */
    val tagInput: String = "",
    val notes: String = "",
    val foreignAmount: String = "",
    val foreignCurrencyCode: String = "",
    /**
     * Currency of the stored foreign amount (edit, duplicate). Its decimals are used to read [foreignAmount] back
     * while [foreignCurrencyCode] still names it ("12,345" KWD is 12.345, not 12 345).
     */
    val knownForeignCurrency: Currency? = null,
    /**
     * Subscription (formerly bill) link of a withdrawal, kept when editing or duplicating; chosen by hand only with
     * [EditorUiState.linksSubscriptions].
     */
    val subscriptionId: String? = null,
    val subscriptionName: String? = null,
)

/** The whole editable transaction group. */
@Immutable
data class EditorForm(
    val type: TransactionType = TransactionType.WITHDRAWAL,
    /** Required by the server when there is more than one split. */
    val groupTitle: String = "",
    /**
     * The shared own account: source of a withdrawal or transfer, destination of a deposit. For types the editor
     * cannot change (opening balance, reconciliation, ...) it holds the source.
     */
    val asset: AccountField = AccountField(),
    /** Destination of a transfer (and of the types the editor cannot change). */
    val destination: AccountField = AccountField(),
    val date: LocalDate,
    /** Time of day; null = no time (Firefly III stores midnight). */
    val time: LocalTime?,
    /** The user picked the date or time, the AI read the date, or it was sent: it no longer moves on with the day. */
    val dateChosen: Boolean = false,
    val splits: List<SplitForm>,
) {
    /** Withdrawal, deposit or transfer: type, accounts and splits can be changed. */
    val isFullyEditable: Boolean get() = type in EDITABLE_TYPES
    val isSplit: Boolean get() = splits.size > 1
}

/** Fields that can show an error. Split fields carry the [SplitForm.key]. */
enum class EditorField {
    GROUP_TITLE, ASSET, DESTINATION, DATE,
    AMOUNT, DESCRIPTION, COUNTERPARTY, CATEGORY, BUDGET, SUBSCRIPTION, TAGS, NOTES, FOREIGN_AMOUNT, FOREIGN_CURRENCY,
}

data class FieldKey(val field: EditorField, val splitKey: Long? = null)

/** A message under a field: a local check (string resource) or the server's own text. */
sealed interface FieldError {
    data class Local(@StringRes val res: Int) : FieldError
    data class Server(val message: String) : FieldError
}

/**
 * Result of a local check. [eager] problems (malformed amount, same transfer accounts, ...) are shown while typing;
 * missing required values only after the field was left empty or a save was attempted.
 */
internal data class LocalError(@StringRes val res: Int, val eager: Boolean)

/** Which autocomplete field a suggestion list belongs to. */
enum class SuggestionKind { DESCRIPTION, COUNTERPARTY, CATEGORY, TAG }

data class SuggestionTarget(val kind: SuggestionKind, val splitKey: Long)

/** One autocomplete entry; account fields are set for counterparty suggestions. */
@Immutable
data class SuggestionItem(
    val id: String?,
    val name: String,
    val accountType: String? = null,
    val currency: Currency? = null,
)

@Immutable
data class Suggestions(val target: SuggestionTarget, val items: List<SuggestionItem>)

/** Which own-account field the bottom-sheet picker fills. */
enum class PickerTarget { ASSET, DESTINATION }

@Immutable
data class AccountPickerState(
    val target: PickerTarget,
    val query: String = "",
    val results: LoadState<List<AccountSuggestion>> = LoadState.Loading,
    /** True while a new search runs and older [results] are still shown. */
    val searching: Boolean = false,
    /** The query [results] answer; behind [query] while the user types. */
    val resultsQuery: String = "",
)

/** Why the account picker offers nothing. */
enum class EmptyPicker {
    /** Nothing matches the typed text. */
    NO_MATCH,

    /** There is no account to choose at all: the user has to create one first. */
    NO_ACCOUNT,

    /** A transfer needs a second account and there is only its source. */
    NO_OTHER_ACCOUNT,
}

/**
 * A file the user added in the editor; it is uploaded to the first split after the transaction was saved. The file
 * is an app-private copy in the cache (picked documents are copied at once, photos are downscaled JPEGs).
 */
@Immutable
data class PendingAttachment(
    /** Identity inside the editor (keys, removal). */
    val id: Long,
    val file: File,
    /** File name shown to the user and sent to Firefly III. */
    val name: String,
    val mime: String?,
    val size: Long,
    /** The photo of the scanned receipt: it has a switch ([EditorUiState.attachReceipt]) instead of a remove button. */
    val isReceipt: Boolean = false,
)

/** What the AI filled the form from: a receipt photo or a sentence ("Zadat větou", typed or dictated). */
enum class AiFillSource { RECEIPT, SENTENCE }

/** What the editor shows after a receipt or a sentence was read into the form. */
@Immutable
data class ReceiptResult(
    /** Czech warnings of the AI validation (e.g. the items do not add up to the total). */
    val warnings: List<String> = emptyList(),
    /** Currency on the receipt when it differs from the account currency; the amount was not converted. */
    val receiptCurrency: String? = null,
    val accountCurrency: String? = null,
    /** The form before the fill can be restored ("Vrátit"). */
    val canUndo: Boolean = true,
    /** Decides the card's title ("Vyplněno z účtenky" / "Vyplněno z věty"). */
    val source: AiFillSource = AiFillSource.RECEIPT,
    /** Tags the AI proposed that do not exist yet; they were not added (Firefly III would create them). */
    val skippedTags: List<String> = emptyList(),
    /** The amount in [receiptCurrency] was put into the foreign amount and the amount was left empty. */
    val foreignFilled: Boolean = false,
    /** Currency on the receipt or in the sentence as the AI read it, whatever the account's is. */
    val readCurrency: String? = null,
)

/** Uploading the pending attachments after a save: file [current] of [total] (1-based). */
@Immutable
data class UploadProgress(val current: Int, val total: Int)

/** The transaction [transactionId] was saved, but [failed] of [total] attachments could not be uploaded. */
@Immutable
data class UploadFailure(val transactionId: String, val failed: Int, val total: Int)

@Immutable
data class EditorUiState(
    val mode: EditorMode,
    /** Loading the transaction to edit or duplicate; Success right away for a new one. */
    val load: LoadState<Unit>,
    val form: EditorForm,
    /** The day that is "Today" next to the date; it moves on when the app comes back on another one. */
    val today: LocalDate = LocalDate.now(),
    /** The edited transaction is reconciled with a statement: a warning shows above the form. */
    val reconciled: Boolean = false,
    /** Fallback currency when the own account's currency is not known yet. */
    val primaryCurrency: Currency? = null,
    /** Active budgets for the budget dropdown. */
    val budgets: List<Suggestion> = emptyList(),
    /**
     * The offline mode: a withdrawal can be linked to one of [subscriptions] here, because there is no web interface to
     * do it in. Elsewhere a link can only be removed.
     */
    val linksSubscriptions: Boolean = false,
    /** Active subscriptions; loaded only with [linksSubscriptions]. */
    val subscriptions: List<Suggestion> = emptyList(),
    /** The data is on a Firefly III server, not in the app's own ledger (the offline mode and the demo), see [counterpartyProblem]. */
    val server: Boolean = false,
    /** Transaction templates of the current data source ("Šablony"). */
    val templates: List<TransactionTemplate> = emptyList(),
    /** A template is being applied (its accounts, category and budget are looked up). */
    val applyingTemplate: Boolean = false,
    val suggestions: Suggestions? = null,
    val picker: AccountPickerState? = null,
    val saving: Boolean = false,
    /** Errors the server reported for fields; removed when the field changes. */
    val serverErrors: Map<FieldKey, String> = emptyMap(),
    /** Fields the user left (or a save was attempted): their "required" errors become visible. */
    val touched: Set<FieldKey> = emptySet(),
    /** Split whose amount field should take focus (new transaction, added split); consumed by the UI. */
    val focusRequest: Long? = null,
    // ---- Receipts (AI) and attachments ----
    /** AI setup; null until it was read (so no tip flashes for users who have a key). */
    val ai: AiSettings? = null,
    /** The tip "Účtenky může číst AI" was closed for good (app settings); hidden until the settings are read. */
    val aiTipDismissed: Boolean = true,
    /** A receipt photo is being prepared or read by the AI. */
    val scanningReceipt: Boolean = false,
    /** The pending attachment being read ("Vytěžit"), or null. */
    val scanningAttachmentId: Long? = null,
    /** Shown after a successful scan or sentence fill until undone or dismissed. */
    val receiptResult: ReceiptResult? = null,
    /** The "Zadat větou" text, typed or dictated; it is sent only when the user taps "Vyplnit". */
    val sentence: String = "",
    /** A sentence is being read by the AI. */
    val parsingSentence: Boolean = false,
    /** Files to upload after saving, in the order they were added. */
    val pendingAttachments: List<PendingAttachment> = emptyList(),
    /** Whether the photo of the scanned receipt is uploaded as well ("Přiložit fotku účtenky"). */
    val attachReceipt: Boolean = true,
    /** Picked files or photos still being copied into the cache. */
    val preparingAttachments: Int = 0,
    /** Attachments the edited transaction already has (edit mode); null = unknown. */
    val existingAttachments: Int? = null,
    /** Set while the pending attachments are uploaded after the save. */
    val upload: UploadProgress? = null,
    /** Set when the transaction was saved but some uploads failed; the screen closes once it was acknowledged. */
    val uploadFailure: UploadFailure? = null,
    // ---- Derived (recomputed by the ViewModel on every change) ----
    val dirty: Boolean = false,
    val errors: Map<FieldKey, FieldError> = emptyMap(),
    val canSave: Boolean = false,
) {
    val isLoaded: Boolean get() = load is LoadState.Success

    /** Currency of the own account (the transaction currency), or the primary currency until it is known. */
    val assetCurrency: Currency? get() = form.asset.currency ?: primaryCurrency

    /** The sentence is longer than the AI is asked to read. */
    val sentenceTooLong: Boolean get() = sentence.trim().length > MAX_SENTENCE_LENGTH

    /** "Vyplnit" can be tapped: some text, and no save, scan or other fill running. */
    val canFillFromSentence: Boolean
        get() = isLoaded && !saving && !scanningReceipt && !parsingSentence && form.isFullyEditable &&
            sentence.isNotBlank() && !sentenceTooLong

    /** The files that will be uploaded after saving (the receipt photo only when its switch is on). */
    val attachmentsToUpload: List<PendingAttachment>
        get() = pendingAttachments.filter { !it.isReceipt || attachReceipt }

    fun error(field: EditorField, splitKey: Long? = null): FieldError? = errors[FieldKey(field, splitKey)]

    fun suggestionsFor(kind: SuggestionKind, splitKey: Long): List<SuggestionItem> =
        suggestions?.takeIf { it.target.kind == kind && it.target.splitKey == splitKey }?.items.orEmpty()
}

/** One-shot events for the screen. */
sealed interface EditorEvent {
    data class Saved(val transactionId: String) : EditorEvent
    data class Failure(val error: Throwable) : EditorEvent
    /** [long]: shown until dismissed (important notices). [args] are the format arguments of [res]. */
    data class Message(
        @StringRes val res: Int,
        val long: Boolean = false,
        val args: List<Any> = emptyList(),
    ) : EditorEvent

    /** A shared file ([id]) was attached to be read, but the receipt consent is missing: the screen asks for it. */
    data class AskExtractConsent(val id: Long) : EditorEvent

    /** The form was filled from the template [name]; [missing]: some of what it names no longer exists. Undo is offered. */
    data class TemplateApplied(val name: String, val missing: Boolean) : EditorEvent
}
