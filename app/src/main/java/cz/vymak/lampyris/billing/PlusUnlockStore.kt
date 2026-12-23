package cz.vymak.lampyris.billing

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException

/** The stored entitlement (a DataStore in the app, an in-memory fake in JVM tests). */
internal interface PlusUnlockStore {
    val entitlement: Flow<Entitlement>

    suspend fun update(transform: (Entitlement) -> Entitlement)
}

/**
 * Its own preferences file ("billing"), apart from the AI setup ("ai"): removing the Gemini key or signing out keeps
 * the purchase, which belongs to the Google account. Not backed up (allowBackup is off), so a new phone asks Google
 * Play again; so does a damaged file, which starts empty.
 */
private val Context.billingDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "billing",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/** [key] is the preference that holds the flag, [default] its value before anything was stored. */
internal class DataStorePlusUnlockStore(
    context: Context,
    key: String,
    private val default: Boolean,
) : PlusUnlockStore {

    private val dataStore = context.applicationContext.billingDataStore
    private val unlocked = booleanPreferencesKey(key)
    private val missingAt = longPreferencesKey("${key}_missing_at")
    private val missingFor = longPreferencesKey("${key}_missing_for")
    private val lost = booleanPreferencesKey("${key}_lost")

    override val entitlement: Flow<Entitlement> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { it.read() }
        .distinctUntilChanged()

    override suspend fun update(transform: (Entitlement) -> Entitlement) {
        dataStore.edit { it.write(transform(it.read())) }
    }

    private fun Preferences.read() = Entitlement(this[unlocked] ?: default, this[missingAt], this[missingFor] ?: 0, this[lost] ?: false)

    private fun MutablePreferences.write(value: Entitlement) {
        this[unlocked] = value.unlocked
        if (value.missingAt == null) remove(missingAt) else this[missingAt] = value.missingAt
        if (value.missingFor == 0L) remove(missingFor) else this[missingFor] = value.missingFor
        if (value.lost) this[lost] = true else remove(lost)
    }

    companion object {
        /** Set by [PlayPlusUnlock] from Google Play's answers. The name is from the time when it unlocked only the AI. */
        const val PLAY_KEY = "ai_unlocked"

        /** The simulated purchase of [DebugPlusUnlock]. */
        const val DEBUG_KEY = "debug_ai_unlocked"
    }
}
