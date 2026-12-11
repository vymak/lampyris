package cz.vymak.lampyris.data.ai

import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Czech relative dates for the sentence entry (docs/PHASE4_NOTES.md F1.2): the labelled calendar put into the prompt,
 * so the model only looks dates up, and a deterministic resolver for the date words the model reports
 * (`date_phrase`). When the resolver understands the words, its date wins over the model's.
 *
 * Weeks run Monday to Sunday. Day names are hard-coded (no locale data). Czech words are matched with letter-boundary
 * lookarounds, never `\b`, which is ASCII-only on the JVM and fails after "í".
 */
internal object CzechDates {

    /** Days of the calendar in the prompt (today and the 13 days before). */
    const val CALENDAR_DAYS = 14

    private val NAMES = mapOf(
        DayOfWeek.MONDAY to "pondělí",
        DayOfWeek.TUESDAY to "úterý",
        DayOfWeek.WEDNESDAY to "středa",
        DayOfWeek.THURSDAY to "čtvrtek",
        DayOfWeek.FRIDAY to "pátek",
        DayOfWeek.SATURDAY to "sobota",
        DayOfWeek.SUNDAY to "neděle",
    )
    private val ON_DAY = mapOf(
        DayOfWeek.MONDAY to "v pondělí",
        DayOfWeek.TUESDAY to "v úterý",
        DayOfWeek.WEDNESDAY to "ve středu",
        DayOfWeek.THURSDAY to "ve čtvrtek",
        DayOfWeek.FRIDAY to "v pátek",
        DayOfWeek.SATURDAY to "v sobotu",
        DayOfWeek.SUNDAY to "v neděli",
    )
    private val LAST_DAY = mapOf(
        DayOfWeek.MONDAY to "minulé pondělí",
        DayOfWeek.TUESDAY to "minulé úterý",
        DayOfWeek.WEDNESDAY to "minulou středu",
        DayOfWeek.THURSDAY to "minulý čtvrtek",
        DayOfWeek.FRIDAY to "minulý pátek",
        DayOfWeek.SATURDAY to "minulou sobotu",
        DayOfWeek.SUNDAY to "minulou neděli",
    )

    private const val NOT_LETTER_BEFORE = "(?<!\\p{L})"
    private const val NOT_LETTER_AFTER = "(?!\\p{L})"

    private val WEEKDAY_WORDS: List<Pair<DayOfWeek, Regex>> = listOf(
        DayOfWeek.MONDAY to "pondělí",
        DayOfWeek.TUESDAY to "úterý",
        DayOfWeek.WEDNESDAY to "středa|středu|středy",
        DayOfWeek.THURSDAY to "čtvrtek",
        DayOfWeek.FRIDAY to "pátek",
        DayOfWeek.SATURDAY to "sobota|sobotu|soboty",
        DayOfWeek.SUNDAY to "neděle|neděli",
    ).map { (day, words) -> day to Regex("$NOT_LETTER_BEFORE(?:$words)$NOT_LETTER_AFTER") }

    private val MONTHS = listOf(
        "ledna", "února", "března", "dubna", "května", "června",
        "července", "srpna", "září", "října", "listopadu", "prosince",
    )

    /** "5. 12.", "5.12.2026"; the dot after the month is required, so a time such as "10.30" is not a date. */
    private val NUMERIC_DATE = Regex("(?<!\\d)(\\d{1,2})\\.\\s*(\\d{1,2})\\.(?:\\s*(\\d{4}))?(?!\\d)")
    private val MONTH_DATE = Regex(
        "(?<!\\d)(\\d{1,2})\\.\\s*(${MONTHS.joinToString("|")})$NOT_LETTER_AFTER(?:\\s+(\\d{4}))?(?!\\d)",
    )
    private val TODAY = Regex("${NOT_LETTER_BEFORE}dne[sš]")
    private val DAY_BEFORE_YESTERDAY = Regex("${NOT_LETTER_BEFORE}(?:předevčír|předvčír|předvčer|předevčer)")
    private val YESTERDAY = Regex("${NOT_LETTER_BEFORE}včer")
    private val LAST = Regex("${NOT_LETTER_BEFORE}minul")
    /** Words that make a weekday ambiguous or point elsewhere ("příští pátek", "předminulý", "tento pátek"). */
    private val WEEKDAY_BLOCKERS = Regex(
        "$NOT_LETTER_BEFORE(?:předminul|příští|přístí|budoucí|(?:tento|tenhle|tuto|tuhle|tohle|za)$NOT_LETTER_AFTER)",
    )

