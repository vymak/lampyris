package cz.vymak.lampyris.data.demo

import cz.vymak.lampyris.domain.FireflyRepository
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.ServerInfo
import cz.vymak.lampyris.domain.model.Suggestion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.time.Clock
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Offline [FireflyRepository] with realistic sample data (demo mode and screenshots).
 *
 * The data lives in memory and is writable: transactions can be created, edited and deleted, piggy banks changed.
 * Everything is generated on first use from a fixed seed relative to [clock]'s today (about four months of history
 * ending today), with texts in the UI language of that moment (Czech or English, see [DemoSeed]; amounts, dates and
 * ids are the same in both); restarting the app or [resetDemoData] restores the original data. Balances, budgets, charts and summaries are always
 * computed from the current transaction list, so they stay consistent after edits.
 *
 * Conventions that the remote repository may not share exactly:
 * - transaction currency = currency of the asset (or liability) side; a different `currencyCode` in a draft is ignored;
 * - charts, [expensesByCategory], [expensesByBudget], [budgets], [categories] and the income and expenses of [summary]
 *   convert other currencies to CZK at a fixed demo rate (1 EUR = 24.35 Kč), as a server that converts does; the net worth
 *   and the subscriptions of [summary] are per currency;
 * - [autocompleteDescriptions] returns the transaction group id as [Suggestion.id].
 *
 * Derived data (balances per day, budget spending, sorted lists) is cached in the ledger's [DemoIndex] and rebuilt only
 * after a write, so the many parallel reads of a dashboard are cheap. The calls themselves
 * are in [LedgerFireflyRepository].
 *
 * @param clock source of "today" for the generated data and for balances.
 * @param latencyMs simulated network delay per call so loading states are visible (applied before taking the lock,
 *   so parallel calls wait together); 0 in tests.
 */
class DemoFireflyRepository(
    clock: Clock = Clock.systemDefaultZone(),
    private val latencyMs: Long = DEFAULT_LATENCY_MS,
    /** Whole months of sample transactions before the running one. */
    private val historyMonths: Long = DemoSeed.HISTORY_MONTHS,
) : LedgerFireflyRepository(clock) {

    /** The current data; null until first use. Guarded by [mutex]. */
    private var currentLedger: DemoLedger? = null

    /** The day the limits of the automatic budgets were last looked after ([createDueLimits]). */
    private var limitsDay: LocalDate? = null

    /**
     * The data, generated on first use in the UI language of that moment. Of what the ledger does by itself the demo only
     * makes the budget limits of a period that begins while the app runs; its recurrences create nothing.
     */
    override fun openLedger(): DemoLedger {
        val ledger = currentLedger ?: seeded().also { currentLedger = it }
        val today = today()
        if (limitsDay != today) {
            ledger.createDueLimits(today)
            limitsDay = today
        }
        return ledger
    }

    private fun seeded(): DemoLedger = DemoSeed.create(today(), clock.zone, historyMonths).also { it.clock = clock }

    override suspend fun beforeCall() {
        prewarm()
        simulateLatency()
    }

    private suspend fun simulateLatency() {
        if (latencyMs > 0) delay(latencyMs)
    }

    private val warmUpScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val warmUpStarted = AtomicBoolean(false)

    /**
     * Starts generating the sample data and its derived data in the background (once), so the first screen does not
     * pay for it after its simulated latency. Called by the first read; the shell may call it when demo mode starts.
     */
    fun prewarm() {
        if (warmUpStarted.compareAndSet(false, true)) {
            // A failure here is ignored: the first read builds the data again and reports the error.
            warmUpScope.launch { runCatching { mutex.withLock { openLedger().index } } }
        }
    }

    /**
     * Throws away every change of the demo and generates the sample data again, in the CURRENT UI language
     * ([cz.vymak.lampyris.i18n.AppTexts.language]); then emits on [changes] so every screen reloads. Call it after the
     * language changed.
     *
     * Everything the demo keeps in the ledger starts over: transactions, accounts, budgets, categories, tags, piggy
     * banks, subscriptions, object groups, rules, recurrences (with the occurrences created by "create now"). Ids of
     * new objects continue after the old ones ([DemoLedger.continueIdsAfter]), so the demo attachments, which
     * live outside the ledger, and the links, which are taken over, stay with the seeded transactions they belonged to
     * (the same ids in every language) and never attach to a different object.
     *
     * Runs in the background (amounts and dates do not change, only the texts); [Job.join] waits for it. Reads that
     * come before it finishes see the old data and reload on the change.
     */
    fun resetDemoData(): Job = warmUpScope.launch {
        // A failure keeps the old data (an uncaught exception here would end the app).
        runCatching { reseed() }
        notifyChanged(byUser = false)
    }

    private suspend fun reseed() {
        mutex.withLock {
            // Never used yet (e.g. a server account): the first read seeds it in the language of that moment.
            val previous = currentLedger ?: return
            val fresh = seeded()
            fresh.continueIdsAfter(previous)
            fresh.links += previous.links
            fresh.dropOrphans() // links of transactions the user had made
            fresh.index // derived data now, not on the first read after the reload
            currentLedger = fresh
        }
    }

    override suspend fun serverInfo(): ServerInfo {
        simulateLatency()
        return ServerInfo(
            version = "demo",
            apiVersion = "demo",
            userEmail = "demo@lampyris.app",
            primaryCurrency = DemoCurrencies.CZK,
        )
    }

    override suspend fun primaryCurrency(): Currency = DemoCurrencies.CZK

    companion object {
        /** Default simulated network delay per call. */
        const val DEFAULT_LATENCY_MS: Long = 120
    }
}
