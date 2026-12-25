// Persistent image index, so later scans only process new or changed files. Mirrors
// lab/src/anteater_lab/index.py method by method.
package io.github.bert0ns.anteater.index

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.sqlite.db.SimpleSQLiteQuery
import io.github.bert0ns.anteater.compress.CompressibleImage
import io.github.bert0ns.anteater.compress.CompressibleVideo
import io.github.bert0ns.anteater.compress.HdrTransfer
import io.github.bert0ns.anteater.compress.JPEG_RULES_VERSION
import io.github.bert0ns.anteater.compress.JpegInfo
import io.github.bert0ns.anteater.compress.JpegStatus
import io.github.bert0ns.anteater.compress.Losses
import io.github.bert0ns.anteater.compress.MAX_SLOW_MOTION_MODE
import io.github.bert0ns.anteater.compress.Marker
import io.github.bert0ns.anteater.compress.PhotoFormat
import io.github.bert0ns.anteater.compress.SlowMotion
import io.github.bert0ns.anteater.compress.Tracks
import io.github.bert0ns.anteater.compress.VIDEO_RULES_VERSION
import io.github.bert0ns.anteater.compress.VideoInfo
import io.github.bert0ns.anteater.compress.VideoStatus
import io.github.bert0ns.anteater.files.FILE_KINDS_VERSION
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.files.audioOrFile
import io.github.bert0ns.anteater.folders.AUDIO_SOURCE_SQL
import io.github.bert0ns.anteater.folders.AudioSource
import io.github.bert0ns.anteater.folders.VOICE_NOTE_DATE_SQL
import io.github.bert0ns.anteater.folders.isExcluded
import io.github.bert0ns.anteater.metadata.ImageMetadata
import io.github.bert0ns.anteater.metadata.VideoMetadata
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.FrameMeasures
import io.github.bert0ns.anteater.model.IndexedMedia
import io.github.bert0ns.anteater.model.Kind
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.PHOTOS_AND_VIDEOS
import io.github.bert0ns.anteater.model.ReviewState
import io.github.bert0ns.anteater.model.Signal
import io.github.bert0ns.anteater.model.SignalIdentity
import io.github.bert0ns.anteater.sources.HEAD_RULES_VERSION
import io.github.bert0ns.anteater.tracing.traceSuspend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.concurrent.atomic.AtomicLong
import io.github.bert0ns.anteater.files.fileKind as kindOf

/** The [count] files of one [kind] that sit directly in [folder], and their [bytes]. */
data class FileTotal(val folder: String, val kind: FileKind, val count: Int, val bytes: Long)

/** A video as "Largest videos" lists it. [pixels] is its width times its height, null until the video steps have read them. */
/** An audio file, and the first day of the day, week or month it is listed under in "Largest audio", null when listed by size. */
data class IndexedAudio(val ref: MediaRef, val date: LocalDate?, val durationMs: Long? = null)

/** The audio of one [source] in one [folder]. */
data class AudioTotal(val folder: String, val source: AudioSource, val count: Int, val bytes: Long)

data class IndexedVideo(val ref: MediaRef, val unreadable: Boolean, val durationMs: Long?, val pixels: Long? = null)

/** A file that takes space, as the Storage page lists it (docs/design.md §8): anything indexed and not in the trash. */
data class StorageItem(
    val file: MediaRef,
    val kept: Boolean = false,
    val unreadable: Boolean = false,
    val durationMs: Long? = null,
    val pixels: Long? = null,
    /** The kind of a [MediaType.FILE]. */
    val kind: FileKind? = null,
    /** A photo with the marker: compressed once already. A video gets no marker (§9). */
    val compressed: Boolean = false,
    val installedApk: Boolean = false,
    /** The source and the day of an audio file, by its name or else its modification time. */
    val source: AudioSource? = null,
    val day: LocalDate? = null,
    val favorite: Boolean = false,
    /** What compressing it would save: 0 when it cannot get smaller. */
    val saving: Long = 0,
)

/** Methods taking a path throw [NoSuchElementException] for an image that was never recorded. */
class ImageIndex(private val db: IndexDatabase) : AutoCloseable {
    /** For tests that look at the schema itself. */
    internal val database: IndexDatabase get() = db

    private val dao = db.dao()

    private val writes = AtomicLong()

    /**
     * Bumped after every write, so a reader that takes it before a read can tell whether what it read is still current.
     * It sees every write because the app opens one index per process (AnteaterApp.index), and the scan worker writes
     * through that one too.
     */
    val version: Long get() = writes.get()

    private val fileWrites = AtomicLong()

    /**
     * [version] for the file rows: bumped after a write that touches one, while [version] moves only when a photo or video
     * row changes, so a write to the file rows leaves the review's ranking alone (docs/design.md §7). The writes that can
     * touch a file row (recording, forgetting, the review state, signals, the content hash, the unreadable mark) move the
     * version of the rows they touch. The others write only photo or video rows, or no row, and move [version].
     */
    val filesVersion: Long get() = fileWrites.get()

    /** Which rows a write touched: a photo or video row moves [version], a file or audio row [filesVersion]. */
    private class Touched(var media: Boolean = false, var files: Boolean = false) {
        fun note(mediaType: String?) {
            if (mediaType == null || MediaType.of(mediaType) in PHOTOS_AND_VIDEOS) media = true else files = true
        }
    }

    private fun bump(touched: Touched) {
        if (touched.media) writes.incrementAndGet()
        if (touched.files) fileWrites.incrementAndGet()
    }

    /** What a write to the rows at [paths] touches. A path with no row counts as a photo or video. */
    private suspend fun touchedBy(paths: Collection<String>): Touched {
        val types = HashMap<String, String>()
        paths.distinct().chunked(SQL_VARIABLES).forEach { chunk -> dao.refs(chunk).associateTo(types) { it.path to it.mediaType } }
        return Touched().apply { paths.forEach { note(types[it]) } }
    }

    /**
     * Adds or updates an image. Returns true if it is new or changed.
     *
     * A changed image (different size or mtime) loses its metadata, hashes, embeddings,
     * unreadable mark and signals, which must be computed again. It keeps its review state:
     * the file may only have been touched, and a decision the user made must not be lost. A real
     * edit shows up as new signals, which the ranker treats as such. A trashed row is the exception:
     * a file on disk at its path is not the one in the trash, so the row starts unreviewed.
     * An unchanged image keeps the version: a scan records every file, and would otherwise drop the review's ranking.
     */
    suspend fun record(image: MediaRef): Boolean = recordAll(listOf(image)) > 0

    /**
     * [record] for many images in one transaction, which is much cheaper than one each. Returns how many are new or
     * changed. If it throws, none of them is recorded and the version stays.
     */
    suspend fun recordAll(images: List<MediaRef>): Int = recordPaths(images).size

    /**
     * [recordAll], which returns the paths that are new or changed instead of their count: a path the list holds twice, such
     * as a file MediaStore lists as a photo after the walk, is there once.
     */
    suspend fun recordChanged(images: List<MediaRef>): Set<String> = recordPaths(images).toSet()

    /** The path of each record of [images] that is new or changed, a path once for each. */
    private suspend fun recordPaths(images: List<MediaRef>): List<String> {
        val touched = Touched()
        val changed = traceSuspend("Index.recordAll") {
            db.withTransaction {
                // One lookup for many paths, in the same transaction: one for each path took most of the time.
                val stored = HashMap<String, StoredRef>()
                images.map { it.path }.distinct().chunked(SQL_VARIABLES).forEach { paths -> dao.refs(paths).associateByTo(stored) { it.path } }
                images.filter { recordOne(it, stored, touched) }.map { it.path }
            }
        }
        bump(touched)
        return changed
    }

