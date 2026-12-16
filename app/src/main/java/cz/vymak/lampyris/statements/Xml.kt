package cz.vymak.lampyris.statements

internal class XmlElement(val name: String, val attributes: Map<String, String>) {
    val children = mutableListOf<XmlElement>()
    private val content = StringBuilder()

    /** The element's own text (child elements' text not included), entities decoded, not trimmed. */
    val text: String get() = content.toString()

    fun append(text: String) {
        content.append(text)
    }

    fun child(name: String): XmlElement? = children.firstOrNull { it.name == name }

    fun childrenNamed(name: String): List<XmlElement> = children.filter { it.name == name }

    /** The element at the child path (e.g. "Acct/Id/IBAN"), or null. */
    fun at(path: String): XmlElement? {
        var current: XmlElement? = this
        for (name in path.split('/')) current = current?.child(name)
        return current
    }

    /** The trimmed text at the path, or null when missing or blank. */
    fun textAt(path: String): String? = at(path)?.text.orNullIfBlank()
}

internal class XmlException(message: String) : Exception(message)

/**
 * A minimal XML reader for bank statements (camt.053): elements, attributes and text, namespace prefixes dropped. DTD
 * entities are never expanded (only the five XML entities and character references), so an untrusted file from an
 * e-mail can neither read other files nor blow up the memory. The same code runs on Android and in JVM tests.
 */
internal object Xml {

    private const val MAX_DEPTH = 100
    private val ENTITIES = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'")
    private val ENTITY = Regex("&(#x[0-9a-fA-F]+|#\\d+|[a-zA-Z]+);")
    private val TAG_NAME = Regex("^\\s*([^\\s/>]+)")
    private val ATTRIBUTE = Regex("([^\\s=]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')")

    private fun decode(text: String): String {
        if ('&' !in text) return text
        return ENTITY.replace(text) { match -> decodeEntity(match.groupValues[1]) ?: match.value }
    }

    private fun decodeEntity(body: String): String? {
        if (body[0] != '#') return ENTITIES[body]
        val code = if (body[1] == 'x') body.drop(2).toIntOrNull(16) else body.drop(1).toIntOrNull()
        return code?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) }
    }

    private fun localName(qualified: String) = qualified.substringAfter(':')

    /** Parses [source] and returns the root element; throws [XmlException] for malformed input. */
    fun parse(source: String): XmlElement {
        val stack = ArrayDeque<XmlElement>()
        var root: XmlElement? = null
        var position = 0

        fun endOf(mark: String, from: Int): Int {
            val end = source.indexOf(mark, from)
            if (end < 0) throw XmlException("Unclosed markup")
            return end
        }

        while (position < source.length) {
            val lt = source.indexOf('<', position)
            if (lt < 0) {
                stack.lastOrNull()?.append(decode(source.substring(position)))
                break
            }
            if (lt > position) stack.lastOrNull()?.append(decode(source.substring(position, lt)))
            when {
                source.startsWith("<!--", lt) -> position = endOf("-->", lt + 4) + 3
                source.startsWith("<![CDATA[", lt) -> {
                    val end = endOf("]]>", lt + 9)
                    stack.lastOrNull()?.append(source.substring(lt + 9, end))
                    position = end + 3
                }
                source.startsWith("<?", lt) -> position = endOf("?>", lt + 2) + 2
                source.startsWith("<!", lt) -> position = endOfDoctype(source, lt + 2)
                source.startsWith("</", lt) -> {
                    val end = endOf(">", lt)
                    val name = localName(source.substring(lt + 2, end).trim())
                    if (stack.removeLastOrNull()?.name != name) throw XmlException("Unexpected </$name>")
                    position = end + 1
                }
                else -> {
                    val end = endOfStartTag(source, lt + 1)
                    val inner = source.substring(lt + 1, end)
                    val selfClosing = inner.endsWith('/')
                    val element = startTag(if (selfClosing) inner.dropLast(1) else inner)
                    val parent = stack.lastOrNull()
                    when {
                        parent != null -> parent.children += element
                        root != null -> throw XmlException("More than one root element")
                        else -> root = element
                    }
                    if (!selfClosing) stack.addLast(element)
                    if (stack.size > MAX_DEPTH) throw XmlException("Nested too deep")
                    position = end + 1
                }
            }
        }
        stack.lastOrNull()?.let { throw XmlException("Unclosed <${it.name}>") }
        return root ?: throw XmlException("No root element")
    }

    /** DOCTYPE, possibly with an internal subset in brackets: skipped. */
    private fun endOfDoctype(source: String, from: Int): Int {
        var depth = 0
        for (i in from until source.length) {
            when (source[i]) {
                '[' -> depth++
                ']' -> depth--
                '>' -> if (depth <= 0) return i + 1
            }
        }
        return source.length
    }

    /** The ">" of a start tag, outside quoted attribute values. */
    private fun endOfStartTag(source: String, from: Int): Int {
        var quote: Char? = null
        for (i in from until source.length) {
            val c = source[i]
            when {
                quote != null -> if (c == quote) quote = null
                c == '"' || c == '\'' -> quote = c
                c == '>' -> return i
            }
        }
        throw XmlException("Unclosed start tag")
    }

    private fun startTag(inner: String): XmlElement {
        val name = TAG_NAME.find(inner) ?: throw XmlException("Tag without a name")
        val attributes = ATTRIBUTE.findAll(inner, name.range.last + 1).associate { match ->
            val value = match.groups[2]?.value ?: match.groups[3]?.value.orEmpty()
            localName(match.groupValues[1]) to decode(value)
        }
        return XmlElement(localName(name.groupValues[1]), attributes)
    }
}
