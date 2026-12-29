package io.github.bert0ns.anteater.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.content.res.XmlResourceParser
import android.os.Process
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.model.MediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.reflect.KClass

/** Picker previews, names, descriptions and updatePeriodMillis for every widget (docs/design.md §8). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WidgetPreviewsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `previews publish once while system keeps them, republish after reboot, and continue past per-provider rate limit`() = runBlocking {
        val systemHasPreview = mutableSetOf<KClass<out GlanceAppWidgetReceiver>>()
        val published = mutableListOf<KClass<out GlanceAppWidgetReceiver>>()
        publishWidgetPreviews(context, "100:en-US", previewReceivers, held = { systemHasPreview.mapTo(mutableSetOf()) { it.java.name } }) { receiver ->
            published.add(receiver)
            systemHasPreview.add(receiver)
            GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS
        }
        assertEquals(previewReceivers, published)

        // Same version and locale while system still reports a home screen preview: skips all.
        published.clear()
        publishWidgetPreviews(context, "100:en-US", previewReceivers, held = { systemHasPreview.mapTo(mutableSetOf()) { it.java.name } }) { receiver ->
            published.add(receiver)
            GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS
        }
        assertTrue(published.isEmpty())

        // After a reboot the system drops in-memory previews even though the stamp still matches: republishes all.
        systemHasPreview.clear()
        publishWidgetPreviews(context, "100:en-US", previewReceivers, held = { systemHasPreview.mapTo(mutableSetOf()) { it.java.name } }) { receiver ->
            published.add(receiver)
            systemHasPreview.add(receiver)
            GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS
        }
        assertEquals(previewReceivers, published)

        // Rate limit is per provider: a rate-limited provider does not block the remaining providers.
        published.clear()
        val rateLimited = previewReceivers[1]
        publishWidgetPreviews(context, "101:it-IT", previewReceivers, held = { systemHasPreview.mapTo(mutableSetOf()) { it.java.name } }) { receiver ->
            if (receiver == rateLimited) {
                GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_RATE_LIMITED
            } else {
                published.add(receiver)
                systemHasPreview.add(receiver)
                GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS
            }
        }
        assertEquals(previewReceivers - rateLimited, published)

        // Next launch retries only the provider that was rate-limited.
        published.clear()
        publishWidgetPreviews(context, "101:it-IT", previewReceivers, held = { systemHasPreview.mapTo(mutableSetOf()) { it.java.name } }) { receiver ->
            published.add(receiver)
            systemHasPreview.add(receiver)
            GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS
        }
        assertEquals(listOf(rateLimited), published)
    }

    @Test
    fun `concurrent starts serialize under one mutex and publish each provider once`() = runBlocking {
        val systemHasPreview = CopyOnWriteArrayList<KClass<out GlanceAppWidgetReceiver>>()
        val published = CopyOnWriteArrayList<KClass<out GlanceAppWidgetReceiver>>()
        val jobs = List(2) {
            async(Dispatchers.Default) {
                publishWidgetPreviews(context, "200:en-US", previewReceivers, held = { systemHasPreview.mapTo(mutableSetOf()) { it.java.name } }) { receiver ->
                    delay(20)
                    published.add(receiver)
                    systemHasPreview.add(receiver)
                    GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS
                }
            }
        }
        jobs.awaitAll()
        assertEquals(previewReceivers, published.toList())
    }

    @Test
    fun `the previews the system holds come from its list of providers`() {
        val manager = AppWidgetManager.getInstance(context)
        val total = AppWidgetProviderInfo().apply {
            provider = ComponentName(context, TotalWidgetReceiver::class.java)
            generatedPreviewCategories = AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN
        }
        val nest = AppWidgetProviderInfo().apply {
            provider = ComponentName(context, NestWidgetReceiver::class.java)
            generatedPreviewCategories = 0
        }
        shadowOf(manager).addInstalledProvidersForProfile(Process.myUserHandle(), total)
        shadowOf(manager).addInstalledProvidersForProfile(Process.myUserHandle(), nest)
        assertEquals(setOf(TotalWidgetReceiver::class.java.name), receiversWithPreview(context))
    }

    @Test
    fun `a widget service that fails publishes nothing and does not crash`() = runBlocking {
        publishWidgetPreviews(context, "300:en-US", previewReceivers, held = { error("no widget service") }) { error("must not publish") }
    }

    @Test
    fun `every widget has a preview drawable, localized name and description, and no periodic update`() {
        val xmls = listOf(R.xml.total_widget_info, R.xml.category_widget_info, R.xml.nest_widget_info, R.xml.start_widget_info)
        val drawables = listOf(R.drawable.ic_widget_total_preview, R.drawable.ic_widget_category_preview, R.drawable.ic_widget_nest_preview, R.drawable.ic_widget_start_preview)
        for (drawable in drawables) assertNotNull(context.getDrawable(drawable))

        for (xml in xmls) {
            val attrs = appWidgetProviderAttributes(xml)
            assertEquals("updatePeriodMillis must be 0", "0", attrs["updatePeriodMillis"])
            assertNotNull("previewImage missing", attrs["previewImage"])
            assertNotNull("description missing", attrs["description"])
        }

        val strings = listOf(
            R.string.widget_total_name,
            R.string.widget_total_description,
            R.string.widget_category_name,
            R.string.widget_category_description,
            R.string.widget_nest_name,
            R.string.widget_nest_description,
            R.string.widget_start_name,
            R.string.widget_start_description,
        )
        for (locale in listOf(Locale.ENGLISH, Locale.ITALIAN)) {
            val localized = context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(locale) })
            for (id in strings) assertTrue(localized.getString(id).isNotBlank())
        }
    }

    @Test
    fun `preview figures are invented and independent of user data`() {
        val figures = previewFigures()
        assertTrue(TotalWidget.totalBytes(figures) > 0)
        assertNotNull(previewCategory().figures)
        assertEquals(5, previewNestState().figures.values.single().categories.size)
        assertEquals(MediaType.IMAGE, previewStart().tab.mediaType)
        assertEquals(previewFigures().getValue(MediaType.IMAGE), previewStart().figures)
        for (receiver in previewReceivers) {
            val widget = receiver.java.getDeclaredConstructor().newInstance().glanceAppWidget
            assertNotNull(widget.previewSizeMode)
        }
        assertEquals(AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN, 1)
    }

    private fun appWidgetProviderAttributes(xmlRes: Int): Map<String, String> {
        val parser: XmlResourceParser = context.resources.getXml(xmlRes)
        parser.use {
            while (it.next() != XmlResourceParser.END_DOCUMENT) {
                if (it.eventType == XmlResourceParser.START_TAG && it.name == "appwidget-provider") {
                    return (0 until it.attributeCount).associate { i -> it.getAttributeName(i) to it.getAttributeValue(i) }
                }
            }
        }
        error("appwidget-provider not found in $xmlRes")
    }
}
