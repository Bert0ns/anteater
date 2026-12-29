package io.github.bert0ns.anteater.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.provideContent
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.MainActivity
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** What a widget says, by the table in docs/design.md §8 (Home screen widgets). */
internal sealed interface WidgetState {
    data object NoAccess : WidgetState

    /** No record yet: a job is computing the figures. */
    data object Computing : WidgetState

    /** Nothing to free as far as the scans went, and [types] have never been scanned. */
    data class NeverScanned(val types: Set<MediaType>) : WidgetState

    /** There is something to free. [figures] holds only the types the widget shows. */
    data class Normal(val figures: Map<MediaType, WidgetMediaFigures>) : WidgetState

    /** Nothing to free, but the last scan of [types] failed or stopped. */
    data class ScanNotFinished(val types: Set<MediaType>) : WidgetState

    data object NothingLeft : WidgetState
}

/** The access and the figures, read together. */
internal data class WidgetReading(private val access: Boolean, private val figures: WidgetFigures?) {
    /** The state of a widget that shows [types], or only their [category]. */
    fun state(types: Set<MediaType>, category: Category? = null): WidgetState {
        if (!access) return WidgetState.NoAccess
        val shown = figures?.byType?.filterKeys { it in types } ?: return WidgetState.Computing
        val unscanned = shown.filterValues { !it.hasFinishedScan }.keys
        val unfinished = shown.filterValues { it.scanUnfinished }.keys
        return when {
            // By the categories, not the bytes: an empty file is still there to delete.
            shown.values.any { media -> media.categories.any { category == null || it.category == category } } -> WidgetState.Normal(shown)
            unscanned.isNotEmpty() -> WidgetState.NeverScanned(unscanned)
            unfinished.isNotEmpty() -> WidgetState.ScanNotFinished(unfinished)
            else -> WidgetState.NothingLeft
        }
    }
}

/**
 * What the `provideGlance` of each widget calls, in place of [provideContent]: draws [content] with the access and the
 * figures of now, and again at each update.
 */
internal suspend fun GlanceAppWidget.provideWidget(context: Context, content: @Composable (WidgetReading) -> Unit): Nothing {
    // Read before the first drawing, so the widget never shows an empty one.
    val first = withContext(Dispatchers.IO) { read(context) }
    provideContent { content(currentReading(context, first)) }
}

/** The reading of now, starting from [first], and a new one at each update. */
@Composable
internal fun currentReading(context: Context, first: WidgetReading): WidgetReading {
    val reading by remember { updates.map { read(context) }.flowOn(Dispatchers.IO) }.collectAsState(first)
    return reading
}

/** Has the figures computed if there are none, at each reading: the access can come back to a widget that is still composed. */
private fun read(context: Context): WidgetReading {
    val reading = WidgetReading(MainActivity.permissions.hasAllFilesAccess(), (context.applicationContext as AnteaterApp).widgetFigures.read())
    if (reading.state(MediaType.entries.toSet()) == WidgetState.Computing) FirstFiguresWorker.start(context)
    return reading
}
