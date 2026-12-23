package cz.vymak.lampyris.i18n

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Somebody whose data is only in the phone has no server: no text may tell them what "the server" or "Firefly III" does.
 * A text either is true in every mode, or it is in [KNOWN] with the reason why nobody reads it offline. A text that must
 * differ has a `local_` one beside it and the screen chooses by `LocalOfflineData`.
 */
class OfflineTextsTest {

    private val languages = listOf(StringResources.load("en"), StringResources.load("cs"))

    private fun StringResources.all(): Map<String, String> = strings + plurals.mapValues { (_, items) -> items.values.joinToString("\n") }

    private fun speaksOfServer(text: String): Boolean = SERVER.containsMatchIn(OTHER_SERVICES.replace(text, ""))

    @Test
    fun `only known texts speak of a server`() {
        for (texts in languages) {
            val found = texts.all().filterValues(::speaksOfServer).keys.filterNot { name -> SERVER_SCREENS.any(name::startsWith) }
            assertEquals(emptyList<String>(), found - KNOWN, "${texts.lang}: make it true without a server, or say in KNOWN why it is not shown")
        }
    }

    @Test
    fun `the list of known texts is not longer than it has to be`() {
        val found = languages.flatMapTo(HashSet()) { texts -> texts.all().filterValues(::speaksOfServer).keys }
        assertEquals(emptySet<String>(), KNOWN - found)
    }

    @Test
    fun `no text of the rules speaks of a server`() {
        for (texts in languages) {
            val rules = texts.all().filterKeys { it.startsWith("rules_") }
            assertTrue(rules.size > 100)
            assertEquals(emptySet<String>(), rules.filterValues(::speaksOfServer).keys, texts.lang)
        }
    }

    @Test
    fun `the way without a server speaks of no server and says that the data has to be backed up`() {
        val (english, czech) = languages.map { it.strings.getValue("onboarding_ways_phone") }
        for (word in listOf("encrypted", "offline", "back it up")) assertTrue(word in english, word)
        for (word in listOf("zašifrovaná", "bez internetu", "zálohujte")) assertTrue(word in czech, word)
        for (text in languages.flatMap { texts -> listOf("local_start", "onboarding_ways_phone_who", "onboarding_ways_phone").map(texts.strings::getValue) }) {
            assertFalse(speaksOfServer(text), text)
        }
        for (card in languages.map { it.strings.getValue("local_start_supporting") }) {
            assertFalse(speaksOfServer(card), card)
            assertTrue(card.length <= 70, "short: $card")
        }
    }

    @Test
    fun `the backup dialog says what is in the file and what is not`() {
        val (english, czech) = languages.map { it.strings.getValue("local_backup_password_text") }
        val expected = listOf("attachments", "templates", "low balance limits", "default account", "planned income", "statistics", "notifications", "AI key", "mailbox")
        for (word in expected) assertTrue(word in english, word)
        val translated = listOf("přílohami", "šablony", "hranice nízkého zůstatku", "výchozí účet", "plánovaný příjem", "statistikách", "oznámení", "klíč k AI", "schránka")
        for (word in translated) assertTrue(word in czech, word)
    }

    private companion object {
        val SERVER = Regex("server|firefly|\\bAPI\\b|\\bcron|web interface|webov\\w+ rozhran|\\btoken", RegexOption.IGNORE_CASE)

        /** Servers and keys that have nothing to do with where the accounting is. */
        val OTHER_SERVICES = Regex(
            "(Google )?Gemini API|API (key|klíč)\\w*|klíč\\w* API|(mail|IMAP) server\\w*|poštovní\\w* server\\w*|server\\w* (e-mailu|IMAP)",
            RegexOption.IGNORE_CASE,
        )

        /** The form that connects to a server, and Android's permission for one in the local network. */
        val SERVER_SCREENS = listOf("onboarding_", "perm_")

        val KNOWN: Set<String> = setOf(
            // True in every mode: the app with a server and without one.
            "about_subtitle", "about_description", "about_unofficial_text", "about_firefly_link", "about_open_firefly_web",
            "about_privacy_server_text", "about_privacy_token_text", "about_privacy_notifications_text",
            "about_privacy_widget_text", "about_privacy_watch_text", "about_privacy_mail_text",
            "local_delete_supporting", "local_error_not_available", "plus_ai_why_text",
            // The mail server or Google's.
            "imap_preset_custom", "imap_remove_text", "imap_error_tls", "ai_text_consent_text",
            // Only in the demo.
            "imap_demo",
            // Failures only a server can cause (FireflyException.Network, Server and the like), or not set up at all.
            "common_error_title_network", "common_error_title_unauthorized", "common_error_title_server",
            "common_error_title_not_firefly_api", "common_error_network", "common_error_network_unknown_host",
            "common_error_network_timeout", "common_error_network_refused", "common_error_network_ssl",
            "common_error_unauthorized", "common_error_forbidden", "common_error_server", "common_error_server_unreadable",
            "common_error_not_firefly_api", "common_error_not_firefly_api_no_code", "common_error_not_configured",
            "common_warning_cleartext", "editor_save_outcome_unknown", "receipts_save_unknown",
            // Thrown only by the repositories of the server.
            "data_tx_splits_not_saved", "data_subscription_end_date_not_removable", "data_subscription_extension_date_not_removable",
            "data_recurrence_web_only", "data_tag_not_addressable", "data_attachment_rejected", "data_attachment_server_too_large",
            // The connection in Settings and its header in More.
            "settings_server_url", "settings_server_version", "settings_server_version_value", "settings_server_info_error",
            "settings_manage_token", "settings_manage_token_open", "settings_manage_token_supporting", "settings_sign_out_text",
            "settings_own_data_supporting", "settings_headers_supporting", "more_header_server_version",
            // Another text is chosen by the mode, or the hint is left out.
            "notif_check_info", "budgets_editor_auto_cron_note", "export_hint", "search_no_results_text",
            "subs_editor_delete_text", "subs_editor_date_locked", "subs_editor_dates_permanent",
            "recur_error_currency_mismatch", "recur_notes_flatten_hint", "editor_error_liability_currency",
            // What the app cannot create itself: several repetitions or splits, a foreign amount, other frequencies.
            "recur_web_only_title", "recur_web_only", "recur_foreign_kept", "demo_recurrence_complex", "subs_editor_unsupported_frequency",
            // The offline ledger always has an account for corrections.
            "reconcile_correct_deposit", "reconcile_correct_withdrawal",
        )
    }
}
