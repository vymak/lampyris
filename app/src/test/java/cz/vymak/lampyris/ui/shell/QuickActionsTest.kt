package cz.vymak.lampyris.ui.shell

import cz.vymak.lampyris.domain.model.TransactionType
import cz.vymak.lampyris.ui.editor.EditorAutoStart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class QuickActionsTest {

    private fun parse(action: String?, extras: Map<String, String> = emptyMap()): PendingLaunch? =
        LaunchIntents.launchRequestOf(action) { extras[it] }

    @Test
    fun shortcutsFollowTheChosenOrder() {
        assertEquals(
            listOf(QuickAction.EXPENSE, QuickAction.INCOME, QuickAction.TRANSFER, QuickAction.RECEIPT,
                QuickAction.DICTATE, QuickAction.CHAT),
            quickActions(connected = true, aiReady = true, max = 15),
        )
        assertEquals(listOf(0, 1, 2, 3, 4, 5), QuickAction.entries.map { it.rank })
    }

    @Test
    fun aiShortcutsOnlyWhileTheAiIsSetUp() {
        assertEquals(
            listOf(QuickAction.EXPENSE, QuickAction.INCOME, QuickAction.TRANSFER),
            quickActions(connected = true, aiReady = false, max = 15),
        )
    }

    @Test
    fun noShortcutsWithoutAConnection() {
        assertEquals(emptyList<QuickAction>(), quickActions(connected = false, aiReady = true, max = 15))
    }

    @Test
    fun theListIsCutToTheLauncherMaximum() {
        // A longer list would be refused as a whole and leave no shortcut at all.
        assertEquals(
            listOf(QuickAction.EXPENSE, QuickAction.INCOME, QuickAction.TRANSFER, QuickAction.RECEIPT),
            quickActions(connected = true, aiReady = true, max = 4),
        )
        assertEquals(emptyList<QuickAction>(), quickActions(connected = true, aiReady = true, max = 0))
    }

    @Test
    fun expenseKeepsTheIdOfThePinnedNewTransactionShortcut() {
        assertEquals("new_transaction", QuickAction.EXPENSE.id)
        assertEquals(QuickAction.entries.size, QuickAction.entries.map { it.id }.toSet().size)
    }

    @Test
    fun oldNewTransactionIntentOpensAnExpense() {
        val launch = parse(LaunchIntents.ACTION_NEW_TRANSACTION)
        assertEquals(PendingLaunch(LaunchRequest.NewTransaction(type = null, autoStart = null)), launch)
    }

    @Test
    fun everyShortcutRequestSurvivesTheIntentRoundTrip() {
        for (action in QuickAction.entries) {
            val (intentAction, extras) = LaunchIntents.extrasOf(action.request)
            assertEquals(PendingLaunch(action.request), parse(intentAction, extras), action.name)
        }
    }

    @Test
    fun notificationRequestsKeepTheirIdsAndDataSource() {
        val requests = listOf(
            LaunchRequest.Subscriptions,
            LaunchRequest.BudgetDetail("7"),
            LaunchRequest.AccountDetail("12"),
        )
        for (request in requests) {
            val (action, extras) = LaunchIntents.extrasOf(request)
            val withSource = extras + (LaunchIntents.EXTRA_DATA_SOURCE to "https://firefly.example.com")
            assertEquals(PendingLaunch(request, "https://firefly.example.com"), parse(action, withSource))
        }
    }

    @Test
    fun typesAndAutoStartsAreParsed() {
        val launch = parse(
            LaunchIntents.ACTION_NEW_TRANSACTION,
            mapOf(LaunchIntents.EXTRA_TYPE to "TRANSFER", LaunchIntents.EXTRA_AUTO_START to "VOICE"),
        )
        assertEquals(LaunchRequest.NewTransaction(TransactionType.TRANSFER, EditorAutoStart.VOICE), launch?.request)
    }

    @Test
    fun unknownValuesAreIgnoredOrRefused() {
        // A type the editor cannot create and an unknown auto-start fall back to a plain withdrawal.
        val launch = parse(
            LaunchIntents.ACTION_NEW_TRANSACTION,
            mapOf(LaunchIntents.EXTRA_TYPE to "OPENING_BALANCE", LaunchIntents.EXTRA_AUTO_START to "TELEPORT"),
        )
        assertEquals(LaunchRequest.NewTransaction(), launch?.request)
        assertNull(parse("android.intent.action.MAIN"))
        assertNull(parse(null))
        assertNull(parse(LaunchIntents.ACTION_OPEN, mapOf(LaunchIntents.EXTRA_DESTINATION to "nowhere")))
        // A detail without an id cannot be opened.
        assertNull(parse(LaunchIntents.ACTION_OPEN, mapOf(LaunchIntents.EXTRA_DESTINATION to "budget")))
    }

    @Test
    fun sharedContentNeverTravelsInAnIntent() {
        val shared = SharedInput(file = "/data/user/0/x/cache/attachments/a.jpg", name = "a.jpg", mime = "image/jpeg")
        val (action, extras) = LaunchIntents.extrasOf(LaunchRequest.NewTransaction(TransactionType.WITHDRAWAL, shared = shared))
        assertEquals(LaunchIntents.ACTION_NEW_TRANSACTION, action)
        assertEquals(mapOf(LaunchIntents.EXTRA_TYPE to "WITHDRAWAL"), extras)
        // An intent with made-up extras gives a plain new transaction, never one with a file.
        val parsed = parse(LaunchIntents.ACTION_NEW_TRANSACTION, extras + ("file" to shared.file!!))
        assertEquals(LaunchRequest.NewTransaction(TransactionType.WITHDRAWAL), parsed?.request)
    }

    @Test
    fun onlySharedImagesCanBeReadAsReceipts() {
        assertTrue(SharedInput(file = "/c/a.jpg", mime = "image/jpeg").isImage)
        assertFalse(SharedInput(file = "/c/a.pdf", mime = "application/pdf").isImage)
        assertFalse(SharedInput(text = "Platba 349,90 Kč", mime = "image/jpeg").isImage)
    }
}
