package cz.vymak.lampyris.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.graphics.withClip
import cz.vymak.lampyris.R
import cz.vymak.lampyris.i18n.AppTexts
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The app's colours: the dark scheme in the title band, the light one on the page. */
object PdfColors {
    const val INK = 0xFF081E26.toInt()
    const val DIM = 0xFF4F6C75.toInt()
    const val LINE = 0xFFD5E3E7.toInt()
    const val SOFT = 0xFFF1F7F8.toInt()
    const val TRACK = 0xFFE2EDF0.toInt()
    const val BAND = 0xFF081E26.toInt()
    const val BAND_LINE = 0xFF1F4A5A.toInt()
    const val ON_BAND = 0xFFE0F7FA.toInt()
    const val ON_BAND_DIM = 0xFF8FB5BE.toInt()
    const val CYAN = 0xFF00D4B2.toInt()
    const val AMBER = 0xFFFFD000.toInt()
    const val INCOME = 0xFF00855A.toInt()
    const val EXPENSE = 0xFFC8372F.toInt()
    const val WARNING = 0xFFB57B00.toInt()
    const val PRIMARY = 0xFF078E7D.toInt()
    const val GOOD = 0xFFE3F6EE.toInt()
    const val BAD = 0xFFFDECEB.toInt()
    const val OTHER = 0xFF6A848C.toInt()
    val CHART = listOf(0xFF078E7D, 0xFFAE7C02, 0xFFC34189, 0xFFD16100, 0xFF6E44BC, 0xFF218B30, 0xFF1467C2, 0xFFCC3336)
        .map { it.toInt() }
}

enum class PdfWeight { REGULAR, MEDIUM, BOLD }

enum class PdfAlign { LEFT, RIGHT, CENTER }

/** [width]: share of the table. */
class PdfColumn(val title: String, val width: Float, val align: PdfAlign = PdfAlign.LEFT)

/** [sub]: second, dimmed line. */
class PdfCell(
    val text: String,
    val sub: String? = null,
    val color: Int = PdfColors.INK,
    val weight: PdfWeight = PdfWeight.REGULAR,
)

class PdfFigure(val label: String, val value: String, val sub: String? = null, val color: Int = PdfColors.INK)

/** Emoji and pictograms would print as boxes or low-resolution pictures; a line break would leave the line. */
internal fun printable(text: String): String = buildString(text.length) {
    var i = 0
    while (i < text.length) {
        val c = text.codePointAt(i)
        val pictogram = c in 0x1F000..0x1FAFF || c in 0xE0000..0xE007F || c in 0x2600..0x27BF || c in 0x2B00..0x2BFF || c == 0xFE0F || c == 0x200D || c == 0x20E3
        if (!pictogram) appendCodePoint(c)
        i += Character.charCount(c)
    }
}.replace(Regex("\\s*\\n\\s*"), " ").replace(Regex(" {2,}"), " ").trim().ifEmpty { if (text.isBlank()) "" else "–" }

/**
 * The layout kit of the app's PDF documents (A4, vector, selectable text): a dark title band with the Lampyris logo,
 * cards, bars, tables that continue on the next page with their header, and page numbers. Light pages, so they can be
 * printed. Sizes are in points, y grows down. Ported from Lampyris web (lib/pdf/pdfDocument.ts).
 */
