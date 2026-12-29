// A batch of compressions in the background: one photo or video at a time, never during a scan (docs/design.md §9).
package io.github.bert0ns.anteater.compress

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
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
import androidx.work.WorkQuery
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.common.util.concurrent.ListenableFuture
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.MainActivity
import io.github.bert0ns.anteater.NotificationTap
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.index.ImageIndex
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.PHOTOS_AND_VIDEOS
import io.github.bert0ns.anteater.model.ReviewState
import io.github.bert0ns.anteater.pipeline.IndexWorker
import io.github.bert0ns.anteater.pipeline.Indexing
import io.github.bert0ns.anteater.review.Review
import io.github.bert0ns.anteater.sources.FavoriteRequests
import io.github.bert0ns.anteater.trash.AppTrash
import io.github.bert0ns.anteater.ui.HeatLevel
import io.github.bert0ns.anteater.ui.heatOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
import java.util.Collections
import java.util.IdentityHashMap
import java.util.UUID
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
    /** Asked for while a scan runs: it starts when the scan ends. */
    data class WaitingForScan(val total: Int) : BatchState

    /** Waits for the batches before it in the queue, which the same job runs first (#580). Busy, as a running batch is. */
    data class Queued(val done: Int, val total: Int, val savedBytes: Long) : BatchState

    /** [done] of [total] photos or videos are finished. [paused] while the phone is severely hot, between two photos: a video batch does not pause. */
    data class Running(val done: Int, val total: Int, val savedBytes: Long, val paused: Boolean = false) : BatchState

    /** Paused by the user with [done] of [total] files finished: its request stays, and no job runs it until Resume. */
    data class Paused(val done: Int, val total: Int, val savedBytes: Long) : BatchState

    /** Waits for the next [at], and for the charger when [charging] is set, with [done] of [total] files finished. Not busy: scans run meanwhile. */
    data class Scheduled(val at: LocalTime, val charging: Boolean, val done: Int, val total: Int, val savedBytes: Long) : BatchState

    /**
     * Kept until the user closes it or undoes it. Only in memory: a killed process forgets it.
     * [favoritesLost]: the user declined the request to mark the compressed favourites again, so this many lost the mark.
     */
    data class Finished(val result: BatchResult, val favoritesLost: Int = 0) : BatchState

    /** A scan does not start under it (docs/design.md §9): it runs, waits for the scan, or waits for the batches before it. */
    val busy: Boolean get() = this is WaitingForScan || this is Running || this is Queued
}

/** One batch of the queue (#580), as the compress page shows it. Its [id] stays the same from its start to its result. */
data class Batch(val id: Long, val mediaType: MediaType, val state: BatchState)

/** Whether a batch of the queue keeps a scan from starting. */
val List<Batch>.busy: Boolean get() = any { it.state.busy }

/**
 * The queue of batches (docs/design.md §9, #580), and their state for the compress page. One job, the unique work [WORK],
 * runs the batches that are neither paused nor scheduled, one after the other in the order they were asked for, holding
 * the scan's lock for all of them. A scheduled batch has a wake-up of its own ([CompressAlarm]), which adds it to the job.
 */
object CompressBatch {
    internal const val WORK = "compress"

    /** The unique work, and the tag, of the wake-up of a scheduled batch, followed by its id. */
    internal const val WAKE = "compress-at-"

    /** The input of a wake-up: the id of its batch. */
    internal const val BATCH = "batch"
    private const val KEY = "compress_batches"

    /** The one request of the app before the queue, which [requests] moves into it. */
    private const val LEGACY_KEY = "compress_batch"

    private val mutableState = MutableStateFlow<List<Batch>>(emptyList())

    /** Every batch, by id, which is the order they were asked for. */
    val state: StateFlow<List<Batch>> = mutableState.asStateFlow()

