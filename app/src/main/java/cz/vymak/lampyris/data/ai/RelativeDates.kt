package cz.vymak.lampyris.data.ai

import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.i18n.UiLanguage
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Relative dates for the sentence entry (docs/PHASE4_NOTES.md F1.2), in Czech and English: the labelled calendar put
 * into the prompt, so the model only looks dates up, and a deterministic resolver for the date words the model reports
 * (`date_phrase`). When the resolver understands the words, its date wins over the model's. The resolver reads both
 * languages whatever the UI language is (a Czech UI user may type "yesterday", an English one "včera").
 *
 * Weeks run Monday to Sunday. Day and month names are hard-coded (no locale data). Words are matched with
 * letter-boundary lookarounds, never `\b`, which is ASCII-only on the JVM and fails after "í".
 *
 * Czech: "v pátek" = the most recent Friday including today, "minulý pátek" = Friday of last week. English: "on Friday"
 * / "Friday" = the most recent Friday including today, "last Friday" = the most recent Friday before today (1 to 7 days
 * back), "Friday last week" = Friday of last week.
 */
internal object RelativeDates {

    /** Days of the calendar in the prompt (today and the 13 days before). */
    const val CALENDAR_DAYS = 14

    private val CS_NAMES = mapOf(
        DayOfWeek.MONDAY to "pondělí",
        DayOfWeek.TUESDAY to "úterý",
        DayOfWeek.WEDNESDAY to "středa",
        DayOfWeek.THURSDAY to "čtvrtek",
        DayOfWeek.FRIDAY to "pátek",
        DayOfWeek.SATURDAY to "sobota",
        DayOfWeek.SUNDAY to "neděle",
    )
    private val CS_ON_DAY = mapOf(
        DayOfWeek.MONDAY to "v pondělí",
        DayOfWeek.TUESDAY to "v úterý",
        DayOfWeek.WEDNESDAY to "ve středu",
        DayOfWeek.THURSDAY to "ve čtvrtek",
        DayOfWeek.FRIDAY to "v pátek",
        DayOfWeek.SATURDAY to "v sobotu",
        DayOfWeek.SUNDAY to "v neděli",
    )
    private val CS_LAST_DAY = mapOf(
        DayOfWeek.MONDAY to "minulé pondělí",
        DayOfWeek.TUESDAY to "minulé úterý",
        DayOfWeek.WEDNESDAY to "minulou středu",
        DayOfWeek.THURSDAY to "minulý čtvrtek",
        DayOfWeek.FRIDAY to "minulý pátek",
        DayOfWeek.SATURDAY to "minulou sobotu",
        DayOfWeek.SUNDAY to "minulou neděli",
    )
    private val EN_NAMES = mapOf(
        DayOfWeek.MONDAY to "Monday",
        DayOfWeek.TUESDAY to "Tuesday",
        DayOfWeek.WEDNESDAY to "Wednesday",
        DayOfWeek.THURSDAY to "Thursday",
        DayOfWeek.FRIDAY to "Friday",
        DayOfWeek.SATURDAY to "Saturday",
        DayOfWeek.SUNDAY to "Sunday",
    )

    private const val NOT_LETTER_BEFORE = "(?<!\\p{L})"
    private const val NOT_LETTER_AFTER = "(?!\\p{L})"

    /** Weekday words of both languages (lower case). */
    private val WEEKDAY_WORDS: List<Pair<DayOfWeek, Regex>> = listOf(
        DayOfWeek.MONDAY to "pondělí|monday",
        DayOfWeek.TUESDAY to "úterý|tuesday",
        DayOfWeek.WEDNESDAY to "středa|středu|středy|wednesday",
        DayOfWeek.THURSDAY to "čtvrtek|thursday",
        DayOfWeek.FRIDAY to "pátek|friday",
        DayOfWeek.SATURDAY to "sobota|sobotu|soboty|saturday",
        DayOfWeek.SUNDAY to "neděle|neděli|sunday",
    ).map { (day, words) -> day to Regex("$NOT_LETTER_BEFORE(?:$words)$NOT_LETTER_AFTER") }

