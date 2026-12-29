package io.github.bert0ns.anteater.widget

import android.content.Context
import android.content.res.Configuration
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.ui.DarkPalette
import io.github.bert0ns.anteater.ui.LightPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** WCAG AA (>= 4.5:1) contrast checks for every text/background pair in the widgets (docs/design.md §8). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 36])
class WidgetContrastTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `every widget text meets 4_5 to 1 contrast on its background`() {
        // Total and Nest tiles stay on DarkPalette.bg in both themes.
        assertContrast("Total/Nest primary text on dark tile", DarkPalette.text, DarkPalette.bg)
        assertContrast("Total/Nest muted text on dark tile", DarkPalette.muted, DarkPalette.bg)

        // Nest bubble colors come from one resource file matching DarkPalette.
        val nestPrimaryFill = Color(context.getColor(R.color.widget_nest_primary_fill))
        val nestPrimaryText = Color(context.getColor(R.color.widget_nest_primary_text))
        val nestSecondaryFill = Color(context.getColor(R.color.widget_nest_secondary_fill))
        val nestSecondaryText = Color(context.getColor(R.color.widget_nest_secondary_text))
        assertEquals(DarkPalette.pri, nestPrimaryFill)
        assertEquals(DarkPalette.onpri, nestPrimaryText)
        assertEquals(DarkPalette.pric, nestSecondaryFill)
        assertEquals(DarkPalette.onpric, nestSecondaryText)
        assertContrast("Nest primary bubble text", nestPrimaryText, nestPrimaryFill)
        assertContrast("Nest secondary bubble text", nestSecondaryText, nestSecondaryFill)

        // Category and Start colors in both light and dark themes (API 30 fallback and API 36 dynamic accents).
        for (night in listOf(false, true)) {
            val theme = if (night) "dark" else "light"
            val ctx = themed(night)
            assertContrast("WidgetColors text on bg ($theme)", WidgetColors.text.getColor(ctx), WidgetColors.bg.getColor(ctx))
            assertContrast("WidgetColors muted on bg ($theme)", WidgetColors.muted.getColor(ctx), WidgetColors.bg.getColor(ctx))
            assertContrast("WidgetColors Start onpri on pri ($theme)", WidgetColors.onpri.getColor(ctx), WidgetColors.pri.getColor(ctx))
            assertContrast("WidgetColors onpric on pric ($theme)", WidgetColors.onpric.getColor(ctx), WidgetColors.pric.getColor(ctx))

            val (totalStartBg, totalStartFg) = TotalWidget.startButtonColors(ctx)
            assertContrast("TotalWidget Start fg on bg ($theme)", totalStartFg.getColor(ctx), totalStartBg.getColor(ctx))
        }

        // Static palettes used by widget choice pages and fallback themes.
        for ((name, palette) in listOf("LightPalette" to LightPalette, "DarkPalette" to DarkPalette)) {
            assertContrast("$name text on bg", palette.text, palette.bg)
            assertContrast("$name muted on bg", palette.muted, palette.bg)
            assertContrast("$name onpri on pri", palette.onpri, palette.pri)
            assertContrast("$name onpric on pric", palette.onpric, palette.pric)
        }
    }

    private fun themed(night: Boolean): Context = context.createConfigurationContext(
        Configuration(context.resources.configuration).apply {
            uiMode = if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        },
    )

    private fun assertContrast(label: String, fg: Color, bg: Color) {
        val ratio = contrastRatio(fg, bg)
        assertTrue("$label contrast is %.2f:1 (expected >= %.1f:1)".format(ratio, MIN_CONTRAST), ratio >= MIN_CONTRAST)
    }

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