    /**
     * A batch as the settings preferences keep it until it ends, so the job WorkManager runs again after a killed
     * process, a reboot or a stop by the system goes on with the paths [left] (docs/design.md §9). [result] is what the
     * files done so far did, in every run of the job. [current] is the original of the first path left while the job
     * compresses it, so a run after a process killed right after its swap sees the swap was done (docs/design.md §9).
     * [schedule] is set until its wake-up comes, and [paused] while the user has it paused.
     */
    internal data class Request(
        val id: Long,
        val kind: BatchKind,
        val left: List<String>,
        val result: BatchResult,
        val current: MediaRef? = null,
        val schedule: BatchSchedule? = null,
        val paused: Boolean = false,
    ) {
        val done get() = result.total - left.size

        /** The job runs it, now or after the batches before it. */
        val ready get() = schedule == null && !paused
    }

    /** The requests, in the order they were asked for, null until read from the preferences. */
    private var requests: List<Request>? = null

    /** The results on show, until the user closes or undoes them. */
    private val finished = mutableListOf<Batch>()

    /** The results asked to be undone, by identity: a later batch of the same files can read the same. */
    private val undone: MutableSet<BatchResult> = Collections.newSetFromMap(IdentityHashMap())

    /** The batch the job goes through, null while it goes through none. */
    private var taken: Long? = null

    /** The jobs that wait for the scan's lock, and the one that holds it, by WorkManager id: a cancelled job that ends late changes nothing of the next one's. */
    private val waiting = HashSet<UUID>()
    private var holder: UUID? = null

    /** The batch in progress waits for the phone to cool down. */
    private var hot = false

    /** WorkManager's answer at app start to whether a job will run the ready batches and the wake-ups are still there, until it is read. */
    private var restoring: ListenableFuture<List<WorkInfo>>? = null

    /** The requests as they were when [restoring] was asked for: the answer only settles those that have not changed since. */
    private var snapshot: List<Request> = emptyList()

    /** Bumped by every enqueue of the job, so an answer asked for before one does not take the job for gone. */
    private var enqueues = 0
    private var enqueuesAtQuery = 0

    /** The batch the job is on, which a pause from the page cancels without stopping the job. */
    private var batchJob: Job? = null

    /** The jobs the page cancelled while they waited for the lock with no batch left to run: their stop is no pause from the notification. */
    private val dropped = HashSet<UUID>()

    private fun requests(context: Context): List<Request> = requests ?: load(context).also { requests = it }

    private fun find(context: Context, id: Long) = requests(context).firstOrNull { it.id == id }

    /** While a batch waits, runs or waits its turn, a scan does not start (docs/design.md §9). A batch a killed process left counts, a paused one does not. */
    internal fun busy(context: Context): Boolean {
        restore(context)
        // A worker's thread can wait for WorkManager, so a paused batch does not hold off a scan here.
        restoring?.let { settle(it, runCatching { it.get() }.getOrNull()) }
        return state.value.busy
    }

    /**
     * Shows the batches a killed process left: the ones the job would run as running at once, so a scan does not start
     * before the job takes the lock again, then as paused if WorkManager holds no job, and a scheduled one as paused if its
     * wake-up is gone. The app calls it as it starts, without waiting for WorkManager, and [busy] before a worker reads the
     * state. [answers] runs WorkManager's answer, which a test delays.
     */
    fun restore(context: Context, answers: Executor = Executor(Runnable::run)) {
        val query = synchronized(this) {
            if (requests != null) return
            val saved = requests(context)
            render()
            if (saved.isEmpty()) return
            snapshot = saved
            enqueuesAtQuery = enqueues
            val names = listOf(WORK) + saved.filter { it.schedule != null }.map { WAKE + it.id }
            runCatching { WorkManager.getInstance(context).getWorkInfos(WorkQuery.fromUniqueWorkNames(names)) }.getOrNull().also { restoring = it }
        }
        if (query == null) return settle(null, null)
        query.addListener({ settle(query, runCatching { query.get() }.getOrNull()) }, answers)
    }

