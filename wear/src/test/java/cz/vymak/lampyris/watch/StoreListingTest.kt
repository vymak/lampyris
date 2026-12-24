package cz.vymak.lampyris.watch

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Google Play rejects a watch app whose store description does not mention its tiles or complications (Wear OS quality
 * guideline WO-G2). 0.20.0 was rejected for it on 2026-12-24, after the line about tiles was lost in a rewrite.
 */
class StoreListingTest {

    private val manifest = File("src/main/AndroidManifest.xml").readText()

    /** Section heading, tile and complication as each language's description names them. */
    private val listings = mapOf(
        "en-US" to Words("WEAR OS", "tiles", "complications"),
        "cs-CZ" to Words("WEAR OS", "dlaždice", "komplikace"),
    )

    private class Words(val heading: String, val tile: String, val complication: String)

    @Test
    fun `the description mentions the tiles and complications of the watch app`() {
        for ((language, words) in listings) {
            // Only the watch section counts: the phone has a Quick Settings tile, which is a different thing.
            val section = description(language).split("\n\n").single { words.heading in it.lineSequence().first() }.lowercase()
            if ("BIND_TILE_PROVIDER" in manifest) assertTrue(words.tile in section, "$language does not mention tiles")
            if ("BIND_COMPLICATION_PROVIDER" in manifest) {
                assertTrue(words.complication in section, "$language does not mention complications")
            }
        }
    }

    @Test
    fun `the texts fit the limits of Google Play`() {
        for (language in listings.keys) {
            assertTrue(description(language).length <= 4000, "$language: ${description(language).length} characters")
            val short = File("$LISTING/$language/short_description.txt").readText().trim()
            assertTrue(short.length <= 80, "$language: ${short.length} characters")
        }
    }

    private fun description(language: String): String = File("$LISTING/$language/full_description.txt").readText().trim()

    private companion object {
        const val LISTING = "../playstore/metadata/android"
    }
}
