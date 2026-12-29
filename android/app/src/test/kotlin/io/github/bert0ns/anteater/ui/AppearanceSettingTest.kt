package io.github.bert0ns.anteater.ui

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppearanceSettingTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var setting: AppearanceSetting

    @Before
    fun setUp() {
        val prefs = context.getSharedPreferences("appearance_test", Context.MODE_PRIVATE)
        prefs.edit { clear() }
        setting = AppearanceSetting(prefs)
    }

    @Test
    fun `defaults to system theme and dynamic color enabled`() {
        assertEquals(ThemeMode.SYSTEM, setting.themeMode)
        assertTrue(setting.dynamicColor)
    }

    @Test
    fun `persists theme mode and dynamic color across instances`() {
        setting.themeMode = ThemeMode.DARK
        setting.dynamicColor = false

        val reloaded = AppearanceSetting(context.getSharedPreferences("appearance_test", Context.MODE_PRIVATE))
        assertEquals(ThemeMode.DARK, reloaded.themeMode)
        assertFalse(reloaded.dynamicColor)

        reloaded.themeMode = ThemeMode.LIGHT
        assertEquals(ThemeMode.LIGHT, setting.themeMode)
    }

    @Test
    fun `unknown stored theme mode falls back to system`() {
        context.getSharedPreferences("appearance_test", Context.MODE_PRIVATE).edit {
            putString("theme_mode", "sepia")
        }
        assertEquals(ThemeMode.SYSTEM, setting.themeMode)
    }

    @Test
    fun `isDark resolves each theme mode`() {
        assertFalse(ThemeMode.SYSTEM.isDark(systemDark = false))
        assertTrue(ThemeMode.SYSTEM.isDark(systemDark = true))
        assertFalse(ThemeMode.LIGHT.isDark(systemDark = false))
        assertFalse(ThemeMode.LIGHT.isDark(systemDark = true))
        assertTrue(ThemeMode.DARK.isDark(systemDark = false))
        assertTrue(ThemeMode.DARK.isDark(systemDark = true))
    }
}
