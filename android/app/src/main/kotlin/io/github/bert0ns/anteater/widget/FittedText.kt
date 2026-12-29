package io.github.bert0ns.anteater.widget

import android.content.Context
import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The size a widget draws a text at, and the height it then takes. */
internal class FittedText(val size: TextUnit, val height: Dp, val fits: Boolean)

/**
 * The largest size up to [maxSp] at which [text] fits in [width] and [height], in at most [maxLines] lines and with no
 * word broken. A widget cannot measure its text while the launcher draws it, so it is measured here, at the phone's font
 * size. A text that has room keeps [maxSp], and so follows a new font size also without a redraw.
 */
internal fun fitText(context: Context, text: String, maxSp: Int, width: Dp, height: Dp, maxLines: Int = 1, bold: Boolean = true): FittedText {
    val metrics = context.resources.displayMetrics
    // The launcher may draw with a slightly wider font than this process measures with.
    val widthPx = (width.value * metrics.density * 0.94f).toInt().coerceAtLeast(1)
    val paint = TextPaint().apply { typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT }
    var sp = maxSp
    while (true) {
        paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp.toFloat(), metrics)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, widthPx).build()
        val textHeight = (layout.height / metrics.density).dp
        val fits = layout.lineCount <= maxLines && textHeight <= height && text.split(' ').all { paint.measureText(it) <= widthPx }
        if (fits || sp == 1 || paint.textSize <= MIN_DP * metrics.density) return FittedText(sp.sp, textHeight, fits)
        sp--
    }
}

/** How wide [text] is on one line at [sp], with the margin [fitText] leaves. */
internal fun textWidth(context: Context, text: String, sp: Int, bold: Boolean = true): Dp {
    val metrics = context.resources.displayMetrics
    val paint = TextPaint().apply {
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp.toFloat(), metrics)
    }
    return (paint.measureText(text) / metrics.density / 0.94f).dp
}

/** On the screen, so that a larger font on the phone does not raise it and cut a text that would still fit. */
private const val MIN_DP = 6
