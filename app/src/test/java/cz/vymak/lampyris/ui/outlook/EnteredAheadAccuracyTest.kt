package cz.vymak.lampyris.ui.outlook

import cz.vymak.lampyris.domain.model.Recurrence
import cz.vymak.lampyris.domain.model.Subscription
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.TransactionType.DEPOSIT
import cz.vymak.lampyris.domain.model.TransactionType.WITHDRAWAL
import cz.vymak.lampyris.ui.history.HistoryEntry
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.entry
import cz.vymak.lampyris.ui.history.recurrence
import cz.vymak.lampyris.ui.regular.contract
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

/**
 * How often a payment entered ahead is taken for what it is, on made-up payments whose truth is known: the next salary, rent or
 * bill itself, or something that comes beside it. The names are those people and banks really write. To count a rent twice is worse
 * than to miss a bonus, so the first has to be right nearly always and the second most of the time.
 */
class EnteredAheadAccuracyTest {

    /** [usual]: what the payment is called every month (# is the month); [next]: the one entered ahead; [beside]: something else. */
    private class Kind(
        val name: String,
        val party: String,
        val type: TransactionType,
        val price: IntRange,
        val usual: List<String>,
        val next: List<String>,
        val beside: List<String>,
    )

    private val kinds = listOf(
        Kind(
            "salary", "Firma s.r.o.", DEPOSIT, 25_000..70_000,
            usual = listOf("Mzda", "Výplata", "Mzda #", "Příchozí platba", "Firma s.r.o.", "Plat #", "Salary"),
            next = listOf("Mzda", "Výplata", "Mzda leden", "Lednová výplata", "Leden", "Firma s.r.o.", "Mzda 1/2027", "Mzda a odměna", "Výplata + bonus", "Doplatek mzdy", "January salary"),
            beside = listOf("13. plat", "13. mzda", "Bonus", "Roční odměna", "Prémie", "Mimořádná odměna", "Vánoční bonus", "Odměna", "Bonus 2026"),
        ),
        Kind(
            "agreement", "Agentura", DEPOSIT, 8_000..20_000,
            usual = listOf("Odměna z dohody", "Odměna DPP #", "Odměna", "Agentura", "Příchozí platba"),
            next = listOf("Odměna z dohody leden", "Odměna", "Odměna DPP", "Agentura", "Leden"),
            beside = listOf("Roční bonus", "Prémie"),
        ),
        Kind(
            "rent", "Jan Novák", WITHDRAWAL, 9_000..24_000,
            usual = listOf("Nájem", "Nájem #", "Bydlení", "Nájem + služby", "Rent", "Nájemné"),
            next = listOf("Nájem", "Nájem leden", "Nájem 1/2027", "Nájem a služby", "Nájem + záloha na služby leden", "Nájem a doplatek", "Leden", "Jan Novák", "Bydlení leden", "Lednový nájem"),
            beside = listOf("Vyúčtování", "Vyúčtování služeb", "Roční vyúčtování", "Kauce", "Doplatek za energie", "Nedoplatek", "Vyúčtování služeb 2026"),
        ),
        Kind(
            "standing order", "Jan Novák", WITHDRAWAL, 9_000..24_000,
            usual = listOf("Trvalý příkaz", "Jan Novák", "Platba"),
            next = listOf("Nájem", "Nájem leden", "Trvalý příkaz", "Jan Novák", "Nájem + nedoplatek", "Leden", "Doplatek"),
            beside = listOf("Roční vyúčtování", "Kauce", "Vyúčtování služeb 2026"),
        ),
        Kind(
            "advances", "ČEZ", WITHDRAWAL, 1_200..4_500,
            usual = listOf("Záloha", "Záloha #", "Záloha na elektřinu", "ČEZ"),
            next = listOf("Záloha", "Záloha leden", "Lednová záloha", "ČEZ", "Záloha na elektřinu"),
            beside = listOf("Roční vyúčtování", "Vyúčtování elektřiny 2026"),
        ),
        Kind(
            "phone", "T-Mobile", WITHDRAWAL, 300..1_500,
            usual = listOf("Vyúčtování služeb", "Faktura #", "T-Mobile", "Telefon"),
            next = listOf("Vyúčtování služeb", "Vyúčtování", "Faktura leden", "T-Mobile", "Telefon", "Vyúčtování leden"),
            beside = emptyList(),
        ),
    )

