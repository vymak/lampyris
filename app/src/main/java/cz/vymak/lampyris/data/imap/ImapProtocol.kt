package cz.vymak.lampyris.data.imap

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.nio.charset.Charset
import java.util.Base64

/** A value in an IMAP response: text (atom, quoted string or literal), NIL, or a parenthesised list. */
internal sealed interface ImapValue {
    class Text(val bytes: ByteArray) : ImapValue {
        override fun toString() = String(bytes, Charsets.UTF_8)
    }

    data object Nil : ImapValue

    class Items(val items: List<ImapValue>) : ImapValue
}

internal fun ImapValue?.text(): String? = (this as? ImapValue.Text)?.toString()

internal fun ImapValue?.items(): List<ImapValue> = (this as? ImapValue.Items)?.items.orEmpty()

internal class ImapProtocolException(message: String) : Exception(message)

/**
 * One response of the server with its literals read. [text] is the line in ISO-8859-1 (bytes kept), each literal
 * replaced by one [LITERAL] character.
 */
internal class ImapLine(val text: String, private val literals: List<ByteArray>) {

    /** Every value from [start] on: "FETCH (UID 5 FLAGS (\Seen))" gives a text and a list. */
    fun values(start: Int = 0): List<ImapValue> = Parser(start).all()

    private inner class Parser(private var at: Int) {
        private var literal = text.substring(0, at).count { it == LITERAL }

        fun all(): List<ImapValue> = list(end = null, depth = 0)

        private fun list(end: Char?, depth: Int): List<ImapValue> {
            if (depth > MAX_DEPTH) throw ImapProtocolException("nested too deep")
            val out = mutableListOf<ImapValue>()
            while (at < text.length) {
                when (val c = text[at]) {
                    ' ' -> at++
                    ')' -> {
                        at++
                        if (end == ')') return out
                    }
                    '(' -> {
                        at++
                        out += ImapValue.Items(list(end = ')', depth = depth + 1))
                    }
                    '"' -> out += quoted()
                    LITERAL -> {
                        at++
                        out += ImapValue.Text(literals.getOrNull(literal++) ?: throw ImapProtocolException("literal"))
                    }
                    else -> out += atom(c)
                }
            }
            if (end != null) throw ImapProtocolException("unclosed list")
            return out
        }

        private fun quoted(): ImapValue {
            val out = StringBuilder()
            at++
            while (at < text.length && text[at] != '"') {
                if (text[at] == '\\' && at + 1 < text.length) at++
                out.append(text[at++])
            }
            at++
            return ImapValue.Text(out.toString().toByteArray(Charsets.ISO_8859_1))
        }

        /** Brackets belong to the atom with everything inside: BODY[HEADER.FIELDS (DATE)]. */
        private fun atom(first: Char): ImapValue {
            val start = at
            var brackets = if (first == '[') 1 else 0
            at++
            while (at < text.length) {
                val c = text[at]
                if (c == '[') brackets++
                if (c == ']') brackets--
                if (brackets <= 0 && (c == ' ' || c == '(' || c == ')')) break
                at++
            }
            val atom = text.substring(start, at)
            return if (atom.equals("NIL", ignoreCase = true)) {
                ImapValue.Nil
            } else {
                ImapValue.Text(atom.toByteArray(Charsets.ISO_8859_1))
            }
        }
    }

    companion object {
        const val LITERAL = '\u0000'
        private const val MAX_DEPTH = 60
        private const val MAX_LINE = 1024 * 1024
        private val LITERAL_SIZE = Regex("\\{(\\d{1,10})\\+?\\}$")

        /** Reads one response; a literal larger than [maxLiteral] is refused. */
        fun read(input: InputStream, maxLiteral: Int): ImapLine {
            val out = StringBuilder()
            val literals = mutableListOf<ByteArray>()
            while (true) {
                val part = readLine(input)
                val size = LITERAL_SIZE.find(part) ?: return ImapLine(out.append(part).toString(), literals)
                val length = size.groupValues[1].toLong()
                if (length > maxLiteral) throw ImapProtocolException("literal of $length bytes")
                literals += readExactly(input, length.toInt())
                out.append(part, 0, size.range.first).append(LITERAL)
            }
        }

        private fun readLine(input: InputStream): String {
            val line = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b < 0) throw EOFException("connection closed")
                if (b == '\n'.code) break
                // A stray NUL would look like a literal.
                if (b != 0) line.write(b)
                if (line.size() > MAX_LINE) throw ImapProtocolException("line too long")
            }
            return line.toString("ISO-8859-1").removeSuffix("\r")
        }

        private fun readExactly(input: InputStream, size: Int): ByteArray {
            val out = ByteArray(size)
            var at = 0
            while (at < size) {
                val read = input.read(out, at, size - at)
                if (read < 0) throw EOFException("connection closed")
                at += read
            }
            return out
        }
    }
}

