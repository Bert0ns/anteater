// A batch of compressions in the background: one photo or video at a time, never during a scan (docs/design.md §9).
package io.github.bert0ns.anteater.compress

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.text.format.Formatter
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.MainActivity
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.index.ImageIndex
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.ReviewState
import io.github.bert0ns.anteater.pipeline.IndexWorker
import io.github.bert0ns.anteater.pipeline.Indexing
import io.github.bert0ns.anteater.review.Review
import io.github.bert0ns.anteater.sources.FavoriteRequests
import io.github.bert0ns.anteater.trash.AppTrash
import io.github.bert0ns.anteater.ui.Destination
import io.github.bert0ns.anteater.ui.HeatLevel
import io.github.bert0ns.anteater.ui.heatOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Duration
import java.time.LocalTime
import java.util.concurrent.Executor

/** A photo's [Refusal] or a video's [VideoRefusal]. */
sealed interface CompressRefusal

/** What a batch compresses: photos at a level, or videos under a resolution cap and a frame rate cap. One kind per batch. */
sealed interface BatchKind {
    val mediaType: MediaType

    data class Photos(val level: CompressionLevel) : BatchKind {
        override val mediaType get() = MediaType.IMAGE
    }

    data class Videos(val resolution: ResolutionCap, val frameRate: FrameRateCap) : BatchKind {
        override val mediaType get() = MediaType.VIDEO
    }
}

/** What a finished batch did. */
data class BatchResult(
    val total: Int,
    val compressed: Int,
    /** How many files each refusal stopped: [Refusal]s in a batch of photos, [VideoRefusal]s in one of videos. */
    val refused: Map<CompressRefusal, Int>,
    /** The bytes the compressed files take less than their originals did. */
    val savedBytes: Long,
    /** Every original the batch moved to the trash, those a swap that failed halfway left there included: what Undo restores. */
    val originals: List<MediaRef>,
    /** The paths of the compressed files that were favourites: their copies are new MediaStore rows without the mark. */
    val favorites: List<String> = emptyList(),
    /** Whether the batch compressed photos or videos. */
    val mediaType: MediaType = MediaType.IMAGE,
) {
    /** The files a batch ended while paused, or a failure of the job itself, kept the batch from reaching. They are untouched. */
    val notReached: Int get() = total - compressed - refused.values.sum()
}

/** A batch, or the resume of a paused one, that starts after the next [at], and only while charging when [charging] is set. */
data class BatchSchedule(val at: LocalTime, val charging: Boolean)

sealed interface BatchState {
    data object Idle : BatchState

    /** Asked for while a scan runs: it starts when the scan ends. */
    data class WaitingForScan(val total: Int) : BatchState

    /** [done] of [total] photos or videos are finished. [paused] while the phone is severely hot, between two photos: a video batch does not pause. */
    data class Running(val done: Int, val total: Int, val savedBytes: Long, val paused: Boolean = false) : BatchState

    /** Paused by the user with [done] of [total] files finished: its request stays, and no job runs until Resume. */
    data class Paused(val done: Int, val total: Int, val savedBytes: Long) : BatchState

    /** Waits for the next [at], and for the charger when [charging] is set, with [done] of [total] files finished. Not busy: scans run meanwhile. */
    data class Scheduled(val at: LocalTime, val charging: Boolean, val done: Int, val total: Int, val savedBytes: Long) : BatchState

    /**
     * Kept until the next batch starts or this one is undone. Only in memory: a killed process forgets it.
     * [favoritesLost]: the user declined the request to mark the compressed favourites again, so this many lost the mark.
     */
    data class Finished(val result: BatchResult, val favoritesLost: Int = 0) : BatchState
}

/** The one batch the app runs at a time, and its state for the compress page. */
object CompressBatch {
    internal const val WORK = "compress"
    private const val KEY = "compress_batch"

    private val mutableState = MutableStateFlow<BatchState>(BatchState.Idle)
    val state: StateFlow<BatchState> = mutableState.asStateFlow()

