package cz.vymak.lampyris.ui.search

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Celebration
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.EditCalendar
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material.icons.rounded.Workspaces
import androidx.compose.ui.graphics.vector.ImageVector
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.ui.components.transactionTypeIcon
import cz.vymak.lampyris.ui.editor.EditorAutoStart
import cz.vymak.lampyris.ui.shell.LaunchRequest

/** Where a row of the quick search leads. [key] identifies it in the recent items. */
sealed interface SearchTarget {
    val key: String

    data class Action(val action: SearchAction) : SearchTarget {
        override val key: String get() = "action:${action.id}"
    }

    data class Page(val page: SearchPage) : SearchTarget {
        override val key: String get() = "page:${page.id}"
    }

    data class Record(val kind: SearchEntityKind, val id: String) : SearchTarget {
        override val key: String get() = "${kind.id}:$id"
    }

    data class Transaction(val id: String) : SearchTarget {
        override val key: String get() = "tx:$id"
    }

    /** The Transactions screen with every result of [query]. */
    data class AllTransactions(val query: String) : SearchTarget {
        override val key: String get() = "tx-all"
    }

    companion object {
        /** The target of a recent item, or null for a key this version does not know. */
        fun fromKey(key: String): SearchTarget? {
            val kind = key.substringBefore(':')
            val id = key.substringAfter(':', "").ifEmpty { return null }
            return when (kind) {
                "action" -> SearchAction.entries.firstOrNull { it.id == id }?.let(::Action)
                "page" -> SearchPage.entries.firstOrNull { it.id == id }?.let(::Page)
                "tx" -> Transaction(id)
                else -> SearchEntityKind.entries.firstOrNull { it.id == kind }?.let { Record(it, id) }
            }
        }
    }
}

/**
 * What the quick search can do. [newTransaction] opens the editor; actions without it are done by the search screen
 * itself. The [id]s are stored in the recent items.
 */
enum class SearchAction(val id: String, val newTransaction: LaunchRequest.NewTransaction? = null) {
    NEW_WITHDRAWAL("new_withdrawal", LaunchRequest.NewTransaction(TransactionType.WITHDRAWAL)),
    NEW_DEPOSIT("new_deposit", LaunchRequest.NewTransaction(TransactionType.DEPOSIT)),
    NEW_TRANSFER("new_transfer", LaunchRequest.NewTransaction(TransactionType.TRANSFER)),
    SCAN_RECEIPT("scan_receipt", LaunchRequest.NewTransaction(autoStart = EditorAutoStart.RECEIPT_CAMERA)),
    DICTATE("dictate", LaunchRequest.NewTransaction(autoStart = EditorAutoStart.VOICE)),
    TOGGLE_AMOUNTS("toggle_amounts"),
    TOGGLE_THEME("toggle_theme"),
    CONNECT_SERVER("connect_server"),
    SIGN_OUT("sign_out"),
}

/**
 * A screen of the app the quick search opens, in display order; [sectionRes] is where the app keeps it (a section of
 * "Více", or Settings). The [id]s are stored in the recent items.
 */
