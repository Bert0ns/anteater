package io.github.bert0ns.anteater.ui.gallery

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import androidx.work.CoroutineWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.compress.CompressibleImage
import io.github.bert0ns.anteater.compress.CompressibleVideo
import io.github.bert0ns.anteater.compress.HdrTransfer
import io.github.bert0ns.anteater.compress.JpegInfo
import io.github.bert0ns.anteater.compress.JpegStatus
import io.github.bert0ns.anteater.compress.Losses
import io.github.bert0ns.anteater.compress.SlowMotion
import io.github.bert0ns.anteater.metadata.ImageMetadata
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.GROUP_KEY
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.ROLE_KEY
import io.github.bert0ns.anteater.model.Role
import io.github.bert0ns.anteater.model.Signal
import io.github.bert0ns.anteater.model.toMediaRef
import io.github.bert0ns.anteater.pecore.MODEL_ID
import io.github.bert0ns.anteater.pecore.MODEL_VERSION
import io.github.bert0ns.anteater.pipeline.DETECTORS
import io.github.bert0ns.anteater.pipeline.FILE_DETECTORS
import io.github.bert0ns.anteater.pipeline.GROUP_DETECTORS
import io.github.bert0ns.anteater.pipeline.IndexWorker
import io.github.bert0ns.anteater.pipeline.Indexing
import io.github.bert0ns.anteater.review.Review
import io.github.bert0ns.anteater.trash.AppTrash
import io.github.bert0ns.anteater.trash.Trash
import io.github.bert0ns.anteater.ui.ReviewViewModel
import io.github.bert0ns.anteater.ui.stripTimes
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import java.io.File
import java.io.RandomAccessFile
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.WeekFields

/** A clock the gallery moves, so photos can go to the trash on different days. */
class MovableClock(var now: Instant = Instant.now()) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = this

    override fun instant(): Instant = now
}

/** Stands in for the scan: it reports a phase and never ends, so the screens show a scan that runs. */
class RunningScanWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        setProgress(workDataOf(Indexing.STEP to progress.step, Indexing.DONE to progress.done, Indexing.TOTAL to progress.total, Indexing.LEFT_MS to (progress.leftMs ?: -1L)))
        // Held from here: with no reference left, a collection fails the work while its scene is still being drawn.
        suspendCancellableCoroutine<Nothing> { held += it }
    }

    companion object {
        private val held = mutableListOf<CancellableContinuation<Nothing>>()
        var progress = io.github.bert0ns.anteater.pipeline.ScanProgress("detectors", 0, 0)
    }
}

/** Gives the scan's worker class the stand-in above; every other worker is WorkManager's own. */
class GalleryWorkerFactory : WorkerFactory() {
    override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters) = if (workerClassName == IndexWorker::class.java.name) RunningScanWorker(appContext, workerParameters) else null
}

/**
 * The pretend phone: a folder tree under [root] with drawn pictures in it, and an index that holds them. Rows without a
 * file stand for the rest of the library: they give the counts and sizes of the home and the map, and never reach a
 * page, because the pictures that do are ranked above them.
 */
class GalleryWorld(val app: AnteaterApp, val root: File, val clock: MovableClock = MovableClock()) {
    val trash = AppTrash({ listOf(root) }, clock)
    val favorites = mutableSetOf<String>()

    private val detectorOf: Map<Category, Pair<String, Int>> =
        ((DETECTORS + FILE_DETECTORS).mapNotNull { d -> d.category?.let { it to (d.id to d.version) } } + GROUP_DETECTORS.mapNotNull { d -> d.category?.let { it to (d.id to d.version) } }).toMap()

    /** Signals waiting for [commit], by detector and path. */
    private val pending = mutableMapOf<String, MutableMap<String, MutableList<Signal>>>()
    private val rows = mutableListOf<MediaRef>()

    /** The resolution of each drawn photo, which the review of copies shows. A test may make one smaller. */
    val resolutions = mutableMapOf<String, Pair<Int, Int>>()

    fun review(trash: Trash = this.trash) = Review(
        app.index,
        trash,
        thresholds = { app.thresholds.values },
        favorites = { favorites.toSet() },
        firstDayOfWeek = { WeekFields.of(app.resources.configuration.locales[0]).firstDayOfWeek },
    )