    /**
     * A batch as the settings preferences keep it until it ends, so the job WorkManager runs again after a killed
     * process, a reboot or a stop by the system goes on with the paths [left] (docs/design.md §9). [result] is what the
     * files done so far did, in every run of the job. [current] is the original of the first path left while the job
     * compresses it, so a run after a process killed right after its swap sees the swap was done (docs/design.md §9).
     * [schedule] is set until the job scheduled for later starts.
     */
    internal data class Request(val kind: BatchKind, val left: List<String>, val result: BatchResult, val current: MediaRef? = null, val schedule: BatchSchedule? = null) {
        val done get() = result.total - left.size
    }

    /** The request the job holding the scan's lock goes through, null while no job does: a pause then shows here. */
    private var taken: Request? = null

    /**
     * Bumped by [start], [resume], [schedule], [startNow] and a scheduled job as it starts. A job keeps the run it started in, so a job paused before a Resume, that stops
     * or publishes its progress only after it, does not show the resumed batch as paused or waiting.
     */
    @Volatile
    internal var run = 0
        private set

    /**
     * What [restore] showed and the request it showed, until it knows whether a job will run the request. Cleared by
     * [start] and [resume], so WorkManager's answer to a query made before them changes nothing.
     */
    private var restored: Pair<BatchState, Request>? = null

    private val busy: Boolean get() = state.value.let { it is BatchState.WaitingForScan || it is BatchState.Running }

    /** While a batch waits or runs, a scan does not start (docs/design.md §9). A batch a killed process left counts, a paused one does not. */
    internal fun busy(context: Context): Boolean {
        show(context)
        // A worker's thread can wait for WorkManager, so a paused batch does not hold off a scan here.
        if (restored != null) settle(runCatching { WorkManager.getInstance(context).getWorkInfosForUniqueWork(WORK).get() }.getOrNull())
        return busy
    }

    /**
     * Shows the batch a killed process left: as running at once, so a scan does not start before its job takes the
     * lock again, then as paused if WorkManager holds no job that will run it. The app calls it as it starts, without
     * waiting for WorkManager, and [busy] before a worker reads the state. [answers] runs WorkManager's answer, which a test delays.
     */
    fun restore(context: Context, answers: Executor = Executor(Runnable::run)) {
        if (!show(context)) return
        val jobs = runCatching { WorkManager.getInstance(context).getWorkInfosForUniqueWork(WORK) }.getOrElse { return settle(null) }
        jobs.addListener({ settle(runCatching { jobs.get() }.getOrNull()) }, answers)
    }

    /** Shows the saved request as [shown] by its job, and returns whether it did. */
    private fun show(context: Context): Boolean = synchronized(this) {
        if (state.value != BatchState.Idle) return false
        val request = saved(context) ?: return false
        val shown = shown(request)
        restored = shown to request
        mutableState.value = shown
        true
    }

    /**
     * [jobs] is null when WorkManager could not answer. The batch then shows as paused rather than blocking scans for the
     * rest of the process: a job that is still enqueued takes the lock and shows it running again once it starts.
     */
    private fun settle(jobs: List<WorkInfo>?) = synchronized(this) {
        val (shown, request) = restored ?: return
        restored = null
        if (jobs.orEmpty().none { !it.state.isFinished } && state.value == shown) publish(request.paused())
    }

    /**
     * Compresses [paths], indexed photos or videos as [kind] says, one at a time, each once, now or as [schedule] says.
     * Returns false, and starts nothing, while another batch waits, runs, is paused or is scheduled.
     */
    fun start(context: Context, paths: List<String>, kind: BatchKind, schedule: BatchSchedule? = null): Boolean {
        restore(context)
        val distinct = paths.distinct()
        val request = Request(kind, distinct, BatchResult(distinct.size, 0, emptyMap(), 0, emptyList(), mediaType = kind.mediaType), schedule = schedule)
        synchronized(this) {
            if (busy || state.value is BatchState.Paused || state.value is BatchState.Scheduled) return false
            run++
            restored = null
            save(context, request)
            mutableState.value = shown(request)
        }
        enqueue(context, schedule)
        return true
    }

    /** Resumes the paused batch after the next time [schedule] names, instead of now. */
    fun schedule(context: Context, schedule: BatchSchedule) {
        synchronized(this) {
            if (state.value !is BatchState.Paused) return
            val request = saved(context)?.copy(schedule = schedule) ?: return
            save(context, request)
            mutableState.value = shown(request)
            run++
            restored = null
        }
        enqueue(context, schedule)
    }

