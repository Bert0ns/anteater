package io.github.bert0ns.anteater.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Test

/** Text contrast is at least 4.5 and marks at least 3, in both themes (docs/design.md §8). */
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
                    Triple("$theme bg on redtext", p.bg, p.redtext),
                    Triple("$theme keep on bg", p.keep, p.bg),
                    Triple("$theme bg on keep", p.bg, p.keep),
                    Triple("$theme pri on bg", p.pri, p.bg),
                    Triple("$theme pri on card", p.pri, p.card),
                    Triple("$theme pri on raised", p.pri, p.raised),
                    Triple("$theme onpri on pri", p.onpri, p.pri),
                    Triple("$theme onpric on pric", p.onpric, p.pric),
                    Triple("$theme text on pric", p.text, p.pric),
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
    fun `dark accent reads over black for the audio spectrum`() {
        check(4.5f, listOf(Triple("dark pri on black", DarkPalette.pri, Color.Black)))
    }

    @Test
    fun `viewer show the best pill reads over white and black photos`() {
        val pillOverWhite = DarkPalette.popup.copy(alpha = 0.92f).compositeOver(Color.White)
        val pillOverBlack = DarkPalette.popup.copy(alpha = 0.92f).compositeOver(Color.Black)
        check(
            4.5f,
            listOf(
                Triple("dark text on pill over white", DarkPalette.text, pillOverWhite),
                Triple("dark text on pill over black", DarkPalette.text, pillOverBlack),
            ),
        )
    }

    @Test
    fun `storage bar pastels are distinct and have a contrast of at least 3 on bg and card`() {
        for ((theme, p) in palettes) {
            val segments = listOf(
                "photos" to p.storagePhotos,
                "videos" to p.storageVideos,
                "audio" to p.storageAudio,
                "files" to p.storageFiles,
                "apps" to p.storageApps,
            )
            assertEquals("$theme storage colors must be distinct", segments.size, segments.map { it.second }.toSet().size)
            val grounds = listOf("bg" to p.bg, "card" to p.card)
            check(
                3f,
                grounds.flatMap { (ground, color) ->
                    segments.map { (name, seg) -> Triple("$theme storage $name on $ground", seg, color) }
                },
            )
        }
    }

    @Test
    fun `withAccent replaces only the accent roles`() {
        val primary = Color(0xFF6750A4)
        val onPrimary = Color(0xFFFFFFFF)
        val container = Color(0xFFEADDFF)
        val onContainer = Color(0xFF21005D)
        val updated = LightPalette.withAccent(primary, onPrimary, container, onContainer)
        assertEquals(primary, updated.pri)
        assertEquals(onPrimary, updated.onpri)
        assertEquals(container, updated.pric)
        assertEquals(onContainer, updated.onpric)
        assertEquals(LightPalette.bg, updated.bg)
        assertEquals(LightPalette.card, updated.card)
        assertEquals(LightPalette.red, updated.red)
        assertEquals(LightPalette.keep, updated.keep)
        assertEquals(LightPalette.storagePhotos, updated.storagePhotos)
        assertEquals(LightPalette.storageVideos, updated.storageVideos)
        assertEquals(LightPalette.storageAudio, updated.storageAudio)
        assertEquals(LightPalette.storageFiles, updated.storageFiles)
        assertEquals(LightPalette.storageApps, updated.storageApps)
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
                    "onSurface on secondaryContainer" to (c.onSurface to c.secondaryContainer),
                    "onTertiary" to (c.onTertiary to c.tertiary),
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
}