/** A leaf of a BODYSTRUCTURE. */
internal class MailPart(
    /** Part number for BODY[…], e.g. "2" or "1.2". */
    val number: String,
    /** "text/html", lowercase. */
    val type: String,
    val charset: String?,
    /** base64, quoted-printable, 7bit…, lowercase. */
    val encoding: String,
    /** Encoded size in bytes. */
    val size: Long,
    val isAttachment: Boolean,
    val fileName: String?,
    /** Inside a message attached to this one (a forwarded e-mail). */
    val nested: Boolean,
)

internal object BodyStructure {

    fun parts(value: ImapValue?): List<MailPart> {
        val out = mutableListOf<MailPart>()
        if (value is ImapValue.Items) walk(value.items, "", nested = false, out)
        return out
    }

    private fun walk(node: List<ImapValue>, number: String, nested: Boolean, out: MutableList<MailPart>) {
        if (node.firstOrNull() is ImapValue.Items) {
            node.takeWhile { it is ImapValue.Items }.forEachIndexed { i, child ->
                walk(child.items(), if (number.isEmpty()) "${i + 1}" else "$number.${i + 1}", nested, out)
            }
            return
        }
        val type = "${node.getOrNull(0).text()}/${node.getOrNull(1).text()}".lowercase()
        // A message that is not multipart has no part number; its text is part 1.
        val own = number.ifEmpty { "1" }
        if (type == "message/rfc822") {
            // Its parts are numbered below this one; a single-part message inside is "<number>.1".
            val inner = node.getOrNull(8).items()
            val multipart = inner.firstOrNull() is ImapValue.Items
            if (inner.isNotEmpty()) walk(inner, if (multipart) own else "$own.1", nested = true, out)
            return
        }
        val parameters = parameters(node.getOrNull(2))
        val disposition = node.getOrNull(if (type.startsWith("text/")) 9 else 8).items()
        val dispositionParameters = parameters(disposition.getOrNull(1))
        out += MailPart(
            number = own,
            type = type,
            charset = parameters["charset"],
            encoding = node.getOrNull(5).text().orEmpty().lowercase(),
            size = node.getOrNull(6).text()?.toLongOrNull() ?: 0,
            isAttachment = disposition.firstOrNull().text().equals("attachment", ignoreCase = true),
            fileName = MimeText.parameter(dispositionParameters, "filename") ?: MimeText.parameter(parameters, "name"),
            nested = nested,
        )
    }

    private fun parameters(value: ImapValue?): Map<String, String> = value.items().chunked(2)
        .mapNotNull { pair -> pair[0].text()?.lowercase()?.let { it to pair.getOrNull(1).text().orEmpty() } }
        .toMap()
}

/** Encodings of MIME headers and bodies. */
internal object MimeText {

    private val ENCODED_WORD = Regex("=\\?([^?*]+)(?:\\*[^?]*)?\\?([bBqQ])\\?([^?]*)\\?=")
    private val BETWEEN_WORDS = Regex("(=\\?[^?]+\\?[bBqQ]\\?[^?]*\\?=)\\s+(?==\\?[^?]+\\?[bBqQ]\\?)")

    private fun charset(name: String?): Charset =
        name?.let { runCatching { Charset.forName(it.trim()) }.getOrNull() } ?: Charsets.UTF_8

    /** A header with RFC 2047 encoded words decoded ("=?utf-8?Q?V=C3=BDpis?="). */
    fun header(raw: String): String {
        // White space between two encoded words is not part of the text. Neighbouring words of one charset are joined
        // before decoding, because some mailers cut a multi-byte character between them.
        val words = ENCODED_WORD.findAll(raw.replace(BETWEEN_WORDS, "$1")).toList()
        if (words.isEmpty()) return raw
        val text = raw.replace(BETWEEN_WORDS, "$1")
        val out = StringBuilder()
        var at = 0
        var pending = ByteArray(0)
        var pendingCharset: String? = null
        fun flush() {
            if (pending.isNotEmpty()) out.append(String(pending, charset(pendingCharset)))
            pending = ByteArray(0)
        }
        for (word in words) {
            val (name, encoding, body) = word.destructured
            if (word.range.first > at || !name.equals(pendingCharset, ignoreCase = true)) flush()
            out.append(text, at, word.range.first)
            pendingCharset = name
            pending += if (encoding.equals("B", ignoreCase = true)) {
                lenientBase64(body)
            } else {
                quotedPrintable(body.replace('_', ' ').toByteArray(Charsets.UTF_8))
            }
            at = word.range.last + 1
        }
        flush()
        return out.append(text, at, text.length).toString()
    }

