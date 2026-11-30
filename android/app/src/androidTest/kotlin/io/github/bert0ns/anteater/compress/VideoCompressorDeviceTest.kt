// Runs VideoCompressor for real on the phone (#544): the encode, the check before the trash and the swap.
package io.github.bert0ns.anteater.compress

import android.content.Context
import android.os.Environment
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.github.bert0ns.anteater.index.ImageIndex
import io.github.bert0ns.anteater.index.IndexDatabase
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.toMediaRef
import io.github.bert0ns.anteater.trash.AppTrash
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.FileTime

private const val TAG = "anteater-compress"

/**
 * Run by hand on the maintainer's phone, never by CI (it skips without arguments). Each video of `videos` is duplicated
 * into [out] with its mtime, and the duplicate is compressed at `caps` (`short side:frame rate`, 0 for the original
 * side) through the app trash, so the maintainer's own file is never touched. It logs what the copy reads back as under
 * the tag `anteater-compress`, with no path, then moves the copy to the app trash and purges both, so nothing is left.
 *
 *     ./gradlew -PapplicationIdSuffix=.encodecheck assembleDebug assembleDebugAndroidTest
 *     adb install -t app/build/outputs/apk/debug/app-debug.apk
 *     adb install -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
 *     adb shell am instrument -w -e class io.github.bert0ns.anteater.compress.VideoCompressorDeviceTest \
 *         -e videos /sdcard/DCIM/Camera/a.mp4,/sdcard/DCIM/Camera/b.mp4 -e caps 1080:30 \
 *         io.github.bert0ns.anteater.encodecheck.test/androidx.test.runner.AndroidJUnitRunner
 */
class VideoCompressorDeviceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val args = InstrumentationRegistry.getArguments()
    private val out = File(Environment.getExternalStorageDirectory(), "Movies/anteater-compress")

    @Test
    fun compress() {
        val videos = args.getString("videos")
        assumeTrue(videos != null)
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("appops set --uid ${context.packageName} MANAGE_EXTERNAL_STORAGE allow")
            .close()
        Thread.sleep(500)
        out.mkdirs()
        val (side, fps) = (args.getString("caps") ?: "1080:30").split(':').map { it.toInt() }
        val resolution = ResolutionCap.entries.first { (it.shortSide ?: 0) == side }
        val frameRate = FrameRateCap.entries.first { it.fps == fps }
        val trash = AppTrash.forDevice(context)
        val index = ImageIndex(Room.inMemoryDatabaseBuilder(context, IndexDatabase::class.java).build())
        val codec = TransformerCodec(context)
        val compressor = VideoCompressor(trash, index, codec)

        val results = videos!!.split(',').mapIndexed { i, path ->
            val source = File(path)
            val duplicate = File(out, "anteater-compress-test-$i.mp4")
            source.copyTo(duplicate, overwrite = false)
            Files.setLastModifiedTime(duplicate.toPath(), FileTime.fromMillis(source.lastModified()))
            val original = duplicate.toMediaRef(MediaType.VIDEO)
            try {
                val before = codec.probe(duplicate)
                val started = System.nanoTime()
                val result = runBlocking { compressor.compress(original, resolution, frameRate) }
                val ms = (System.nanoTime() - started) / 1_000_000
                val line = buildString {
                    append("video $i at $side:$fps: $result in $ms ms (${"%.1f".format(before.durationMs.toDouble() / maxOf(ms, 1))} times real time)\n")
                    append("  before ${original.size} B $before\n")
                    if (result is VideoCompression.Done) {
                        append("  after ${result.copy.size} B ${codec.probe(duplicate)} (${result.copy.size * 100 / original.size}%)\n")
                        append("  mtime kept ${duplicate.lastModified() == source.lastModified()}, decodes ${codec.decodesEnds(duplicate)}")
                    }
                }
                Log.i(TAG, line)
                result
            } finally {
                runBlocking {
                    if (duplicate.exists()) trash.moveToTrash(listOf(duplicate.toMediaRef(MediaType.VIDEO)))
                    trash.purgeItems(trash.trashed().filter { it.original.path == duplicate.path }.map { it.file })
                }
            }
        }
        for (result in results) {
            assertTrue("$result", result is VideoCompression.Done)
            assertEquals(MediaType.VIDEO, (result as VideoCompression.Done).copy.mediaType)
        }
    }
}