    /** Czech name of [day] in the nominative, e.g. "čtvrtek". */
    fun dayName(day: DayOfWeek): String = NAMES.getValue(day)

    /** Monday of the week of [today] and the previous week (Monday to Sunday). */
    fun lastWeek(today: LocalDate): ClosedRange<LocalDate> {
        val thisMonday = today.with(DayOfWeek.MONDAY)
        return thisMonday.minusDays(7)..thisMonday.minusDays(1)
    }

    /**
     * Today and the 13 days before, each with the Czech words that mean it ("dnes", "včera", "předevčírem",
     * "v pátek" for the most recent such day including today, "minulý pátek" for the day of last week).
     */
    fun calendar(today: LocalDate): List<Pair<LocalDate, List<String>>> {
        val lastWeek = lastWeek(today)
        return (0 until CALENDAR_DAYS).map { offset ->
            val day = today.minusDays(offset.toLong())
            val labels = buildList {
                when (offset) {
                    0 -> add("dnes")
                    1 -> add("včera")
                    2 -> add("předevčírem")
                }
                if (offset <= 6) add(ON_DAY.getValue(day.dayOfWeek))
                if (day in lastWeek) add(LAST_DAY.getValue(day.dayOfWeek))
            }
            day to labels
        }
    }

    /**
     * The date [phrase] means relative to [today], or null when it is not one of the understood forms: an explicit date
     * ("5. 12.", "5. 12. 2026", "24. prosince"; without a year the current year, or the previous one when the date would
     * lie in the future), "dnes", "včera", "předevčírem", and a weekday ("v pátek" = the most recent Friday including
     * today, "minulý pátek" = Friday of last week). Ambiguous forms ("příští pátek", "tento pátek", "před týdnem") are
     * left to the model.
     */
    fun resolve(phrase: String?, today: LocalDate): LocalDate? {
        val text = phrase?.lowercase()?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        explicitDate(text, today)?.let { return it }
        if (NUMERIC_DATE.containsMatchIn(text) || MONTH_DATE.containsMatchIn(text)) return null // invalid explicit date
        if (DAY_BEFORE_YESTERDAY.containsMatchIn(text)) return today.minusDays(2)
        if (YESTERDAY.containsMatchIn(text)) return today.minusDays(1)
        if (TODAY.containsMatchIn(text)) return today
        val days = WEEKDAY_WORDS.filter { (_, regex) -> regex.containsMatchIn(text) }.map { it.first }
        if (days.size != 1 || WEEKDAY_BLOCKERS.containsMatchIn(text)) return null
        val day = days.single()
        return if (LAST.containsMatchIn(text)) {
            lastWeek(today).start.with(day)
        } else {
            (0L..6L).map { today.minusDays(it) }.first { it.dayOfWeek == day }
        }
    }

    private fun explicitDate(text: String, today: LocalDate): LocalDate? {
        NUMERIC_DATE.find(text)?.let { match ->
            val (day, month, year) = match.destructured
            return dateOf(day.toInt(), month.toInt(), year.toIntOrNull(), today)
        }
        MONTH_DATE.find(text)?.let { match ->
            val (day, month, year) = match.destructured
            return dateOf(day.toInt(), MONTHS.indexOf(month) + 1, year.toIntOrNull(), today)
        }
        return null
    }

    private fun dateOf(day: Int, month: Int, year: Int?, today: LocalDate): LocalDate? {
        if (year != null) return runCatching { LocalDate.of(year, month, day) }.getOrNull()
        val thisYear = runCatching { LocalDate.of(today.year, month, day) }.getOrNull()
        if (thisYear != null && !thisYear.isAfter(today)) return thisYear
        return runCatching { LocalDate.of(today.year - 1, month, day) }.getOrNull()
    }
}
