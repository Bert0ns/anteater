// The copies of fixtures/videos/near_duplicates.json, which the lab's tests/test_fixtures.py checks too.
package io.github.bert0ns.anteater.detectors

import io.github.bert0ns.anteater.metadata.UnreadableVideo
import io.github.bert0ns.anteater.metadata.VideoMetadata
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.ROLE_KEY
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class NearDuplicateVideoTest {
    private val fixture = JSONObject(File("../../fixtures/videos/near_duplicates.json").readText())
    private val byVideo = fixture.getJSONArray("clips").let { array -> (0 until array.length()).map(array::getJSONObject) }
        .associateBy { MediaRef(it.getString("path"), 0, 0, MediaType.VIDEO) }
    private val fixtureContext = AnalysisContext(
        videoMetadata = { video ->
            val clip = byVideo.getValue(video)
            fun long(key: String) = if (clip.isNull(key)) null else clip.getLong(key)
            VideoMetadata(clip.getInt("width"), clip.getInt("height"), long("duration_ms"), null, long("bitrate"), false, null, false, null, long("captured_instant"))
        },
        firstFrameHash = { video -> byVideo.getValue(video).optString("first_frame_hash").ifEmpty { null }?.toULong(16) },
        frames = { video ->
            val frames = byVideo.getValue(video).optJSONArray("frames") ?: JSONArray()
            (0 until frames.length()).map { i -> frames.getJSONArray(i).let { f -> FloatArray(f.length()) { f.getDouble(it).toFloat() } } }
        },
    )

    @Test
    fun `the copies the lab links among its made-up clips match`() = runBlocking {
        val found = NearDuplicateDetector().analyze(byVideo.keys.toList(), fixtureContext)

        val expected = fixture.getJSONObject("signals").let { signals ->
            signals.keys().asSequence().associateWith { path ->
                signals.getJSONArray(path).getJSONObject(0).let { s ->
                    val evidence = s.getJSONObject("evidence")
                    s.getDouble("score").toFloat() to listOf(s.getString("detector"), s.getInt("version"), s.getString("category"), evidence.keys().asSequence().associateWith(evidence::getString))
                }
            }
        }
        val actual = found.entries.associate { (video, signals) ->
            val s = signals.single()
            video.path to (s.score to listOf(s.detectorId, s.detectorVersion, (s.kind as Category).value, s.evidence))
        }
        assertEquals(expected.mapValues { it.value.second }, actual.mapValues { it.value.second })
        // The lab adds its cosines up in another order, so the last digits of a score differ.
        for ((path, signal) in expected) assertEquals(path, signal.first, actual.getValue(path).first, 1e-4f)
    }

    @Test
    fun `the order of the videos does not change the groups or the scores`() = runBlocking {
        val videos = byVideo.keys.toList()

        assertEquals(NearDuplicateDetector().analyze(videos, fixtureContext), NearDuplicateDetector().analyze(videos.reversed(), fixtureContext))
    }

    @Test
    fun `the first frame is read only for a pair that passes the rest`() = runBlocking {
        val hashed = mutableSetOf<String>()
        val context = fixtureContext.copy(firstFrameHash = { video -> fixtureContext.firstFrameHash(video).also { hashed += File(video.path).nameWithoutExtension } })

        NearDuplicateDetector().analyze(byVideo.keys.toList(), context)

        assertEquals(emptySet<String>(), hashed intersect setOf("other", "trip-late", "no-frames", "no-length", "under", "bar-under"))
        assertEquals(true, "start-17" in hashed)
    }

    /** The role each video gets, by file name, from its one frame and in either order of the input. The first video is the largest. */
    private suspend fun roles(vararg clips: Pair<String, FloatArray>): Map<String, String> {
        val videos = clips.associate { (path, frame) -> MediaRef(path, 0, 0, MediaType.VIDEO) to frame }
        val context = AnalysisContext(
            videoMetadata = { VideoMetadata(if (it.path == clips[0].first) 2160 else 1080, 1920, 10_000, null, null, false, null, false) },
            frames = { listOf(videos.getValue(it)) },
        )
        val found = NearDuplicateDetector().analyze(videos.keys.toList(), context)
        assertEquals(found, NearDuplicateDetector().analyze(videos.keys.reversed(), context))
        return found.entries.associate { (video, signals) -> File(video.path).nameWithoutExtension to signals.single().evidence.getValue(ROLE_KEY) }
    }

    @Test
    fun `a video with a broken frame vector is linked to none and leaves the others grouped`() = runBlocking {
        val found = roles("DCIM/original.mp4" to floatArrayOf(1f, 0f), "Download/copy.mp4" to floatArrayOf(1f, 0f), "Download/broken.mp4" to floatArrayOf(Float.NaN, 0f))

        assertEquals(mapOf("original" to "best", "copy" to "inferior"), found)
    }

    @Test
    fun `a copy as close to two best copies joins the one ranked first`() = runBlocking {
        val found = roles("DCIM/z-large.mp4" to floatArrayOf(0.92f, -0.392f), "DCIM/a-small.mp4" to floatArrayOf(0.92f, 0.392f), "Download/copy.mp4" to floatArrayOf(1f, 0f))

        assertEquals(mapOf("z-large" to "best", "copy" to "inferior"), found)
    }

    @Test
    fun `a video whose header does not read is linked to none`() = runBlocking {
        val video = MediaRef("DCIM/Camera/a.mp4", 0, 0, MediaType.VIDEO)
        val context = AnalysisContext(videoMetadata = { throw UnreadableVideo(File(it.path)) }, frames = { listOf(floatArrayOf(1f, 0f)) })

        assertEquals(emptyMap<MediaRef, Any>(), NearDuplicateDetector().analyze(listOf(video, video.copy(path = "DCIM/Camera/b.mp4")), context))
    }

    @Test
    fun `trashing a copy keeps the group and role of the others`() = runBlocking {
        val original = MediaRef("DCIM/Camera/a.mp4", 0, 0, MediaType.VIDEO)
        val first = MediaRef("WhatsApp/Media/WhatsApp Video/Sent/b.mp4", 0, 0, MediaType.VIDEO)
        val second = first.copy(path = "WhatsApp/Media/WhatsApp Video/Sent/c.mp4")
        val context = AnalysisContext(
            videoMetadata = { VideoMetadata(if (it == original) 1080 else 480, 1920, 10_000, null, null, false, null, false) },
            frames = { listOf(floatArrayOf(1f, 0f)) },
        )
        val before = NearDuplicateDetector().analyze(listOf(original, first, second), context).getValue(second)

        assertEquals(before, NearDuplicateDetector().analyze(listOf(original, second), context).getValue(second))
    }

    @Test
    fun `camera videos captured at different instants are takes and not copies, and one with the same instant or none is a copy`() = runBlocking {
        fun camera(name: String) = MediaRef("DCIM/Camera/$name.mp4", 0, 0, MediaType.VIDEO)
        val instants = mapOf("first" to 1_714_550_400_000L, "second" to 1_714_550_460_000L, "export" to 1_714_550_400_000L, "no-time" to null)
        val context = AnalysisContext(
            videoMetadata = { VideoMetadata(if (it.path.contains("first")) 1080 else 480, 1920, 10_000, null, null, false, null, false, null, instants.getValue(File(it.path).nameWithoutExtension)) },
            frames = { listOf(floatArrayOf(1f, 0f)) },
        )

        assertEquals(emptyMap<MediaRef, Any>(), NearDuplicateDetector().analyze(listOf(camera("first"), camera("second")), context))
        val roles = NearDuplicateDetector().analyze(listOf(camera("first"), camera("export"), camera("no-time")), context)
            .mapKeys { File(it.key.path).nameWithoutExtension }.mapValues { it.value.single().evidence.getValue(ROLE_KEY) }
        assertEquals(mapOf("first" to "best", "export" to "inferior", "no-time" to "inferior"), roles)
    }
}
