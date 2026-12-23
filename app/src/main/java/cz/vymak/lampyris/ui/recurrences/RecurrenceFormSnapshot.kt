package cz.vymak.lampyris.ui.recurrences

import cz.vymak.lampyris.domain.model.RepetitionType
import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.domain.model.WeekendHandling
import cz.vymak.lampyris.ui.editor.CurrencySnapshot
import cz.vymak.lampyris.ui.editor.toCurrency
import cz.vymak.lampyris.ui.editor.toSnapshot
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.MonthDay

/*
 * What the recurrence editor keeps across a process death (SavedStateHandle): the form as typed. The way to a new
 * account leads out of the editor, and somebody who looks its number up in the bank's app may come back to a new
 * process. Pure Kotlin, unit tested.
 */

/** [RecurrenceForm] as JSON: enums by name, days of the week as 1 to 7, dates in ISO format. */
@Serializable
internal data class RecurrenceFormSnapshot(
    val type: String,
    val title: String = "",
    val amount: String = "",
    val transactionDescription: String = "",
    val descriptionFollowsTitle: Boolean = true,
    val source: AccountChoiceSnapshot? = null,
    val destination: AccountChoiceSnapshot? = null,
    val category: NamedChoiceSnapshot? = null,
    val budget: NamedChoiceSnapshot? = null,
    val tags: List<String> = emptyList(),
    val tagInput: String = "",
    val firstDate: String,
    val repetitionType: String,
    val weekday: Int,
    val dayOfMonth: Int,
    val nthWeek: Int,
    val nthWeekday: Int,
    /** "--12-24". */
    val yearlyDate: String,
    val momentFollowsFirstDate: Boolean = true,
    val skip: Int = 0,
    val weekend: String,
    val endMode: String,
    val repeatUntil: String? = null,
    val repetitionCount: String = "",
    val applyRules: Boolean = true,
    val active: Boolean = true,
    val notes: String = "",
)

@Serializable
internal data class AccountChoiceSnapshot(
    val id: String,
    val name: String,
    val kind: String,
    val currency: CurrencySnapshot? = null,
    val liabilityType: String? = null,
)

@Serializable
internal data class NamedChoiceSnapshot(val id: String, val name: String)

private val SnapshotJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

internal fun RecurrenceForm.encode(): String = SnapshotJson.encodeToString(RecurrenceFormSnapshot.serializer(), toSnapshot())

/** The form in [text], or null when there is none or it cannot be read (e.g. written by an older version). */
internal fun decodeRecurrenceForm(text: String?): RecurrenceForm? {
    if (text.isNullOrBlank()) return null
    return try {
        SnapshotJson.decodeFromString(RecurrenceFormSnapshot.serializer(), text).toForm()
    } catch (_: IllegalArgumentException) {
        // An unknown name of an enum, or a SerializationException.
        null
    } catch (_: DateTimeException) {
        null
    }
}

private fun RecurrenceForm.toSnapshot() = RecurrenceFormSnapshot(
    type = type.name,
    title = title,
    amount = amount,
    transactionDescription = transactionDescription,
    descriptionFollowsTitle = descriptionFollowsTitle,
    source = source?.toSnapshot(),
    destination = destination?.toSnapshot(),
    category = category?.let { NamedChoiceSnapshot(it.id, it.name) },
    budget = budget?.let { NamedChoiceSnapshot(it.id, it.name) },
    tags = tags,
    tagInput = tagInput,
    firstDate = firstDate.toString(),
    repetitionType = repetitionType.name,
    weekday = weekday.value,
    dayOfMonth = dayOfMonth,
    nthWeek = nthWeek,
    nthWeekday = nthWeekday.value,
    yearlyDate = yearlyDate.toString(),
    momentFollowsFirstDate = momentFollowsFirstDate,
    skip = skip,
    weekend = weekend.name,
    endMode = endMode.name,
    repeatUntil = repeatUntil?.toString(),
    repetitionCount = repetitionCount,
    applyRules = applyRules,
    active = active,
    notes = notes,
)

private fun RecurrenceFormSnapshot.toForm() = RecurrenceForm(
    type = TransactionType.valueOf(type),
    title = title,
    amount = amount,
    transactionDescription = transactionDescription,
    descriptionFollowsTitle = descriptionFollowsTitle,
    source = source?.toChoice(),
    destination = destination?.toChoice(),
    category = category?.let { NamedChoice(it.id, it.name) },
    budget = budget?.let { NamedChoice(it.id, it.name) },
    tags = tags,
    tagInput = tagInput,
    firstDate = LocalDate.parse(firstDate),
    repetitionType = RepetitionType.valueOf(repetitionType),
    weekday = DayOfWeek.of(weekday),
    dayOfMonth = dayOfMonth,
    nthWeek = nthWeek,
    nthWeekday = DayOfWeek.of(nthWeekday),
    yearlyDate = MonthDay.parse(yearlyDate),
    momentFollowsFirstDate = momentFollowsFirstDate,
    skip = skip,
    weekend = WeekendHandling.valueOf(weekend),
    endMode = RecurrenceEndMode.valueOf(endMode),
    repeatUntil = repeatUntil?.let { LocalDate.parse(it) },
    repetitionCount = repetitionCount,
    applyRules = applyRules,
    active = active,
    notes = notes,
)

private fun AccountChoice.toSnapshot() = AccountChoiceSnapshot(
    id = id,
    name = name,
    kind = kind.name,
    currency = currency?.toSnapshot(),
    liabilityType = liabilityType,
)

private fun AccountChoiceSnapshot.toChoice() = AccountChoice(
    id = id,
    name = name,
    kind = AccountKind.valueOf(kind),
    currency = currency?.toCurrency(),
    liabilityType = liabilityType,
)
