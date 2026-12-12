package cz.vymak.lampyris.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

/**
 * The common path through the app in demo mode (no server needed): start, the Overview scrolled through, the
 * transaction list, a transaction's detail and the cash flow river. A fresh install starts with onboarding, where
 * "Try the demo" is tapped; texts are matched in both UI languages.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() = rule.collect(packageName = PACKAGE, includeInStartupProfile = true) {
        pressHome()
        startActivityAndWait()

        device.wait(Until.hasObject(By.text(DEMO)), TIMEOUT_MS)
        device.findObject(By.text(DEMO))?.click()
        device.wait(Until.hasObject(By.text(OVERVIEW)), TIMEOUT_MS)
        device.waitForIdle()

        // The Overview: charts, budgets and recent transactions.
        device.findObject(By.scrollable(true))?.let { list ->
            list.setGestureMargin(device.displayWidth / 5)
            repeat(3) { list.scroll(Direction.DOWN, 1f) }
            repeat(3) { list.scroll(Direction.UP, 1f) }
        }

        // The transaction list and one transaction.
        device.findObject(By.text(TRANSACTIONS))?.click()
        device.wait(Until.hasObject(By.text(TODAY)), TIMEOUT_MS)
        device.waitForIdle()
        device.findObject(By.scrollable(true))?.let { list ->
            list.setGestureMargin(device.displayWidth / 5)
            repeat(2) { list.scroll(Direction.DOWN, 1f) }
            repeat(2) { list.scroll(Direction.UP, 1f) }
        }
        device.findObject(By.textStartsWith("-"))?.click()
        device.waitForIdle()
        device.pressBack()
        device.waitForIdle()

        // The cash flow river (More → Cash flow): the chart by budget and by category, and the list under it.
        device.findObject(By.text(MORE))?.click()
        device.wait(Until.hasObject(By.text(CASH_FLOW)), TIMEOUT_MS)
        device.findObject(By.text(CASH_FLOW))?.click()
        device.wait(Until.hasObject(By.text(SUMMARY)), TIMEOUT_MS)
        device.waitForIdle()
        device.findObject(By.text(CATEGORIES))?.click()
        device.waitForIdle()
        // The list's items animate when the breakdown changes, so its node can go stale: scroll with fresh lookups.
        repeat(2) { scrollList(Direction.DOWN) }
        repeat(2) { scrollList(Direction.UP) }
        device.pressBack()
        device.waitForIdle()
    }

    /** Scrolls the screen's list one page, finding it again when the node it found went stale meanwhile. */
    private fun MacrobenchmarkScope.scrollList(direction: Direction) {
        repeat(3) {
            val list = device.findObject(By.scrollable(true)) ?: return
            try {
                list.setGestureMargin(device.displayWidth / 5)
                list.scroll(direction, 1f)
                return
            } catch (_: StaleObjectException) {
                device.waitForIdle()
            }
        }
    }

    private companion object {
        const val PACKAGE = "cz.vymak.lampyris"
        const val TIMEOUT_MS = 10_000L
        val DEMO: Pattern = Pattern.compile("Try the demo|Vyzkoušet demo")
        val OVERVIEW: Pattern = Pattern.compile("Overview|Přehled")
        val TRANSACTIONS: Pattern = Pattern.compile("Transactions|Transakce")
        val TODAY: Pattern = Pattern.compile("Today|Dnes")
        val MORE: Pattern = Pattern.compile("More|Více")
        val CASH_FLOW: Pattern = Pattern.compile("Cash flow|Peněžní tok")
        val SUMMARY: Pattern = Pattern.compile("Summary|Souhrn")
        val CATEGORIES: Pattern = Pattern.compile("Categories|Kategorie")
    }
}
