package io.github.bert0ns.anteater.widget

import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.glance.color.ColorProvider
import androidx.glance.color.DynamicThemeColorProviders
import androidx.glance.unit.ColorProvider
import io.github.bert0ns.anteater.ui.DarkPalette
import io.github.bert0ns.anteater.ui.LightPalette
import io.github.bert0ns.anteater.ui.Palette

/**
 * The colors of the app for a widget, under the names of [Palette]. Each holds the light and the dark one, so the launcher
 * changes theme without a new drawing. The accent is the phone's on Android 12 and later, which the launcher reads from the
 * system, so it follows the wallpaper too, and the steel blue on Android 11, as in AnteaterTheme. From Android 14 the app has
 * a lighter tone of the same accent for [onpric], which Glance does not offer.
 */
internal object WidgetColors {
    val bg = both { it.bg }
    val card = both { it.card }
    val raised = both { it.raised }
    val line = both { it.line }
    val outline = both { it.outline }
    val text = both { it.text }
    val muted = both { it.muted }
    val red = both { it.red }
    val redtext = both { it.redtext }
    val redc = both { it.redc }
    val onredc = both { it.onredc }
    val keep = both { it.keep }
    val keepc = both { it.keepc }
    val onkeepc = both { it.onkeepc }

    val pri get() = accent(DynamicThemeColorProviders.primary) { it.pri }
    val onpri get() = accent(DynamicThemeColorProviders.onPrimary) { it.onpri }
    val pric get() = accent(DynamicThemeColorProviders.primaryContainer) { it.pric }
    val onpric get() = accent(DynamicThemeColorProviders.onPrimaryContainer) { it.onpric }

    private fun both(role: (Palette) -> Color): ColorProvider = ColorProvider(day = role(LightPalette), night = role(DarkPalette))

    private fun accent(phone: ColorProvider, role: (Palette) -> Color): ColorProvider = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) phone else both(role)
}
