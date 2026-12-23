package cz.vymak.lampyris.data.imap

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import cz.vymak.lampyris.data.settings.TokenCipher
import cz.vymak.lampyris.statements.mail.CardPayments
import cz.vymak.lampyris.statements.mail.MailRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.util.Locale

/** Mail providers with known settings. Outlook and Microsoft 365 need OAuth, which the app does not offer. */
enum class MailProvider(val host: String, val supported: Boolean = true) {
    GMAIL("imap.gmail.com"),
    SEZNAM("imap.seznam.cz"),
    ICLOUD("imap.mail.me.com"),
    OUTLOOK("outlook.office365.com", supported = false),
    CUSTOM(""),
}

/** The mailbox the statements are read from (without its password). */
data class MailboxSettings(
    val provider: MailProvider,
    val host: String,
    val port: Int = PORT_TLS,
    val startTls: Boolean = false,
    val user: String,
    /** Also mark processed messages as read. */
    val markSeen: Boolean = false,
    /** Also move processed messages into this folder; null = leave them where they are. */
    val moveTo: String? = null,
    /** Look at messages of the last N days. */
    val sinceDays: Int = DEFAULT_SINCE_DAYS,
) {
    /** The same mailbox on the server, whatever the options, the letter case and spaces around the texts. */
    fun isSameAs(other: MailboxSettings?): Boolean =
        other != null && port == other.port &&
            host.trim().equals(other.host.trim(), ignoreCase = true) &&
            user.trim().equals(other.user.trim(), ignoreCase = true)

    companion object {
        const val PORT_TLS = 993
        const val PORT_STARTTLS = 143
        const val DEFAULT_SINCE_DAYS = 90
        const val MAX_SINCE_DAYS = 3650
    }
}

data class MailImportSetup(
    val mailbox: MailboxSettings? = null,
    val rules: List<MailRule> = emptyList(),
    /** Whether the server keeps custom keywords (null = not known yet). */
    val keywords: Boolean? = null,
    /** Folders seen at the last connection test (for the rule editor). */
    val folders: List<String> = emptyList(),
) {
    val isReady: Boolean get() = mailbox != null && rules.isNotEmpty()
}

/** The decrypted passwords; [zip] by rule id. Deliberately no data class, so they never end up in a log. */
class MailSecrets(val password: String, val zip: Map<String, String>)

/**
 * The mailbox of the e-mail statements, its rules and passwords, on this device only. Writes and [secrets] throw
 * [ImapException] with [ImapError.STORAGE] when the storage or the Keystore fails.
 */
interface MailImportStore {
    val setup: Flow<MailImportSetup>

    /** Null when nothing is stored or it cannot be decrypted (the Keystore key was lost). */
    suspend fun secrets(): MailSecrets?

    /**
     * [password] null keeps the stored one, but only for the same server and user: it is never sent to another one.
     * Another server or user also forgets what was learnt about the old one.
     */
    suspend fun saveMailbox(mailbox: MailboxSettings, password: String?)

    /** [zipPassword]: null keeps the rule's stored one, "" removes it. */
    suspend fun saveRule(rule: MailRule, zipPassword: String?)

    suspend fun removeRule(id: String)

    /** Remembers what a connection test or a sync learnt about the server. */
    suspend fun setServerInfo(keywords: Boolean, folders: List<String>? = null)

    /** Messages processed here, for a server that keeps no keywords. */
    suspend fun processedIds(): Set<String>

    suspend fun rememberProcessed(ids: Collection<String>)

    /** The mailbox stays, but nothing in it counts as processed here. Marks on the mail server stay too. */
    suspend fun forgetProcessed()

    /** Forgets everything, including the encryption key. */
    suspend fun clear()
}

@Serializable
internal data class StoredMailImport(
    val provider: String? = null,
    val host: String? = null,
    val port: Int = MailboxSettings.PORT_TLS,
    val startTls: Boolean = false,
    val user: String? = null,
    val markSeen: Boolean = false,
    val moveTo: String? = null,
    val sinceDays: Int = MailboxSettings.DEFAULT_SINCE_DAYS,
    val keywords: Boolean? = null,
    val folders: List<String> = emptyList(),
    val rules: List<Rule> = emptyList(),
    /** Encrypted [Secrets]. */
    val secret: String? = null,
    val processed: List<String> = emptyList(),
) {
    @Serializable
    data class Rule(
        val id: String,
        val from: String,
        val subject: String = "",
        val folder: String = MailRule.INBOX,
        val extensions: List<String> = emptyList(),
        val cardPayments: String = CardPayments.OFF.name,
        val hasZipPassword: Boolean = false,
    )

    @Serializable
    class Secrets(val password: String = "", val zip: Map<String, String> = emptyMap())

    fun toSetup(): MailImportSetup = MailImportSetup(
        mailbox = if (host == null || user == null) {
            null
        } else {
            MailboxSettings(
                provider = MailProvider.entries.firstOrNull { it.name == provider } ?: MailProvider.CUSTOM,
                host = host,
                port = port,
                startTls = startTls,
                user = user,
                markSeen = markSeen,
                moveTo = moveTo,
                sinceDays = sinceDays,
            )
        },
        rules = rules.map { rule ->
            MailRule(
                id = rule.id,
                from = rule.from,
                subject = rule.subject,
                folder = rule.folder,
                extensions = rule.extensions,
                cardPayments = CardPayments.entries.firstOrNull { it.name == rule.cardPayments } ?: CardPayments.OFF,
                hasZipPassword = rule.hasZipPassword,
            )
        },
        keywords = keywords,
        folders = folders,
    )

    fun with(mailbox: MailboxSettings): StoredMailImport {
        val same = mailbox.isSameAs(toSetup().mailbox)
        return copy(
            provider = mailbox.provider.name,
            host = mailbox.host.trim().lowercase(Locale.ROOT),
            port = mailbox.port,
            startTls = mailbox.startTls,
            user = mailbox.user.trim(),
            markSeen = mailbox.markSeen,
            moveTo = mailbox.moveTo?.trim()?.takeIf { it.isNotEmpty() },
            sinceDays = mailbox.sinceDays,
            keywords = keywords.takeIf { same },
            folders = if (same) folders else emptyList(),
            processed = if (same) processed else emptyList(),
        )
    }

    fun with(rule: MailRule): StoredMailImport {
        val stored = Rule(
            id = rule.id,
            from = rule.from.trim(),
            subject = rule.subject.trim(),
            folder = rule.folder.trim().ifEmpty { MailRule.INBOX },
            extensions = rule.extensions,
            cardPayments = rule.cardPayments.name,
            hasZipPassword = rule.hasZipPassword,
        )
        return copy(rules = if (rules.any { it.id == rule.id }) rules.map { if (it.id == rule.id) stored else it } else rules + stored)
    }
}

