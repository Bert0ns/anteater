package io.github.bert0ns.anteater.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.res.stringResource
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.lifecycle.lifecycleScope
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.ui.AnteaterTheme
import io.github.bert0ns.anteater.ui.CleanTab
import io.github.bert0ns.anteater.ui.applySystemBarStyle
import io.github.bert0ns.anteater.ui.isDark
import io.github.bert0ns.anteater.ui.title
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The options of a widget that shows one type: the one with the most to free, or each type. */
@Composable
internal fun typeOptions(): List<Pair<String?, List<WidgetOption>>> {
    val options = listOf(WidgetOption(WidgetChoice(), stringResource(R.string.widget_type_heaviest))) + CleanTab.entries.map { WidgetOption(WidgetChoice(it.mediaType), stringResource(it.title)) }
    return listOf(null to options)
}

/** The page a launcher opens when adding or reconfiguring a widget with a choice. */
abstract class WidgetChoiceActivity(
    private val receiver: Class<out GlanceAppWidgetReceiver>,
    @param:StringRes private val title: Int,
) : ComponentActivity() {
    @Composable
    internal abstract fun options(): List<Pair<String?, List<WidgetOption>>>

    private val widgetId by lazy { intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Left without a choice, a widget that was being added is dropped, and one already there stays as it was.
        answer(RESULT_CANCELED)
        val provider = AppWidgetManager.getInstance(applicationContext).getAppWidgetInfo(widgetId)?.provider
        if (provider != ComponentName(this, receiver)) return finish()
        val widget = GlanceAppWidgetManager(applicationContext).getGlanceIdBy(widgetId)
        val appearance = (application as AnteaterApp).appearance
        val themeMode = appearance.themeMode
        val dynamicColor = appearance.dynamicColor
        enableEdgeToEdge()
        setContent {
            val dark = themeMode.isDark(isSystemInDarkTheme())
            LaunchedEffect(dark) { applySystemBarStyle(dark) }
            AnteaterTheme(dark = dark, dynamicColor = dynamicColor) {
                val saved by produceState<WidgetChoice?>(null) {
                    value = WidgetChoice.of(getAppWidgetState(applicationContext, PreferencesGlanceStateDefinition, widget))
                }
                saved?.let { WidgetChoicePage(stringResource(title), options(), it, { choice -> pick(widget, choice) }, ::finish) }
            }
        }
    }

    private fun pick(widget: GlanceId, choice: WidgetChoice) {
        lifecycleScope.launch {
            updateAppWidgetState(applicationContext, widget, choice::save)
            // The launcher does not ask for the first drawing of a widget with a page.
            withContext(Dispatchers.IO) { updatePlacedWidgets(applicationContext) }
            answer(RESULT_OK)
            finish()
        }
    }

    private fun answer(result: Int) = setResult(result, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
}