    private val CS_MONTHS = listOf(
        "ledna", "února", "března", "dubna", "května", "června",
        "července", "srpna", "září", "října", "listopadu", "prosince",
    )

    /** Czech months in the other cases ("v prosinci", "prosinec"). */
    private const val CS_MONTH_FORMS = "led(?:en|na|nu)|únor[au]?|břez(?:en|na|nu)|dub(?:en|na|nu)|květ(?:en|na|nu)|" +
        "červ(?:en|na|nu|enec|ence|enci)|srp(?:en|na|nu)|září|říj(?:en|na|nu)|listopadu?|prosin(?:ec|ce|ci)"

    /** English month names and abbreviations; the month is the index of the first three letters in [EN_MONTH_KEYS]. */
    private const val EN_MONTHS = "january|february|march|april|may|june|july|august|september|october|november|" +
        "december|jan|feb|mar|apr|jun|jul|aug|sept|sep|oct|nov|dec"
    private val EN_MONTH_KEYS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private const val ORDINAL = "(?:st|nd|rd|th)?"
    /** Only years 1900–2099 after an English date, so "Dec 5 1250" (an amount) is not read as the year 1250. */
    private const val EN_YEAR = "(?:,?\\s+((?:19|20)\\d{2})(?!\\d))?"

    /** "5. 12.", "5.12.2026"; the dot after the month is required, so a time such as "10.30" is not a date. */
    private val NUMERIC_DATE = Regex("(?<!\\d)(\\d{1,2})\\.\\s*(\\d{1,2})\\.(?:\\s*(\\d{4}))?(?!\\d)")
    private val MONTH_DATE = Regex(
        "(?<!\\d)(\\d{1,2})\\.\\s*(${CS_MONTHS.joinToString("|")})$NOT_LETTER_AFTER(?:\\s+(\\d{4}))?(?!\\d)",
    )

    /** "2026-12-05". */
    private val ISO_DATE = Regex("(?<!\\d)(\\d{4})-(\\d{1,2})-(\\d{1,2})(?!\\d)")

    /** "5 Dec", "5th of December 2026" (lower case). */
    private val EN_DAY_MONTH = Regex(
        "(?<!\\d)(\\d{1,2})$ORDINAL\\s*(?:of\\s+)?($EN_MONTHS)\\.?$NOT_LETTER_AFTER$EN_YEAR",
    )

    /** "Dec 5", "December 5th, 2026" (lower case). */
    private val EN_MONTH_DAY = Regex(
        "$NOT_LETTER_BEFORE($EN_MONTHS)\\.?\\s*(\\d{1,2})$ORDINAL(?![\\d\\p{L}])$EN_YEAR",
    )

    /**
     * Explicit dates in the English forms (ISO, day–month and month–day with month names), for the amount cross-check
     * of the sentence: their numbers are not amounts. Match against lower-case text.
     */
    val ENGLISH_DATES: List<Regex> = listOf(ISO_DATE, EN_DAY_MONTH, EN_MONTH_DAY)

    private val TODAY = Regex(
        "${NOT_LETTER_BEFORE}(?:dne[sš]|(?:today|tonight|this\\s+(?:morning|afternoon|evening))$NOT_LETTER_AFTER)",
    )
    private val DAY_BEFORE_YESTERDAY = Regex(
        "${NOT_LETTER_BEFORE}(?:předevčír|předvčír|předvčer|předevčer|day\\s+before\\s+yesterday$NOT_LETTER_AFTER)",
    )
    private val YESTERDAY = Regex("${NOT_LETTER_BEFORE}(?:včer|(?:yesterday|last\\s+night)$NOT_LETTER_AFTER)")

