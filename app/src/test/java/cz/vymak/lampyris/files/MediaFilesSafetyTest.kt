package cz.vymak.lampyris.files

import cz.vymak.lampyris.ui.transactions.settleUploadedFile
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class MediaFilesSafetyTest {

    @Test
    fun documentsAndImagesFromTheServerAreViewable() {
        assertTrue(MediaFiles.isViewableAttachment("application/pdf", "12-faktura.pdf"))
        assertTrue(MediaFiles.isViewableAttachment("image/jpeg", "12-uctenka.jpg"))
        assertTrue(MediaFiles.isViewableAttachment("text/plain", "12-poznamky.txt"))
        assertTrue(MediaFiles.isViewableAttachment("application/zip", "12-podklady.zip"))
        // Firefly III downloads are always octet-stream; the extension then decides.
        assertTrue(MediaFiles.isViewableAttachment("application/octet-stream", "12-vypis.xlsx"))
        assertTrue(MediaFiles.isViewableAttachment(null, "12-bez-pripony"))
    }

    @Test
    fun appPackagesAndWebPagesAreNotHandedToAnotherApp() {
        // The server names both the type and the file name, so either is enough.
        assertFalse(MediaFiles.isViewableAttachment("application/vnd.android.package-archive", "12-faktura.pdf"))
        assertFalse(MediaFiles.isViewableAttachment("application/pdf", "12-update.apk"))
        assertFalse(MediaFiles.isViewableAttachment("application/octet-stream", "12-update.APK"))
        assertFalse(MediaFiles.isViewableAttachment("Text/HTML; charset=utf-8", "12-faktura"))
        assertFalse(MediaFiles.isViewableAttachment(null, "12-stranka.html"))
        assertFalse(MediaFiles.isViewableAttachment(null, "12-stranka.xhtml"))
        assertFalse(MediaFiles.isViewableAttachment("application/javascript", "12-a.txt"))
        assertFalse(MediaFiles.isViewableAttachment(null, "12-skript.js"))
        assertFalse(MediaFiles.isViewableAttachment(null, "12-bundle.xapk"))
    }

    @Test
    fun picturesWithScriptsAndCertificatesAreNotHandedToAnotherApp() {
        // A browser runs the script inside an SVG or XML file like the one of a web page.
        assertFalse(MediaFiles.isViewableAttachment("image/svg+xml", "12-logo.png"))
        assertFalse(MediaFiles.isViewableAttachment("application/octet-stream", "12-logo.SVG"))
        assertFalse(MediaFiles.isViewableAttachment("text/xml", "12-vypis"))
        assertFalse(MediaFiles.isViewableAttachment(null, "12-vypis.xml"))
        // The viewer would be the system's certificate installer.
        assertFalse(MediaFiles.isViewableAttachment("application/x-x509-ca-cert", "12-faktura.pdf"))
        assertFalse(MediaFiles.isViewableAttachment(null, "12-faktura.crt"))
        assertFalse(MediaFiles.isViewableAttachment(null, "12-klic.p12"))
        assertFalse(MediaFiles.isViewableAttachment("application/x-pkcs12", "12-klic"))
    }

    @Test
    fun signingOutEmptiesTheCacheDirsWhateverTheAge(@TempDir cacheDir: File) {
        val fresh = File(cacheDir, "attachments/12-faktura.pdf").apply { parentFile!!.mkdirs(); writeText("pdf") }
        val export = File(cacheDir, "attachments/lampyris-transakce-2026-01-01-2026-12-31.csv").apply { writeText("csv") }
        val receipt = File(cacheDir, "receipts/scan/uctenka.jpg").apply { parentFile!!.mkdirs(); writeText("jpg") }
        val photo = File(cacheDir, "camera/photo.jpg").apply { parentFile!!.mkdirs(); writeText("jpg") }
        // Not one of the app's shared cache dirs (e.g. the HTTP or image cache): left alone.
        val other = File(cacheDir, "other/keep.bin").apply { parentFile!!.mkdirs(); writeText("x") }

        MediaFiles.clearCache(cacheDir)

        listOf(fresh, export, receipt, photo).forEach { assertFalse(it.exists(), it.path) }
        assertFalse(receipt.parentFile!!.exists(), "an emptied sub-directory goes too")
        assertTrue(other.exists())
        assertEquals(0, File(cacheDir, "attachments").list().orEmpty().size)
    }

    @Test
    fun theOfflineModeKeepsNoReadableCopiesOfOpenedAttachments(@TempDir cacheDir: File) {
        val startedAt = System.currentTimeMillis()
        val hour = 60 * 60 * 1000L
        fun file(name: String, age: Long) =
            File(cacheDir, "attachments/$name").apply { parentFile!!.mkdirs(); writeText("x"); setLastModified(startedAt - age) }
        val opened = file("12-faktura.pdf", age = 1000)
        val older = file("3-uctenka.jpg", age = 30 * hour)
        val interrupted = file("download-123.part", age = hour)
        val kept = listOf(
            file("picked-0b1c.pdf", age = hour),
            file("lampyris-transakce-2026-01-01-2026-12-31.csv", age = hour),
            file("13-prave-otevrena.pdf", age = -1000), // opened since the start
        )

        MediaFiles.clearOpenedAttachments(cacheDir, startedAt)

        listOf(opened, older, interrupted).forEach { assertFalse(it.exists(), it.name) }
        kept.forEach { assertTrue(it.exists(), it.name) }
        MediaFiles.clearOpenedAttachments(File(cacheDir, "nothing"), startedAt)
    }

    @Test
    fun anUploadedFileStaysOnlyAsTheCachedDownload(@TempDir cacheDir: File) {
        fun picked() = File(cacheDir, "picked-1.pdf").apply { writeText("obsah") }
        val target = File(cacheDir, "attachments/7-faktura.pdf")
        settleUploadedFile(picked(), target)
        assertEquals("obsah", target.readText())
        settleUploadedFile(target, target)
        assertTrue(target.exists())
        target.delete()

        // The offline mode has stored it encrypted: no readable copy may stay.
        settleUploadedFile(picked(), target = null)
        assertEquals(emptyList<File>(), cacheDir.walk().filter { it.isFile }.toList())
    }
}
