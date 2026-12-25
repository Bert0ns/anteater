// Room tables of the image index. The schema is the lab's (lab/src/anteater_lab/index.py), table
// by table and column by column, so both indexes mean the same thing; IndexSchemaTest checks it.
package io.github.bert0ns.anteater.index

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteQuery
import io.github.bert0ns.anteater.files.audioOrFile
import io.github.bert0ns.anteater.files.fileKind
import io.github.bert0ns.anteater.files.isAudioExtension
import io.github.bert0ns.anteater.model.MediaType

/**
 * Every photo or video step reads its media type only, never the file rows (docs/design.md §4). The second index is the order of
 * the largest lists, so a page of "Largest audio" reads its own rows and sorts none (§6.8).
 */
@Entity(
    tableName = "images",
    indices = [
        Index("media_type", "path", name = "images_by_media_type"),
        Index("media_type", "review_state", "size", "path", orders = [Index.Order.ASC, Index.Order.ASC, Index.Order.DESC, Index.Order.ASC], name = "images_by_size"),
    ],
)
data class ImageRow(
    @PrimaryKey val path: String,
    val size: Long,
    @ColumnInfo(name = "mtime_ns") val mtimeNs: Long,
    @ColumnInfo(name = "review_state", defaultValue = "'unreviewed'") val reviewState: String = "unreviewed",
    val width: Int? = null,
    val height: Int? = null,
    val mime: String? = null,
    @ColumnInfo(name = "camera_make") val cameraMake: String? = null,
    @ColumnInfo(name = "camera_model") val cameraModel: String? = null,
    @ColumnInfo(name = "captured_at") val capturedAt: String? = null,
    @ColumnInfo(defaultValue = "0") val unreadable: Boolean = false,
    @ColumnInfo(name = "content_hash") val contentHash: String? = null,
    @ColumnInfo(name = "perceptual_hash") val perceptualHash: String? = null,
    /** `image`, `video`, `audio` or `file`, from the source that found the file and its extension. */
    @ColumnInfo(name = "media_type", defaultValue = "'image'") val mediaType: String = "image",
    // A video's own metadata (docs/design.md §7). Its capture time goes in captured_at. duration_ms holds an audio file's duration too (§4).
    @ColumnInfo(name = "duration_ms") val durationMs: Long? = null,
    @ColumnInfo(name = "frame_rate") val frameRate: Double? = null,
    val bitrate: Long? = null,
    @ColumnInfo(name = "has_audio") val hasAudio: Boolean? = null,
    @ColumnInfo(name = "video_codec") val videoCodec: String? = null,
    val hdr: Boolean? = null,
    /** The moment [capturedAt] holds, as epoch milliseconds in UTC: a video's MP4 creation time. */
    @ColumnInfo(name = "captured_instant") val capturedInstant: Long? = null,
    /** The frame version at which a video's frames did not read: not tried again until the file or the version changes (docs/design.md §4). */
    @ColumnInfo(name = "frames_unreadable") val framesUnreadable: Int? = null,
    /** A file's kind ([io.github.bert0ns.anteater.files.FileKind]), from its extension; null on photos, videos and audio. */
    @ColumnInfo(name = "file_kind") val fileKind: String? = null,
)

/** Which detector version last analyzed an image, even if it emitted no signal. */
@Entity(
    tableName = "analyses",
    primaryKeys = ["path", "detector_id"],
    foreignKeys = [ForeignKey(ImageRow::class, ["path"], ["path"], onDelete = ForeignKey.CASCADE)],
)
data class AnalysisRow(
    val path: String,
    @ColumnInfo(name = "detector_id") val detectorId: String,
    @ColumnInfo(name = "detector_version") val detectorVersion: Int,
)