    /** Czech "minulý/minulé/minulou" and English "last week" / "previous week": the day of last week. */
    private val DAY_OF_LAST_WEEK = Regex(
        "${NOT_LETTER_BEFORE}(?:minul|(?:last|previous)\\s+week$NOT_LETTER_AFTER)",
    )

    /** English "last Friday" / "previous Friday": the most recent such day before today. */
    private val LAST_BEFORE_TODAY = Regex("${NOT_LETTER_BEFORE}(?:last|previous)$NOT_LETTER_AFTER")

    /**
     * Words that make a weekday ambiguous or point elsewhere: "příští pátek", "předminulý", "tento pátek", "next Friday",
     * "this Friday", "the Friday before last".
     */
    private val WEEKDAY_BLOCKERS = Regex(
        "$NOT_LETTER_BEFORE(?:předminul|příští|přístí|budoucí|(?:tento|tenhle|tuto|tuhle|tohle|za|next|this|coming|" +
            "upcoming|following|before\\s+last)$NOT_LETTER_AFTER)",
    )

    /**
     * What makes a phrase with "yesterday" or a weekday mean another day: "v pátek před týdnem", "Friday two weeks ago",
     * "první pátek v prosinci", "last Friday of November", "v pátek 4.12" (any number but a time of day).
     */
    private val ELSEWHERE = Regex(
        "\\d|$NOT_LETTER_BEFORE(?:týdn|první|druh[áéý]|třetí|(?:před|ago|first|second|third|fourth|fifth|weeks|" +
            "months?|$CS_MONTH_FORMS|$EN_MONTHS)$NOT_LETTER_AFTER)",
    )
    private val CLOCK_TIME = Regex("\\d{1,2}:\\d{2}|\\d{1,2}\\s*(?:hod(?:in[ayu]?)?|h|am|pm)$NOT_LETTER_AFTER")

    /** Name of [day] in [language], e.g. "čtvrtek" or "Thursday". */
    fun dayName(day: DayOfWeek, language: UiLanguage = AppTexts.language): String = when (language) {
        UiLanguage.CS -> CS_NAMES.getValue(day)
        UiLanguage.EN -> EN_NAMES.getValue(day)
    }

    /** Monday of the week of [today] and the previous week (Monday to Sunday). */
    fun lastWeek(today: LocalDate): ClosedRange<LocalDate> {
        val thisMonday = today.with(DayOfWeek.MONDAY)
        return thisMonday.minusDays(7)..thisMonday.minusDays(1)
    }

    /**
     * Today and the 13 days before, each with the words of [language] that mean it. Czech: "dnes", "včera",
     * "předevčírem", "v pátek" for the most recent such day including today, "minulý pátek" for the day of last week.
     * English: "today", "yesterday", "the day before yesterday", "on Friday" (most recent including today), "last Friday"
     * (most recent before today), "Friday last week".
     */
    fun calendar(today: LocalDate, language: UiLanguage = AppTexts.language): List<Pair<LocalDate, List<String>>> {
        val lastWeek = lastWeek(today)
        return (0 until CALENDAR_DAYS).map { offset ->
            val day = today.minusDays(offset.toLong())
            val labels = when (language) {
                UiLanguage.CS -> buildList {
                    when (offset) {
                        0 -> add("dnes")
                        1 -> add("včera")
                        2 -> add("předevčírem")
                    }
                    if (offset <= 6) add(CS_ON_DAY.getValue(day.dayOfWeek))
                    if (day in lastWeek) add(CS_LAST_DAY.getValue(day.dayOfWeek))
                }
                UiLanguage.EN -> buildList {
                    val name = EN_NAMES.getValue(day.dayOfWeek)
                    when (offset) {
                        0 -> add("today")
                        1 -> add("yesterday")
                        2 -> add("the day before yesterday")
                    }
                    if (offset <= 6) add("on $name")
                    if (offset in 1..7) add("last $name")
                    if (day in lastWeek) add("$name last week")
                }
            }
            day to labels
        }
    }

