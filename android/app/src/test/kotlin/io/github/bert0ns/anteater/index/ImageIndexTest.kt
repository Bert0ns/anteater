// The lab's tests/test_index.py, translated.
package io.github.bert0ns.anteater.index

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.compress.HdrTransfer
import io.github.bert0ns.anteater.compress.JpegInfo
import io.github.bert0ns.anteater.compress.JpegStatus
import io.github.bert0ns.anteater.compress.SlowMotion
import io.github.bert0ns.anteater.compress.Tracks
import io.github.bert0ns.anteater.compress.VideoInfo
import io.github.bert0ns.anteater.compress.VideoStatus
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.metadata.ImageMetadata
import io.github.bert0ns.anteater.metadata.VideoMetadata
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.FrameMeasures
import io.github.bert0ns.anteater.model.GROUP_KEY
import io.github.bert0ns.anteater.model.IndexedMedia
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.PHOTOS_AND_VIDEOS
import io.github.bert0ns.anteater.model.Protection
import io.github.bert0ns.anteater.model.ROLE_KEY
import io.github.bert0ns.anteater.model.ReviewState
import io.github.bert0ns.anteater.model.Role
import io.github.bert0ns.anteater.model.Signal
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.lang.reflect.Modifier
import java.time.LocalDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val SNAPSHOT_TEST = "snapshot-test.sqlite"
private val PHOTO = MediaRef("/photos/a.jpg", 100, 1)
private val NOTES = MediaRef("/photos/notes.pdf", 7, 1, MediaType.FILE)
private val SONG = MediaRef("/music/song.mp3", 9, 1, MediaType.AUDIO)
private val OTHER = MediaRef("/photos/b.jpg", 5, 5)

/** The walk's memory of non-images: it never reaches the review, so it is neither in `reads` nor in `writes`. */
private val FILE_ROWS_METHODS = setOf("updateFileKinds", "setHeadRulesWalked", "recordChanged")

/** The durations of audio files: no ranking reads them, so a write moves no version. */
private val AUDIO_DURATION_METHODS = setOf("audioWithoutDuration", "setDuration", "audioDurations")

/** What the scan read from JPEG headers for the compress page: it never reaches the review either. */
private val JPEG_METHODS = setOf("jpegsToRead", "setJpeg", "setJpegBeforeScan", "compressible", "jpegCounts")

/** What the scan read from the boxes of videos for the compress page: it never reaches the review either. */
private val VIDEO_BOXES_METHODS = setOf("videosToRead", "setVideo", "video", "videoCounts", "compressibleVideos")
private val META = ImageMetadata(4000, 3000, "image/jpeg", "Google", "Pixel 8", LocalDateTime.of(2024, 5, 1, 10, 20))
private val VIDEO = MediaRef("/videos/v.mp4", 900, 1, MediaType.VIDEO)
private val VIDEO_META = VideoMetadata(1080, 1920, 12_345, 29.97, 8_000_000, true, "video/hevc", true, LocalDateTime.of(2024, 5, 1, 12, 20), 1_714_558_800_000)
private val BLUR = Signal("blur", 1, Category.BLURRY, 0.7f, mapOf("variance" to "12.5"))

fun memoryIndex() = ImageIndex(
    Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), IndexDatabase::class.java).build(),
)

@RunWith(RobolectricTestRunner::class)
class ImageIndexTest {
    private val index = memoryIndex()

    @After
    fun close() = index.close()

    private fun test(block: suspend ImageIndex.() -> Unit) = runBlocking { index.block() }