/** [id] is the only column the lab doesn't name: Room needs a primary key, and it is the rowid. */
@Entity(
    tableName = "signals",
    foreignKeys = [
        ForeignKey(
            AnalysisRow::class,
            ["path", "detector_id"],
            ["path", "detector_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("path", "detector_id", name = "signals_by_analysis")],
)
data class SignalRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val path: String,
    @ColumnInfo(name = "detector_id") val detectorId: String,
    @ColumnInfo(name = "detector_version") val detectorVersion: Int,
    val category: String,
    val score: Double,
    /** JSON object of strings. */
    val evidence: String,
)

/** Signal identities (Signal.identity) an image had when the user kept it. */
@Entity(
    tableName = "kept_signals",
    primaryKeys = ["path", "category", "group_id", "role"],
    foreignKeys = [ForeignKey(ImageRow::class, ["path"], ["path"], onDelete = ForeignKey.CASCADE)],
)
data class KeptSignalRow(
    val path: String,
    val category: String,
    @ColumnInfo(name = "group_id") val groupId: String,
    val role: String,
)

/** Ids of the detectors that had stored a result when the user kept the image. */
@Entity(
    tableName = "kept_detectors",
    primaryKeys = ["path", "detector_id"],
    foreignKeys = [ForeignKey(ImageRow::class, ["path"], ["path"], onDelete = ForeignKey.CASCADE)],
)
data class KeptDetectorRow(
    val path: String,
    @ColumnInfo(name = "detector_id") val detectorId: String,
)

@Entity(
    tableName = "embeddings",
    primaryKeys = ["path", "model"],
    foreignKeys = [ForeignKey(ImageRow::class, ["path"], ["path"], onDelete = ForeignKey.CASCADE)],
)
class EmbeddingRow(
    val path: String,
    val model: String,
    @ColumnInfo(name = "model_version") val modelVersion: Int,
    /** float32, little-endian. */
    val vector: ByteArray,
)

/** A video's frames, embedded at the times frameTimes gives (docs/design.md §7). */
@Entity(
    tableName = "frame_embeddings",
    primaryKeys = ["path", "model", "time_ms"],
    foreignKeys = [ForeignKey(ImageRow::class, ["path"], ["path"], onDelete = ForeignKey.CASCADE)],
)
class FrameEmbeddingRow(
    val path: String,
    val model: String,
    @ColumnInfo(name = "model_version") val modelVersion: Int,
    /** FRAMES_VERSION when the frames were taken: frames of another version are taken again. */
    @ColumnInfo(name = "frames_version") val framesVersion: Int,
    @ColumnInfo(name = "time_ms") val timeMs: Long,
    /** float32, little-endian. */
    val vector: ByteArray,
)

/** What the detectors that read frames keep of each of a video's frames, at the same times as [FrameEmbeddingRow] (docs/design.md §7). */
@Entity(
    tableName = "frame_measures",
    primaryKeys = ["path", "time_ms"],
    foreignKeys = [ForeignKey(ImageRow::class, ["path"], ["path"], onDelete = ForeignKey.CASCADE)],
)
class FrameMeasuresRow(
    val path: String,
    @ColumnInfo(name = "frames_version") val framesVersion: Int,
    @ColumnInfo(name = "time_ms") val timeMs: Long,
    @ColumnInfo(name = "peak_variance") val peakVariance: Double,
    val p1: Double,
    val p5: Double,
    val p95: Double,
    val p99: Double,
    val faces: Int,
    @ColumnInfo(name = "face_confidence") val faceConfidence: Double,
    @ColumnInfo(name = "face_area") val faceArea: Double,
)

/** The image set a group detector version last ran on, so unchanged sets are skipped, with the paths whose content hash failed in that run. */
@Entity(tableName = "group_runs")
data class GroupRunRow(
    @PrimaryKey @ColumnInfo(name = "detector_id") val detectorId: String,
    @ColumnInfo(name = "detector_version") val detectorVersion: Int,
    val fingerprint: String,
)

/** Folders the user excluded (docs/design.md §6.3). Their images are scanned but never candidates. */
@Entity(tableName = "excluded_folders")
data class ExcludedFolderRow(@PrimaryKey val path: String)

/** The versions of the rules the file rows were recorded with: FILE_KINDS_VERSION and HEAD_RULES_VERSION (docs/design.md §4). */
@Entity(tableName = "index_meta")
data class IndexMetaRow(@PrimaryKey val key: String, val value: Int)

/**
 * What the scan read from a JPEG's headers for the compress page (docs/design.md §9), at the rules' [version].
 * A row with [pageWidth] was written by the app itself, for a file it had just put at the path, before any scan read
 * that file: the scan still reads its metadata and headers, and its own row replaces this one.
 * Android only: compression has no lab counterpart, so the lab's schema has no such table.
 */
@Entity(
    tableName = "jpegs",
    foreignKeys = [ForeignKey(ImageRow::class, ["path"], ["path"], onDelete = ForeignKey.CASCADE)],
)
data class JpegRow(
    @PrimaryKey val path: String,
    val version: Int,
    val status: String,
    @ColumnInfo(name = "gain_map") val gainMap: Boolean,
    val quality: Int?,
    /** The file has the Anteater marker, or the cribrum one it had before the rename; the three columns after it hold its keys, null when the marker lacks one. */
    val compressed: Boolean,
    @ColumnInfo(name = "marker_version") val markerVersion: Int?,
    @ColumnInfo(name = "marker_level") val markerLevel: String?,
    @ColumnInfo(name = "marker_compressed_at") val markerCompressedAt: String?,
    @ColumnInfo(name = "re_edit") val reEdit: Boolean,
    @ColumnInfo(name = "depth_map") val depthMap: Boolean,
    val xmp: Boolean,
    val c2pa: Boolean,
    /** The resolution the compress page shows until the scan reads the file's metadata. Null on a row the scan wrote. */
    @ColumnInfo(name = "page_width") val pageWidth: Int? = null,
    @ColumnInfo(name = "page_height") val pageHeight: Int? = null,
    /** Photo format (`jpeg`, `webp`, `png` or `heic`), added in version 12 (#588). */
    @ColumnInfo(defaultValue = "'jpeg'") val format: String = "jpeg",
)

data class StoredJpeg(
    val size: Long,
    val width: Int,
    val height: Int,
    @Embedded val jpeg: JpegRow,
)

data class StoredJpegCount(val status: String, @ColumnInfo(name = "gain_map") val gainMap: Boolean, val count: Int)

/**
 * What the scan read from a video's boxes for the compress page (docs/design.md §9), at the rules' [version]: the video
 * twin of [JpegRow]. Android only: compression has no lab counterpart, so the lab's schema has no such table.
 */
@Entity(
    tableName = "videos",
    foreignKeys = [ForeignKey(ImageRow::class, ["path"], ["path"], onDelete = ForeignKey.CASCADE)],
)
data class VideoRow(
    @PrimaryKey val path: String,
    val version: Int,
    val status: String,
    /** `sdr`, `hlg` or `pq`, since the `images.hdr` column is a boolean that holds HLG and PQ alike. */
    @ColumnInfo(name = "hdr_transfer") val hdrTransfer: String,
    @ColumnInfo(name = "video_tracks") val videoTracks: Int,
    @ColumnInfo(name = "audio_tracks") val audioTracks: Int,
    @ColumnInfo(name = "other_tracks") val otherTracks: Int,
    /** Samsung's slow motion segment in milliseconds of the clip's own timeline, and its mode; all three are null for a video without one. */
    @ColumnInfo(name = "slow_start_ms") val slowStartMs: Long?,
    @ColumnInfo(name = "slow_end_ms") val slowEndMs: Long?,
    @ColumnInfo(name = "slow_mode") val slowMode: Int?,
)

/** A video the scan read as eligible, with the metadata the video steps read from it. */
data class StoredCompressibleVideo(
    val path: String,
    val size: Long,
    @ColumnInfo(name = "mtime_ns") val mtimeNs: Long,
    val width: Int,
    val height: Int,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    @ColumnInfo(name = "frame_rate") val frameRate: Double,
    @ColumnInfo(name = "hdr_transfer") val hdrTransfer: String,
    @ColumnInfo(name = "audio_tracks") val audioTracks: Int,
    @ColumnInfo(name = "slow_start_ms") val slowStartMs: Long?,
    @ColumnInfo(name = "slow_end_ms") val slowEndMs: Long?,
    @ColumnInfo(name = "slow_mode") val slowMode: Int?,
)

data class StoredVideoCount(val status: String, @ColumnInfo(name = "hdr_transfer") val hdrTransfer: String, val count: Int)

data class StoredSignalId(val path: String, val id: Long)

data class StoredRef(val path: String, val size: Long, @ColumnInfo(name = "mtime_ns") val mtimeNs: Long, @ColumnInfo(name = "media_type") val mediaType: String)

data class StoredFlaggedFile(
    val path: String,
    val size: Long,
    @ColumnInfo(name = "mtime_ns") val mtimeNs: Long,
    @ColumnInfo(name = "review_state") val reviewState: String,
    /** An audio file's length once the scan has read it (docs/design.md §4), always null for a file. */
    @ColumnInfo(name = "duration_ms") val durationMs: Long? = null,
)

data class StoredFile(
    val path: String,
    val size: Long,
    @ColumnInfo(name = "mtime_ns") val mtimeNs: Long,
    @ColumnInfo(name = "file_kind") val fileKind: String?,
)

/** A file or audio row's path and size, and the media type and kind it was recorded with. */
data class StoredKind(
    val path: String,
    val size: Long,
    @ColumnInfo(name = "media_type") val mediaType: String,
    @ColumnInfo(name = "file_kind") val fileKind: String?,
)

data class StoredAudio(
    val path: String,
    val size: Long,
    @ColumnInfo(name = "mtime_ns") val mtimeNs: Long,
    @ColumnInfo(name = "duration_ms") val durationMs: Long?,
    /** The first day of the period the file is listed under, as `YYYY-MM-DD`, or empty with no period. */
    val bucket: String,
)

data class StoredDuration(val path: String, @ColumnInfo(name = "duration_ms") val durationMs: Long)

data class StoredAudioTotal(val folder: String, val source: String, val count: Int, val bytes: Long)

data class StoredFileTotal(val folder: String, @ColumnInfo(name = "file_kind") val fileKind: String?, val count: Int, val bytes: Long)

data class StoredFrameTime(val path: String, @ColumnInfo(name = "time_ms") val timeMs: Long)

data class StoredVideo(
    val path: String,
    val size: Long,
    @ColumnInfo(name = "mtime_ns") val mtimeNs: Long,
    @ColumnInfo(name = "media_type") val mediaType: String,
    val unreadable: Boolean,
    @ColumnInfo(name = "duration_ms") val durationMs: Long?,
    /** Its width times its height, null until the video steps have read them. */
    val pixels: Long?,
)

data class StoredStorageItem(
    val path: String,
    val size: Long,
    @ColumnInfo(name = "mtime_ns") val mtimeNs: Long,
    @ColumnInfo(name = "media_type") val mediaType: String,
    @ColumnInfo(name = "review_state") val reviewState: String,
    val unreadable: Boolean,
    @ColumnInfo(name = "duration_ms") val durationMs: Long?,
    val pixels: Long?,
    @ColumnInfo(name = "file_kind") val fileKind: String?,
    val compressed: Boolean,
    @ColumnInfo(name = "installed_apk") val installedApk: Boolean,
    val source: String?,
    val day: String?,
)

data class StoredMetadata(
    val width: Int,
    val height: Int,
    val mime: String?,
    @ColumnInfo(name = "camera_make") val cameraMake: String?,
    @ColumnInfo(name = "camera_model") val cameraModel: String?,
    @ColumnInfo(name = "captured_at") val capturedAt: String?,
)

data class StoredVideoMetadata(
    val width: Int,
    val height: Int,
    @ColumnInfo(name = "duration_ms") val durationMs: Long?,
    @ColumnInfo(name = "frame_rate") val frameRate: Double?,
    val bitrate: Long?,
    @ColumnInfo(name = "has_audio") val hasAudio: Boolean?,
    @ColumnInfo(name = "video_codec") val videoCodec: String?,
    val hdr: Boolean?,
    @ColumnInfo(name = "captured_at") val capturedAt: String?,
    @ColumnInfo(name = "captured_instant") val capturedInstant: Long?,
)

data class StoredPathMetadata(val path: String, @Embedded val metadata: StoredMetadata)

data class StoredPathVideoMetadata(val path: String, @Embedded val metadata: StoredVideoMetadata)

data class StoredPerceptualHash(val path: String, @ColumnInfo(name = "perceptual_hash") val perceptualHash: String)

data class StoredCapture(val path: String, @ColumnInfo(name = "captured_at") val capturedAt: String)

data class StoredState(
    val path: String,
    val size: Long,
    @ColumnInfo(name = "mtime_ns") val mtimeNs: Long,
    @ColumnInfo(name = "review_state") val reviewState: String,
    @ColumnInfo(name = "media_type") val mediaType: String,
    val unreadable: Boolean,
    @ColumnInfo(name = "duration_ms") val durationMs: Long?,
    /** Its width times its height, null until a scan step has read them. */
    val pixels: Long?,
)

@Dao
interface IndexDao {
    @Query("SELECT path, size, mtime_ns, media_type FROM images WHERE path IN (:paths)")
    suspend fun refs(paths: List<String>): List<StoredRef>

    @Insert
    suspend fun insertImage(image: ImageRow)

    @Query(
        """UPDATE images SET size = :size, mtime_ns = :mtimeNs, width = NULL, height = NULL,
           mime = NULL, camera_make = NULL, camera_model = NULL, captured_at = NULL,
           unreadable = 0, content_hash = NULL, perceptual_hash = NULL, media_type = :mediaType,
           duration_ms = NULL, frame_rate = NULL, bitrate = NULL, has_audio = NULL, video_codec = NULL, hdr = NULL,
           captured_instant = NULL, frames_unreadable = NULL, file_kind = :fileKind,
           review_state = CASE WHEN review_state = 'trashed' THEN 'unreviewed' ELSE review_state END WHERE path = :path""",
    )
    suspend fun resetImage(path: String, size: Long, mtimeNs: Long, mediaType: String, fileKind: String?)

    @Query("SELECT path, size, mtime_ns, media_type FROM images ORDER BY path")
    suspend fun images(): List<StoredRef>

    @Query("SELECT path, size, mtime_ns, media_type FROM images WHERE media_type IN (:types) ORDER BY path")
    suspend fun images(types: List<String>): List<StoredRef>

    @Query("SELECT count(*) FROM images WHERE path IN (:paths) AND media_type NOT IN ('image', 'video')")
    suspend fun fileCount(paths: List<String>): Int

    @Query("SELECT file_kind FROM images WHERE path = :path")
    suspend fun fileKind(path: String): String?

    /** The paths of the file and audio rows. */
    @Query("SELECT path FROM images WHERE media_type NOT IN ('image', 'video')")
    suspend fun filePaths(): List<String>

    @Query("SELECT path, size, media_type, file_kind FROM images WHERE media_type NOT IN ('image', 'video')")
    suspend fun fileKinds(): List<StoredKind>

    @Query("UPDATE images SET media_type = :mediaType, file_kind = :fileKind WHERE path = :path")
    suspend fun setFileKind(path: String, mediaType: String, fileKind: String?)

    /**
     * Gives the exact duplicate groups [path] was kept with that start with [from] the prefix [to] instead, as `file:` to
     * `audio:`. An empty [from] takes the bare digests of a photo or video only, never a group that has a prefix.
     */
    @Query(
        """UPDATE OR IGNORE kept_signals SET group_id = :to || substr(group_id, length(:from) + 1)
           WHERE path = :path AND category = 'exact_duplicate' AND substr(group_id, 1, length(:from)) = :from
           AND (:from != '' OR instr(group_id, ':') = 0)""",
    )
    suspend fun renameKeptGroups(path: String, from: String, to: String)

    /** Drops what [renameKeptGroups] left behind: a group whose new name [path] was already kept with. */
    @Query(
        """DELETE FROM kept_signals
           WHERE path = :path AND category = 'exact_duplicate' AND substr(group_id, 1, length(:from)) = :from
           AND (:from != '' OR instr(group_id, ':') = 0)""",
    )
    suspend fun deleteKeptGroups(path: String, from: String)

    @Query("SELECT value FROM index_meta WHERE `key` = :key")
    suspend fun meta(key: String): Int?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMeta(row: IndexMetaRow)

    @Query("SELECT path, size, mtime_ns, media_type FROM images WHERE review_state != 'trashed' AND media_type = 'image' ORDER BY path")
    suspend fun notTrashed(): List<StoredRef>

    @Query("SELECT path, size, mtime_ns, media_type FROM images WHERE review_state != 'trashed' AND media_type IN ('image', 'video') ORDER BY path")
    suspend fun notTrashedMedia(): List<StoredRef>

    @Query("SELECT path, size, mtime_ns, media_type FROM images WHERE review_state != 'trashed' AND media_type = 'file' ORDER BY path")
    suspend fun notTrashedFiles(): List<StoredRef>

    @Query("SELECT path, size, mtime_ns, media_type FROM images WHERE review_state != 'trashed' AND media_type NOT IN ('image', 'video') ORDER BY path")
    suspend fun notTrashedFilesAndAudio(): List<StoredRef>

    // The folder is the path up to its last slash, which SQLite has no function for: rtrim drops the trailing run of characters that are not a slash.
    @Query(
        """SELECT rtrim(rtrim(path, replace(path, '/', '')), '/') AS folder, file_kind, count(*) AS count, sum(size) AS bytes
           FROM images WHERE review_state != 'trashed' AND media_type = 'file' GROUP BY folder, file_kind""",
    )
    suspend fun fileTotals(): List<StoredFileTotal>

    /** Blocking, as [allSignals]: the files or audio that hold a signal of one of [categories], the trashed ones too, since a group says when its best copy is there. */
    @Query(
        """SELECT path, size, mtime_ns, review_state, duration_ms FROM images WHERE media_type = :mediaType
           AND path IN (SELECT path FROM signals WHERE category IN (:categories)) ORDER BY path""",
    )
    fun flaggedFiles(mediaType: String, categories: List<String>): List<StoredFlaggedFile>

    /** Blocking: every signal of the files that hold one of [categories]. A photo's or a video's copies are in a category too, and stay out. */
    @Query(
        """SELECT * FROM signals WHERE path IN (SELECT path FROM signals WHERE category IN (:categories))
           AND path IN (SELECT path FROM images WHERE media_type = :mediaType) ORDER BY id""",
    )
    fun flaggedSignals(mediaType: String, categories: List<String>): List<SignalRow>

    /** Blocking: what those files were kept with. */
    @Query(
        """SELECT * FROM kept_signals WHERE path IN (SELECT path FROM signals WHERE category IN (:categories))
           AND path IN (SELECT path FROM images WHERE media_type = :mediaType)""",
    )
    fun flaggedKeptSignals(mediaType: String, categories: List<String>): List<KeptSignalRow>

    /** Unreviewed files of [kind] (any when null) after ([size], [path]) in the order of "Largest files": largest first, then by path. */
    @Query(
        """SELECT path, size, mtime_ns, file_kind FROM images
           WHERE media_type = 'file' AND review_state = 'unreviewed' AND (:kind IS NULL OR file_kind = :kind)
           AND (size < :size OR (size = :size AND path > :path))
           ORDER BY size DESC, path LIMIT :limit""",
    )
    suspend fun largestFiles(kind: String?, size: Long, path: String, limit: Int): List<StoredFile>

    /** The unreviewed files by folder and kind, as [fileTotals] sums the files not in the trash. */
    @Query(
        """SELECT rtrim(rtrim(path, replace(path, '/', '')), '/') AS folder, file_kind, count(*) AS count, sum(size) AS bytes
           FROM images WHERE review_state = 'unreviewed' AND media_type = 'file' GROUP BY folder, file_kind""",
    )
    suspend fun unreviewedFileTotals(): List<StoredFileTotal>

    /** Raw, since the source rules are SQL built from the folder lists ([io.github.bert0ns.anteater.folders.AUDIO_SOURCE_SQL]). */
    @RawQuery
    suspend fun largestAudio(query: SupportSQLiteQuery): List<StoredAudio>

    @RawQuery
    suspend fun storageItems(query: SupportSQLiteQuery): List<StoredStorageItem>

    @RawQuery
    suspend fun audioTotals(query: SupportSQLiteQuery): List<StoredAudioTotal>

    @Query("SELECT EXISTS(SELECT 1 FROM images WHERE media_type = 'audio')")
    suspend fun hasAudio(): Boolean

    @Query("SELECT path, size, mtime_ns, media_type, unreadable, duration_ms, width * height AS pixels FROM images WHERE media_type = 'video' AND review_state = 'unreviewed' ORDER BY size DESC, path")
    suspend fun unreviewedVideos(): List<StoredVideo>

    @Query("SELECT EXISTS(SELECT 1 FROM images WHERE media_type = 'file')")
    suspend fun hasFiles(): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM images WHERE media_type = 'video')")
    suspend fun hasVideos(): Boolean

    @Query(
        """SELECT EXISTS(SELECT 1 FROM images WHERE media_type = 'video' AND review_state = 'unreviewed' AND unreadable = 0
           AND (width IS NULL OR height IS NULL OR width * height > :pixels))""",
    )
    suspend fun hasVideosAbove(pixels: Long): Boolean

    @Query("SELECT count(*) FROM images WHERE media_type = 'video' AND width IS NULL AND NOT unreadable AND review_state != 'trashed'")
    suspend fun videosWaiting(): Int

    @Query("DELETE FROM images WHERE path IN (:paths)")
    suspend fun forget(paths: List<String>): Int

    @Query("DELETE FROM images WHERE path IN (:paths) AND review_state = 'trashed'")
    suspend fun forgetTrashed(paths: List<String>): Int

    /** The media types of the rows [forgetTrashed] removes. */
    @Query("SELECT media_type FROM images WHERE path IN (:paths) AND review_state = 'trashed'")
    suspend fun trashedMediaTypes(paths: List<String>): List<String>

    @Query("SELECT path, size, mtime_ns, media_type FROM images WHERE media_type = :mediaType AND width IS NULL AND NOT unreadable ORDER BY path")
    suspend fun withoutMetadata(mediaType: String): List<StoredRef>

    @Query("SELECT path, size, mtime_ns, media_type FROM images WHERE media_type = 'audio' AND duration_ms IS NULL AND review_state != 'trashed' ORDER BY path")
    suspend fun audioWithoutDuration(): List<StoredRef>

    @Query("UPDATE images SET duration_ms = :durationMs WHERE path = :path")
    suspend fun setDuration(path: String, durationMs: Long): Int

    @Query("SELECT path, duration_ms FROM images WHERE media_type = 'audio' AND duration_ms IS NOT NULL")
    suspend fun audioDurations(): List<StoredDuration>

    @Query("UPDATE images SET unreadable = 1 WHERE path = :path")
    suspend fun setUnreadable(path: String): Int

    @Query("SELECT path FROM images WHERE unreadable ORDER BY path")
    suspend fun unreadable(): List<String>

    @Query(
        """UPDATE images SET width = :width, height = :height, mime = :mime, camera_make = :cameraMake,
           camera_model = :cameraModel, captured_at = :capturedAt WHERE path = :path""",
    )
    suspend fun setMetadata(
        path: String,
        width: Int,
        height: Int,
        mime: String?,
        cameraMake: String?,
        cameraModel: String?,
        capturedAt: String?,
    ): Int

    @Query(
        """SELECT width, height, mime, camera_make, camera_model, captured_at
           FROM images WHERE path = :path AND width IS NOT NULL""",
    )
    suspend fun metadata(path: String): StoredMetadata?

    @Query(
        """UPDATE images SET width = :width, height = :height, duration_ms = :durationMs, frame_rate = :frameRate,
           bitrate = :bitrate, has_audio = :hasAudio, video_codec = :videoCodec, hdr = :hdr, captured_at = :capturedAt,
           captured_instant = :capturedInstant WHERE path = :path""",
    )
    suspend fun setVideoMetadata(
        path: String,
        width: Int,
        height: Int,
        durationMs: Long?,
        frameRate: Double?,
        bitrate: Long?,
        hasAudio: Boolean,
        videoCodec: String?,
        hdr: Boolean,
        capturedAt: String?,
        capturedInstant: Long?,
    ): Int

    @Query(
        """SELECT width, height, duration_ms, frame_rate, bitrate, has_audio, video_codec, hdr, captured_at,
           captured_instant FROM images WHERE path = :path AND width IS NOT NULL""",
    )
    suspend fun videoMetadata(path: String): StoredVideoMetadata?

    @Query(
        """SELECT path, width, height, duration_ms, frame_rate, bitrate, has_audio, video_codec, hdr, captured_at,
           captured_instant FROM images WHERE media_type = 'video' AND width IS NOT NULL""",
    )
    suspend fun allVideoMetadata(): List<StoredPathVideoMetadata>

    @Query("SELECT path, width, height, mime, camera_make, camera_model, captured_at FROM images WHERE width IS NOT NULL")
    suspend fun allMetadata(): List<StoredPathMetadata>

    @Query("UPDATE images SET content_hash = :digest WHERE path = :path")
    suspend fun setContentHash(path: String, digest: String): Int

    @Query("SELECT content_hash FROM images WHERE path = :path")
    suspend fun contentHash(path: String): String?

    @Query("UPDATE images SET perceptual_hash = :hash WHERE path = :path")
    suspend fun setPerceptualHash(path: String, hash: String): Int

    @Query("SELECT perceptual_hash FROM images WHERE path = :path")
    suspend fun perceptualHash(path: String): String?

    @Query("SELECT path FROM images WHERE perceptual_hash IS NOT NULL")
    suspend fun hashedPaths(): List<String>

    @Query("SELECT path, perceptual_hash FROM images WHERE perceptual_hash IS NOT NULL")
    suspend fun perceptualHashes(): List<StoredPerceptualHash>

    @Query("SELECT count(*) FROM images WHERE path = :path")
    suspend fun count(path: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putEmbedding(embedding: EmbeddingRow)

    @Query("DELETE FROM embeddings WHERE path = :path")
    suspend fun deleteEmbeddings(path: String)

    @Query("DELETE FROM embeddings")
    suspend fun deleteAllEmbeddings()

    @Insert
    suspend fun putFrameEmbeddings(frames: List<FrameEmbeddingRow>)

    @Insert
    suspend fun putFrameMeasures(frames: List<FrameMeasuresRow>)

    @Query("DELETE FROM frame_measures WHERE path = :path")
    suspend fun deleteFrameMeasures(path: String)

    @Query("SELECT * FROM frame_measures WHERE frames_version = :framesVersion ORDER BY path, time_ms")
    suspend fun frameMeasures(framesVersion: Int): List<FrameMeasuresRow>

    @Query("DELETE FROM frame_embeddings WHERE path = :path AND model = :model")
    suspend fun deleteFrameEmbeddings(path: String, model: String)

    @Query("DELETE FROM frame_embeddings WHERE path = :path")
    suspend fun deleteFramesOf(path: String)

    @Query("DELETE FROM frame_embeddings")
    suspend fun deleteAllFrameEmbeddings()

    @Query("SELECT count(*) FROM frame_embeddings")
    suspend fun frameEmbeddingCount(): Int

    @Query("SELECT count(DISTINCT path) FROM frame_embeddings")
    suspend fun framedVideoCount(): Int

    @Query(
        """SELECT * FROM frame_embeddings WHERE model = :model AND model_version = :modelVersion AND frames_version = :framesVersion
           ORDER BY path, time_ms""",
    )
    suspend fun frameEmbeddings(model: String, modelVersion: Int, framesVersion: Int): List<FrameEmbeddingRow>

    @Query(
        """SELECT path, time_ms FROM frame_embeddings WHERE model = :model AND model_version = :modelVersion AND frames_version = :framesVersion
           ORDER BY path, time_ms""",
    )
    suspend fun sampledTimes(model: String, modelVersion: Int, framesVersion: Int): List<StoredFrameTime>

    @Query(
        """SELECT path, size, mtime_ns, media_type, unreadable, duration_ms, width * height AS pixels FROM images
           WHERE media_type = 'video' AND width IS NOT NULL AND NOT unreadable AND review_state != 'trashed'
           AND frames_unreadable IS NOT :framesVersion ORDER BY path""",
    )
    suspend fun readVideos(framesVersion: Int): List<StoredVideo>

    @Query("UPDATE images SET frames_unreadable = :framesVersion WHERE path = :path")
    suspend fun setFramesUnreadable(path: String, framesVersion: Int): Int

    @Query("SELECT count(*) FROM images WHERE media_type = 'image'")
    suspend fun imageCount(): Int

    @Query("SELECT count(*) FROM embeddings")
    suspend fun embeddingCount(): Int

    @Query("DELETE FROM analyses WHERE path IN (:paths) AND detector_id IN (:detectorIds)")
    suspend fun forgetAnalyses(paths: List<String>, detectorIds: List<String>): Int

    /** The media types of the images whose analyses [forgetAnalyses] removes. */
    @Query(
        """SELECT DISTINCT images.media_type FROM images JOIN analyses ON analyses.path = images.path
           WHERE analyses.path IN (:paths) AND analyses.detector_id IN (:detectorIds)""",
    )
    suspend fun analyzedMediaTypes(paths: List<String>, detectorIds: List<String>): List<String>

    @Query("SELECT * FROM embeddings WHERE model = :model AND model_version = :modelVersion")
    suspend fun embeddings(model: String, modelVersion: Int): List<EmbeddingRow>

    @Query("SELECT path FROM embeddings WHERE model = :model AND model_version = :modelVersion")
    suspend fun embeddedPaths(model: String, modelVersion: Int): List<String>

    @Query("SELECT path FROM analyses WHERE detector_id = :detectorId AND detector_version = :version")
    suspend fun analyzedPaths(detectorId: String, version: Int): List<String>

    @Query("SELECT path, detector_id, detector_version FROM analyses WHERE detector_id IN (:detectorIds)")
    suspend fun analyses(detectorIds: List<String>): List<AnalysisRow>

    @Query("SELECT path FROM images WHERE NOT unreadable AND review_state != 'trashed' AND media_type = 'image'")
    suspend fun readableNotTrashed(): List<String>

    @Query("DELETE FROM analyses WHERE path = :path")
    suspend fun deleteAnalyses(path: String)

    @Query("DELETE FROM analyses WHERE path = :path AND detector_id = :detectorId")
    suspend fun deleteAnalysis(path: String, detectorId: String)

    @Insert
    suspend fun insertAnalysis(analysis: AnalysisRow)

    @Insert
    suspend fun insertAnalyses(analyses: List<AnalysisRow>)

    @Insert
    suspend fun insertSignals(signals: List<SignalRow>)

    @Query("SELECT * FROM signals WHERE detector_id = :detectorId ORDER BY id")
    suspend fun detectorSignals(detectorId: String): List<SignalRow>

    /** The last id of the other detectors' signals of each image that has signals of this one. */
    @Query(
        """SELECT path, MAX(id) AS id FROM signals WHERE detector_id != :detectorId
           AND path IN (SELECT path FROM signals WHERE detector_id = :detectorId) GROUP BY path""",
    )
    suspend fun lastOtherSignals(detectorId: String): List<StoredSignalId>

    @Query("SELECT count(*) FROM analyses WHERE path = :path AND detector_id = :detectorId AND detector_version = :version")
    suspend fun analyses(path: String, detectorId: String, version: Int): Int

    @Query("SELECT * FROM signals WHERE path = :path ORDER BY id")
    suspend fun signals(path: String): List<SignalRow>

    /**
     * Blocking, as [ImageIndex.indexedMedia] needs: its read-only transaction belongs to the thread. Every row, a file's
     * too: [ImageIndex.indexedMedia] keeps only those of the photos and videos [statesNow] gives, and a filter on the media
     * type here made the home's reload a quarter slower on the phone (docs/design.md §4).
     */
    @Query("SELECT * FROM signals ORDER BY id")
    fun allSignals(): List<SignalRow>

    @Query("SELECT fingerprint FROM group_runs WHERE detector_id = :detectorId AND detector_version = :version")
    suspend fun groupFingerprint(detectorId: String, version: Int): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putGroupRun(run: GroupRunRow)

    @Query("UPDATE images SET review_state = :state WHERE path = :path")
    suspend fun setReviewState(path: String, state: String): Int

    @Query("SELECT review_state FROM images WHERE path = :path")
    suspend fun reviewState(path: String): String?

    @Query("DELETE FROM kept_signals WHERE path = :path")
    suspend fun deleteKeptSignals(path: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertKeptSignals(signals: List<KeptSignalRow>)

    /** Blocking, and every row, as [allSignals]. */
    @Query("SELECT * FROM kept_signals")
    fun allKeptSignals(): List<KeptSignalRow>

    @Query("SELECT * FROM kept_signals WHERE path = :path")
    suspend fun keptSignals(path: String): List<KeptSignalRow>

    @Query("DELETE FROM kept_detectors WHERE path = :path")
    suspend fun deleteKeptDetectors(path: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertKeptDetectors(detectors: List<KeptDetectorRow>)

    @Query("INSERT INTO kept_detectors SELECT path, detector_id FROM analyses WHERE path = :path")
    suspend fun keepRanDetectors(path: String)

    @Query(
        "SELECT EXISTS(SELECT 1 FROM images WHERE path = :path AND review_state = 'kept') " +
            "AND NOT EXISTS(SELECT 1 FROM kept_detectors WHERE path = :path AND detector_id = :detectorId)",
    )
    suspend fun keptWithoutDetector(path: String, detectorId: String): Boolean

    @Query("SELECT path FROM images WHERE review_state = 'kept' AND path NOT IN (SELECT path FROM kept_detectors WHERE detector_id = :detectorId)")
    suspend fun keptWithoutDetector(detectorId: String): List<String>

    @Query("SELECT detector_id FROM kept_detectors WHERE path = :path")
    suspend fun keptDetectors(path: String): List<String>

    @Query("SELECT path, captured_at FROM images WHERE captured_at IS NOT NULL")
    suspend fun capturedAt(): List<StoredCapture>

    /**
     * The camera photos SHORT_CLIPS looks at: a photo with a capture time in a camera folder, but not the screenshots a Samsung saves to
     * DCIM. LIKE ignores the case of ASCII letters, as the folder checks do.
     */
    @Query("SELECT path, captured_at FROM images WHERE media_type = 'image' AND captured_at IS NOT NULL AND path LIKE '%/dcim/%' AND path NOT LIKE '%/screenshots/%'")
    suspend fun cameraCaptures(): List<StoredCapture>

    @Query("SELECT count(*) FROM images WHERE media_type = 'image' AND captured_at IS NOT NULL AND path LIKE '%/dcim/%' AND path NOT LIKE '%/screenshots/%'")
    suspend fun cameraPhotoCount(): Int

    @Query(
        """SELECT count(*) FROM images JOIN embeddings ON embeddings.path = images.path
           WHERE images.media_type = 'image' AND images.captured_at IS NOT NULL AND images.path LIKE '%/dcim/%' AND images.path NOT LIKE '%/screenshots/%'
           AND embeddings.model = :model AND embeddings.model_version = :modelVersion""",
    )
    suspend fun embeddedCameraPhotoCount(model: String, modelVersion: Int): Int

    @Query("SELECT count(DISTINCT path) FROM frame_measures WHERE frames_version = :framesVersion")
    suspend fun measuredVideoCount(framesVersion: Int): Int

    @Query("SELECT * FROM embeddings WHERE model = :model AND model_version = :modelVersion AND path IN (:paths)")
    suspend fun embeddingsOf(model: String, modelVersion: Int, paths: List<String>): List<EmbeddingRow>

    @Query(
        """SELECT path, size, mtime_ns, review_state, media_type, unreadable, duration_ms,
           width * height AS pixels FROM images ORDER BY path""",
    )
    suspend fun states(): List<StoredState>

    /** [states] of the photos and videos, blocking, as [allSignals]. */
    @Query(
        """SELECT path, size, mtime_ns, review_state, media_type, unreadable, duration_ms,
           width * height AS pixels FROM images
           WHERE media_type IN ('image', 'video') ORDER BY path""",
    )
    fun statesNow(): List<StoredState>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertExcludedFolder(folder: ExcludedFolderRow)

    @Query("DELETE FROM excluded_folders WHERE path = :path")
    suspend fun deleteExcludedFolder(path: String)

    @Query("SELECT path FROM excluded_folders ORDER BY path")
    suspend fun excludedFolders(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putJpeg(row: JpegRow)

    @Query("DELETE FROM jpegs WHERE path = :path")
    suspend fun deleteJpeg(path: String)

    @Query(
        """SELECT i.path, i.size, i.mtime_ns, i.media_type FROM images i LEFT JOIN jpegs j ON j.path = i.path
           WHERE i.mime IN ('image/jpeg', 'image/webp', 'image/png', 'image/heif', 'image/heic')
           AND i.media_type = 'image' AND NOT i.unreadable AND i.review_state != 'trashed'
           AND (j.path IS NULL OR j.version != :version OR j.page_width IS NOT NULL) ORDER BY i.path""",
    )
    suspend fun jpegsToRead(version: Int): List<StoredRef>

    /**
     * The images a JPEG read at [version] found eligible, neither trashed nor unreadable, largest first. The resolution
     * is the metadata's, or the row's own until the scan reads the metadata.
     */
    @Query(
        """SELECT i.size, COALESCE(i.width, j.page_width) AS width, COALESCE(i.height, j.page_height) AS height, j.*
           FROM images i JOIN jpegs j ON j.path = i.path
           WHERE i.review_state != 'trashed' AND i.media_type = 'image' AND NOT i.unreadable AND COALESCE(i.width, j.page_width) IS NOT NULL
           AND j.version = :version AND j.status = 'eligible'
           ORDER BY i.size DESC, i.path""",
    )
    suspend fun eligibleJpegs(version: Int): List<StoredJpeg>

    @Query("SELECT status, gain_map, count(*) AS count FROM jpegs GROUP BY status, gain_map ORDER BY status, gain_map")
    suspend fun jpegCounts(): List<StoredJpegCount>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putVideo(row: VideoRow)

    @Query("DELETE FROM videos WHERE path = :path")
    suspend fun deleteVideo(path: String)

    @Query(
        """SELECT i.path, i.size, i.mtime_ns, i.media_type FROM images i LEFT JOIN videos v ON v.path = i.path
           WHERE i.media_type = 'video' AND NOT i.unreadable AND i.review_state != 'trashed'
           AND (v.path IS NULL OR v.version != :version) ORDER BY i.path""",
    )
    suspend fun videosToRead(version: Int): List<StoredRef>

    @Query("SELECT * FROM videos WHERE path = :path")
    suspend fun video(path: String): VideoRow?

    @Query("SELECT EXISTS(SELECT 1 FROM videos)")
    suspend fun hasVideoRows(): Boolean

    /** Largest first. A video whose metadata the video steps have not read yet has no width, and is not listed. */
    @Query(
        """SELECT i.path, i.size, i.mtime_ns, i.width, i.height, i.duration_ms, i.frame_rate, v.hdr_transfer, v.audio_tracks, v.slow_start_ms, v.slow_end_ms, v.slow_mode
           FROM images i JOIN videos v ON v.path = i.path
           WHERE i.media_type = 'video' AND NOT i.unreadable AND i.review_state != 'trashed' AND v.version = :version AND v.status = 'eligible'
           AND i.width IS NOT NULL AND i.duration_ms > 0 AND i.frame_rate IS NOT NULL
           ORDER BY i.size DESC, i.path""",
    )
    suspend fun eligibleVideos(version: Int): List<StoredCompressibleVideo>

    @Query("SELECT status, hdr_transfer, count(*) AS count FROM videos GROUP BY status, hdr_transfer ORDER BY status, hdr_transfer")
    suspend fun videoCounts(): List<StoredVideoCount>
}

/**
 * Bump [version] on every schema change and add a migration with a test (IndexMigrationTest).
 * The lab's schema version is separate: it refuses older files instead of migrating them.
 */
@Database(
    entities = [
        ImageRow::class, AnalysisRow::class, SignalRow::class, KeptSignalRow::class, KeptDetectorRow::class, EmbeddingRow::class,
        FrameEmbeddingRow::class, FrameMeasuresRow::class, GroupRunRow::class, ExcludedFolderRow::class, IndexMetaRow::class, JpegRow::class, VideoRow::class,
    ],
    version = 16,
)
abstract class IndexDatabase : RoomDatabase() {
    abstract fun dao(): IndexDao
}

/** Version 1 had no excluded folders: the user's index is kept as it is. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `excluded_folders` (`path` TEXT NOT NULL, PRIMARY KEY(`path`))")
    }
}

/**
 * Version 2 did not record which detectors had run when an image was kept. A kept image gets the ones
 * that have a result now, so it behaves as it did.
 */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `kept_detectors` (`path` TEXT NOT NULL, `detector_id` TEXT NOT NULL, " +
                "PRIMARY KEY(`path`, `detector_id`), FOREIGN KEY(`path`) REFERENCES `images`(`path`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL(
            "INSERT INTO kept_detectors SELECT a.path, a.detector_id FROM analyses a JOIN images i ON i.path = a.path WHERE i.review_state = 'kept'",
        )
    }
}

/** Version 3 did not remember the files the walk found not to be images: the walk fills the table as it goes. */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `not_images` (`path` TEXT NOT NULL, `size` INTEGER NOT NULL, `mtime_ns` INTEGER NOT NULL, PRIMARY KEY(`path`))")
    }
}

/** Version 4 had not read the JPEG headers for the compress page: the next scan reads every JPEG (docs/design.md §9). */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `jpegs` (`path` TEXT NOT NULL, `version` INTEGER NOT NULL, `status` TEXT NOT NULL, " +
                "`gain_map` INTEGER NOT NULL, `quality` INTEGER, `compressed` INTEGER NOT NULL, `marker_version` INTEGER, " +
                "`marker_level` TEXT, `marker_compressed_at` TEXT, `re_edit` INTEGER NOT NULL, `depth_map` INTEGER NOT NULL, " +
                "`xmp` INTEGER NOT NULL, `c2pa` INTEGER NOT NULL, PRIMARY KEY(`path`), " +
                "FOREIGN KEY(`path`) REFERENCES `images`(`path`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
    }
}