    /**
     * The date [phrase] (Czech or English) means relative to [today], or null when it is not one of the understood
     * forms: an explicit date ("5. 12.", "5. 12. 2026", "24. prosince", "2026-12-05", "Dec 5", "5th of December 2026";
     * without a year the current year, or the previous one when the date would lie in the future), "dnes" / "today",
     * "včera" / "yesterday", "předevčírem" / "the day before yesterday", and a weekday (see the class comment).
     * Ambiguous forms ("příští pátek", "tento pátek", "next Friday", "this Friday", "12/5") and those that count from
     * another day (see [ELSEWHERE]) are left to the model.
     */
    fun resolve(phrase: String?, today: LocalDate): LocalDate? {
        val text = phrase?.lowercase()?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        explicitDate(text, today)?.let { return it }
        if (EXPLICIT_DATES.any { it.containsMatchIn(text) }) return null // invalid explicit date
        if (ELSEWHERE.containsMatchIn(text.replace(CLOCK_TIME, ""))) return null
        if (DAY_BEFORE_YESTERDAY.containsMatchIn(text)) return today.minusDays(2)
        if (YESTERDAY.containsMatchIn(text)) return today.minusDays(1)
        if (TODAY.containsMatchIn(text)) return today
        val days = WEEKDAY_WORDS.filter { (_, regex) -> regex.containsMatchIn(text) }.map { it.first }
        if (days.size != 1 || WEEKDAY_BLOCKERS.containsMatchIn(text)) return null
        val day = days.single()
        return when {
            DAY_OF_LAST_WEEK.containsMatchIn(text) -> lastWeek(today).start.with(day)
            LAST_BEFORE_TODAY.containsMatchIn(text) -> (1L..7L).map { today.minusDays(it) }.first { it.dayOfWeek == day }
            else -> (0L..6L).map { today.minusDays(it) }.first { it.dayOfWeek == day }
        }
    }

    private val EXPLICIT_DATES = listOf(NUMERIC_DATE, MONTH_DATE, ISO_DATE, EN_DAY_MONTH, EN_MONTH_DAY)

    private fun explicitDate(text: String, today: LocalDate): LocalDate? {
        ISO_DATE.find(text)?.let { match ->
            val (year, month, day) = match.destructured
            return dateOf(day.toInt(), month.toInt(), year.toInt(), today)
        }
        NUMERIC_DATE.find(text)?.let { match ->
            val (day, month, year) = match.destructured
            return dateOf(day.toInt(), month.toInt(), year.toIntOrNull(), today)
        }
        MONTH_DATE.find(text)?.let { match ->
            val (day, month, year) = match.destructured
            return dateOf(day.toInt(), CS_MONTHS.indexOf(month) + 1, year.toIntOrNull(), today)
        }
        EN_DAY_MONTH.find(text)?.let { match ->
            val (day, month, year) = match.destructured
            return dateOf(day.toInt(), englishMonth(month), year.toIntOrNull(), today)
        }
        EN_MONTH_DAY.find(text)?.let { match ->
            val (month, day, year) = match.destructured
            return dateOf(day.toInt(), englishMonth(month), year.toIntOrNull(), today)
        }
        return null
    }

    private fun englishMonth(name: String): Int = EN_MONTH_KEYS.indexOf(name.take(3)) + 1

    private fun dateOf(day: Int, month: Int, year: Int?, today: LocalDate): LocalDate? {
        if (year != null) return runCatching { LocalDate.of(year, month, day) }.getOrNull()
        val thisYear = runCatching { LocalDate.of(today.year, month, day) }.getOrNull()
        if (thisYear != null && !thisYear.isAfter(today)) return thisYear
        return runCatching { LocalDate.of(today.year - 1, month, day) }.getOrNull()
    }
}
