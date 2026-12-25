package cz.vymak.lampyris.notifications

import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.notifications.NotificationSettingsRepository
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.ui.format.formatMoney
import cz.vymak.lampyris.ui.format.formatPercent
import cz.vymak.lampyris.ui.format.formatRelativeDays
import cz.vymak.lampyris.ui.shell.LaunchRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.ZonedDateTime

/** How a check ended. */
sealed interface CheckResult {
    /** No server kind is turned on. */
    data object Disabled : CheckResult

    /** Not connected, or (periodic check) the demo: that is checked only on request. */
    data object NotConnected : CheckResult

    /** The system does not allow the app's notifications. */
    data object NotificationsBlocked : CheckResult

    /** A periodic check at night: nothing is shown, the next check after 8:00 shows it. */
    data object QuietHours : CheckResult

    /** [shown] notifications were shown; [failed] when (some of) the data could not be read. */
    data class Done(val shown: Int, val failed: Boolean) : CheckResult
}

/**
 * Reads what the turned-on kinds need (subscriptions, budgets, asset accounts) from the current data source and shows
 * what is due. The periodic check (WorkManager, not in demo, not at night) shows each alert once; a check on request
 * ("Zkontrolovat teď", also in demo) shows everything that applies now, replacing what is already shown. A server
 * that cannot be reached (e.g. away from the home network) or offline data that cannot be read only marks the check as
 * failed: no error notification.
 *
 * In the offline mode the first read also makes what is due by itself (recurring transactions, automatic budget
 * limits), so the alerts count with it, however long the app was closed.
 */
class NotificationCheck(
    private val repository: FireflyRepository,
    private val settings: SettingsRepository,
    private val notifications: NotificationSettingsRepository,
    private val sink: NotificationSink,
    private val now: () -> ZonedDateTime = { ZonedDateTime.now() },
) {

    suspend fun run(manual: Boolean): CheckResult {
        val app = settings.settings.first()
        val source = app.dataSourceKey ?: return CheckResult.NotConnected
        if (!manual && !app.connectionMode.checksInBackground) return CheckResult.NotConnected
        val stored = notifications.settings.first()
        val prefs = stored.prefs
        if (!prefs.anyServerCheck) return CheckResult.Disabled
        val now = now()
        if (!manual && isQuietHour(now.toLocalTime())) return CheckResult.QuietHours
        val kinds = buildSet {
            if (prefs.subscriptions) add(NotificationChannelKind.SUBSCRIPTIONS)
            if (prefs.budgets) add(NotificationChannelKind.BUDGETS)
            if (prefs.lowBalance) add(NotificationChannelKind.LOW_BALANCE)
        }.filter { sink.canPost(it) }
        if (kinds.isEmpty()) return CheckResult.NotificationsBlocked

        val today = now.toLocalDate()
        val state = stored.source(source)
        val texts = NotificationTexts(today, hideAmounts = app.hidesAmountsOutsideApp, dataSourceKey = source)
        val alerts = ArrayList<AppNotification>()
        var failed = false
        var stillLow: Set<String>? = null

        if (NotificationChannelKind.SUBSCRIPTIONS in kinds) {
            failed = !attempt {
                val period = subscriptionCheckPeriod(today, prefs.subscriptionLeadDays)
                val due = dueSubscriptions(repository.subscriptions(period.start, period.end), today, prefs.subscriptionLeadDays)
                due.mapTo(alerts) { texts.subscription(it) }
            } || failed
        }
        if (NotificationChannelKind.BUDGETS in kinds) {
            failed = !attempt {
                budgetAlerts(repository.budgets(today, today, limitSpendingFrom = today), today).mapTo(alerts) { texts.budget(it) }
            } || failed
        }
        if (NotificationChannelKind.LOW_BALANCE in kinds && state.thresholds.isNotEmpty()) {
            failed = !attempt {
                val low = lowBalances(repository.accounts(AccountListType.ASSET), state.thresholds)
                stillLow = low.map { it.key }.toSet()
                low.mapTo(alerts) { texts.lowBalance(it) }
            } || failed
        }

        val toShow = if (manual) alerts else alerts.filter { it.key !in state.fired }
        toShow.forEach(sink::post)
        notifications.updateSource(source) { current ->
            current.copy(
                fired = updatedFired(current.fired, today, toShow.map { it.key }, stillLow),
                lastCheck = now.toInstant(),
                lastCheckOk = !failed,
            )
        }
        return CheckResult.Done(shown = toShow.size, failed = failed)
    }

    /** Runs [block]; false when the data could not be read (network, server, parsing, storage), true otherwise. */
    private inline fun attempt(block: () -> Unit): Boolean = try {
        block()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }
}

/** The texts of the alerts, in the UI language (AppTexts); without amounts while "Skrýt částky" is on. */
internal class NotificationTexts(
    private val today: LocalDate,
    private val hideAmounts: Boolean,
    private val dataSourceKey: String,
) {
    fun subscription(due: DueSubscription): AppNotification {
        val subscription = due.subscription
        val whenText = formatRelativeDays(due.dueDate, today)
        val text = if (hideAmounts) {
            AppTexts.string(R.string.notif_subscription_text_hidden, whenText)
        } else {
            val min = formatMoney(subscription.amountMin, subscription.currency)
            val amount = if (subscription.amountMin.compareTo(subscription.amountMax) == 0) {
                min
            } else {
                AppTexts.string(R.string.notif_amount_range, min, formatMoney(subscription.amountMax, subscription.currency))
            }
            AppTexts.string(R.string.notif_subscription_text, whenText, amount)
        }
        return AppNotification(
            key = due.key,
            channel = NotificationChannelKind.SUBSCRIPTIONS,
            title = subscription.name,
            text = text,
            launch = LaunchRequest.Subscriptions,
            dataSourceKey = dataSourceKey,
        )
    }

    fun budget(alert: BudgetAlert): AppNotification {
        val name = alert.budget.name
        val percent = formatPercent(alert.ratio * 100)
        val title = when (alert.level) {
            BudgetLevel.WARNING -> AppTexts.string(R.string.notif_budget_warning_title, name, percent)
            BudgetLevel.EXCEEDED -> AppTexts.string(R.string.notif_budget_exceeded_title, name)
        }
        val text = if (hideAmounts) {
            AppTexts.string(R.string.notif_budget_text_hidden, percent)
        } else {
            val currency = alert.limit.currency
            AppTexts.string(
                R.string.notif_budget_text,
                formatMoney(alert.spent, currency),
                formatMoney(alert.limit.amount, currency),
            )
        }
        return AppNotification(
            key = alert.key,
            channel = NotificationChannelKind.BUDGETS,
            title = title,
            text = text,
            launch = LaunchRequest.BudgetDetail(alert.budget.id),
            dataSourceKey = dataSourceKey,
        )
    }

    fun lowBalance(low: LowBalance): AppNotification {
        val account = low.account
        val text = if (hideAmounts) {
            AppTexts.string(R.string.notif_low_balance_text_hidden)
        } else {
            AppTexts.string(
                R.string.notif_low_balance_text,
                formatMoney(account.balance, account.currency),
                formatMoney(low.threshold, account.currency),
            )
        }
        return AppNotification(
            key = low.key,
            channel = NotificationChannelKind.LOW_BALANCE,
            title = AppTexts.string(R.string.notif_low_balance_title, account.name),
            text = text,
            launch = LaunchRequest.AccountDetail(account.id),
            dataSourceKey = dataSourceKey,
        )
    }
}