enum class SearchPage(
    val id: String,
    @param:StringRes val titleRes: Int,
    @param:StringRes val sectionRes: Int?,
    val icon: ImageVector,
    val requiresAi: Boolean = false,
    /** Other words the page is looked for by, separated by commas. */
    @param:StringRes val wordsRes: Int? = null,
) {
    OVERVIEW("overview", R.string.dashboard_title, null, Icons.Rounded.Dashboard),
    TRANSACTIONS("transactions", R.string.common_transactions, null, Icons.AutoMirrored.Rounded.ReceiptLong),
    FINANCIAL_REPORT("financial_report", R.string.report_search_title, R.string.common_transactions, Icons.Rounded.PictureAsPdf),
    ACCOUNTS("accounts", R.string.common_accounts, null, Icons.Rounded.AccountBalanceWallet),
    BUDGETS("budgets", R.string.common_budgets, null, Icons.Rounded.PieChart),
    CHAT("chat", R.string.chat_title, null, Icons.Rounded.AutoAwesome, requiresAi = true),
    INSIGHTS("insights", R.string.more_insights, R.string.more_section_classification, Icons.Rounded.QueryStats),
    MONTHLY("monthly", R.string.months_title, R.string.more_section_classification, Icons.Rounded.BarChart),
    YEAR("year", R.string.year_title, R.string.more_section_classification, Icons.Rounded.Celebration),
    CASH_FLOW("cash_flow", R.string.common_cash_flow, R.string.more_section_classification, Icons.Rounded.Waves),
    SPENDING_CALENDAR(
        "spending_calendar",
        R.string.spending_calendar_title,
        R.string.more_section_classification,
        Icons.Rounded.CalendarMonth,
    ),
    CATEGORIES("categories", R.string.common_categories, R.string.more_section_classification, Icons.Rounded.Category),
    TAGS("tags", R.string.common_tags, R.string.more_section_classification, Icons.Rounded.Sell),
    OBJECT_GROUPS("groups", R.string.more_object_groups, R.string.more_section_classification, Icons.Rounded.Workspaces),
    OUTLOOK("outlook", R.string.outlook_title, R.string.more_section_planning, Icons.Rounded.Timeline),
    BUDGET_PLAN("budget_plan", R.string.plan_title, R.string.more_section_planning, Icons.Rounded.EditCalendar),
    PIGGY_BANKS("piggy_banks", R.string.common_piggy_banks, R.string.more_section_planning, Icons.Rounded.Savings),
    SUBSCRIPTIONS("subscriptions", R.string.more_subscriptions, R.string.more_section_planning, Icons.Rounded.EventRepeat),
    PAYMENT_MONITOR("payment_monitor", R.string.regular_title, R.string.more_section_planning, Icons.Rounded.Radar),
    RESERVE("reserve", R.string.reserve_title, R.string.more_section_planning, Icons.Rounded.HealthAndSafety),
    STATEMENT_IMPORT("statement_import", R.string.import_title, R.string.more_section_planning, Icons.Rounded.UploadFile),
    MAIL_STATEMENTS("mail_statements", R.string.imap_sync, R.string.import_title, Icons.Rounded.Email),
    RECEIPTS("receipts", R.string.receipts_title, R.string.more_section_planning, Icons.AutoMirrored.Rounded.ReceiptLong),
    TEMPLATES("templates", R.string.templates_title, R.string.more_section_planning, Icons.Rounded.Bookmarks),
    RECURRENCES("recurrences", R.string.more_recurrences, R.string.more_section_planning, Icons.Rounded.Autorenew),
    RULES("rules", R.string.more_rules, R.string.more_section_planning, Icons.Rounded.AutoFixHigh),
    PLUS("plus", R.string.plus_title, R.string.more_section_app, Icons.Rounded.WorkspacePremium, wordsRes = R.string.plus_search_words),
    SETTINGS("settings", R.string.common_settings, R.string.more_section_app, Icons.Rounded.Settings),
    NOTIFICATIONS("notifications", R.string.notif_settings_title, R.string.common_settings, Icons.Rounded.Notifications),
    PAYMENTS("payments", R.string.payments_title, R.string.common_settings, Icons.Rounded.Payments),
    ABOUT("about", R.string.more_about, R.string.more_section_app, Icons.Rounded.Info),
}

/** The records the quick search looks through, in the order of their groups when they score the same. */
enum class SearchEntityKind(val id: String, @param:StringRes val titleRes: Int, val icon: ImageVector) {
    ACCOUNT("account", R.string.common_accounts, Icons.Rounded.AccountBalance),
    CATEGORY("category", R.string.common_categories, Icons.Rounded.Category),
    BUDGET("budget", R.string.common_budgets, Icons.Rounded.PieChart),
    TAG("tag", R.string.common_tags, Icons.Rounded.Sell),
    PIGGY_BANK("piggy", R.string.common_piggy_banks, Icons.Rounded.Savings),
    SUBSCRIPTION("subscription", R.string.more_subscriptions, Icons.Rounded.EventRepeat),
    RECURRENCE("recurrence", R.string.more_recurrences, Icons.Rounded.Autorenew),
    /** Opens a new transaction filled from the template. */
    TEMPLATE("template", R.string.templates_title, Icons.Rounded.Bookmarks),
    /** Expense and revenue accounts (shops, payees, payers): their transactions, no balance. */
    COUNTERPARTY("counterparty", R.string.search_kind_counterparties, Icons.Rounded.Storefront),
    GROUP("group", R.string.more_object_groups, Icons.Rounded.Workspaces),
    RULE("rule", R.string.more_rules, Icons.Rounded.AutoFixHigh),
}

