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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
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

/**
 * The last Clean figures in private preferences, shared by the activity and WorkManager in the app process. Creating it reads
 * nothing: [openPreferences] and [openLastScan] are first called off the main thread.
 */
class WidgetFiguresStore(
    openPreferences: () -> SharedPreferences,
    openLastScan: () -> LastScan,
    private val readOverviews: suspend () -> Map<MediaType, Overview>,
) {
    private val preferences by lazy(openPreferences)
    private val lastScan by lazy(openLastScan)
    private val lock = Mutex()
    private var writeFailed = false

    /** One call to the widgets at a time, so a slow one cannot draw an older record over a newer one. Never taken inside [lock]. */
    private val notifyLock = Mutex()

    /** Outlives screens and workers: once asked for, a refresh ends even if its caller is gone. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The reader of the latest request. One that waits is replaced, so a dragged slider does not queue a ranking per step. */
    private val requests = Channel<suspend () -> Map<MediaType, Overview>>(Channel.CONFLATED)

    init {
        scope.launch { for (read in requests) refreshForPlacedWidget(read) }
    }

    /** #785 sets this to check whether the launcher has any Anteater widget. The default skips background ranking. */
    @Volatile
    var isWidgetPlaced: suspend () -> Boolean = { false }

    /** #785 sets this to refresh the placed widgets after a changed record is on disk. Read the latest record in the callback. */
    @Volatile
    var onFiguresChanged: suspend () -> Unit = {}

    /**
     * Returns null if the record is missing or unreadable. Check All files access live with
     * `Environment.isExternalStorageManager()` before displaying figures, since access can change outside the app. The first
     * call reads the disk, so make it off the main thread.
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
    suspend fun refreshForFirstWidget(): Unit = refresh { readAndSave(readOverviews).second }

    /** Asks for a refresh and returns at once. The figures are read after the call, so the last change always counts. */
    internal fun requestRefresh(read: suspend () -> Map<MediaType, Overview> = readOverviews) {
        requests.trySend(read)
    }

    /** Returns once the widgets were told, for a worker whose process may die after it. A worker that is stopped leaves at once. */
    internal suspend fun refreshForPlacedWidget(read: suspend () -> Map<MediaType, Overview> = readOverviews) = refresh {
        if (isWidgetPlaced()) readAndSave(read).second else null
    }

    /** Writes how the scans stand beside the figures already saved, without a ranking. */
    internal suspend fun refreshScanStateForPlacedWidget() = refresh {
        if (isWidgetPlaced()) lock.withLock { read()?.let { saveAndNotify(it.withScanState(lastScan.outcomes())) } } else null
    }

    /** Saves the figures Clean reads and returns them, without waiting for the widgets. */
    internal suspend fun record(read: suspend () -> Map<MediaType, Overview>): Map<MediaType, Overview> = withContext(Dispatchers.IO) { readAndSave(read).first }

    /**
     * The overviews, and the job that tells the widgets if the record changed. The lock covers the read of the index and the
     * write, since a slower read may take its snapshot after a faster one starts.
     */
    private suspend fun readAndSave(read: suspend () -> Map<MediaType, Overview>): Pair<Map<MediaType, Overview>, Job?> = lock.withLock {
        // From before the read: a scan that starts or ends during it refreshes the state itself, once it gets the lock.
        val scanState = lastScan.outcomes()
        val overviews = read()
        overviews to saveAndNotify(figuresOf(overviews, scanState))
    }

    private fun saveAndNotify(figures: WidgetFigures): Job? = if (save(figures)) scope.launch { notifyChanged() } else null

    private fun figuresOf(overviews: Map<MediaType, Overview>, scanState: Map<ScanKind, ScanOutcome>) = WidgetFigures(
        overviews.mapValues { (type, overview) ->
            val outcome = scanState.getValue(type.scanKind)
            WidgetMediaFigures(
                overview.freeableBytes,
                cleanCategories(type, overview.categories).map { WidgetCategoryFigures(it.category, it.count, it.bytes) },
                hasFinishedScan = outcome.finished,
                scanUnfinished = outcome.unfinished,
            )
        },
    )

    private val MediaType.scanKind get() = if (this == MediaType.VIDEO) ScanKind.VIDEOS else ScanKind.IMAGES

    private fun WidgetFigures.withScanState(scanState: Map<ScanKind, ScanOutcome>): WidgetFigures = WidgetFigures(
        byType.mapValues { (type, media) ->
            val outcome = scanState.getValue(type.scanKind)
            media.copy(hasFinishedScan = outcome.finished, scanUnfinished = outcome.unfinished)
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

    private suspend fun notifyChanged() {
        try {
            notifyLock.withLock { onFiguresChanged() }
        } catch (e: Exception) {
            Log.w(TAG, "Could not update widgets", e)
        }
    }

    /** Runs [refresh] and the call to the widgets it returns in [scope], so a cancel ends only the wait of the caller. */
    private suspend fun refresh(refresh: suspend () -> Job?): Unit = scope.async {
        try {
            refresh()?.join()
        } catch (e: Exception) {
            Log.w(TAG, "Could not read widget figures", e)
        } catch (e: OutOfMemoryError) {
            // Ranking a large index. The widgets keep their figures, and the next request still finds its reader.
            Log.w(TAG, "Could not read widget figures", e)
        }
        Unit
    }.await()

    private companion object {
        const val KEY = "figures"
        const val TAG = "widget-figures"
    }
}
