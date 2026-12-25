package cz.vymak.lampyris.ui.receipts

import cz.vymak.lampyris.ui.shell.LaunchIntents
import cz.vymak.lampyris.ui.shell.LaunchRequest
import cz.vymak.lampyris.ui.shell.SharedInput
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.math.BigDecimal

/** Which files are taken (the web app's fileIntake.test.ts), receipts shared at once, and the saved batch. */
class ReceiptIntakeTest {

    @Test
    fun imagesAndPdfsAreTakenOnceAndOthersSayWhyNot() {
        fun reason(mime: String?, size: Long = 10, digest: String = "new", count: Int = 1) =
            rejectReason(mime, size, digest, known = setOf("old"), count = count)
        assertNull(reason("image/jpeg"))
        assertNull(reason("application/pdf"))
        assertNull(reason("image/heic"))
        assertEquals(RejectReason.TYPE, reason("text/plain"))
        assertEquals(RejectReason.TYPE, reason("image/svg+xml"))
        assertEquals(RejectReason.TYPE, reason(null))
        assertEquals(RejectReason.EMPTY, reason("image/png", size = 0))
        assertEquals(RejectReason.DUPLICATE, reason("image/jpeg", digest = "old"))
        assertEquals(RejectReason.LIMIT, reason("image/jpeg", count = MAX_RECEIPTS))
    }

    @Test
    fun onlySeveralSharedReceiptsMakeABatch() {
        assertTrue(isReceiptBatch(taken = 2, failed = 0))
        assertTrue(isReceiptBatch(taken = 1, failed = 1))
        assertFalse(isReceiptBatch(taken = 1, failed = 0))
        assertFalse(isReceiptBatch(taken = 0, failed = 3))
    }

    @Test
    fun theInboxHandsEveryShareOverOnce() {
        val inbox = ReceiptInbox()
        val first = SharedReceipts(listOf(SharedInput(file = "/c/a.jpg")), note = "Nákup")
        inbox.offer(first)
        inbox.offer(SharedReceipts(emptyList()))
        assertEquals(listOf(first), inbox.takeAll())
        assertEquals(emptyList<SharedReceipts>(), inbox.takeAll())
    }

    @Test
    fun sharedReceiptsNeverTravelInAnIntent() {
        val shared = SharedReceipts(listOf(SharedInput(file = "/data/a.jpg", mime = "image/jpeg")))
        val (action, extras) = LaunchIntents.extrasOf(LaunchRequest.Receipts(shared))
        assertFalse(extras.values.any { "/data" in it })
        assertEquals(LaunchRequest.Receipts(), LaunchIntents.launchRequestOf(action) { extras[it] }?.request)
    }

    // ---- Process death ----

    @Test
    fun theBatchSurvivesAProcessDeath(@TempDir dir: File) {
        val file = File(dir, "a.jpg").apply { writeText("x") }
        val row = testRow(7) {
            copy(
                file = file, downscaled = true, scan = ScanState.DONE, warnings = listOf("w"), amount = "12,5",
                foreignAmount = "1", foreignCurrency = "EUR", merchant = "Albert", merchantId = "20", description = "Nákup",
                category = "Potraviny", budgetId = "7", notes = "n", selected = true, asNew = true, confirmedGroup = "3",
                refusedGroup = "4", attempt = CreateAttempt(100, day("2026-12-10"), BigDecimal("12.5"), "1", asked = setOf("101")),
            )
        }
        val restored = decodeBatch(encodeBatch(listOf(row), emptySet()), firstKey = 1).single()
        // The currency comes back with the accounts.
        assertEquals(row.copy(currency = null, file = file.absoluteFile), restored)
    }

    @Test
    fun unfinishedWorkIsRestoredCarefully(@TempDir dir: File) {
        val file = File(dir, "a.jpg").apply { writeText("x") }
        val gone = File(dir, "gone.jpg")
        val rows = listOf(
            testRow(1) { copy(file = file, scan = ScanState.READING, selected = true) },
            testRow(2) { copy(file = gone) },
            testRow(3) { copy(file = gone, saved = SavedReceipt("5", attached = true, fillFailed = true)) },
            testRow(4) { copy(file = file, created = CreatedTransaction("6", "60")) },
        )
        val restored = decodeBatch(encodeBatch(rows, saving = setOf(1L)), firstKey = 1)
        assertEquals(3, restored.size)
        assertEquals(ScanState.IDLE, restored[0].scan)
        assertNull(restored[0].selected)
        assertEquals(SavedReceipt("5", attached = true, fillFailed = true), restored[1].saved)
        assertEquals(CreatedTransaction("6", "60"), restored[2].created)
    }

    @Test
    fun aSnapshotIsNeverTooLargeOrFatal() {
        assertNull(encodeBatch(emptyList(), emptySet()))
        assertEquals(emptyList<ReceiptRow>(), decodeBatch("{broken", 1))
        val long = List(50) { testRow(it + 1L) { copy(notes = "x".repeat(10_000)) } }
        assertTrue(requireNotNull(encodeBatch(long, emptySet())).length < 200_000)
    }

    @Test
    fun `restored rows keep their keys`(@TempDir keysDir: File) {
        val file = File(keysDir, "x.jpg").apply { writeText("x") }
        val rows = listOf(testRow(1), testRow(3)).map { it.copy(file = file) }
        assertEquals(listOf(1L, 3L), decodeBatch(encodeBatch(rows, emptySet()), firstKey = 1).map { it.key })
    }
}
