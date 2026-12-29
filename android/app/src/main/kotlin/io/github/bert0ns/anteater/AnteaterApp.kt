package io.github.bert0ns.anteater

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.storage.StorageManager
import androidx.core.content.edit
import androidx.work.Configuration
import io.github.bert0ns.anteater.compress.CompressBatch
import io.github.bert0ns.anteater.diagnostics.CrashHandler
import io.github.bert0ns.anteater.diagnostics.Crashes
import io.github.bert0ns.anteater.folders.HiddenFolderSetting
import io.github.bert0ns.anteater.index.ImageIndex
import io.github.bert0ns.anteater.pipeline.DailyScanSetting
import io.github.bert0ns.anteater.pipeline.ImageScanSetting
import io.github.bert0ns.anteater.pipeline.LastScan
import io.github.bert0ns.anteater.pipeline.VideoScanSetting
import io.github.bert0ns.anteater.review.Review
import io.github.bert0ns.anteater.review.ReviewOrderSetting
import io.github.bert0ns.anteater.review.Thresholds
import io.github.bert0ns.anteater.sources.FavoritePathsCache
import io.github.bert0ns.anteater.trash.AppTrash
import io.github.bert0ns.anteater.trash.SpaceFreed
import io.github.bert0ns.anteater.trash.TrashRetention
import io.github.bert0ns.anteater.ui.AppearanceSetting
import io.github.bert0ns.anteater.ui.CleanTabSetting
import io.github.bert0ns.anteater.ui.GridColumnsSetting
import io.github.bert0ns.anteater.ui.HapticsSetting
import io.github.bert0ns.anteater.ui.PanelSetting
import io.github.bert0ns.anteater.widget.WidgetFiguresStore
import io.github.bert0ns.anteater.widget.isWidgetPlaced
import io.github.bert0ns.anteater.widget.updatePlacedWidgets
import java.time.temporal.WeekFields

/** Remembers whether the app has already asked for the scan progress notification permission. */
class NotificationPreferences(private val preferences: SharedPreferences) {
    var permissionRequested: Boolean
        get() = preferences.getBoolean(KEY, false)
        set(value) = preferences.edit { putBoolean(KEY, value) }

    private companion object {
        const val KEY = "notification_permission_requested"
    }
}

/** Holds the one index and trash the app and its background work share. */
class AnteaterApp :
    Application(),
    Configuration.Provider {
    val index: ImageIndex by lazy { ImageIndex.open(this) }
    val trashRetention: TrashRetention by lazy { TrashRetention(getSharedPreferences("settings", MODE_PRIVATE)) }
    val thresholds: Thresholds by lazy { Thresholds(getSharedPreferences("settings", MODE_PRIVATE)) }
    val haptics: HapticsSetting by lazy { HapticsSetting(getSharedPreferences("settings", MODE_PRIVATE)) }
    val appearance: AppearanceSetting by lazy { AppearanceSetting(getSharedPreferences("settings", MODE_PRIVATE)) }
    val cleanTab: CleanTabSetting by lazy { CleanTabSetting(getSharedPreferences("settings", MODE_PRIVATE)) }
    val panel: PanelSetting by lazy { PanelSetting(getSharedPreferences("settings", MODE_PRIVATE)) }
    val gridColumns: GridColumnsSetting by lazy { GridColumnsSetting(getSharedPreferences("settings", MODE_PRIVATE)) }
    val reviewOrder: ReviewOrderSetting by lazy { ReviewOrderSetting(getSharedPreferences("settings", MODE_PRIVATE)) }
    val lastScan: LastScan by lazy { LastScan(getSharedPreferences("settings", MODE_PRIVATE)) }
    val imageScans: ImageScanSetting by lazy { ImageScanSetting(getSharedPreferences("settings", MODE_PRIVATE)) }
    val videoScans: VideoScanSetting by lazy { VideoScanSetting(getSharedPreferences("settings", MODE_PRIVATE)) }
    val dailyScan: DailyScanSetting by lazy { DailyScanSetting(getSharedPreferences("settings", MODE_PRIVATE)) }
    val hiddenFolders: HiddenFolderSetting by lazy { HiddenFolderSetting(getSharedPreferences("settings", MODE_PRIVATE)) }
    val notificationPreferences: NotificationPreferences by lazy {
        NotificationPreferences(getSharedPreferences("settings", MODE_PRIVATE))
    }

    /** What the trash writes to as it frees space (docs/design.md §9). */
    val spaceFreed: SpaceFreed by lazy { SpaceFreed.forDevice(this) }
    val trash: AppTrash by lazy { AppTrash.forDevice(this, retention = { trashRetention.duration }) }
    val favoritesCache: FavoritePathsCache by lazy { FavoritePathsCache(contentResolver) }

    val widgetFigures: WidgetFiguresStore by lazy {
        WidgetFiguresStore({ getSharedPreferences("widget_figures", MODE_PRIVATE) }, { lastScan }) { newReview().cleanOverviews() }.apply {
            // Here, so a worker or a widget's broadcast that starts the process has them with no activity.
            isWidgetPlaced = { isWidgetPlaced(this@AnteaterApp) }
            onFiguresChanged = { updatePlacedWidgets(this@AnteaterApp) }
        }
    }

    internal fun newReview() = Review(
        index,
        trash,
        thresholds = { thresholds.values },
        videoThresholds = { thresholds.videoValues },
        audioThresholds = { thresholds.audioValues },
        favorites = { favoritesCache.get() },
        liveFavorites = { favoritesCache.live() },
        // The locale the screen formats its date labels with (LocalConfiguration), so a week and its label agree.
        firstDayOfWeek = { WeekFields.of(resources.configuration.locales[0]).firstDayOfWeek },
        roots = { storageRoots(this) },
        shownHidden = { hiddenFolders.shown },
    )

    val crashes: Crashes by lazy { Crashes.forDevice(this) }

    /** WorkManager catches what a worker throws, so it never reaches [CrashHandler]. A cancelled worker does not come here. */
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerInitializationExceptionHandler { crashes.addFailedJob(it.throwable) }
            .setWorkerExecutionExceptionHandler { crashes.addFailedJob(it.throwable) }
            .build()

    override fun onCreate() {
        super.onCreate()
        // Opened now: a thread that is out of memory could not.
        val crashes = crashes
        CrashHandler.install { crashes.add(it) }
        // A batch a killed process left shows as running, and its job goes on with it (docs/design.md §9).
        CompressBatch.restore(this)
    }
}

/** Root directories of the mounted storage volumes (docs/design.md §4). */
fun storageRoots(context: Context): List<String> = context.getSystemService(StorageManager::class.java)?.storageVolumes.orEmpty().mapNotNull { it.directory?.path }
