package cz.vymak.lampyris.ui.transactions

import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

/* Fake data for the @Preview functions of this package (no repository needed). */

internal val PreviewToday: LocalDate = LocalDate.of(2026, 12, 10)

private val PreviewCzk = Currency(id = "31", code = "CZK", symbol = "Kč", decimals = 2, name = "Česká koruna")
private val PreviewEur = Currency(id = "1", code = "EUR", symbol = "€", decimals = 2, name = "Euro")

internal fun previewSplit(
    journalId: String,
    type: TransactionType,
    amount: String,
    description: String,
    source: Pair<String, String>,
    destination: Pair<String, String>,
    day: Int = 10,
    hour: Int = 0,
    minute: Int = 0,
    category: String? = null,
    budget: String? = null,
    subscription: String? = null,
    tags: List<String> = emptyList(),
    notes: String? = null,
    reconciled: Boolean = false,
    hasAttachments: Boolean = false,
    foreignAmount: String? = null,
    order: Int = 0,
): TransactionSplit = TransactionSplit(
    journalId = journalId,
    type = type,
    date = OffsetDateTime.of(2026, 12, day, hour, minute, 0, 0, ZoneOffset.ofHours(1)),
    amount = BigDecimal(amount),
    currency = PreviewCzk,
    foreignAmount = foreignAmount?.let(::BigDecimal),
    foreignCurrency = if (foreignAmount != null) PreviewEur else null,
    description = description,
    sourceId = source.first.takeIf { it.isNotEmpty() },
    sourceName = source.second,
    sourceType = previewAccountType(source.first),
    destinationId = destination.first.takeIf { it.isNotEmpty() },
    destinationName = destination.second,
    destinationType = previewAccountType(destination.first),
    categoryId = category?.let { "c-$it" },
    categoryName = category,
    budgetId = budget?.let { "b-$it" },
    budgetName = budget,
    subscriptionId = subscription?.let { "s-$it" },
    subscriptionName = subscription,
    tags = tags,
    notes = notes,
    reconciled = reconciled,
    hasAttachments = hasAttachments,
    order = order,
)

/** Ids starting with "a" are asset accounts, "l" liabilities, "e" expense and "r" revenue accounts. */
private fun previewAccountType(id: String): String? = when (id.firstOrNull()) {
    'a' -> "Asset account"
    'l' -> "Mortgage"
    'e' -> "Expense account"
    'r' -> "Revenue account"
    else -> null
}

private val Checking = "a1" to "Běžný účet"
private val Savings = "a2" to "Spořicí účet"

internal fun previewSplitGroup(): TransactionGroup = TransactionGroup(
    id = "41",
    title = "Velký nákup Albert",
    splits = listOf(
        previewSplit(
            journalId = "411",
            type = TransactionType.WITHDRAWAL,
            amount = "1249.90",
            description = "Potraviny",
            source = Checking,
            destination = "e1" to "Albert",
            hour = 17,
            minute = 42,
            category = "Potraviny",
            budget = "Domácnost",
            tags = listOf("nákup", "rodina"),
            reconciled = true,
        ),
        previewSplit(
            journalId = "412",
            type = TransactionType.WITHDRAWAL,
            amount = "389",
            description = "Drogerie",
            source = Checking,
            destination = "e1" to "Albert",
            hour = 17,
            minute = 42,
            category = "Drogerie",
            notes = "Prací gel a zubní pasta.",
            order = 1,
        ),
        previewSplit(
            journalId = "413",
            type = TransactionType.WITHDRAWAL,
            amount = "120",
            description = "Květiny",
            source = Checking,
            destination = "e1" to "Albert",
            hour = 17,
            minute = 42,
            category = "Dárky",
            hasAttachments = true,
            order = 2,
        ),
    ),
)

internal fun previewGroups(): List<TransactionGroup> = listOf(
    TransactionGroup(
        id = "40",
        title = null,
        splits = listOf(
            previewSplit(
                "401", TransactionType.DEPOSIT, "48500", "Výplata", "r1" to "Zaměstnavatel s.r.o.", Checking,
                category = "Mzda",
            ),
        ),
    ),
    previewSplitGroup(),
    TransactionGroup(
        id = "39",
        title = null,
        splits = listOf(
            previewSplit(
                "391", TransactionType.TRANSFER, "5000", "Spoření", Checking, Savings,
            ),
        ),
    ),
    TransactionGroup(
        id = "38",
        title = null,
        splits = listOf(
            previewSplit(
                "381", TransactionType.WITHDRAWAL, "299", "Netflix", Checking, "e2" to "Netflix",
                day = 9, category = "Předplatné", subscription = "Netflix",
            ),
        ),
    ),
    TransactionGroup(
        id = "37",
        title = null,
        splits = listOf(
            previewSplit(
                "371", TransactionType.WITHDRAWAL, "1840.50", "Hotel Wien", Checking, "e3" to "Hotel Wien",
                day = 9, category = "Cestování", foreignAmount = "74.90",
            ),
        ),
    ),
    TransactionGroup(
        id = "36",
        title = null,
        splits = listOf(
            previewSplit(
                "361", TransactionType.WITHDRAWAL, "12500", "Splátka hypotéky", Checking, "l1" to "Hypotéka",
                day = 8, category = "Bydlení",
            ),
        ),
    ),
)
