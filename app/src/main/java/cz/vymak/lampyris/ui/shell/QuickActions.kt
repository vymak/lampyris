package cz.vymak.lampyris.ui.shell

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.editor.EditorAutoStart
import cz.vymak.lampyris.ui.receipts.SharedReceipts

/*
 * Launcher shortcuts (long press on the app icon) and what an intent of the app asks the shell to open. Pure logic
 * without Android types, so the parsing and the shortcut list are unit-testable; AppShortcuts and MainActivity do the
 * Android part.
 */

/**
 * A screen the app should open once it is connected and unlocked (a launcher shortcut, the Quick Settings tile, a
 * notification tap, the home screen widget or content shared from another app).
 */
sealed interface LaunchRequest {
    /**
     * A new transaction of [type] (null = withdrawal), optionally starting an AI entry right away, or filled from
     * content another app [shared] with Lampyris.
     */
    data class NewTransaction(
        val type: TransactionType? = null,
        val autoStart: EditorAutoStart? = null,
        val shared: SharedInput? = null,
        /** Filled from a payment notification of a bank or wallet app (payments/). */
        val prefill: TransactionPrefill? = null,
        /** Filled from this transaction template (a shortcut pinned to the home screen). */
        val templateId: String? = null,
    ) : LaunchRequest

    /** The AI chat tab (only while the AI is set up). */
    data object Chat : LaunchRequest

    data object Subscriptions : LaunchRequest

    data class BudgetDetail(val budgetId: String) : LaunchRequest

    data class AccountDetail(val accountId: String) : LaunchRequest

    /** "Receipts" (a batch), with the receipts another app [shared] at once. */
    data class Receipts(val shared: SharedReceipts? = null) : LaunchRequest
}

/**
 * Content another app shared with Lampyris ("Sdílet" → Lampyris): a [text], or a [file] that MainActivity has already
 * copied into the app cache (an image or a PDF; [name] and [mime] as the sender's provider reported them). Never read
 * from intent extras of the app's own actions: only an ACTION_SEND creates it, so no other app can make Lampyris
 * attach one of its private files.
 */
data class SharedInput(
    val text: String? = null,
    val file: String? = null,
    val name: String? = null,
    val mime: String? = null,
) {
    /** An image that the AI can read as a receipt. */
    val isImage: Boolean get() = file != null && mime?.startsWith("image/") == true
}

/**
 * What a payment notification filled in: [amount] as a plain positive decimal ("349.90"), its [currency] ISO code,
 * the [payee] (shop) and when it was paid ([at], epoch millis). Nothing is saved: the editor shows it for checking.
 */
data class TransactionPrefill(
    val amount: String,
    val currency: String? = null,
    val payee: String? = null,
    val at: Long? = null,
)

/**
 * A [LaunchRequest] read from an intent. [dataSourceKey] (AppSettings.dataSourceKey) is set by notifications: their
 * ids belong to the data source that was checked, so the request is dropped when the app shows another one.
 */
data class PendingLaunch(val request: LaunchRequest, val dataSourceKey: String? = null)

/**
 * The launcher shortcuts in display order ([rank] 0 is next to the icon; launchers usually show only the first four).
 * [EXPENSE] keeps the id of the former "Nová transakce" shortcut, so shortcuts pinned to the home screen keep working.
 */