    /** Runs the scheduled batch at once, in place of its job that waits. */
    fun startNow(context: Context) {
        if (unschedule(context) { it is BatchState.Scheduled }) {
            WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<CompressWorker>().build())
        }
    }

    /**
     * Drops the scheduled batch and its job. A batch with no file done goes back to idle, and one with files done, a
     * scheduled resume, ends as End batch ends it, with its result and Undo.
     */
    fun cancelSchedule(context: Context) {
        val result = synchronized(this) {
            if (state.value !is BatchState.Scheduled) return
            val request = saved(context) ?: return
            WorkManager.getInstance(context).cancelUniqueWork(WORK)
            if (request.done == 0) {
                preferences(context).edit(commit = true) { remove(KEY) }
                publish(BatchState.Idle)
                return
            }
            request.result.also { finish(context, it) }
        }
        if (result.favorites.isNotEmpty()) askFavorites(context, result)
    }

    /**
     * The job of the batch starts: a scheduled one counts as busy from now, in a run of its own so a job of an earlier run
     * cannot show its state over it. Returns the run and the request, or null once the batch ended.
     */
    internal fun starting(context: Context): Pair<Int, Request>? = synchronized(this) {
        val request = saved(context) ?: return null
        if (request.schedule == null) return run to request
        val now = request.copy(schedule = null)
        save(context, now)
        run++
        restored = null
        mutableState.value = shown(now)
        run to now
    }

    /**
     * Pauses the batch after the photo it is compressing, or in the middle of the video's encode, which Resume encodes
     * again. The files done so far stay compressed, and the request stays for [resume] or [end].
     */
    fun pause(context: Context) {
        pauseUntaken(context)
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
    }

    /** Runs the paused batch again: the job goes on with the paths left. */
    fun resume(context: Context) {
        if (unschedule(context) { it is BatchState.Paused }) enqueue(context)
    }

    /** Shows the batch in [from] as running, without a schedule its request may still hold, and returns whether it did. */
    private fun unschedule(context: Context, from: (BatchState) -> Boolean): Boolean = synchronized(this) {
        if (!from(state.value)) return false
        val request = saved(context)?.copy(schedule = null) ?: return false
        save(context, request)
        mutableState.value = shown(request)
        run++
        restored = null
        true
    }

    /** Ends the paused batch with the files done so far, and shows its result with Undo. */
    fun end(context: Context) {
        val result = synchronized(this) {
            if (state.value !is BatchState.Paused) return
            saved(context)?.result?.also { finish(context, it) } ?: return
        }
        if (result.favorites.isNotEmpty()) askFavorites(context, result)
    }

    /**
     * APPEND, since the previous worker may still be ending after it published its result or the pause. A [schedule]
     * delays the job to its next time, and needs a battery that is not low and, if it says so, the charger (docs/design.md §9).
     */
    private fun enqueue(context: Context, schedule: BatchSchedule? = null) {
        val builder = OneTimeWorkRequestBuilder<CompressWorker>()
        if (schedule != null) {
            val now = Indexing.now(context)
            builder.setInitialDelay(Duration.between(now, Indexing.nextAt(now, schedule.at)))
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).setRequiresCharging(schedule.charging).build())
        }
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, builder.build())
    }

    /**
     * Queues the request to mark the favourites of [result] again, which the activity launches when it is in front
     * (docs/design.md §9). It is dropped if the batch was undone or replaced before it is queued or launched.
     */
    internal fun askFavorites(context: Context, result: BatchResult) {
        FavoriteRequests.askAsync(context, result.favorites, { lost -> favoritesLost(result, lost) }, stillWanted = { isFinished(result) })
    }

    /**
     * Puts every original of [result] back from the trash, and its compressed copy in the trash in its place, through
     * [Review.restore]. It waits while a scan or a batch runs, since a restore rewrites rows a scan may be recording.
     * Returns the originals that stayed in the trash, because their path holds a file that is not their copy any more.
     */
    suspend fun undo(context: Context, result: BatchResult): List<MediaRef> {
        val app = context.applicationContext as AnteaterApp
        return undo(Review(app.index, app.trash), result)
    }

    internal suspend fun undo(review: Review, result: BatchResult): List<MediaRef> = IndexWorker.running.withLock {
        val restored = review.restore(result.originals).toSet()
        mutableState.update { if (it is BatchState.Finished && it.result == result) BatchState.Idle else it }
        result.originals.filterNot { it in restored }
    }

    /** How [request] shows before its job goes on with it. */
    internal fun shown(request: Request) = if (request.schedule != null) {
        BatchState.Scheduled(request.schedule.at, request.schedule.charging, request.done, request.result.total, request.result.savedBytes)
    } else if (IndexWorker.running.isLocked) {
        BatchState.WaitingForScan(request.result.total)
    } else {
        BatchState.Running(request.done, request.result.total, request.result.savedBytes)
    }

    private fun preferences(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    internal fun saved(context: Context): Request? = preferences(context).getString(KEY, null)?.let {
        runCatching { parse(JSONObject(it)) }.onFailure { e -> Log.w(CompressWorker.TAG, "Could not read the batch's request", e) }.getOrNull()
    }

    /** Committed, not applied: a process killed after a file must not lose the original it moved to the trash. */
    internal fun save(context: Context, request: Request) = preferences(context).edit(commit = true) { putString(KEY, json(request).toString()) }

    /** The request of the batch, for the job that holds the scan's lock. Null once the batch ended. */
    internal fun take(context: Context): Request? = synchronized(this) { saved(context)?.also { taken = it } }

    /** The job starts on [original], the first path left: saved before the file can change. */
    internal fun begin(context: Context, request: Request, original: MediaRef): Request = synchronized(this) {
        request.copy(current = original).also {
            save(context, it)
            taken = it
        }
    }

    /** The job is done with the first path left, which made the result [result]. */
    internal fun next(context: Context, request: Request, result: BatchResult): Request = synchronized(this) {
        Request(request.kind, request.left.drop(1), result).also {
            save(context, it)
            taken = it
        }
    }

    /**
     * The job that took the batch stopped. After a stop by the system with paths left the request stays, the batch shows
     * the files done until WorkManager runs the job again. After a pause with paths left it stays too, and shows as
     * paused. Otherwise the batch ends, and this returns its result.
     */
    internal fun stopped(context: Context, run: Int, bySystem: Boolean, byUser: Boolean): BatchResult? = synchronized(this) {
        val request = taken ?: return null
        taken = null
        // A job of an earlier run leaves the state to the resumed one.
        val current = run == this.run
        when {
            // A stop during the last file leaves nothing for a run again, so the batch ends.
            bySystem && request.left.isNotEmpty() -> if (current) publish(BatchState.Running(request.done, request.result.total, request.result.savedBytes))
            byUser && request.left.isNotEmpty() -> if (current) publish(request.paused())
            else -> return request.result.also { finish(context, it) }
        }
        null
    }

    /** Shows the batch as paused, unless a job took it, which shows it once it stops, or it was resumed or started again since [run]. */
    internal fun pauseUntaken(context: Context, run: Int = this.run) = synchronized(this) {
        if (taken == null && run == this.run) saved(context)?.let { publish(it.paused()) }
    }

    private fun Request.paused() = BatchState.Paused(done, result.total, result.savedBytes)

    private fun finish(context: Context, result: BatchResult) {
        preferences(context).edit(commit = true) { remove(KEY) }
        publish(BatchState.Finished(result))
    }

    internal fun publish(state: BatchState) {
        mutableState.value = state
    }

    /** Publishes the progress of a job of [run], and returns whether it did: not once a Resume or a new batch replaced it. */
    internal fun publish(state: BatchState, run: Int): Boolean = synchronized(this) {
        (run == this.run).also { if (it) publish(state) }
    }

    /** The result is still the one on show, so its favourites are still worth a request. */
    internal fun isFinished(result: BatchResult) = state.value.let { it is BatchState.Finished && it.result == result }

    /** The user answered the request to mark the favourites of [result] again, and [lost] stayed without the mark. */
    internal fun favoritesLost(result: BatchResult, lost: Int) = mutableState.update {
        if (it is BatchState.Finished && it.result == result) it.copy(favoritesLost = lost) else it
    }

    /** For tests: the state is process-wide. */
    internal fun reset() = synchronized(this) {
        taken = null
        restored = null
        mutableState.value = BatchState.Idle
    }

    private fun json(request: Request): JSONObject {
        val result = request.result
        return JSONObject().apply {
            when (val kind = request.kind) {
                is BatchKind.Photos -> put("level", kind.level.name)
                is BatchKind.Videos -> put("resolution", kind.resolution.name).put("frame_rate", kind.frameRate.name)
            }
            put("left", JSONArray(request.left))
            put("total", result.total)
            put("compressed", result.compressed)
            put("refused", JSONObject(result.refused.mapKeys { (it.key as Enum<*>).name }))
            put("saved_bytes", result.savedBytes)
            put("originals", JSONArray(result.originals.map(::ref)))
            put("favorites", JSONArray(result.favorites))
            request.current?.let { put("current", ref(it)) }
            request.schedule?.let { put("schedule_at", it.at.toString()).put("schedule_charging", it.charging) }
        }
    }

    private fun parse(json: JSONObject): Request {
        val kind = if (json.has("level")) {
            BatchKind.Photos(CompressionLevel.valueOf(json.getString("level")))
        } else {
            BatchKind.Videos(ResolutionCap.valueOf(json.getString("resolution")), FrameRateCap.valueOf(json.getString("frame_rate")))
        }
        fun strings(key: String) = json.getJSONArray(key).let { a -> List(a.length()) { a.getString(it) } }
        val refused = json.getJSONObject("refused")
        val originals = json.getJSONArray("originals")
        val result = BatchResult(
            json.getInt("total"),
            json.getInt("compressed"),
            refused.keys().asSequence().associate { (if (kind is BatchKind.Photos) Refusal.valueOf(it) else VideoRefusal.valueOf(it)) to refused.getInt(it) },
            json.getLong("saved_bytes"),
            List(originals.length()) { ref(originals.getJSONArray(it)) },
            strings("favorites"),
            kind.mediaType,
        )
        val schedule = json.optString("schedule_at").takeIf { it.isNotEmpty() }?.let { BatchSchedule(LocalTime.parse(it), json.optBoolean("schedule_charging")) }
        return Request(kind, strings("left"), result, json.optJSONArray("current")?.let(::ref), schedule)
    }

    private fun ref(it: MediaRef) = JSONArray(listOf(it.path, it.size, it.mtimeNs, it.mediaType.name))

    private fun ref(o: JSONArray) = MediaRef(o.getString(0), o.getLong(1), o.getLong(2), MediaType.valueOf(o.getString(3)))
}