    /** [jobs] is null when WorkManager could not answer: the batches then show as paused rather than block scans for the rest of the process. */
    private fun settle(query: ListenableFuture<List<WorkInfo>>?, jobs: List<WorkInfo>?): Unit = synchronized(this) {
        if (restoring != query) return
        restoring = null
        val live = jobs.orEmpty().filterNot { it.state.isFinished }.flatMapTo(HashSet()) { it.tags }
        // A job asked for after the query is one the answer cannot know of.
        val job = CompressWorker::class.java.name in live || enqueues != enqueuesAtQuery
        val now = requests.orEmpty().map {
            when {
                // Started, resumed, scheduled or woken since the query: the answer is out of date for it.
                it !in snapshot -> it
                it.schedule != null && WAKE + it.id !in live -> it.copy(schedule = null, paused = true)
                it.ready && !job -> it.copy(paused = true)
                else -> it
            }
        }
        if (now != requests) save(context = null, now)
        render()
    }

    /**
     * Adds a batch of [paths], indexed photos or videos as [kind] says, to the queue: the job runs it after the batches
     * before it, or after the next time [schedule] names. A path another batch still holds is left out of this one.
     * Returns false, and adds nothing, when no path is left.
     */
    fun start(context: Context, paths: List<String>, kind: BatchKind, schedule: BatchSchedule? = null): Boolean {
        restore(context)
        val id = synchronized(this) {
            val held = requests(context).flatMapTo(HashSet()) { it.left }
            val distinct = paths.distinct().filterNot { it in held }
            if (distinct.isEmpty()) return false
            val id = (requests(context).map { it.id } + finished.map { it.id }).maxOrNull()?.plus(1) ?: 1
            val request = Request(id, kind, distinct, BatchResult(distinct.size, 0, emptyMap(), 0, emptyList(), mediaType = kind.mediaType), schedule = schedule)
            save(context, requests(context) + request)
            render()
            id
        }
        if (schedule != null) wake(context, id, schedule) else enqueue(context)
        return true
    }

    /** Resumes the paused batch [id] after the next time [schedule] names, instead of now. */
    fun schedule(context: Context, id: Long, schedule: BatchSchedule) {
        synchronized(this) {
            val request = find(context, id)?.takeIf { it.paused && it.id != taken } ?: return
            replace(context, request.copy(schedule = schedule, paused = false))
        }
        wake(context, id, schedule)
    }

    /** Adds the scheduled batch [id] to the job at once, in place of its wake-up. */
    fun startNow(context: Context, id: Long) {
        synchronized(this) {
            val request = find(context, id)?.takeIf { it.schedule != null } ?: return
            replace(context, request.copy(schedule = null))
        }
        WorkManager.getInstance(context).cancelUniqueWork(WAKE + id)
        enqueue(context)
    }

    /** The wake-up of the scheduled batch [id] came: the job runs it after the batches before it. */
    internal fun due(context: Context, id: Long) {
        synchronized(this) {
            val request = find(context, id)?.takeIf { it.schedule != null } ?: return
            replace(context, request.copy(schedule = null))
        }
        enqueue(context)
    }

    /**
     * Drops the scheduled batch [id] and its wake-up. A batch with no file done goes, and one with files done, a scheduled
     * resume, ends as End batch ends it, with its result and Undo.
     */
    fun cancelSchedule(context: Context, id: Long) {
        val result = synchronized(this) {
            val request = find(context, id)?.takeIf { it.schedule != null } ?: return
            WorkManager.getInstance(context).cancelUniqueWork(WAKE + id)
            if (request.done == 0) {
                save(context, requests(context) - request)
                render()
                return
            }
            finish(context, request)
        }
        if (result.favorites.isNotEmpty()) askFavorites(context, result)
    }