/** An action or a screen with its texts in the UI language. */
internal data class SearchCommand(
    val target: SearchTarget,
    override val title: String,
    val icon: ImageVector,
    val subtitle: String? = null,
    override val keywords: List<String> = emptyList(),
    /** False for switches and signing out, which are not kept among the recent items. */
    val remembered: Boolean = true,
) : Rankable {
    override val boost: Int get() = 0
}

/** What the offered actions and screens depend on. */
internal data class SearchContext(
    val aiReady: Boolean = false,
    /** What the app is connected to. */
    val mode: ConnectionMode = ConnectionMode.DEMO,
    val hideAmounts: Boolean = false,
    val darkTheme: Boolean = true,
)

internal fun searchActions(context: SearchContext): List<SearchCommand> = buildList {
    fun newTransaction(action: SearchAction, @StringRes title: Int, icon: ImageVector) = add(
        SearchCommand(
            target = SearchTarget.Action(action),
            title = AppTexts.string(title),
            icon = icon,
            keywords = listOf(AppTexts.string(R.string.tx_add)),
        ),
    )

    fun command(action: SearchAction, title: String, icon: ImageVector, subtitle: String? = null, keyword: String? = null) = add(
        SearchCommand(
            target = SearchTarget.Action(action),
            title = title,
            icon = icon,
            subtitle = subtitle,
            keywords = listOfNotNull(keyword, subtitle),
            remembered = false,
        ),
    )

    newTransaction(
        SearchAction.NEW_WITHDRAWAL,
        R.string.editor_title_new_withdrawal,
        transactionTypeIcon(TransactionType.WITHDRAWAL),
    )
    newTransaction(SearchAction.NEW_DEPOSIT, R.string.editor_title_new_deposit, transactionTypeIcon(TransactionType.DEPOSIT))
    newTransaction(SearchAction.NEW_TRANSFER, R.string.editor_title_new_transfer, transactionTypeIcon(TransactionType.TRANSFER))
    if (context.aiReady) {
        newTransaction(SearchAction.SCAN_RECEIPT, R.string.shell_shortcut_receipt_long, Icons.Rounded.DocumentScanner)
        newTransaction(SearchAction.DICTATE, R.string.shell_shortcut_dictate_long, Icons.Rounded.Mic)
    }
    command(
        action = SearchAction.TOGGLE_AMOUNTS,
        title = AppTexts.string(if (context.hideAmounts) R.string.common_show_amounts else R.string.common_hide_amounts),
        icon = if (context.hideAmounts) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
        subtitle = AppTexts.string(if (context.hideAmounts) R.string.search_amounts_hidden else R.string.search_amounts_shown),
    )
    command(
        action = SearchAction.TOGGLE_THEME,
        title = AppTexts.string(R.string.search_theme),
        icon = if (context.darkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
        subtitle = AppTexts.string(if (context.darkTheme) R.string.search_theme_to_light else R.string.search_theme_to_dark),
        keyword = AppTexts.string(R.string.settings_theme),
    )
    when (context.mode) {
        ConnectionMode.SERVER ->
            command(SearchAction.SIGN_OUT, AppTexts.string(R.string.search_sign_out), Icons.AutoMirrored.Rounded.Logout)
        // Leaving the offline mode deletes its data: only in Settings, never as a quick action.
        ConnectionMode.LOCAL -> Unit
        ConnectionMode.DEMO, ConnectionMode.NONE ->
            command(
                SearchAction.CONNECT_SERVER,
                AppTexts.string(R.string.settings_connect_own_server),
                Icons.Rounded.AddLink,
                subtitle = AppTexts.string(R.string.settings_own_data_supporting),
                keyword = AppTexts.string(R.string.search_connect_keyword),
            )
    }
}

internal fun searchPages(context: SearchContext): List<SearchCommand> =
    SearchPage.entries.filter { context.aiReady || !it.requiresAi }.map { page ->
        val section = page.sectionRes?.let { AppTexts.string(it) }
        SearchCommand(
            target = SearchTarget.Page(page),
            title = AppTexts.string(page.titleRes),
            icon = page.icon,
            subtitle = section,
            keywords = listOfNotNull(section) + page.wordsRes?.let { AppTexts.string(it).split(',').map(String::trim) }.orEmpty(),
        )
    }
