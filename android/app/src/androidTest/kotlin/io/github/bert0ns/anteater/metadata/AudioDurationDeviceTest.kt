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
 *     adb uninstall io.github.bert0ns.anteater.heiccheck.test
 *     adb uninstall io.github.bert0ns.anteater.heiccheck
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
     * Reads the duration of every audio file under the shared storage, on as many threads as the scan uses and then by
     * extension alone, and logs the counts and times under "anteater-speed": no path leaves the phone. A file whose read
     * throws is counted, as the scan counts it as a failure. Run it with the phone's real voice notes to check the duration
     * step fits the normal scan (#626).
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
            var threw = 0
            val nanos = measureNanoTime {
                threw = runBlocking { files.map { async(pool) { runCatching { readAudioDurationMs(it) } } }.awaitAll() }.count { it.isFailure }
            }
            Log.i(TAG, "audio duration all: ${files.size} files on $threads threads in ${millis(nanos, 1)} ms, $threw threw")
        }
        val byExtension = files.groupBy { extension(it.name) }
        for ((ext, group) in byExtension.toSortedMap()) {
            var ogg = 0
            var none = 0
            var threw = 0
            // One timed pass: the Ogg reader first, as readAudioDurationMs starts with it, then the whole reader for what it leaves.
            val nanos = measureNanoTime {
                for (file in group) {
                    if (oggDurationMs(file) != null) {
                        ogg++
                        continue
                    }
                    val read = runCatching { readAudioDurationMs(file) }
                    if (read.isFailure) {
                        threw++
                    } else if (read.getOrNull() == null) {
                        none++
                    }
                }
            }
            Log.i(TAG, "audio duration .$ext: ${group.size} files, ${millis(nanos, group.size)} ms each alone, $ogg from Ogg pages, $none with none, $threw threw")
        }
        assertEquals(files.size, byExtension.values.sumOf { it.size })
    }

    private companion object {
        const val TAG = "anteater-speed"
    }
}
