package cz.vymak.lampyris.wear

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import cz.vymak.lampyris.LampyrisApp
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountListType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import cz.vymak.lampyris.domain.model.PiggyBank
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.ui.budgets.AsOf
import cz.vymak.lampyris.ui.budgets.leftToSpend
import cz.vymak.lampyris.ui.budgets.loadMonthSpending
import cz.vymak.lampyris.ui.common.Period
import cz.vymak.lampyris.ui.dashboard.BudgetProgress
import cz.vymak.lampyris.ui.dashboard.SummaryData
import cz.vymak.lampyris.ui.dashboard.UpcomingPayment
import cz.vymak.lampyris.ui.dashboard.budgetProgress
import cz.vymak.lampyris.ui.dashboard.dashboardAccounts
import cz.vymak.lampyris.ui.dashboard.pickPrimary
import cz.vymak.lampyris.ui.dashboard.recentTransactions
import cz.vymak.lampyris.ui.dashboard.sameAs
import cz.vymak.lampyris.ui.dashboard.summaryData
import cz.vymak.lampyris.ui.dashboard.upcomingPayments
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.TimeUnit

/**
 * Sends this month's figures to the Lampyris watch app ([WatchSnapshot] as a Data Layer item). Only when a watch with
 * the app is paired ([WearProtocol.CAPABILITY_WATCH]) and Settings → Watch allows it; the token and the server address
 * never leave the phone. Refreshes like the home screen widget: soon after a write, when the look changes (Hide
 * amounts, app lock, language, another data source), when the watch asks and about every hour.
 *
 * Every Play Services call is best effort: a phone without them simply has no watch.
 */