    fun model(trash: Trash = this.trash) = ReviewViewModel(app, review(trash))

    fun path(folder: String, name: String) = File(root, "$folder/$name").path

    private val used = mutableSetOf<String>()

    /** The path of a new picture: the generated names collide when two pictures are dated alike, and the index keeps one row for a path. */
    private fun unique(folder: String, name: String): String {
        var candidate = path(folder, name)
        var copy = 1
        while (!used.add(candidate)) candidate = path(folder, "${name.substringBeforeLast('.')}_${copy++}.${name.substringAfterLast('.')}")
        return candidate
    }

    fun signal(category: Category, score: Float, vararg evidence: Pair<String, String>): Signal {
        val (id, version) = detectorOf.getValue(category)
        return Signal(id, version, category, score, evidence.toMap())
    }

    /** Draws [bitmap] into the folder, dated [at], with the size of a real photo, and gives it its [signals]. */
    fun picture(folder: String, name: String, bitmap: Bitmap, bytes: Long, at: LocalDateTime, vararg signals: Signal): MediaRef {
        val file = File(unique(folder, name))
        GalleryPictures.write(file, bitmap, bytes)
        file.setLastModified(at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
        resolutions[file.path] = 4000 to 3000
        return add(file.toMediaRef(), signals.toList())
    }

    /** A video file of [bytes], dated [at]. Its content is zeros: [showVideos] gives the retriever its frame and length. */
    fun video(folder: String, name: String, bytes: Long, at: LocalDateTime, vararg signals: Signal): MediaRef {
        val file = File(unique(folder, name))
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { it.setLength(bytes) }
        file.setLastModified(at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
        return add(file.toMediaRef(MediaType.VIDEO), signals.toList())
    }

    /** An audio file of [bytes], dated [at]. Its content is zeros: the gallery's players decode nothing. */
    fun audio(folder: String, name: String, bytes: Long, at: LocalDateTime, vararg signals: Signal): MediaRef {
        val file = File(unique(folder, name))
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { it.setLength(bytes) }
        file.setLastModified(at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
        return add(file.toMediaRef(MediaType.AUDIO), signals.toList())
    }

    /** A plain file of [bytes], dated [at], for trash and file scenes. */
    fun file(folder: String, name: String, bytes: Long, at: LocalDateTime): MediaRef {
        val file = File(unique(folder, name))
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { it.setLength(bytes) }
        file.setLastModified(at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
        return add(file.toMediaRef(MediaType.FILE), emptyList())
    }

    /**
     * Gives Robolectric's retriever a frame and a length for each video in the trash, by the file's path there: [frames]
     * picks the frame from a video's position in the trash's list. It decodes none, and the trash screen reads both. A
     * video whose position is in [unreadable] gets neither, so its frame fails to decode.
     */
    fun showVideos(unreadable: Set<Int> = emptySet(), frames: (Int) -> Bitmap) = runBlocking {
        trash.trashed().filter { it.original.mediaType == MediaType.VIDEO }.forEachIndexed { index, item ->
            if (index in unreadable) return@forEachIndexed
            show(item.file.path, 42_000L + index * 377_000L, frames(index))
        }
    }

    /** Gives the retriever [frame] and a length of [durationMs] for the file at [path], at the start and at the times of the full size strip. */
    fun show(path: String, durationMs: Long, frame: Bitmap) {
        ShadowMediaMetadataRetriever.addMetadata(path, MediaMetadataRetriever.METADATA_KEY_DURATION, durationMs.toString())
        for (ms in listOf(0L) + stripTimes(durationMs)) ShadowMediaMetadataRetriever.addFrame(path, ms * 1000, frame)
    }

    /** A file of [bytes] that is neither photo, video nor audio. */
    fun file(folder: String, name: String, bytes: Long, at: LocalDateTime, vararg signals: Signal): MediaRef {
        val file = File(unique(folder, name))
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { it.setLength(bytes) }
        file.setLastModified(at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
        return add(file.toMediaRef(MediaType.FILE), signals.toList())
    }

    /** A row with no file behind it. */
    fun row(folder: String, name: String, bytes: Long, at: LocalDateTime, vararg signals: Signal) = add(MediaRef(unique(folder, name), bytes, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() * 1_000_000), signals.toList())

    private fun add(ref: MediaRef, signals: List<Signal>): MediaRef {
        rows += ref
        for (signal in signals) pending.getOrPut(signal.detectorId) { mutableMapOf() }.getOrPut(ref.path) { mutableListOf() } += signal
        return ref
    }

    /** A near duplicate group: the best copy first, then the copies to trash. */
    fun group(id: String, category: Category, best: MediaRef, copies: List<Pair<MediaRef, Float>>, vararg more: Pair<String, String>) {
        fun evidence(role: Role) = arrayOf(GROUP_KEY to id, ROLE_KEY to role.value, *more)
        val signals = pending.getOrPut(detectorOf.getValue(category).first) { mutableMapOf() }
        signals.getOrPut(best.path) { mutableListOf() } += signal(category, 0f, *evidence(Role.BEST))
        for ((copy, score) in copies) signals.getOrPut(copy.path) { mutableListOf() } += signal(category, score, *evidence(Role.INFERIOR))
    }

    /**
     * Writes the rows and signals to the index. With [scanned], every detector has run on every row (a library after a
     * full scan), and the rows have embeddings, as Settings counts them.
     */
    fun commit(scanned: Boolean = true) = runBlocking {
        app.index.recordAll(rows.distinctBy { it.path })
        for (row in rows) resolutions[row.path]?.let { (width, height) -> app.index.setMetadata(row.path, ImageMetadata(width, height, "image/jpeg")) }
        val every = if (scanned) (DETECTORS.map { it.id } + GROUP_DETECTORS.map { it.id }) else pending.keys
        // A file detector runs only where a test gives it a signal: it is not part of what the photos' scan status counts.
        for (detector in every + pending.keys.filter { it !in every }) {
            val version = ((DETECTORS + FILE_DETECTORS).map { it.id to it.version } + GROUP_DETECTORS.map { it.id to it.version }).toMap().getValue(detector)
            val signals = pending[detector].orEmpty()
            val all = if (scanned) rows.associate { it.path to signals[it.path].orEmpty() } else signals
            app.index.setSignalsOfMany(detector, version, all)
        }
        if (scanned) app.index.setEmbeddings(MODEL_ID, MODEL_VERSION, rows.take(EMBEDDED).associate { it.path to FloatArray(4) })
        rows.clear()
        pending.clear()
    }

    /** Puts [images] in the trash on the days given by [daysAgo], as if the user had trashed them then. */
    fun trashed(images: List<MediaRef>, daysAgo: (Int) -> Long) = runBlocking {
        val today = clock.now
        images.forEachIndexed { index, image ->
            clock.now = today.minusSeconds(daysAgo(index) * 86_400)
            trash.moveToTrash(listOf(image))
            app.index.setReviewState(image.path, io.github.bert0ns.anteater.model.ReviewState.TRASHED)
        }
        clock.now = today
    }

    /** A photo for the Compress page: a drawn picture, a nominal size and resolution as a phone camera gives. */
    fun compressible(name: String, seed: Int, megabytes: Double, width: Int, height: Int, info: JpegInfo = JpegInfo(JpegStatus.ELIGIBLE, quality = 92)): CompressibleImage {
        val file = File(unique(CAMERA, name))
        GalleryPictures.write(file, GalleryPictures.scene(seed, 640, 480), (megabytes * 1_000_000).toLong())
        return CompressibleImage(file.path, (megabytes * 1_000_000).toLong(), width, height, info)
    }

    /** A video for the Compress page: an empty file of the size a camera gives, with a drawn frame and its length for the retriever. */
    fun compressibleVideo(
        name: String,
        seed: Int,
        megabytes: Double,
        durationMs: Long,
        width: Int = 3840,
        height: Int = 2160,
        frameRate: Double = 60.0,
        transfer: HdrTransfer = HdrTransfer.HLG,
        slowMotion: SlowMotion? = null,
    ): CompressibleVideo {
        val file = File(unique(CAMERA, name))
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { it.setLength((megabytes * 1_000_000).toLong()) }
        show(file.path, durationMs, GalleryPictures.scene(seed, 640, 360))
        return CompressibleVideo(file.path, (megabytes * 1_000_000).toLong(), width, height, durationMs, frameRate, transfer, true, slowMotion)
    }

    companion object {
        const val EMBEDDED = 1_500
        val reEdited = Losses(reEdit = true, xmp = true)
    }
}
