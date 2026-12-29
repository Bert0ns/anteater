package io.github.bert0ns.anteater.widget

import android.annotation.SuppressLint
import android.content.SharedPreferences
import android.util.Log
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.pipeline.LastScan
import io.github.bert0ns.anteater.pipeline.ScanKind
import io.github.bert0ns.anteater.pipeline.ScanOutcome
import io.github.bert0ns.anteater.review.Overview
import io.github.bert0ns.anteater.review.cleanCategories
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class WidgetCategoryFigures(val category: Category, val count: Int, val bytes: Long)

data class WidgetMediaFigures(
    val freeableBytes: Long,
    val categories: List<WidgetCategoryFigures>,
    val hasFinishedScan: Boolean,
    val scanUnfinished: Boolean,
)

data class WidgetFigures(val byType: Map<MediaType, WidgetMediaFigures>)

/** The last Clean figures in private preferences, shared by the activity and WorkManager in the app process. */
class WidgetFiguresStore(
    private val preferences: SharedPreferences,
    private val lastScan: LastScan,
    private val readOverviews: suspend () -> Map<MediaType, Overview>,
) {
    private val lock = Mutex()
    private var writeFailed = false

    /** #785 sets this to check whether the launcher has any Anteater widget. The default skips background ranking. */
    @Volatile
    var isWidgetPlaced: suspend () -> Boolean = { false }

    /** #785 sets this to refresh the placed widgets after a changed record is on disk. Read the latest record in the callback. */
    @Volatile
    var onFiguresChanged: suspend () -> Unit = {}

    /**
     * Returns null if the record is missing or unreadable. Check All files access live with
     * `Environment.isExternalStorageManager()` before displaying figures, since access can change outside the app.
     */
    fun read(): WidgetFigures? = runCatching {
        val json = JSONObject(preferences.getString(KEY, null) ?: return null)
        WidgetFigures(
            MediaType.entries.associateWith { type ->
                val media = json.getJSONObject(type.value)
                val rows = media.getJSONArray("categories")
                WidgetMediaFigures(
                    freeableBytes = media.getLong("bytes").also { require(it >= 0) },
                    categories = List(rows.length()) { i ->
                        val row = rows.getJSONArray(i)
                        WidgetCategoryFigures(
                            Category.valueOf(row.getString(0)),
                            row.getInt(1).also { require(it > 0) },
                            row.getLong(2).also { require(it >= 0) },
                        )
                    },
                    hasFinishedScan = media.getBoolean("finished"),
                    scanUnfinished = media.getBoolean("unfinished"),
                )
            },
        )
    }.getOrNull()

    /** #785 calls this when the first widget is added, so it has figures even before the next scan or visit to Clean. */
    suspend fun refreshForFirstWidget(): Unit = refreshSafely { record(readOverviews) }

    internal suspend fun refreshForPlacedWidget(read: suspend () -> Map<MediaType, Overview> = readOverviews) = refreshSafely {
        if (isWidgetPlaced()) record(read)
    }

    /** A scan that stops keeps this state even when its worker is cancelled. It needs no ranking. */
    internal suspend fun refreshScanStateForPlacedWidget() = refreshSafely {
        if (isWidgetPlaced()) {
            val changed = lock.withLock {
                val previous = read() ?: return@withLock false
                save(previous.withScanState(lastScan.outcomes()))
            }
            if (changed) notifyChanged()
        }
    }

    /** Saves the figures Clean already read and returns the same overviews to its caller. */
    internal suspend fun record(read: suspend () -> Map<MediaType, Overview>): Map<MediaType, Overview> = withContext(Dispatchers.IO) {
        // Serialize the index read with the write. A slower read may take its snapshot after a faster one starts.
        val (overviews, changed) = lock.withLock {
            val scanState = lastScan.outcomes()
            val overviews = read()
            // A scan transition has its own refresh. Figures spanning it may predate the new scan state.
            val changed = if (scanState == lastScan.outcomes()) save(figuresOf(overviews, scanState)) else false
            overviews to changed
        }
        if (changed) notifyChanged()
        overviews
    }

    private fun figuresOf(overviews: Map<MediaType, Overview>, scanState: Map<ScanKind, ScanOutcome>) = WidgetFigures(
        overviews.mapValues { (type, overview) ->
            val outcome = scanState.getValue(type.scanKind)
            WidgetMediaFigures(
                overview.freeableBytes,
                cleanCategories(type, overview.categories).map { WidgetCategoryFigures(it.category, it.count, it.bytes) },
                hasFinishedScan = outcome.finishedAt != null,
                scanUnfinished = outcome.unfinished,
            )
        },
    )

    private val MediaType.scanKind get() = if (this == MediaType.VIDEO) ScanKind.VIDEOS else ScanKind.IMAGES

    private fun WidgetFigures.withScanState(scanState: Map<ScanKind, ScanOutcome>): WidgetFigures = WidgetFigures(
        byType.mapValues { (type, media) ->
            val outcome = scanState.getValue(type.scanKind)
            media.copy(hasFinishedScan = outcome.finishedAt != null, scanUnfinished = outcome.unfinished)
        },
    )

    // The change hook needs the commit result, which the KTX edit function discards.
    @SuppressLint("UseKtx")
    private fun save(figures: WidgetFigures): Boolean {
        if (!writeFailed && figures == read()) return false
        val json = JSONObject()
        figures.byType.forEach { (type, media) ->
            json.put(
                type.value,
                JSONObject()
                    .put("bytes", media.freeableBytes)
                    .put("finished", media.hasFinishedScan)
                    .put("unfinished", media.scanUnfinished)
                    .put("categories", JSONArray(media.categories.map { JSONArray(listOf(it.category.name, it.count, it.bytes)) })),
            )
        }
        writeFailed = !preferences.edit().putString(KEY, json.toString()).commit()
        if (writeFailed) Log.w(TAG, "Could not save widget figures")
        return !writeFailed
    }

    private suspend fun notifyChanged(): Unit = withContext(NonCancellable) {
        try {
            onFiguresChanged()
        } catch (e: Exception) {
            Log.w(TAG, "Could not update widgets", e)
        }
    }

    private suspend fun refreshSafely(refresh: suspend () -> Unit): Unit = withContext(Dispatchers.IO) {
        try {
            refresh()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Could not read widget figures", e)
        }
    }

    private companion object {
        const val KEY = "figures"
        const val TAG = "widget-figures"
    }
}