class WearSync(
    context: Context,
    private val repository: FireflyRepository,
    private val settings: SettingsRepository,
) {
    private val context: Context = context.applicationContext

    /** When the last snapshot was sent (this process), for [publishUnlessFresh]. */
    @Volatile
    private var lastPublished: Long = 0

    /**
     * A watch has the app and the sync is on, as [scheduleOrCancelPeriodic] last found (null: not checked yet in this
     * process). False skips the refreshes after writes and on leaving the app for phones without a watch.
     */
    @Volatile
    private var active: Boolean? = null

    /** A paired watch has the Lampyris app. */
    suspend fun hasWatch(): Boolean = try {
        Wearable.getCapabilityClient(context)
            .getCapability(WearProtocol.CAPABILITY_WATCH, CapabilityClient.FILTER_ALL)
            .await()
            .nodes.isNotEmpty()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    /**
     * Builds and sends the snapshot. With the sync turned off it removes what the watch has instead. A failure to load
     * the month's figures (server unreachable) sends nothing and returns false: the watch keeps the last figures and
     * their time (without amounts, if they are to be hidden now). [urgent] wakes the watch at once; the hourly refresh
     * does not need to.
     */
    suspend fun publish(urgent: Boolean = true): Boolean {
        val app = settings.settings.first()
        if (!app.wearSync) {
            clear()
            return true
        }
        if (!hasWatch()) return true
        val snapshot = if (app.dataSourceKey == null) {
            watchSnapshotOf(app, AppTexts.language.tag, summary = null, recent = emptyList(), budgets = emptyList(),
                month = YearMonth.now(), updatedAt = System.currentTimeMillis())
        } else {
            load(app) ?: run {
                if (app.hidden) maskPublished()
                return false
            }
        }
        // Sign-out, another server or Hide amounts while loading: that change sends its own snapshot, this one is old.
        val now = settings.settings.first()
        if (now.dataSourceKey != app.dataSourceKey || now.hidden != app.hidden || !now.wearSync) return true
        put(snapshot, urgent)
        lastPublished = System.currentTimeMillis()
        return true
    }

    /**
     * Removes the amounts from what the watch has, without the server (Hide amounts or the app lock was just turned on,
     * maybe away from a server reachable only at home). The full refresh follows when the server answers.
     */
    suspend fun maskPublished() {
        try {
            val items = Wearable.getDataClient(context).getDataItems(snapshotUri()).await()
            val json = try {
                items.firstOrNull()?.let { DataMapItem.fromDataItem(it).dataMap.getString(WearProtocol.KEY_SNAPSHOT) }
            } finally {
                items.release()
            }
            val current = WearProtocol.decode(json) ?: return
            if (current.state == WatchSnapshot.State.READY && !current.hidden) put(current.masked(), urgent = true)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // No Data Layer: there is no watch showing amounts.
        }
    }

    private suspend fun load(app: AppSettings): WatchSnapshot? = try {
        coroutineScope {
            val today = LocalDate.now()
            val month = YearMonth.from(today)
            val period = Period.month(month)
            val primary = async { runCatchingNonCancel { repository.primaryCurrency() } }
            val summary = async { repository.summary(period.start, period.end) }
            val recent = async { runCatchingNonCancel { recentTransactions(repository.transactions(page = 1).items) } }
            val budgets = async {
                val loaded = repository.budgets(period.start, period.end)
                loaded to AsOf(today, loadMonthSpending(repository, loaded, period, today))
            }
            val accounts = async {
                runCatchingNonCancel { dashboardAccounts(repository.accounts(AccountListType.ASSET)) }
            }
            val paymentsEnd = today.plusDays(WearProtocol.PAYMENT_DAYS)
            val piggyBanks = async { runCatchingNonCancel { repository.piggyBanks().filter { it.active } } }
            val payments = async {
                runCatchingNonCancel {
                    upcomingPayments(repository.subscriptions(today, paymentsEnd), today, paymentsEnd)
                }
            }
            val spentToday = async { runCatchingNonCancel { repository.summary(today, today) } }
            val currency = primary.await()
            val (monthBudgets, asOf) = budgets.await()
            watchSnapshotOf(
                settings = app,
                language = AppTexts.language.tag,
                summary = summaryData(summary.await(), currency),
                recent = recent.await().orEmpty(),
                leftToSpend = leftToSpend(monthBudgets, period, asOf).pickPrimary(currency),
                budgets = budgetProgress(monthBudgets, currency, period, asOf, max = Int.MAX_VALUE),
                accounts = accounts.await().orEmpty(),
                piggyBanks = piggyBanks.await().orEmpty(),
                payments = payments.await().orEmpty(),
                spentToday = spentToday.await()?.let { summaryData(it, currency).spent },
                primary = currency,
                month = month,
                updatedAt = System.currentTimeMillis(),
            )
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private suspend fun put(snapshot: WatchSnapshot, urgent: Boolean) {
        try {
            val request = PutDataMapRequest.create(WearProtocol.PATH_SNAPSHOT).apply {
                dataMap.putString(WearProtocol.KEY_SNAPSHOT, WearProtocol.encode(snapshot))
            }.asPutDataRequest().apply { if (urgent) setUrgent() }
            Wearable.getDataClient(context).putDataItem(request).await()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // No Play Services or no Data Layer: there is no watch to update.
        }
    }

    /** Removes the snapshot from the Data Layer (the sync was turned off): the watch then shows nothing. */
    suspend fun clear() {
        try {
            Wearable.getDataClient(context).deleteDataItems(snapshotUri()).await()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Nothing to remove.
        }
    }

    /** Any node's snapshot item (no host: every node, in practice this phone's own). */
    private fun snapshotUri() = android.net.Uri.Builder().scheme("wear").path(WearProtocol.PATH_SNAPSHOT).build()

    // ---- Scheduling (WorkManager) ----

    /** The hourly refresh, while a watch with the app is paired and Settings → Watch is on. */
    suspend fun scheduleOrCancelPeriodic() {
        val run = settings.settings.first().wearSync && hasWatch()
        active = run
        runCatching {
            val workManager = WorkManager.getInstance(context)
            if (run) {
                val request = PeriodicWorkRequestBuilder<WearRefreshWorker>(PERIOD_MINUTES, TimeUnit.MINUTES)
                    .setInputData(workDataOf(KEY_URGENT to false))
                    .build()
                workManager.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
            } else {
                workManager.cancelUniqueWork(PERIODIC)
            }
        }
    }

    /**
     * A refresh after [delaySeconds]; later calls within the delay push it back (a burst of edits sends once). Without
     * a network constraint: the demo needs none, and an unreachable server is retried by the worker. [watchAsked]: the
 * watch requested it, so it has the app even if the last check found none.
     */
    fun publishSoon(delaySeconds: Long = SOON_DELAY_SECONDS, watchAsked: Boolean = false) {
        if (active == false && !watchAsked) return
        runCatching {
            val request = OneTimeWorkRequestBuilder<WearRefreshWorker>()
                .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(SOON, ExistingWorkPolicy.REPLACE, request)
        }
    }

    /** When the app goes to the background: a refresh unless the watch got figures only minutes ago. */
    fun publishUnlessFresh(now: Long = System.currentTimeMillis()) {
        if (now - lastPublished in 0 until FRESH_MILLIS) return
        publishSoon(delaySeconds = 0)
    }

    companion object {
        internal const val KEY_URGENT = "urgent"
        private const val PERIODIC = "wear-refresh"
        private const val SOON = "wear-refresh-soon"
        private const val PERIOD_MINUTES = 60L
        private const val SOON_DELAY_SECONDS = 10L
        private const val FRESH_MILLIS = 5L * 60 * 1000
    }
}

private suspend fun <T> runCatchingNonCancel(block: suspend () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

/** The watch gets no amounts (Hide amounts, or the app lock unless Settings → Watch allows them). */
private val AppSettings.hidden: Boolean get() = watchHidesAmounts

/**
 * The snapshot for the watch (pure). Not connected ([AppSettings.dataSourceKey] null): just the state. With amounts
 * hidden ([AppSettings.watchHidesAmounts]) no amount is included at all, only names, dates and budget
 * ratios. Never the server address.
 */
internal fun watchSnapshotOf(
    settings: AppSettings,
    language: String,
    summary: SummaryData?,
    recent: List<TransactionGroup>,
    budgets: List<BudgetProgress>,
    month: YearMonth,
    updatedAt: Long,
    leftToSpend: Money? = null,
    primary: Currency? = null,
    accounts: List<Account> = emptyList(),
    piggyBanks: List<PiggyBank> = emptyList(),
    payments: List<UpcomingPayment> = emptyList(),
    spentToday: Money? = null,
): WatchSnapshot {
    if (settings.dataSourceKey == null) {
        return WatchSnapshot(state = WatchSnapshot.State.NOT_CONNECTED, language = language, updatedAt = updatedAt)
    }
    val hidden = settings.hidden
    fun money(value: Money?): WatchMoney? = value?.takeUnless { hidden }?.let(WatchMoney::of)
    return WatchSnapshot(
        state = WatchSnapshot.State.READY,
        language = language,
        demo = settings.connectionMode == ConnectionMode.DEMO,
        hidden = hidden,
        month = month.toString(),
        leftToSpend = money(leftToSpend),
        spent = money(summary?.spent),
        earned = money(summary?.earned),
        hasBudgetLimits = leftToSpend != null,
        recent = recent.take(WearProtocol.MAX_TRANSACTIONS).map { group ->
            WatchTransaction(
                id = group.id,
                date = group.date.toLocalDate().toString(),
                description = group.displayTitle,
                type = when (group.type) {
                    TransactionType.WITHDRAWAL -> "withdrawal"
                    TransactionType.DEPOSIT -> "deposit"
                    TransactionType.TRANSFER -> "transfer"
                    else -> "other"
                },
                amount = money(Money(group.totalAmount, group.first.currency)),
            )
        },
        accounts = accounts.take(WearProtocol.MAX_ACCOUNTS).map { account ->
            WatchAccount(name = account.name, balance = money(Money(account.balance, account.currency)))
        },
        piggyBanks = piggyBanks.take(WearProtocol.MAX_PIGGY_BANKS).map { piggy ->
            val target = piggy.targetAmount?.takeIf { it.signum() > 0 }
            WatchPiggyBank(
                name = piggy.name,
                ratio = target?.let { (piggy.currentAmount.toDouble() / it.toDouble()).coerceIn(0.0, 1.0) },
                saved = money(Money(piggy.currentAmount, piggy.currency)),
                target = target?.let { money(Money(it, piggy.currency)) },
                targetDate = piggy.targetDate?.toString(),
            )
        },
        payments = payments.take(WearProtocol.MAX_PAYMENTS).map { payment ->
            WatchPayment(payment.name, payment.date.toString(), money(Money(payment.amount, payment.currency)))
        },
        spentToday = money(spentToday),
        budgetRatio = budgetRatioOf(budgets, primary),
        budgets = budgets.take(WearProtocol.MAX_BUDGETS).map { budget ->
            WatchBudget(
                name = budget.name,
                ratio = budget.ratio.coerceIn(0.0, WearProtocol.MAX_RATIO),
                spent = money(Money(budget.spent, budget.currency)),
                limit = money(Money(budget.limit, budget.currency)),
                left = money(Money(budget.remaining, budget.currency)),
            )
        },
        updatedAt = updatedAt,
    )
}

/**
 * Spent against the limits of every budget with a limit (all of them, not only those the watch lists), in the primary
 * currency, or the first budget's when none has a limit in it (other currencies are not added up); null without a
 * positive limit. Capped like a single budget's ratio.
 */
internal fun budgetRatioOf(budgets: List<BudgetProgress>, primary: Currency? = null): Double? {
    val currency = budgets.firstOrNull { it.currency.sameAs(primary) }?.currency
        ?: budgets.firstOrNull()?.currency
        ?: return null
    val same = budgets.filter { it.currency.sameAs(currency) }
    val limit = same.fold(java.math.BigDecimal.ZERO) { acc, b -> acc + b.limit }
    if (limit.signum() <= 0) return null
    val spent = same.fold(java.math.BigDecimal.ZERO) { acc, b -> acc + b.spent }
    return (spent.toDouble() / limit.toDouble()).coerceIn(0.0, WearProtocol.MAX_RATIO)
}

/**
 * Runs [WearSync.publish]. An unreachable server is retried a few times (with WorkManager's backoff), then left to the
 * next refresh.
 */
class WearRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val sent = try {
            (applicationContext as LampyrisApp).container.wearSync.publish(
                urgent = inputData.getBoolean(WearSync.KEY_URGENT, true),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            true // Unreadable settings: nothing to send this time.
        }
        return if (sent || runAttemptCount >= MAX_RETRIES) Result.success() else Result.retry()
    }

    private companion object {
        const val MAX_RETRIES = 3
    }
}