    /**
     * Records [image] against its row in [stored], and keeps [stored] as the row now is, for a path the list holds twice.
     * A file whose head now says otherwise changed too, with the same size and mtime. Adds to [touched] whether the row
     * was or is now a file.
     */
    private suspend fun recordOne(image: MediaRef, stored: MutableMap<String, StoredRef>, touched: Touched): Boolean {
        val row = stored[image.path]
        val fileKind = if (image.mediaType == MediaType.FILE) kindOf(image.path).value else null
        when {
            row == null -> dao.insertImage(ImageRow(image.path, image.size, image.mtimeNs, mediaType = image.mediaType.value, fileKind = fileKind))
            row.size == image.size && row.mtimeNs == image.mtimeNs && row.mediaType == image.mediaType.value -> return false
            else -> {
                touched.note(row.mediaType)
                dao.resetImage(image.path, image.size, image.mtimeNs, image.mediaType.value, fileKind)
                dao.deleteAnalyses(image.path)
                dao.deleteEmbeddings(image.path)
                dao.deleteFramesOf(image.path)
                dao.deleteFrameMeasures(image.path)
                dao.deleteJpeg(image.path)
                dao.deleteVideo(image.path)
                renameKeptGroups(image.path, row.mediaType, image.mediaType.value)
            }
        }
        stored[image.path] = StoredRef(image.path, image.size, image.mtimeNs, image.mediaType.value)
        touched.note(image.mediaType.value)
        return true
    }

    /**
     * Gives the exact duplicate groups [path] was kept with the group prefix of its new media type, as `file:` to `audio:`, or
     * `file:` to none for a file that is now a photo: photos and videos share their groups and have no prefix
     * (`ExactDuplicateDetector`). A group whose new name [path] was already kept with is dropped: that row keeps it.
     */
    private suspend fun renameKeptGroups(path: String, oldType: String, newType: String) {
        fun prefix(type: String) = if (MediaType.of(type) in PHOTOS_AND_VIDEOS) "" else "$type:"
        if (prefix(oldType) == prefix(newType)) return
        dao.renameKeptGroups(path, prefix(oldType), prefix(newType))
        dao.deleteKeptGroups(path, prefix(oldType))
    }

    /** Every indexed file: photos, videos and the other files. */
    suspend fun images(): List<MediaRef> = dao.images().map(::ref)

    /** The indexed files of these [types] only: a photo or video step never loads the file rows. */
    suspend fun images(types: Set<MediaType>): List<MediaRef> = dao.images(types.map { it.value }).map(::ref)

    /** The kind a file row was recorded with, null for a photo or a video. */
    suspend fun fileKind(path: String): FileKind? {
        requireRecorded(path)
        return dao.fileKind(path)?.let(FileKind::of)
    }

    /**
     * When [FILE_KINDS_VERSION] is above the one the rows were recorded with, recomputes the media type and kind of every file
     * and audio row from its path and size, which reads no file. A row that moves between [MediaType.FILE] and
     * [MediaType.AUDIO] loses its results, which were about the other media type, and the groups it was kept with take the new
     * media type's prefix. It touches file and audio rows only, so it leaves [version] alone.
     */
    suspend fun updateFileKinds() {
        if ((dao.meta(FILE_KINDS_KEY) ?: 0) >= FILE_KINDS_VERSION) return
        var changed = 0
        try {
            db.withTransaction {
                for (row in dao.fileKinds()) {
                    val type = audioOrFile(row.path, row.size)
                    val kind = if (type == MediaType.FILE) kindOf(row.path).value else null
                    if (type.value == row.mediaType && kind == row.fileKind) continue
                    dao.setFileKind(row.path, type.value, kind)
                    if (type.value != row.mediaType) {
                        dao.deleteAnalyses(row.path)
                        renameKeptGroups(row.path, row.mediaType, type.value)
                    }
                    changed++
                }
                dao.putMeta(IndexMetaRow(FILE_KINDS_KEY, FILE_KINDS_VERSION))
            }
        } finally {
            if (changed != 0) fileWrites.incrementAndGet()
        }
    }

    /**
     * What the walk need not sniff again: every row, but only the photos and videos while [HEAD_RULES_VERSION] is above the
     * one the file and audio rows were sniffed with, so the walk reads the head of every file and audio file again.
     */
    suspend fun indexedForWalk(): List<MediaRef> = if ((dao.meta(HEAD_RULES_KEY) ?: 0) >= HEAD_RULES_VERSION) images() else images(PHOTOS_AND_VIDEOS)

    /**
     * Stores [HEAD_RULES_VERSION] after a walk that listed the roots in [walked] in full, when every file and audio row lies under one
     * of them: the walk read the head of each with these rules. A file row elsewhere, such as on a card that is not mounted,
     * keeps the version back. No row changes with it, and a version already stored is not written again.
     */
    suspend fun setHeadRulesWalked(walked: Collection<File>) {
        if (walked.isEmpty() || (dao.meta(HEAD_RULES_KEY) ?: 0) >= HEAD_RULES_VERSION) return
        if (dao.filePaths().all { path -> walked.any { File(path).startsWith(it) } }) dao.putMeta(IndexMetaRow(HEAD_RULES_KEY, HEAD_RULES_VERSION))
    }

    /** The file the index holds at [path], as it was when recorded, or null when it holds none. */
    suspend fun media(path: String): MediaRef? = dao.refs(listOf(path)).firstOrNull()?.let(::ref)

    /**
     * Removes rows from the index, with everything stored about them. Files on disk are untouched. Forgetting only file rows
     * moves [filesVersion] alone.
     */
    suspend fun forget(paths: Collection<String>) {
        var removed = -1
        var files = 0
        try {
            removed = db.withTransaction {
                paths.chunked(SQL_VARIABLES).sumOf { chunk ->
                    files += dao.fileCount(chunk)
                    dao.forget(chunk)
                }
            }
        } finally {
            // As [deleteOn]: only when a row went, by its media type, and both when the block threw.
            if (files > 0 || removed < 0) fileWrites.incrementAndGet()
            if (removed != 0 && removed != files) writes.incrementAndGet()
        }
    }

    /**
     * [forget] for the trash's purge: only rows still TRASHED go. A new file at the path of a purged image has a row
     * of its own, with a state the user chose, and it stays.
     */
    suspend fun forgetTrashed(paths: Collection<String>) = deleteOn({ paths.chunked(SQL_VARIABLES).flatMap { dao.trashedMediaTypes(it) } }) {
        paths.chunked(SQL_VARIABLES).sumOf { dao.forgetTrashed(it) }
    }

    /** The photos or the videos whose metadata was never read, leaving out the unreadable ones. Every file row has none. */
    suspend fun withoutMetadata(mediaType: MediaType): List<MediaRef> = dao.withoutMetadata(mediaType.value).map(::ref)

    /**
     * The audio files out of the trash whose duration was never read, the ones the duration step reads. A read that failed
     * stored nothing, so the next scan tries again, and the file is never unreadable for it (docs/design.md §4).
     */
    suspend fun audioWithoutDuration(): List<MediaRef> = dao.audioWithoutDuration().map(::ref)

