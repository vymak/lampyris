package cz.vymak.lampyris.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.extension.AfterEachCallback
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext

/**
 * The main dispatcher of tests whose view models read their data on real threads. Such work may still run when the test
 * is over. When it came back after the main dispatcher was gone, it failed, and so did whichever test ran at that moment;
 * so every view model is closed and waited for first.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TestScreens : BeforeEachCallback, AfterEachCallback {
    private val main = StandardTestDispatcher()
    private val opened = mutableListOf<ViewModel>()

    fun <T : ViewModel> open(viewModel: T): T = viewModel.also { opened += it }

    override fun beforeEach(context: ExtensionContext) = Dispatchers.setMain(main)

    override fun afterEach(context: ExtensionContext) {
        try {
            val jobs = opened.map { it.viewModelScope.coroutineContext.job }
            jobs.forEach { it.cancel() }
            val end = System.nanoTime() + 20_000_000_000L
            main.scheduler.runCurrent()
            while (jobs.any { !it.isCompleted }) {
                check(System.nanoTime() < end) { "a closed view model still works" }
                Thread.sleep(1)
                main.scheduler.runCurrent()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }
}