/**
 * Runs the batch [CompressBatch.start] asked for, in the foreground with a notification. It holds the scan's lock for
 * the whole batch, so it waits for a running scan and a scan does not start under it.
 */
open class CompressWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    private val app get() = applicationContext as AnteaterApp
    protected open val index: ImageIndex get() = app.index
    protected open val trash: AppTrash get() = app.trash
    private val compressor by lazy { Compressor.forDevice(applicationContext, trash, index) }
    private val videoCompressor by lazy { VideoCompressor.forDevice(applicationContext, trash, index) }

    /** How long a pause for the heat waits before it reads the heat again, at least the 10 s the headroom needs. */
    protected open val coolDownMs = 10_000L

    private var isForeground = false

    /** The [CompressBatch.run] the job started in. */
    private var run = 0
    private var headroom: Float? = null

    override suspend fun doWork(): Result {
        val (startedIn, asked) = CompressBatch.starting(applicationContext) ?: return Result.success()
        run = startedIn
        try {
            try {
                setForegroundInfo(foregroundInfo(CompressBatch.shown(asked)))
                isForeground = true
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Foreground service start refused, continuing in background", e)
            }
            if (!IndexWorker.running.tryLock()) {
                publish(BatchState.WaitingForScan(asked.result.total))
                IndexWorker.running.lock()
            }
        } catch (e: CancellationException) {
            // Paused from the notification while it waited for a scan: no job took the batch, so it shows as paused here.
            cancelNotification()
            if (!stoppedBySystem) CompressBatch.pauseUntaken(applicationContext, run)
            throw e
        }
        try {
            // Read again under the lock: an earlier run of the job may have ended the batch meanwhile.
            var request = CompressBatch.take(applicationContext) ?: return Result.success()
            val images = index.images()
            withContext(Dispatchers.IO) {
                runCatching { trash.discardCopiesIn(images.mapNotNullTo(HashSet()) { File(it.path).parentFile }) }
                    .onFailure { Log.w(TAG, "Could not sweep the copies of killed compressions", it) }
            }
            val byPath = images.associateBy { it.path }
            val total = request.result.total
            while (request.left.isNotEmpty()) {
                // Not for videos: Android throttles the encoder on its own (§9).
                while (request.kind is BatchKind.Photos && heat() == HeatLevel.SEVERE) {
                    publish(BatchState.Running(request.done, total, request.result.savedBytes, paused = true))
                    delay(coolDownMs)
                }
                currentCoroutineContext().ensureActive()
                publish(BatchState.Running(request.done, total, request.result.savedBytes))
                val result = request.result
                val kind = request.kind
                // An earlier run was killed during this file. If its swap went through, the file at the path is the
                // copy, which the index may hold already: compressing it again would trash the first copy instead.
                val swapped = request.current?.takeIf { it.path == request.left.first() }?.let { original -> swappedBefore(original, result, kind) }
                if (swapped != null) {
                    request = CompressBatch.next(applicationContext, request, swapped)
                    continue
                }
                val image = byPath[request.left.first()]
                val counted = if (image == null) {
                    // The index does not hold it, so there is no size and mtime to check the file against.
                    result.refused(if (kind is BatchKind.Videos) VideoRefusal.CHANGED else Refusal.FAILED)
                } else {
                    request = CompressBatch.begin(applicationContext, request, image)
                    when (kind) {
                        is BatchKind.Photos -> {
                            // A pause lets the photo finish, and coming back from the compressor would then throw its
                            // outcome away, original and all: it is counted and saved before the pause can surface.
                            request = withContext(NonCancellable) {
                                val photo = when (val outcome = compress(image, kind.level)) {
                                    is Compression.Done -> result.compressed(image, outcome.copy, outcome.favorite)
                                    is Compression.Refused -> result.refused(outcome.reason, image)
                                }
                                CompressBatch.next(applicationContext, request, photo)
                            }
                            continue
                        }
                        is BatchKind.Videos -> {
                            var swapped: VideoCompression? = null
                            val outcome = try {
                                compressVideo(image, kind.resolution, kind.frameRate) { swapped = it }
                            } catch (e: CancellationException) {
                                // A pause during the swap lets it finish and throws its outcome away: its original is in the trash, for Undo.
                                swapped?.let { CompressBatch.next(applicationContext, request, result.counted(image, it)) }
                                throw e
                            }
                            result.counted(image, outcome)
                        }
                    }
                }
                request = CompressBatch.next(applicationContext, request, counted)
            }
        } finally {
            // Before the result: once it is out, the next batch can start and post its own notification under this id.
            cancelNotification()
            // After a stop by the system the batch is kept, and WorkManager runs the job again. After a pause it is kept for Resume.
            CompressBatch.stopped(applicationContext, run, stoppedBySystem, pausedByUser)?.let {
                // After the result, so the page that shows it can say a declined request. Returns at once: the scan wait is not the worker's.
                if (it.favorites.isNotEmpty()) askFavorites(it)
            }
            IndexWorker.running.unlock()
        }
        return Result.success()
    }

    /**
     * What a swap an earlier run did on [original] before it was killed made of [result], or null if it did not do it, so
     * the file goes through the job as usual. A smaller file at the path is the copy: a swap keeps the mtime, and a copy
     * is always smaller. Nothing at the path is a swap that stopped halfway, or a file deleted since: the original is not
     * added for Undo, since the trash may not hold it, and a halfway swap's original stays on the trash screen. Its row
     * is marked trashed, as the swap marks it, so the compress page does not list a missing file.
     */
    private suspend fun swappedBefore(original: MediaRef, result: BatchResult, kind: BatchKind): BatchResult? {
        val file = File(original.path)
        return when {
            !file.exists() -> {
                runCatching { index.setReviewState(original.path, ReviewState.TRASHED) }
                result.refused(if (kind is BatchKind.Videos) VideoRefusal.CHANGED else Refusal.FAILED)
            }
            file.length() < original.size -> result.compressed(original, original.copy(size = file.length()), favorite = false)
            else -> null
        }
    }

    // WorkManager keeps the stop reason on every API level and gives its own cancel CANCELLED_BY_APP. Only the system's
    // reasons need API 31: below it a stop by the system reads as unknown, which counts as one here.
    @get:SuppressLint("NewApi")
    private val stoppedBySystem get() = isStopped && stopReason != WorkInfo.STOP_REASON_CANCELLED_BY_APP

    /** The user paused the batch: the page's Pause and the notification's are both WorkManager's cancel. */
    @get:SuppressLint("NewApi")
    private val pausedByUser get() = isStopped && stopReason == WorkInfo.STOP_REASON_CANCELLED_BY_APP

    private fun cancelNotification() = applicationContext.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)

    /** [CompressBatch.askFavorites], which a test replaces. */
    protected open fun askFavorites(result: BatchResult) = CompressBatch.askFavorites(applicationContext, result)

    /** Not cancellable, so a pause lets the photo it is on finish. */
    protected open suspend fun compress(image: MediaRef, level: CompressionLevel): Compression = compressor.compress(image, level)

    /** Cancellable in the encode, so a pause or the `mediaProcessing` timeout stops the video it is on. Not in the swap, whose outcome [onSwap] gets. */
    protected open suspend fun compressVideo(video: MediaRef, resolution: ResolutionCap, frameRate: FrameRateCap, onSwap: (VideoCompression) -> Unit): VideoCompression = videoCompressor.compress(video, resolution, frameRate, onSwap)

    /** The worse of the thermal status and the headroom, as the scan's heat line reads them (docs/design.md §4). */
    protected open fun heat(): HeatLevel? {
        val power = applicationContext.getSystemService(PowerManager::class.java)
        // NaN when read again within 10 seconds: the last good reading stays.
        power.getThermalHeadroom(0).takeIf { it > 0 }?.let { headroom = it }
        return heatOf(power.currentThermalStatus, headroom)?.level
    }

    protected open suspend fun setForegroundInfo(info: ForegroundInfo) = setForeground(info)

    private suspend fun publish(state: BatchState) {
        // A job of an earlier run leaves the state, and the notification, to the resumed one.
        if (!CompressBatch.publish(state, run) || !isForeground) return
        // A stop that came meanwhile has had the notification removed: posting now would bring it back.
        currentCoroutineContext().ensureActive()
        applicationContext.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, foregroundInfo(state).notification)
    }

    override suspend fun getForegroundInfo() = foregroundInfo(BatchState.Running(0, 0, 0))

    private fun foregroundInfo(state: BatchState): ForegroundInfo {
        val context = applicationContext
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.compress_channel), NotificationManager.IMPORTANCE_LOW))
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(MainActivity.opening(context, Destination.Compress))
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, context.getString(R.string.compress_pause), WorkManager.getInstance(context).createCancelPendingIntent(id))
        if (state is BatchState.Running) {
            val saved = context.getString(R.string.compress_saved, Formatter.formatShortFileSize(context, state.savedBytes))
            builder.setContentTitle(context.getString(R.string.compress_progress, minOf(state.done + 1, state.total), state.total))
                .setContentText(if (state.paused) context.getString(R.string.compress_paused, saved) else saved)
                .setProgress(state.total, state.done, false)
        } else {
            builder.setContentTitle(context.getString(R.string.compress_waiting))
        }
        // Media processing has a time budget of its own from API 35, so a long batch does not use up the scan's dataSync one.
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        return ForegroundInfo(NOTIFICATION_ID, builder.build(), type)
    }

    internal companion object {
        const val TAG = "compress"
        const val CHANNEL = "compress"
        const val NOTIFICATION_ID = 2
    }
}

private fun BatchResult.compressed(original: MediaRef, smaller: MediaRef, favorite: Boolean) = copy(
    compressed = compressed + 1,
    savedBytes = savedBytes + original.size - smaller.size,
    originals = originals + original,
    favorites = if (favorite) favorites + original.path else favorites,
)

/** [original] goes in the originals when the refusal left it in the trash. Null for a path the index does not hold. */
private fun BatchResult.refused(reason: CompressRefusal, original: MediaRef? = null) = copy(
    refused = refused + (reason to (refused[reason] ?: 0) + 1),
    originals = if (original != null && (reason == Refusal.LEFT_IN_TRASH || reason == VideoRefusal.LEFT_IN_TRASH)) originals + original else originals,
)

private fun BatchResult.counted(video: MediaRef, outcome: VideoCompression) = when (outcome) {
    is VideoCompression.Done -> compressed(video, outcome.copy, outcome.favorite)
    is VideoCompression.Refused -> refused(outcome.reason, video)
}
