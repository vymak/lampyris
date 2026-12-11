package cz.vymak.lampyris.i18n

import cz.vymak.lampyris.R
import org.junit.jupiter.api.extension.BeforeAllCallback
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** One language's string resources as aapt compiles them: [strings] by name, [plurals] by name and quantity. */
class StringResources(val lang: String, val strings: Map<String, String>, val plurals: Map<String, Map<String, String>>) {
    companion object {
        /** Gradle runs the app's unit tests in the module directory. */
        val RES_DIR = File("src/main/res")

        /** Languages with a values directory; "en" is the default `values`. */
        val LANGUAGES = UiLanguage.entries.map { it.tag }

        fun dir(lang: String) = File(RES_DIR, if (lang == "en") "values" else "values-$lang")

        fun load(lang: String): StringResources {
            val strings = LinkedHashMap<String, String>()
            val plurals = LinkedHashMap<String, Map<String, String>>()
            val files = dir(lang).listFiles { f -> f.name.startsWith("strings") && f.name.endsWith(".xml") }
                .orEmpty().sortedBy { it.name }
            for (file in files) {
                val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
                val root = doc.documentElement
                for (i in 0 until root.childNodes.length) {
                    val e = root.childNodes.item(i) as? Element ?: continue
                    val name = e.getAttribute("name")
                    when (e.tagName) {
                        "string" -> require(strings.put(name, compile(e.textContent)) == null) { "$lang: duplicate string $name" }
                        "plurals" -> {
                            val items = LinkedHashMap<String, String>()
                            val nodes = e.getElementsByTagName("item")
                            for (j in 0 until nodes.length) {
                                val item = nodes.item(j) as Element
                                items[item.getAttribute("quantity")] = compile(item.textContent)
                            }
                            require(plurals.put(name, items) == null) { "$lang: duplicate plurals $name" }
                        }
                    }
                }
            }
            return StringResources(lang, strings, plurals)
        }

        /** aapt rules: outside double quotes whitespace collapses and is trimmed; backslash escapes; quotes dropped. */
        fun compile(raw: String): String {
            val out = StringBuilder()
            var quoted = false
            var space = false
            var i = 0
            while (i < raw.length) {
                val c = raw[i]
                when {
                    c == '\\' && i + 1 < raw.length -> {
                        if (space) {
                            out.append(' ')
                            space = false
                        }
                        out.append(
                            when (val n = raw[i + 1]) {
                                'n' -> '\n'
                                't' -> '\t'
                                else -> n
                            },
                        )
                        i++
                    }
                    c == '"' -> quoted = !quoted
                    !quoted && c.isWhitespace() -> space = out.isNotEmpty()
                    else -> {
                        if (space) {
                            out.append(' ')
                            space = false
                        }
                        out.append(c)
                    }
                }
                i++
            }
            return out.toString()
        }

        /** CLDR plural category of an integer [n] in [lang]. */
        fun category(lang: String, n: Int): String = when (lang) {
            "cs" -> when (kotlin.math.abs(n)) {
                1 -> "one"
                in 2..4 -> "few"
                else -> "other"
            }
            else -> if (n == 1) "one" else "other"
        }
    }
}

/**
 * [TextSource] over the XML resources of [lang] (Czech by default), so JVM tests check the real texts without
 * Android. Resource ids map to names through the generated R class.
 */
class XmlTexts(private val lang: String = "cs") : TextSource {
    private val res = StringResources.load(lang)
    private val locale = Locale.forLanguageTag(lang)

    override fun string(id: Int, vararg args: Any): String {
        val name = names(R.string::class.java).getValue(id)
        val template = res.strings[name] ?: error("$lang: missing string $name")
        return if (args.isEmpty()) template else String.format(locale, template, *args)
    }

    override fun plural(id: Int, count: Int, vararg args: Any): String {
        val name = names(R.plurals::class.java).getValue(id)
        val items = res.plurals[name] ?: error("$lang: missing plurals $name")
        val template = items[StringResources.category(lang, count)] ?: items.getValue("other")
        return String.format(locale, template, *args)
    }

    companion object {
        private val cache = HashMap<Class<*>, Map<Int, String>>()

        private fun names(type: Class<*>): Map<Int, String> = synchronized(cache) {
            cache.getOrPut(type) { type.fields.associate { it.getInt(null) to it.name } }
        }

        /** Loaded once per language for the whole test run. */
        private val loaded = HashMap<String, XmlTexts>()

        fun of(lang: String): XmlTexts = synchronized(loaded) { loaded.getOrPut(lang) { XmlTexts(lang) } }

        /** Runs [block] with [language] and its texts installed in [AppTexts], then restores Czech. */
        fun <T> withLanguage(language: UiLanguage, block: () -> T): T {
            AppTexts.language = language
            AppTexts.source = of(language.tag)
            try {
                return block()
            } finally {
                CzechTextsExtension.install()
            }
        }
    }
}

/**
 * Registered for every test class (META-INF/services + junit.jupiter.extensions.autodetection.enabled): installs the
 * Czech texts of values-cs into [AppTexts], so repositories, formatters and demo data behave as in a Czech app.
 */
class CzechTextsExtension : BeforeAllCallback, BeforeEachCallback {
    override fun beforeAll(context: ExtensionContext) = install()

    override fun beforeEach(context: ExtensionContext) = install()

    companion object {
        fun install() {
            AppTexts.language = UiLanguage.CS
            AppTexts.source = XmlTexts.of("cs")
        }
    }
}
