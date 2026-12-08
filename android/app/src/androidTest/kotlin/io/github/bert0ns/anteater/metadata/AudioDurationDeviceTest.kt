package io.github.bert0ns.anteater.metadata

import android.content.Context
import android.os.Environment
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.github.bert0ns.anteater.files.extension
import io.github.bert0ns.anteater.files.isAudioExtension
import io.github.bert0ns.anteater.millis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.system.measureNanoTime

/**
 * The golden audio of fixtures/audio/, read by the phone's own parsers where the Ogg reader leaves them, and how long
 * reading every audio file on the phone takes (docs/design.md §4, #626). Robolectric has no media parser, so only a phone
 * can run this. On a phone you use, run it by hand beside the installed Anteater, not with connectedDebugAndroidTest,
 * which uninstalls the app and its index when it ends:
 *
 *     ./gradlew -PapplicationIdSuffix=.heiccheck assembleDebug assembleDebugAndroidTest
 *     adb install -t app/build/outputs/apk/debug/app-debug.apk
 *     adb install -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
 *     adb shell am instrument -w -e class io.github.bert0ns.anteater.metadata.AudioDurationDeviceTest \
 *         io.github.bert0ns.anteater.heiccheck.test/androidx.test.runner.AndroidJUnitRunner
 *     adb logcat -d -s anteater-speed:I
 */
class AudioDurationDeviceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets
    private val fixtures = JSONObject(assets.open("durations.json").bufferedReader().readText())

    private fun copy(name: String): File = File(context.cacheDir, name).apply {
        assets.open(name).use { input -> outputStream().use(input::copyTo) }
    }

    @Test
    fun readsTheGoldenDurations() {
        val tolerance = fixtures.getLong("tolerance_ms")
        val audio = fixtures.getJSONObject("audio")
        for (name in audio.keys()) {
            val want = audio.getJSONObject(name)
            val read = readAudioDurationMs(copy(name))
            if (want.isNull("duration_ms")) {
                assertNull(name, read)
            } else {
                assertTrue("$name: $read", read != null && abs(read - want.getLong("duration_ms")) <= tolerance)
            }
        }
    }

    /**
     * Reads the duration of every audio file under the shared storage, once alone and once on as many threads as the scan
     * uses, and logs the counts and times by extension under "anteater-speed": no path leaves the phone. Run it with the
     * phone's real voice notes to choose the scan's batch and check it fits the normal scan (#626).
     */
    @Test
    fun reportsMillisecondsPerAudioFile() {
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("appops set --uid ${context.packageName} MANAGE_EXTERNAL_STORAGE allow")
            .close()
        Thread.sleep(500)
        assertTrue("All files access was not granted", Environment.isExternalStorageManager())
        val files = Environment.getExternalStorageDirectory().walkTopDown()
            .filter { it.isFile && it.length() > 0 && isAudioExtension(it.path) }
            .toList()
        // The scan's own reads first, on as many threads as it uses: only this first pass finds the page cache cold.
        for (threads in listOf(8, 4)) {
            val pool = Dispatchers.IO.limitedParallelism(threads)
            val nanos = measureNanoTime {
                runBlocking { files.map { async(pool) { readAudioDurationMs(it) } }.awaitAll() }
            }
            Log.i(TAG, "audio duration all: ${files.size} files on $threads threads in ${millis(nanos, 1)} ms")
        }
        val byExtension = files.groupBy { extension(it.name) }
        for ((ext, group) in byExtension.toSortedMap()) {
            val nanos = measureNanoTime { group.forEach(::readAudioDurationMs) }
            val ogg = group.count { oggDurationMs(it) != null }
            val none = group.count { readAudioDurationMs(it) == null }
            Log.i(TAG, "audio duration .$ext: ${group.size} files, ${millis(nanos, group.size)} ms each alone, $ogg from Ogg pages, $none with none")
        }
        assertEquals(files.size, byExtension.values.sumOf { it.size })
    }

    private companion object {
        const val TAG = "anteater-speed"
    }
}
