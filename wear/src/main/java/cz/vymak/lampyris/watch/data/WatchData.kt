package cz.vymak.lampyris.watch.data

import android.app.LocaleManager
import android.content.ComponentName
import android.content.Context
import android.os.LocaleList
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.i18n.UiLanguage
import cz.vymak.lampyris.watch.complication.AccountBalanceComplicationService
import cz.vymak.lampyris.watch.complication.BudgetComplicationService
import cz.vymak.lampyris.watch.complication.LeftToSpendComplicationService
import cz.vymak.lampyris.watch.complication.SpentTodayComplicationService
import cz.vymak.lampyris.watch.tile.AccountsTileService
import cz.vymak.lampyris.watch.tile.LampyrisTileService
import cz.vymak.lampyris.wear.WatchSnapshot
import cz.vymak.lampyris.wear.WearProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.io.IOException

private val Context.watchDataStore: DataStore<Preferences> by preferencesDataStore(name = "watch")
private val SNAPSHOT = stringPreferencesKey("snapshot")

/** The last snapshot the phone sent, kept for the app, the tile and the complication (which must not wait). */
class WatchStore private constructor(context: Context) {
    private val dataStore = context.applicationContext.watchDataStore

    val snapshots: Flow<WatchSnapshot?> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { WearProtocol.decode(it[SNAPSHOT]) }

    suspend fun snapshot(): WatchSnapshot? = snapshots.first()

    /** Stores the snapshot JSON as received; null (the phone removed it: sync turned off) forgets it. */
    suspend fun save(json: String?) {
        dataStore.edit { if (json == null) it.remove(SNAPSHOT) else it[SNAPSHOT] = json }
    }

    /** Name of the budget or account the complication [id] shows (chosen when it was added); null: the first one. */
    suspend fun complicationChoice(id: Int): String? = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .first()[choiceKey(id)]

    /** Sets or (null) forgets the choice of the complication [id]. */
    suspend fun setComplicationChoice(id: Int, name: String?) {
        dataStore.edit { if (name == null) it.remove(choiceKey(id)) else it[choiceKey(id)] = name }
    }

    private fun choiceKey(id: Int) = stringPreferencesKey("complication_$id")

    companion object {
        @Volatile
        private var instance: WatchStore? = null

        fun get(context: Context): WatchStore =
            instance ?: synchronized(this) { instance ?: WatchStore(context).also { instance = it } }
    }
}

/** Talks to the phone app over the Data Layer. Best effort: without a reachable phone nothing happens. */
object PhoneLink {

    /** A paired phone has the Lampyris app (not necessarily reachable right now). */
    suspend fun hasPhoneApp(context: Context): Boolean = try {
        Wearable.getCapabilityClient(context)
            .getCapability(WearProtocol.CAPABILITY_PHONE, CapabilityClient.FILTER_ALL)
            .await().nodes.isNotEmpty()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    /** Asks the phone for a fresh snapshot; it arrives through [WatchListenerService]. */
    suspend fun requestRefresh(context: Context) {
        try {
            val nodes = Wearable.getCapabilityClient(context)
                .getCapability(WearProtocol.CAPABILITY_PHONE, CapabilityClient.FILTER_REACHABLE)
                .await().nodes
            val client = Wearable.getMessageClient(context)
            for (node in nodes) client.sendMessage(node.id, WearProtocol.PATH_REFRESH, ByteArray(0)).await()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // No phone in reach: the stored figures stay, marked with their time.
        }
    }
}

/** Follows the phone app's language ([WatchSnapshot.language]) for texts and amount formats. */
object WatchLanguage {
    fun apply(context: Context, tag: String?) {
        val language = UiLanguage.fromTag(tag) ?: return
        AppTexts.language = language
        val manager = context.getSystemService(LocaleManager::class.java) ?: return
        val current = manager.applicationLocales
        if (current.size() == 1 && current[0].language == language.tag) return
        // Recreates the app's activities in the new language; services read it on their next request.
        manager.applicationLocales = LocaleList.forLanguageTags(language.tag)
    }

    /** AppTexts for the formatters, from the locale the app already runs in (before any snapshot arrived). */
    fun init(context: Context) {
        val locale = context.resources.configuration.locales[0]
        AppTexts.language = UiLanguage.fromTag(locale.language) ?: UiLanguage.EN
    }
}

/** Redraws the tiles and the complications from the stored snapshot. */
object WatchSurfaces {
    fun update(context: Context) {
        runCatching { TileService.getUpdater(context).requestUpdate(LampyrisTileService::class.java) }
        runCatching { TileService.getUpdater(context).requestUpdate(AccountsTileService::class.java) }
        for (service in COMPLICATIONS) {
            runCatching {
                ComplicationDataSourceUpdateRequester
                    .create(context, ComponentName(context, service))
                    .requestUpdateAll()
            }
        }
    }

    private val COMPLICATIONS = listOf(
        LeftToSpendComplicationService::class.java,
        BudgetComplicationService::class.java,
        AccountBalanceComplicationService::class.java,
        SpentTodayComplicationService::class.java,
    )

    /** Redraws one complication (its budget or account was just chosen). */
    fun updateComplication(context: Context, service: Class<*>, id: Int) {
        runCatching {
            ComplicationDataSourceUpdateRequester
                .create(context, ComponentName(context, service))
                .requestUpdate(id)
        }
    }
}
