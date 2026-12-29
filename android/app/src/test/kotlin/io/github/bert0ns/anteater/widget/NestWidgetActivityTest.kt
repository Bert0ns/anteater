package io.github.bert0ns.anteater.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NestWidgetActivityTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun `save cancel and reconfigure preserve the choice for the bound widget`() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        val provider = ComponentName(context, NestWidgetReceiver::class.java)
        shadowOf(AppWidgetManager.getInstance(context)).addBoundWidget(7, AppWidgetProviderInfo().apply { this.provider = provider })

        configure().use { page ->
            selected("The type with the most to free")
            pick(page, "Videos")
        }
        configure().use { page ->
            selected("Videos")
            page.recreate()
            selected("Videos")
            compose.onNodeWithContentDescription("Cancel").performClick()
            assertEquals(Activity.RESULT_CANCELED, page.result.resultCode)
            assertEquals(7, page.result.resultData.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0))
        }
        configure().use { page ->
            selected("Videos")
            pick(page, "The type with the most to free")
        }
        configure().use { selected("The type with the most to free") }
    }

    private fun configure() = ActivityScenario.launchActivityForResult<NestWidgetActivity>(
        Intent(context, NestWidgetActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 7),
    )

    private fun selected(text: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty() }
        compose.onNodeWithText(text).assertIsSelected()
    }

    private fun pick(page: ActivityScenario<NestWidgetActivity>, text: String) {
        lateinit var activity: Activity
        page.onActivity { activity = it }
        compose.onNodeWithText(text).performClick()
        waitForClose(activity)
        assertEquals(Activity.RESULT_OK, page.result.resultCode)
        assertEquals(7, page.result.resultData.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0))
    }

    private fun waitForClose(activity: Activity) {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idle()
            if (activity.isFinishing) return
            Thread.sleep(10)
        }
        assertTrue("The launcher did not receive the choice", activity.isFinishing)
    }
}
