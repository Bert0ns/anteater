package io.github.bert0ns.anteater.folders

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HiddenFolderSettingTest {
    private val preferences = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("test", Context.MODE_PRIVATE)

    @Test
    fun `every rule starts hidden`() {
        val setting = HiddenFolderSetting(preferences)

        assertEquals(emptySet<String>(), setting.shown)
        assertTrue(HIDDEN_RULES.none(setting::isShown))
    }

    @Test
    fun `a rule the user turned off is kept for the next start`() {
        HiddenFolderSetting(preferences).setShown("whatsapp_backups", true)

        val next = HiddenFolderSetting(preferences)
        assertEquals(setOf("whatsapp_backups"), next.shown)
        assertTrue(next.isShown("whatsapp_backups"))
        assertFalse(next.isShown("dot_folders"))
    }

    @Test
    fun `turning a rule back on stores nothing for it`() {
        val setting = HiddenFolderSetting(preferences)
        setting.setShown("dot_folders", true)
        setting.setShown("dot_folders", false)

        assertEquals(emptySet<String>(), HiddenFolderSetting(preferences).shown)
        assertFalse(preferences.contains("shown_hidden_rules"))
    }

    @Test
    fun `a stored id that is no rule any more is ignored`() {
        preferences.edit().putStringSet("shown_hidden_rules", setOf("a_rule_that_was_removed", "dot_folders")).commit()

        assertEquals(setOf("dot_folders"), HiddenFolderSetting(preferences).shown)
    }

    @Test
    fun `a rule added in a later version starts hidden`() {
        preferences.edit().putStringSet("shown_hidden_rules", setOf("whatsapp_databases")).commit()

        assertFalse(HiddenFolderSetting(preferences).isShown("a_rule_added_later"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `only a rule can be turned off`() {
        HiddenFolderSetting(preferences).setShown("downloads", true)
    }
}
