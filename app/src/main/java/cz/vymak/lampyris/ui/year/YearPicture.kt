package cz.vymak.lampyris.ui.year

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import cz.vymak.lampyris.R
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.ui.format.formatNumber
import cz.vymak.lampyris.ui.format.formatPercent
import cz.vymak.lampyris.ui.format.weekdayName
import cz.vymak.lampyris.ui.theme.AmberGold
import cz.vymak.lampyris.ui.theme.DeepBase
import cz.vymak.lampyris.ui.theme.ElectricTeal
import cz.vymak.lampyris.ui.theme.GlowCyan
import cz.vymak.lampyris.ui.theme.LightIce
import cz.vymak.lampyris.ui.theme.MutedIce
import cz.vymak.lampyris.ui.theme.SurfaceElevated
import java.io.File
import java.io.IOException
import java.math.BigDecimal

/*
 * The picture of a year for sharing, always in the brand's dark colours. Drawn on the device; the texts come from a
 * [YearCard], which has no amounts, accounts or merchants.
 */

internal const val PICTURE_WIDTH = 1080
internal const val PICTURE_HEIGHT = 1350
private const val MARGIN = 90f

/** The same in every language. */
private const val FOOTER = "Lampyris · www.lampyris.app"

/** A large number and what it counts. */
internal data class PictureFigure(val value: String, val label: String)

/** The texts of the picture, in the UI language. */
internal data class PictureTexts(val heading: String, val year: String, val figures: List<PictureFigure>, val lines: List<String>, val footer: String)

internal fun pictureTexts(card: YearCard): PictureTexts = PictureTexts(
    heading = AppTexts.string(R.string.year_card_heading),
    year = card.year.toString(),
    figures = listOfNotNull(
        card.savedPercent?.let { PictureFigure(formatPercent(it), AppTexts.string(R.string.year_card_saved)) },
        card.transactions?.let { PictureFigure(formatNumber(BigDecimal(it), 0), AppTexts.plural(R.plurals.year_card_transactions, it)) },
        card.freeDays?.let { PictureFigure(formatNumber(BigDecimal(it), 0), AppTexts.plural(R.plurals.year_card_free_days, it)) },
    ),
    lines = listOfNotNull(
        card.topCategory?.let { name ->
            val share = card.topCategoryPercent?.let { " (${formatPercent(it)})" }.orEmpty()
            AppTexts.string(R.string.year_card_top, name + share)
        },
        card.busiestWeekday?.let { AppTexts.string(R.string.year_card_weekday, weekdayName(it)) },
    ),
    footer = FOOTER,
)

/** Draws [card] into the PNG [file]. */
internal fun writeYearPicture(card: YearCard, file: File) {
    val bitmap = yearPicture(pictureTexts(card))
    try {
        file.outputStream().use { if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException("The picture was not written") }
    } finally {
        bitmap.recycle()
    }
}

private fun yearPicture(texts: PictureTexts): Bitmap {
    val bitmap = createBitmap(PICTURE_WIDTH, PICTURE_HEIGHT)
    val canvas = Canvas(bitmap)
    drawBackground(canvas)
    val width = PICTURE_WIDTH - 2 * MARGIN

    canvas.drawFitted(texts.heading, MARGIN, 170f, width, paint(52f, MutedIce.toArgb()))
    canvas.drawFitted(texts.year, MARGIN - 8f, 390f, width, paint(230f, LightIce.toArgb(), bold = true))
    canvas.drawRoundRect(MARGIN, 435f, MARGIN + 150f, 445f, 5f, 5f, paint(0f, AmberGold.toArgb()))

    var top = 500f
    for (figure in texts.figures) {
        canvas.drawRoundRect(MARGIN, top, MARGIN + width, top + 160f, 36f, 36f, paint(0f, SurfaceElevated.toArgb()))
        val number = paint(84f, GlowCyan.toArgb(), bold = true)
        val numberWidth = number.measureText(figure.value)
        canvas.drawText(figure.value, MARGIN + 44f, top + 110f, number)
        val left = MARGIN + 44f + numberWidth + 32f
        canvas.drawFitted(figure.label, left, top + 104f, MARGIN + width - 40f - left, paint(46f, LightIce.toArgb()))
        top += 184f
    }
    top += 50f
    for (line in texts.lines) {
        canvas.drawFitted(line, MARGIN, top, width, paint(48f, LightIce.toArgb()))
        top += 76f
    }
    canvas.drawFitted(texts.footer, MARGIN, PICTURE_HEIGHT - 80f, width, paint(38f, MutedIce.toArgb()))
    return bitmap
}

private fun drawBackground(canvas: Canvas) {
    val height = PICTURE_HEIGHT.toFloat()
    val width = PICTURE_WIDTH.toFloat()
    val gradient = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    gradient.shader = LinearGradient(0f, 0f, width, height, DeepBase.toArgb(), SurfaceElevated.toArgb(), Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, width, height, gradient)
    // The firefly's glow in the corner.
    gradient.shader = RadialGradient(
        width * 0.9f, height * 0.08f, 620f, ElectricTeal.copy(alpha = 0.55f).toArgb(), ElectricTeal.copy(alpha = 0f).toArgb(), Shader.TileMode.CLAMP,
    )
    canvas.drawRect(0f, 0f, width, height, gradient)
}

private fun paint(size: Float, color: Int, bold: Boolean = false): TextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    textSize = size
    this.color = color
    typeface = if (bold) Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) else Typeface.SANS_SERIF
}

/** One line at the baseline [y]: a text too long for [width] gets smaller, down to two thirds, and is then cut. */
private fun Canvas.drawFitted(text: String, x: Float, y: Float, width: Float, paint: TextPaint) {
    val measured = paint.measureText(text)
    if (measured > width) paint.textSize *= (width / measured).coerceAtLeast(0.66f)
    drawText(TextUtils.ellipsize(text, paint, width, TextUtils.TruncateAt.END).toString(), x, y, paint)
}
