package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.data.demo.LedgerCurrencies
import cz.vymak.lampyris.data.demo.demoLocale
import cz.vymak.lampyris.domain.model.Currency
import java.math.BigDecimal

/**
 * The currencies of the offline mode, the [primary] one first. There are no exchange rates offline, so [convert] works
 * only within one currency and amounts in other currencies are shown on their own, never added up with a made-up rate.
 * The id of a currency is its ISO code.
 */
internal class LocalCurrencies(primaryCode: String) : LedgerCurrencies {

    override val primary: Currency = requireNotNull(find(primaryCode)) { "unknown currency" }

    override val all: List<Currency> = listOf(primary) + available().filter { it.code != primary.code }

    override fun byCode(code: String?): Currency? {
        val clean = code?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return all.firstOrNull { it.code.equals(clean, ignoreCase = true) }
    }

    override fun byId(id: String?): Currency? = byCode(id)

    override fun convert(amount: BigDecimal, from: Currency, to: Currency): BigDecimal? =
        if (from.code == to.code) amount else null

    companion object {
        /** Code, symbol. Only currencies with at most two decimals, the precision of the ledger. */
        private val SYMBOLS: List<Pair<String, String>> = listOf(
            "CZK" to "Kč", "EUR" to "€", "USD" to "$", "GBP" to "£", "PLN" to "zł", "HUF" to "Ft", "CHF" to "CHF",
            "SEK" to "kr", "NOK" to "kr", "DKK" to "kr", "RON" to "lei", "RSD" to "RSD", "UAH" to "₴", "TRY" to "₺",
            "ISK" to "kr", "CAD" to "CA$", "AUD" to "A$", "NZD" to "NZ$", "JPY" to "¥", "CNY" to "CN¥", "KRW" to "₩",
            "INR" to "₹", "SGD" to "S$", "HKD" to "HK$", "TWD" to "NT$", "THB" to "฿", "MYR" to "RM", "IDR" to "Rp",
            "PHP" to "₱", "VND" to "₫", "ILS" to "₪", "AED" to "AED", "SAR" to "SAR", "ZAR" to "R", "BRL" to "R$",
            "MXN" to "MX$",
        )

        private val WITHOUT_DECIMALS = setOf("ISK", "JPY", "KRW", "VND")

        /** Every currency, named in the UI language. */
        fun available(): List<Currency> = SYMBOLS.map { (code, symbol) -> currency(code, symbol) }

        fun find(code: String): Currency? =
            SYMBOLS.firstOrNull { it.first.equals(code.trim(), ignoreCase = true) }?.let { currency(it.first, it.second) }

        /** The currency of the phone's region when the offline mode knows it, else the euro. */
        fun suggestedCode(locale: java.util.Locale): String {
            val local = runCatching { java.util.Currency.getInstance(locale)?.currencyCode }.getOrNull()
            return local?.takeIf { find(it) != null } ?: "EUR"
        }

        private fun currency(code: String, symbol: String) = Currency(
            id = code,
            code = code,
            symbol = symbol,
            decimals = if (code in WITHOUT_DECIMALS) 0 else 2,
            name = runCatching { java.util.Currency.getInstance(code).getDisplayName(demoLocale()) }.getOrDefault(code),
        )
    }
}
