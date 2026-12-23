package cz.vymak.lampyris.data.settings

import android.content.Context
import android.content.ContextWrapper
import cz.vymak.lampyris.domain.ConnectionMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** One test only: the store of the settings is one for the whole process, so a second one would find the first one's file. */
class DataStoreSettingsRepositoryTest {

    @TempDir
    lateinit var directory: File

    /** What DataStore asks a Context for. */
    private inner class Files : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = directory
    }

    @Test
    fun `every restored backup makes another generation of the offline data`() = runBlocking<Unit> {
        val repository = DataStoreSettingsRepository(Files())
        suspend fun stored() = repository.settings.first().let { it.connectionMode to it.localDataGeneration }
        assertEquals(ConnectionMode.NONE to 0, stored())
        repository.enableLocal()
        assertEquals(ConnectionMode.LOCAL to 0, stored(), "the data an older version has stored")
        repository.localDataReplaced()
        repository.enableLocal()
        assertEquals(ConnectionMode.LOCAL to 1, stored())
        repository.signOut() // everything was deleted
        assertEquals(ConnectionMode.NONE to 1, stored())
        repository.localDataReplaced() // restored from the first screen
        assertEquals(ConnectionMode.LOCAL to 2, stored())
    }
}
