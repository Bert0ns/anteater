package io.github.bert0ns.anteater

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.compress.JpegInfo
import io.github.bert0ns.anteater.compress.JpegStatus
import io.github.bert0ns.anteater.compress.Losses
import io.github.bert0ns.anteater.compress.Marker
import io.github.bert0ns.anteater.compress.PhotoFormat
import io.github.bert0ns.anteater.folders.hiddenRules
import io.github.bert0ns.anteater.index.ImageIndex
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.Signal
import io.github.bert0ns.anteater.model.toMediaRef
import io.github.bert0ns.anteater.pipeline.DETECTORS
import io.github.bert0ns.anteater.pipeline.coverage
import io.github.bert0ns.anteater.review.Review
import io.github.bert0ns.anteater.trash.AppTrash
import io.github.bert0ns.anteater.ui.StorageFiles
import io.github.bert0ns.anteater.ui.tileMemoryKey
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.DayOfWeek
import kotlin.system.measureNanoTime

/**
 * Benchmarks navigation, refresh, database, folder-rule and trash paths on a realistic large synthetic library
 * (5,000 photos, 700 videos, 12,000 voice notes, 1,500 files, 300 trashed items) on the real device.
 * Numbers go to logcat under "anteater-speed".
 */
class NavigationSpeedDeviceTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dbName = "nav-speed-test.sqlite"

    @After
    fun cleanUp() {
        context.deleteDatabase(dbName)
    }

    @Test
    fun reportsNavigationAndRefreshLatencies(): Unit = runBlocking {
        val folder = tempFolder.newFolder("nav-speed-test")
        val root = "/storage/emulated/0"
        val roots = listOf(root)
        context.deleteDatabase(dbName)
        val index = ImageIndex.open(context, dbName)
        try {
            val photos = List(5_000) { i ->
                MediaRef("$root/DCIM/Camera/IMG_${20260000 + i}.jpg", 2_500_000L + (i % 500) * 10_000L, 1_700_000_000_000_000_000L + i * 1_000_000L, MediaType.IMAGE)
            }
            val videos = List(700) { i ->
                MediaRef("$root/DCIM/Camera/VID_${20260000 + i}.mp4", 35_000_000L + (i % 200) * 100_000L, 1_700_000_000_000_000_000L + i * 1_000_000L, MediaType.VIDEO)
            }
            val audio = List(12_000) { i ->
                val week = 202601 + (i % 50)
                val day = 1 + (i % 28)
                MediaRef("$root/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes/$week/PTT-202601${"%02d".format(day)}-WA${"%04d".format(i % 9999)}.opus", 32_000L + (i % 100) * 512L, 1_700_000_000_000_000_000L + i * 1_000_000L, MediaType.AUDIO)
            }
            val files = List(1_500) { i ->
                val path = when {
                    i < 100 -> "$root/Android/media/com.whatsapp/WhatsApp/Databases/msgstore-$i.db.crypt14"
                    i < 200 -> "$root/Android/media/com.whatsapp/WhatsApp/Backups/backup-$i.db"
                    i < 300 -> "$root/.hidden/cache-$i.bin"
                    i < 600 -> "$root/Download/doc-$i.pdf"
                    else -> "$root/Download/app-$i.apk"
                }
                MediaRef(path, 500_000L + (i % 100) * 10_000L, 1_700_000_000_000_000_000L + i * 1_000_000L, MediaType.FILE)
            }

            index.recordAll(photos + videos + audio + files)
            // Populate realistic signals & analyses for detectors.
            val blurSignals = photos.associate { it.path to if (it.path.hashCode() % 10 == 0) listOf(Signal("blur", 1, Category.BLURRY, 0.7f)) else emptyList() }
            index.setSignalsOfMany("blur", 1, blurSignals)
            val docSignals = photos.associate { it.path to if (it.path.hashCode() % 8 == 0) listOf(Signal("document", 1, Category.DOCUMENT, 0.6f)) else emptyList() }
            index.setSignalsOfMany("document", 1, docSignals)
            for (detector in DETECTORS.filter { it.id != "blur" && it.id != "document" }.take(5)) {
                index.setSignalsOfMany(detector.id, detector.version, photos.take(1_000).associate { it.path to emptyList() })
            }
            val shortAudio = audio.take(2_000).associate { it.path to listOf(Signal("short_audio", 1, Category.SHORT_AUDIO, 0.8f)) }
            index.setSignalsOfMany("short_audio", 1, shortAudio)
            val emptyFiles = files.takeLast(300).associate { it.path to listOf(Signal("empty_temporary", 1, Category.EMPTY_TEMPORARY, 1f)) }
            index.setSignalsOfMany("empty_temporary", 1, emptyFiles)
            val jpegInfo = JpegInfo(JpegStatus.ELIGIBLE, gainMap = false, quality = 92, marker = Marker(1, "balanced", "2026-01-01"), losses = Losses(), format = PhotoFormat.JPEG)
            index.batch(photos.take(1_000).map { it.path }) { recorded ->
                for (path in recorded) index.setJpegBeforeScan(path, jpegInfo, 4000, 3000)
            }

            // Build a 300-item trash in cacheDir.
            val volume = File(folder, "volume").apply { mkdirs() }
            val trash = AppTrash(volumes = { listOf(volume) })
            val trashSources = List(300) { i ->
                val f = File(volume, "DCIM/trash_$i.jpg").apply {
                    parentFile!!.mkdirs()
                    writeBytes(ByteArray(256) { (i % 256).toByte() })
                }
                f.toMediaRef(MediaType.IMAGE)
            }
            trash.moveToTrash(trashSources)

            val review = Review(index, trash, roots = { roots }, shownHidden = { emptySet() })

            // 1. Storage query + StorageFiles construction
            val storageNanos = measureNanoTime {
                val items = review.storage(Build.VERSION.SDK_INT, heicEncoder = true, hdrEncoder = { true }, held = emptySet())
                val sf = StorageFiles(items, DayOfWeek.MONDAY)
                assertTrue(sf.of(io.github.bert0ns.anteater.ui.StorageTab.AUDIO).size == 12_000)
            }
            Log.i(TAG, "storage load (19.2k items): ${millis(storageNanos, 1)} ms")

            // 2. Clean overviews + largestVideos + file/audio overviews (warm repeat)
            review.overviews()
            review.fileOverview()
            review.audioOverview()
            val cleanRepeatNanos = measureNanoTime {
                repeat(3) {
                    review.overviews()
                    review.largestVideos()
                    review.fileOverview()
                    review.audioOverview()
                }
            }
            Log.i(TAG, "clean repeat (overviews+videos+file+audio): ${millis(cleanRepeatNanos, 3)} ms")

            // 3. Settings: hiddenFolderSummaries + coverage
            val hiddenNanos = measureNanoTime {
                repeat(3) { review.hiddenFolderSummaries() }
            }
            Log.i(TAG, "hiddenFolderSummaries (13.5k files+audio): ${millis(hiddenNanos, 3)} ms")

            val coverageNanos = measureNanoTime {
                repeat(3) { index.coverage() }
            }
            Log.i(TAG, "coverage: ${millis(coverageNanos, 3)} ms")

            // 4. Trash listing (300 items): cold vs warm repeat
            val trashColdNanos = measureNanoTime {
                assertTrue(trash.trashed().size == 300)
            }
            val trashWarmNanos = measureNanoTime {
                repeat(5) { assertTrue(trash.trashed().size == 300) }
            }
            Log.i(TAG, "trash list cold (300 items): ${millis(trashColdNanos, 1)} ms")
            Log.i(TAG, "trash list repeat (300 items): ${millis(trashWarmNanos, 5)} ms")

            // 5. hiddenRules over 13.5k paths
            val paths = (audio + files).map { it.path }
            val hiddenRulesNanos = measureNanoTime {
                var hidden = 0
                for (p in paths) if (hiddenRules(p, roots).isNotEmpty()) hidden++
                assertTrue(hidden == 300)
            }
            Log.i(TAG, "hiddenRules (13.5k paths): ${millis(hiddenRulesNanos, 1)} ms")

            // 6. tileMemoryKey(file) for 48 files (main-thread stat cost)
            val trashedFiles = trash.trashed().take(48).map { it.file }
            val keyStatNanos = measureNanoTime {
                repeat(10) { for (f in trashedFiles) tileMemoryKey(f) }
            }
            Log.i(TAG, "tileMemoryKey stat (48 files): ${millis(keyStatNanos, 10)} ms")
        } finally {
            index.close()
        }
    }

    private companion object {
        const val TAG = "anteater-speed"
    }
}