    /**
     * Stores an audio file's duration, which the walk drops when the file changes. No ranking reads it, so it moves neither
     * [version] nor [filesVersion]: the scan stores 24,000 of them on a phone full of voice notes (docs/design.md §4).
     */
    suspend fun setDuration(path: String, durationMs: Long) = require(dao.setDuration(path, durationMs), path)

    /** The duration of every audio file that has one, by path. */
    suspend fun audioDurations(): Map<String, Long> = dao.audioDurations().associate { it.path to it.durationMs }

    /** Marks an image whose header can't be decoded, so it isn't retried until it changes. */
    suspend fun setUnreadable(path: String) = writeOn(listOf(path)) { require(dao.setUnreadable(path), path) }

    suspend fun unreadable(): List<String> = dao.unreadable()

    suspend fun setMetadata(path: String, metadata: ImageMetadata) = write {
        require(
            dao.setMetadata(
                path,
                metadata.width,
                metadata.height,
                metadata.mime,
                metadata.cameraMake,
                metadata.cameraModel,
                metadata.capturedAt?.format(ISO_SECONDS),
            ),
            path,
        )
    }

    suspend fun metadata(path: String): ImageMetadata? = dao.metadata(path)?.let(::metadata)

    suspend fun setVideoMetadata(path: String, metadata: VideoMetadata) = write {
        require(
            dao.setVideoMetadata(
                path,
                metadata.width,
                metadata.height,
                metadata.durationMs,
                metadata.frameRate,
                metadata.bitrate,
                metadata.hasAudio,
                metadata.videoCodec,
                metadata.hdr,
                metadata.capturedAt?.format(ISO_SECONDS),
                metadata.capturedInstant,
            ),
            path,
        )
    }

    suspend fun videoMetadata(path: String): VideoMetadata? = dao.videoMetadata(path)?.let(::videoMetadata)

    /** The metadata of every video that has it, by path: one query, where a group detector would make one per video. */
    suspend fun allVideoMetadata(): Map<String, VideoMetadata> = dao.allVideoMetadata().associate { it.path to videoMetadata(it.metadata) }

    private fun videoMetadata(row: StoredVideoMetadata) = VideoMetadata(
        row.width,
        row.height,
        row.durationMs,
        row.frameRate,
        row.bitrate,
        row.hasAudio == true,
        row.videoCodec,
        row.hdr == true,
        row.capturedAt?.let { LocalDateTime.parse(it) },
        row.capturedInstant,
    )

    /** The metadata of every image that has it, by path: one query, where a group detector would make one per image. */
    suspend fun allMetadata(): Map<String, ImageMetadata> = dao.allMetadata().associate { it.path to metadata(it.metadata) }

    suspend fun setContentHash(path: String, digest: String) = writeOn(listOf(path)) { require(dao.setContentHash(path, digest), path) }

    suspend fun contentHash(path: String): String? {
        requireRecorded(path)
        return dao.contentHash(path)
    }

    /** Stored as hex text: SQLite integers are signed and a hash may use all 64 bits. */
    suspend fun setPerceptualHash(path: String, hash: ULong) = write { require(dao.setPerceptualHash(path, hash.toString(16).padStart(16, '0')), path) }

    suspend fun perceptualHash(path: String): ULong? {
        requireRecorded(path)
        return dao.perceptualHash(path)?.toULong(16)
    }

    suspend fun hashedPaths(): Set<String> = dao.hashedPaths().toSet()

    /** The perceptual hash of every image that has one, by path, as [allMetadata] does for metadata. */
    suspend fun perceptualHashes(): Map<String, ULong> = dao.perceptualHashes().associate { it.path to it.perceptualHash.toULong(16) }

    /** The review state of every image by path, for a pass that must tell whether a review action changed one meanwhile. */
    suspend fun reviewStates(): Map<String, ReviewState> = dao.states().associate { row -> row.path to ReviewState.of(row.reviewState) }

    /**
     * Deletes every stored embedding and nothing else: the next pipeline run computes them again.
     * A plain DELETE leaves the file as big as it was, so the pages go back to the system with a
     * VACUUM, which can't run inside a transaction or while another statement is running: call
     * it when no scan is.
     */
    suspend fun deleteEmbeddings() = write {
        dao.deleteAllEmbeddings()
        dao.deleteAllFrameEmbeddings()
        withContext(Dispatchers.IO) { db.openHelper.writableDatabase.execSQL("VACUUM") }
    }

    /** The images with an embedding and the videos with frames: what "Analysis data" counts in Settings. */
    suspend fun embeddingCount(): Int = dao.embeddingCount() + dao.framedVideoCount()

    /** The images the index holds, videos left out: the home shows the empty index while this is 0. */
    suspend fun imageCount(): Int = dao.imageCount()

    /**
     * What the embeddings take in the file, estimated as one page each. A 512-dimension vector is 2 KB, so with its
     * key a row fills a bit more than half a 4 KB page and the next row does not fit beside it.
     * shortcut: wrong for vectors much smaller or larger than a page, when the model changes. (`dbstat` is not in
     * Android's SQLite, so the real figure is not available.)
     */
    suspend fun embeddingBytes(): Long = (dao.embeddingCount() + dao.frameEmbeddingCount()) * withContext(Dispatchers.IO) { db.openHelper.readableDatabase.pageSize }

    /** What the database takes on disk, its write-ahead log included. */
    suspend fun fileBytes(): Long = withContext(Dispatchers.IO) {
        val path = db.openHelper.readableDatabase.path ?: return@withContext 0L
        listOf("", "-wal", "-shm").sumOf { File(path + it).length() }
    }

    /** Drops what these detectors stored for these images, signals included, so a run analyzes them again. */
    suspend fun forgetAnalyses(paths: Collection<String>, detectorIds: Collection<String>) = deleteOn({ paths.chunked(SQL_VARIABLES).flatMap { dao.analyzedMediaTypes(it, detectorIds.toList()) } }) {
        paths.chunked(SQL_VARIABLES).sumOf { dao.forgetAnalyses(it, detectorIds.toList()) }
    }

    suspend fun setEmbeddings(model: String, modelVersion: Int, vectors: Map<String, FloatArray>) = writeTransaction {
        for ((path, vector) in vectors) {
            requireRecorded(path)
            dao.putEmbedding(EmbeddingRow(path, model, modelVersion, bytes(vector)))
        }
    }

    /** The capture time of every camera photo (a photo with one, in a camera folder, screenshots left out), which reads no embedding. A time that does not parse is left out. */
    suspend fun cameraCaptures(): Map<String, LocalDateTime> = dao.cameraCaptures().mapNotNull { row ->
        runCatching { LocalDateTime.parse(row.capturedAt) }.getOrNull()?.let { row.path to it }
    }.toMap()

    /** The stored embeddings of these [paths] only, in chunks the database takes. */
    suspend fun embeddingsOf(model: String, modelVersion: Int, paths: Collection<String>): Map<String, FloatArray> = paths.chunked(EMBEDDINGS_OF_CHUNK).flatMap { dao.embeddingsOf(model, modelVersion, it) }.associate { row -> row.path to floats(row.vector) }

    /** What SHORT_CLIPS reads besides the videos, as counts that change when it does: the videos with frame measures, the camera photos, and those with an embedding. */
    suspend fun shortClipInputs(model: String, modelVersion: Int, framesVersion: Int): String = "${dao.measuredVideoCount(framesVersion)}:${dao.cameraPhotoCount()}:${dao.embeddedCameraPhotoCount(model, modelVersion)}"