    /**
     * Pauses the batch [id]: after the photo the job is compressing, or in the middle of the video's encode, which Resume
     * encodes again, when the job is on it. The files done so far stay compressed, the request stays for [resume] or
     * [end], and the job goes on with the batches after it. A batch that waits its turn just stays out of the job. A job
     * that waits for the scan's lock with no batch left to run is cancelled, so it does not hold a notification meanwhile.
     */
    fun pause(context: Context, id: Long) {
        val drop = synchronized(this) {
            val request = find(context, id)?.takeIf { it.ready } ?: return
            replace(context, request.copy(paused = true))
            // Only the batch's own work: the job goes on with the next batch.
            if (taken == id) batchJob?.cancel()
            if (holder != null || requests(context).any { it.ready }) return
            waiting.toList().also { dropped += it }
        }
        drop.forEach { WorkManager.getInstance(context).cancelWorkById(it) }
    }

    /** Runs the paused batch [id] again: the job goes on with its paths left, after the batches before it. */
    fun resume(context: Context, id: Long) {
        synchronized(this) {
            val request = find(context, id)?.takeIf { it.paused && it.id != taken } ?: return
            replace(context, request.copy(paused = false))
        }
        enqueue(context)
    }

    /** Ends the paused batch [id] with the files done so far, and shows its result with Undo. */
    fun end(context: Context, id: Long) {
        val result = synchronized(this) {
            val request = find(context, id)?.takeIf { it.paused && it.id != taken } ?: return
            finish(context, request)
        }
        if (result.favorites.isNotEmpty()) askFavorites(context, result)
    }

    /** Closes the result of the batch [id]. */
    fun dismiss(id: Long) = synchronized(this) {
        finished.removeAll { it.id == id }
        render()
    }

    /** The job will run a batch: there is one that is neither paused nor scheduled. */
    internal fun starting(context: Context): Boolean = synchronized(this) { requests(context).any { it.ready } }

    /**
     * The job [job] waits for the scan's lock, or returns false, and waits for nothing, when no batch is left for it to
     * run: one the page paused before the job could be told apart from the others.
     */
    internal fun waiting(context: Context, job: UUID): Boolean = synchronized(this) {
        if (requests(context).none { it.ready }) return false
        waiting += job
        render()
        true
    }

    /** A job let go of the scan's lock, which a batch left for the job's next run no longer waits for. */
    internal fun unlocked() = synchronized(this) { render() }

    /** The job runs the batch [id] in [work], which a pause from the page cancels. */
    internal fun track(context: Context, id: Long, work: Job) = synchronized(this) {
        batchJob = work
        if (find(context, id)?.paused == true) work.cancel()
    }

    /**
     * The page paused the batch [id] the job was on, which stays for Resume: the job goes on with the next one. A pause
     * that came during the last file ends the batch, since nothing is left for Resume, and this returns its result.
     */
    internal fun left(context: Context, id: Long): BatchResult? = synchronized(this) {
        taken = null
        batchJob = null
        hot = false
        val request = find(context, id)
        if (request != null && request.left.isEmpty()) return finish(context, request)
        render()
        null
    }

    /** The job [job] holds the scan's lock. */
    internal fun holding(job: UUID) = synchronized(this) {
        waiting -= job
        holder = job
        render()
    }

    /** How the batch the job starts with shows, for its notification. */
    internal fun firstShown(context: Context): BatchState? = synchronized(this) { requests(context).firstOrNull { it.ready }?.let(::shown) }

    /** The next batch for the job that holds the scan's lock, the first that is neither paused nor scheduled. Null once none is. */
    internal fun take(context: Context): Request? = synchronized(this) {
        hot = false
        requests(context).firstOrNull { it.ready }.also {
            taken = it?.id
            render()
        }
    }

    /** The job waits for the phone to cool down, or goes on. */
    internal fun hot(on: Boolean): Unit = synchronized(this) {
        if (hot == on) return
        hot = on
        render()
    }

    /** The job starts on [original], the first path left: saved before the file can change. */
    internal fun begin(context: Context, request: Request, original: MediaRef): Request = synchronized(this) {
        request.copy(current = original).also { update(context, it) }
    }