/**
 * Version 5 had no resolution on a `jpegs` row: only the scan wrote them. The app now writes one for a file it has just
 * put at a path itself, a compressed copy or a restored original, so the compress page shows it before a scan.
 */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `jpegs` ADD COLUMN `page_width` INTEGER")
        db.execSQL("ALTER TABLE `jpegs` ADD COLUMN `page_height` INTEGER")
    }
}

/**
 * Version 6 held images only. Every row is one, and the walk now takes videos too: it sniffs again the files it
 * remembered as neither, which is how the videos an earlier scan turned away are found (docs/design.md §4).
 */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `images` ADD COLUMN `media_type` TEXT NOT NULL DEFAULT 'image'")
        db.execSQL("DELETE FROM `not_images`")
    }
}

/**
 * Version 7 had no columns for what only a video has. No video's metadata was read before, so they start empty and
 * the first video scan reads every video (docs/design.md §7).
 */
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `images` ADD COLUMN `duration_ms` INTEGER")
        db.execSQL("ALTER TABLE `images` ADD COLUMN `frame_rate` REAL")
        db.execSQL("ALTER TABLE `images` ADD COLUMN `bitrate` INTEGER")
        db.execSQL("ALTER TABLE `images` ADD COLUMN `has_audio` INTEGER")
        db.execSQL("ALTER TABLE `images` ADD COLUMN `video_codec` TEXT")
        db.execSQL("ALTER TABLE `images` ADD COLUMN `hdr` INTEGER")
        db.execSQL("ALTER TABLE `images` ADD COLUMN `captured_instant` INTEGER")
    }
}

