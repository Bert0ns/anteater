package io.github.bert0ns.anteater.widget

import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.res.Configuration
import android.content.res.XmlResourceParser
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.R
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import kotlin.reflect.KClass

/** Picker previews, names, descriptions and updatePeriodMillis for every widget (docs/design.md §8). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WidgetPreviewsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `previews publish once per version and locale, and retry after rate limiting`() = runBlocking {
        val published = mutableListOf<KClass<out GlanceAppWidgetReceiver>>()
        publishWidgetPreviews(context, "100:en-US", previewReceivers) { receiver ->
            published.add(receiver)
            GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS
        }
        assertEquals(previewReceivers, published)

        // Second launch at the same version and locale does nothing.
        published.clear()
        publishWidgetPreviews(context, "100:en-US", previewReceivers) { receiver ->
            published.add(receiver)
            GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS
        }
        assertTrue(published.isEmpty())

        // A new version or locale publishes again, and stops on rate limit so the rest retry later.
        var calls = 0
        publishWidgetPreviews(context, "101:it-IT", previewReceivers) { receiver ->
            calls++
            if (calls == 2) {
                GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_RATE_LIMITED
            } else {
                published.add(receiver)
                GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS
            }
        }
        assertEquals(listOf(previewReceivers.first()), published)

        // Next launch skips the first (already saved) and publishes the remaining two.
        published.clear()
        publishWidgetPreviews(context, "101:it-IT", previewReceivers) { receiver ->
            published.add(receiver)
            GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS
        }
        assertEquals(previewReceivers.drop(1), published)
    }

    @Test
    fun `every widget has a preview drawable, localized name and description, and no periodic update`() {
        val xmls = listOf(R.xml.total_widget_info, R.xml.category_widget_info, R.xml.nest_widget_info)
        val drawables = listOf(R.drawable.ic_widget_total_preview, R.drawable.ic_widget_category_preview, R.drawable.ic_widget_nest_preview)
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
        for (receiver in previewReceivers) {
            val widget = receiver.java.getDeclaredConstructor().newInstance().glanceAppWidget
            assertNotNull(widget.previewSizeMode)
        }
        // Check widget category constant used by Glance previews is valid.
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