    /** Every stored embedding of this model version, loaded at once for group detectors. */
    suspend fun embeddings(model: String, modelVersion: Int): Map<String, FloatArray> = dao.embeddings(model, modelVersion).associate { row -> row.path to floats(row.vector) }

    /**
     * Replaces the video's frames of this model, by their time in milliseconds, taken at [framesVersion], and the [measures] of the
     * same frames in the same transaction.
     */
    suspend fun setFrameEmbeddings(path: String, model: String, modelVersion: Int, framesVersion: Int, vectors: Map<Long, FloatArray>, measures: Map<Long, FrameMeasures> = emptyMap()) = writeTransaction {
        requireRecorded(path)
        dao.deleteFrameEmbeddings(path, model)
        dao.putFrameEmbeddings(vectors.map { (timeMs, vector) -> FrameEmbeddingRow(path, model, modelVersion, framesVersion, timeMs, bytes(vector)) })
        dao.deleteFrameMeasures(path)
        dao.putFrameMeasures(
            measures.map { (timeMs, m) -> FrameMeasuresRow(path, framesVersion, timeMs, m.peakVariance, m.p1, m.p5, m.p95, m.p99, m.faces, m.faceConfidence, m.faceArea) },
        )
    }

    /** Every video's frame measures of this frames version, in the order of their times. */
    suspend fun frameMeasures(framesVersion: Int): Map<String, List<FrameMeasures>> = dao.frameMeasures(framesVersion)
        .groupBy({ it.path }, { FrameMeasures(it.peakVariance, it.p1, it.p5, it.p95, it.p99, it.faces, it.faceConfidence, it.faceArea) })

    /** Every video's frames of these versions, by time, in the order of their times. */
    suspend fun frameEmbeddings(model: String, modelVersion: Int, framesVersion: Int): Map<String, Map<Long, FloatArray>> = dao.frameEmbeddings(model, modelVersion, framesVersion)
        .groupBy { it.path }
        .mapValues { (_, rows) -> rows.associate { it.timeMs to floats(it.vector) } }

    /** [frameEmbeddings] without the vectors: what the frames step compares with the rule. */
    suspend fun sampledTimes(model: String, modelVersion: Int, framesVersion: Int): Map<String, List<Long>> = dao.sampledTimes(model, modelVersion, framesVersion).groupBy({ it.path }, { it.timeMs })

    /**
     * The videos whose metadata was read, readable and out of the trash, with their duration, leaving out those whose frames did
     * not read at [framesVersion]: the ones the frames step samples.
     */
    suspend fun readVideos(framesVersion: Int): List<IndexedVideo> = dao.readVideos(framesVersion).map { IndexedVideo(MediaRef(it.path, it.size, it.mtimeNs, MediaType.of(it.mediaType)), it.unreadable, it.durationMs, it.pixels) }

    /** Marks a video whose frames do not read, so it is not decoded again at this version. */
    suspend fun setFramesUnreadable(path: String, framesVersion: Int) = write { require(dao.setFramesUnreadable(path, framesVersion), path) }

    suspend fun analyzedPaths(detectorId: String, detectorVersion: Int): Set<String> = dao.analyzedPaths(detectorId, detectorVersion).toSet()

    /**
     * [analyzedPaths] of several detectors, by id, from one read of the table: no index starts with the detector, so
     * each read goes through every row.
     */
    suspend fun analyzedPaths(versions: Map<String, Int>): Map<String, Set<String>> {
        if (versions.isEmpty()) return emptyMap()
        val analyzed = dao.analyses(versions.keys.toList()).filter { versions[it.detectorId] == it.detectorVersion }.groupBy({ it.detectorId }, { it.path })
        return versions.keys.associateWith { analyzed[it].orEmpty().toSet() }
    }

    suspend fun embeddedPaths(model: String, modelVersion: Int): Set<String> = dao.embeddedPaths(model, modelVersion).toSet()

    /** The images a per-image detector must read: not unreadable, not a video, and not in the trash, where the scan no longer looks. */
    suspend fun readableNotTrashed(): List<String> = dao.readableNotTrashed()

    /** Replaces whatever this detector stored for the image, from any version. */
    suspend fun setSignals(path: String, detectorId: String, detectorVersion: Int, signals: List<Signal>) = setSignalsOfMany(detectorId, detectorVersion, mapOf(path to signals))

    /** [setSignals] for many images in one transaction, as group detectors need. */
    suspend fun setSignalsOfMany(detectorId: String, detectorVersion: Int, signals: Map<String, List<Signal>>) = writeOn(signals.keys) {
        for ((path, imageSignals) in signals) {
            requireRecorded(path)
            dao.deleteAnalysis(path, detectorId)
            dao.insertAnalysis(AnalysisRow(path, detectorId, detectorVersion))
            // A detector that had not run when the image was kept has nothing to be new against: its first result is seen.
            if (dao.keptWithoutDetector(path, detectorId)) {
                dao.insertKeptSignals(imageSignals.map { it.identity }.map { KeptSignalRow(path, it.kind.value, it.group, it.role) })
                dao.insertKeptDetectors(listOf(KeptDetectorRow(path, detectorId)))
            }
            dao.insertSignals(signalRows(path, imageSignals))
        }
    }

    /**
     * [setSignalsOfMany] for a group detector, which hands over every image of the library at each run although few of
     * them change. An image keeps its rows, ids included, when replacing them would leave it with the same rows in the
     * same order: the same version and signals, and those signals already after the image's others, where new ids put
     * them. The others are replaced as [setSignalsOfMany] does, and a missing image throws [NoSuchElementException] and
     * writes nothing, as there. Four reads replace the four statements an image that took. Android only: the lab writes
     * every image. Returns how many images it rewrote.
     */
    suspend fun setGroupSignals(detectorId: String, detectorVersion: Int, signals: Map<String, List<Signal>>): Int {
        // As writeOn, by the rows it rewrites: a run hands over every image and rewrites few.
        var touched = Touched(media = true, files = true)
        try {
            return db.withTransaction { storeGroupSignals(detectorId, detectorVersion, signals).also { (_, rows) -> touched = rows }.first }
        } finally {
            bump(touched)
        }
    }

    private suspend fun storeGroupSignals(detectorId: String, detectorVersion: Int, signals: Map<String, List<Signal>>): Pair<Int, Touched> {
        val versions = dao.analyses(listOf(detectorId)).associate { it.path to it.detectorVersion }
        // An analyses row goes with its image, so only a path without one can be missing.
        val unanalyzed = signals.keys.filter { it !in versions }
        val recorded = HashSet<String>()
        unanalyzed.chunked(SQL_VARIABLES).forEach { paths -> dao.refs(paths).mapTo(recorded) { it.path } }
        unanalyzed.firstOrNull { it !in recorded }?.let { require(0, it) }
        val stored = dao.detectorSignals(detectorId).groupBy { it.path }
        val lastOther = dao.lastOtherSignals(detectorId).associate { it.path to it.id }
        val rows = signals.mapValues { (path, imageSignals) -> signalRows(path, imageSignals) }
        val changed = rows.filter { (path, new) ->
            val old = stored[path].orEmpty()
            versions[path] != detectorVersion || old.map { it.copy(id = 0) } != new || old.isNotEmpty() && old.first().id < (lastOther[path] ?: 0)
        }
        changed.keys.filter { it in versions }.chunked(SQL_VARIABLES).forEach { dao.forgetAnalyses(it, listOf(detectorId)) }
        dao.insertAnalyses(changed.keys.map { AnalysisRow(it, detectorId, detectorVersion) })
        dao.insertSignals(changed.values.flatten())
        // A detector that had not run when the image was kept has nothing to be new against: its first result is seen.
        val kept = dao.keptWithoutDetector(detectorId).filter { it in signals }
        dao.insertKeptSignals(kept.flatMap { path -> signals.getValue(path).map { it.identity }.map { KeptSignalRow(path, it.kind.value, it.group, it.role) } })
        dao.insertKeptDetectors(kept.map { KeptDetectorRow(it, detectorId) })
        return changed.size to touchedBy(changed.keys + kept)
    }

