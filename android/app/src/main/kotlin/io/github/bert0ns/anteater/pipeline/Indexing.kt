// Background indexing with WorkManager (docs/design.md §4): a first scan by itself after install, one when the user asks,
// "Scan now" or "Scan videos", and an incremental one every day at the time the Clean tabs show.
package io.github.bert0ns.anteater.pipeline

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.res.Resources
import android.os.Environment
import android.os.PowerManager
import android.os.SystemClock
import android.os.storage.StorageManager
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkQuery
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.MainActivity
import io.github.bert0ns.anteater.NotificationTap
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.compress.CompressBatch
import io.github.bert0ns.anteater.detectors.faceRuntime
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.pecore.PeCore
import io.github.bert0ns.anteater.pecore.VISION_MODEL_ASSET
import io.github.bert0ns.anteater.runtime.FallbackRuntime
import io.github.bert0ns.anteater.runtime.ModelRuntime
import io.github.bert0ns.anteater.runtime.OnnxRuntime
import io.github.bert0ns.anteater.sources.AndroidPackages
import io.github.bert0ns.anteater.sources.FilesystemMediaSource
import io.github.bert0ns.anteater.sources.MediaSource
import io.github.bert0ns.anteater.sources.MediaStoreSource
import io.github.bert0ns.anteater.sources.MergedMediaSource
import io.github.bert0ns.anteater.text.textRuntime
import io.github.bert0ns.anteater.tracing.traceSuspend
import io.github.bert0ns.anteater.trash.ExpiredPurge
import io.github.bert0ns.anteater.ui.TilePreparing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID
import java.util.concurrent.TimeUnit

object Indexing {
    const val WORK = "index"

    /** On every scan request, so the progress covers the nightly one too. */
    const val TAG = "index-scan"
    private const val NIGHTLY_WORK = "index-nightly"
    private const val LEGACY_DAILY_WORK = "index-daily"
    private const val LEGACY_COSTS_KEY = "scan_costs"
    const val STEP = "step"
    const val DONE = "done"
    const val TOTAL = "total"

    /** The time left of the current phase in ms, absent while there is no estimate. */
    const val LEFT_MS = "left_ms"

    /** Only on the daily request: its worker skips the scan outside its window. */
    const val NIGHTLY_TAG = "index-nightly-scan"

    /** Only on a "Scan videos" request: its worker runs the walk and then only the video steps. */
    const val VIDEO_TAG = "index-videos"

    /** The [ScanKind] the running scan reports, which a night pass that does both changes as it goes. */
    const val KIND = "kind"

    /** The unique work of the scan scheduled for later of each kind: one "Scan now" and one "Scan videos" (docs/design.md §4, #580). */
    fun scheduledWork(kind: ScanKind) = if (kind == ScanKind.VIDEOS) "scan-scheduled-videos" else "scan-scheduled-images"

    /** The unique work of the one schedule of either kind before #580, which the tabs still show and cancel until it runs. */
    internal const val LEGACY_SCHEDULED_WORK = "scan-scheduled"

    private val scheduledWorks = listOf(scheduledWork(ScanKind.IMAGES), scheduledWork(ScanKind.VIDEOS), LEGACY_SCHEDULED_WORK)

    /** Only on a scheduled request: [stop] leaves it alone until it runs, and its worker retries rather than give way to a batch. */
    const val SCHEDULED_TAG = "index-scheduled"

    /** Prefix of the tag that keeps the time the user picked, which the tab shows after a restart too. */
    private const val SCHEDULED_AT = "index-scheduled-at:"

    /** Prefix of the tag that keeps the daily scan's time. A request from before #572 has none, and counts as 02:00. */
    private const val DAILY_AT = "index-daily-at:"

    /** The time the daily scan is aimed at until the user picks another. */
    internal val DAILY_DEFAULT: LocalTime = LocalTime.of(2, 0)

    /**
     * The daily worker scans only this long after its time. WorkManager runs a periodic request when charging
     * starts, which can be 14:00 at a desk after a night without charging. The worker skips a scan then and waits
     * for the next day, and the Clean tabs show the window ("between 02:00 and 06:00").
     */
    val DAILY_WINDOW: Duration = Duration.ofHours(4)

    /**
     * Whether granting All files access will start the first scan by itself. False if the first scan already ran,
     * if a scan report or any indexed file already exists, or if the app was updated from an earlier version
     * (`lastUpdateTime > firstInstallTime`, such as an update from 5.x with an empty index).
     */
    suspend fun firstScanAhead(context: Context): Boolean {
        val app = context.applicationContext as AnteaterApp
        val prior = withContext(Dispatchers.IO) {
            app.lastScan.firstScanStarted || app.lastScan.report != null || isUpdate(app)
        }
        return !prior && !app.index.hasAny()
    }

