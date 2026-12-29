package io.github.bert0ns.anteater.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Process
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** The app's widgets on the home screen: the receiver of each kind placed at least once, with the ids of its copies. */
private fun placedWidgets(context: Context): Map<ComponentName, IntArray> {
    val manager = AppWidgetManager.getInstance(context)
    return manager.getInstalledProvidersForPackage(context.packageName, Process.myUserHandle())
        .associate { it.provider to manager.getAppWidgetIds(it.provider) }
        .filterValues { it.isNotEmpty() }
}

/** Whether a widget of the app is on the home screen, so its figures are worth computing (docs/design.md §7). */
internal fun isWidgetPlaced(context: Context): Boolean = placedWidgets(context).isNotEmpty()

/**
 * Asks every widget on the home screen to draw itself again, with the broadcast the system sends when one is added. It goes
 * by what the manifest declares, so a new widget needs no entry here.
 */
internal fun updatePlacedWidgets(context: Context) {
    updates.update { it + 1 }
    for ((receiver, ids) in placedWidgets(context)) {
        context.sendBroadcast(
            Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).setComponent(receiver).putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids),
        )
    }
}

/** Counts the updates. Glance keeps a widget's composition for a while after a drawing, and the broadcast alone does not run it again. */
private val updates = MutableStateFlow(0)

/** The figures a widget draws, read again at each update, or null without a record. Its caller is composed again too. */
@Composable
internal fun currentFigures(context: Context): WidgetFigures? {
    val update by updates.collectAsState()
    return remember(update) { (context.applicationContext as AnteaterApp).widgetFigures.read() }
}

/** What the receiver of each widget extends: the first copy placed, or a lost record, has the figures computed. */
internal abstract class AnteaterWidgetReceiver : GlanceAppWidgetReceiver() {
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        FirstFiguresWorker.start(context)
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        if ((context.applicationContext as AnteaterApp).widgetFigures.read() == null) FirstFiguresWorker.start(context)
    }
}

/** Reads the figures of a whole library, which can take longer than a broadcast may. */
internal class FirstFiguresWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        (applicationContext as AnteaterApp).widgetFigures.refreshForFirstWidget()
        return Result.success()
    }

    companion object {
        const val WORK = "widget-figures"

        fun start(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<FirstFiguresWorker>().build())
        }
    }
}

/** The anteater of the logo, with the [dot] while something is left to clean. In the logo's own colors, for its dark ground. */
@DrawableRes
internal fun anteater(dot: Boolean): Int = if (dot) R.drawable.ic_widget_anteater_dot else R.drawable.ic_widget_anteater
