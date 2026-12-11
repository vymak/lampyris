package cz.vymak.lampyris.ui.chat

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import cz.vymak.lampyris.ui.format.NBSP

/**
 * The light Markdown the chat model is asked to write, as styled text: `**bold**` / `__bold__`, `*italic*`, `` `code` ``
 * (backticks dropped), "- " / "* " / "+ " bullets (shown as "•"), numbered lists kept as they are, and "#" headings
 * (shown as a bold line). Anything else stays plain text; unmatched markers are kept literally.
 *
 * Amounts stay on one line: the spaces between digit groups ("149 391,20") and before a currency or percent sign
 * ("391,20 Kč", "12 EUR", "45 %") become no-break spaces, as in the rest of the app.
 */
internal fun chatMarkdown(text: String): AnnotatedString = buildAnnotatedString {
    val lines = keepAmountsTogether(text.replace("\r\n", "\n")).split('\n')
    lines.forEachIndexed { index, rawLine ->
        if (index > 0) append('\n')
        val heading = HEADING.matchEntire(rawLine)
        val bullet = BULLET.matchEntire(rawLine)
        when {
            heading != null -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { appendInline(heading.groupValues[1]) }
            bullet != null -> {
                append(bullet.groupValues[1])
                append("•  ")
                appendInline(bullet.groupValues[2])
            }
            else -> appendInline(rawLine)
        }
    }
}

private val HEADING = Regex("^\\s{0,3}#{1,6}\\s+(.*?)\\s*#*\\s*$")
private val BULLET = Regex("^(\\s*)[-*+]\\s+(.*)$")

/** A space between a digit and a group of exactly three digits ("149 391"). */
private val GROUP_SPACE = Regex("(?<=\\d) (?=\\d{3}(?!\\d))")

/** A space between a digit and a currency symbol, a three-letter currency code or a percent sign. */
private val UNIT_SPACE = Regex("(?<=\\d) (?=(?:Kč|€|\\$|£|%|[A-Z]{3}(?![\\p{L}\\d])))")

private fun keepAmountsTogether(text: String): String =
    text.replace(GROUP_SPACE, NBSP.toString()).replace(UNIT_SPACE, NBSP.toString())

private fun AnnotatedString.Builder.appendInline(line: String) {
    var i = 0
    while (i < line.length) {
        val bold = line.startsWith("**", i) || line.startsWith("__", i)
        if (bold) {
            val marker = line.substring(i, i + 2)
            val end = line.indexOf(marker, i + 2)
            if (end > i + 2) {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { appendInline(line.substring(i + 2, end)) }
                i = end + 2
                continue
            }
        }
        val c = line[i]
        if (c == '`') {
            val end = line.indexOf('`', i + 1)
            if (end > i + 1) {
                append(line, i + 1, end)
                i = end + 1
                continue
            }
        }
        // A single * opens italics only before a non-space and when a closing * follows (not "2 * 3").
        if (c == '*' && i + 1 < line.length && !line[i + 1].isWhitespace() && line[i + 1] != '*') {
            val end = line.indexOf('*', i + 1)
            if (end > i + 1 && !line[end - 1].isWhitespace()) {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(line, i + 1, end) }
                i = end + 1
                continue
            }
        }
        append(c)
        i++
    }
}
