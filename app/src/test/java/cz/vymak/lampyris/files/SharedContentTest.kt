package cz.vymak.lampyris.files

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
