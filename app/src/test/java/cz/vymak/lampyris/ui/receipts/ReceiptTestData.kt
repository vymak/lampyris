package cz.vymak.lampyris.ui.receipts

import cz.vymak.lampyris.domain.ai.ReceiptScan
import cz.vymak.lampyris.domain.model.Account
import cz.vymak.lampyris.domain.model.AccountSuggestion
import cz.vymak.lampyris.domain.model.AccountType
import cz.vymak.lampyris.domain.model.Currency
import cz.vymak.lampyris.domain.model.TransactionGroup
import cz.vymak.lampyris.domain.model.TransactionSplit
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.editor.ScannableKind
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

internal val czk = Currency(id = "1", code = "CZK", symbol = "Kč")
internal val eur = Currency(id = "2", code = "EUR", symbol = "€")

internal fun day(text: String): LocalDate = LocalDate.parse(text)

internal fun testRow(key: Long = 1, change: ReceiptRow.() -> ReceiptRow = { this }): ReceiptRow = ReceiptRow(
    key = key,
    file = File("IMG_$key.png"),
    name = "IMG_$key.png",
    kind = ScannableKind.IMAGE,
    mime = "image/png",
    digest = "digest$key",
    downscaled = false,
    date = day("2026-12-10"),
    accountId = "1",
    currency = czk,
).change()

internal fun testScan(
    merchant: String? = "Albert",
    date: LocalDate? = day("2026-12-08"),
    total: String? = "1275.5",
    currencyCode: String? = "CZK",
    description: String? = "Nákup potravin – Albert",
    categoryName: String? = "Potraviny",
    notes: String? = "Rohlík 2× 7,80",
    warnings: List<String> = listOf(" Součet položek nesedí ", ""),
) = ReceiptScan(
    merchant = merchant,
    date = date,
    total = total?.let(::BigDecimal),
    currencyCode = currencyCode,
    items = emptyList(),
    description = description,
    categoryName = categoryName,
    notes = notes,
    warnings = warnings,
)

internal fun testSplit(
    journalId: String,
    amount: String,
    date: String = "2026-12-10",
    destinationName: String? = "Bistro",
    description: String = destinationName.orEmpty(),
    type: TransactionType = TransactionType.WITHDRAWAL,
    currency: Currency = czk,
    foreignAmount: String? = null,
    foreignCurrency: Currency? = null,
    categoryName: String? = null,
    budgetId: String? = null,
    hasAttachments: Boolean = false,
    destinationType: String? = "Expense account",
    tags: List<String> = emptyList(),
    notes: String? = null,
    subscriptionId: String? = null,
    reconciled: Boolean = false,
    sourceId: String? = "1",
    order: Int = 0,
) = TransactionSplit(
    journalId = journalId,
    type = type,
    date = OffsetDateTime.parse("${date}T10:00:00+01:00"),
    amount = BigDecimal(amount),
    currency = currency,
    foreignAmount = foreignAmount?.let(::BigDecimal),
    foreignCurrency = foreignCurrency,
    description = description,
    sourceId = sourceId,
    sourceName = "Běžný účet",
    sourceType = "Asset account",
    destinationId = "50",
    destinationName = destinationName,
    destinationType = destinationType,
    categoryId = null,
    categoryName = categoryName,
    budgetId = budgetId,
    budgetName = null,
    subscriptionId = subscriptionId,
    subscriptionName = null,
    tags = tags,
    notes = notes,
    reconciled = reconciled,
    hasAttachments = hasAttachments,
    order = order,
)

internal fun testGroup(id: String, vararg splits: TransactionSplit, title: String? = null) =
    TransactionGroup(id = id, title = title, splits = splits.toList())

internal fun testAccount(id: String, currency: Currency = czk, active: Boolean = true, type: AccountType = AccountType.ASSET) = Account(
    id = id,
    name = "Účet $id",
    type = type,
    role = "defaultAsset",
    currency = currency,
    balance = BigDecimal.ZERO,
    balanceInPrimary = null,
    active = active,
    includeInNetWorth = true,
    accountNumber = null,
    iban = null,
    liabilityType = null,
    liabilityDirection = null,
    notes = null,
    lastActivity = null,
    order = null,
    groupTitle = null,
)

internal fun expense(id: String, name: String) =
    AccountSuggestion(id = id, name = name, nameWithBalance = null, type = "Expense account", currency = null)
