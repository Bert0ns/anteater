package io.github.bert0ns.anteater.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.res.stringResource
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.lifecycle.lifecycleScope
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.ui.AnteaterTheme
import io.github.bert0ns.anteater.ui.CleanTab
import io.github.bert0ns.anteater.ui.categoryName
import io.github.bert0ns.anteater.ui.detectorCategories
import io.github.bert0ns.anteater.ui.title
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The page the launcher opens to choose the category of a [CategoryWidget], when it is added and later (docs/design.md §8). */
class CategoryWidgetActivity : ComponentActivity() {
    private val widgetId by lazy { intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Left without a choice, a widget that was being added is dropped, and one already there stays as it was.
        answer(RESULT_CANCELED)
        val provider = AppWidgetManager.getInstance(this).getAppWidgetInfo(widgetId)?.provider
        if (provider != ComponentName(this, CategoryWidgetReceiver::class.java)) return finish()
        val widget = GlanceAppWidgetManager(this).getGlanceIdBy(widgetId)
        enableEdgeToEdge()
        setContent {
            AnteaterTheme {
                val saved by produceState<WidgetChoice?>(null) {
                    value = WidgetChoice.of(getAppWidgetState(this@CategoryWidgetActivity, PreferencesGlanceStateDefinition, widget))
                }
                saved?.let { WidgetChoicePage(stringResource(R.string.widget_category_choice_title), categoryOptions(), it, { choice -> pick(widget, choice) }, ::finish) }
            }
        }
    }

    private fun pick(widget: GlanceId, choice: WidgetChoice) {
        lifecycleScope.launch {
            updateAppWidgetState(this@CategoryWidgetActivity, widget, choice::save)
            // The launcher does not ask for the first drawing of a widget with a page.
            withContext(Dispatchers.IO) { updatePlacedWidgets(applicationContext) }
            answer(RESULT_OK)
            finish()
        }
    }

    private fun answer(result: Int) = setResult(result, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
}

@Composable
internal fun categoryOptions(): List<Pair<String?, List<WidgetOption>>> {
    val heaviest = WidgetOption(WidgetChoice(), stringResource(R.string.widget_category_heaviest), stringResource(R.string.widget_category_heaviest_hint))
    return listOf(null to listOf(heaviest)) + CleanTab.entries.map { tab ->
        val type = tab.mediaType
        stringResource(tab.title) to tab.detectorCategories.sorted().map {
            WidgetOption(WidgetChoice(type, it), categoryName(it, type), drawing = categoryDrawing(it, type))
        }
    }
}