/** Version 8 had no frames of a video: the first video scan with the model samples every video (docs/design.md §7). */
val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `images` ADD COLUMN `frames_unreadable` INTEGER")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `frame_embeddings` (`path` TEXT NOT NULL, `model` TEXT NOT NULL, `model_version` INTEGER NOT NULL, " +
                "`frames_version` INTEGER NOT NULL, `time_ms` INTEGER NOT NULL, `vector` BLOB NOT NULL, PRIMARY KEY(`path`, `model`, `time_ms`), " +
                "FOREIGN KEY(`path`) REFERENCES `images`(`path`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
    }
}

/**
 * Version 9 kept nothing of a frame but its embedding, so no video has measures. The frames version went up with them, so the first
 * video scan with the model samples every video again (docs/design.md §7).
 */
val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `frame_measures` (`path` TEXT NOT NULL, `frames_version` INTEGER NOT NULL, `time_ms` INTEGER NOT NULL, " +
                "`peak_variance` REAL NOT NULL, `p1` REAL NOT NULL, `p5` REAL NOT NULL, `p95` REAL NOT NULL, `p99` REAL NOT NULL, " +
                "`faces` INTEGER NOT NULL, `face_confidence` REAL NOT NULL, `face_area` REAL NOT NULL, PRIMARY KEY(`path`, `time_ms`), " +
                "FOREIGN KEY(`path`) REFERENCES `images`(`path`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
    }
}