    /** Whether the regular payment of [kind] is still expected beside the one entered ahead, which is it or something else when it [isBeside]. */
    private fun isExpected(kind: Kind, random: Random, isBeside: Boolean, say: (String) -> Unit): Boolean {
        val months = listOf("leden", "únor", "březen", "duben", "květen", "červen", "červenec", "srpen", "září", "říjen", "listopad", "prosinec")
        val price = random.nextInt(kind.price.first, kind.price.last)
        val varies = kind.type == DEPOSIT && random.nextBoolean()
        val dayOfMonth = random.nextInt(2, 19)
        val name = kind.usual.random(random)
        val kept = random.nextInt(4)
        fun pay(date: String, amount: Int, description: String, subscriptionId: String? = null) = entry(date, "$amount", kind.party, kind.type, subscriptionId, description = description)
        val isLinked = kind.type == WITHDRAWAL && kept == 1
        val paid: List<HistoryEntry> = (1..12).map { month ->
            val amount = if (varies) (price * random.nextDouble(0.95, 1.05)).toInt() else price
            pay("2026-%02d-%02d".format(month, dayOfMonth), amount, name.replace("#", months[month - 1]), "s".takeIf { isLinked })
        }
        val subscriptions: List<Subscription> = if (isLinked) listOf(contract("s", if (kind.name == "rent") "Nájem" else kind.party, "2026-01-%02d".format(dayOfMonth), price)) else emptyList()
        val title = if (kind.name == "rent") "Nájem" else if (kind.name == "salary") "Mzda" else kind.party
        val recurrences: List<Recurrence> = if (kept == 2) listOf(recurrence("r", title, "$price", dayOfMonth, party = kind.party, type = kind.type)) else emptyList()
        val planned = (if (isBeside) kind.beside else kind.next).random(random)
        // A settlement or a bonus costs anything; the payment itself about what it does, an income sometimes less or with a bonus.
        val share = when {
            isBeside -> random.nextDouble(0.3, 1.3)
            kind.type == DEPOSIT -> random.nextDouble(0.8, 1.4)
            random.nextBoolean() -> 1.0
            else -> random.nextDouble(0.9, 1.2)
        }
        val date = day("2027-01-%02d".format(dayOfMonth)).plusDays(random.nextLong(-4, 5))
        val list = weeklyShopping(30) + paid.filter { !it.date.isAfter(day("2026-12-22")) } + pay(date.toString(), (price * share).toInt(), planned)
        say("${kind.name}: $name, $planned ${"%.2f".format(share)}, kept $kept")
        return outlookSource(list, subscriptions = subscriptions, recurrences = recurrences).look().events.any { it.kind != OutlookEventKind.PLANNED }
    }

    @Test
    fun `an ordinary payment entered ahead counts once, and most of what comes beside it is known`() {
        val random = Random(20261225)
        val twice = ArrayList<String>()
        for (kind in kinds) {
            val missed = ArrayList<String>()
            repeat(PER_KIND) {
                var said = ""
                if (isExpected(kind, random, isBeside = false) { said = it }) twice += said
                if (kind.beside.isNotEmpty() && !isExpected(kind, random, isBeside = true) { said = it }) missed += said
            }
            // Measured 2 to 4 %: what costs the same as the payment may be the payment.
            assertTrue(missed.size <= PER_KIND / 15, "${kind.name}: ${missed.size} missed, ${missed.take(10)}")
        }
        // Measured none.
        assertTrue(twice.size <= 2, "${twice.size} counted twice: ${twice.take(10)}")
    }

    private companion object {
        const val PER_KIND = 300
    }
}
