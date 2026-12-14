package cz.vymak.lampyris.billing

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException

/** The stored entitlement (a DataStore in the app, an in-memory fake in JVM tests). */
internal interface AiUnlockStore {
    val unlocked: Flow<Boolean>

    suspend fun setUnlocked(value: Boolean)
}

/**
 * Its own preferences file ("billing"), apart from the AI setup ("ai"): removing the Gemini key or signing out keeps
 * the purchase, which belongs to the Google account. Not backed up (allowBackup is off), so a new phone asks Google
 * Play again.
 */
private val Context.billingDataStore: DataStore<Preferences> by preferencesDataStore(name = "billing")

/**
 * Whether the one-time offer to unlock the AI ([cz.vymak.lampyris.ui.shell.AiUnlockOffer]) was already shown and
 * closed on this device. Kept across signing out: it is shown once per installation.
 */
interface AiOfferStore {
    val shown: Flow<Boolean>

    suspend fun markShown()
}

internal class DataStoreAiOfferStore(context: Context) : AiOfferStore {

    private val dataStore = context.applicationContext.billingDataStore
    private val preference = booleanPreferencesKey("ai_offer_shown")

    override val shown: Flow<Boolean> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { it[preference] ?: false }
        .distinctUntilChanged()

    override suspend fun markShown() {
        dataStore.edit { it[preference] = true }
    }
}

/** [key] is the preference that holds the flag, [default] its value before anything was stored. */
internal class DataStoreAiUnlockStore(
    context: Context,
    key: String,
    private val default: Boolean,
) : AiUnlockStore {

    private val dataStore = context.applicationContext.billingDataStore
    private val preference = booleanPreferencesKey(key)

    override val unlocked: Flow<Boolean> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { it[preference] ?: default }
        .distinctUntilChanged()

    override suspend fun setUnlocked(value: Boolean) {
        dataStore.edit { it[preference] = value }
    }

    companion object {
        /** Set by [PlayAiUnlock] from Google Play's answers. */
        const val PLAY_KEY = "ai_unlocked"

        /** The simulated purchase of [DebugAiUnlock]. */
        const val DEBUG_KEY = "debug_ai_unlocked"
    }
}