    suspend fun groupFingerprint(detectorId: String, detectorVersion: Int): String? = dao.groupFingerprint(detectorId, detectorVersion)?.let { groupRun(it).first() }

    /** The paths whose content hash failed in the run that stored the fingerprint. */
    suspend fun groupHashFailed(detectorId: String, detectorVersion: Int): List<String> = dao.groupFingerprint(detectorId, detectorVersion)?.let { groupRun(it).drop(1) }.orEmpty()

    /**
     * The paths go in the fingerprint's column, as a JSON array with it, so the schema stays as it is. A run on the other
     * files or on audio, `<detector>:file` or `<detector>:audio`, moves [filesVersion] and not [version]: it changes nothing
     * the review's ranking holds.
     */
    suspend fun setGroupFingerprint(detectorId: String, detectorVersion: Int, fingerprint: String, hashFailed: Collection<String> = emptyList()) {
        val stored = if (hashFailed.isEmpty()) fingerprint else JSONArray(listOf(fingerprint) + hashFailed).toString()
        val files = MediaType.entries.any { it !in PHOTOS_AND_VIDEOS && detectorId.endsWith(":${it.value}") }
        try {
            dao.putGroupRun(GroupRunRow(detectorId, detectorVersion, stored))
        } finally {
            bump(Touched(media = !files, files = files))
        }
    }

    suspend fun isAnalyzed(path: String, detectorId: String, detectorVersion: Int): Boolean = dao.analyses(path, detectorId, detectorVersion) > 0

    suspend fun signals(path: String): List<Signal> = dao.signals(path).map(::signal)

    /**
     * Keeping an image also records the signals it has now: only a different one brings it back
     * among the candidates (docs/design.md §6.3).
     */
    suspend fun setReviewState(path: String, state: ReviewState) = writeOn(listOf(path)) {
        require(dao.setReviewState(path, state.value), path)
        dao.deleteKeptSignals(path)
        dao.deleteKeptDetectors(path)
        if (state == ReviewState.KEPT) {
            dao.keepRanDetectors(path)
            dao.insertKeptSignals(
                signals(path).map { it.identity }.map { KeptSignalRow(path, it.kind.value, it.group, it.role) },
            )
        }
    }

    /** The signals the image had when the user kept it, empty if it was never kept. */
    suspend fun keptSignals(path: String): Set<SignalIdentity> = dao.keptSignals(path).map { SignalIdentity(Kind.of(it.category), it.groupId, it.role) }.toSet()

    /** The ids of the detectors that had stored a result when the user kept it, empty if it was never kept. */
    suspend fun keptDetectors(path: String): Set<String> = dao.keptDetectors(path).toSet()

    /**
     * Puts back a state and the kept signals that went with it, as [setReviewState] cannot: it records the
     * signals the image has now. Returns false, and writes nothing, for an image that has no row.
     */
    suspend fun restoreReviewState(path: String, state: ReviewState, kept: Set<SignalIdentity>, detectors: Set<String>): Boolean = writeOn(listOf(path)) {
        if (dao.setReviewState(path, state.value) == 0) return@writeOn false
        dao.deleteKeptSignals(path)
        dao.insertKeptSignals(kept.map { KeptSignalRow(path, it.kind.value, it.group, it.role) })
        dao.deleteKeptDetectors(path)
        dao.insertKeptDetectors(detectors.map { KeptDetectorRow(path, it) })
        true
    }

    suspend fun reviewState(path: String): ReviewState {
        val value = dao.reviewState(path) ?: throw NoSuchElementException("image not in the index: $path")
        return ReviewState.of(value)
    }

    suspend fun excludedFolders(): List<String> = dao.excludedFolders()

    /** Stored without a trailing separator, which [isExcluded][io.github.bert0ns.anteater.folders.isExcluded] relies on. */
    suspend fun excludeFolder(path: String) = write { dao.insertExcludedFolder(ExcludedFolderRow(File(path).path)) }

    suspend fun removeExcludedFolder(path: String) = write { dao.deleteExcludedFolder(path) }

    /** Every indexed image not in the trash, with its path, size, and mtime. No video: the review and the scan steps are for images. */
    suspend fun notTrashed(): List<MediaRef> = dao.notTrashed().map(::ref)

    /** Every indexed image and video not in the trash, files left out, for the storage map and the figures in Settings, which apply the exclusions or not as they need (#386). */
    suspend fun notTrashedMedia(): List<MediaRef> = dao.notTrashedMedia().map(::ref)

    /** Every indexed file not in the trash, photos, videos and audio left out. */
    suspend fun notTrashedFiles(): List<MediaRef> = dao.notTrashedFiles().map(::ref)

    /** Every indexed file and audio file not in the trash: what the hidden app folder rules apply to. */
    suspend fun notTrashedFilesAndAudio(): List<MediaRef> = dao.notTrashedFilesAndAudio().map(::ref)

    /**
     * How many files, and how many bytes, each folder holds by kind, trash left out: the one aggregate the storage map and Settings
     * read, so they never load the file rows (docs/design.md §7). The exclusions and the hidden app folders are the caller's to apply.
     */
    suspend fun fileTotals(): List<FileTotal> = dao.fileTotals().map(::fileTotal)

    /**
     * Every video the user has not reviewed, largest first: not in the trash and not kept. The excluded folders are the
     * caller's to apply. [IndexedVideo.durationMs] is null until the video steps have read the file (docs/design.md §6.5).
     */
    suspend fun unreviewedVideos(): List<IndexedVideo> = dao.unreviewedVideos().map { IndexedVideo(MediaRef(it.path, it.size, it.mtimeNs, MediaType.of(it.mediaType)), it.unreadable, it.durationMs, it.pixels) }

    /** Every file that is not in the trash, kept ones included, largest first and then by path. */
    suspend fun storageItems(): List<StorageItem> = dao.storageItems(storageQuery()).map {
        val type = MediaType.of(it.mediaType)
        StorageItem(
            MediaRef(it.path, it.size, it.mtimeNs, type),
            kept = it.reviewState == ReviewState.KEPT.value,
            unreadable = it.unreadable,
            durationMs = it.durationMs,
            pixels = it.pixels,
            kind = if (type == MediaType.FILE) it.fileKind?.let(FileKind::of) ?: FileKind.OTHER else null,
            compressed = it.compressed,
            installedApk = it.installedApk,
            source = it.source?.let(AudioSource::valueOf),
            day = it.day?.let(LocalDate::parse),
        )
    }

