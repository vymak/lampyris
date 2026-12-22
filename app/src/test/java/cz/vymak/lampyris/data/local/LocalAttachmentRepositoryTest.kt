package cz.vymak.lampyris.data.local

import cz.vymak.lampyris.domain.Attachment
import cz.vymak.lampyris.domain.BulkOptions
import cz.vymak.lampyris.domain.FireflyException
import cz.vymak.lampyris.domain.model.RuleAction
import cz.vymak.lampyris.domain.model.RuleDraft
import cz.vymak.lampyris.domain.model.RuleGroupDraft
import cz.vymak.lampyris.domain.model.RuleTrigger
import cz.vymak.lampyris.domain.model.RuleTriggerMoment
import cz.vymak.lampyris.domain.model.TransactionGroup
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.UUID

/** Attachments of the offline mode: encrypted files that come and go with their records. */
class LocalAttachmentRepositoryTest {

    @TempDir
    lateinit var directory: File

    private val phone by lazy { TestPhone(directory) }
    private val attachments get() = phone.attachments
    private val repository get() = phone.repository
    private val target get() = File(directory, "opened/copy.pdf")

    private fun reasonOf(block: suspend () -> Unit): FireflyException.LocalData.Reason =
        assertThrows(FireflyException.LocalData::class.java) { runBlocking { block() } }.reason

    private suspend fun upload(group: TransactionGroup, split: Int = 0, content: ByteArray = "%PDF-1.7 obsah".toByteArray()): Attachment =
        attachments.upload(group.splits[split].journalId, phone.picked(content), "uctenka.pdf", null)

    @Test
    fun `a file belongs to one split and all of it survives a restart`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = phone.account("Banka")
        val saved = repository.createTransaction(phone.expense(phone.split(bank, "10"), phone.split(bank, "20", "Druhá")))
        val attachment = upload(saved, split = 1)
        phone.restart()

        assertEquals(listOf(attachment), attachments.transactionAttachments(saved.id))
        assertEquals(saved.splits[1].journalId, attachment.journalId)
        assertEquals(listOf(false, true), repository.transaction(saved.id).splits.map { it.hasAttachments })

