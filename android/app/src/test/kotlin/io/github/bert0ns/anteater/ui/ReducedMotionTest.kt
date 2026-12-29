package io.github.bert0ns.anteater.ui

import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReducedMotionTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `reads system animator duration scale`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        assertFalse(isReducedMotion(context))

        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        assertTrue(isReducedMotion(context))
    }

    @Test
    fun `composable reflects reduced motion setting`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        var observed = false
        rule.setContent {
            observed = isReducedMotion()
        }
        rule.waitForIdle()
        assertTrue(observed)
    }

    @Test
    fun `marks and ring transition cleanly under normal and reduced motion`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        var marked by mutableStateOf(false)
        rule.setContent {
            AnteaterTheme {
                Box(Modifier.size(64.dp).ring(if (marked) Color.Red else Color.Green).testTag("tile")) {
                    if (marked) {
                        TrashMark(Modifier.testTag("trashMark"))
                    } else {
                        KeptMark(Modifier.testTag("keptMark"))
                    }
                    SelectedCheck(Modifier.testTag("selectedCheck"))
                }
            }
        }
        rule.onNodeWithTag("keptMark").assertIsDisplayed()
        rule.onNodeWithTag("selectedCheck").assertIsDisplayed()

        marked = true
        rule.waitForIdle()
        rule.onNodeWithTag("trashMark").assertIsDisplayed()

        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        marked = false
        rule.waitForIdle()
        rule.onNodeWithTag("keptMark").assertIsDisplayed()
    }
}
