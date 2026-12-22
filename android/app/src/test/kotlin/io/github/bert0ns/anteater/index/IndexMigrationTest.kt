package io.github.bert0ns.anteater.index

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.compress.CompressibleImage
import io.github.bert0ns.anteater.compress.JPEG_RULES_VERSION
import io.github.bert0ns.anteater.compress.JpegInfo
import io.github.bert0ns.anteater.compress.JpegStatus
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.model.FrameMeasures
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.ReviewState
import io.github.bert0ns.anteater.model.Signal
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.DayOfWeek

private const val NAME = "migration-test.sqlite"

/**
 * Creates a database exactly as schema [version] in app/schemas describes it. Room's own
 * MigrationTestHelper does the same, but reads the schemas from assets, which local tests lack.
 */
private fun createDatabase(context: Context, version: Int): SQLiteDatabase {
    val schema = File("schemas/${IndexDatabase::class.java.name}/$version.json").readText()
    val database = JSONObject(schema).getJSONObject("database")
    val db = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(NAME).apply { parentFile!!.mkdirs() }, null)
    val entities = database.getJSONArray("entities")
    for (i in 0 until entities.length()) {
        val entity = entities.getJSONObject(i)
        val table = entity.getString("tableName")
        db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
        val indices = entity.optJSONArray("indices") ?: continue
        for (j in 0 until indices.length()) {
            db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
        }
    }
    val setup = database.getJSONArray("setupQueries")
    for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
    db.version = version
    return db
}

/**
 * Every schema version in app/schemas must open as the current one, with its data. Add a case
 * for each migration. Room refuses to open a database whose schema it does not expect.
 */
@RunWith(RobolectricTestRunner::class)
class IndexMigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `version 1 opens with the current schema`() {
        createDatabase(context, 1).use {
            it.execSQL("INSERT INTO images (path, size, mtime_ns) VALUES ('/photos/a.jpg', 100, 1)")
        }