        // An edit that keeps the split keeps the file and the mark.
        val kept = phone.expense(
            phone.split(bank, "11", journalId = saved.splits[0].journalId),
            phone.split(bank, "21", "Druhá", journalId = saved.splits[1].journalId),
        )
        repository.updateTransaction(saved.id, kept)
        phone.restart()
        assertEquals(listOf(false, true), repository.transaction(saved.id).splits.map { it.hasAttachments })
        assertEquals(1, phone.storedFiles().size)
    }

    @Test
    fun `any size comes back as it was, an empty and a too large file are refused`() = runBlocking<Unit> {
        repository.create("CZK")
        val saved = repository.createTransaction(phone.expense(phone.split(phone.account("Banka"), "10")))
        val chunk = 64 * 1024
        for (size in listOf(1, chunk - 1, chunk, chunk + 1, 20 * 1024 * 1024)) {
            val content = ByteArray(size) { (it * 31 + it / 251).toByte() }
            val attachment = upload(saved, content = content)
            attachments.download(attachment.id, target)
            assertArrayEquals(content, target.readBytes(), "size $size")
            attachments.delete(attachment.id)
        }
        for (size in listOf(0, 20 * 1024 * 1024 + 1)) {
            val error = assertThrows(FireflyException.Validation::class.java) { runBlocking { upload(saved, content = ByteArray(size)) } }
            assertEquals(setOf("file"), error.fieldErrors.keys)
        }
        assertTrue(phone.storedFiles().isEmpty())
    }

    @Test
    fun `a changed, reordered or shortened file is refused and nothing is written`() = runBlocking<Unit> {
        repository.create("CZK")
        val saved = repository.createTransaction(phone.expense(phone.split(phone.account("Banka"), "10")))
        val text = "Tajný obsah účtenky. "
        val attachment = upload(saved, content = text.repeat(10_000).toByteArray())
        val file = File(phone.filesDirectory, phone.storedFiles().single())
        val sealed = file.readBytes()
        assertFalse(String(sealed, Charsets.UTF_8).contains("Tajný"))
        assertFalse(file.name.contains("uctenka"))

        val chunk = 64 * 1024 + 16
        val prefix = 7
        val damaged = listOf(
            sealed.copyOf().also { it[sealed.size / 2] = (it[sealed.size / 2] + 1).toByte() },
            sealed.copyOf(prefix + 2 * chunk),
            sealed.copyOf(3),
            sealed.copyOfRange(0, prefix) + sealed.copyOfRange(prefix + chunk, prefix + 2 * chunk) +
                sealed.copyOfRange(prefix, prefix + chunk) + sealed.copyOfRange(prefix + 2 * chunk, sealed.size),
        )
        for (content in damaged) {
            file.writeBytes(content)
            assertEquals(FireflyException.LocalData.Reason.FILE_UNREADABLE, reasonOf { attachments.download(attachment.id, target) })
            assertTrue(target.parentFile.list().orEmpty().isEmpty())
        }
        file.delete()
        assertEquals(FireflyException.LocalData.Reason.FILE_UNREADABLE, reasonOf { attachments.download(attachment.id, target) })
    }

    @Test
    fun `a readable copy that cannot be written is no damaged attachment`() = runBlocking<Unit> {
        repository.create("CZK")
        val saved = repository.createTransaction(phone.expense(phone.split(phone.account("Banka"), "10")))
        val attachment = upload(saved)
        val noDirectory = File(phone.picked("soubor".toByteArray(), "file"), "copy.pdf")
        assertEquals(FireflyException.LocalData.Reason.NOT_SAVED, reasonOf { attachments.download(attachment.id, noDirectory) })
        attachments.download(attachment.id, target)
        assertTrue(target.isFile)
    }

    @Test
    fun `the type is told by the content, also behind some junk`() = runBlocking<Unit> {
        repository.create("CZK")
        val saved = repository.createTransaction(phone.expense(phone.split(phone.account("Banka"), "10")))
        suspend fun typeOf(content: ByteArray, name: String) =
            attachments.upload(saved.first.journalId, phone.picked(content), name, null).mime
        assertEquals("application/pdf", typeOf(ByteArray(500) + "%PDF-1.4".toByteArray(), "faktura.txt"))
        assertEquals("image/heic", typeOf(byteArrayOf(0, 0, 0, 24) + "ftypheic".toByteArray(), "foto"))
        assertEquals("text/plain", typeOf("jen text".toByteArray(), "poznamky.txt"))
    }

    @Test
    fun `whatever removes a transaction or its split removes its files`() = runBlocking<Unit> {
        repository.create("CZK")
        val bank = phone.account("Banka")
        suspend fun saved(description: String = "Nákup") =
            repository.createTransaction(phone.expense(phone.split(bank, "10", description))).also { upload(it) }
        suspend fun assertNothingLeft(what: String) {
            assertTrue(phone.storedFiles().isEmpty(), what)
            assertTrue(phone.store.rows.keys.none { it.kind == RecordKind.ATTACHMENT }, what)
        }

        repository.deleteTransaction(saved().id)
        assertNothingLeft("deleted transaction")

        val split = repository.createTransaction(phone.expense(phone.split(bank, "10"), phone.split(bank, "20", "Druhá")))
        upload(split, split = 1)
        repository.updateTransaction(split.id, phone.expense(phone.split(bank, "10", journalId = split.first.journalId)))
        assertNothingLeft("removed split")

        repository.deleteTransactions(listOf(saved().id, saved().id), BulkOptions())
        assertNothingLeft("bulk delete")

        saved("Smazat pravidlem")
        val ruleGroup = phone.management.createRuleGroup(RuleGroupDraft("Úklid"))
        val rule = phone.management.createRule(
            RuleDraft(
                groupId = ruleGroup.id,
                title = "Smazat",
                moment = RuleTriggerMoment.MANUAL,
                triggers = listOf(RuleTrigger("description_is", "Smazat pravidlem")),
                actions = listOf(RuleAction("delete_transaction", "")),
            ),
        )
        phone.management.applyRule(rule.id, phone.today.minusDays(1), phone.today)
        assertNothingLeft("rule action")

        saved()
        phone.management.deleteAccount(bank.id)
        assertNothingLeft("deleted account")
    }

    @Test
    fun `the mark of a transaction goes with its last file`() = runBlocking<Unit> {
        repository.create("CZK")
        val saved = repository.createTransaction(phone.expense(phone.split(phone.account("Banka"), "10")))
        val first = upload(saved)
        val second = upload(saved)
        attachments.delete(first.id)
        assertTrue(repository.transaction(saved.id).first.hasAttachments)
        assertEquals(1, phone.storedFiles().size)
        attachments.delete(second.id)
        phone.restart()
        assertFalse(repository.transaction(saved.id).first.hasAttachments)
        assertTrue(phone.storedFiles().isEmpty())
    }

    @Test
    fun `a refused write leaves no file behind and takes none away`() = runBlocking<Unit> {
        repository.create("CZK")
        val saved = repository.createTransaction(phone.expense(phone.split(phone.account("Banka"), "10")))
        val kept = upload(saved)
        val before = phone.storedFiles()
        phone.store.failWrites = true
        assertEquals(FireflyException.LocalData.Reason.NOT_SAVED, reasonOf { upload(saved) })
        assertEquals(FireflyException.LocalData.Reason.NOT_SAVED, reasonOf { attachments.delete(kept.id) })
        phone.store.failWrites = false
        assertEquals(before, phone.storedFiles())
        phone.restart()
        assertEquals(listOf(kept), attachments.transactionAttachments(saved.id))
        attachments.download(kept.id, target)
        assertTrue(target.isFile)
    }

    @Test
    fun `the clean-up at the start takes only what belongs to nothing`() = runBlocking<Unit> {
        repository.create("CZK")
        val saved = repository.createTransaction(phone.expense(phone.split(phone.account("Banka"), "10")))
        upload(saved)
        val lost = File(phone.filesDirectory, UUID.randomUUID().toString()).apply { writeText("x") }

        // Data that cannot be read says nothing about which files belong to it.
        val key = phone.store.key
        phone.store.key = RecordCipher.newKey()
        phone.restart()
        assertEquals(FireflyException.LocalData.Reason.UNREADABLE, reasonOf { repository.tags() })
        assertEquals(2, phone.storedFiles().size)

        phone.store.key = key
        // An upload whose record is not stored yet, while the data is read again.
        val uploading = phone.files.store(phone.picked("nahrává se".toByteArray()))
        repository.tags()
        assertFalse(lost.exists())
        assertTrue(uploading.name in phone.storedFiles())
        assertEquals(2, phone.storedFiles().size)
        phone.restart()
        repository.tags()
        assertFalse(uploading.name in phone.storedFiles())
        assertEquals(1, attachments.transactionAttachments(saved.id).size)
    }
}
