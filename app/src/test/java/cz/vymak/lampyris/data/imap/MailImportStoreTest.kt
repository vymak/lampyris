package cz.vymak.lampyris.data.imap

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MailImportStoreTest {

    private val mailbox = MailboxSettings(MailProvider.CUSTOM, host = "imap.example.cz", user = "jan@example.cz")

    @Test
    fun `the same mailbox in other letter case keeps its password`() {
        assertTrue(mailbox.copy(host = "IMAP.Example.cz ", user = " Jan@Example.cz").isSameAs(mailbox))
        assertTrue(mailbox.isSameAs(mailbox.copy(host = "Imap.example.CZ", markSeen = true)))
        assertFalse(mailbox.copy(host = "imap.example.com").isSameAs(mailbox))
        assertFalse(mailbox.copy(port = MailboxSettings.PORT_STARTTLS).isSameAs(mailbox))
        assertFalse(mailbox.isSameAs(null))
    }

    @Test
    fun `retyping the host in other letter case forgets nothing learnt about the server`() {
        val stored = StoredMailImport().with(mailbox).copy(keywords = false, folders = listOf("INBOX"), processed = listOf("1", "2"))
        val same = stored.with(mailbox.copy(host = "IMAP.EXAMPLE.CZ"))
        assertEquals(stored, same)
        val other = stored.with(mailbox.copy(host = "imap.example.com"))
        assertNull(other.keywords)
        assertTrue(other.processed.isEmpty())
    }
}