    /** The job is done with the first path left, which made the result [result]. */
    internal fun next(context: Context, request: Request, result: BatchResult): Request = synchronized(this) {
        request.copy(left = request.left.drop(1), result = result, current = null).also { update(context, it) }
    }

    /** The job went through every path of [request]: the batch ends, and this returns its result. */
    internal fun completed(context: Context, request: Request): BatchResult = synchronized(this) {
        taken = null
        batchJob = null
        hot = false
        finish(context, find(context, request.id) ?: request)
    }

    /** Saves the progress of the job's [request], and keeps the pause or schedule the page gave it meanwhile. */
    private fun update(context: Context, request: Request) {
        val saved = find(context, request.id) ?: return
        replace(context, saved.copy(left = request.left, result = request.result, current = request.current))
    }

    /**
     * The job stopped. After a stop by the system the batches stay, and WorkManager runs the job again. A cancel of the
     * job is the notification's Pause, which pauses every batch the job would have run, unless the page cancelled it as
     * it waited with nothing to run. A stop during the last file of a batch, or a failure of the job, ends the batch it
     * was on, and this returns its result.
     */
    internal fun stopped(context: Context, job: UUID, bySystem: Boolean, byUser: Boolean): BatchResult? {
        var again = false
        val result = synchronized(this) {
            waiting -= job
            val fromNotification = byUser && !dropped.remove(job)
            if (fromNotification) save(context, requests(context).map { if (it.ready) it.copy(paused = true) else it })
            val request = if (holder == job) taken?.let { find(context, it) } else null
            if (holder == job) {
                holder = null
                taken = null
                batchJob = null
                hot = false
            }
            val result = when {
                request == null -> null
                request.left.isEmpty() -> finish(context, request)
                bySystem || byUser -> null
                else -> finish(context, request)
            }
            // A failure, or a cancel by the page that a new batch came after, leaves the batches ready to another job.
            again = !bySystem && !fromNotification && requests(context).any { it.ready }
            render()
            result
        }
        if (again) enqueue(context)
        return result
    }

