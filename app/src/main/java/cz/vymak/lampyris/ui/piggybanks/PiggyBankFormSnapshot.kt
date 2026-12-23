package cz.vymak.lampyris.ui.piggybanks

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.DateTimeException
import java.time.LocalDate

/*
 * What the piggy bank editor keeps across a process death (SavedStateHandle): the form as typed, because the way to a
 * new account leads out of the editor. Pure Kotlin, unit tested.
 */

/** [PiggyBankForm] as JSON, dates in ISO format. */
@Serializable
internal data class PiggyBankFormSnapshot(
    val name: String = "",
    val accountIds: List<String> = emptyList(),
    val hasTarget: Boolean = true,
    val targetAmount: String = "",
    val startDate: String? = null,
    val targetDate: String? = null,
    val notes: String = "",
    val group: String = "",
)

private val SnapshotJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

internal fun PiggyBankForm.encode(): String = SnapshotJson.encodeToString(
    PiggyBankFormSnapshot.serializer(),
    PiggyBankFormSnapshot(
        name = name,
        accountIds = accountIds,
        hasTarget = hasTarget,
        targetAmount = targetAmount,
        startDate = startDate?.toString(),
        targetDate = targetDate?.toString(),
        notes = notes,
        group = group,
    ),
)

/** The form in [text], or null when there is none or it cannot be read (e.g. written by an older version). */
internal fun decodePiggyBankForm(text: String?): PiggyBankForm? {
    if (text.isNullOrBlank()) return null
    return try {
        val snapshot = SnapshotJson.decodeFromString(PiggyBankFormSnapshot.serializer(), text)
        PiggyBankForm(
            name = snapshot.name,
            accountIds = snapshot.accountIds,
            hasTarget = snapshot.hasTarget,
            targetAmount = snapshot.targetAmount,
            startDate = snapshot.startDate?.let { LocalDate.parse(it) },
            targetDate = snapshot.targetDate?.let { LocalDate.parse(it) },
            notes = snapshot.notes,
            group = snapshot.group,
        )
    } catch (_: IllegalArgumentException) {
        // SerializationException is an IllegalArgumentException.
        null
    } catch (_: DateTimeException) {
        null
    }
}