/** Version 10 had not read the boxes of the videos for the compress page: the next video scan reads every video (docs/design.md §9). */
val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `videos` (`path` TEXT NOT NULL, `version` INTEGER NOT NULL, `status` TEXT NOT NULL, " +
                "`hdr_transfer` TEXT NOT NULL, `video_tracks` INTEGER NOT NULL, `audio_tracks` INTEGER NOT NULL, `other_tracks` INTEGER NOT NULL, " +
                "`slow_start_ms` INTEGER, `slow_end_ms` INTEGER, `slow_mode` INTEGER, PRIMARY KEY(`path`), " +
                "FOREIGN KEY(`path`) REFERENCES `images`(`path`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
    }
}

/**
 * Version 11 inspected JPEGs only, so `jpegs` had no `format` column. Existing rows stay valid JPEGs, while WebP and
 * PNG photos have no row yet and are inspected on the next scan (docs/design.md §9, #588).
 */
val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `jpegs` ADD COLUMN `format` TEXT NOT NULL DEFAULT 'jpeg'")
    }
}

/**
 * Version 12 held photos and videos only, and remembered the other files the walk sniffed in `not_images`. The index now
 * records them as files, so a file's row tells the walk not to sniff it again and the table goes: the next scan sniffs
 * those files once more and records them (docs/design.md §4). The update shows no dialog and starts no scan.
 */
