package io.github.bert0ns.anteater.widget

import android.content.Context
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.ExperimentalGlanceApi
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.runComposition
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.size
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import java.util.Locale

private const val SLOT_PREFIX = "__anteater_widget_slot_"

/**
 * Inflates multiple Glance widgets in a single composition so gallery rendering and layout tests stay fast.
 * Each entry in [items] is rendered at its own [DpSize] inside a tagged wrapper box.
 */
@OptIn(ExperimentalGlanceApi::class)
internal fun inflateWidgetBatch(
    base: Context,
    items: List<Pair<DpSize, @Composable () -> Unit>>,
    locale: Locale,
    fontScale: Float,
    night: Boolean,
): List<View> {
    val context = base.createConfigurationContext(
        Configuration(base.resources.configuration).apply {
            setLocale(locale)
            this.fontScale = fontScale
            uiMode = if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            densityDpi = 420
        },
    )
    val widget = object : GlanceAppWidget() {
        override suspend fun provideGlance(context: Context, id: GlanceId) = provideContent {
            // Glance containers accept at most 10 direct children.
            Column {
                for (chunk in items.withIndex().chunked(10)) {
                    Column {
                        for ((index, entry) in chunk) {
                            val (size, content) = entry
                            CompositionLocalProvider(LocalSize provides size) {
                                Box(
                                    GlanceModifier
                                        .size(size.width, size.height)
                                        .semantics { contentDescription = "$SLOT_PREFIX$index" },
                                ) {
                                    content()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    val remote = runBlocking { widget.runComposition(context, sizes = listOf(DpSize(800.dp, 20000.dp))).first() }
    val root = FrameLayout(context)
    root.addView(remote.apply(context, root), FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    root.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
    root.layout(0, 0, root.measuredWidth, root.measuredHeight)

    val byIndex = mutableMapOf<Int, View>()
    fun collect(view: View) {
        val desc = view.contentDescription?.toString()
        if (desc != null && desc.startsWith(SLOT_PREFIX)) {
            view.contentDescription = null
            byIndex[desc.removePrefix(SLOT_PREFIX).toInt()] = view
            return
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) collect(view.getChildAt(i))
        }
    }
    collect(root)
    assertEquals(items.size, byIndex.size)
    return List(items.size) { byIndex.getValue(it) }
}