        ImageIndex.open(context, NAME).use {
            assertEquals(listOf(MediaRef("/photos/a.jpg", 100, 1)), runBlocking { it.images() })
            assertEquals(emptyList<String>(), runBlocking { it.excludedFolders() })
        }
    }

    @Test
    fun `version 2 opens with the detectors a kept image had run`() {
        createDatabase(context, 2).use {
            it.execSQL("INSERT INTO images (path, size, mtime_ns, review_state) VALUES ('/photos/a.jpg', 100, 1, 'kept')")
            it.execSQL("INSERT INTO images (path, size, mtime_ns) VALUES ('/photos/b.jpg', 100, 1)")
            it.execSQL("INSERT INTO analyses (path, detector_id, detector_version) VALUES ('/photos/a.jpg', 'blur', 1)")
            it.execSQL("INSERT INTO analyses (path, detector_id, detector_version) VALUES ('/photos/b.jpg', 'blur', 1)")
        }

        ImageIndex.open(context, NAME).use {
            assertEquals(setOf("blur"), runBlocking { it.keptDetectors("/photos/a.jpg") })
            assertEquals(emptySet<String>(), runBlocking { it.keptDetectors("/photos/b.jpg") })
        }
    }

    @Test
    fun `version 3 opens with its images`() {
        createDatabase(context, 3).use {
            it.execSQL("INSERT INTO images (path, size, mtime_ns) VALUES ('/photos/a.jpg', 100, 1)")
        }

        ImageIndex.open(context, NAME).use {
            assertEquals(listOf(MediaRef("/photos/a.jpg", 100, 1)), runBlocking { it.images() })
        }
    }

    @Test
    fun `version 4 opens with no photo read, so the next scan reads every supported photo`() {
        createDatabase(context, 4).use {
            it.execSQL("INSERT INTO images (path, size, mtime_ns, width, height, mime) VALUES ('/photos/a.jpg', 100, 1, 4000, 3000, 'image/jpeg')")
            it.execSQL("INSERT INTO images (path, size, mtime_ns, width, height, mime) VALUES ('/photos/b.png', 100, 1, 40, 30, 'image/png')")
            it.execSQL("INSERT INTO images (path, size, mtime_ns, width, height, mime) VALUES ('/photos/c.gif', 100, 1, 40, 30, 'image/gif')")
        }

        ImageIndex.open(context, NAME).use {
            assertEquals(listOf(MediaRef("/photos/a.jpg", 100, 1), MediaRef("/photos/b.png", 100, 1)), runBlocking { it.jpegsToRead() })
            runBlocking { it.setJpeg("/photos/a.jpg", JpegInfo(JpegStatus.ELIGIBLE, quality = 95)) }
            assertEquals(listOf("/photos/a.jpg"), runBlocking { it.compressible(34) }.map { image -> image.path })
            runBlocking { it.forget(listOf("/photos/a.jpg")) }
            assertEquals(emptyList<String>(), runBlocking { it.compressible(34) }.map { image -> image.path })
        }
    }

    @Test
    fun `version 5 opens with its JPEG rows, which the scan read and does not read again`() {
        createDatabase(context, 5).use {
            it.execSQL("INSERT INTO images (path, size, mtime_ns, width, height, mime) VALUES ('/photos/a.jpg', 100, 1, 4000, 3000, 'image/jpeg')")
            it.execSQL(
                "INSERT INTO jpegs (path, version, status, gain_map, quality, compressed, re_edit, depth_map, xmp, c2pa) " +
                    "VALUES ('/photos/a.jpg', $JPEG_RULES_VERSION, 'eligible', 0, 95, 0, 0, 0, 0, 0)",
            )
        }

        ImageIndex.open(context, NAME).use {
            assertEquals(emptyList<MediaRef>(), runBlocking { it.jpegsToRead() })
            assertEquals(listOf(CompressibleImage("/photos/a.jpg", 100, 4000, 3000, JpegInfo(JpegStatus.ELIGIBLE, quality = 95))), runBlocking { it.compressible(34) })
        }
    }

    @Test
    fun `version 6 opens with every row an image and no memory of non-images, so the walk sniffs those files again`() {
        createDatabase(context, 6).use {
            it.execSQL(
                "INSERT INTO images (path, size, mtime_ns, review_state, width, height, mime, perceptual_hash) " +
                    "VALUES ('/photos/a.jpg', 100, 1, 'kept', 4000, 3000, 'image/jpeg', '00000000000000ff')",
            )
            it.execSQL("INSERT INTO images (path, size, mtime_ns, review_state) VALUES ('/photos/b.png', 50, 2, 'trashed')")
            it.execSQL("INSERT INTO analyses (path, detector_id, detector_version) VALUES ('/photos/a.jpg', 'blur', 1)")
            it.execSQL("INSERT INTO signals (path, detector_id, detector_version, category, score, evidence) VALUES ('/photos/a.jpg', 'blur', 1, 'blurry', 0.5, '{}')")
            it.execSQL(
                "INSERT INTO jpegs (path, version, status, gain_map, quality, compressed, re_edit, depth_map, xmp, c2pa) " +
                    "VALUES ('/photos/a.jpg', $JPEG_RULES_VERSION, 'eligible', 0, 95, 0, 0, 0, 0, 0)",
            )
            it.execSQL("INSERT INTO not_images (path, size, mtime_ns) VALUES ('/videos/clip.mp4', 900, 3)")
            it.execSQL("INSERT INTO not_images (path, size, mtime_ns) VALUES ('/docs/notes.txt', 5, 4)")
        }

        ImageIndex.open(context, NAME).use {
            assertEquals(listOf(MediaRef("/photos/a.jpg", 100, 1), MediaRef("/photos/b.png", 50, 2)), runBlocking { it.images() })
            assertEquals(listOf("/photos/a.jpg", "/photos/b.png"), runBlocking { it.indexedMedia() }.map { image -> image.ref.path })
            assertEquals(ReviewState.KEPT, runBlocking { it.reviewState("/photos/a.jpg") })
            assertEquals(ReviewState.TRASHED, runBlocking { it.reviewState("/photos/b.png") })
            assertEquals(listOf("blur"), runBlocking { it.signals("/photos/a.jpg") }.map { signal -> signal.detectorId })
            assertEquals(0xffuL, runBlocking { it.perceptualHash("/photos/a.jpg") })
            assertEquals(listOf("/photos/a.jpg"), runBlocking { it.compressible(34) }.map { image -> image.path })
        }
    }

    @Test
    fun `version 7 opens with no video read yet, so a video scan reads every video`() {
        createDatabase(context, 7).use {
            it.execSQL("INSERT INTO images (path, size, mtime_ns, width, height, mime) VALUES ('/photos/a.jpg', 100, 1, 4000, 3000, 'image/jpeg')")
            it.execSQL("INSERT INTO images (path, size, mtime_ns, media_type) VALUES ('/videos/clip.mp4', 900, 2, 'video')")
        }

        ImageIndex.open(context, NAME).use {
            assertEquals(listOf(MediaRef("/videos/clip.mp4", 900, 2, MediaType.VIDEO)), runBlocking { it.withoutMetadata(MediaType.VIDEO) })
            assertEquals(4000, runBlocking { it.metadata("/photos/a.jpg") }?.width)
            assertNull(runBlocking { it.videoMetadata("/photos/a.jpg") }?.durationMs)
            assertNull(runBlocking { it.videoMetadata("/photos/a.jpg") }?.capturedInstant)
        }
    }

    @Test
    fun `version 8 opens with no frame embedded yet, so a video scan samples every video`() {
        createDatabase(context, 8).use {
            it.execSQL("INSERT INTO images (path, size, mtime_ns, media_type, width, height, duration_ms) VALUES ('/videos/clip.mp4', 900, 2, 'video', 64, 48, 1000)")
        }

        ImageIndex.open(context, NAME).use {
            assertEquals(emptyMap<String, List<Long>>(), runBlocking { it.sampledTimes("mobileclip2_s0", 1, 1) })
            assertEquals(listOf("/videos/clip.mp4"), runBlocking { it.readVideos(1) }.map { video -> video.ref.path })
        }
    }

    @Test
    fun `version 9 opens with no frame measured yet, so a video scan samples every video again`() {
        createDatabase(context, 9).use {
            it.execSQL("INSERT INTO images (path, size, mtime_ns, media_type, width, height, duration_ms) VALUES ('/videos/clip.mp4', 900, 2, 'video', 64, 48, 1000)")
        }

        ImageIndex.open(context, NAME).use {
            assertEquals(emptyMap<String, List<FrameMeasures>>(), runBlocking { it.frameMeasures(3) })
            assertEquals(listOf("/videos/clip.mp4"), runBlocking { it.readVideos(3) }.map { video -> video.ref.path })
        }
    }

    @Test
    fun `version 10 opens with no video read yet, so the next video scan reads every video`() {
        createDatabase(context, 10).use {
            it.execSQL("INSERT INTO images (path, size, mtime_ns, media_type, width, height, duration_ms) VALUES ('/videos/clip.mp4', 900, 2, 'video', 64, 48, 1000)")
        }

        ImageIndex.open(context, NAME).use {
            assertEquals(listOf("/videos/clip.mp4"), runBlocking { it.videosToRead() }.map { video -> video.path })
            assertNull(runBlocking { it.video("/videos/clip.mp4") })
        }
    }

    @Test
    fun `version 11 opens with format defaulting to jpeg, keeps existing JPEGs, and queues WebP and PNG photos`() {
        createDatabase(context, 11).use {
            it.execSQL("INSERT INTO images (path, size, mtime_ns, width, height, mime) VALUES ('/photos/a.jpg', 100, 1, 4000, 3000, 'image/jpeg')")
            it.execSQL("INSERT INTO images (path, size, mtime_ns, width, height, mime) VALUES ('/photos/b.webp', 200, 1, 4000, 3000, 'image/webp')")
            it.execSQL("INSERT INTO images (path, size, mtime_ns, width, height, mime) VALUES ('/photos/c.png', 300, 1, 4000, 3000, 'image/png')")
            it.execSQL(
                "INSERT INTO jpegs (path, version, status, gain_map, quality, compressed, re_edit, depth_map, xmp, c2pa) " +
                    "VALUES ('/photos/a.jpg', $JPEG_RULES_VERSION, 'eligible', 0, 95, 0, 0, 0, 0, 0)",
            )
        }

        ImageIndex.open(context, NAME).use {
            assertEquals(listOf("/photos/b.webp", "/photos/c.png"), runBlocking { it.jpegsToRead() }.map { img -> img.path })
            assertEquals(listOf("/photos/a.jpg"), runBlocking { it.compressible(34) }.map { img -> img.path })
        }
    }

    @Test
    fun `version 12 opens with every row kept and no memory of non-images, so the next scan records those files`() {
        createDatabase(context, 12).use {
            it.execSQL("INSERT INTO images (path, size, mtime_ns, review_state, media_type) VALUES ('/photos/a.jpg', 100, 1, 'kept', 'image')")
            it.execSQL("INSERT INTO images (path, size, mtime_ns, media_type) VALUES ('/videos/v.mp4', 900, 2, 'video')")
            it.execSQL("INSERT INTO not_images (path, size, mtime_ns) VALUES ('/docs/notes.txt', 5, 4)")
        }

        ImageIndex.open(context, NAME).use {
            val photo = MediaRef("/photos/a.jpg", 100, 1)
            val video = MediaRef("/videos/v.mp4", 900, 2, MediaType.VIDEO)
            assertEquals(listOf(photo, video), runBlocking { it.images() })
            assertEquals(ReviewState.KEPT, runBlocking { it.reviewState(photo.path) })
            assertNull(runBlocking { it.fileKind(photo.path) })
            // The walk reads the head of every file it does not know, so notes.txt is sniffed again and recorded.
            assertEquals(listOf(photo, video), runBlocking { it.indexedForWalk() })
            runBlocking { it.record(MediaRef("/docs/notes.txt", 5, 4, MediaType.FILE)) }
            assertEquals(FileKind.DOCUMENT, runBlocking { it.fileKind("/docs/notes.txt") })
        }
        context.openOrCreateDatabase(NAME, Context.MODE_PRIVATE, null).use {
            it.rawQuery("SELECT name FROM sqlite_master WHERE name = 'not_images'", null).use { cursor -> assertEquals(0, cursor.count) }
        }
    }

    @Test
    fun `version 13 opens with audio files and videos with an audio extension as audio, and empty ones as files`() {
        createDatabase(context, 13).use {
            fun row(path: String, size: Long, type: String, kind: String?, state: String = "unreviewed", unreadable: Int = 0) = it.execSQL(
                "INSERT INTO images (path, size, mtime_ns, review_state, media_type, file_kind, unreadable) VALUES (?, ?, 1, ?, ?, ?, ?)",
                arrayOf<Any?>(path, size, state, type, kind, unreadable),
            )
            row("/Music/song.mp3", 10, "file", "audio", state = "kept")
            row("/Music/copy.mp3", 10, "file", "audio")
            row("/Music/empty.opus", 0, "file", "audio")
            row("/Recordings/voice.m4a", 20, "video", null, unreadable = 1)
            row("/Recordings/empty.m4a", 0, "video", null, unreadable = 1)
            row("/Download/notes.pdf", 5, "file", "document")
            row("/Download/notes copy.pdf", 5, "file", "document")
            row("/DCIM/clip.mp4", 900, "video", null)
            for (path in listOf("/Music/song.mp3", "/Music/copy.mp3", "/Download/notes.pdf", "/Download/notes copy.pdf")) {
                val group = if (path.endsWith(".mp3")) "file:abc" else "file:def"
                it.execSQL("INSERT INTO analyses (path, detector_id, detector_version) VALUES (?, 'exact_duplicate', 1)", arrayOf(path))
                it.execSQL(
                    "INSERT INTO signals (path, detector_id, detector_version, category, score, evidence) VALUES (?, 'exact_duplicate', 1, 'exact_duplicate', 1.0, ?)",
                    arrayOf(path, JSONObject(mapOf("group" to group, "role" to "inferior")).toString()),
                )
            }
            it.execSQL("INSERT INTO analyses (path, detector_id, detector_version) VALUES ('/Recordings/voice.m4a', 'forwarded', 1)")
            it.execSQL("INSERT INTO kept_signals (path, category, group_id, role) VALUES ('/Music/song.mp3', 'exact_duplicate', 'file:abc', 'inferior')")
            it.execSQL("INSERT INTO kept_detectors (path, detector_id) VALUES ('/Music/song.mp3', 'exact_duplicate')")
            it.execSQL("INSERT INTO kept_signals (path, category, group_id, role) VALUES ('/Recordings/voice.m4a', 'exact_duplicate', 'ghi', 'inferior')")
            it.execSQL("INSERT INTO kept_signals (path, category, group_id, role) VALUES ('/DCIM/clip.mp4', 'exact_duplicate', 'jkl', 'inferior')")
            it.execSQL("INSERT INTO group_runs (detector_id, detector_version, fingerprint) VALUES ('exact_duplicate:file', 1, 'f1')")
            it.execSQL("INSERT INTO group_runs (detector_id, detector_version, fingerprint) VALUES ('exact_duplicate', 1, 'f2')")
        }

        ImageIndex.open(context, NAME).use {
            runBlocking {
                assertEquals(
                    listOf("/Music/copy.mp3", "/Music/song.mp3", "/Recordings/voice.m4a"),
                    it.images(setOf(MediaType.AUDIO)).map { ref -> ref.path },
                )
                assertEquals(
                    listOf("/Download/notes copy.pdf", "/Download/notes.pdf", "/Music/empty.opus", "/Recordings/empty.m4a"),
                    it.images(setOf(MediaType.FILE)).map { ref -> ref.path },
                )
                assertEquals(listOf("/DCIM/clip.mp4"), it.images(setOf(MediaType.VIDEO)).map { ref -> ref.path })
                assertNull(it.fileKind("/Music/song.mp3"))
                assertNull(it.fileKind("/Recordings/voice.m4a"))
                assertEquals(FileKind.OTHER, it.fileKind("/Music/empty.opus"))
                assertEquals(FileKind.OTHER, it.fileKind("/Recordings/empty.m4a"))
                // A video step marked the recording unreadable: as audio it starts over.
                assertEquals(emptyList<String>(), it.unreadable())
                // The moved rows lose what was found about them as files or videos, and keep their review state.
                assertEquals(ReviewState.KEPT, it.reviewState("/Music/song.mp3"))
                assertEquals(emptyList<Signal>(), it.signals("/Music/song.mp3"))
                assertFalse(it.isAnalyzed("/Music/copy.mp3", "exact_duplicate", 1))
                assertFalse(it.isAnalyzed("/Recordings/voice.m4a", "forwarded", 1))
                assertEquals(setOf("audio:abc"), it.keptSignals("/Music/song.mp3").map { identity -> identity.group }.toSet())
                // A former video's exact duplicate group was its bare digest: as audio it takes the prefix.
                assertEquals(setOf("audio:ghi"), it.keptSignals("/Recordings/voice.m4a").map { identity -> identity.group }.toSet())
                assertEquals(setOf("jkl"), it.keptSignals("/DCIM/clip.mp4").map { identity -> identity.group }.toSet())
                // The files that stay keep theirs, and their group run starts over.
                assertEquals(1, it.signals("/Download/notes.pdf").size)
                assertNull(it.groupFingerprint("exact_duplicate:file", 1))
                assertEquals("f2", it.groupFingerprint("exact_duplicate", 1))
            }
        }
    }

    @Test
    fun `version 14 opens with its audio, and the order of the largest lists indexed`() {
        createDatabase(context, 14).use {
            it.execSQL("INSERT INTO images (path, size, mtime_ns, media_type) VALUES ('/Music/song.mp3', 10, 1, 'audio')")
        }

        ImageIndex.open(context, NAME).use {
            runBlocking { assertEquals(listOf("/Music/song.mp3"), it.largestAudio(null, null, DayOfWeek.MONDAY, null, 50).map { audio -> audio.ref.path }) }
        }
        context.openOrCreateDatabase(NAME, Context.MODE_PRIVATE, null).use {
            it.rawQuery("SELECT name FROM sqlite_master WHERE name = 'images_by_size'", null).use { cursor -> assertEquals(1, cursor.count) }
        }
    }

    @Test
    fun `version 15 opens without the old model's vectors, and keeps what was found and decided`() {
        createDatabase(context, 15).use {
            it.execSQL("INSERT INTO images (path, size, mtime_ns, review_state) VALUES ('/photos/a.jpg', 100, 1, 'kept')")
            it.execSQL("INSERT INTO images (path, size, mtime_ns, media_type) VALUES ('/videos/clip.mp4', 900, 2, 'video')")
            it.execSQL("INSERT INTO analyses (path, detector_id, detector_version) VALUES ('/photos/a.jpg', 'blur', 1)")
            it.execSQL("INSERT INTO embeddings (path, model, model_version, vector) VALUES ('/photos/a.jpg', 'mobileclip2_s0', 1, x'0000803F')")
            it.execSQL("INSERT INTO frame_embeddings (path, model, model_version, frames_version, time_ms, vector) VALUES ('/videos/clip.mp4', 'mobileclip2_s0', 1, 5, 0, x'0000803F')")
        }

        ImageIndex.open(context, NAME).use {
            runBlocking {
                assertEquals(emptySet<String>(), it.embeddedPaths("mobileclip2_s0", 1))
                assertEquals(emptyMap<String, List<Long>>(), it.sampledTimes("mobileclip2_s0", 1, 5))
                assertTrue(it.isAnalyzed("/photos/a.jpg", "blur", 1))
                assertEquals(ReviewState.KEPT, it.reviewState("/photos/a.jpg"))
            }
        }
    }
}
