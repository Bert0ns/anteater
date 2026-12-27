package io.github.bert0ns.anteater.ui

import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Verifies [AnteaterTheme] uses the fallback accent on Android 11 and dynamic accent roles on Android 12+. */
@RunWith(RobolectricTestRunner::class)
class AnteaterThemeTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    @Config(sdk = [30])
    fun `android 11 uses the fallback accent palette in light and dark themes`() {
        assertFallback(dynamicColor = true)
    }

    @Test
    @Config(sdk = [36])
    fun `android 12 plus uses dynamic accent roles while keeping neutral base and semantic marks`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var dark by mutableStateOf(false)
        var resolvedPalette: Palette? = null
        var resolvedScheme: ColorScheme? = null
        compose.setContent {
            AnteaterTheme(dark = dark) {
                resolvedPalette = LocalPalette.current
                resolvedScheme = MaterialTheme.colorScheme
            }
        }
        for (mode in listOf(false, true)) {
            dark = mode
            compose.waitForIdle()
            val base = if (mode) DarkPalette else LightPalette
            val dynamic = if (mode) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            val palette = checkNotNull(resolvedPalette)
            val scheme = checkNotNull(resolvedScheme)
            assertEquals(dynamic.primary, palette.pri)
            assertEquals(dynamic.onPrimary, palette.onpri)
            assertEquals(dynamic.primaryContainer, palette.pric)
            assertEquals(dynamic.onPrimaryContainer, palette.onpric)
            assertEquals(dynamic.primary, scheme.primary)
            assertEquals(dynamic.onPrimary, scheme.onPrimary)
            assertEquals(dynamic.primaryContainer, scheme.primaryContainer)
            assertEquals(dynamic.onPrimaryContainer, scheme.onPrimaryContainer)
            // Neutral surfaces, semantic trash/keep colors, and pastel storage segments stay fixed.
            assertEquals(base.bg, palette.bg)
            assertEquals(base.card, palette.card)
            assertEquals(base.red, palette.red)
            assertEquals(base.keep, palette.keep)
            assertEquals(base.storagePhotos, palette.storagePhotos)
            assertEquals(base.storageVideos, palette.storageVideos)
            assertEquals(base.storageAudio, palette.storageAudio)
            assertEquals(base.storageFiles, palette.storageFiles)
            assertEquals(base.storageApps, palette.storageApps)
        }
    }

    @Test
    @Config(sdk = [36])
    fun `disabling dynamicColor falls back to the static accent palette`() {
        assertFallback(dynamicColor = false)
    }

    private fun assertFallback(dynamicColor: Boolean) {
        var dark by mutableStateOf(false)
        var resolvedPalette: Palette? = null
        var resolvedScheme: ColorScheme? = null
        compose.setContent {
            AnteaterTheme(dark = dark, dynamicColor = dynamicColor) {
                resolvedPalette = LocalPalette.current
                resolvedScheme = MaterialTheme.colorScheme
            }
        }
        for (mode in listOf(false, true)) {
            dark = mode
            compose.waitForIdle()
            val expected = if (mode) DarkPalette else LightPalette
            assertEquals(expected, resolvedPalette)
            assertEquals(expected.pri, checkNotNull(resolvedScheme).primary)
            assertEquals(expected.onpri, checkNotNull(resolvedScheme).onPrimary)
        }
    }
}
