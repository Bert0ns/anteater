package io.github.bert0ns.anteater.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceModifier
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.ui.CleanTab
import io.github.bert0ns.anteater.ui.DarkPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * WCAG AA (>= 4.5:1) contrast checks on real inflated widgets (docs/design.md §8).
 * Renders each widget with its TextViews hidden to sample the actual background drawn behind every TextView,
 * in both light and dark themes and on both API 30 (fallback accent) and API 36 (dynamic accent).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30, 36])
class WidgetContrastTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `every rendered widget text meets 4_5 to 1 contrast against the background drawn behind it`() {
        // Nest XML colors stay aligned with DarkPalette.
        assertEquals(DarkPalette.pri, Color(context.getColor(R.color.widget_nest_primary_fill)))
        assertEquals(DarkPalette.onpri, Color(context.getColor(R.color.widget_nest_primary_text)))
        assertEquals(DarkPalette.pric, Color(context.getColor(R.color.widget_nest_secondary_fill)))
        assertEquals(DarkPalette.onpric, Color(context.getColor(R.color.widget_nest_secondary_text)))

        val totalSize = DpSize(336.dp, 156.dp)
        val categorySize = DpSize(336.dp, 156.dp)
        val nestSize = DpSize(420.dp, 320.dp)
        val startSize = DpSize(336.dp, 244.dp)
        val items: List<Triple<String, Int, Pair<DpSize, @Composable () -> Unit>>> = listOf(
            Triple("Total 4x2", 3, totalSize to { TotalWidgetContent(previewTotalState(), totalSize) }),
            Triple("Category 4x2", 4, categorySize to { CategoryContent(previewCategory(), GlanceModifier) }),
            Triple("Nest 5x4", 6, nestSize to { NestWidgetContent(previewNestState(), CleanTab.PHOTOS, nestSize) }),
            Triple("Where to start 4x3", 12, startSize to { StartContent(previewStart(), GlanceModifier) }),
        )

        for (night in listOf(false, true)) {
            val theme = if (night) "dark" else "light"
            val views = inflateWidgetBatch(context, items.map { it.third }, Locale.ENGLISH, fontScale = 1f, night = night)
            for ((index, root) in views.withIndex()) {
                val (widgetName, minTexts, _) = items[index]
                val textViews = descendants(root).filterIsInstance<TextView>().filter { it.visibility == View.VISIBLE && it.text.isNotBlank() }
                assertTrue("$widgetName ($theme) rendered ${textViews.size} TextViews, expected >= $minTexts", textViews.size >= minTexts)

                // Draw only the background layers (tile, buttons, ovals) so we sample the real pixels behind each text.
                for (tv in textViews) tv.visibility = View.INVISIBLE
                val bg = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                root.draw(Canvas(bg))
                for (tv in textViews) tv.visibility = View.VISIBLE

                for (tv in textViews) {
                    val rect = Rect(0, 0, tv.width, tv.height)
                    (root as ViewGroup).offsetDescendantRectToMyCoords(tv, rect)
                    val cx = rect.centerX().coerceIn(0, bg.width - 1)
                    val cy = rect.centerY().coerceIn(0, bg.height - 1)
                    val bgColor = Color(bg.getPixel(cx, cy))
                    val fgColor = Color(tv.currentTextColor)
                    val ratio = contrastRatio(fgColor, bgColor)
                    assertTrue(
                        "$widgetName ($theme) text \"${tv.text}\" contrast is %.2f:1 (fg=$fgColor, bg=$bgColor, expected >= %.1f:1)".format(ratio, MIN_CONTRAST),
                        ratio >= MIN_CONTRAST,
                    )
                }
            }
        }
    }

    private fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()

    private fun contrastRatio(fg: Color, bg: Color): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    private fun relativeLuminance(color: Color): Double {
        fun channel(v: Float): Double = if (v <= 0.04045f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
    }

    private companion object {
        const val MIN_CONTRAST = 4.5
    }
}
