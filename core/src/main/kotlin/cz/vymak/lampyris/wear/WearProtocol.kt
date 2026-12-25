package cz.vymak.lampyris.wear

import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.Money
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.math.BigDecimal

/*
 * What the phone app tells the watch app over the Wearable Data Layer (play-services-wearable). The phone keeps the
 * token and the server address: the watch only ever gets this month's figures as one [WatchSnapshot], and asks for a
 * fresh one with a message to [WearProtocol.PATH_REFRESH]. Pure Kotlin, shared by :app and :wear.
 */

object WearProtocol {
    /** Bumped when [WatchSnapshot] changes incompatibly; a watch ignores snapshots of another version. */
    const val VERSION: Int = 1

    /** DataItem with the current [WatchSnapshot] (phone → watch). */
    const val PATH_SNAPSHOT: String = "/lampyris/snapshot"

    /** Key of the snapshot JSON inside the DataItem's DataMap. */
    const val KEY_SNAPSHOT: String = "snapshot"

    /** Message asking the phone for a fresh snapshot (watch → phone), no payload. */
    const val PATH_REFRESH: String = "/lampyris/refresh"

    /** Capability the watch app announces (res/values/wear.xml of :wear); the phone sends only when one is found. */
    const val CAPABILITY_WATCH: String = "lampyris_wear"

    /** Capability the phone app announces (res/values/wear.xml of :app); the watch asks only such a node. */
    const val CAPABILITY_PHONE: String = "lampyris_phone"

    /** Most recent transactions in a snapshot. */
    const val MAX_TRANSACTIONS: Int = 8

    /** Most asset accounts in a snapshot. */
    const val MAX_ACCOUNTS: Int = 8

    /** Most budgets (with a limit this month) in a snapshot. */
    const val MAX_BUDGETS: Int = 6

    /** Most active piggy banks in a snapshot. */
    const val MAX_PIGGY_BANKS: Int = 8

    /** Most upcoming subscription payments in a snapshot. */
    const val MAX_PAYMENTS: Int = 8

    /** Upcoming subscription payments are those in the next this many days (as the phone's Overview). */
    const val PAYMENT_DAYS: Long = 30

    /** A ratio above this (overspent many times, or spending against a zero limit) is sent as this. */
    const val MAX_RATIO: Double = 9.99

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun encode(snapshot: WatchSnapshot): String = json.encodeToString(WatchSnapshot.serializer(), snapshot)

    /** The snapshot in [text], or null when it is unreadable or of another [VERSION]. */
    fun decode(text: String?): WatchSnapshot? {
        if (text.isNullOrBlank()) return null
        val snapshot = runCatching { json.decodeFromString(WatchSnapshot.serializer(), text) }.getOrNull() ?: return null
        return snapshot.takeIf { it.version == VERSION }
    }
}

/** An amount as sent to the watch (BigDecimal as a plain string, never a double). */
@Serializable
data class WatchMoney(val amount: String, val code: String, val symbol: String, val decimals: Int) {
    fun toMoney(): Money = Money(BigDecimal(amount), Currency(id = "", code = code, symbol = symbol, decimals = decimals))

    companion object {
        fun of(money: Money): WatchMoney =
            WatchMoney(money.amount.toPlainString(), money.currency.code, money.currency.symbol, money.currency.decimals)
    }
}

/** One recent transaction: [type] is "withdrawal", "deposit", "transfer" or "other"; [date] an ISO date. */
@Serializable
data class WatchTransaction(
    val id: String,
    val date: String,
    val description: String,
    val type: String,
    /** Positive; null while amounts are hidden. */
    val amount: WatchMoney? = null,
)

/** An active asset account in the phone app's order; [balance] is null while amounts are hidden. */
@Serializable
data class WatchAccount(val name: String, val balance: WatchMoney? = null)

/** A budget with a limit this month: [ratio] is spent / limit (capped at [WearProtocol.MAX_RATIO]). */
@Serializable
data class WatchBudget(
    val name: String,
    val ratio: Double,
    /** Null while amounts are hidden. */
    val spent: WatchMoney? = null,
    val limit: WatchMoney? = null,
    /** Left of the limits that are not over, negative when overspent; older phones send none, then [limit] minus [spent]. */
    val left: WatchMoney? = null,
)

/**
 * An active piggy bank: [ratio] is saved / target (0–1), null without a target; [targetDate] an ISO date. The amounts
 * are null while amounts are hidden.
 */
@Serializable
data class WatchPiggyBank(
    val name: String,
    val ratio: Double? = null,
    val saved: WatchMoney? = null,
    val target: WatchMoney? = null,
    val targetDate: String? = null,
)

/** An expected subscription payment that is not paid yet: [date] an ISO date; [amount] null while hidden. */
@Serializable
data class WatchPayment(val name: String, val date: String, val amount: WatchMoney? = null)

/**
 * This month's figures for the watch, the same as the phone's Overview and home screen widget. [hidden] (Hide amounts
 * or the app lock on the phone): no amount is sent at all, only names, dates and budget ratios. [language] is the
 * phone app's language ("cs" or "en"); the watch shows its texts and formats amounts in it.
 */
@Serializable
data class WatchSnapshot(
    val version: Int = WearProtocol.VERSION,
    val state: State,
    val language: String,
    val demo: Boolean = false,
    val hidden: Boolean = false,
    /** "2026-12"; null when not connected. */
    val month: String? = null,
    val leftToSpend: WatchMoney? = null,
    val spent: WatchMoney? = null,
    val earned: WatchMoney? = null,
    /** The server has budget limits: the headline is "Zbývá utratit" (also when [hidden] leaves [leftToSpend] out). */
    val hasBudgetLimits: Boolean = false,
    val recent: List<WatchTransaction> = emptyList(),
    /** Active asset accounts with their current balances (added in 0.8.0; older phones send none). */
    val accounts: List<WatchAccount> = emptyList(),
    val budgets: List<WatchBudget> = emptyList(),
    /** Active piggy banks in the phone's order (added in 0.8.0). */
    val piggyBanks: List<WatchPiggyBank> = emptyList(),
    /** Unpaid subscription payments of the next [WearProtocol.PAYMENT_DAYS] days, soonest first (added in 0.8.0). */
    val payments: List<WatchPayment> = emptyList(),
    /** Spent today (primary currency), for the complication; null while hidden or unknown (added in 0.8.0). */
    val spentToday: WatchMoney? = null,
    /** Spent in all budgets with a limit this month against their limits (primary currency), for the complication. */
    val budgetRatio: Double? = null,
    /** Epoch millis when the phone loaded the figures. */
    val updatedAt: Long,
) {
    /** The same snapshot without any amount: Hide amounts or the app lock was turned on after it was sent. */
    fun masked(): WatchSnapshot = copy(
        hidden = true,
        leftToSpend = null,
        spent = null,
        earned = null,
        recent = recent.map { it.copy(amount = null) },
        accounts = accounts.map { it.copy(balance = null) },
        budgets = budgets.map { it.copy(spent = null, limit = null, left = null) },
        piggyBanks = piggyBanks.map { it.copy(saved = null, target = null) },
        payments = payments.map { it.copy(amount = null) },
        spentToday = null,
    )

    enum class State {
        /** The phone app has no server and is not in the demo (or was signed out). */
        NOT_CONNECTED,

        /** Figures of the month in [month]. */
        READY,
    }
}