    /** Up to [limit] unreviewed files of [kind] (any when null) that come after [after] in the order of "Largest files", largest first. */
    suspend fun largestFiles(kind: FileKind?, after: MediaRef?, limit: Int): List<Pair<MediaRef, FileKind>> = dao.largestFiles(kind?.value, after?.size ?: Long.MAX_VALUE, after?.path.orEmpty(), limit).map { MediaRef(it.path, it.size, it.mtimeNs, MediaType.FILE) to (it.fileKind?.let(FileKind::of) ?: FileKind.OTHER) }

    /** The unreviewed files by folder and kind, for the Files tab (docs/design.md §8). */
    suspend fun unreviewedFileTotals(): List<FileTotal> = dao.unreviewedFileTotals().map(::fileTotal)

    /**
     * Up to [limit] unreviewed audio files of [source] (any when null) that come after [after] in the order of "Largest audio":
     * largest first, then by path. With a [period] of days, weeks or months, the newest period comes first and that order holds
     * inside it. The day of a file is the one in its voice note name when it has one, since a restored backup resets the mtime,
     * and its mtime's otherwise. It only orders the list (D5).
     */
    suspend fun largestAudio(source: AudioSource?, period: ChronoUnit?, firstDayOfWeek: DayOfWeek, after: IndexedAudio?, limit: Int): List<IndexedAudio> = dao.largestAudio(largestAudioQuery(source, period, firstDayOfWeek, after, limit))
        .map { IndexedAudio(MediaRef(it.path, it.size, it.mtimeNs, MediaType.AUDIO), it.bucket.takeIf(String::isNotEmpty)?.let(LocalDate::parse), it.durationMs) }

    /**
     * The audio by folder and source, trash left out, and only the unreviewed with [unreviewedOnly]: what the Audio tab, Settings and
     * the storage map read, so none of them loads the audio rows. The exclusions and the hidden app folders are the caller's to apply.
     */
    suspend fun audioTotals(unreviewedOnly: Boolean = false): List<AudioTotal> {
        val state = if (unreviewedOnly) "review_state = 'unreviewed'" else "review_state != 'trashed'"
        return dao.audioTotals(
            SimpleSQLiteQuery(
                "SELECT rtrim(rtrim(path, replace(path, '/', '')), '/') AS folder, $AUDIO_SOURCE_SQL AS source, count(*) AS count, sum(size) AS bytes " +
                    "FROM images WHERE media_type = 'audio' AND $state GROUP BY folder, source",
            ),
        ).map { AudioTotal(it.folder, AudioSource.valueOf(it.source), it.count, it.bytes) }
    }

    /** Whether the index holds an audio file, reviewed or not: false until a scan has recorded one. */
    suspend fun hasAudio(): Boolean = dao.hasAudio()

    /** Whether the index holds a file, reviewed or not: false until a scan has recorded one. */
    suspend fun hasFiles(): Boolean = dao.hasFiles()

    /** Whether the index holds a video, reviewed or not: false until a scan has found one. */
    suspend fun hasVideos(): Boolean = dao.hasVideos()

    /** Whether an unreviewed, readable video is larger than [pixels], or of a size the video steps have not read yet. */
    suspend fun hasVideosAbove(pixels: Long): Boolean = dao.hasVideosAbove(pixels)

    /** The videos out of the trash whose metadata the video steps have not read, unreadable ones aside: what "Scan videos" has left to do. */
    suspend fun videosWaiting(): Int = dao.videosWaiting()

    /** The EXIF capture time of each image that has one, to order the review by date. The ranker never sees it. A time that does not parse is left out. */
    suspend fun capturedAt(): Map<String, LocalDateTime> = dao.capturedAt().mapNotNull { row ->
        runCatching { LocalDateTime.parse(row.capturedAt) }.getOrNull()?.let { row.path to it }
    }.toMap()

    /**
     * The files, or the audio, with a signal of one of [categories], as the ranker takes them: what the categories of the
     * Files or the Audio tab list. Apart from [indexedMedia], so the Photos and Videos tabs never load a file or audio row.
     */
    suspend fun flaggedFiles(mediaType: MediaType, categories: Set<Category>): List<IndexedMedia> {
        val values = categories.map { it.value }
        return readTransaction {
            val signals = dao.flaggedSignals(mediaType.value, values).groupBy({ it.path }, ::signal)
            val seen = dao.flaggedKeptSignals(mediaType.value, values).groupBy({ it.path }) { SignalIdentity(Kind.of(it.category), it.groupId, it.role) }
            dao.flaggedFiles(mediaType.value, values).map { row ->
                IndexedMedia(MediaRef(row.path, row.size, row.mtimeNs, mediaType), ReviewState.of(row.reviewState), signals[row.path].orEmpty(), seen[row.path].orEmpty().toSet(), durationMs = row.durationMs)
            }
        }
    }

    /**
     * Every image and video with its review state and signals, as the ranker takes them. The review lists a video only in the
     * categories that have a video detector (docs/design.md §5). Never a file: the states query leaves out the file rows, and a
     * file's signals, which the signal reads still load, find no row to go with.
     */
    suspend fun indexedMedia(): List<IndexedMedia> = traceSuspend("Index.indexedMedia") {
        readTransaction {
            val signals = dao.allSignals().groupBy({ it.path }, ::signal)
            val seen = dao.allKeptSignals().groupBy({ it.path }) { SignalIdentity(Kind.of(it.category), it.groupId, it.role) }
            dao.statesNow().map { row ->
                IndexedMedia(
                    MediaRef(row.path, row.size, row.mtimeNs, MediaType.of(row.mediaType)),
                    ReviewState.of(row.reviewState),
                    signals[row.path].orEmpty(),
                    seen[row.path].orEmpty().toSet(),
                    row.unreadable,
                    row.durationMs,
                    row.pixels,
                )
            }
        }
    }

    /**
     * Replaces an indexed photo at [oldPath] with a compressed copy at a new path (e.g. PNG converted to WebP, §9).
     * Also records a file that "Organize Downloads" moved (§8), with its kind when it is a [MediaType.FILE].
     * Carries over the original row's review state, drops both [oldPath] and any stale row at [copy.path] (such as a
     * `TRASHED` row left by an earlier Undo), and records [copy] so the next scan analyzes it. When [onlyIfPresent] is
     * true and [oldPath] is already gone (for example during crash recovery after the index was already updated), leaves
     * [copy.path] untouched.
     */
    suspend fun replaceCompressedPath(oldPath: String, copy: MediaRef, onlyIfPresent: Boolean = false) = writeTransaction {
        val state = dao.reviewState(oldPath)
        if (onlyIfPresent && state == null) return@writeTransaction
        dao.forget(listOf(oldPath, copy.path))
        val fileKind = if (copy.mediaType == MediaType.FILE) kindOf(copy.path).value else null
        dao.insertImage(ImageRow(copy.path, copy.size, copy.mtimeNs, reviewState = state ?: ReviewState.UNREVIEWED.value, mediaType = copy.mediaType.value, fileKind = fileKind))
    }

    /** Photos (JPEG, WebP, PNG, HEIC), by the mime their header gave, whose headers were not read with the current rules (docs/design.md §9). Never a video. */
    suspend fun jpegsToRead(): List<MediaRef> = dao.jpegsToRead(JPEG_RULES_VERSION).map(::ref)

    /** Stores what the scan read from a JPEG. Leaves [version] alone: it changes no ranking. */
    suspend fun setJpeg(path: String, info: JpegInfo) = putJpeg(path, info, null, null)

