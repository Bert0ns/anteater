package io.github.bert0ns.anteater.widget

import android.content.Context
import android.util.TypedValue
import androidx.compose.ui.unit.dp

internal data class NestBubble(val label: NestLabel, val circle: NestCircle, val size: FittedText, val name: FittedText)

internal fun fitNest(context: Context, labels: List<NestLabel>, frame: NestFrame, reserved: List<NestFrame> = emptyList()): List<NestBubble> {
    val positive = labels.filter { it.bytes > 0 }
    for (count in positive.size downTo 1) {
        val shown = positive.take(count)
        val circles = layoutNest(shown.map { it.bytes }, frame, reserved)
        if (circles.size != count) continue
        val bubbles = ArrayList<NestBubble>(count)
        for (i in 0 until count) {
            val fitted = fitBubble(context, shown[i], circles[i]) ?: break
            bubbles.add(fitted)
        }
        if (bubbles.size == count) return bubbles
    }
    return emptyList()
}

private fun fitBubble(context: Context, label: NestLabel, circle: NestCircle): NestBubble? {
    val diameter = 2 * circle.radius
    if (diameter < 44f) return null
    val width = (diameter * NEST_SQUARE_RATIO).dp
    val size = fitText(context, label.size, (diameter * 0.21f).toInt().coerceIn(11, 25), width, (diameter * 0.29f).dp)
    val name = fitText(context, label.name, (diameter * 0.17f).toInt().coerceIn(10, 18), width, (diameter * 0.41f).dp, maxLines = 2, bold = false)
    val metrics = context.resources.displayMetrics
    if (listOf(size, name).any { !it.fits || TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, it.size.value, metrics) < 9 * metrics.density }) return null
    return NestBubble(label, circle, size, name)
}
