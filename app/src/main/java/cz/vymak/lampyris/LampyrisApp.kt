package cz.vymak.lampyris

import android.app.Application
import cz.vymak.lampyris.di.AppContainer
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.files.MediaFiles
import cz.vymak.lampyris.i18n.AppLanguage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.thread

class LampyrisApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        val startedAt = System.currentTimeMillis()
        // Before the container: demo data and formatters read the UI language from AppTexts.
        AppLanguage.init(this)
        container = AppContainer(this)
        // Notification channels in the UI language and the reminder's alarm, also for a start by a broadcast.
        container.startBackgroundWork()
        // Stale cache files (camera originals of lost results, uploads left behind, opened downloads) go once per
        // start, off the main thread. Only files older than a day are removed, so a camera target that still waits
        // for its result after a process death (and the editor's restored files) stay.
        thread(name = "lampyris-cache-cleanup", priority = Thread.MIN_PRIORITY) {
            MediaFiles.cleanCache(this)
            // What the offline mode keeps encrypted does not stay readable after it was opened, whatever its age.
            val mode = runCatching { runBlocking { container.settingsRepository.settings.first().connectionMode } }.getOrNull()
            if (mode == ConnectionMode.LOCAL) MediaFiles.clearOpenedAttachments(this, startedAt)
        }
    }
}