    /**
     * APPEND, since the previous job may still be ending after its last batch or a pause: a job that finds nothing to
     * run returns at once.
     */
    private fun enqueue(context: Context) {
        synchronized(this) { enqueues++ }
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, OneTimeWorkRequestBuilder<CompressWorker>().addTag(WORK).build())
    }

    /** Wakes the batch [id] after the next time [schedule] names, with a battery that is not low and, if it says so, the charger (docs/design.md §9). */
    private fun wake(context: Context, id: Long, schedule: BatchSchedule) {
        val now = Indexing.now(context)
        val request = OneTimeWorkRequestBuilder<CompressAlarm>()
            .setInputData(workDataOf(BATCH to id))
            .setInitialDelay(Duration.between(now, Indexing.nextAt(now, schedule.at)))
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).setRequiresCharging(schedule.charging).build())
            .addTag(WAKE + id)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WAKE + id, ExistingWorkPolicy.REPLACE, request)
    }

    /**
     * Queues the request to mark the favourites of [result] again, which the activity launches when it is in front
     * (docs/design.md §9). It is dropped if the batch was undone or closed before it is queued or launched.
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
        return try {
            undo(Review(app.index, app.trash), result)
        } finally {
            app.widgetFigures.requestRefresh()
        }
    }

    internal suspend fun undo(review: Review, result: BatchResult): List<MediaRef> {
        // Once: a second page's button, tapped while the first waits, would find nothing to restore and report every original as stayed.
        if (!synchronized(this) { undone.add(result) }) return emptyList()
        var ended = false
        try {
            return IndexWorker.running.withLock {
                val restored = review.restore(result.originals).toSet()
                synchronized(this) {
                    finished.removeAll { (it.state as BatchState.Finished).result == result }
                    render()
                }
                ended = true
                result.originals.filterNot { it in restored }
            }
        } finally {
            if (!ended) synchronized(this) { undone.remove(result) }
        }
    }

    /** How [request] shows. */
    private fun shown(request: Request): BatchState = when {
        // Until the job stops: a pause shows once the photo in progress is done.
        request.id == taken -> BatchState.Running(request.done, request.result.total, request.result.savedBytes, paused = hot)
        request.schedule != null -> BatchState.Scheduled(request.schedule.at, request.schedule.charging, request.done, request.result.total, request.result.savedBytes)
        request.paused -> request.pausedState()
        taken != null || request.id != requests.orEmpty().firstOrNull { it.ready }?.id -> BatchState.Queued(request.done, request.result.total, request.result.savedBytes)
        holder == null && (waiting.isNotEmpty() || IndexWorker.running.isLocked) -> BatchState.WaitingForScan(request.result.total)
        else -> BatchState.Running(request.done, request.result.total, request.result.savedBytes)
    }

    private fun Request.pausedState() = BatchState.Paused(done, result.total, result.savedBytes)

    private fun render() {
        mutableState.value = (requests.orEmpty().map { Batch(it.id, it.kind.mediaType, shown(it)) } + finished).sortedBy { it.id }
    }

    private fun replace(context: Context, request: Request) {
        save(context, requests(context).map { if (it.id == request.id) request else it })
        render()
    }

    private fun finish(context: Context, request: Request): BatchResult {
        save(context, requests(context).filterNot { it.id == request.id })
        finished += Batch(request.id, request.kind.mediaType, BatchState.Finished(request.result))
        render()
        return request.result
    }

    private var preferences: SharedPreferences? = null

    private fun preferences(context: Context) = preferences ?: context.getSharedPreferences("settings", Context.MODE_PRIVATE).also { preferences = it }

    /** The queue as the preferences keep it, with the request from before the queue moved into it. */
    private fun load(context: Context): List<Request> {
        val preferences = preferences(context)
        preferences.getString(LEGACY_KEY, null)?.let { legacy ->
            val request = runCatching { parse(JSONObject(legacy), id = 1) }.onFailure { Log.w(CompressWorker.TAG, "Could not read the batch's request", it) }.getOrNull()
            preferences.edit(commit = true) {
                remove(LEGACY_KEY)
                if (request != null) putString(KEY, JSONArray(listOf(json(request))).toString())
            }
            // Its job was a delayed `compress`, which would run the queue at its time: a wake-up takes its place.
            request?.schedule?.let { schedule ->
                runCatching {
                    WorkManager.getInstance(context).cancelUniqueWork(WORK)
                    wake(context, request.id, schedule)
                }.onFailure { Log.w(CompressWorker.TAG, "Could not move the batch's schedule to its wake-up", it) }
            }
        }
        val saved = preferences.getString(KEY, null) ?: return emptyList()
        return runCatching { JSONArray(saved).let { a -> List(a.length()) { parse(a.getJSONObject(it)) } } }
            .onFailure { Log.w(CompressWorker.TAG, "Could not read the queue of batches", it) }.getOrDefault(emptyList())
    }

    internal fun saved(context: Context): List<Request> = synchronized(this) { requests(context) }

    /** The paths the batches that have not ended still have to do. */
    fun held(context: Context): Set<String> = synchronized(this) { requests(context).flatMapTo(HashSet()) { it.left } }

    /** Committed, not applied: a process killed after a file must not lose the original it moved to the trash. */
    private fun save(context: Context?, requests: List<Request>) {
        this.requests = requests
        val preferences = context?.let(::preferences) ?: preferences ?: return
        preferences.edit(commit = true) { putString(KEY, JSONArray(requests.map(::json)).toString()) }
    }

    /** For tests: saves [requests] as a killed process would have left them, and forgets them in memory. */
    internal fun leave(context: Context, requests: List<Request>) = synchronized(this) {
        save(context, requests)
        this.requests = null
        restoring = null
        mutableState.value = emptyList()
    }

    /** The result is still on show, so its favourites are still worth a request. */
    internal fun isFinished(result: BatchResult) = synchronized(this) { finished.any { (it.state as BatchState.Finished).result == result } }

    /** The user answered the request to mark the favourites of [result] again, and [lost] stayed without the mark. */
    internal fun favoritesLost(result: BatchResult, lost: Int) = synchronized(this) {
        finished.replaceAll { if ((it.state as BatchState.Finished).result == result) it.copy(state = it.state.copy(favoritesLost = lost)) else it }
        render()
    }

    /** For tests: shows [state] as the one batch, with nothing saved behind it. */
    internal fun publish(state: BatchState) = synchronized(this) {
        requests = requests ?: emptyList()
        mutableState.value = listOf(Batch(0, MediaType.IMAGE, state))
    }

    /** For tests: the state is process-wide. */
    internal fun reset() = synchronized(this) {
        requests = null
        preferences = null
        finished.clear()
        undone.clear()
        taken = null
        waiting.clear()
        holder = null
        hot = false
        restoring = null
        batchJob = null
        dropped.clear()
        mutableState.value = emptyList()
    }

    private fun json(request: Request): JSONObject {
        val result = request.result
        return JSONObject().apply {
            put("id", request.id)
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
            if (request.paused) put("paused", true)
        }
    }

    internal fun parse(json: JSONObject, id: Long = json.getLong("id")): Request {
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
        return Request(id, kind, strings("left"), result, json.optJSONArray("current")?.let(::ref), schedule, json.optBoolean("paused"))
    }

    private fun ref(it: MediaRef) = JSONArray(listOf(it.path, it.size, it.mtimeNs, it.mediaType.name))

    private fun ref(o: JSONArray) = MediaRef(o.getString(0), o.getLong(1), o.getLong(2), MediaType.valueOf(o.getString(3)))
}