    /** True when the app was updated from an earlier install rather than freshly installed. */
    private fun isUpdate(context: Context): Boolean = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        info.lastUpdateTime > info.firstInstallTime
    }.getOrDefault(false)

    /**
     * The first scan after install starts by itself once the access is granted, and never again by itself (docs/design.md
     * §4). An install that was scanned before, or updated from 5.x, has had its first.
     */
    suspend fun startFirstScan(context: Context) {
        val app = context.applicationContext as AnteaterApp
        if (withContext(Dispatchers.IO) { app.lastScan.firstScanStarted }) return
        if (firstScanAhead(app)) {
            // Persist the flag only after WorkManager's enqueue succeeds, so a failed enqueue does not suppress startup.
            withContext(Dispatchers.IO) { scanNow(app).result.get() }
        }
        app.lastScan.firstScanStarted = true
    }

    /** Starts a scan now, unless one is running. */
    fun scanNow(context: Context) = enqueue(context, OneTimeWorkRequestBuilder<IndexWorker>().addTag(TAG))

    /** Starts "Scan videos" now, unless a scan is running: the walk, then only the video steps. */
    fun scanVideos(context: Context) = enqueue(context, OneTimeWorkRequestBuilder<IndexWorker>().addTag(TAG).addTag(VIDEO_TAG))

    /**
     * Both buttons share one unique work, so a tap on one while the other's request waits to start adds nothing: the button
     * of the other tab is only hidden once the scan runs, and two requests would run one after the other.
     */
    private fun enqueue(context: Context, request: OneTimeWorkRequest.Builder) = WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, request.build())

    /**
     * Schedules "Scan now", or "Scan videos" for [kind], at the next [at] after [now], replacing the schedule of that kind there was.
     * A schedule of the other kind stays.
     * It waits for a battery that is not low, and for the charger when [charging] is set, but never for an idle device.
     * Its own unique work, so it does not block the buttons' KEEP. A batch that holds the lock puts it back by 10 minutes.
     */
    fun schedule(context: Context, at: LocalTime, kind: ScanKind, charging: Boolean, now: ZonedDateTime = now(context)) {
        val constraints = Constraints.Builder().setRequiresBatteryNotLow(true).setRequiresCharging(charging).build()
        val builder = OneTimeWorkRequestBuilder<IndexWorker>()
            .setInitialDelay(Duration.between(now, nextAt(now, at)))
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.MINUTES)
            .addTag(TAG)
            .addTag(SCHEDULED_TAG)
            .addTag(SCHEDULED_AT + at)
        if (kind == ScanKind.VIDEOS) builder.addTag(VIDEO_TAG)
        WorkManager.getInstance(context).enqueueUniqueWork(scheduledWork(kind), ExistingWorkPolicy.REPLACE, builder.build())
        cancelLegacy(context, kind)
    }

    /** Drops the scan of [kind] scheduled for later, and one of that kind from before #580, and leaves the other kind's. */
    fun cancelSchedule(context: Context, kind: ScanKind) {
        val manager = WorkManager.getInstance(context)
        manager.cancelUniqueWork(scheduledWork(kind))
        cancelLegacy(context, kind)
    }

    /** Drops a schedule of [kind] from before #580, which a new schedule of that kind replaces as it would its own. */
    private fun cancelLegacy(context: Context, kind: ScanKind) {
        val manager = WorkManager.getInstance(context)
        val legacy = manager.getWorkInfosForUniqueWork(LEGACY_SCHEDULED_WORK)
        legacy.addListener({ runCatching { legacy.get() }.getOrNull().orEmpty().filter { it.kind() == kind }.forEach { manager.cancelWorkById(it.id) } }, Runnable::run)
    }

    /** The scans scheduled for later, at most one of each kind, photos first, until they run. A run put back by a batch shows as scheduled again. */
    fun scheduled(context: Context): Flow<List<ScheduledScan>> = WorkManager.getInstance(context).getWorkInfosFlow(WorkQuery.fromUniqueWorkNames(scheduledWorks)).map { infos ->
        infos.filter { !it.state.isFinished && it.state != WorkInfo.State.RUNNING }.mapNotNull { info ->
            val at = info.tags.firstOrNull { it.startsWith(SCHEDULED_AT) } ?: return@mapNotNull null
            ScheduledScan(LocalTime.parse(at.removePrefix(SCHEDULED_AT)), info.kind(), info.constraints.requiresCharging())
        }.sortedBy { it.kind }.distinctBy { it.kind }
    }

    private fun WorkInfo.kind() = if (VIDEO_TAG in tags) ScanKind.VIDEOS else ScanKind.IMAGES

    /**
     * Stops the running scan with the cancel the notification's "Stop scanning" sends: that request's own, by its id.
     * A stopped daily run adds its request back as it ends, and the daily request of a stopped "Scan now" is untouched,
     * as is a scheduled one that has not started.
     */
    suspend fun stop(context: Context) {
        val manager = WorkManager.getInstance(context)
        manager.getWorkInfosByTagFlow(TAG).first().filter { it.state == WorkInfo.State.RUNNING || it.waits() }.forEach { manager.cancelWorkById(it.id) }
    }

    /**
     * A request of "Scan now" or "Scan videos" that waits to start, like one WorkManager put back after its process was killed.
     * The daily request and a scheduled one wait for their time, show on lines of their own, and neither is a scan until it runs.
     */
    private fun WorkInfo.waits() = !state.isFinished && state != WorkInfo.State.RUNNING && NIGHTLY_TAG !in tags && SCHEDULED_TAG !in tags

    /**
     * Called at app start: enqueues the daily scan unless the user turned it off. Later passes only process new or changed
     * files, so a daily one is cheap. KEEP, so the pinned next run of an existing request stays, and so does the request
     * of an install from before #572, which has no time tag: it counts as [DAILY_DEFAULT], and [pinNextDaily] rewrites its
     * constraints, interval and tags from the current code when each daily run ends. The first request had no delay and
     * a name of its own, which is cancelled.
     */
    fun schedulePeriodic(context: Context, now: ZonedDateTime = now(context)) {
        val manager = WorkManager.getInstance(context)
        manager.cancelUniqueWork(LEGACY_DAILY_WORK)
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit { remove(LEGACY_COSTS_KEY) }
        synchronized(dailyLock) {
            val setting = dailySetting(context)
            // A request the setting does not want, such as one a restore brought back, goes.
            if (setting.enabled) {
                manager.enqueueUniquePeriodicWork(NIGHTLY_WORK, ExistingPeriodicWorkPolicy.KEEP, dailyRequest(now, setting.at, setting.charging))
            } else {
                manager.cancelUniqueWork(NIGHTLY_WORK)
            }
        }
    }

    /**
     * Each change of the daily scan reads or writes its setting and then enqueues on WorkManager's serial executor. One at
     * a time, so the requests queue in the order of the writes: a stopped run's re-enqueue cannot land after a Turn off,
     * nor a run's pin with the old time after a Change.
     */
    private val dailyLock = Any()

    /**
     * Change on the daily line: the next run is the next [at], whether a request exists or not. UPDATE, so a run in
     * progress goes on, and pins its next run to the new time as it ends.
     */
    fun scheduleDaily(context: Context, at: LocalTime, charging: Boolean, now: ZonedDateTime = now(context)) = synchronized(dailyLock) {
        dailySetting(context).save(enabled = true, at = at, charging = charging)
        val request = dailyBuilder(at, charging).setNextScheduleTimeOverride(nextDaily(now, at).toInstant().toEpochMilli()).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(NIGHTLY_WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** The "Daily scan" switch in Settings, on: back at the time last picked. */
    fun turnOnDaily(context: Context, now: ZonedDateTime = now(context)) = synchronized(dailyLock) { dailySetting(context).let { scheduleDaily(context, it.at, it.charging, now) } }

    /** Turn off on the daily line, or the switch in Settings: a run in progress stops, and nothing brings the request back. */
    fun turnOffDaily(context: Context) = synchronized(dailyLock) {
        dailySetting(context).save(enabled = false)
        WorkManager.getInstance(context).cancelUniqueWork(NIGHTLY_WORK)
    }

    /** The daily scan the Clean tabs show, from its request, or null when it is off. */
    fun daily(context: Context): Flow<DailyScan?> = WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(NIGHTLY_WORK).map { infos ->
        infos.firstOrNull { !it.state.isFinished }?.let { DailyScan(dailyAt(it.tags), it.constraints.requiresCharging()) }
    }

    /** The time of a daily request, from its tag: [DAILY_DEFAULT] for one from before #572. The worker's window and the line both read it. */
    internal fun dailyAt(tags: Set<String>): LocalTime = tags.firstOrNull { it.startsWith(DAILY_AT) }?.let { LocalTime.parse(it.removePrefix(DAILY_AT)) } ?: DAILY_DEFAULT

    /**
     * With the daily scan off, nothing else empties the expired trash while the user does not scan, so the app start does,
     * as the retention promises. A scan that holds the lock purges it anyway.
     */
    suspend fun purgeWithoutDaily(context: Context, purge: suspend () -> ExpiredPurge = { (context.applicationContext as AnteaterApp).trash.purgeExpired() }) {
        // A batch that waits for the lock would show as waiting for a scan while the purge holds it.
        if (dailySetting(context).enabled || CompressBatch.busy(context) || !IndexWorker.running.tryLock()) return
        try {
            // Once started it ends, so the index forgets the files the purge deleted.
            withContext(NonCancellable) { purgeExpiredTrash(context.applicationContext as AnteaterApp, purge) }
        } finally {
            IndexWorker.running.unlock()
        }
    }

    private fun dailySetting(context: Context) = (context.applicationContext as AnteaterApp).dailyScan

    /**
     * WorkManager has no time of day, so the first run waits for [at]. WorkManager measures each later run from the end
     * of the previous one, so the worker pins the next run to the following [at] when it ends ([pinNextDaily]). A battery
     * that is not low, and the charger when [charging] is set, decide when a run starts.
     */
    fun dailyRequest(now: ZonedDateTime = ZonedDateTime.now(), at: LocalTime = DAILY_DEFAULT, charging: Boolean = true): PeriodicWorkRequest = dailyBuilder(at, charging).setInitialDelay(Duration.between(now, nextDaily(now, at))).build()

    private fun dailyBuilder(at: LocalTime, charging: Boolean): PeriodicWorkRequest.Builder {
        val constraints = Constraints.Builder().setRequiresCharging(charging).setRequiresBatteryNotLow(true).build()
        return PeriodicWorkRequestBuilder<IndexWorker>(1, TimeUnit.DAYS).setConstraints(constraints).addTag(TAG).addTag(NIGHTLY_TAG).addTag(DAILY_AT + at)
    }

    /** The next [at] after [now]. */
    // The first one only: when a clock change repeats it, the later one would scan the same day twice.
    private fun nextDaily(now: ZonedDateTime, at: LocalTime) = nextAt(now, at, repeatedHour = false)

    /**
     * The next [time] after [now]: today if it is still ahead, else tomorrow. In the hour a clock change repeats, today's
     * time has two offsets, and with [repeatedHour] the later one counts when the earlier one is already past.
     */
    internal fun nextAt(now: ZonedDateTime, time: LocalTime, repeatedHour: Boolean = true): ZonedDateTime {
        val today = now.toLocalDate().atTime(time).atZone(now.zone)
        val candidates = if (repeatedHour) listOf(today, today.withLaterOffsetAtOverlap()) else listOf(today)
        return candidates.firstOrNull { it.isAfter(now) } ?: now.toLocalDate().plusDays(1).atTime(time).atZone(now.zone)
    }

    /** WorkManager's clock, so a test can move it. */
    internal fun now(context: Context): ZonedDateTime = Instant.ofEpochMilli(WorkManager.getInstance(context).configuration.clock.currentTimeMillis()).atZone(ZoneId.systemDefault())

    /**
     * Whether [now] is in the [DAILY_WINDOW] after the last [at], which may be yesterday's. On the wall clock, as the line
     * says it: "between 02:00 and 06:00" holds on the nights a clock change makes 3 or 5 hours long.
     */
    internal fun inDailyWindow(now: ZonedDateTime, at: LocalTime): Boolean {
        val local = now.toLocalDateTime()
        val today = local.toLocalDate().atTime(at)
        val last = if (today.isAfter(local)) today.minusDays(1) else today
        return local < last.plus(DAILY_WINDOW)
    }

    /** Called by the daily worker as it ends: the next run is the following time picked, whatever time this one ran. */
    // The setting, not the run's tags: a Change during the run applies from the next one.
    internal fun pinNextDaily(context: Context, id: UUID, now: ZonedDateTime = now(context)) = synchronized(dailyLock) {
        val setting = dailySetting(context)
        if (!setting.enabled) return@synchronized
        val next = nextDaily(now, setting.at).toInstant().toEpochMilli()
        WorkManager.getInstance(context).updateWork(dailyBuilder(setting.at, setting.charging).setId(id).setNextScheduleTimeOverride(next).build())
    }

    /** How many phases the normal scan has. A rescan may skip one, so the number a user sees can jump. */
    internal const val PHASES = 5

    /** How many phases the video scan has, numbered on their own (docs/design.md §4). */
    internal const val VIDEO_PHASES = 4

    /**
     * Every step of the video part after the walk, with its number and title in the video scan's list. A night pass that does
     * both tells its video steps from the image steps by these names, so a new video step goes here (a test checks it).
     */
    private val VIDEO_STEP_PHASES = mapOf(
        VIDEO_METADATA_STEP to (2 to R.string.scan_phase_video_metadata),
        VIDEO_BOXES_STEP to (2 to R.string.scan_phase_video_metadata),
        VIDEO_FRAMES_STEP to (3 to R.string.scan_phase_video_frames),
        VIDEO_GROUPS_STEP to (4 to R.string.scan_phase_video_groups),
    )

    internal val VIDEO_STEPS: Set<String> = VIDEO_STEP_PHASES.keys

    /** The scan a step belongs to: every step of "Scan videos", and the video steps of a night pass that does both. */
    internal fun kindOf(step: String, videoScan: Boolean) = if (videoScan || step in VIDEO_STEPS) ScanKind.VIDEOS else ScanKind.IMAGES

    internal fun phases(kind: ScanKind) = if (kind == ScanKind.VIDEOS) VIDEO_PHASES else PHASES

    /**
     * The number and the title of a [Pipeline] step in the scan [kind]. The step of a group detector is named after
     * the detector, and the step is empty until the walk sends its first progress.
     */
    private fun phase(step: String, kind: ScanKind) = when {
        // The walk, and a scan that has reported nothing yet.
        kind == ScanKind.VIDEOS -> VIDEO_STEP_PHASES[step] ?: (1 to R.string.scan_phase_video_scan)
        else -> when (step) {
            "", "scan" -> 1 to R.string.scan_phase_scan
            "metadata", JPEG_STEP -> 2 to R.string.scan_phase_metadata
            "detectors" -> 3 to R.string.scan_phase_analysis
            CLASSIFY_STEP -> 4 to R.string.scan_phase_classification
            else -> 5 to R.string.scan_phase_groups
        }
    }

    @StringRes
    internal fun phaseTitle(step: String, kind: ScanKind = ScanKind.IMAGES) = phase(step, kind).second

    internal fun phaseNumber(step: String, kind: ScanKind = ScanKind.IMAGES) = phase(step, kind).first

    /** "Phase 3 of 5". */
    internal fun phaseText(resources: Resources, step: String, kind: ScanKind = ScanKind.IMAGES) = resources.getString(R.string.scan_phase_number, phaseNumber(step, kind), phases(kind))

    /** "Photo scan" or "Video scan", which the progress and the notification show. */
    @StringRes
    internal fun scanName(kind: ScanKind) = if (kind == ScanKind.VIDEOS) R.string.scan_kind_videos else R.string.scan_kind_images

    /** The time left, rounded to the minute: "About 12 min left in this step", or "Less than a minute left in this step". */
    internal fun timeLeft(resources: Resources, ms: Long): String {
        val minutes = (ms + 30_000) / 60_000
        return when {
            ms < 60_000 -> resources.getString(R.string.scan_left_under_a_minute)
            minutes < 60 -> resources.getString(R.string.scan_left_minutes, minutes)
            else -> resources.getString(R.string.scan_left_hours, minutes / 60, minutes % 60)
        }
    }

    /**
     * The running scan's progress, from "Scan now", "Scan videos" or the nightly request, then a request of the first two that
     * waits to start, or null when none does. A tap on either button while one waits adds nothing, so both tabs show it.
     */
    fun progress(context: Context): Flow<ScanProgress?> = WorkManager.getInstance(context).getWorkInfosByTagFlow(TAG).map { infos ->
        val running = infos.filter { it.state == WorkInfo.State.RUNNING }
        // A scan that has reported a step is the one scanning: a request that waits for its lock, like a scheduled one, is RUNNING with no progress.
        (running.firstOrNull { !it.progress.getString(STEP).isNullOrEmpty() } ?: running.firstOrNull())?.let { info ->
            val data = info.progress
            // Until the worker reports, its request says which scan it is.
            val kind = data.getString(KIND)?.let(ScanKind::valueOf) ?: info.kind()
            ScanProgress(data.getString(STEP).orEmpty(), data.getInt(DONE, 0), data.getInt(TOTAL, 0), data.getLong(LEFT_MS, -1).takeIf { it >= 0 }, kind)
        } ?: infos.firstOrNull { it.waits() }?.let { ScanProgress("", 0, 0, kind = it.kind(), waiting = true) }
    }

    /** Every storage volume walked in full, then what MediaStore knows on top. [indexed] is what the walk need not sniff again. */
    fun deviceSource(context: Context, indexed: suspend () -> Collection<MediaRef>): MediaSource {
        val volumes = context.getSystemService(StorageManager::class.java).storageVolumes.mapNotNull { it.directory }
        return MergedMediaSource(volumes.map { FilesystemMediaSource(it, indexed) } + MediaStoreSource(context.contentResolver, volumes))
    }
}

/** Purges the expired trash and forgets the paths it no longer holds. Returns the failure the scan's report keeps. */
internal suspend fun purgeExpiredTrash(app: AnteaterApp, purgeExpired: suspend () -> ExpiredPurge): List<Failure> = try {
    // The purge has just read the whole trash, so what it left tells which paths are still held.
    val purge = traceSuspend("Trash.purge") { purgeExpired() }
    app.index.forgetTrashed(traceSuspend("Trash.unheld") { purge.unheldPaths })
    emptyList()
} catch (error: Exception) {
    if (error is CancellationException) throw error
    Log.w(Indexing.TAG, "Failed to purge expired trash", error)
    listOf(Failure("", "trash", failureMessage(error)))
}

/** The normal scan's steps, or the video scan's, each numbered on their own (docs/design.md §4). */
enum class ScanKind { IMAGES, VIDEOS }

/**
 * [leftMs] is the time left of the current phase, null until the estimate is stable (docs/design.md §4). [waiting] is a
 * scan whose request waits to start, which has no step yet.
 */
data class ScanProgress(val step: String, val done: Int, val total: Int, val leftMs: Long? = null, val kind: ScanKind = ScanKind.IMAGES, val waiting: Boolean = false)

/** The daily scan, every day in the [Indexing.DAILY_WINDOW] after [at], waiting for the charger when [charging] is set. */
data class DailyScan(val at: LocalTime, val charging: Boolean)

/** A scan scheduled for the next [at], "Scan videos" when [kind] says so, waiting for the charger when [charging] is set. */
data class ScheduledScan(val at: LocalTime, val kind: ScanKind, val charging: Boolean)

/**
 * The night rule (docs/design.md §4): the night pass analyses videos only once the user has run "Scan videos", and the switch
 * in Settings turns that off.
 */
class VideoScanSetting(private val preferences: SharedPreferences) {
    /** "Scan videos" has started once. A stopped or killed one counts: the user asked for videos, and the night goes on with them. */
    var ran: Boolean
        get() = preferences.getBoolean(KEY_RAN, false)
        set(value) = preferences.edit { putBoolean(KEY_RAN, value) }

    /** The switch in Settings, on until the user turns it off. */
    var atNight: Boolean
        get() = preferences.getBoolean(KEY_AT_NIGHT, true)
        set(value) = preferences.edit { putBoolean(KEY_AT_NIGHT, value) }

    /** Whether the night pass takes the videos, after the images. */
    val nightly: Boolean get() = ran && atNight

    private companion object {
        const val KEY_RAN = "video_scan_ran"
        const val KEY_AT_NIGHT = "video_scan_at_night"
    }
}

/**
 * The "Daily scan" switch in Settings, on until the user turns it off, and the time and charger flag last picked, which
 * turning it back on uses and each daily run writes into its request (docs/design.md §4).
 */
class DailyScanSetting(private val preferences: SharedPreferences) {
    val enabled: Boolean get() = preferences.getBoolean(KEY_ENABLED, true)

    val at: LocalTime get() = preferences.getString(KEY_AT, null)?.let(LocalTime::parse) ?: Indexing.DAILY_DEFAULT

    val charging: Boolean get() = preferences.getBoolean(KEY_CHARGING, true)

    /** In one write, so a reader never sees the new time with the old charger flag, and on disk before the request changes. */
    fun save(enabled: Boolean, at: LocalTime = this.at, charging: Boolean = this.charging) = preferences.edit(commit = true) {
        putBoolean(KEY_ENABLED, enabled)
        putString(KEY_AT, at.toString())
        putBoolean(KEY_CHARGING, charging)
    }

    private companion object {
        const val KEY_ENABLED = "daily_scan"
        const val KEY_AT = "daily_scan_at"
        const val KEY_CHARGING = "daily_scan_charging"
    }
}

/** The switch in Settings that turns the image part of the night pass off (docs/design.md §4). On until the user turns it off. */
class ImageScanSetting(private val preferences: SharedPreferences) {
    var atNight: Boolean
        get() = preferences.getBoolean(KEY_AT_NIGHT, true)
        set(value) = preferences.edit { putBoolean(KEY_AT_NIGHT, value) }

    private companion object {
        const val KEY_AT_NIGHT = "image_scan_at_night"
    }
}

/**
 * Purges the expired trash, then runs the pipeline over the whole device. It runs in the
 * foreground, with a notification, since a first scan of thousands of images outlasts the few
 * minutes Android gives background work. The index keeps what each run did, so a stopped run
 * resumes where it was.
 */
open class IndexWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    private val nightly get() = Indexing.NIGHTLY_TAG in tags

    /** A scan the user scheduled for later: it is put back, not dropped, when a batch goes first. */
    private val scheduled get() = Indexing.SCHEDULED_TAG in tags

    /** A "Scan videos" request: the walk, then only the video steps. */
    private val videoScan get() = Indexing.VIDEO_TAG in tags

    /** Whether this run takes the image steps: not "Scan videos", nor a night pass with the images switch off. */
    private val images by lazy { !videoScan && (!nightly || (applicationContext as AnteaterApp).imageScans.atNight) }

    override suspend fun doWork(): Result {
        try {
            if (nightly && !Indexing.inDailyWindow(Indexing.now(applicationContext), Indexing.dailyAt(tags))) return Result.success()
            // Two scans would share the index and the model. A nightly run gives way to one already running. "Scan now"
            // waits instead: right after "Stop scanning" the stopped scan can still hold the lock, and a tap must not be
            // lost. It still gives way to a compression batch, which holds the lock for the whole batch (docs/design.md §9).
            // A scheduled scan waits like "Scan now", and a batch puts it back for later instead.
            val givenWay = if (scheduled) Result.retry() else Result.success()
            val locked = when {
                nightly -> running.tryLock()
                CompressBatch.busy(applicationContext) -> false
                else -> {
                    running.lock()
                    true
                }
            }
            return when {
                !locked -> givenWay
                else -> try {
                    // A compression batch asked for or running goes first, and the scan after it reads its copies (docs/design.md §9).
                    if (CompressBatch.busy(applicationContext)) {
                        givenWay
                    } else {
                        // The user asked for videos, so the night takes them from now on, whether this scan ends or not.
                        if (videoScan) (applicationContext as AnteaterApp).videoScans.ran = true
                        scan()
                    }
                } finally {
                    running.unlock()
                    // Once the lock is free, so the job does not take the ending scan for a new one (docs/design.md §8).
                    if (scanned) TilePreparing.enqueue(applicationContext)
                }
            }
        } catch (error: Throwable) { // an OutOfMemoryError too: WorkManager would fail the job the same way, with no trace of it in Settings
            if (error is CancellationException) throw error
            Log.e(Indexing.TAG, "Scan failed", error)
            (applicationContext as? AnteaterApp)?.run {
                crashes.addFailedJob(error)
                lastScan.recordFailure()
            }
            return Result.failure()
        } finally {
            if (nightly) Indexing.pinNextDaily(applicationContext, id)
            // "Stop scanning" cancels the daily request itself. KEEP adds it back only then: a run stopped because the
            // charger was unplugged leaves the request enqueued, and this does nothing. After Turn off it stays off.
            if (nightly && isStopped) Indexing.schedulePeriodic(applicationContext, Indexing.now(applicationContext))
        }
    }

    protected var isForeground = false

    /** The pipeline ran to its end, so the Compress list may have changed. */
    private var scanned = false

    /** The scan itself, open so a test can tell when one starts. */
    protected open suspend fun scan(): Result {
        val app = applicationContext as AnteaterApp
        if (!hasStorageAccess()) {
            app.lastScan.recordFailure()
            return Result.failure()
        }
        // A night pass takes the videos after the images once "Scan videos" has run (docs/design.md §4).
        val videos = videoScan || nightly && app.videoScans.nightly
        // Both parts off: the night only empties the trash, as the retention promises, and needs no notification.
        // It is the latest attempt, so the failed flag follows the purge, but it writes no scan report.
        if (!images && !videos) {
            app.lastScan.failed = purgeTrash(app).isNotEmpty()
            return Result.success()
        }
        try {
            setForegroundInfo(getForegroundInfo())
            isForeground = true
        } catch (e: IllegalStateException) {
            Log.w(Indexing.TAG, "Foreground service start refused, continuing in background", e)
        }
        try {
            val trashFailures = purgeTrash(app)
            // The model loads when the first batch needs it, and the session is closed when the scan ends.
            PeCore(::loadVision).use { embedder ->
                app.lastScan.run(images = images, videos = videos) { imagesDone ->
                    // Once, though a night pass hands the same stats to the report of its image steps and to the final one.
                    fun withTrash(stats: Stats) = stats.apply { if (!failures.containsAll(trashFailures)) failures += trashFailures }
                    val source = Indexing.deviceSource(applicationContext, app.index::indexedForWalk)
                    withTrash(pipeline(app, embedder).run(source, images = images, videos = videos, progress = ::report, imagesDone = { imagesDone(withTrash(it)) }))
                }
            }
            scanned = true
            return Result.success()
        } finally {
            applicationContext.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
            // The pipeline has waited for all its workers, stopped or not, so no run is in progress. Left open, the two
            // keep hundreds of megabytes until the process ends (#699).
            textRuntime.close()
            faceRuntime.close()
        }
    }

    /** Purges the expired trash and forgets the paths it no longer holds. Returns the failure the scan's report keeps. */
    private suspend fun purgeTrash(app: AnteaterApp): List<Failure> = purgeExpiredTrash(app) { purgeExpired(app) }

    // The CPU fallback reads the model again only if the GPU fails, so the bytes are not held through the scan.
    protected open fun loadVision(): ModelRuntime = FallbackRuntime(OnnxRuntime(visionModel(), gpu = true, name = "pecore")) { OnnxRuntime(visionModel(), name = "pecore") }

    private fun visionModel() = applicationContext.assets.open(VISION_MODEL_ASSET).use { it.readBytes() }

    protected open fun hasStorageAccess(): Boolean = Environment.isExternalStorageManager()

    protected open suspend fun setForegroundInfo(info: ForegroundInfo) = setForeground(info)

    protected open suspend fun purgeExpired(app: AnteaterApp): ExpiredPurge = app.trash.purgeExpired()

    protected open fun pipeline(app: AnteaterApp, embedder: PeCore): Pipeline {
        val power = applicationContext.getSystemService(PowerManager::class.java)
        return Pipeline(app.index, embedder = embedder, trash = app.trash, thermalStatus = { runCatching { power?.currentThermalStatus }.getOrNull() }, packages = AndroidPackages(applicationContext.packageManager))
    }

    private var title = 0
    private var reported = 0L
    private var notified = 0L

    private val estimate = ScanEstimate(SystemClock::elapsedRealtime)

    /**
     * Sends the progress out, at most five times a second to the app and once a second to the
     * notification, but at once when the phase and so the title change.
     */
    protected suspend fun report(step: String, done: Int, total: Int) {
        estimate.update(step, done, total)
        val now = System.currentTimeMillis()
        val kind = Indexing.kindOf(step, !images)
        val phaseTitle = Indexing.phaseTitle(step, kind)
        val phaseChanged = phaseTitle != title
        if (now - reported < PROGRESS_INTERVAL_MS && done != total && !phaseChanged) return
        reported = now
        title = phaseTitle
        val left = estimate.millisLeft()
        setProgress(workDataOf(Indexing.STEP to step, Indexing.DONE to done, Indexing.TOTAL to total, Indexing.LEFT_MS to (left ?: -1L), Indexing.KIND to kind.name))
        if (isForeground && (phaseChanged || done == total || now - notified >= NOTIFICATION_INTERVAL_MS)) {
            notified = now
            // A stop that came meanwhile has had the notification removed: posting now would bring it back.
            currentCoroutineContext().ensureActive()
            // The service is in the foreground since scan() began, so the notification is updated in place.
            val count = if (total == 0) applicationContext.getString(R.string.scan_progress_open, done) else applicationContext.getString(R.string.scan_progress, done, total)
            val text = left?.let { applicationContext.getString(R.string.scan_joined, count, Indexing.timeLeft(applicationContext.resources, it)) } ?: count
            val info = foregroundInfo(step, kind, text)
            applicationContext.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, info.notification)
        }
    }

    override suspend fun getForegroundInfo() = foregroundInfo("scan", Indexing.kindOf("scan", !images), applicationContext.getString(R.string.scan_starting))

    private fun foregroundInfo(step: String, kind: ScanKind, text: String): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, applicationContext.getString(R.string.scan_channel), NotificationManager.IMPORTANCE_LOW))
        val title = applicationContext.getString(R.string.scan_joined, Indexing.phaseText(applicationContext.resources, step, kind), applicationContext.getString(Indexing.phaseTitle(step, kind)))
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            // Which scan this is, in the header beside the app's name.
            .setSubText(applicationContext.getString(Indexing.scanName(kind)))
            // Clean shows a running scan on both its tabs.
            .setContentIntent(MainActivity.opening(applicationContext, NotificationTap.Clean))
            .setOngoing(true)
            .setSilent(true)
            // As the compression batch can: a scan takes minutes and heats the phone. The index keeps what is done,
            // so the next scan resumes from there.
            .addAction(0, applicationContext.getString(R.string.scan_stop), WorkManager.getInstance(applicationContext).createCancelPendingIntent(id))
            .build()
        return ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    internal companion object {
        /** One scan at a time in the process, whichever request started it, and no compression batch with it (docs/design.md §9). */
        val running = Mutex()
        const val CHANNEL = "scan"
        const val NOTIFICATION_ID = 1
        const val PROGRESS_INTERVAL_MS = 200L
        const val NOTIFICATION_INTERVAL_MS = 1000L
    }
}