private val Context.mailImportDataStore: DataStore<Preferences> by preferencesDataStore(name = "mail_import")

/**
 * [MailImportStore] in its own preferences DataStore. The mail and ZIP passwords are encrypted together with an
 * AES-256/GCM key of the Android Keystore ([TokenCipher], own alias); everything else is plain. The app has no backup
 * (allowBackup=false), so none of it leaves the phone.
 */
class DataStoreMailImportStore(context: Context) : MailImportStore {

    private val dataStore = context.applicationContext.mailImportDataStore
    private val cipher = TokenCipher(keyAlias = KEY_ALIAS)

    private val document: Flow<StoredMailImport> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { decode(it[DOCUMENT]) }

    override val setup: Flow<MailImportSetup> = document.map { it.toSetup() }.distinctUntilChanged()

    override suspend fun secrets(): MailSecrets? = storage {
        decrypt(document.first().secret)?.let { MailSecrets(it.password, it.zip) }
    }

    /** Runs a storage or Keystore operation off the main thread; its failures become one error the screens show. */
    private suspend fun <T> storage(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            throw ImapException(ImapError.STORAGE)
        }
    }

    private fun decrypt(secret: String?): StoredMailImport.Secrets? = secret?.let(cipher::decrypt)
        ?.let { runCatching { JSON.decodeFromString(StoredMailImport.Secrets.serializer(), it) }.getOrNull() }

    private fun encrypt(secrets: StoredMailImport.Secrets): String {
        val text = JSON.encodeToString(StoredMailImport.Secrets.serializer(), secrets)
        return try {
            cipher.encrypt(text)
        } catch (_: Exception) {
            // A key the Keystore can no longer use: everything it protected is in [secrets], so a new one is enough.
            cipher.deleteKey()
            cipher.encrypt(text)
        }
    }

    override suspend fun saveMailbox(mailbox: MailboxSettings, password: String?) = update { stored ->
        val next = stored.with(mailbox)
        if (password == null && mailbox.isSameAs(stored.toSetup().mailbox)) {
            next
        } else {
            val zip = decrypt(stored.secret)?.zip.orEmpty()
            next.copy(secret = encrypt(StoredMailImport.Secrets(password.orEmpty(), zip)))
        }
    }

    override suspend fun saveRule(rule: MailRule, zipPassword: String?) = update { stored ->
        if (zipPassword == null) return@update stored.with(rule)
        val secrets = decrypt(stored.secret)
        val zip = secrets?.zip.orEmpty() - rule.id +
            (if (zipPassword.isEmpty()) emptyMap() else mapOf(rule.id to zipPassword))
        stored.with(rule.copy(hasZipPassword = zipPassword.isNotEmpty()))
            .copy(secret = encrypt(StoredMailImport.Secrets(secrets?.password.orEmpty(), zip)))
    }

    override suspend fun removeRule(id: String) = update { stored ->
        val secrets = decrypt(stored.secret)
        stored.copy(
            rules = stored.rules.filterNot { it.id == id },
            secret = secrets?.let { encrypt(StoredMailImport.Secrets(it.password, it.zip - id)) } ?: stored.secret,
        )
    }

    override suspend fun setServerInfo(keywords: Boolean, folders: List<String>?) = update { stored ->
        stored.copy(keywords = keywords, folders = folders ?: stored.folders)
    }

    override suspend fun processedIds(): Set<String> = storage { document.first().processed.toSet() }

    override suspend fun rememberProcessed(ids: Collection<String>) = update { stored ->
        stored.copy(processed = (stored.processed - ids.toSet() + ids).takeLast(MAX_PROCESSED))
    }

    override suspend fun forgetProcessed() = update { it.copy(processed = emptyList()) }

    override suspend fun clear() = storage {
        dataStore.edit { it.clear() }
        cipher.deleteKey()
    }

    private suspend fun update(transform: (StoredMailImport) -> StoredMailImport) {
        storage {
            dataStore.edit { prefs ->
                prefs[DOCUMENT] = JSON.encodeToString(StoredMailImport.serializer(), transform(decode(prefs[DOCUMENT])))
            }
        }
    }

    private fun decode(text: String?): StoredMailImport =
        text?.let { runCatching { JSON.decodeFromString(StoredMailImport.serializer(), it) }.getOrNull() }
            ?: StoredMailImport()

    private companion object {
        const val KEY_ALIAS = "lampyris_mail"
        const val MAX_PROCESSED = 2000
        val DOCUMENT = stringPreferencesKey("mail_import")
        val JSON = Json { ignoreUnknownKeys = true }
    }
}