    /**
     * Stores what the compress page needs of a JPEG the app has just put at [path] itself, a compressed copy or a
     * restored original, so the page lists it before a scan reads it (docs/design.md §9). The resolution goes on the
     * `jpegs` row and not in the metadata, and [jpegsToRead] still lists the row: the scan reads the file's metadata and
     * headers, as for any changed file, and its own row replaces this one.
     */
    suspend fun setJpegBeforeScan(path: String, info: JpegInfo, width: Int, height: Int) = putJpeg(path, info, width, height)

    private suspend fun putJpeg(path: String, info: JpegInfo, width: Int?, height: Int?) = db.withTransaction {
        requireRecorded(path)
        dao.putJpeg(
            JpegRow(
                path, JPEG_RULES_VERSION, info.status.id, info.gainMap, info.quality, info.marker != null,
                info.marker?.version, info.marker?.level, info.marker?.compressedAt,
                info.losses.reEdit, info.losses.depthMap, info.losses.xmp, info.losses.c2pa, width, height, info.format.id,
            ),
        )
    }

    /**
     * The photos the compress page lists (docs/design.md §9): compressible on [sdk] (HEIC only with a [heicEncoder]),
     * not trashed and in no excluded folder, largest first. Those with the marker are among them, for the page to show apart.
     */
    suspend fun compressible(sdk: Int, heicEncoder: Boolean = false): List<CompressibleImage> {
        val excluded = dao.excludedFolders()
        return dao.eligibleJpegs(JPEG_RULES_VERSION).map { row ->
            val j = row.jpeg
            val marker = if (j.compressed) Marker(j.markerVersion, j.markerLevel, j.markerCompressedAt) else null
            val info = JpegInfo(JpegStatus.of(j.status), j.gainMap, j.quality, marker, Losses(j.reEdit, j.depthMap, j.xmp, j.c2pa), PhotoFormat.of(j.format))
            CompressibleImage(j.path, row.size, row.width, row.height, info)
        }.filter { it.info.compressible(sdk, heicEncoder) && !isExcluded(it.path, excluded) }
    }

    /** How many JPEGs each status has, with and without a gain map, for the log a scan writes. */
    suspend fun jpegCounts(): List<StoredJpegCount> = dao.jpegCounts()

    /** Videos whose boxes were not read with the current rules (docs/design.md §9), so a video scanned before them is read too. */
    suspend fun videosToRead(): List<MediaRef> = dao.videosToRead(VIDEO_RULES_VERSION).map(::ref)

    /** Stores what the scan read from a video's boxes. Leaves [version] alone, as [setJpeg] does: it changes no ranking. */
    suspend fun setVideo(path: String, info: VideoInfo) = db.withTransaction {
        requireRecorded(path)
        val slow = info.slowMotion
        dao.putVideo(
            VideoRow(
                path, VIDEO_RULES_VERSION, info.status.id, info.transfer.id, info.tracks.video, info.tracks.audio, info.tracks.other,
                slow?.startMs, slow?.endMs, slow?.mode,
            ),
        )
    }

    /** What the scan read from [path]'s boxes, or null before it has, or after the file changed. */
    suspend fun video(path: String): VideoInfo? = dao.video(path)?.let { row ->
        val slow = if (row.slowStartMs != null && row.slowEndMs != null && row.slowMode != null) SlowMotion(row.slowStartMs, row.slowEndMs, row.slowMode) else null
        VideoInfo(VideoStatus.of(row.status), HdrTransfer.of(row.hdrTransfer), Tracks(row.videoTracks, row.audioTracks, row.otherTracks), slow)
    }

    /**
     * The videos the compress page lists (docs/design.md §8, §9): eligible, with their metadata read, not trashed and in no
     * excluded folder, largest first. Null until a video scan has filled the `videos` table, so the page can say so.
     */
    suspend fun compressibleVideos(): List<CompressibleVideo>? {
        if (!dao.hasVideoRows()) return null
        val excluded = dao.excludedFolders()
        return dao.eligibleVideos(VIDEO_RULES_VERSION).mapNotNull { row ->
            val slow = if (row.slowStartMs != null && row.slowEndMs != null && row.slowMode != null) SlowMotion(row.slowStartMs, row.slowEndMs, row.slowMode) else null
            // The compressor refuses these, so the page does not offer them.
            if (slow != null && (slow.mode !in 1..MAX_SLOW_MOTION_MODE || slow.startMs > slow.endMs)) return@mapNotNull null
            if (isExcluded(row.path, excluded)) return@mapNotNull null
            CompressibleVideo(row.path, row.size, row.width, row.height, row.durationMs, row.frameRate, HdrTransfer.of(row.hdrTransfer), row.audioTracks > 0, slow, row.mtimeNs)
        }
    }

    /** How many videos each status has, by HDR transfer, for the log a video scan writes. */
    suspend fun videoCounts(): List<StoredVideoCount> = dao.videoCounts()

    override fun close() = db.close()

    /**
     * Runs the writes of [block] in one transaction, so a scan stores many images with one commit instead of one each.
     * [block] gets the paths of [paths] that are still recorded and writes only those: inside the batch no row can go,
     * and a write for a row that went would throw and roll the whole batch back. If [block] bumped the version, it is
     * bumped once more after the commit, so a read that took the version before the commit finds it changed.
     */
    suspend fun <T> batch(paths: Collection<String>, block: suspend (recorded: Set<String>) -> T): T {
        val before = writes.get()
        val filesBefore = fileWrites.get()
        try {
            return db.withTransaction {
                val recorded = HashSet<String>()
                paths.distinct().chunked(SQL_VARIABLES).forEach { chunk -> dao.refs(chunk).mapTo(recorded) { it.path } }
                block(recorded)
            }
        } finally {
            if (writes.get() != before) writes.incrementAndGet()
            if (fileWrites.get() != filesBefore) fileWrites.incrementAndGet()
        }
    }

    /** Bumps the version after the block, even one that throws: a read that starts after the bump finds the write committed. */
    private suspend fun <T> write(block: suspend () -> T): T = try {
        block()
    } finally {
        writes.incrementAndGet()
    }

    private suspend fun <T> writeTransaction(block: suspend () -> T): T = write { db.withTransaction(block) }

    /**
     * [writeTransaction] for a write to the rows at [paths]: it moves the version of the rows it touches, [version] for a photo
     * or a video and [filesVersion] for a file. A block that throws moves both.
     */
    private suspend fun <T> writeOn(paths: Collection<String>, block: suspend () -> T): T {
        var touched = Touched(media = true, files = true)
        try {
            return db.withTransaction {
                val rows = touchedBy(paths)
                block().also { touched = rows }
            }
        } finally {
            bump(touched)
        }
    }

    /**
     * Runs the deletes of [block], which returns how many rows they removed, in one transaction, after [mediaTypes] has read
     * the media type of each row they remove. It moves the version of each media type it read, and only when a row went:
     * every scan runs these, mostly on rows that are not there, and a bump drops the review's ranking (docs/design.md §4).
     * A block that throws moves both.
     */
    private suspend fun deleteOn(mediaTypes: suspend () -> List<String>, block: suspend () -> Int) {
        var removed = -1
        var touched = Touched(media = true, files = true)
        try {
            removed = db.withTransaction {
                val rows = Touched().apply { mediaTypes().forEach(::note) }
                block().also { touched = rows }
            }
        } finally {
            if (removed != 0) bump(touched)
        }
    }

