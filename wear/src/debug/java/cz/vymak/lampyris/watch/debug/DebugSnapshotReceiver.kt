package cz.vymak.lampyris.watch.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import cz.vymak.lampyris.watch.data.WatchLanguage
import cz.vymak.lampyris.watch.data.WatchStore
import cz.vymak.lampyris.watch.data.WatchSurfaces
import cz.vymak.lampyris.wear.WatchAccount
import cz.vymak.lampyris.wear.WatchBudget
import cz.vymak.lampyris.wear.WatchMoney
import cz.vymak.lampyris.wear.WatchPayment
import cz.vymak.lampyris.wear.WatchPiggyBank
import cz.vymak.lampyris.wear.WatchSnapshot
import cz.vymak.lampyris.wear.WatchTransaction
import cz.vymak.lampyris.wear.WearProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth

/**
 * Debug builds only: stores a sample snapshot as if the phone had sent it, for the emulator (no paired phone).
 *
 * `adb shell am broadcast -a cz.vymak.lampyris.watch.DEBUG_SNAPSHOT -p cz.vymak.lampyris.debug
 *  --es variant ready|hidden|nolimits|stale|notconnected|clear --es lang cs|en`
 */
class DebugSnapshotReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val variant = intent.getStringExtra("variant") ?: "ready"
        val language = intent.getStringExtra("lang") ?: "cs"
        val snapshot = sample(variant, language)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                WatchStore.get(context).save(snapshot?.let(WearProtocol::encode))
                snapshot?.let { WatchLanguage.apply(context, it.language) }
                WatchSurfaces.update(context)
            } finally {
                pending.finish()
            }
        }
    }

    private fun sample(variant: String, language: String): WatchSnapshot? {
        val now = System.currentTimeMillis()
        if (variant == "clear") return null
        if (variant == "notconnected") {
            return WatchSnapshot(state = WatchSnapshot.State.NOT_CONNECTED, language = language, updatedAt = now)
        }
        val cs = language == "cs"
        val today = LocalDate.now()
        fun czk(amount: String) = WatchMoney(amount, "CZK", "Kč", 2)
        val recent = listOf(
            WatchTransaction("1", today.toString(), if (cs) "Albert, nákup" else "Albert groceries", "withdrawal", czk("842.50")),
            WatchTransaction("2", today.minusDays(1).toString(), if (cs) "Kavárna Místo" else "Café Misto", "withdrawal", czk("128")),
            WatchTransaction("3", today.minusDays(1).toString(), if (cs) "Výplata" else "Salary", "deposit", czk("48500")),
            WatchTransaction("4", today.minusDays(2).toString(), if (cs) "Spoření" else "Savings", "transfer", czk("5000")),
            WatchTransaction("5", today.minusDays(3).toString(), 
                if (cs) "Benzina Praha 4 – Pankrác" else "Benzina Prague 4 – Pankrac",
                "withdrawal", czk("1650.40")),
            WatchTransaction("6", today.minusDays(4).toString(), "Netflix", "withdrawal", czk("329")),
        )
        val budgets = listOf(
            WatchBudget(if (cs) "Jídlo" else "Groceries", 0.62, czk("6200"), czk("10000")),
            WatchBudget(if (cs) "Restaurace" else "Eating out", 0.91, czk("2730"), czk("3000")),
            WatchBudget(if (cs) "Doprava" else "Transport", 1.18, czk("2950"), czk("2500")),
            WatchBudget(if (cs) "Zábava a předplatné" else "Fun and subscriptions", 0.35, czk("700"), czk("2000")),
        )
        val accounts = listOf(
            WatchAccount(if (cs) "Běžný účet" else "Current account", czk("24310.55")),
            WatchAccount(if (cs) "Spořicí účet" else "Savings account", czk("152000")),
            WatchAccount(if (cs) "Hotovost" else "Cash", czk("1840")),
            WatchAccount(if (cs) "Kreditní karta" else "Credit card", czk("-3215.40")),
        )
        val piggyBanks = listOf(
            WatchPiggyBank(if (cs) "Dovolená" else "Holiday", 0.64, czk("32000"), czk("50000"), today.plusMonths(6).toString()),
            WatchPiggyBank(if (cs) "Nový telefon" else "New phone", 1.0, czk("18000"), czk("18000")),
            WatchPiggyBank(if (cs) "Rezerva" else "Rainy day", null, czk("12500")),
        )
        val payments = listOf(
            WatchPayment(if (cs) "Nájem" else "Rent", today.plusDays(1).toString(), czk("15500")),
            WatchPayment("Spotify", today.plusDays(4).toString(), czk("199")),
            WatchPayment(if (cs) "Pojištění auta" else "Car insurance", today.plusDays(12).toString(), czk("1240")),
        )
        val snapshot = WatchSnapshot(
            state = WatchSnapshot.State.READY,
            language = language,
            demo = true,
            month = YearMonth.now().toString(),
            leftToSpend = czk("5020"),
            spent = czk("18430.90"),
            earned = czk("48500"),
            hasBudgetLimits = true,
            recent = recent,
            accounts = accounts,
            budgets = budgets,
            budgetRatio = 0.71,
            piggyBanks = piggyBanks,
            payments = payments,
            spentToday = czk("842.50"),
            updatedAt = if (variant == "stale") now - 3 * 60 * 60 * 1000L else now,
        )
        return when (variant) {
            "hidden" -> snapshot.masked()
            "nolimits" -> snapshot.copy(leftToSpend = null, hasBudgetLimits = false, budgets = emptyList(), budgetRatio = null)
            else -> snapshot
        }
    }
}