class PdfPages private constructor(
    private val document: PdfDocument,
    private val logo: Bitmap,
    private val title: String,
    private val subtitle: String,
    /** Known in the second pass; 0 while the pages are only counted. */
    private val pageCount: Int,
) {
    val left = MARGIN
    val right = WIDTH - MARGIN
    val inner = WIDTH - 2 * MARGIN

    /** Where the next block starts. */
    var y = 0f

    private var pageNumber = 0
    private var page: PdfDocument.Page? = null
    private val canvas: Canvas get() = checkNotNull(page).canvas

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private fun startPage() {
        pageNumber++
        page = document.startPage(PdfDocument.PageInfo.Builder(WIDTH.toInt(), HEIGHT.toInt(), pageNumber).create())
    }

    private fun finishPage() {
        val top = HEIGHT - 28
        line(left, top - 6, right, top - 6)
        text(AppTexts.string(R.string.pdf_footer), left, top, size = 7.5f, color = PdfColors.DIM)
        val number = AppTexts.string(R.string.pdf_page, pageNumber, pageCount)
        text(number, right, top, size = 7.5f, color = PdfColors.DIM, align = PdfAlign.RIGHT)
        document.finishPage(page)
        page = null
    }

    private fun font(size: Float, weight: PdfWeight) {
        textPaint.textSize = size
        textPaint.typeface = when (weight) {
            PdfWeight.REGULAR -> REGULAR
            PdfWeight.MEDIUM -> MEDIUM
            PdfWeight.BOLD -> BOLD
        }
    }

    fun measure(text: String, size: Float, weight: PdfWeight = PdfWeight.REGULAR): Float {
        font(size, weight)
        return textPaint.measureText(text)
    }

    /** [text] cut with "…" to [max] points. */
    private fun fit(text: String, max: Float, size: Float, weight: PdfWeight): String {
        if (measure(text, size, weight) <= max) return text
        val count = textPaint.breakText(text, true, max - textPaint.measureText("…"), null)
        return text.take(count).trimEnd() + "…"
    }

    /** One line of text with its top at [y], cut to [max]. Returns its width. */
    fun text(
        raw: String,
        x: Float,
        y: Float,
        size: Float = 9f,
        weight: PdfWeight = PdfWeight.REGULAR,
        color: Int = PdfColors.INK,
        align: PdfAlign = PdfAlign.LEFT,
        max: Float = Float.MAX_VALUE,
    ): Float {
        val text = fit(printable(raw), max, size, weight)
        val width = measure(text, size, weight)
        textPaint.color = color
        val start = when (align) {
            PdfAlign.LEFT -> x
            PdfAlign.RIGHT -> x - width
            PdfAlign.CENTER -> x - width / 2
        }
        canvas.drawText(text, start, y + size * ASCENT, textPaint)
        return width
    }

    fun box(x: Float, y: Float, w: Float, h: Float, fill: Int? = null, stroke: Int? = null, radius: Float = 0f) {
        if (w <= 0 || h <= 0) return
        val rect = RectF(x, y, x + w, y + h)
        val r = min(radius, min(w, h) / 2)
        if (fill != null) {
            fillPaint.color = fill
            canvas.drawRoundRect(rect, r, r, fillPaint)
        }
        if (stroke != null) {
            strokePaint.color = stroke
            strokePaint.strokeWidth = 0.75f
            canvas.drawRoundRect(rect, r, r, strokePaint)
        }
    }

    fun line(x1: Float, y1: Float, x2: Float, y2: Float, color: Int = PdfColors.LINE, width: Float = 0.75f) {
        strokePaint.color = color
        strokePaint.strokeWidth = width
        canvas.drawLine(x1, y1, x2, y2, strokePaint)
    }

    /** A horizontal bar of [fraction] (0..1) on a track. */
    fun bar(x: Float, y: Float, w: Float, h: Float, fraction: Float, color: Int) {
        box(x, y, w, h, fill = PdfColors.TRACK, radius = h / 2)
        val f = fraction.coerceIn(0f, 1f)
        if (f > 0) box(x, y, max(h, w * f), h, fill = color, radius = h / 2)
    }

    private fun logo(x: Float, y: Float, size: Float) {
        val whole: Rect? = null
        canvas.drawBitmap(logo, whole, RectF(x, y, x + size, y + size), imagePaint)
    }

    private fun hexagon(cx: Float, cy: Float, r: Float) {
        val path = Path()
        for (i in 0 until 6) {
            val x = cx + r * sin(i * PI / 3).toFloat()
            val y = cy - r * cos(i * PI / 3).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        strokePaint.color = PdfColors.BAND_LINE
        strokePaint.strokeWidth = 0.8f
        canvas.drawPath(path, strokePaint)
    }

    /** The title band of the first page. [facts]: short lines at the right. */
    fun titleBand(facts: List<String>) {
        val h = 128f
        box(0f, 0f, WIDTH, h, fill = PdfColors.BAND)
        // The hexagon of the app icon around the firefly, cut at the edge of the band.
        canvas.withClip(0f, 0f, WIDTH, h) {
            hexagon(MARGIN + 44, h / 2, 60f)
            hexagon(MARGIN + 44, h / 2, 51f)
        }
        box(0f, h, WIDTH, 2.5f, fill = PdfColors.CYAN)
        logo(MARGIN, h / 2 - 44, 88f)
        val x = MARGIN + 116
        text("LAMPYRIS", x, 30f, size = 9f, weight = PdfWeight.BOLD, color = PdfColors.CYAN)
        text(title, x, 45f, size = 24f, weight = PdfWeight.BOLD, color = PdfColors.ON_BAND, max = right - x)
        text(subtitle, x, 78f, size = 12f, weight = PdfWeight.MEDIUM, color = PdfColors.AMBER, max = (right - x) * 0.62f)
        facts.forEachIndexed { i, fact ->
            val top = 82 + i * 13 - (facts.size - 1) * 6.5f
            text(fact, right, top, size = 8.5f, color = PdfColors.ON_BAND_DIM, align = PdfAlign.RIGHT, max = (right - x) * 0.36f)
        }
        y = h + 24
    }

    /** Starts a new page unless [h] points still fit. */
    fun ensure(h: Float) {
        if (y + h > HEIGHT - FOOTER) newPage()
    }

    fun newPage() {
        finishPage()
        startPage()
        box(0f, 0f, WIDTH, 34f, fill = PdfColors.BAND)
        box(0f, 34f, WIDTH, 1.5f, fill = PdfColors.CYAN)
        logo(MARGIN - 3, 4f, 26f)
        text(title, MARGIN + 30, 12f, size = 9.5f, weight = PdfWeight.BOLD, color = PdfColors.ON_BAND, max = inner * 0.5f)
        text(subtitle, right, 12f, size = 9f, color = PdfColors.ON_BAND_DIM, align = PdfAlign.RIGHT, max = inner * 0.4f)
        y = 56f
    }

    /** The title of a block at [x] and the current y, without moving on. Returns the width of the text. */
    fun heading(title: String, x: Float = left, max: Float = inner): Float {
        box(x, y + 1, 3f, 13f, fill = PdfColors.CYAN, radius = 1.5f)
        return text(title, x + 10, y, size = 13f, weight = PdfWeight.BOLD, max = max - 10)
    }

    /** A section title; [keep]: points that must follow it on the same page. */
    fun section(title: String, keep: Float = 60f, note: String? = null) {
        ensure(26 + keep)
        val w = heading(title)
        if (note != null) {
            text(note, right, y + 4, size = 8f, color = PdfColors.DIM, align = PdfAlign.RIGHT, max = inner - w - 30)
        }
        y += 26
    }

    /** Key figures side by side. */
    fun figures(items: List<PdfFigure>) {
        val gap = 10f
        val h = 66f
        ensure(h)
        val w = (inner - gap * (items.size - 1)) / items.size
        items.forEachIndexed { i, item ->
            val x = left + i * (w + gap)
            box(x, y, w, h, fill = PdfColors.SOFT, stroke = PdfColors.LINE, radius = 8f)
            text(item.label, x + 10, y + 10, size = 8f, weight = PdfWeight.MEDIUM, color = PdfColors.DIM, max = w - 20)
            var size = 14.5f
            while (size > 8f && measure(item.value, size, PdfWeight.BOLD) > w - 20) size -= 0.5f
            val top = y + 26 + (14.5f - size) / 2
            text(item.value, x + 10, top, size = size, weight = PdfWeight.BOLD, color = item.color, max = w - 20)
            item.sub?.let { text(it, x + 10, y + 48, size = 7.5f, color = PdfColors.DIM, max = w - 20) }
        }
        y += h + 22
    }

    /** A table over the whole width; its header repeats on every page. */
    fun table(columns: List<PdfColumn>, rows: List<List<PdfCell>>, footer: List<PdfCell>? = null) {
        val total = columns.sumOf { it.width.toDouble() }.toFloat()
        val widths = columns.map { it.width / total * inner }
        val starts = widths.runningFold(left) { x, w -> x + w }
        val pad = 6f
        fun cell(text: String, i: Int, y: Float, size: Float, weight: PdfWeight, color: Int) {
            val align = columns[i].align
            val x = if (align == PdfAlign.RIGHT) starts[i] + widths[i] - pad else starts[i] + pad
            text(text, x, y, size, weight, color, align, max = widths[i] - 2 * pad)
        }
        fun header() {
            box(left, y, inner, 20f, fill = PdfColors.TRACK, radius = 4f)
            columns.forEachIndexed { i, c -> cell(c.title, i, y + 6, 7.5f, PdfWeight.BOLD, PdfColors.DIM) }
            y += 22
        }
        ensure(22f + 30)
        header()
        for (row in rows) {
            val h = if (row.any { it.sub != null }) 28f else 19f
            if (y + h > HEIGHT - FOOTER) {
                newPage()
                header()
            }
            row.forEachIndexed { i, c ->
                cell(c.text, i, y + 5, 8.5f, c.weight, c.color)
                c.sub?.let { cell(it, i, y + 16, 7.5f, PdfWeight.REGULAR, PdfColors.DIM) }
            }
            y += h
            line(left, y, right, y, width = 0.5f)
        }
        if (footer != null) {
            ensure(22f)
            footer.forEachIndexed { i, c -> cell(c.text, i, y + 6, 9f, PdfWeight.BOLD, c.color) }
            y += 22
        }
        y += 18
    }

    companion object {
        private const val WIDTH = 595f
        private const val HEIGHT = 842f
        private const val MARGIN = 40f
        private const val FOOTER = 44f

        /** Baseline of a line of text from its top, as a share of the font size. */
        private const val ASCENT = 0.93f

        /** The splash icon has empty space around the firefly. */
        private const val LOGO_SHARE = 0.66f

        private val REGULAR: Typeface by lazy { Typeface.create("sans-serif", Typeface.NORMAL) }
        private val MEDIUM: Typeface by lazy { Typeface.create("sans-serif-medium", Typeface.NORMAL) }
        private val BOLD: Typeface by lazy { Typeface.create("sans-serif", Typeface.BOLD) }

        /**
         * Writes a document into [target]; a failure leaves no half of it behind. [content] runs twice, because the
         * first pass only counts the pages for "page 1 of 3": it must draw the same both times. Blocking.
         */
        fun write(context: Context, target: File, title: String, subtitle: String, content: PdfPages.() -> Unit) {
            val directory = checkNotNull(target.parentFile)
            if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
                throw IOException("Cannot create the directory of the PDF")
            }
            val logo = loadLogo(context)
            val partial = File(directory, ".${UUID.randomUUID()}.part")
            try {
                val pages = render(logo, title, subtitle, pageCount = 0, content) { }
                render(logo, title, subtitle, pages, content) { document ->
                    partial.outputStream().use { document.writeTo(it) }
                }
                if (target.exists() && !target.delete()) throw IOException("Cannot replace the previous PDF")
                if (!partial.renameTo(target)) throw IOException("Cannot rename the PDF")
            } finally {
                partial.delete()
            }
        }

        private fun render(
            logo: Bitmap,
            title: String,
            subtitle: String,
            pageCount: Int,
            content: PdfPages.() -> Unit,
            use: (PdfDocument) -> Unit,
        ): Int {
            val document = PdfDocument()
            try {
                val pages = PdfPages(document, logo, title, subtitle, pageCount)
                pages.startPage()
                try {
                    pages.content()
                } finally {
                    // Also after a failure: a document with an open page cannot be closed.
                    pages.finishPage()
                }
                use(document)
                return pages.pageNumber
            } finally {
                document.close()
            }
        }

        private fun loadLogo(context: Context): Bitmap {
            val options = BitmapFactory.Options().apply { inScaled = false }
            val splash = BitmapFactory.decodeResource(context.resources, R.drawable.ic_splash_lampyris, options)
                ?: throw IOException("Cannot read the logo")
            val size = (splash.width * LOGO_SHARE).toInt()
            return Bitmap.createBitmap(splash, (splash.width - size) / 2, (splash.height - size) / 2, size, size)
        }
    }
}
