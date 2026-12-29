package io.github.bert0ns.anteater.widget

import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Looper
import android.os.Process
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.content.edit
import androidx.glance.ExperimentalGlanceApi
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.runComposition
import androidx.glance.text.Text
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.DefaultPermissions
import io.github.bert0ns.anteater.MainActivity
import io.github.bert0ns.anteater.Permissions
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.ui.DarkPalette
import io.github.bert0ns.anteater.ui.LightPalette
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import androidx.work.Configuration as WorkConfiguration

/** What every widget shares: its colors, the anteater and the broadcast that draws it again (docs/design.md §8). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WidgetsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @get:Rule
    val compose = createComposeRule()

    class One : AppWidgetProvider()

    internal class FiguresReceiver : AnteaterWidgetReceiver() {
        override val glanceAppWidget = object : GlanceAppWidget() {
            override suspend fun provideGlance(context: Context, id: GlanceId) = provideWidget(context) { Text("$it") }
        }
    }

    class Two : AppWidgetProvider()

    @Test
    fun `only the widgets on the home screen are asked to draw again`() {
        val manager = AppWidgetManager.getInstance(context)
        val (one, two) = listOf(One::class.java, Two::class.java).map { ComponentName(context, it) }
        for (receiver in listOf(one, two)) shadowOf(manager).addInstalledProvidersForProfile(Process.myUserHandle(), AppWidgetProviderInfo().apply { provider = receiver })
        assertFalse(isWidgetPlaced(context))
        updatePlacedWidgets(context)
        assertTrue(updates().isEmpty())

        for (id in listOf(7, 8)) manager.bindAppWidgetIdIfAllowed(id, one)

        assertTrue(isWidgetPlaced(context))
        updatePlacedWidgets(context)
        val update = updates().single()
        assertEquals(one, update.component)
        assertArrayEquals(intArrayOf(7, 8), checkNotNull(update.getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS)).sortedArray())
    }

    @OptIn(ExperimentalGlanceApi::class)
    @Test
    fun `the app connects the figures to the placed widgets, with no activity`() = runBlocking {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, WorkConfiguration.Builder().setExecutor(SynchronousExecutor()).build())
        val figures = (context as AnteaterApp).widgetFigures
        assertFalse(figures.isWidgetPlaced())
        place()
        assertTrue(figures.isWidgetPlaced())
        assertNull(figures.read())

        // The launcher's broadcast for the first widget, which finds no record.
        val filter = IntentFilter(AppWidgetManager.ACTION_APPWIDGET_ENABLED)
        context.registerReceiver(FiguresReceiver(), filter, Context.RECEIVER_NOT_EXPORTED)
        context.sendBroadcast(Intent(AppWidgetManager.ACTION_APPWIDGET_ENABLED))

        waitFor { updates().size == 1 }
        assertNotNull(figures.read())
        val work = { WorkManager.getInstance(context).getWorkInfosForUniqueWork(FirstFiguresWorker.WORK).get().single() }
        waitFor { work().state == WorkInfo.State.SUCCEEDED }
        val first = work().id

        // A drawing that finds the record there computes nothing, and one that finds it lost does.
        val widget = FiguresReceiver().glanceAppWidget
        widget.runComposition(context).first()
        assertEquals(first, work().id)
        context.getSharedPreferences("widget_figures", Context.MODE_PRIVATE).edit(commit = true) { clear() }
        widget.runComposition(context).first()
        waitFor { figures.read() != null }
    }

    @Test
    fun `a widget still composed follows the access and has its figures computed, though it showed neither before`() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, WorkConfiguration.Builder().setExecutor(SynchronousExecutor()).build())
        place()
        access = false
        val photos = setOf(MediaType.IMAGE)
        var state: WidgetState? = null
        compose.setContent { state = currentReading(context, WidgetReading(false, null)).state(photos) }
        shows { state == WidgetState.NoAccess }

        access = true
        updatePlacedWidgets(context)
        shows { state is WidgetState.NeverScanned }
    }

    private fun shows(condition: () -> Boolean) = waitFor {
        compose.waitForIdle()
        condition()
    }

    private var access = true

    @Before
    fun setUp() {
        MainActivity.permissions = object : Permissions by DefaultPermissions {
            override fun hasAllFilesAccess() = access
        }
    }

    @After
    fun tearDown() = MainActivity.resetPermissions()

    private fun place() {
        val receiver = ComponentName(context, One::class.java)
        val manager = AppWidgetManager.getInstance(context)
        shadowOf(manager).addInstalledProvidersForProfile(Process.myUserHandle(), AppWidgetProviderInfo().apply { provider = receiver })
        manager.bindAppWidgetIdIfAllowed(7, receiver)
    }

    private fun waitFor(condition: () -> Boolean) {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        throw AssertionError("timed out")
    }

    private fun updates() = shadowOf(context as Application).broadcastIntents.filter { it.action == AppWidgetManager.ACTION_APPWIDGET_UPDATE }

    @Test
    @Config(sdk = [30])
    fun `android 11 gives a widget the colors of the app with the steel blue accent`() {
        for ((theme, palette) in listOf(themed(night = false) to LightPalette, themed(night = true) to DarkPalette)) {
            assertEquals(palette.card, WidgetColors.card.getColor(theme))
            assertEquals(palette.keep, WidgetColors.keep.getColor(theme))
            assertEquals(palette.pri, WidgetColors.pri.getColor(theme))
            assertEquals(palette.onpri, WidgetColors.onpri.getColor(theme))
            assertEquals(palette.pric, WidgetColors.pric.getColor(theme))
            assertEquals(palette.onpric, WidgetColors.onpric.getColor(theme))
        }
    }

    @Test
    @Config(sdk = [31, 36])
    fun `android 12 and later give a widget the accent of the phone`() {
        val light = themed(night = false)
        val dark = themed(night = true)
        val accent = listOf(WidgetColors.pri, WidgetColors.onpri, WidgetColors.pric, WidgetColors.onpric)
        assertEquals(
            listOf(android.R.color.system_accent1_600, android.R.color.system_accent1_0, android.R.color.system_accent1_100, android.R.color.system_accent1_900).map { Color(light.getColor(it)) },
            accent.map { it.getColor(light) },
        )
        assertEquals(
            listOf(android.R.color.system_accent1_200, android.R.color.system_accent1_800, android.R.color.system_accent1_700, android.R.color.system_accent1_100).map { Color(dark.getColor(it)) },
            accent.map { it.getColor(dark) },
        )
        assertEquals(LightPalette.card, WidgetColors.card.getColor(light))
        assertEquals(DarkPalette.card, WidgetColors.card.getColor(dark))
    }

    private fun themed(night: Boolean): Context = context.createConfigurationContext(
        Configuration(context.resources.configuration).apply { uiMode = if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO },
    )

    @Test
    fun `the anteater inflates with and without the dot`() {
        for (dot in listOf(true, false)) assertNotNull(context.getDrawable(anteater(dot)))
    }
}