    /** A parameter such as "filename", also in its RFC 2231 forms (filename*, filename*0*, filename*1). */
    fun parameter(parameters: Map<String, String>, name: String): String? {
        parameters[name]?.takeIf { it.isNotBlank() }?.let { return header(it) }
        val segments = (parameters["$name*"]?.let { listOf(it to true) }
            ?: generateSequence(0) { it + 1 }
                .map { i -> parameters["$name*$i*"]?.let { it to true } ?: parameters["$name*$i"]?.let { it to false } }
                .takeWhile { it != null }.filterNotNull().toList())
        if (segments.isEmpty()) return null
        // The first extended segment starts with charset'language'.
        val extended = segments.first().second && segments.first().first.count { it == '\'' } >= 2
        val charset = charset(if (extended) segments.first().first.substringBefore('\'') else null)
        val bytes = ByteArrayOutputStream()
        segments.forEachIndexed { i, (value, encoded) ->
            val text = if (i == 0 && extended) value.substringAfter('\'').substringAfter('\'') else value
            bytes.write(if (encoded) percentDecoded(text) else text.toByteArray(charset))
        }
        return String(bytes.toByteArray(), charset).takeIf { it.isNotBlank() }
    }

    private fun percentDecoded(text: String): ByteArray = escaped(text.toByteArray(Charsets.UTF_8), '%')

    fun decode(bytes: ByteArray, encoding: String): ByteArray = when (encoding) {
        "base64" -> base64(bytes)
        "quoted-printable" -> quotedPrintable(bytes)
        else -> bytes
    }

    fun text(bytes: ByteArray, charset: String?): String = String(bytes, charset(charset))

    /** For headers: what cannot be decoded is left out. One broken subject must not stop the scan of a mailbox. */
    private fun lenientBase64(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        for (part in text.split('=')) {
            val clean = part.filter { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '+' || it == '/' }
            out.write(Base64.getDecoder().decode(if (clean.length % 4 == 1) clean.dropLast(1) else clean))
        }
        return out.toByteArray()
    }

    /** For files: damaged data is refused, a statement must never be read in part. */
    private fun base64(bytes: ByteArray): ByteArray = try {
        Base64.getMimeDecoder().decode(bytes)
    } catch (e: IllegalArgumentException) {
        throw ImapProtocolException("invalid base64")
    }

    private fun quotedPrintable(bytes: ByteArray): ByteArray {
        val text = String(bytes, Charsets.ISO_8859_1).replace(Regex("=[ \\t]*\\r?\\n"), "")
        return escaped(text.toByteArray(Charsets.ISO_8859_1), '=')
    }

    /** [mark] followed by two hexadecimal digits is a byte; anything else stays. */
    private fun escaped(bytes: ByteArray, mark: Char): ByteArray {
        val out = ByteArrayOutputStream(bytes.size)
        var i = 0
        while (i < bytes.size) {
            val value = if (bytes[i].toInt() == mark.code && i + 2 < bytes.size) {
                val high = Character.digit(bytes[i + 1].toInt(), 16)
                val low = Character.digit(bytes[i + 2].toInt(), 16)
                if (high >= 0 && low >= 0) high * 16 + low else -1
            } else {
                -1
            }
            if (value >= 0) {
                out.write(value)
                i += 3
            } else {
                out.write(bytes[i].toInt())
                i++
            }
        }
        return out.toByteArray()
    }
}

/** Folder names travel in IMAP's modified UTF-7 (RFC 3501 5.1.3): "Importováno" = "Importov&AOE-no". */
internal object FolderNames {

    fun encode(name: String): String {
        val out = StringBuilder()
        val shifted = StringBuilder()
        fun flush() {
            if (shifted.isEmpty()) return
            val encoded = Base64.getEncoder().withoutPadding()
                .encodeToString(shifted.toString().toByteArray(Charsets.UTF_16BE))
            out.append('&').append(encoded.replace('/', ',')).append('-')
            shifted.setLength(0)
        }
        for (c in name) {
            if (c in ' '..'~') {
                flush()
                if (c == '&') out.append("&-") else out.append(c)
            } else {
                shifted.append(c)
            }
        }
        flush()
        return out.toString()
    }

    fun decode(raw: String): String = Regex("&([^-]*)-").replace(raw) { match ->
        val body = match.groupValues[1]
        if (body.isEmpty()) {
            "&"
        } else {
            runCatching { String(Base64.getDecoder().decode(body.replace(',', '/')), Charsets.UTF_16BE) }
                .getOrDefault(match.value)
        }
    }
}
