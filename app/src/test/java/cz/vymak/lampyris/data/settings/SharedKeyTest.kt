package cz.vymak.lampyris.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import cz.vymak.lampyris.data.notifications.NotificationSettingsCodec
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.notifications.NotificationPrefs
import cz.vymak.lampyris.domain.notifications.NotificationSettings
import cz.vymak.lampyris.domain.notifications.SourceNotificationState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate

/** The key all the small stores share, with a Keystore that behaves like keystore2: keys have ids, the hardware is serial. */
class SharedKeyTest {

    @TempDir
    lateinit var directory: File

    /** [TextCipher] with the steps of TokenCipher: look the alias up, make a key when there is none, begin an operation. */
    private class Keystore2 : TextCipher {
        private val hardware = Any()
        private val database = Any()
        private var ids = 0
        private var alias: Int? = null

        /** Every operation fails; only the database of the keys answers, so a key can still be deleted. */
        @Volatile var outage = false
        @Volatile var generated = 0
        @Volatile var deleted = 0

        private fun lookUp(): Int? = synchronized(database) { alias }

        private fun generate(): Int {
            val id = synchronized(hardware) {
                Thread.sleep(15)
                synchronized(database) { ++ids }
            }
            synchronized(database) { alias = id } // the alias is rebound, the former key is gone
            generated++
            return id
        }

        private fun begin(id: Int) {
            if (outage) throw IllegalStateException("BackendBusyException")
            // The blob is read from the database before the hardware is free.
            if (lookUp() != id) throw IllegalStateException("KEY_NOT_FOUND")
            synchronized(hardware) { Thread.sleep(1) }
        }

        override fun encrypt(plain: String): String {
            val id = lookUp() ?: if (outage) throw IllegalStateException("BackendBusyException") else generate()
            begin(id)
            return "$id:" + plain.reversed()
        }

        override fun decrypt(stored: String): String? = try {
            lookUp()?.let { id ->
                begin(id)
                if (stored.startsWith("$id:")) stored.substringAfter(':').reversed() else null
            }
        } catch (_: Exception) {
            null
        }

        /** The key is there whenever this store answers at all: an outage proves nothing. */
        override fun isKeyBroken() = false

        override fun deleteKey() {
            deleted++
            synchronized(database) { alias = null }
        }
    }

    private val key = stringPreferencesKey("document")
    private var keystore = Keystore2()

    private class App(val notifications: PrivateDocument, val other: PrivateDocument)

    private fun isOffline(text: String) = AppSettings.LOCAL_SOURCE_KEY in NotificationSettingsCodec.decode(text).sources

    private suspend fun <T> app(folder: File = directory, block: suspend (App) -> T): T {
        val scope = CoroutineScope(Dispatchers.IO + Job())
        val texts = PrivateTexts(keystore)
        fun document(name: String, isPrivate: (String) -> Boolean): PrivateDocument {
            val store: DataStore<Preferences> = PreferenceDataStoreFactory.create(
                migrations = listOf(SealPrivateDocument(key, texts, isPrivate = isPrivate)),
                scope = scope,
            ) { File(folder, "$name.preferences_pb") }
            return PrivateDocument(store, key, texts, isPrivate)
        }
        try {
            return block(App(document("notifications", ::isOffline), document("other") { true }))
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
        }
    }

    private val limits = NotificationSettingsCodec.encode(
        NotificationSettings(
            prefs = NotificationPrefs(lowBalance = true, reminder = true),
            sources = mapOf(AppSettings.LOCAL_SOURCE_KEY to SourceNotificationState(thresholds = mapOf("1" to BigDecimal("5000")))),
        ),
    )

    private suspend fun App.setLastEntryDate(day: LocalDate) = notifications.update { text ->
        NotificationSettingsCodec.encode(NotificationSettingsCodec.decode(text).copy(lastEntryDate = day))
    }

    private suspend fun App.stored() = NotificationSettingsCodec.decode(notifications.text.first())

    /** The second store may come up to about the time of making a key later, it need not be the same moment. */
    @Test
    fun `texts sealed for the first time a few milliseconds apart all stay readable`() = runBlocking<Unit> {
        val lost = mutableMapOf<Long, Int>()
        for (apart in listOf(0L, 3L, 6L, 10L, 40L)) {
            repeat(5) { round ->
                keystore = Keystore2()
                val folder = File(directory, "$apart-$round").apply { mkdirs() }
                app(folder) { app ->
                    app.notifications.text.first() // both files are open already
                    app.other.text.first()
                    joinAll(
                        launch(Dispatchers.IO) { app.notifications.update { limits } },
                        launch(Dispatchers.IO) {
                            delay(apart)
                            app.other.update { "widget" }
                        },
                    )
                }
                app(folder) { app ->
                    if (app.stored().sources.isEmpty() || app.other.text.first() != "widget") lost.merge(apart, 1, Int::plus)
                }
            }
        }
        assertEquals(emptyMap<Long, Int>(), lost, "milliseconds apart = how many of 5 lost a text")
    }

    /** The same through the migration of what an older version stored in plain. */
    @Test
    fun `plain texts of an older version all stay readable`() = runBlocking<Unit> {
        var lost = 0
        repeat(5) { round ->
            keystore = Keystore2()
            val folder = File(directory, "old-$round").apply { mkdirs() }
            for ((name, text) in listOf("notifications" to limits, "other" to "50000")) {
                val scope = CoroutineScope(Dispatchers.IO + Job())
                PreferenceDataStoreFactory.create(scope = scope) { File(folder, "$name.preferences_pb") }.edit { it[key] = text }
                scope.coroutineContext.job.cancelAndJoin()
            }
            app(folder) { app -> joinAll(launch { app.notifications.text.first() }, launch { app.other.text.first() }) }
            app(folder) { app -> if (app.stored().sources.isEmpty() || app.other.text.first() != "50000") lost++ }
        }
        assertEquals(0, lost, "of 5 first starts")
    }

    /** The new text has no offline data any more, so it is stored in plain and needs no Keystore at all. */
    @Test
    fun `an entry saved while the Keystore does not work keeps the limits and the reminder`() = runBlocking<Unit> {
        app { it.notifications.update { limits } }
        keystore.outage = true
        app { runCatching { it.setLastEntryDate(LocalDate.of(2026, 12, 23)) } }
        keystore.outage = false
        app { app ->
            assertEquals(BigDecimal("5000"), app.stored().source(AppSettings.LOCAL_SOURCE_KEY).thresholds["1"])
            assertEquals(true, app.stored().prefs.reminder)
        }
    }

    /** One write of anything during an outage must not cost the key of all the other texts. */
    @Test
    fun `an outage of the Keystore costs nothing but the write made in it`() = runBlocking<Unit> {
        app { app ->
            app.notifications.update { limits }
            app.other.update { "widget 1" }
            keystore.outage = true
            runCatching { app.other.update { "widget 2" } }
            keystore.outage = false
        }
        app { app ->
            assertEquals(
                BigDecimal("5000"),
                app.stored().source(AppSettings.LOCAL_SOURCE_KEY).thresholds["1"],
                "keys deleted: ${keystore.deleted}, the write itself: ${app.other.text.first()}",
            )
        }
    }
}