enum class QuickAction(
    val id: String,
    @param:StringRes val shortLabel: Int,
    @param:StringRes val longLabel: Int,
    @param:DrawableRes val icon: Int,
    val request: LaunchRequest,
    val requiresAi: Boolean = false,
) {
    EXPENSE(
        id = "new_transaction",
        shortLabel = R.string.shell_shortcut_expense,
        longLabel = R.string.shell_shortcut_expense_long,
        icon = R.drawable.shell_shortcut_new_transaction,
        request = LaunchRequest.NewTransaction(TransactionType.WITHDRAWAL),
    ),
    INCOME(
        id = "new_deposit",
        shortLabel = R.string.shell_shortcut_income,
        longLabel = R.string.shell_shortcut_income_long,
        icon = R.drawable.shell_shortcut_income,
        request = LaunchRequest.NewTransaction(TransactionType.DEPOSIT),
    ),
    TRANSFER(
        id = "new_transfer",
        shortLabel = R.string.shell_shortcut_transfer,
        longLabel = R.string.shell_shortcut_transfer_long,
        icon = R.drawable.shell_shortcut_transfer,
        request = LaunchRequest.NewTransaction(TransactionType.TRANSFER),
    ),
    RECEIPT(
        id = "scan_receipt",
        shortLabel = R.string.shell_shortcut_receipt,
        longLabel = R.string.shell_shortcut_receipt_long,
        icon = R.drawable.shell_shortcut_receipt,
        request = LaunchRequest.NewTransaction(TransactionType.WITHDRAWAL, EditorAutoStart.RECEIPT_CAMERA),
        requiresAi = true,
    ),
    DICTATE(
        id = "dictate_transaction",
        shortLabel = R.string.shell_shortcut_dictate,
        longLabel = R.string.shell_shortcut_dictate_long,
        icon = R.drawable.shell_shortcut_dictate,
        request = LaunchRequest.NewTransaction(TransactionType.WITHDRAWAL, EditorAutoStart.VOICE),
        requiresAi = true,
    ),
    CHAT(
        id = "open_chat",
        shortLabel = R.string.shell_shortcut_chat,
        longLabel = R.string.shell_shortcut_chat_long,
        icon = R.drawable.shell_shortcut_chat,
        request = LaunchRequest.Chat,
        requiresAi = true,
    ),
    ;

    /** Position in the launcher's list (lower = closer to the icon). */
    val rank: Int get() = ordinal
}

/**
 * The shortcuts to publish: none while the app is not connected (after signing out), the AI ones only while the AI is
 * set up, at most [max] (the platform rejects a longer list as a whole).
 */
fun quickActions(connected: Boolean, aiReady: Boolean, max: Int): List<QuickAction> {
    if (!connected) return emptyList()
    return QuickAction.entries
        .filter { aiReady || !it.requiresAi }
        .take(max.coerceAtLeast(0))
}

/** Intent actions and extras of the app's own intents (launcher shortcuts and notification taps). */
object LaunchIntents {
    /** A new transaction; extras [EXTRA_TYPE] and [EXTRA_AUTO_START] are optional (none = a withdrawal). */
    const val ACTION_NEW_TRANSACTION: String = "cz.vymak.lampyris.action.NEW_TRANSACTION"

    /** Opens [EXTRA_DESTINATION] (with [EXTRA_ID] for a detail). */
    const val ACTION_OPEN: String = "cz.vymak.lampyris.action.OPEN"

    const val EXTRA_TYPE: String = "cz.vymak.lampyris.extra.TYPE"
    const val EXTRA_AUTO_START: String = "cz.vymak.lampyris.extra.AUTO_START"
    const val EXTRA_DESTINATION: String = "cz.vymak.lampyris.extra.DESTINATION"
    const val EXTRA_ID: String = "cz.vymak.lampyris.extra.ID"
    const val EXTRA_DATA_SOURCE: String = "cz.vymak.lampyris.extra.DATA_SOURCE"
    const val EXTRA_PREFILL_AMOUNT: String = "cz.vymak.lampyris.extra.PREFILL_AMOUNT"
    const val EXTRA_PREFILL_CURRENCY: String = "cz.vymak.lampyris.extra.PREFILL_CURRENCY"
    const val EXTRA_PREFILL_PAYEE: String = "cz.vymak.lampyris.extra.PREFILL_PAYEE"
    const val EXTRA_PREFILL_AT: String = "cz.vymak.lampyris.extra.PREFILL_AT"
    const val EXTRA_TEMPLATE_ID: String = "cz.vymak.lampyris.extra.TEMPLATE_ID"

    const val DESTINATION_CHAT: String = "chat"
    const val DESTINATION_SUBSCRIPTIONS: String = "subscriptions"
    const val DESTINATION_BUDGET: String = "budget"
    const val DESTINATION_ACCOUNT: String = "account"
    const val DESTINATION_RECEIPTS: String = "receipts"