    @Test
    fun `indexedMedia does not wait for a write in progress, and reads what was committed`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(SNAPSHOT_TEST)
        val db = Room.databaseBuilder(context, IndexDatabase::class.java, SNAPSHOT_TEST).build()
        ImageIndex(db).use { file ->
            runBlocking { file.record(PHOTO) }
            val writing = CountDownLatch(1)
            val release = CountDownLatch(1)
            // A scan's write: the write lock held, its change not committed yet.
            val writer = thread {
                val sql = db.openHelper.writableDatabase
                sql.beginTransactionNonExclusive()
                try {
                    sql.execSQL("UPDATE images SET review_state = 'kept'")
                    writing.countDown()
                    release.await(10, TimeUnit.SECONDS)
                    sql.setTransactionSuccessful()
                } finally {
                    sql.endTransaction()
                }
            }
            try {
                assertTrue(writing.await(5, TimeUnit.SECONDS))
                val read = runBlocking { withTimeout(5_000) { file.indexedMedia() } }
                assertEquals(listOf(PHOTO to ReviewState.UNREVIEWED), read.map { it.ref to it.reviewState })
            } finally {
                release.countDown()
                writer.join()
            }
            assertEquals(ReviewState.KEPT, runBlocking { file.indexedMedia() }.single().reviewState)
        }
        context.deleteDatabase(SNAPSHOT_TEST)
    }

    @Test
    fun `flaggedFiles does not wait for a write in progress either`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(SNAPSHOT_TEST)
        val db = Room.databaseBuilder(context, IndexDatabase::class.java, SNAPSHOT_TEST).build()
        val apk = MediaRef("/Download/app.apk", 10, 1, MediaType.FILE)
        val signal = Signal("installed_apk", 1, Category.INSTALLED_APK, 1f)
        ImageIndex(db).use { file ->
            runBlocking {
                file.record(apk)
                file.setSignals(apk.path, "installed_apk", 1, listOf(signal))
            }
            val writing = CountDownLatch(1)
            val release = CountDownLatch(1)
            val writer = thread {
                val sql = db.openHelper.writableDatabase
                sql.beginTransactionNonExclusive()
                try {
                    sql.execSQL("UPDATE images SET review_state = 'kept'")
                    writing.countDown()
                    release.await(10, TimeUnit.SECONDS)
                    sql.setTransactionSuccessful()
                } finally {
                    sql.endTransaction()
                }
            }
            try {
                assertTrue(writing.await(5, TimeUnit.SECONDS))
                val read = runBlocking { withTimeout(5_000) { file.flaggedFiles(MediaType.FILE, setOf(Category.INSTALLED_APK)) } }
                assertEquals(listOf(IndexedMedia(apk, ReviewState.UNREVIEWED, listOf(signal))), read)
            } finally {
                release.countDown()
                writer.join()
            }
        }
        context.deleteDatabase(SNAPSHOT_TEST)
    }

    @Test
    fun `notTrashed leaves out trashed images`() = test {
        record(PHOTO)
        record(OTHER)
        setReviewState(OTHER.path, ReviewState.TRASHED)
        assertEquals(listOf(PHOTO), notTrashed())
        setReviewState(OTHER.path, ReviewState.UNREVIEWED)
        assertEquals(listOf(PHOTO, OTHER), notTrashed())
    }

    @Test
    fun `notTrashedFiles returns non-trashed files only, leaving out photos, videos and trashed files`() = test {
        val trashedFile = MediaRef("/docs/old.pdf", 12, 2, MediaType.FILE)
        record(PHOTO)
        record(VIDEO)
        record(NOTES)
        record(trashedFile)
        setReviewState(trashedFile.path, ReviewState.TRASHED)

        assertEquals(listOf(NOTES), notTrashedFiles())
    }

    @Test
    fun `Storage reads the source of an audio file as the counts do`() = test {
        val paths = listOf(
            "/s/WhatsApp/Media/WhatsApp Voice Notes/202601/a.opus",
            "/s/WhatsApp Business/Media/WhatsApp Business Voice Notes/b.opus",
            "/s/Download/PTT-20260103-WA0002.opus",
            "/s/Lower/ptt-20261399-x.m4a", // no such date, and still a voice note's name
            "/s/Short/PTT-2026010-WA0002.opus",
            "/s/Named/PTT-song.mp3",
            "/s/WhatsApp/Media/WhatsApp Audio/c.m4a",
            "/s/Telegram/Telegram Audio/d.mp3",
            "/s/Music/whatsapp voice notes.mp3", // the name of the file, not of a folder
            "/s/Music/signal.mp3",
        )
        paths.forEach { record(MediaRef(it, 1, 1L, MediaType.AUDIO)) }

        val counted = audioTotals().associate { it.folder to it.source }

        assertEquals(paths.associateWith { counted.getValue(File(it).parent!!) }, storageItems().associate { it.file.path to it.source })
    }

    @Test
    fun `fileTotals sums the files by folder and kind, leaving out photos, videos and the trash`() = test {
        val trashedFile = MediaRef("/docs/old.pdf", 12, 2, MediaType.FILE)
        recordAll(
            listOf(
                PHOTO,
                VIDEO,
                trashedFile,
                MediaRef("/docs/a.pdf", 10, 1, MediaType.FILE),
                MediaRef("/docs/b.pdf", 20, 1, MediaType.FILE),
                MediaRef("/docs/c.zip", 5, 1, MediaType.FILE),
                MediaRef("/docs/sub/d.pdf", 7, 1, MediaType.FILE),
            ),
        )
        setReviewState(trashedFile.path, ReviewState.TRASHED)

        assertEquals(
            setOf(
                FileTotal("/docs", FileKind.DOCUMENT, 2, 30),
                FileTotal("/docs", FileKind.ARCHIVE, 1, 5),
                FileTotal("/docs/sub", FileKind.DOCUMENT, 1, 7),
            ),
            fileTotals().toSet(),
        )
    }

    @Test
    fun `notTrashedMedia holds the videos as well, and leaves out the trashed ones`() = test {
        recordAll(listOf(PHOTO, VIDEO))
        assertEquals(listOf(PHOTO, VIDEO), notTrashedMedia())
        assertEquals(listOf(PHOTO), notTrashed())

        setReviewState(VIDEO.path, ReviewState.TRASHED)
        assertEquals(listOf(PHOTO), notTrashedMedia())
    }

    @Test
    fun `hasVideosAbove finds an unreviewed readable video larger than the size, or not sized yet`() = test {
        suspend fun clip(name: String) = MediaRef("/videos/$name.mp4", 800, 1, MediaType.VIDEO).also { record(it) }
        suspend fun sized(name: String, width: Int, height: Int) = clip(name).also { setVideoMetadata(it.path, VideoMetadata(width, height, 10_000, 30.0, 1000, true, "video/avc", false)) }
        val limit = 1920L * 1080
        assertFalse(hasVideosAbove(limit))

        sized("hd", 1920, 1080)
        sized("portrait", 1080, 1920)
        assertFalse(hasVideosAbove(limit))
        setReviewState(sized("trashed", 3840, 2160).path, ReviewState.TRASHED)
        setReviewState(sized("kept", 3840, 2160).path, ReviewState.KEPT)
        setUnreadable(clip("broken").path)
        assertFalse(hasVideosAbove(limit))

        val unsized = clip("new")
        assertTrue(hasVideosAbove(limit))
        setReviewState(unsized.path, ReviewState.TRASHED)
        sized("uhd", 3840, 2160)
        assertTrue(hasVideosAbove(limit))
    }

    @Test
    fun `notTrashedMedia keeps a kept video and an unreadable one, as it keeps an image`() = test {
        val kept = MediaRef("/videos/kept.mp4", 800, 1, MediaType.VIDEO)
        val broken = MediaRef("/videos/broken.mp4", 700, 1, MediaType.VIDEO)
        recordAll(listOf(kept, broken))
        setReviewState(kept.path, ReviewState.KEPT)
        setUnreadable(broken.path)

        assertEquals(listOf(broken, kept), notTrashedMedia())
    }

    @Test
    fun `a video is recorded with its media type and indexedMedia gives it with that type, for the categories of the videos`() = test {
        val video = MediaRef("/videos/v.mp4", 900, 1, MediaType.VIDEO)
        recordAll(listOf(PHOTO, video))

        assertEquals(listOf(PHOTO, video), images())
        assertEquals(listOf(PHOTO, video), indexedMedia().map { it.ref })
    }

    @Test
    fun `imageCount counts the images only, so an index of videos still reads as empty`() = test {
        record(MediaRef("/videos/v.mp4", 900, 1, MediaType.VIDEO))
        assertEquals(0, imageCount())

        record(PHOTO)
        assertEquals(1, imageCount())
    }

    @Test
    fun `the camera photos are the dated ones in DCIM, screenshots and other folders left out, and a read of them loads no embedding`() = test {
        val camera = MediaRef("/sdcard/DCIM/Camera/a.jpg", 1, 1)
        val upper = MediaRef("/sdcard/dcim/Camera/b.jpg", 1, 1)
        val shot = MediaRef("/sdcard/DCIM/Screenshots/s.jpg", 1, 1)
        val chat = MediaRef("/sdcard/WhatsApp/c.jpg", 1, 1)
        val undated = MediaRef("/sdcard/DCIM/Camera/d.jpg", 1, 1)
        for (photo in listOf(camera, upper, shot, chat, undated)) record(photo)
        for (photo in listOf(camera, upper, shot, chat)) setMetadata(photo.path, META)
        setMetadata(undated.path, META.copy(capturedAt = null))
        setEmbeddings("clip", 1, mapOf(camera.path to floatArrayOf(1f), shot.path to floatArrayOf(1f)))

        assertEquals(setOf(camera.path, upper.path), cameraCaptures().keys)
        assertEquals(setOf(camera.path), embeddingsOf("clip", 1, listOf(camera.path, upper.path, chat.path)).keys)
        assertEquals("0:2:1", shortClipInputs("clip", 1, 1))
    }

    @Test
    fun `a file whose media type changed with its size is recorded with the new one`() = test {
        record(PHOTO)
        val video = MediaRef(PHOTO.path, 900, 1, MediaType.VIDEO)

        assertTrue(record(video))

        assertEquals(listOf(video), images())
    }

    @Test
    fun `record reports new and changed images`() = test {
        assertTrue(record(PHOTO))
        assertFalse(record(PHOTO))
        assertTrue(record(MediaRef(PHOTO.path, 101, 1)))
        assertTrue(record(MediaRef(PHOTO.path, 101, 2)))
        assertEquals(listOf(MediaRef(PHOTO.path, 101, 2)), images())
    }

    @Test
    fun `recordAll counts the new and changed images and leaves the rest as they were`() = test {
        record(PHOTO)
        record(OTHER)
        setMetadata(OTHER.path, META)
        val fresh = MediaRef("/photos/c.jpg", 7, 7)

        assertEquals(2, recordAll(listOf(PHOTO, MediaRef(OTHER.path, 6, 5), fresh)))

        assertEquals(listOf(PHOTO, MediaRef(OTHER.path, 6, 5), fresh), images())
        assertNull(metadata(OTHER.path)) // the changed one was reset, like record does
    }

    @Test
    fun `recordAll looks up more paths than one statement takes, and a path listed twice sees its first record`() = test {
        val many = (0 until 1_200).map { MediaRef("/photos/$it.jpg", 1, 1) }
        val touched = MediaRef(PHOTO.path, 101, 2)

        assertEquals(1_203, recordAll(many + PHOTO + touched + PHOTO)) // new, then changed twice

        assertEquals(0, recordAll(many))
        assertEquals(PHOTO, images().single { it.path == PHOTO.path })
    }

    @Test
    fun `recordAll of images already recorded keeps the version`() = test {
        recordAll(listOf(PHOTO, OTHER))
        val before = version

        assertEquals(0, recordAll(listOf(PHOTO, OTHER)))

        assertEquals(before, version)
    }

    @Test
    fun `a batch that fails part way leaves the index as it was`() = test {
        record(PHOTO)
        val before = version
        val batch = object : AbstractList<MediaRef>() {
            override val size = 3
            override fun get(index: Int) = if (index == 2) error("disk full") else MediaRef("/photos/new-$index.jpg", 1, 1)
        }

        assertThrows(IllegalStateException::class.java) { runBlocking { recordAll(batch) } }

        assertEquals(listOf(PHOTO), images())
        assertEquals(before, version)
        assertEquals(2, recordAll(batch.take(2))) // the index still takes the same files
    }

    @Test
    fun `a new file at the path of a trashed image starts unreviewed`() = test {
        record(PHOTO)
        setReviewState(PHOTO.path, ReviewState.TRASHED)

        assertTrue(record(MediaRef(PHOTO.path, 101, 1)))

        assertEquals(ReviewState.UNREVIEWED, reviewState(PHOTO.path))
    }

    @Test
    fun `recording a trashed image again unchanged leaves it trashed`() = test {
        record(PHOTO)
        setReviewState(PHOTO.path, ReviewState.TRASHED)

        assertFalse(record(PHOTO))

        assertEquals(ReviewState.TRASHED, reviewState(PHOTO.path))
    }

    @Test
    fun `forgetTrashed forgets trashed rows and leaves the others`() = test {
        record(PHOTO)
        record(OTHER)
        setReviewState(PHOTO.path, ReviewState.TRASHED)
        setReviewState(OTHER.path, ReviewState.KEPT)

        forgetTrashed(listOf(PHOTO.path, OTHER.path))

        assertEquals(listOf(OTHER), images())
        assertEquals(ReviewState.KEPT, reviewState(OTHER.path))
    }

    @Test
    fun `changed image drops its stale data but keeps the review decision`() = test {
        record(PHOTO)
        setMetadata(PHOTO.path, META)
        setUnreadable(PHOTO.path)
        setContentHash(PHOTO.path, "0123abcd")
        setPerceptualHash(PHOTO.path, 42u)
        setEmbeddings("clip", 1, mapOf(PHOTO.path to FloatArray(4) { 1f }))
        setSignals(PHOTO.path, "blur", 1, listOf(BLUR))
        setReviewState(PHOTO.path, ReviewState.KEPT)

        record(MediaRef(PHOTO.path, 200, 5)) // edited, or just touched by a sync tool

        assertNull(metadata(PHOTO.path))
        assertEquals(emptyList<String>(), unreadable())
        assertNull(contentHash(PHOTO.path))
        assertNull(perceptualHash(PHOTO.path))
        assertEquals(emptyMap<String, FloatArray>(), embeddings("clip", 1))
        assertEquals(emptyList<Signal>(), signals(PHOTO.path))
        assertFalse(isAnalyzed(PHOTO.path, "blur", 1))
        assertEquals(ReviewState.KEPT, reviewState(PHOTO.path))
    }

    @Test
    fun `metadata round trip`() = test {
        record(PHOTO)
        for (meta in listOf(META, ImageMetadata(1080, 2400, "image/png"))) {
            setMetadata(PHOTO.path, meta)

            assertEquals(meta, metadata(PHOTO.path))
        }
    }

    @Test
    fun `video metadata round trip`() = test {
        record(VIDEO)
        for (meta in listOf(VIDEO_META, VideoMetadata(640, 480, null, null, null, false, null, false))) {
            setVideoMetadata(VIDEO.path, meta)

            assertEquals(meta, videoMetadata(VIDEO.path))
        }
        assertEquals(emptyList<MediaRef>(), withoutMetadata(MediaType.VIDEO))
    }

    @Test
    fun `a video shares the capture time column of an image`() = test {
        record(VIDEO)
        setVideoMetadata(VIDEO.path, VIDEO_META)

        assertEquals(VIDEO_META.capturedAt, metadata(VIDEO.path)?.capturedAt)
    }

    @Test
    fun `the videos that wait for Scan videos leave out the read, the unreadable, the trashed and the images`() = test {
        val read = MediaRef("/videos/read.mp4", 1, 1, MediaType.VIDEO)
        val broken = MediaRef("/videos/broken.mp4", 2, 1, MediaType.VIDEO)
        val trashed = MediaRef("/videos/trashed.mp4", 3, 1, MediaType.VIDEO)
        recordAll(listOf(PHOTO, VIDEO, read, broken, trashed))
        setVideoMetadata(read.path, VIDEO_META)
        setUnreadable(broken.path)
        setReviewState(trashed.path, ReviewState.TRASHED)

        assertEquals(1, videosWaiting())
    }

    @Test
    fun `a changed video drops its metadata`() = test {
        record(VIDEO)
        setVideoMetadata(VIDEO.path, VIDEO_META)
        val changed = VIDEO.copy(size = 901, mtimeNs = 2)

        record(changed)

        assertNull(videoMetadata(VIDEO.path))
        assertEquals(listOf(changed), withoutMetadata(MediaType.VIDEO))
    }

    @Test
    fun `the audio without a duration wait for one and a changed file loses it`() = test {
        recordChanged(listOf(SONG, PHOTO, VIDEO))
        assertEquals(listOf(SONG), audioWithoutDuration())

        batch(listOf(SONG.path)) { setDuration(SONG.path, 4_200) }

        assertEquals(emptyList<MediaRef>(), audioWithoutDuration())
        assertEquals(mapOf(SONG.path to 4_200L), audioDurations())
        val changed = SONG.copy(size = 901, mtimeNs = 2)
        record(changed)
        assertEquals(emptyMap<String, Long>(), audioDurations())
        assertEquals(listOf(changed), audioWithoutDuration())
    }

    @Test
    fun `a trashed audio file is not read`() = test {
        record(SONG)
        setReviewState(SONG.path, ReviewState.TRASHED)

        assertEquals(emptyList<MediaRef>(), audioWithoutDuration())
    }

    @Test
    fun `an audio duration moves no ranking version`() = test {
        record(SONG)
        val versions = version to filesVersion

        batch(listOf(SONG.path)) { setDuration(SONG.path, 4_200) }

        assertEquals(versions, version to filesVersion)
    }

    @Test
    fun `allMetadata holds the metadata of every image that has it`() = test {
        record(PHOTO)
        record(OTHER)
        setMetadata(PHOTO.path, META)

        assertEquals(mapOf(PHOTO.path to META), allMetadata())
    }

    @Test
    fun `content hash round trip`() = test {
        record(PHOTO)
        assertNull(contentHash(PHOTO.path))

        setContentHash(PHOTO.path, "0123abcd")

        assertEquals("0123abcd", contentHash(PHOTO.path))
    }

    @Test
    fun `perceptual hash round trip uses all 64 bits`() = test {
        record(PHOTO)
        assertNull(perceptualHash(PHOTO.path))

        setPerceptualHash(PHOTO.path, ULong.MAX_VALUE)

        assertEquals(ULong.MAX_VALUE, perceptualHash(PHOTO.path))
    }

    @Test
    fun `perceptualHashes holds the hash of every image that has one`() = test {
        record(PHOTO)
        record(OTHER)
        setPerceptualHash(PHOTO.path, ULong.MAX_VALUE)

        assertEquals(mapOf(PHOTO.path to ULong.MAX_VALUE), perceptualHashes())
    }

    @Test
    fun `embeddings are stored per model version`() = test {
        record(PHOTO)
        val vector = floatArrayOf(0.5f, -0.25f, 1f)

        setEmbeddings("clip", 2, mapOf(PHOTO.path to vector))

        val stored = embeddings("clip", 2)
        assertEquals(setOf(PHOTO.path), stored.keys)
        assertArrayEquals(vector, stored.getValue(PHOTO.path), 0f)
        assertEquals(emptyMap<String, FloatArray>(), embeddings("clip", 1))
    }

    @Test
    fun `the read videos are the readable ones with metadata out of the trash`() = test {
        val (waiting, unreadable, trashed) = listOf("waiting", "unreadable", "trashed").map { MediaRef("/videos/$it.mp4", 5, 5, MediaType.VIDEO) }
        recordAll(listOf(VIDEO, waiting, unreadable, trashed, PHOTO))
        for (video in listOf(VIDEO, trashed)) setVideoMetadata(video.path, VIDEO_META)
        setUnreadable(unreadable.path)
        setReviewState(trashed.path, ReviewState.TRASHED)

        assertEquals(listOf(VIDEO to 12_345L), readVideos(1).map { it.ref to it.durationMs })
        assertEquals(listOf(1080L * 1920), readVideos(1).map { it.pixels })
        assertEquals(mapOf(VIDEO.path to 1080L * 1920, waiting.path to null, unreadable.path to null), unreviewedVideos().associate { it.ref.path to it.pixels })
    }

    @Test
    fun `a video whose frames did not read waits for a new frame version or a change`() = test {
        record(VIDEO)
        setVideoMetadata(VIDEO.path, VIDEO_META)

        setFramesUnreadable(VIDEO.path, 1)

        assertEquals(emptyList<IndexedVideo>(), readVideos(1))
        assertEquals(listOf(VIDEO), readVideos(2).map { it.ref })
        val changed = VIDEO.copy(size = 901, mtimeNs = 2)
        record(changed)
        setVideoMetadata(VIDEO.path, VIDEO_META)
        assertEquals(listOf(changed), readVideos(1).map { it.ref })
    }

    @Test
    fun `frame embeddings are stored per video time, model version and frame version`() = test {
        record(VIDEO)
        val first = floatArrayOf(1f, 0f)
        val last = floatArrayOf(0f, 1f)

        setFrameEmbeddings(VIDEO.path, "clip", 2, 1, mapOf(300L to first, 700L to last))

        val stored = frameEmbeddings("clip", 2, 1)
        assertEquals(setOf(VIDEO.path), stored.keys)
        assertEquals(listOf(300L, 700L), stored.getValue(VIDEO.path).keys.toList())
        assertArrayEquals(last, stored.getValue(VIDEO.path).getValue(700L), 0f)
        assertEquals(mapOf(VIDEO.path to listOf(300L, 700L)), sampledTimes("clip", 2, 1))
        assertEquals(emptyMap<String, Map<Long, FloatArray>>(), frameEmbeddings("clip", 1, 1))
        assertEquals(emptyMap<String, Map<Long, FloatArray>>(), frameEmbeddings("clip", 2, 2))
        assertEquals(emptyMap<String, List<Long>>(), sampledTimes("clip", 2, 2))
    }

    @Test
    fun `storing a video's frames again replaces them all`() = test {
        record(VIDEO)
        setFrameEmbeddings(VIDEO.path, "clip", 1, 1, mapOf(300L to floatArrayOf(1f)))

        setFrameEmbeddings(VIDEO.path, "clip", 1, 2, mapOf(500L to floatArrayOf(0f)))

        assertEquals(mapOf(VIDEO.path to listOf(500L)), sampledTimes("clip", 1, 2))
        assertEquals(emptyMap<String, List<Long>>(), sampledTimes("clip", 1, 1))
    }

    @Test
    fun `the measures of the frames are stored with them and replaced with them`() = test {
        record(VIDEO)
        val vector = floatArrayOf(1f)
        val sharp = FrameMeasures(900.0, 5.0, 20.0, 200.0, 240.0, faces = 2, faceConfidence = 0.8, faceArea = 0.1)
        val dark = FrameMeasures(0.0, 0.0, 0.0, 2.0, 3.0)

        setFrameEmbeddings(VIDEO.path, "clip", 1, 3, mapOf(700L to vector, 300L to vector), mapOf(700L to dark, 300L to sharp))

        assertEquals(mapOf(VIDEO.path to listOf(sharp, dark)), frameMeasures(3)) // in the order of the times
        assertEquals(emptyMap<String, List<FrameMeasures>>(), frameMeasures(2))
        setFrameEmbeddings(VIDEO.path, "clip", 1, 4, mapOf(500L to vector), mapOf(500L to dark))
        assertEquals(emptyMap<String, List<FrameMeasures>>(), frameMeasures(3))
        assertEquals(mapOf(VIDEO.path to listOf(dark)), frameMeasures(4))
    }

    @Test
    fun `a changed video drops the measures of its frames`() = test {
        record(VIDEO)
        setFrameEmbeddings(VIDEO.path, "clip", 1, 1, mapOf(300L to floatArrayOf(1f)), mapOf(300L to FrameMeasures(1.0, 1.0, 2.0, 3.0, 4.0)))

        record(VIDEO.copy(size = 901, mtimeNs = 2))

        assertEquals(emptyMap<String, List<FrameMeasures>>(), frameMeasures(1))
    }

    @Test
    fun `a changed video drops its frames`() = test {
        record(VIDEO)
        setFrameEmbeddings(VIDEO.path, "clip", 1, 1, mapOf(300L to floatArrayOf(1f)))

        record(VIDEO.copy(size = 901, mtimeNs = 2))

        assertEquals(emptyMap<String, Map<Long, FloatArray>>(), frameEmbeddings("clip", 1, 1))
    }

    @Test
    fun `the analysis data counts the videos with frames and deletes their frames`() = test {
        record(PHOTO)
        record(VIDEO)
        setEmbeddings("clip", 1, mapOf(PHOTO.path to floatArrayOf(1f)))
        setFrameEmbeddings(VIDEO.path, "clip", 1, 1, mapOf(300L to floatArrayOf(1f), 700L to floatArrayOf(0f)))

        assertEquals(2, embeddingCount()) // the photo and the video, not each frame
        deleteEmbeddings()

        assertEquals(0, embeddingCount())
        assertEquals(emptyMap<String, Map<Long, FloatArray>>(), frameEmbeddings("clip", 1, 1))
        assertEquals(listOf(PHOTO, VIDEO), images())
    }

    @Test
    fun `deleting the embeddings leaves the rest of the index as it was`() = test {
        record(PHOTO)
        record(OTHER)
        setMetadata(PHOTO.path, META)
        setEmbeddings("clip", 1, mapOf(PHOTO.path to floatArrayOf(1f), OTHER.path to floatArrayOf(2f)))
        setSignals(PHOTO.path, "blur", 1, listOf(BLUR))
        setReviewState(PHOTO.path, ReviewState.KEPT)
        excludeFolder("/photos/memes")

        deleteEmbeddings()

        assertEquals(emptyMap<String, FloatArray>(), embeddings("clip", 1))
        assertEquals(listOf(PHOTO, OTHER), images())
        assertEquals(META, metadata(PHOTO.path))
        assertEquals(listOf(BLUR), signals(PHOTO.path))
        assertTrue(isAnalyzed(PHOTO.path, "blur", 1))
        assertEquals(ReviewState.KEPT, reviewState(PHOTO.path))
        assertEquals(listOf("/photos/memes"), excludedFolders())
    }

    @Test
    fun `the embeddings estimate is one page per embedding`() = test {
        record(PHOTO)
        record(OTHER)
        assertEquals(0L, embeddingBytes())

        setEmbeddings("clip", 1, mapOf(PHOTO.path to FloatArray(512), OTHER.path to FloatArray(512)))
        assertEquals(2 * 4096L, embeddingBytes())

        deleteEmbeddings()
        assertEquals(0L, embeddingBytes())
    }

    @Test
    fun `the file size grows with the data and is zero without a file`() = test {
        assertEquals(0L, fileBytes()) // in memory
        val onDisk = ImageIndex.open(ApplicationProvider.getApplicationContext(), "size-test.sqlite")
        try {
            val empty = onDisk.fileBytes()
            repeat(300) { onDisk.record(MediaRef("/photos/$it.jpg", 1, 1)) }
            assertTrue(onDisk.fileBytes() > empty)
        } finally {
            onDisk.close()
            ApplicationProvider.getApplicationContext<android.content.Context>().deleteDatabase("size-test.sqlite")
        }
    }

    /** The index line (file minus the estimate) is what the file is left with after the delete. */
    @Test
    fun `the embeddings estimate is close to what deleting them frees`() = test {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val vectors = (0 until 300).associate { "/photos/$it.jpg" to FloatArray(512) { i -> i.toFloat() } }

        // Closing checkpoints the write-ahead log, as the system does in time, so the files hold what the data takes.
        fun <T> onDisk(block: suspend ImageIndex.() -> T): T {
            val opened = ImageIndex.open(context, "estimate-test.sqlite")
            return try {
                runBlocking { opened.block() }
            } finally {
                opened.close()
            }
        }
        try {
            onDisk {
                vectors.keys.forEach { record(MediaRef(it, 1, 1)) }
                setEmbeddings("clip", 1, vectors)
            }
            val shown = onDisk { fileBytes() - embeddingBytes() }
            onDisk { deleteEmbeddings() }
            val left = onDisk { fileBytes() }

            assertTrue("shown $shown, left $left", kotlin.math.abs(shown - left) <= left / 5)
        } finally {
            context.deleteDatabase("estimate-test.sqlite")
        }
    }

    @Test
    fun `deleting the embeddings gives their pages back to the file`() = test {
        repeat(100) {
            record(MediaRef("/photos/$it.jpg", 1, 1))
            setEmbeddings("clip", 1, mapOf("/photos/$it.jpg" to FloatArray(512) { value -> value.toFloat() }))
        }
        assertEquals(100, embeddingCount())

        deleteEmbeddings()

        assertEquals(0, embeddingCount())
        val db = database.openHelper.readableDatabase
        db.query("PRAGMA freelist_count").use {
            it.moveToFirst()
            assertEquals(0, it.getInt(0)) // a plain DELETE leaves the pages in the file
        }
    }

    @Test
    fun `forgetting analyses drops the signals of the chosen detectors only`() = test {
        record(PHOTO)
        setSignals(PHOTO.path, "blur", 1, listOf(BLUR))
        setSignals(PHOTO.path, "document", 1, listOf(Signal("document", 1, Category.DOCUMENT, 0.9f)))

        forgetAnalyses(listOf(PHOTO.path), listOf("document"))

        assertFalse(isAnalyzed(PHOTO.path, "document", 1))
        assertEquals(listOf(BLUR), signals(PHOTO.path))
    }

    @Test
    fun `the analyzed paths of several detectors are those of each one at its version`() = test {
        record(PHOTO)
        record(OTHER)
        setSignals(PHOTO.path, "blur", 1, listOf(BLUR))
        setSignals(OTHER.path, "blur", 2, emptyList())
        setSignals(OTHER.path, "document", 1, emptyList())

        val versions = mapOf("blur" to 1, "document" to 1, "faces" to 1)

        assertEquals(mapOf("blur" to setOf(PHOTO.path), "document" to setOf(OTHER.path), "faces" to emptySet<String>()), analyzedPaths(versions))
        assertEquals(versions.mapValues { (id, version) -> analyzedPaths(id, version) }, analyzedPaths(versions))
    }

    @Test
    fun `signals are stored per detector version`() = test {
        record(PHOTO)
        val screenshot = Signal("screenshot", 3, Category.SCREENSHOT, 0.9f)
        setSignals(PHOTO.path, "screenshot", 3, listOf(screenshot))
        setSignals(PHOTO.path, "blur", 1, listOf(Signal("blur", 1, Category.BLURRY, 0.2f)))

        setSignals(PHOTO.path, "blur", 2, listOf(BLUR))

        assertEquals(listOf(BLUR, screenshot), signals(PHOTO.path).sortedBy { it.detectorId })
        assertTrue(isAnalyzed(PHOTO.path, "blur", 2))
        assertFalse(isAnalyzed(PHOTO.path, "blur", 1))
    }

    @Test
    fun `detector with no signals still counts as analyzed`() = test {
        record(PHOTO)
        setSignals(PHOTO.path, "blur", 1, emptyList())

        assertTrue(isAnalyzed(PHOTO.path, "blur", 1))
    }

    @Test
    fun `review state persists`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        runBlocking {
            ImageIndex.open(context, "persist.sqlite").use {
                it.record(PHOTO)
                assertEquals(ReviewState.UNREVIEWED, it.reviewState(PHOTO.path))
                it.setReviewState(PHOTO.path, ReviewState.KEPT)
            }
            ImageIndex.open(context, "persist.sqlite").use {
                assertEquals(ReviewState.KEPT, it.reviewState(PHOTO.path))
            }
        }
    }

    @Test
    fun `unrecorded image throws`() {
        val calls: List<suspend ImageIndex.() -> Unit> = listOf(
            { setMetadata(PHOTO.path, META) },
            { setVideoMetadata(PHOTO.path, VIDEO_META) },
            { setContentHash(PHOTO.path, "0123abcd") },
            { setUnreadable(PHOTO.path) },
            { setPerceptualHash(PHOTO.path, 42u) },
            { perceptualHash(PHOTO.path) },
            { contentHash(PHOTO.path) },
            { setSignals(PHOTO.path, "blur", 1, listOf(BLUR)) },
            { setReviewState(PHOTO.path, ReviewState.KEPT) },
            { reviewState(PHOTO.path) },
        )
        for (call in calls) {
            assertThrows(NoSuchElementException::class.java) { test(call) }
        }
    }

    @Test
    fun `keeping records the current signals`() = test {
        record(PHOTO)
        setSignals(PHOTO.path, "blur", 1, listOf(BLUR))

        setReviewState(PHOTO.path, ReviewState.KEPT)
        setSignals(PHOTO.path, "blur", 2, listOf(Signal("blur", 2, Category.BLURRY, 0.9f)))

        val image = indexedMedia().single()
        assertEquals(ReviewState.KEPT, image.reviewState)
        assertEquals(listOf(Signal("blur", 2, Category.BLURRY, 0.9f)), image.signals)
        assertEquals(setOf(BLUR.identity), image.seenWhenKept)
        assertEquals(setOf("blur"), keptDetectors(PHOTO.path))
    }

    /** The signal ids of each image, in their order. */
    private fun signalIds(): Map<String, List<Long>> = index.database.openHelper.readableDatabase.query("SELECT path, id FROM signals ORDER BY id").use { cursor ->
        List(cursor.count) { cursor.moveToNext().let { cursor.getString(0) to cursor.getLong(1) } }.groupBy({ it.first }, { it.second })
    }

    private fun group(id: String, role: Role) = Signal(
        "near_duplicate",
        1,
        Category.NEAR_DUPLICATE,
        if (role == Role.BEST) 0f else 0.8f,
        mapOf(GROUP_KEY to id, ROLE_KEY to role.value),
    )

    @Test
    fun `a detector's first result after the keep counts as seen, a later group does not`() = test {
        record(PHOTO)
        setSignals(PHOTO.path, "blur", 1, listOf(BLUR))
        setReviewState(PHOTO.path, ReviewState.KEPT)

        setSignals(PHOTO.path, "near_duplicate", 1, listOf(group("g", Role.BEST)))
        assertEquals(setOf(BLUR.identity, group("g", Role.BEST).identity), indexedMedia().single().seenWhenKept)
        assertEquals(setOf("blur", "near_duplicate"), keptDetectors(PHOTO.path))

        setSignals(PHOTO.path, "near_duplicate", 1, listOf(group("g", Role.INFERIOR)))
        assertEquals(setOf(BLUR.identity, group("g", Role.BEST).identity), indexedMedia().single().seenWhenKept)
    }

    @Test
    fun `a first result for an image that is not kept is not recorded`() = test {
        record(PHOTO)

        setSignals(PHOTO.path, "blur", 1, listOf(BLUR))

        assertEquals(emptySet<Any>(), indexedMedia().single().seenWhenKept)
        assertEquals(emptySet<Any>(), keptDetectors(PHOTO.path))
    }

    @Test
    fun `leaving kept forgets the recorded signals`() = test {
        record(PHOTO)
        setSignals(PHOTO.path, "blur", 1, listOf(BLUR))
        setReviewState(PHOTO.path, ReviewState.KEPT)

        setReviewState(PHOTO.path, ReviewState.UNREVIEWED)

        assertEquals(emptySet<Any>(), indexedMedia().single().seenWhenKept)
        assertEquals(emptySet<Any>(), keptDetectors(PHOTO.path))
    }

    @Test
    fun `indexed images lists unanalyzed images too`() = test {
        record(PHOTO)
        record(OTHER)
        setSignals(OTHER.path, "blur", 1, listOf(BLUR))

        assertEquals(
            listOf(PHOTO to emptyList(), OTHER to listOf(BLUR)),
            indexedMedia().map { it.ref to it.signals },
        )
    }

    @Test
    fun `images without metadata leave out unreadable ones`() = test {
        val broken = MediaRef("/photos/c.jpg", 5, 5)
        for (image in listOf(PHOTO, OTHER, broken)) record(image)
        setMetadata(PHOTO.path, META)
        setUnreadable(broken.path)

        assertEquals(listOf(OTHER), withoutMetadata(MediaType.IMAGE))
        assertEquals(listOf(broken.path), unreadable())
    }

    @Test
    fun `forget removes an image and its data`() = test {
        record(PHOTO)
        setSignals(PHOTO.path, "blur", 1, listOf(BLUR))

        forget(listOf(PHOTO.path))

        assertEquals(emptyList<MediaRef>(), images())
        assertEquals(emptyList<Signal>(), signals(PHOTO.path))
    }

    @Test
    fun `forget takes more paths than one statement can bind`() = test {
        val many = (0 until 1200).map { MediaRef("/photos/$it.jpg", 1, 1) }
        many.forEach { record(it) }

        forget(many.map { it.path })

        assertEquals(emptyList<MediaRef>(), images())
    }

    @Test
    fun `signals of many images at once`() = test {
        record(PHOTO)
        record(OTHER)

        setSignalsOfMany("blur", 1, mapOf(PHOTO.path to listOf(BLUR), OTHER.path to emptyList()))

        assertEquals(listOf(BLUR), signals(PHOTO.path))
        assertTrue(isAnalyzed(OTHER.path, "blur", 1))
    }

    @Test
    fun `signals of many store nothing if one image is missing`() = test {
        record(PHOTO)

        assertThrows(NoSuchElementException::class.java) {
            runBlocking { setSignalsOfMany("blur", 1, mapOf(PHOTO.path to listOf(BLUR), "/nope.jpg" to emptyList())) }
        }

        assertEquals(emptyList<Signal>(), signals(PHOTO.path))
    }

    @Test
    fun `group signals keep the rows that would be written again, ids included, and replace the others`() = test {
        record(PHOTO)
        record(OTHER)
        val best = group("g", Role.BEST)
        setGroupSignals("near_duplicate", 1, mapOf(PHOTO.path to listOf(best), OTHER.path to listOf(group("g", Role.INFERIOR))))
        val ids = signalIds()

        setGroupSignals("near_duplicate", 1, mapOf(PHOTO.path to listOf(best), OTHER.path to emptyList()))

        assertEquals(ids.getValue(PHOTO.path), signalIds().getValue(PHOTO.path))
        assertEquals(listOf(best), signals(PHOTO.path))
        assertEquals(emptyList<Signal>(), signals(OTHER.path))
        assertTrue(isAnalyzed(OTHER.path, "near_duplicate", 1))
    }

    @Test
    fun `group signals are written again when another detector wrote after them, so the image keeps its order`() = test {
        record(PHOTO)
        val best = group("g", Role.BEST)
        setGroupSignals("near_duplicate", 1, mapOf(PHOTO.path to listOf(best)))
        setSignals(PHOTO.path, "blur", 1, listOf(BLUR))

        setGroupSignals("near_duplicate", 1, mapOf(PHOTO.path to listOf(best)))

        assertEquals(listOf(BLUR, best), signals(PHOTO.path))
    }

    @Test
    fun `group signals record the first result of a kept image that lacks the detector, whether or not its rows change`() = test {
        record(PHOTO)
        val best = group("g", Role.BEST)
        setGroupSignals("near_duplicate", 1, mapOf(PHOTO.path to listOf(best)))
        // An undo puts back a keep from before the detector ran.
        restoreReviewState(PHOTO.path, ReviewState.KEPT, emptySet(), emptySet())

        setGroupSignals("near_duplicate", 1, mapOf(PHOTO.path to listOf(best)))

        assertEquals(setOf(best.identity), keptSignals(PHOTO.path))
        assertEquals(setOf("near_duplicate"), keptDetectors(PHOTO.path))
    }

    @Test
    fun `group signals store nothing if one image is missing`() = test {
        record(PHOTO)
        setGroupSignals("near_duplicate", 1, mapOf(PHOTO.path to emptyList()))

        assertThrows(NoSuchElementException::class.java) {
            runBlocking { setGroupSignals("near_duplicate", 1, mapOf(PHOTO.path to listOf(group("g", Role.BEST)), "/nope.jpg" to emptyList())) }
        }

        assertEquals(emptyList<Signal>(), signals(PHOTO.path))
    }

    /**
     * The statements a group detector runs on a library whose groups did not change, against the per-image replace that
     * came before: four reads in all, where that ran four statements an image and one per signal.
     */
    @Test
    fun `group signals of an unchanged library run four statements`() {
        var statements = 0
        val counted = ImageIndex(
            Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), IndexDatabase::class.java)
                .setQueryCallback({ sql, _ -> if ("TRANSACTION" !in sql && "room_" !in sql) statements++ }, Runnable::run)
                .build(),
        )
        counted.use { index ->
            val images = (0 until 1000).map { MediaRef("/photos/$it.jpg", 1, 1) }
            // One image in ten is in a group of two.
            val signals = images.associate { image ->
                val n = image.path.filter(Char::isDigit).toInt()
                image.path to if (n % 10 < 2) listOf(group("g${n / 10}", if (n % 10 == 0) Role.BEST else Role.INFERIOR)) else emptyList()
            }
            runBlocking {
                index.recordAll(images)
                index.setGroupSignals("near_duplicate", 1, signals)

                statements = 0
                index.setSignalsOfMany("near_duplicate", 1, signals)
                assertEquals(4 * 1000 + 200 + 2, statements) // and the media types of the paths, 999 at a time

                statements = 0
                index.setGroupSignals("near_duplicate", 1, signals)
                assertEquals(4, statements)
            }
        }
    }

    @Test
    fun `group fingerprint is per detector version`() = test {
        assertNull(groupFingerprint("exact_duplicate", 1))

        setGroupFingerprint("exact_duplicate", 1, "abc")

        assertEquals("abc", groupFingerprint("exact_duplicate", 1))
        assertNull(groupFingerprint("exact_duplicate", 2))
    }

    @Test
    fun `a group fingerprint keeps the paths whose content hash failed, until the next one replaces it`() = test {
        assertEquals(emptyList<String>(), groupHashFailed("exact_duplicate", 1))

        setGroupFingerprint("exact_duplicate", 1, "abc", listOf("/photos/a [1].jpg", "/photos/b\"\n.jpg"))

        assertEquals("abc", groupFingerprint("exact_duplicate", 1))
        assertEquals(listOf("/photos/a [1].jpg", "/photos/b\"\n.jpg"), groupHashFailed("exact_duplicate", 1))

        setGroupFingerprint("exact_duplicate", 1, "def")

        assertEquals("def", groupFingerprint("exact_duplicate", 1))
        assertEquals(emptyList<String>(), groupHashFailed("exact_duplicate", 1))
    }

    @Test
    fun `protection signals round trip`() = test {
        record(PHOTO)
        val faces = Signal("faces", 1, Protection.FACES, 0.8f, mapOf("faces" to "3"))

        setSignals(PHOTO.path, "faces", 1, listOf(faces))

        assertEquals(listOf(faces), signals(PHOTO.path))
        assertEquals(listOf(faces), indexedMedia().single().signals)
    }

    @Test
    fun `excluded folders are listed, added once and removed`() = test {
        excludeFolder("/photos/b")
        excludeFolder("/photos/a")
        excludeFolder("/photos/a")

        assertEquals(listOf("/photos/a", "/photos/b"), excludedFolders())

        removeExcludedFolder("/photos/a")

        assertEquals(listOf("/photos/b"), excludedFolders())
    }

    @Test
    fun `excluding a folder leaves its images and their signals alone`() = test {
        record(PHOTO)
        setSignals(PHOTO.path, "blur", 1, listOf(BLUR))

        excludeFolder("/photos")
        removeExcludedFolder("/photos")

        assertEquals(listOf(BLUR), signals(PHOTO.path))
        assertEquals(ReviewState.UNREVIEWED, reviewState(PHOTO.path))
    }

    @Test
    fun `a trailing separator does not change the excluded folder`() = test {
        excludeFolder("/photos/a/")
        excludeFolder("/photos/a")

        assertEquals(listOf("/photos/a"), excludedFolders())
    }

    @Test
    fun `a file is recorded with its kind, and a photo or video with none`() = test {
        recordAll(listOf(PHOTO, VIDEO, NOTES))

        assertEquals(listOf(PHOTO, NOTES, VIDEO), images())
        assertEquals(FileKind.DOCUMENT, fileKind(NOTES.path))
        assertNull(fileKind(PHOTO.path))
        assertNull(fileKind(VIDEO.path))
    }

    @Test
    fun `a photo or video step reads only its media type`() = test {
        recordAll(listOf(PHOTO, VIDEO, NOTES))

        assertEquals(listOf(PHOTO), images(setOf(MediaType.IMAGE)))
        assertEquals(listOf(PHOTO, VIDEO), images(PHOTOS_AND_VIDEOS))
        assertEquals(listOf(PHOTO), withoutMetadata(MediaType.IMAGE))
        assertEquals(listOf(VIDEO), withoutMetadata(MediaType.VIDEO))
        assertEquals(listOf(PHOTO, VIDEO), notTrashedMedia())
        assertEquals(1, imageCount())
    }

    @Test
    fun `the review never reads a file, nor its signals`() = test {
        recordAll(listOf(PHOTO, NOTES))
        setSignals(NOTES.path, "exact_duplicate", 1, listOf(Signal("exact_duplicate", 1, Category.EXACT_DUPLICATE, 1f, mapOf(GROUP_KEY to "g", ROLE_KEY to "inferior"))))
        setReviewState(NOTES.path, ReviewState.KEPT)

        assertEquals(listOf(PHOTO), indexedMedia().map { it.ref })
    }

    @Test
    fun `a file that becomes a photo with the same size and mtime counts as changed, and keeps its review state`() = test {
        record(NOTES)
        setContentHash(NOTES.path, "0123abcd")
        setSignals(NOTES.path, "blur", 1, listOf(BLUR))
        setReviewState(NOTES.path, ReviewState.KEPT)
        val photo = NOTES.copy(mediaType = MediaType.IMAGE)

        assertTrue(record(photo))

        assertEquals(listOf(photo), images())
        assertNull(fileKind(photo.path))
        assertNull(contentHash(photo.path))
        assertFalse(isAnalyzed(photo.path, "blur", 1))
        assertEquals(ReviewState.KEPT, reviewState(photo.path))
    }

    @Test
    fun `a write to file rows moves the files version and leaves the version of the review alone`() = test {
        record(PHOTO)
        val before = version
        val filesBefore = filesVersion

        record(NOTES)
        assertEquals(before, version)
        assertTrue(filesVersion > filesBefore)

        val filesAfterRecord = filesVersion
        forget(listOf(NOTES.path))
        assertEquals(before, version)
        assertTrue(filesVersion > filesAfterRecord)
    }

    @Test
    fun `a write to photo or video rows moves the version and leaves the files version alone`() = test {
        record(NOTES)
        val filesBefore = filesVersion
        val before = version

        record(PHOTO)
        forget(listOf(PHOTO.path))

        assertEquals(filesBefore, filesVersion)
        assertTrue(version > before)
    }

    @Test
    fun `a file that becomes a photo moves both versions`() = test {
        record(NOTES)
        val before = version
        val filesBefore = filesVersion

        record(NOTES.copy(mediaType = MediaType.IMAGE))

        assertTrue(version > before)
        assertTrue(filesVersion > filesBefore)
    }

    @Test
    fun `the kinds are recomputed once for their version, which moves only the files version`() = test {
        recordAll(listOf(PHOTO, NOTES))
        // As a table where `pdf` was an archive left it.
        database.openHelper.writableDatabase.execSQL("UPDATE images SET file_kind = 'archive' WHERE path = ?", arrayOf(NOTES.path))
        val before = version
        val filesBefore = filesVersion

        updateFileKinds() // a new index holds no version, so this one is newer

        assertEquals(FileKind.DOCUMENT, fileKind(NOTES.path))
        assertTrue(filesVersion > filesBefore)
        assertEquals(before, version)

        val filesAfterFirst = filesVersion
        database.openHelper.writableDatabase.execSQL("UPDATE images SET file_kind = 'archive' WHERE path = ?", arrayOf(NOTES.path))
        updateFileKinds() // the stored version is the current one: nothing to do
        assertEquals(FileKind.ARCHIVE, fileKind(NOTES.path))
        assertEquals(filesAfterFirst, filesVersion)
    }

    @Test
    fun `an audio file is recorded with no kind, and the review never reads it`() = test {
        recordAll(listOf(PHOTO, SONG))

        assertEquals(listOf(SONG), images(setOf(MediaType.AUDIO)))
        assertNull(fileKind(SONG.path))
        assertEquals(listOf(PHOTO), indexedMedia().map { it.ref })
        assertEquals(listOf(PHOTO), notTrashedMedia())
    }

    @Test
    fun `a write to audio rows moves the files version and leaves the version of the review alone`() = test {
        record(PHOTO)
        val before = version
        var filesBefore = filesVersion

        record(SONG)
        assertTrue(filesVersion > filesBefore)

        filesBefore = filesVersion
        setReviewState(SONG.path, ReviewState.KEPT)
        assertTrue(filesVersion > filesBefore)

        filesBefore = filesVersion
        setGroupFingerprint("exact_duplicate:audio", 1, "abc")
        assertTrue(filesVersion > filesBefore)

        filesBefore = filesVersion
        forget(listOf(SONG.path))
        assertTrue(filesVersion > filesBefore)
        assertEquals(before, version)
    }

    private fun duplicate(group: String) = Signal("exact_duplicate", 1, Category.EXACT_DUPLICATE, 1f, mapOf(GROUP_KEY to group, ROLE_KEY to "inferior"))

    @Test
    fun `a new file kinds version flips rows between file and audio, with their results and kept groups`() = test {
        val song = SONG.copy(mediaType = MediaType.FILE) // recorded before mp3 was audio
        val notes = NOTES.copy(mediaType = MediaType.AUDIO) // recorded while pdf was audio
        val empty = MediaRef("/music/empty.mp3", 0, 1, MediaType.FILE)
        recordAll(listOf(PHOTO, song, notes, empty))
        setSignals(song.path, "exact_duplicate", 1, listOf(duplicate("file:abc")))
        setSignals(notes.path, "exact_duplicate", 1, listOf(duplicate("audio:def")))
        setReviewState(song.path, ReviewState.KEPT)
        setReviewState(notes.path, ReviewState.KEPT)
        val before = version
        val filesBefore = filesVersion

        updateFileKinds() // a new index holds no version, so this one is newer

        assertEquals(listOf(empty, SONG, PHOTO, NOTES), images())
        assertNull(fileKind(SONG.path))
        assertEquals(FileKind.DOCUMENT, fileKind(NOTES.path))
        assertEquals(FileKind.OTHER, fileKind(empty.path))
        // The old media type's results are stale, and what the user kept follows the new group name.
        assertFalse(isAnalyzed(SONG.path, "exact_duplicate", 1))
        assertFalse(isAnalyzed(NOTES.path, "exact_duplicate", 1))
        assertEquals(setOf("audio:abc"), keptSignals(SONG.path).map { it.group }.toSet())
        assertEquals(setOf("file:def"), keptSignals(NOTES.path).map { it.group }.toSet())
        assertEquals(ReviewState.KEPT, reviewState(SONG.path))
        assertTrue(filesVersion > filesBefore)
        assertEquals(before, version)
    }

    private suspend fun keepRows(path: String, vararg rows: Pair<String, String>) = index.database.dao().insertKeptSignals(rows.map { (category, group) -> KeptSignalRow(path, category, group, "inferior") })

    private suspend fun keptRows(path: String) = index.database.dao().keptSignals(path).map { it.category to it.groupId }.sortedWith(compareBy({ it.first }, { it.second }))

    @Test
    fun `a photo that becomes a file renames only its exact duplicate groups`() = test {
        val photo = MediaRef("/photos/a.jpg", 9, 1, MediaType.IMAGE)
        recordAll(listOf(photo))
        // The last one already has a prefix and is left alone.
        keepRows(photo.path, "blurry" to "", "near_duplicate" to "h1", "exact_duplicate" to "abc", "exact_duplicate" to "audio:def")

        recordAll(listOf(photo.copy(mediaType = MediaType.FILE)))

        val expected = listOf("blurry" to "", "exact_duplicate" to "audio:def", "exact_duplicate" to "file:abc", "near_duplicate" to "h1")
        assertEquals(expected, keptRows(photo.path))
    }

    @Test
    fun `a kept group that clashes on rename is dropped for the one already there`() = test {
        val raw = MediaRef("/photos/a.arw", 9, 1, MediaType.FILE)
        recordAll(listOf(raw))
        keepRows(raw.path, "exact_duplicate" to "file:abc", "exact_duplicate" to "abc")

        recordAll(listOf(raw.copy(mediaType = MediaType.IMAGE)))
        assertEquals(listOf("exact_duplicate" to "abc"), keptRows(raw.path))

        recordAll(listOf(raw))
        assertEquals(listOf("exact_duplicate" to "file:abc"), keptRows(raw.path))
    }

    @Test
    fun `a file the head now takes as a photo keeps its kept groups`() = test {
        val raw = MediaRef("/photos/a.arw", 9, 1, MediaType.FILE) // sniffed before raw was a photo
        recordAll(listOf(raw))
        setSignals(raw.path, "exact_duplicate", 1, listOf(duplicate("file:abc")))
        setReviewState(raw.path, ReviewState.KEPT)

        recordAll(listOf(raw.copy(mediaType = MediaType.IMAGE)))

        // A photo's exact duplicate group has no media type prefix.
        assertEquals(setOf("abc"), keptSignals(raw.path).map { it.group }.toSet())
        assertEquals(ReviewState.KEPT, reviewState(raw.path))
    }

    @Test
    fun `the walk sniffs the audio rows again too, and an audio row outside the walked roots keeps the head rules back`() = test {
        recordAll(listOf(PHOTO, SONG))
        assertEquals(listOf(PHOTO), indexedForWalk())

        setHeadRulesWalked(listOf(File("/photos"))) // the song is elsewhere
        assertEquals(listOf(PHOTO), indexedForWalk())

        setHeadRulesWalked(listOf(File("/photos"), File("/music")))
        assertEquals(listOf(SONG, PHOTO), indexedForWalk())
    }

    @Test
    fun `the walk sniffs the file rows again until a walk with the head rules is saved, which moves no version`() = test {
        recordAll(listOf(PHOTO, VIDEO, NOTES))
        assertEquals(listOf(PHOTO, VIDEO), indexedForWalk())
        val before = version
        val filesBefore = filesVersion

        setHeadRulesWalked(listOf(File("/photos"), File("/videos")))

        assertEquals(listOf(PHOTO, NOTES, VIDEO), indexedForWalk())
        assertEquals(before, version)
        assertEquals(filesBefore, filesVersion)
    }

    @Test
    fun `the head rules are not saved while a file row lies outside the walked roots`() = test {
        recordAll(listOf(PHOTO, NOTES))

        setHeadRulesWalked(emptyList()) // no root listed in full
        setHeadRulesWalked(listOf(File("/videos"))) // a card that is not mounted holds the file

        assertEquals(listOf(PHOTO), indexedForWalk())
    }

    @Test
    fun `the head rules are written once`() {
        val statements = mutableListOf<String>()
        val counted = ImageIndex(
            Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), IndexDatabase::class.java)
                .setQueryCallback({ sql, _ -> statements += sql }, Runnable::run)
                .build(),
        )
        counted.use {
            runBlocking {
                counted.record(NOTES)
                counted.setHeadRulesWalked(listOf(File("/photos")))
                statements.clear()

                counted.setHeadRulesWalked(listOf(File("/photos")))
            }
        }

        assertEquals(emptyList<String>(), statements.filter { "index_meta" in it && !it.trimStart().startsWith("SELECT") })
    }

    /** Every write that can touch a file row, each run once on an index holding [PHOTO] and [NOTES]: [NOTES] alone. */
    private val fileRowWrites: Map<String, suspend ImageIndex.() -> Unit> = mapOf(
        "forgetTrashed" to { forgetTrashed(listOf(NOTES.path)) },
        "setUnreadable" to { setUnreadable(NOTES.path) },
        "setContentHash" to { setContentHash(NOTES.path, "abc") },
        "forgetAnalyses" to { forgetAnalyses(listOf(NOTES.path), listOf("blur")) },
        "setSignals" to { setSignals(NOTES.path, "blur", 1, listOf(BLUR)) },
        "setSignalsOfMany" to { setSignalsOfMany("blur", 1, mapOf(NOTES.path to listOf(BLUR))) },
        "setGroupSignals" to { setGroupSignals("exact_duplicate", 1, mapOf(NOTES.path to listOf(BLUR))) },
        "setReviewState" to { setReviewState(NOTES.path, ReviewState.KEPT) },
        "restoreReviewState" to { restoreReviewState(NOTES.path, ReviewState.KEPT, emptySet(), emptySet()) },
    )

    @Test
    fun `a write to a file row moves only the files version`() {
        for ((name, write) in fileRowWrites) {
            memoryIndex().use { index ->
                runBlocking {
                    index.recordAll(listOf(PHOTO, NOTES))
                    index.setSignals(NOTES.path, "blur", 1, listOf(BLUR))
                    if (name == "forgetTrashed") index.setReviewState(NOTES.path, ReviewState.TRASHED)
                    val before = index.version
                    val filesBefore = index.filesVersion

                    index.write()

                    assertEquals(name, before, index.version)
                    assertTrue(name, index.filesVersion > filesBefore)
                }
            }
        }
    }

    @Test
    fun `a delete moves the versions of the rows it removes, not of every path it was given`() = test {
        recordAll(listOf(PHOTO, NOTES))
        setSignals(NOTES.path, "blur", 1, listOf(BLUR))
        setReviewState(NOTES.path, ReviewState.TRASHED)
        val before = version
        val filesBefore = filesVersion

        forgetAnalyses(listOf(PHOTO.path, NOTES.path), listOf("blur")) // only the file has an analysis
        forgetTrashed(listOf(PHOTO.path, NOTES.path)) // only the file is trashed

        assertEquals(before, version)
        assertEquals(filesBefore + 2, filesVersion)
    }

    @Test
    fun `a write to a photo and a file row moves both versions`() = test {
        recordAll(listOf(PHOTO, NOTES))
        val before = version
        val filesBefore = filesVersion

        setSignalsOfMany("blur", 1, mapOf(PHOTO.path to listOf(BLUR), NOTES.path to listOf(BLUR)))

        assertTrue(version > before)
        assertTrue(filesVersion > filesBefore)
    }

    @Test
    fun `the JPEG rows do not touch the version, since the review shows none of them`() = test {
        record(PHOTO)
        setMetadata(PHOTO.path, META)
        val before = version

        jpegsToRead()
        setJpeg(PHOTO.path, JpegInfo(JpegStatus.ELIGIBLE))
        setJpegBeforeScan(PHOTO.path, JpegInfo(JpegStatus.ELIGIBLE), 4000, 3000)
        compressible(34)
        jpegCounts()

        assertEquals(before, version)
    }

    @Test
    fun `forgetting an image forgets its JPEG row`() = test {
        record(PHOTO)
        setMetadata(PHOTO.path, META)
        setJpeg(PHOTO.path, JpegInfo(JpegStatus.ELIGIBLE))

        forget(listOf(PHOTO.path))
        record(PHOTO)
        setMetadata(PHOTO.path, META)

        assertEquals(listOf(PHOTO), jpegsToRead())
    }

    @Test
    fun `the video rows do not touch the version, since the review shows none of them`() = test {
        record(VIDEO)
        val before = version

        videosToRead()
        setVideo(VIDEO.path, VideoInfo(VideoStatus.ELIGIBLE))
        video(VIDEO.path)
        videoCounts()
        compressibleVideos()
        batch(listOf(VIDEO.path)) { setVideo(VIDEO.path, VideoInfo(VideoStatus.ELIGIBLE)) }

        assertEquals(before, version)
    }

    @Test
    fun `a video is read until it has a row at the current rules, and again when its file changes`() = test {
        record(VIDEO)
        record(PHOTO)
        assertEquals(listOf(VIDEO), videosToRead())

        val info = VideoInfo(VideoStatus.ELIGIBLE, HdrTransfer.HLG, Tracks(1, 1, 0), SlowMotion(268, 18_900, 3))
        setVideo(VIDEO.path, info)
        assertEquals(emptyList<MediaRef>(), videosToRead())
        assertEquals(info, video(VIDEO.path))
        assertEquals(listOf("eligible hlg 1"), videoCounts().map { "${it.status} ${it.hdrTransfer} ${it.count}" })

        record(VIDEO.copy(mtimeNs = 2))
        assertNull(video(VIDEO.path))
        assertEquals(listOf(VIDEO.copy(mtimeNs = 2)), videosToRead())
    }

    @Test
    fun `a video with no slow motion keeps none, and the row holds the tracks and the status it failed on`() = test {
        record(VIDEO)
        val info = VideoInfo(VideoStatus.TRACKS, HdrTransfer.PQ, Tracks(2, 0, 1))

        setVideo(VIDEO.path, info)

        assertEquals(info, video(VIDEO.path))
    }

    @Test
    fun `a video that is trashed, unreadable or forgotten is not read`() = test {
        record(VIDEO)
        setUnreadable(VIDEO.path)
        assertEquals(emptyList<MediaRef>(), videosToRead())

        forget(listOf(VIDEO.path))
        record(VIDEO)
        setReviewState(VIDEO.path, ReviewState.TRASHED)
        assertEquals(emptyList<MediaRef>(), videosToRead())
    }

    @Test
    fun `forgetting a video forgets its row`() = test {
        record(VIDEO)
        setVideo(VIDEO.path, VideoInfo(VideoStatus.ELIGIBLE))

        forget(listOf(VIDEO.path))
        record(VIDEO)

        assertNull(video(VIDEO.path))
    }

    /** Every public write of the index, each run once on an index holding [PHOTO] with [BLUR]. */
    private val writes: Map<String, suspend ImageIndex.() -> Unit> = mapOf(
        "record" to { record(OTHER) },
        "recordAll" to { recordAll(listOf(OTHER)) },
        "replaceCompressedPath" to { replaceCompressedPath(PHOTO.path, OTHER) },
        "forget" to { forget(listOf(PHOTO.path)) },
        "forgetTrashed" to { forgetTrashed(listOf(PHOTO.path)) },
        "setUnreadable" to { setUnreadable(PHOTO.path) },
        "setMetadata" to { setMetadata(PHOTO.path, META) },
        "setVideoMetadata" to { setVideoMetadata(PHOTO.path, VIDEO_META) },
        "setContentHash" to { setContentHash(PHOTO.path, "abc") },
        "setPerceptualHash" to { setPerceptualHash(PHOTO.path, 1uL) },
        "deleteEmbeddings" to { deleteEmbeddings() },
        "forgetAnalyses" to { forgetAnalyses(listOf(PHOTO.path), listOf("blur")) },
        "setEmbeddings" to { setEmbeddings("clip", 1, mapOf(PHOTO.path to floatArrayOf(1f))) },
        "setFrameEmbeddings" to { setFrameEmbeddings(PHOTO.path, "clip", 1, 1, mapOf(300L to floatArrayOf(1f))) },
        "setFramesUnreadable" to { setFramesUnreadable(PHOTO.path, 1) },
        "setSignals" to { setSignals(PHOTO.path, "blur", 1, emptyList()) },
        "setSignalsOfMany" to { setSignalsOfMany("blur", 1, mapOf(PHOTO.path to emptyList())) },
        "setGroupSignals" to { setGroupSignals("blur", 1, mapOf(PHOTO.path to emptyList())) },
        "setGroupFingerprint" to { setGroupFingerprint("exact_duplicate", 1, "abc") },
        "setReviewState" to { setReviewState(PHOTO.path, ReviewState.KEPT) },
        "restoreReviewState" to { restoreReviewState(PHOTO.path, ReviewState.KEPT, emptySet(), emptySet()) },
        "excludeFolder" to { excludeFolder("/photos") },
        "removeExcludedFolder" to { removeExcludedFolder("/photos") },
    )

    /** What a write needs on that index to have something to do, before the version is read. */
    private val setups: Map<String, suspend ImageIndex.() -> Unit> = mapOf(
        "forgetTrashed" to { setReviewState(PHOTO.path, ReviewState.TRASHED) },
    )

    /**
     * Every public read, each run once on the same index. A method that writes anything must never go here: the review
     * would keep showing what it ranked before the write. It goes in [writes].
     */
    private val reads: Map<String, suspend ImageIndex.() -> Unit> = mapOf(
        "images" to { images() },
        "withoutMetadata" to { withoutMetadata(MediaType.IMAGE) },
        "fileKind" to { fileKind(PHOTO.path) },
        "indexedForWalk" to { indexedForWalk() },
        "getFilesVersion" to { filesVersion },
        "unreadable" to { unreadable() },
        "metadata" to { metadata(PHOTO.path) },
        "videoMetadata" to { videoMetadata(PHOTO.path) },
        "media" to { media(PHOTO.path) },
        "allMetadata" to { allMetadata() },
        "contentHash" to { contentHash(PHOTO.path) },
        "perceptualHash" to { perceptualHash(PHOTO.path) },
        "perceptualHashes" to { perceptualHashes() },
        "hashedPaths" to { hashedPaths() },
        "reviewStates" to { reviewStates() },
        "embeddingCount" to { embeddingCount() },
        "imageCount" to { imageCount() },
        "embeddingBytes" to { embeddingBytes() },
        "fileBytes" to { fileBytes() },
        "embeddings" to { embeddings("clip", 1) },
        "frameEmbeddings" to { frameEmbeddings("clip", 1, 1) },
        "frameMeasures" to { frameMeasures(1) },
        "sampledTimes" to { sampledTimes("clip", 1, 1) },
        "readVideos" to { readVideos(1) },
        "analyzedPaths" to { analyzedPaths("blur", 1) },
        "embeddedPaths" to { embeddedPaths("clip", 1) },
        "readableNotTrashed" to { readableNotTrashed() },
        "groupFingerprint" to { groupFingerprint("exact_duplicate", 1) },
        "groupHashFailed" to { groupHashFailed("exact_duplicate", 1) },
        "isAnalyzed" to { isAnalyzed(PHOTO.path, "blur", 1) },
        "signals" to { signals(PHOTO.path) },
        "keptSignals" to { keptSignals(PHOTO.path) },
        "keptDetectors" to { keptDetectors(PHOTO.path) },
        "reviewState" to { reviewState(PHOTO.path) },
        "excludedFolders" to { excludedFolders() },
        "notTrashed" to { notTrashed() },
        "notTrashedMedia" to { notTrashedMedia() },
        "notTrashedFiles" to { notTrashedFiles() },
        "notTrashedFilesAndAudio" to { notTrashedFilesAndAudio() },
        "fileTotals" to { fileTotals() },
        "filesAndAudioFolderTotals" to { filesAndAudioFolderTotals() },
        "mediaTotals" to { mediaTotals() },
        "unreviewedVideos" to { unreviewedVideos() },
        "hasFiles" to { hasFiles() },
        "hasAny" to { hasAny() },
        "unreviewedFileTotals" to { unreviewedFileTotals() },
        "storageItems" to { storageItems() },
        "audioTotals" to { audioTotals() },
        "hasAudio" to { hasAudio() },
        "hasVideosAbove" to { hasVideosAbove(1920L * 1080) },
        "videosWaiting" to { videosWaiting() },
        "capturedAt" to { capturedAt() },
        "cameraCaptures" to { cameraCaptures() },
        "embeddingsOf" to { embeddingsOf("pe_core_t16_256", 1, listOf(PHOTO.path)) },
        "shortClipInputs" to { shortClipInputs("pe_core_t16_256", 1, 1) },
        "allVideoMetadata" to { allVideoMetadata() },
        "indexedMedia" to { indexedMedia() },
        "flaggedFiles" to { flaggedFiles(MediaType.FILE, setOf(Category.INSTALLED_APK)) },
        "getVersion" to { version },
    )

    @Test
    fun `every public method is known as a read or a write`() {
        val methods = ImageIndex::class.java.declaredMethods
            .filter { Modifier.isPublic(it.modifiers) && !it.isSynthetic && '$' !in it.name }
            .map { it.name.substringBefore('-') } // Kotlin mangles names that take inline classes like ULong
            .toSet()
        // A new write must bump the version, or the review shows a stale ranking: add it to [writes].
        // [ImageIndex.batch] writes only through the methods its block calls, and its tests are below.
        assertEquals(writes.keys + reads.keys + "close" + "batch" + FILE_ROWS_METHODS + AUDIO_DURATION_METHODS + JPEG_METHODS + VIDEO_BOXES_METHODS, methods)
    }

    @Test
    fun `every write bumps the version after its last statement`() {
        for ((name, write) in writes) {
            lateinit var index: ImageIndex
            val seen = mutableListOf<Pair<String, Long>>()
            index = ImageIndex(
                Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), IndexDatabase::class.java)
                    // Room reports its transaction markers late and checks its own tables after the commit: only the index's statements count.
                    .setQueryCallback({ sql, _ -> if ("TRANSACTION" !in sql && "room_" !in sql) seen += sql to index.version }, Runnable::run)
                    .build(),
            )
            index.use {
                runBlocking {
                    index.record(PHOTO)
                    index.setSignals(PHOTO.path, "blur", 1, listOf(BLUR))
                    setups[name]?.invoke(index)
                    val before = index.version
                    seen.clear()
                    index.write()
                    assertTrue(name, seen.isNotEmpty())
                    // The statements run at the old version: a reader that sees the new one finds the write.
                    assertEquals(name, emptyList<Pair<String, Long>>(), seen.filter { it.second != before })
                    assertTrue(name, index.version > before)
                }
            }
        }
    }

    @Test
    fun `a batch gets the paths still recorded, and bumps the version again after its commit`() = test {
        record(PHOTO)
        val before = version
        var inside = 0L

        batch(listOf(PHOTO.path, OTHER.path, PHOTO.path)) { recorded ->
            assertEquals(setOf(PHOTO.path), recorded)
            setMetadata(PHOTO.path, META)
            setPerceptualHash(PHOTO.path, 1uL)
            inside = version
        }

        // A read that took the version inside the batch, before the commit, finds it changed.
        assertTrue(inside > before)
        assertTrue(version > inside)
        assertEquals(META, metadata(PHOTO.path))
    }

    @Test
    fun `a batch that throws stores none of its writes`() = test {
        record(PHOTO)

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                batch(listOf(PHOTO.path)) {
                    setMetadata(PHOTO.path, META)
                    error("stop")
                }
            }
        }

        assertEquals(listOf(PHOTO), withoutMetadata(MediaType.IMAGE))
    }

    @Test
    fun `a batch of JPEG headers keeps the version, as setJpeg does`() = test {
        record(PHOTO)
        val before = version

        batch(listOf(PHOTO.path)) { setJpeg(PHOTO.path, JpegInfo(JpegStatus.ELIGIBLE)) }

        assertEquals(before, version)
    }

    @Test
    fun `a delete that removes no row keeps the version`() = test {
        record(PHOTO)
        setSignals(PHOTO.path, "blur", 1, listOf(BLUR))
        val before = version

        forget(listOf(OTHER.path))
        forget(emptyList())
        forgetTrashed(listOf(PHOTO.path)) // not trashed
        forgetAnalyses(listOf(PHOTO.path), listOf("document"))
        forgetAnalyses(listOf(OTHER.path), listOf("blur"))

        assertEquals(before, version)
        assertEquals(listOf(BLUR), signals(PHOTO.path))
    }

    @Test
    fun `an unchanged record keeps the version`() = test {
        record(PHOTO)
        val before = version

        assertFalse(record(PHOTO))

        assertEquals(before, version)
    }

    @Test
    fun `reads leave the version alone`() = test {
        record(PHOTO)
        setSignals(PHOTO.path, "blur", 1, listOf(BLUR))
        val before = version
        for ((name, read) in reads) {
            read()
            assertEquals(name, before, version)
        }
    }
}
