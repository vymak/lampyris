package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.data.demo.LedgerCurrencies
import cz.vymak.lampyris.data.demo.demoLocale
import cz.vymak.lampyris.domain.model.Currency
import java.math.BigDecimal
import java.util.Locale

/**
 * The currencies of the offline mode, the [primary] one first. There are no exchange rates offline, so [convert] works
 * only within one currency and amounts in other currencies are shown on their own, never added up with a made-up rate.
 * The id of a currency is its ISO code.
 *
 * [all] is offered for accounts and as the main currency: the current currencies with at most two decimals, the
 * precision of the ledger. The list and the decimals are the app's own, because those of the phone depend on its Android
 * version; only the names come from there. A payment abroad may be in more of them, see [foreignByCode].
 */
internal class LocalCurrencies(primaryCode: String) : LedgerCurrencies {

    /** Codes met in the stored data that this version does not know otherwise. */
    private val unknown = HashMap<String, Currency>()

    override val primary: Currency = requireNotNull(stored(primaryCode)) { "unknown currency" }

    override val all: List<Currency> = listOf(primary) + available().filter { it.code != primary.code }

    override val converts: Boolean get() = false

    /** Any currency with the ledger's two decimals: a listed one or one that is no longer in use (HRK, BGN). */
    override fun byCode(code: String?): Currency? {
        val clean = clean(code) ?: return null
        return find(clean) ?: unknown[clean] ?: former(clean)
    }

    /** [byCode] or a currency with three decimals. */
    override fun foreignByCode(code: String?): Currency? = byCode(code) ?: clean(code)?.let(::withThreeDecimals)

    /**
     * The currency of a stored amount. Never null for three letters, whatever this phone knows about them: a code that
     * was accepted once must not make the data unreadable on another phone or in another version.
     */
    fun stored(code: String): Currency? {
        val clean = clean(code) ?: return null
        return foreignByCode(clean) ?: Currency(id = clean, code = clean, symbol = clean, decimals = 2, name = clean)
            .takeIf { CODE.matches(clean) }
            ?.also { unknown[clean] = it }
    }

    override fun byId(id: String?): Currency? = byCode(id)

    override fun convert(amount: BigDecimal, from: Currency, to: Currency): BigDecimal? =
        if (from.code == to.code) amount else null

    companion object {
        /** Code, symbol; offered first and in this order. */
        private val SYMBOLS: List<Pair<String, String>> = listOf(
            "CZK" to "Kč", "EUR" to "€", "USD" to "$", "GBP" to "£", "PLN" to "zł", "HUF" to "Ft", "CHF" to "CHF",
            "SEK" to "kr", "NOK" to "kr", "DKK" to "kr", "RON" to "lei", "RSD" to "RSD", "UAH" to "₴", "TRY" to "₺",
            "ISK" to "kr", "CAD" to "CA$", "AUD" to "A$", "NZD" to "NZ$", "JPY" to "¥", "CNY" to "CN¥", "KRW" to "₩",
            "INR" to "₹", "SGD" to "S$", "HKD" to "HK$", "TWD" to "NT$", "THB" to "฿", "MYR" to "RM", "IDR" to "Rp",
            "PHP" to "₱", "VND" to "₫", "ILS" to "₪", "AED" to "AED", "SAR" to "SAR", "ZAR" to "R", "BRL" to "R$",
            "MXN" to "MX$",
        )

        /** The other currencies in use (ISO 4217) with at most two decimals; their symbol is the code. */
        private val OTHERS = (
            "AFN ALL AMD AOA ARS AWG AZN BAM BBD BDT BIF BMD BND BOB BSD BTN BWP BYN BZD CDF CLP COP CRC CUP CVE DJF DOP " +
                "DZD EGP ERN ETB FJD FKP GEL GHS GIP GMD GNF GTQ GYD HNL HTG IRR JMD KES KGS KHR KMF KPW KYD KZT LAK LBP " +
                "LKR LRD LSL MAD MDL MGA MKD MMK MNT MOP MRU MUR MVR MWK MZN NAD NGN NIO NPR PAB PEN PGK PKR PYG QAR RUB " +
                "RWF SBD SCR SDG SHP SLE SOS SRD SSP STN SVC SYP SZL TJS TMT TOP TTD TZS UGX UYU UZS VES VUV WST XAF XCD " +
                "XCG XOF XPF YER ZMW ZWG"
            ).split(' ')

        private val WITHOUT_DECIMALS = setOf(
            "ISK", "JPY", "KRW", "VND", "BIF", "CLP", "DJF", "GNF", "KMF", "PYG", "RWF", "UGX", "VUV", "XAF", "XOF", "XPF",
        )

        private val THREE_DECIMALS = setOf("BHD", "IQD", "JOD", "KWD", "LYD", "OMR", "TND")

        private val CODE = Regex("[A-Z]{3}")

        private val SYMBOL_OF: Map<String, String> = SYMBOLS.toMap() + OTHERS.associateWith { it }

        /** The list named in one language; asking the phone for all the names takes a while. */
        @Volatile
        private var named: Pair<Locale, Map<String, Currency>>? = null

        private fun byCodeNamed(): Map<String, Currency> {
            val locale = demoLocale()
            named?.let { (language, currencies) -> if (language == locale) return currencies }
            return SYMBOL_OF.entries.associateTo(LinkedHashMap()) { (code, symbol) -> code to currency(code, symbol) }
                .also { named = locale to it }
        }

        /** The offered currencies, named in the UI language. */
        fun available(): List<Currency> = byCodeNamed().values.toList()

        fun find(code: String): Currency? = clean(code)?.let { byCodeNamed()[it] }

        private fun withThreeDecimals(code: String): Currency? =
            if (code in THREE_DECIMALS) currency(code, code).copy(decimals = 3) else null

        /**
         * A currency only the phone knows. Those that begin with an X and are not in the list are no money one could pay
         * with: gold, special drawing rights, test codes.
         */
        private fun former(code: String): Currency? {
            if (code.startsWith('X') || code in THREE_DECIMALS) return null
            return if (code in knownToPhone) currency(code, code) else null
        }

        /** Not Currency.getInstance(code): on Android it accepts any three letters. */
        private val knownToPhone: Set<String> by lazy {
            java.util.Currency.getAvailableCurrencies().mapTo(HashSet()) { it.currencyCode }
        }

        private fun clean(code: String?): String? = code?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }

        /** The currency of the first of [locales] whose region has one the offline mode knows, else the euro. */
        fun suggestedCode(locales: List<Locale>): String = locales.firstNotNullOfOrNull { locale ->
            // "es-419" or a language alone has no currency.
            runCatching { java.util.Currency.getInstance(locale)?.currencyCode }.getOrNull()?.takeIf { find(it) != null }
        } ?: "EUR"

        private fun currency(code: String, symbol: String) = Currency(
            id = code,
            code = code,
            symbol = symbol,
            decimals = if (code in WITHOUT_DECIMALS) 0 else 2,
            name = runCatching { java.util.Currency.getInstance(code).getDisplayName(demoLocale()) }.getOrDefault(code),
        )
    }
}
