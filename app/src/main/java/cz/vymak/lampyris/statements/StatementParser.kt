package cz.vymak.lampyris.statements

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale

/** Reads a statement file: detects the encoding (UTF-8 or Windows-1250) and the format, and parses it. */
internal object StatementParser {

    class Result(val statement: ParsedStatement, val encoding: String)

    const val UTF_8_NAME = "UTF-8"
    const val WINDOWS_1250_NAME = "Windows-1250"
    private const val BOM = "\uFEFF"
    private val XML_ENCODING =
        Regex("^\\s*<\\?xml[^>]*encoding\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)

    /**
     * The text of [bytes] and the encoding's name: UTF-8 when they decode as valid UTF-8, otherwise Windows-1250 (the
     * other encoding Czech banks export). An XML declaration naming windows-1250 wins.
     */
    fun decode(bytes: ByteArray): Pair<String, String> {
        val head = String(bytes, 0, minOf(bytes.size, 200), Charsets.ISO_8859_1)
        val declared = XML_ENCODING.find(head)?.groupValues?.get(1)?.lowercase(Locale.ROOT)
        if (declared != "windows-1250" && declared != "cp1250") {
            utf8OrNull(bytes)?.let { return it.removePrefix(BOM) to UTF_8_NAME }
        }
        return String(bytes, Charset.forName(WINDOWS_1250_NAME)) to WINDOWS_1250_NAME
    }

    /** Null when [bytes] are not valid UTF-8. */
    fun utf8OrNull(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }

    /** Throws [StatementException] when the format is unknown, differs from what is expected or holds no rows. */
    fun parse(text: String): ParsedStatement {
        val clean = text.removePrefix(BOM)
        if (clean.trimStart().startsWith('<')) {
            if (!Camt053.matches(clean)) throw StatementException(StatementException.Code.UNKNOWN_FORMAT)
            return Camt053.parse(clean)
        }
        if (Gpc.matches(clean)) return Gpc.parse(clean)
        val lines = CsvStatements.lines(clean)
        return when (CsvStatements.detect(lines)) {
            StatementFormat.KB_CSV -> CsvStatements.parseKb(lines)
            StatementFormat.CSOB_CSV -> CsvStatements.parseCsob(lines)
            else -> throw StatementException(StatementException.Code.UNKNOWN_FORMAT)
        }
    }

    fun parse(bytes: ByteArray): Result {
        val (text, encoding) = decode(bytes)
        return Result(parse(text), encoding)
    }
}