    /**
     * Runs [block] in a read-only transaction: one snapshot for all its reads, which does not take the write lock.
     * Room's `withTransaction` begins IMMEDIATE on the one writer connection, and queues behind every other Room
     * transaction, so a scan's writes would wait for the read. A deferred transaction runs on one of SQLite's reader
     * connections when the database is in WAL mode. It belongs to the thread, so [block] makes only blocking DAO calls.
     */
    private suspend fun <T> readTransaction(block: () -> T): T = withContext(Dispatchers.IO) {
        val sql = db.openHelper.writableDatabase
        sql.beginTransactionReadOnly()
        try {
            block().also { sql.setTransactionSuccessful() }
        } finally {
            sql.endTransaction()
        }
    }

    private suspend fun requireRecorded(path: String) = require(dao.count(path), path)

    private fun require(found: Int, path: String) {
        if (found == 0) throw NoSuchElementException("image not in the index: $path")
    }

    companion object {
        fun open(context: Context, name: String = "index.sqlite"): ImageIndex = ImageIndex(Room.databaseBuilder(context, IndexDatabase::class.java, name).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16).build())
    }
}

/** The day of an audio file: its voice note name's, or else its modification time's. A name's date counts only when it is a real one: SQLite before 3.46 gives `2026-02-31` back as it is. */
private val AUDIO_DAY_SQL = "coalesce(CASE WHEN date($VOICE_NOTE_DATE_SQL, '+0 days') = $VOICE_NOTE_DATE_SQL THEN $VOICE_NOTE_DATE_SQL END, " +
    "date(mtime_ns / 1000000000, 'unixepoch', 'localtime'), '1970-01-01')"

/** The query of [ImageIndex.storageItems]. */
private fun storageQuery() = SimpleSQLiteQuery(
    "SELECT path, size, mtime_ns, media_type, review_state, unreadable, duration_ms, width * height AS pixels, file_kind, " +
        "EXISTS(SELECT 1 FROM jpegs j WHERE j.path = images.path AND j.compressed) AS compressed, " +
        "EXISTS(SELECT 1 FROM signals s WHERE s.path = images.path AND s.category = '${Category.INSTALLED_APK.value}') AS installed_apk, " +
        "CASE WHEN media_type = 'audio' THEN $AUDIO_SOURCE_SQL END AS source, " +
        "CASE WHEN media_type = 'audio' THEN $AUDIO_DAY_SQL END AS day " +
        "FROM images WHERE review_state != 'trashed' ORDER BY size DESC, path",
)

/**
 * The query of [ImageIndex.largestAudio]. The size order walks `images_by_size` from the row [after] names, so a far page costs
 * what the first does. A date order computes the period of every row, so it reads all the audio, whichever the page.
 */
internal fun largestAudioQuery(source: AudioSource?, period: ChronoUnit?, firstDayOfWeek: DayOfWeek, after: IndexedAudio?, limit: Int): SimpleSQLiteQuery {
    val day = AUDIO_DAY_SQL
    val bucket = when (period) {
        null -> "''"
        ChronoUnit.DAYS -> day
        // SQLite's %w counts the days from Sunday, 0.
        ChronoUnit.WEEKS -> "date($day, '-' || ((strftime('%w', $day) - ${firstDayOfWeek.value % 7} + 7) % 7) || ' days')"
        ChronoUnit.MONTHS -> "substr($day, 1, 7) || '-01'"
        else -> error("Largest audio has no period of $period")
    }
    val args = mutableListOf<Any>()
    var sql = "SELECT path, size, mtime_ns, duration_ms, $bucket AS bucket FROM images WHERE media_type = 'audio' AND review_state = 'unreviewed'"
    if (source != null) {
        sql += " AND ($AUDIO_SOURCE_SQL) = ?"
        args.add(source.name)
    }
    if (after != null && period == null) {
        // The first condition is what the index seeks to.
        sql += " AND size <= ? AND (size < ? OR path > ?)"
        args.addAll(listOf(after.ref.size, after.ref.size, after.ref.path))
    } else if (after != null) {
        val last = after.date.toString()
        sql = "SELECT * FROM ($sql) WHERE bucket < ? OR (bucket = ? AND (size < ? OR (size = ? AND path > ?)))"
        args.addAll(listOf(last, last, after.ref.size, after.ref.size, after.ref.path))
    }
    args.add(limit)
    val order = if (period == null) "size DESC, path" else "bucket DESC, size DESC, path"
    return SimpleSQLiteQuery("$sql ORDER BY $order LIMIT ?", args.toTypedArray())
}

/** The lab writes Python's `isoformat()`: seconds always, no fraction for EXIF times. */
private val ISO_SECONDS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")

/** The keys of `index_meta`. */
private const val FILE_KINDS_KEY = "file_kinds_version"
private const val HEAD_RULES_KEY = "head_rules_version"

/** Under SQLite's limit on bound parameters per statement. */
private const val SQL_VARIABLES = 500

private fun fileTotal(row: StoredFileTotal) = FileTotal(row.folder, row.fileKind?.let(FileKind::of) ?: FileKind.OTHER, row.count, row.bytes)

private fun ref(row: StoredRef) = MediaRef(row.path, row.size, row.mtimeNs, MediaType.of(row.mediaType))

private fun metadata(row: StoredMetadata) = ImageMetadata(
    row.width,
    row.height,
    row.mime,
    row.cameraMake,
    row.cameraModel,
    row.capturedAt?.let { LocalDateTime.parse(it) },
)

/** A fingerprint is hex, so a stored value that starts with "[" is the array [setGroupFingerprint] writes. */
private fun groupRun(stored: String): List<String> = if (stored.startsWith("[")) JSONArray(stored).let { List(it.length(), it::getString) } else listOf(stored)

private fun signalRows(path: String, signals: List<Signal>) = signals.map {
    SignalRow(
        path = path,
        detectorId = it.detectorId,
        detectorVersion = it.detectorVersion,
        category = it.kind.value,
        score = it.score.toDouble(),
        evidence = JSONObject(it.evidence).toString(),
    )
}

private fun signal(row: SignalRow) = Signal(row.detectorId, row.detectorVersion, Kind.of(row.category), row.score.toFloat(), LazyEvidence(row.evidence))

/**
 * The evidence of a stored signal, parsed on first access. The ranker reads only the kind and the score of
 * most signals, so most of the JSON objects of a large index are never parsed.
 */
private class LazyEvidence(private val json: String) : AbstractMap<String, String>() {
    private val parsed: Map<String, String> by lazy {
        val obj = JSONObject(json)
        obj.keys().asSequence().associateWith { obj.getString(it) }
    }

    override val entries: Set<Map.Entry<String, String>> get() = parsed.entries

    override fun get(key: String): String? = parsed[key]

    override fun containsKey(key: String): Boolean = parsed.containsKey(key)
}

/** float32, little-endian, as the lab stores a vector. */
private fun bytes(vector: FloatArray): ByteArray = ByteBuffer.allocate(4 * vector.size).order(ByteOrder.LITTLE_ENDIAN).also { it.asFloatBuffer().put(vector) }.array()

private const val EMBEDDINGS_OF_CHUNK = 500

private fun floats(bytes: ByteArray): FloatArray = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { FloatArray(it.remaining()).also(it::get) }