/** The wake-up of a scheduled batch: at its time, with its battery and charger constraints, it adds the batch to the job. */
class CompressAlarm(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        CompressBatch.due(applicationContext, inputData.getLong(CompressBatch.BATCH, -1))
        return Result.success()
    }
}

/**
 * Runs the batches of the queue that are neither paused nor scheduled, one after the other, in the foreground with a
 * notification (#580). It holds the scan's lock for all of them, so it waits for a running scan and a scan does not start
 * under it.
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
    private var headroom: Float? = null

    override suspend fun doWork(): Result {
        if (!CompressBatch.starting(applicationContext)) return Result.success()
        try {
            try {
                setForegroundInfo(foregroundInfo(CompressBatch.firstShown(applicationContext) ?: BatchState.Running(0, 0, 0)))
                isForeground = true
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Foreground service start refused, continuing in background", e)
            }
            if (!IndexWorker.running.tryLock()) {
                if (!CompressBatch.waiting(applicationContext, id)) {
                    cancelNotification()
                    return Result.success()
                }
                notify(BatchState.WaitingForScan(0))
                IndexWorker.running.lock()
            }
        } catch (e: CancellationException) {
            // Paused while it waited for a scan: no batch was taken, so the stop shows here.
            cancelNotification()
            CompressBatch.stopped(applicationContext, id, stoppedBySystem, pausedByUser)
            throw e
        }
        try {
            CompressBatch.holding(id)
            batches()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A failed job would fail the job appended behind it too: the batch it was on ends, and a new job takes the rest.
            Log.e(TAG, "The compression failed", e)
            (applicationContext as? AnteaterApp)?.crashes?.addFailedJob(e)
        } finally {
            try {
                // Before the result: once it is out, the next batch can start and post its own notification under this id.
                cancelNotification()
                // After a stop by the system the batches are kept, and WorkManager runs the job again. After a pause they are kept for Resume.
                CompressBatch.stopped(applicationContext, id, stoppedBySystem, pausedByUser)?.let { if (it.favorites.isNotEmpty()) askFavorites(it) }
            } finally {
                IndexWorker.running.unlock()
                // A batch the system stopped no longer waits for the lock it held.
                CompressBatch.unlocked()
            }
        }
        return Result.success()
    }

    /** Runs the batches that are ready, one after the other, until none is. */
    private suspend fun batches() {
        var swept = false
        while (true) {
            val request = CompressBatch.take(applicationContext) ?: break
            val images = index.images(PHOTOS_AND_VIDEOS)
            if (!swept) {
                swept = true
                withContext(Dispatchers.IO) {
                    runCatching { trash.discardCopiesIn(images.mapNotNullTo(HashSet()) { File(it.path).parentFile }) }
                        .onFailure { Log.w(TAG, "Could not sweep the copies of killed compressions", it) }
                }
            }
            val byPath = images.associateBy { it.path }
            val before = index.version
            try {
                // A pause from the page cancels only this, and the job goes on with the next batch.
                val done = coroutineScope {
                    val work = async { files(request, byPath) }
                    CompressBatch.track(applicationContext, request.id, work)
                    try {
                        work.await()
                    } catch (e: CancellationException) {
                        currentCoroutineContext().ensureActive()
                        null
                    }
                }
                // After the result, so the page that shows it can say a declined request. Returns at once: the scan wait is not the worker's.
                val result = if (done != null) CompressBatch.completed(applicationContext, done) else CompressBatch.left(applicationContext, request.id)
                if (result != null && result.favorites.isNotEmpty()) askFavorites(result)
            } finally {
                // Once per batch, however it ended. A stopped job does not wait for it.
                if (index.version != before) app.widgetFigures.refreshForPlacedWidget()
            }
        }
    }

    /** Goes through the paths left of [start], and returns the request with none left. */
    private suspend fun files(start: CompressBatch.Request, byPath: Map<String, MediaRef>): CompressBatch.Request {
        var request = start
        val total = request.result.total
        while (request.left.isNotEmpty()) {
            // Not for videos: Android throttles the encoder on its own (§9).
            while (request.kind is BatchKind.Photos && heat() == HeatLevel.SEVERE) {
                show(BatchState.Running(request.done, total, request.result.savedBytes, paused = true))
                delay(coolDownMs)
            }
            currentCoroutineContext().ensureActive()
            show(BatchState.Running(request.done, total, request.result.savedBytes))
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
        return request
    }

    /**
     * What a swap an earlier run did on [original] before it was killed made of [result], or null if it did not do it, so
     * the file goes through the job as usual. A smaller file at the path is the copy: a swap keeps the mtime, and a copy
     * is always smaller. Nothing at the path is a swap that stopped halfway, or a file deleted since: the original is not
     * added for Undo, since the trash may not hold it, and a halfway swap's original stays on the trash screen. Its row
     * is marked trashed, as the swap marks it, so the compress page does not list a missing file.
     */
    internal suspend fun swappedBefore(original: MediaRef, result: BatchResult, kind: BatchKind): BatchResult? {
        val file = File(original.path)
        val target = if (kind is BatchKind.Photos) targetFileForName(file) else file
        return when {
            !file.exists() &&
                target != file &&
                target.exists() &&
                target.length() < original.size &&
                runCatching { readPhoto(target).marker != null }.getOrDefault(false) -> {
                val copy = original.copy(path = target.path, size = target.length())
                runCatching { index.replaceCompressedPath(original.path, copy, onlyIfPresent = true) }
                result.compressed(original, copy, favorite = false)
            }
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

    /** Shows the progress of the batch in progress on the page and in the notification. */
    private suspend fun show(state: BatchState.Running) {
        CompressBatch.hot(state.paused)
        notify(state)
    }

    private suspend fun notify(state: BatchState) {
        if (!isForeground) return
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
            .setContentIntent(MainActivity.opening(context, NotificationTap.Compressions))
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
    favorites = if (favorite) favorites + smaller.path else favorites,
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