val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `images` ADD COLUMN `file_kind` TEXT")
        db.execSQL("CREATE INDEX IF NOT EXISTS `images_by_media_type` ON `images` (`media_type`, `path`)")
        db.execSQL("DROP TABLE `not_images`")
        db.execSQL("CREATE TABLE IF NOT EXISTS `index_meta` (`key` TEXT NOT NULL, `value` INTEGER NOT NULL, PRIMARY KEY(`key`))")
    }
}

/**
 * Version 13 held audio as files of kind `audio`, and a recording whose head names a video brand, such as an `.m4a` with
 * `isom`, as a video. Both move to [MediaType.AUDIO] with no kind, as a fresh scan would record them, and an empty one stays a
 * file, of kind `other` (docs/design.md §4). A moved row loses what was read and found about it as a file or a video, as
 * recording a new media type does, and keeps its review state; the groups it was kept with take the `audio:` prefix of the
 * audio groups (#625). The run of the exact duplicates on the files starts over, since its files changed.
 */
val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TEMP TABLE moved (path TEXT PRIMARY KEY, media_type TEXT NOT NULL, file_kind TEXT, was_video INTEGER NOT NULL)")
        db.execSQL("INSERT INTO moved SELECT path, 'audio', NULL, 0 FROM images WHERE media_type = 'file' AND file_kind = 'audio' AND size > 0")
        // A video with an audio extension is audio, or an empty file, as the walk now types it.
        db.query("SELECT path, size FROM images WHERE media_type = 'video'").use { cursor ->
            while (cursor.moveToNext()) {
                val path = cursor.getString(0)
                if (!isAudioExtension(path)) continue
                val type = audioOrFile(path, cursor.getLong(1))
                val kind = if (type == MediaType.FILE) fileKind(path).value else null
                db.execSQL("INSERT INTO moved VALUES (?, ?, ?, 1)", arrayOf<Any?>(path, type.value, kind))
            }
        }
        db.execSQL("UPDATE images SET file_kind = 'other' WHERE media_type = 'file' AND file_kind = 'audio' AND size = 0")
        db.execSQL(
            """UPDATE images SET media_type = (SELECT media_type FROM moved WHERE moved.path = images.path),
               file_kind = (SELECT file_kind FROM moved WHERE moved.path = images.path), width = NULL, height = NULL, mime = NULL, camera_make = NULL,
               camera_model = NULL, captured_at = NULL, unreadable = 0, content_hash = NULL, perceptual_hash = NULL, duration_ms = NULL,
               frame_rate = NULL, bitrate = NULL, has_audio = NULL, video_codec = NULL, hdr = NULL, captured_instant = NULL,
               frames_unreadable = NULL WHERE path IN (SELECT path FROM moved)""",
        )
        // Foreign keys are off while Room migrates, so nothing cascades.
        for (table in listOf("signals", "analyses", "embeddings", "frame_embeddings", "frame_measures", "jpegs", "videos")) {
            db.execSQL("DELETE FROM $table WHERE path IN (SELECT path FROM moved)")
        }
        db.execSQL(
            """UPDATE OR IGNORE kept_signals SET group_id = 'audio:' || substr(group_id, 6)
               WHERE path IN (SELECT path FROM moved WHERE media_type = 'audio') AND substr(group_id, 1, 5) = 'file:'""",
        )
        // A video's exact duplicate group is its bare digest: as audio it takes the prefix files and audio share.
        db.execSQL(
            """UPDATE OR IGNORE kept_signals SET group_id = 'audio:' || group_id
               WHERE path IN (SELECT path FROM moved WHERE was_video = 1 AND media_type = 'audio') AND category = 'exact_duplicate'
               AND instr(group_id, ':') = 0""",
        )
        db.execSQL("DELETE FROM group_runs WHERE detector_id = 'exact_duplicate:file'")
        db.execSQL("DROP TABLE moved")
    }
}

/** The index of the largest lists (docs/design.md §6.8). */
val MIGRATION_14_15 = object : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE INDEX IF NOT EXISTS `images_by_size` ON `images` (`media_type` ASC, `review_state` ASC, `size` DESC, `path` ASC)")
    }
}

/**
 * PE-Core-T16 replaced MobileCLIP2-S0 (docs/design.md §5). The model is part of the key of both tables, so the vectors of
 * the old one would stay beside the new ones for good, about 4 KB each. The next scan embeds everything again.
 */
val MIGRATION_15_16 = object : Migration(15, 16) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("DELETE FROM embeddings")
        db.execSQL("DELETE FROM frame_embeddings")
    }
}
