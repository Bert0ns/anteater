package io.github.bert0ns.anteater.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Text contrast is at least 4.5 and marks at least 3, in both themes (docs/redesign, "Sizes and colours"). */
class ThemeTest {
    private val palettes = mapOf("light" to LightPalette, "dark" to DarkPalette)

    private fun contrast(a: Color, b: Color): Float {
        val (high, low) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (high + 0.05f) / (low + 0.05f)
    }

    private fun check(limit: Float, pairs: List<Triple<String, Color, Color>>) {
        val low = pairs.filter { (_, a, b) -> contrast(a, b) < limit }.map { (name, a, b) -> "$name is ${contrast(a, b)}" }
        assertEquals("under $limit", emptyList<String>(), low)
    }

    @Test
    fun `text has a contrast of at least 4,5 on everything it is written on`() {
        for ((theme, p) in palettes) {
            val grounds = listOf("bg" to p.bg, "card" to p.card, "raised" to p.raised, "popup" to p.popup)
            val text = grounds.flatMap { (ground, color) -> listOf(Triple("$theme text on $ground", p.text, color), Triple("$theme muted on $ground", p.muted, color)) }
            check(
                4.5f,
                text + listOf(
                    Triple("$theme redtext on bg", p.redtext, p.bg),
                    Triple("$theme redtext on card", p.redtext, p.card),
                    Triple("$theme redtext on popup", p.redtext, p.popup),
                    Triple("$theme keep on bg", p.keep, p.bg),
                    Triple("$theme onpri on pri", p.onpri, p.pri),
                    Triple("$theme onkeepc on keepc", p.onkeepc, p.keepc),
                    Triple("$theme onredc on redc", p.onredc, p.redc),
                    Triple("$theme onsnack on snack", p.onsnack, p.snack),
                ),
            )
        }
    }

    @Test
    fun `marks and borders that carry a meaning have a contrast of at least 3`() {
        for ((theme, p) in palettes) {
            val grounds = listOf("bg" to p.bg, "card" to p.card)
            check(
                3f,
                grounds.flatMap { (ground, color) ->
                    listOf("outline" to p.outline, "pri" to p.pri, "red" to p.red, "keep" to p.keep).map { (name, mark) -> Triple("$theme $name on $ground", mark, color) }
                } + listOf(
                    Triple("$theme text on track", p.text, p.track),
                    Triple("$theme bin on red", Color.White, p.red),
                    Triple("$theme check on keepc", p.onkeepc, p.keepc),
                ),
            )
        }
    }

    @Test
    fun `labels and the heart are read over a white photo`() {
        val label = PhotoLabelColor.compositeOver(Color.White)
        check(4.5f, listOf(Triple("label", Color.White, label)))
        check(3f, listOf(Triple("heart", HeartColor, label)))
    }

    @Test
    fun `the Material roles the app draws text with keep that contrast`() {
        for ((theme, p) in palettes) {
            val c = p.colorScheme()
            check(
                4.5f,
                listOf(
                    "onBackground" to (c.onBackground to c.background),
                    "onSurface" to (c.onSurface to c.surface),
                    "onSurfaceVariant" to (c.onSurfaceVariant to c.surfaceVariant),
                    "onSurface on surfaceContainer" to (c.onSurface to c.surfaceContainer),
                    "onSurfaceVariant on surfaceContainerHighest" to (c.onSurfaceVariant to c.surfaceContainerHighest),
                    "onPrimary" to (c.onPrimary to c.primary),
                    "onPrimaryContainer" to (c.onPrimaryContainer to c.primaryContainer),
                    "onSecondaryContainer" to (c.onSecondaryContainer to c.secondaryContainer),
                    "onTertiaryContainer" to (c.onTertiaryContainer to c.tertiaryContainer),
                    "onErrorContainer" to (c.onErrorContainer to c.errorContainer),
                    "onError" to (c.onError to c.error),
                    "error" to (c.error to c.surface),
                    "primary" to (c.primary to c.surface),
                    "inverseOnSurface" to (c.inverseOnSurface to c.inverseSurface),
                    "inversePrimary" to (c.inversePrimary to c.inverseSurface),
                ).map { (name, pair) -> Triple("$theme $name", pair.first, pair.second) },
            )
        }
    }

    @Test
    fun `dimming stays in the range to try on the phone`() {
        assertTrue(DIM_ALPHA in 0.25f..0.40f)
    }
}
