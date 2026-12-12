package cz.vymak.lampyris.files

import cz.vymak.lampyris.data.ai.TransactionTextRequests
import cz.vymak.lampyris.ui.editor.MAX_SENTENCE_LENGTH
import cz.vymak.lampyris.ui.editor.jpegNameOf
import cz.vymak.lampyris.ui.navigation.TransactionEditorRoute
import cz.vymak.lampyris.ui.shell.LaunchRequest
import cz.vymak.lampyris.ui.shell.SharedInput
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SharedContentTest {

    private val own = "cz.vymak.lampyris.debug"

    @Test
    fun onlyContentUrisOfOtherAppsAreRead() {
        assertTrue(SharedContent.isAcceptableStream("content", "com.android.providers.media.documents", own))
        assertTrue(SharedContent.isAcceptableStream("CONTENT", "media", own))
        // A file Uri could point anywhere, also into the app's private storage.
        assertFalse(SharedContent.isAcceptableStream("file", null, own))
        assertFalse(SharedContent.isAcceptableStream("file", "", own))
        // The app's own FileProvider (or any provider of the app) serves its private cache files.
        assertFalse(SharedContent.isAcceptableStream("content", "cz.vymak.lampyris.debug.fileprovider", own))
        assertFalse(SharedContent.isAcceptableStream("content", "CZ.VYMAK.LAMPYRIS.DEBUG.androidx-startup", own))
        assertFalse(SharedContent.isAcceptableStream("content", null, own))
        assertFalse(SharedContent.isAcceptableStream(null, "media", own))
        // Android drops a user before the authority: "0@…" still opens the app's own provider.
        assertFalse(SharedContent.isAcceptableStream("content", "0@cz.vymak.lampyris.debug.fileprovider", own))
        assertFalse(SharedContent.isAcceptableStream("content", "x@y@cz.vymak.lampyris.debug.fileprovider", own))
        assertFalse(SharedContent.isAcceptableStream("content", "0@", own))
        // A share from the work profile carries its user and is fine.
        assertTrue(SharedContent.isAcceptableStream("content", "10@media", own))
    }

    @Test
    fun sharedTextIsTrimmedCappedAndKeepsANewSubject() {
        assertEquals("Platba 349,90 Kč", SharedContent.sharedText("  Platba 349,90 Kč \n", null))
        assertEquals("Lidl\nPlatba 349,90 Kč", SharedContent.sharedText("Platba 349,90 Kč", "Lidl"))
        // A subject the text already contains is not repeated.
        assertEquals("Účtenka Lidl: 349,90 Kč", SharedContent.sharedText("Účtenka Lidl: 349,90 Kč", "lidl"))
        assertEquals("Lidl", SharedContent.sharedText("  ", "Lidl"))
        assertNull(SharedContent.sharedText(" \n ", "  "))
        assertNull(SharedContent.sharedText(null, null))
        assertEquals(SharedContent.MAX_TEXT_LENGTH, SharedContent.sharedText("x".repeat(5000), null)?.length)
    }

    @Test
    fun aSharedTextFitsZadatVetou() {
        // A shared text goes into "Zadat větou": the editor and the AI request must take all of it.
        assertTrue(MAX_SENTENCE_LENGTH >= SharedContent.MAX_TEXT_LENGTH)
        assertTrue(TransactionTextRequests.MAX_TEXT_LENGTH >= MAX_SENTENCE_LENGTH)
    }

    @Test
    fun aFileWithoutATypeIsRecognizedByItsContent() {
        fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
        assertEquals("application/pdf", MediaFiles.sniffMime("%PDF-1.7\n%âãÏÓ".toByteArray(Charsets.ISO_8859_1)))
        // A PDF header may follow some junk within the first kilobyte.
        assertEquals("application/pdf", MediaFiles.sniffMime(("\n".repeat(40) + "%PDF-1.4").toByteArray()))
        assertEquals("image/jpeg", MediaFiles.sniffMime(bytes(0xFF, 0xD8, 0xFF, 0xE0, 0, 0x10)))
        assertEquals("image/png", MediaFiles.sniffMime(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0)))
        assertEquals("image/gif", MediaFiles.sniffMime("GIF89a....".toByteArray()))
        assertEquals("image/webp", MediaFiles.sniffMime("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray()))
        assertEquals("image/heic", MediaFiles.sniffMime("\u0000\u0000\u0000\u0018ftypheic".toByteArray()))
        assertNull(MediaFiles.sniffMime("PK\u0003\u0004word/".toByteArray()))
        assertNull(MediaFiles.sniffMime(ByteArray(0)))
    }

    @Test
    fun aRecognizedFileGetsTheExtensionItLacked() {
        assertEquals("faktura-12345.pdf", MediaFiles.withExtension("faktura-12345", "application/pdf"))
        assertEquals("faktura.pdf", MediaFiles.withExtension("faktura.pdf", "application/pdf"))
        assertEquals("scan.png", MediaFiles.withExtension("scan", "image/png"))
        assertEquals("doklad", MediaFiles.withExtension("doklad", "application/zip"))
    }

    @Test
    fun convertedImagesGetAJpegName() {
        assertEquals("IMG_0042.jpg", jpegNameOf("IMG_0042.HEIC"))
        assertEquals("scan.v2.jpg", jpegNameOf("scan.v2.heif"))
        assertEquals("uctenka.jpg", jpegNameOf("uctenka"))
        assertEquals("foto.jpg", jpegNameOf(".heic"))
    }

    @Test
    fun theEditorRouteCarriesTheSharedContent() {
        val shared = SharedInput(file = "/cache/attachments/a.pdf", name = "faktura.pdf", mime = "application/pdf")
        val route = TransactionEditorRoute.forNew(LaunchRequest.NewTransaction(shared = shared))
        assertEquals(shared, route.sharedInput())
        assertNull(route.type)
        assertNull(TransactionEditorRoute.forNew(LaunchRequest.NewTransaction()).sharedInput())
        assertEquals(SharedInput(text = "Platba"), TransactionEditorRoute(sharedText = "Platba").sharedInput())
    }
}