    /**
     * The action and string extras that describe [request] (the inverse of [launchRequestOf]). Shared content is never
     * put into an intent: it only comes from ACTION_SEND.
     */
    fun extrasOf(request: LaunchRequest): Pair<String, Map<String, String>> = when (request) {
        is LaunchRequest.NewTransaction -> ACTION_NEW_TRANSACTION to buildMap {
            request.type?.let { put(EXTRA_TYPE, it.name) }
            request.autoStart?.let { put(EXTRA_AUTO_START, it.name) }
            request.prefill?.let { prefill ->
                put(EXTRA_PREFILL_AMOUNT, prefill.amount)
                prefill.currency?.let { put(EXTRA_PREFILL_CURRENCY, it) }
                prefill.payee?.let { put(EXTRA_PREFILL_PAYEE, it) }
                prefill.at?.let { put(EXTRA_PREFILL_AT, it.toString()) }
            }
            request.templateId?.let { put(EXTRA_TEMPLATE_ID, it) }
        }
        LaunchRequest.Chat -> ACTION_OPEN to mapOf(EXTRA_DESTINATION to DESTINATION_CHAT)
        LaunchRequest.Subscriptions -> ACTION_OPEN to mapOf(EXTRA_DESTINATION to DESTINATION_SUBSCRIPTIONS)
        is LaunchRequest.BudgetDetail ->
            ACTION_OPEN to mapOf(EXTRA_DESTINATION to DESTINATION_BUDGET, EXTRA_ID to request.budgetId)
        is LaunchRequest.AccountDetail ->
            ACTION_OPEN to mapOf(EXTRA_DESTINATION to DESTINATION_ACCOUNT, EXTRA_ID to request.accountId)
        is LaunchRequest.Receipts -> ACTION_OPEN to mapOf(EXTRA_DESTINATION to DESTINATION_RECEIPTS)
    }

    /**
     * The request of an intent with [action] whose string extras [extra] returns, or null for any other intent (the
     * launcher's MAIN). The "Nová transakce" shortcut of older versions has no extras and opens a withdrawal; unknown
     * types and auto-starts are ignored rather than refused (a shortcut pinned by a newer version).
     */
    fun launchRequestOf(action: String?, extra: (String) -> String?): PendingLaunch? {
        val request: LaunchRequest = when (action) {
            ACTION_NEW_TRANSACTION -> LaunchRequest.NewTransaction(
                type = extra(EXTRA_TYPE)?.let { name -> EDITOR_TYPES.firstOrNull { it.name == name } },
                autoStart = extra(EXTRA_AUTO_START)?.let { name -> EditorAutoStart.entries.firstOrNull { it.name == name } },
                prefill = prefillOf(extra),
                templateId = extra(EXTRA_TEMPLATE_ID)?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_TEMPLATE_ID },
            )
            ACTION_OPEN -> {
                val id = extra(EXTRA_ID)?.takeIf { it.isNotBlank() }
                when (extra(EXTRA_DESTINATION)) {
                    DESTINATION_CHAT -> LaunchRequest.Chat
                    DESTINATION_SUBSCRIPTIONS -> LaunchRequest.Subscriptions
                    DESTINATION_BUDGET -> id?.let { LaunchRequest.BudgetDetail(it) }
                    DESTINATION_ACCOUNT -> id?.let { LaunchRequest.AccountDetail(it) }
                    DESTINATION_RECEIPTS -> LaunchRequest.Receipts()
                    else -> null
                } ?: return null
            }
            else -> return null
        }
        return PendingLaunch(request, dataSourceKey = extra(EXTRA_DATA_SOURCE)?.takeIf { it.isNotBlank() })
    }

    /**
     * The prefill of an intent: only a positive amount of sane size starts one; a currency that is not three letters
     * and an over-long payee are dropped. Anything wrong just opens an empty editor.
     */
    private fun prefillOf(extra: (String) -> String?): TransactionPrefill? {
        val amount = extra(EXTRA_PREFILL_AMOUNT)?.trim()?.toBigDecimalOrNull()
            ?.takeIf { it.signum() > 0 && it < MAX_PREFILL_AMOUNT && it.scale() <= MAX_PREFILL_DECIMALS } ?: return null
        return TransactionPrefill(
            amount = amount.toPlainString(),
            currency = extra(EXTRA_PREFILL_CURRENCY)?.trim()?.uppercase()?.takeIf { code ->
                code.length == 3 && code.all { it in 'A'..'Z' }
            },
            payee = extra(EXTRA_PREFILL_PAYEE)?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_PREFILL_PAYEE },
            at = extra(EXTRA_PREFILL_AT)?.toLongOrNull()?.takeIf { it > 0 },
        )
    }

    private val MAX_PREFILL_AMOUNT = java.math.BigDecimal("1000000000000")
    private const val MAX_PREFILL_PAYEE = 80
    private const val MAX_PREFILL_DECIMALS = 4
    private const val MAX_TEMPLATE_ID = 64

    /** Types a new transaction can be opened with. */
    private val EDITOR_TYPES = listOf(TransactionType.WITHDRAWAL, TransactionType.DEPOSIT, TransactionType.TRANSFER)
}
