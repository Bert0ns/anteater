// Runs the batch job on videos for real on the phone (#545): a whole batch, its Undo, and a pause in the middle of an encode, then End batch.
package io.github.bert0ns.anteater.compress

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.toMediaRef
import io.github.bert0ns.anteater.review.Review
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

private const val TAG = "anteater-batch"

/**
 * Run by hand on the maintainer's phone, never by CI (it skips without arguments). Each video of `videos` is duplicated
 * into [out] with its mtime, scanned into MediaStore and recorded in the app's index, so the maintainer's own files are
 * never touched. Then a video batch at `caps` (`short side:frame rate`, 0 for the original side) runs to its end and is
 * undone, and a second batch is paused in the middle of its first encode and ended. At the end the duplicates are deleted
 * through MediaStore and every item of the app trash whose original was in [out] is purged, so nothing is left. It logs
 * what it saw under the tag `anteater-batch`, with no path.
 *
 *     ./gradlew -PapplicationIdSuffix=.encodecheck assembleDebug assembleDebugAndroidTest
 *     adb install -t app/build/outputs/apk/debug/app-debug.apk
 *     adb install -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
 *     adb shell am instrument -w -e class io.github.bert0ns.anteater.compress.CompressBatchDeviceTest \
 *         -e videos /sdcard/DCIM/Camera/a.mp4,/sdcard/DCIM/Camera/b.mp4 -e caps 1080:30 \
 *         io.github.bert0ns.anteater.encodecheck.test/androidx.test.runner.AndroidJUnitRunner
 */
class CompressBatchDeviceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val app = context as AnteaterApp
    private val args = InstrumentationRegistry.getArguments()
    private val out = File(Environment.getExternalStorageDirectory(), "Movies/anteater-batch")

    /** The batches the test started, which its clean up ends. */
    private val ids = mutableSetOf<Long>()

    @Test
    fun batch() {
        val videos = args.getString("videos")
        assumeTrue(videos != null)
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("appops set --uid ${context.packageName} MANAGE_EXTERNAL_STORAGE allow")
            .close()
        Thread.sleep(500)
        out.mkdirs()
        val (side, fps) = (args.getString("caps") ?: "1080:30").split(':').map { it.toInt() }
        val kind = BatchKind.Videos(ResolutionCap.entries.first { (it.shortSide ?: 0) == side }, FrameRateCap.entries.first { it.fps == fps })
        val codec = TransformerCodec(context)
        // Each duplicate is listed before it is written, so a failure anywhere still cleans it up.
        val paths = mutableListOf<String>()
        var failure: Throwable? = null
        try {
            val duplicates = videos!!.split(',').mapIndexed { i, path ->
                val source = File(path)
                val duplicate = File(out, "anteater-batch-test-$i.mp4")
                paths += duplicate.path
                source.copyTo(duplicate, overwrite = false)
                Files.setLastModifiedTime(duplicate.toPath(), FileTime.fromMillis(source.lastModified()))
                scan(duplicate)
                duplicate.toMediaRef(MediaType.VIDEO)
            }
            runBlocking { duplicates.forEach { app.index.record(it) } }
            val plans = duplicates.map { planFor(codec.probe(File(it.path)), readVideo(File(it.path)).slowMotion, kind.resolution, kind.frameRate) }

            val started = System.nanoTime()
            val result = run(duplicates, kind)
            Log.i(TAG, "batch at $side:$fps: ${result.compressed} of ${result.total} compressed, refused ${result.refused}, saved ${result.savedBytes} B in ${(System.nanoTime() - started) / 1_000_000} ms")
            duplicates.forEachIndexed { i, video ->
                val copy = File(video.path)
                val probe = codec.probe(copy)
                Log.i(TAG, "video $i: ${video.size} B to ${copy.length()} B, slow motion ${plans[i].flatten}, expected ${plans[i].expectedDurationMs} ms and ${plans[i].expectedFrames} frames, copy $probe")
            }
            assertEquals(duplicates.size, result.compressed)
            assertEquals(duplicates.toSet(), result.originals.toSet())
            val copies = runBlocking { app.index.images() }.filter { it.path in paths }
            assertTrue("$copies", copies.size == duplicates.size && copies.all { it.mediaType == MediaType.VIDEO && it !in duplicates })

            assertEquals(emptyList<MediaRef>(), runBlocking { CompressBatch.undo(context, result) })
            duplicates.forEach { assertEquals(it, File(it.path).toMediaRef(MediaType.VIDEO)) }
            assertEquals(duplicates.toSet(), runBlocking { app.index.images() }.filter { it.path in paths }.toSet())
            Log.i(TAG, "undo put the ${duplicates.size} originals back, as videos")

            val id = start(duplicates, kind)
            // The first encode has written part of its copy. The first video must take more than a second to encode.
            val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(2)
            while (pendingCopies().none { it.length() > 0 }) {
                check(System.nanoTime() < deadline) { "no encode started" }
                Thread.sleep(100)
            }
            Thread.sleep(1_000)
            val paused = System.nanoTime()
            CompressBatch.pause(context, id)
            await(id, 2) { it is BatchState.Paused }
            Log.i(TAG, "pause mid-encode: paused ${(System.nanoTime() - paused) / 1_000_000} ms after the pause")
            CompressBatch.end(context, id)
            val stopped = finished(id)
            assertEquals(0, stopped.compressed)
            assertEquals(duplicates.size, stopped.notReached)
            waitFor { pendingCopies().isEmpty() }
            duplicates.forEach { assertEquals(it, File(it.path).toMediaRef(MediaType.VIDEO)) }
        } catch (e: Throwable) {
            failure = e
            throw e
        } finally {
            try {
                cleanUp(paths)
            } catch (e: Throwable) {
                // A failed clean up must not hide why the test failed.
                failure?.addSuppressed(e) ?: throw e
            }
        }
    }

    private fun run(videos: List<MediaRef>, kind: BatchKind): BatchResult = finished(start(videos, kind))

    private fun start(videos: List<MediaRef>, kind: BatchKind): Long {
        assertTrue(CompressBatch.start(context, videos.map { it.path }, kind))
        // The queue is sorted by id, and a new batch takes the highest.
        return CompressBatch.state.value.last().id.also { ids += it }
    }

    private fun finished(id: Long): BatchResult = (await(id, 30) { it is BatchState.Finished } as BatchState.Finished).result

    /** Waits for the state of the batch [id] to match [predicate], which gets null once the batch has left the queue. */
    private fun await(id: Long, minutes: Long, predicate: (BatchState?) -> Boolean): BatchState? = runBlocking {
        withTimeout(TimeUnit.MINUTES.toMillis(minutes)) { CompressBatch.state.map { batches -> batches.find { it.id == id }?.state }.first { predicate(it) } }
    }

    private fun pendingCopies() = out.listFiles { file -> file.name.startsWith(".pending-anteater-") }.orEmpty().toList()

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!condition()) {
            check(System.nanoTime() < deadline) { "timed out" }
            Thread.sleep(100)
        }
    }

    /**
     * Stops a batch the test left running, discards its copies, deletes the duplicates through MediaStore and forgets
     * their rows, then purges the trash items whose original was in [out].
     */
    private fun cleanUp(paths: List<String>) {
        // Both calls do nothing to a batch that has already finished.
        for (id in ids) {
            CompressBatch.pause(context, id)
            await(id, 2) { it?.busy != true }
            CompressBatch.end(context, id)
        }
        app.trash.discardCopiesIn(listOf(out))
        for (path in paths) {
            val file = File(path)
            if (!file.exists()) continue
            val uri = scan(file)
            if (uri != null) context.contentResolver.delete(uri, null, null)
        }
        runBlocking {
            app.index.forget(paths)
            Review(app.index, app.trash).purgeItems(app.trash.trashed().filter { it.original.path.startsWith(out.path + "/") })
        }
        val left = out.listFiles().orEmpty().map { it.name } + runBlocking { app.trash.trashed() }.filter { it.original.path.startsWith(out.path + "/") }.map { "trash item" }
        Log.i(TAG, "clean up left ${left.size} files")
        out.delete()
        // MediaStore keeps a row for the folder until it sees the folder is gone.
        scan(out)
        assertEquals(emptyList<String>(), left)
    }

    private fun scan(file: File): Uri? {
        val done = CompletableFuture<Uri?>()
        MediaScannerConnection.scanFile(context, arrayOf(file.path), null) { _, uri -> done.complete(uri) }
        return done.get(30, TimeUnit.SECONDS)
    }
}
