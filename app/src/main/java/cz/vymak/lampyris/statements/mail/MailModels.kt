package cz.vymak.lampyris.statements.mail

import cz.vymak.lampyris.statements.fold
import java.time.OffsetDateTime
import java.util.Locale

/** Who reads card payments from the text of the e-mails: nobody, the parser for ČSOB, or the AI (any other bank). */
enum class CardPayments { OFF, CSOB, AI }

/** Picks the statement e-mails of one bank. */
data class MailRule(
    val id: String,
    /** Sender pattern: "*@csob.cz", "vypisy@csob.cz" or a domain "csob.cz". */
    val from: String,
    /** Optional text the subject must contain. */
    val subject: String = "",
    val folder: String = INBOX,
    /** Attachment types (lowercase extensions). ZIP archives are always unpacked. */
    val extensions: List<String> = DEFAULT_EXTENSIONS,
    val cardPayments: CardPayments = CardPayments.OFF,
    /** A password for ZIP attachments is stored (encrypted) for this rule. */
    val hasZipPassword: Boolean = false,
) {
    companion object {
        const val INBOX = "INBOX"
        val OFFERED_EXTENSIONS = listOf("gpc", "xml", "csv", "txt")
        val DEFAULT_EXTENSIONS = listOf("gpc", "xml", "csv")
        const val MAX_RULES = 20
    }
}

class MailAttachment(val name: String, val content: ByteArray?, val tooLarge: Boolean = false)

/** The message's own text, already decoded. */
class MailBody(val html: Boolean, val text: String)

class MailMessage(
    val folder: String,
    val uid: Long,
    val uidValidity: String,
    /** Message-ID, or the folder and UID of a message without one. */
    val trackingId: String,
    val from: String?,
    val subject: String,
    val date: OffsetDateTime?,
    val ruleId: String,
    val attachments: List<MailAttachment>,
    /** Whether the rule reads card payments from the text; [body] is null when there is none or it is too long. */
    val wantsBody: Boolean = false,
    val body: MailBody? = null,
)

/**
 * Which e-mails a rule picks. The sender is a glob on the whole address (* = any text, ? = one character), or without
 * "@" a domain with its subdomains. The subject test ignores case and diacritics.
 */
internal object MailRules {

    private fun glob(pattern: String): Regex {
        val body = pattern.map { c ->
            when (c) {
                '*' -> ".*"
                '?' -> "."
                else -> Regex.escape(c.toString())
            }
        }
        return Regex(body.joinToString(""), RegexOption.DOT_MATCHES_ALL)
    }

    fun senderMatches(pattern: String?, address: String?): Boolean {
        val wanted = pattern.orEmpty().trim().lowercase(Locale.ROOT)
        val sender = address.orEmpty().trim().lowercase(Locale.ROOT)
        if (wanted.isEmpty() || sender.isEmpty()) return false
        if ('@' in wanted) return glob(wanted).matches(sender)
        val domain = wanted.removePrefix("*").removePrefix(".")
        return domain.isNotEmpty() && (glob("*@$domain").matches(sender) || glob("*@*.$domain").matches(sender))
    }

    fun subjectMatches(contains: String, subject: String?): Boolean = fold(subject.orEmpty()).contains(fold(contains))

    /**
     * The rules that pick an e-mail, in their order. All of them: only its content says which one can use it (two rules for
     * one bank, statements and card payments).
     */
    fun matching(rules: List<MailRule>, from: String?, subject: String?): List<MailRule> =
        rules.filter { senderMatches(it.from, from) && subjectMatches(it.subject, subject) }

    /** "Výpis.GPC" → "gpc"; "" when the name has no extension. */
    fun extensionOf(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
        val dot = base.lastIndexOf('.')
        return if (dot > 0) base.substring(dot + 1).lowercase(Locale.ROOT) else ""
    }

    /** Whether an attachment is downloaded for a rule with [extensions]: one of them, or a ZIP to unpack. */
    fun wantsAttachment(name: String, extensions: List<String>): Boolean =
        extensionOf(name).let { it == "zip" || (it.isNotEmpty() && it in extensions) }
}
