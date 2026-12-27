package io.github.bert0ns.anteater.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.compress.JpegInfo
import io.github.bert0ns.anteater.compress.JpegStatus
import io.github.bert0ns.anteater.compress.VideoInfo
import io.github.bert0ns.anteater.compress.VideoStatus
import io.github.bert0ns.anteater.folders.AudioSource
import io.github.bert0ns.anteater.folders.FolderTotal
import io.github.bert0ns.anteater.folders.audioSource
import io.github.bert0ns.anteater.folders.audioSourceAndDate
import io.github.bert0ns.anteater.folders.hiddenFolderSummaries
import io.github.bert0ns.anteater.folders.hiddenFolderSummariesFromTotals
import io.github.bert0ns.anteater.folders.hiddenRules
import io.github.bert0ns.anteater.folders.isCameraFolder
import io.github.bert0ns.anteater.folders.isHidden
import io.github.bert0ns.anteater.folders.isMessagingFolder
import io.github.bert0ns.anteater.folders.isStickerFolder
import io.github.bert0ns.anteater.folders.voiceNoteDate
import io.github.bert0ns.anteater.index.StorageItem
import io.github.bert0ns.anteater.index.memoryIndex
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.Signal
import io.github.bert0ns.anteater.model.toMediaRef
import io.github.bert0ns.anteater.review.Review
import io.github.bert0ns.anteater.review.ReviewOrder
import io.github.bert0ns.anteater.sources.FavoritePathsCache
import io.github.bert0ns.anteater.trash.AppTrash
import io.github.bert0ns.anteater.trash.Trash
import io.github.bert0ns.anteater.trash.TrashedImage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.time.Clock
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Properties
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NavigationPerformanceTest {
    @get:Rule
    val folder = TemporaryFolder()

    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `folder segment helpers match zero-allocation rules across edge cases`() {
        assertTrue(isCameraFolder("/storage/emulated/0/DCIM/Camera/IMG_1.jpg"))
        assertTrue(isCameraFolder("/storage/emulated/0/dcim/a.jpg"))
        assertFalse(isCameraFolder("/storage/emulated/0/Pictures/dcim.jpg"))
        assertFalse(isCameraFolder("/storage/emulated/0/my_dcim/a.jpg"))

        assertTrue(isMessagingFolder("/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/a.jpg"))
        assertFalse(isMessagingFolder("/storage/emulated/0/Pictures/whatsapp.jpg"))

        assertTrue(isStickerFolder("/storage/emulated/0/WhatsApp/Media/WhatsApp Stickers/s.webp"))
        assertTrue(isStickerFolder("/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Backup Excluded Stickers/s.webp"))
        assertFalse(isStickerFolder("/storage/emulated/0/Pictures/My Stickers/s.webp"))
        assertFalse(isStickerFolder("/storage/emulated/0/WhatsApp/Media/WhatsApp Images/stickers.webp"))
    }

    @Test
    fun `hiddenFolderSummariesFromTotals matches per-file hiddenFolderSummaries`() {
        val roots = listOf("/storage/emulated/0")
        val refs = listOf(
            MediaRef("/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Databases/msgstore.db", 100, 0, MediaType.FILE),
            MediaRef("/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Databases/sub/a.db", 250, 0, MediaType.FILE),
            MediaRef("/storage/emulated/0/WhatsApp/Backups/b.db", 400, 0, MediaType.FILE),
            MediaRef("/storage/emulated/0/WhatsApp/Backups/.tmp/c.db", 50, 0, MediaType.FILE),
            MediaRef("/storage/emulated/0/.cache/d.opus", 75, 0, MediaType.AUDIO),
            MediaRef("/storage/emulated/0/.dotfile.txt", 999, 0, MediaType.FILE),
            MediaRef("/storage/emulated/0/Download/normal.pdf", 300, 0, MediaType.FILE),
        )
        val totals = refs.groupBy { it.path.substringBeforeLast('/') }
            .map { (dir, items) -> FolderTotal(dir, items.size, items.sumOf { it.size }) }

        assertEquals(hiddenFolderSummaries(refs, roots), hiddenFolderSummariesFromTotals(totals, roots))
        assertEquals(listOf("whatsapp_backups", "dot_folders"), hiddenRules("/storage/emulated/0/WhatsApp/Backups/.tmp/c.db", roots))
        assertTrue(isHidden("/storage/emulated/0/WhatsApp/Backups/.tmp/c.db", roots, setOf("whatsapp_backups")))
        assertFalse(isHidden("/storage/emulated/0/WhatsApp/Backups/.tmp/c.db", roots, setOf("whatsapp_backups", "dot_folders")))
        assertEquals(emptyList<String>(), hiddenRules("/storage/emulated/0/.dotfile.txt", roots))
    }

    @Test
    fun `audioSourceAndDate matches audioSource and voiceNoteDate`() {
        val paths = listOf(
            "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes/202601/PTT-20260115-WA0001.opus",
            "/storage/emulated/0/Download/ptt-20260230-bad-date.opus",
            "/storage/emulated/0/WhatsApp/Media/WhatsApp Audio/AUD-20260101-WA0001.mp3",
            "/storage/emulated/0/WhatsApp/Media/WhatsApp Voice Notes/clip.m4a",
            "/storage/emulated/0/Music/song.mp3",
        )
        for (path in paths) {
            assertEquals(path, audioSource(path) to voiceNoteDate(path), audioSourceAndDate(path))
        }
    }

    @Test
    fun `fileRequest with known size and mtimeNs matches tileMemoryKey without stating disk`() {
        val file = File(folder.root, "photo.jpg").apply {
            writeBytes(ByteArray(2048) { 1 })
            setLastModified(1_700_000_000_000L)
        }
        val expectedKey = tileMemoryKey(file).key
        val fromIndex = fileRequest(context, file, "Review.tile", tile = true, meta = MediaRef(file.path, file.length(), file.lastModified() * 1_000_000L))
        assertEquals(expectedKey, fromIndex.memoryCacheKey)
        // Even if the file does not exist on disk yet, supplying meta builds the key without stat().
        val virtual = File(folder.root, "not-on-disk.jpg")
        val virtualReq = fileRequest(context, virtual, "Review.tile", tile = true, meta = MediaRef(virtual.path, 4096, 1_700_000_000_123_456_789L))
        assertEquals("tile:${virtual.path}:4096:1700000000123", virtualReq.memoryCacheKey)
    }

    @Test
    fun `StorageFiles lazily sorts audio by date order and preserves largest-first ties`() {
        val a = StorageItem(MediaRef("/a.opus", 100, 0, MediaType.AUDIO), source = AudioSource.VOICE_NOTES, storedDay = LocalDate.of(2026, 3, 10))
        val b = StorageItem(MediaRef("/b.opus", 500, 0, MediaType.AUDIO), source = AudioSource.VOICE_NOTES, storedDay = LocalDate.of(2026, 3, 12))
        val c = StorageItem(MediaRef("/c.opus", 300, 0, MediaType.AUDIO), source = AudioSource.OTHER, storedDay = LocalDate.of(2026, 3, 12))
        val files = StorageFiles(listOf(b, c, a), DayOfWeek.MONDAY)

        val bySize = files.listed(StorageState(tab = StorageTab.AUDIO, files = files, order = ReviewOrder.SIZE))
        assertEquals(listOf("/b.opus", "/c.opus", "/a.opus"), bySize.map { it.file.path })

        val byDay = files.listed(StorageState(tab = StorageTab.AUDIO, files = files, order = ReviewOrder.DAY))
        assertEquals(listOf("/b.opus", "/c.opus", "/a.opus"), byDay.map { it.file.path })

        val byMonthVoice = files.listed(StorageState(tab = StorageTab.AUDIO, files = files, order = ReviewOrder.MONTH, source = AudioSource.VOICE_NOTES))
        assertEquals(listOf("/b.opus", "/a.opus"), byMonthVoice.map { it.file.path })
    }

    @Test
    fun `Review caches file and audio rankings and invalidates on excluded folder or file change`() = runBlocking {
        memoryIndex().use { index ->
            val trash = AppTrash(volumes = { listOf(folder.root) })
            val audioRef = MediaRef("/storage/emulated/0/Audio/a.opus", 1_000, 1, MediaType.AUDIO)
            val fileRef = MediaRef("/storage/emulated/0/Download/empty.tmp", 0, 1, MediaType.FILE)
            index.recordAll(listOf(audioRef, fileRef))
            index.setSignalsOfMany("short_audio", 1, mapOf(audioRef.path to listOf(Signal("short_audio", 1, Category.SHORT_AUDIO, 1f))))
            index.setSignalsOfMany("empty_temporary", 1, mapOf(fileRef.path to listOf(Signal("empty_temporary", 1, Category.EMPTY_TEMPORARY, 1f))))

            val review = Review(index, trash, roots = { listOf("/storage/emulated/0") })
            assertEquals(1, review.audioOverview().categories.first { it.category == Category.SHORT_AUDIO }.count)
            assertEquals(1, review.fileOverview().categories.first { it.category == Category.EMPTY_TEMPORARY }.count)
            // Repeat calls hit cache and return identical figures.
            assertEquals(1, review.audioOverview().categories.first { it.category == Category.SHORT_AUDIO }.count)
            assertEquals(1, review.fileOverview().categories.first { it.category == Category.EMPTY_TEMPORARY }.count)

            // Excluding the folder invalidates cached file/audio rankings immediately.
            index.excludeFolder("/storage/emulated/0/Audio")
            assertEquals(0, review.audioOverview().categories.first { it.category == Category.SHORT_AUDIO }.count)
            assertEquals(1, review.fileOverview().categories.first { it.category == Category.EMPTY_TEMPORARY }.count)
        }
    }

    @Test
    fun `AppTrash origin cache reflects retention changes and external edits`() = runBlocking {
        val volume = folder.newFolder("vol")
        var now = Instant.parse("2026-10-19T12:00:00Z")
        var retention = Duration.ofDays(30)
        val clock = object : Clock() {
            override fun instant() = now
            override fun getZone() = ZoneOffset.UTC
            override fun withZone(zone: java.time.ZoneId) = this
        }
        val trash = AppTrash(volumes = { listOf(volume) }, clock = clock, retention = { retention })
        val src = File(volume, "DCIM/a.jpg").apply {
            parentFile!!.mkdirs()
            writeText("hello")
        }
        trash.moveToTrash(listOf(src.toMediaRef()))

        val first = trash.trashed().single()
        assertEquals(now + Duration.ofDays(30), first.purgeAt)

        // Changing retention recomputes purgeAt even on a cache hit.
        retention = Duration.ofDays(7)
        val second = trash.trashed().single()
        assertEquals(now + Duration.ofDays(7), second.purgeAt)

        // External modification of origin.properties invalidates the cached entry.
        val originFile = File(second.file.parentFile, "origin.properties")
        val props = Properties().apply { originFile.inputStream().use(::load) }
        props["favorite"] = "true"
        originFile.outputStream().use { props.store(it, null) }
        originFile.setLastModified(originFile.lastModified() + 2_000)

        val third = trash.trashed().single()
        assertTrue(third.favorite)
    }

    private fun await(timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `openStorage skips redundant full reload when index and inputs did not change`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        memoryIndex().use { index ->
            val trash = AppTrash(volumes = { listOf(folder.root) })
            val review = Review(index, trash)
            val model = ReviewViewModel(app, review)
            index.record(MediaRef("/storage/emulated/0/DCIM/a.jpg", 1_000, 1, MediaType.IMAGE))

            model.openStorage()
            await { model.storagePage.state.value.loaded && !model.state.value.loading }
            val firstFiles = model.storagePage.state.value.files
            assertTrue(firstFiles != null)

            // Leave Storage and return without changing the index: the loaded StorageFiles instance is reused.
            model.selectDestination(Destination.Clean)
            await { model.state.value.destination == Destination.Clean && !model.state.value.loading }

            model.openStorage()
            await { model.state.value.screen == Screen.Storage && !model.state.value.loading }
            assertTrue(model.storagePage.state.value.files === firstFiles)

            // Adding a file bumps index.version, so returning reloads Storage with the new item.
            index.record(MediaRef("/storage/emulated/0/DCIM/b.jpg", 2_000, 2, MediaType.IMAGE))
            model.selectDestination(Destination.Clean)
            await { model.state.value.destination == Destination.Clean && !model.state.value.loading }
            model.openStorage()
            await { model.storagePage.state.value.of(StorageTab.PHOTOS).size == 2 }
            assertEquals(2, model.storagePage.state.value.of(StorageTab.PHOTOS).size)
        }
    }

    @Test
    fun `FoldSplit panel animation does not recompose panel rows or detail on every frame`() {
        var folded by mutableStateOf(false)
        var rowCompositions = 0
        var detailCompositions = 0

        compose.setContent {
            AnteaterTheme {
                Box(Modifier.size(750.dp, 832.dp)) {
                    FoldSplit(
                        folded = folded,
                        onToggleFold = { folded = !folded },
                        reducedMotion = false,
                        panelHeader = { Text("Clean") },
                        panelRows = { isFolded, openAlpha ->
                            rowCompositions++
                            FoldPanelRow(
                                selected = true,
                                folded = isFolded,
                                openAlpha = openAlpha,
                                leading = { Text("A") },
                                title = "Similar copies",
                                subtitle = "12 photos",
                                spokenDescription = "Similar copies",
                                onClick = {},
                            )
                        },
                    ) {
                        detailCompositions++
                        Text("Detail")
                    }
                }
            }
        }
        compose.waitForIdle()
        val rowsBefore = rowCompositions
        val detailBefore = detailCompositions

        compose.mainClock.autoAdvance = false
        compose.runOnIdle { folded = true }
        // Advance through the 300ms animation in 16ms frame steps.
        repeat(22) { compose.mainClock.advanceTimeBy(16) }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()

        // Only the final settledFolded flip may recompose panelRows; detail never recomposes mid-animation.
        assertTrue("Expected <= 2 row recompositions during fold animation, got ${rowCompositions - rowsBefore}", rowCompositions - rowsBefore <= 2)
        assertTrue("Expected <= 1 detail recomposition during fold animation, got ${detailCompositions - detailBefore}", detailCompositions - detailBefore <= 1)
    }

    @Test
    fun `storageSnapshotKey invalidates on audio duration, jpeg, video box and time zone changes`() = runBlocking {
        memoryIndex().use { index ->
            val trash = AppTrash(volumes = { listOf(folder.root) })
            var zone = ZoneId.of("UTC")
            val review = Review(index, trash, zone = { zone })
            val photo = MediaRef("/storage/emulated/0/DCIM/a.jpg", 10_000, 1, MediaType.IMAGE)
            val video = MediaRef("/storage/emulated/0/DCIM/v.mp4", 20_000, 1, MediaType.VIDEO)
            val audio = MediaRef("/storage/emulated/0/Audio/a.opus", 5_000, 1, MediaType.AUDIO)
            index.recordAll(listOf(photo, video, audio))

            val initial = review.storageSnapshotKey(emptySet())
            index.setDuration(audio.path, 4_200L)
            val afterDuration = review.storageSnapshotKey(emptySet())
            assertNotEquals(initial, afterDuration)

            index.setJpeg(photo.path, JpegInfo(JpegStatus.ELIGIBLE))
            val afterJpeg = review.storageSnapshotKey(emptySet())
            assertNotEquals(afterDuration, afterJpeg)

            index.setVideo(video.path, VideoInfo(VideoStatus.ELIGIBLE))
            val afterVideo = review.storageSnapshotKey(emptySet())
            assertNotEquals(afterJpeg, afterVideo)

            zone = ZoneId.of("Europe/Rome")
            assertNotEquals(afterVideo, review.storageSnapshotKey(emptySet()))
        }
    }

    @Test
    fun `cancelled StorageModel reload does not fire onLoaded`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var loadedCallbacks = 0
        val model = StorageModel(
            read = {
                gate.await()
                emptyList()
            },
            device = { null },
            onLoaded = { loadedCallbacks++ },
        )
        val job = launch(Dispatchers.Default) { model.reload() }
        job.cancel()
        job.join()
        assertEquals(0, loadedCallbacks)
        assertFalse(model.state.value.loaded)
    }

    @Test
    fun `recordCategoryScroll preserves mid-fling position across destination switches`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        memoryIndex().use { index ->
            val trash = AppTrash(volumes = { listOf(folder.root) })
            val photos = List(6) { i -> MediaRef("/storage/emulated/0/DCIM/b$i.jpg", 2_000, i.toLong(), MediaType.IMAGE) }
            index.recordAll(photos)
            index.setSignalsOfMany("blur", 1, photos.associate { it.path to listOf(Signal("blur", 1, Category.BLURRY, 0.9f)) })
            val model = ReviewViewModel(app, Review(index, trash))
            model.open(Category.BLURRY)
            await { model.state.value.screen == Screen.Category(Category.BLURRY) && model.state.value.page.isNotEmpty() }

            val categoryScreen = Screen.Category(Category.BLURRY)
            // Record a mid-fling scroll row without emitting a settled saveCategoryScroll.
            model.recordCategoryScroll(4, categoryScreen, model.state.value.pageTurn)
            assertEquals(0, model.state.value.categoryScrollIndex)

            // Leave Clean mid-fling and come back: the live row was captured into the saved session.
            model.openStorage()
            await { model.state.value.screen == Screen.Storage }
            model.selectDestination(Destination.Clean)
            await { model.state.value.screen == categoryScreen && !model.state.value.loading }
            assertEquals(4, model.state.value.categoryScrollIndex)
        }
    }

    @Test
    fun `TileStoreQueue bounds pending writes and recycles dropped bitmaps`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val queue = TileStoreQueue(capacity = 1, scope = scope)
        try {
            val b1 = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
            val b2 = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
            val b3 = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
            assertTrue(
                queue.enqueue(b1) {
                    started.countDown()
                    release.await(5, TimeUnit.SECONDS)
                },
            )
            assertTrue(started.await(5, TimeUnit.SECONDS))
            // b1 is in flight, b2 fills the single buffered slot, b3 overflows and is recycled immediately.
            val b2Started = CountDownLatch(1)
            val nextProcessed = CountDownLatch(1)
            assertTrue(
                queue.enqueue(b2) {
                    b2Started.countDown()
                    error("simulated disk failure")
                },
            )
            assertFalse(queue.enqueue(b3) {})
            assertTrue(b3.isRecycled)
            release.countDown()
            assertTrue(b2Started.await(5, TimeUnit.SECONDS))
            // After b2 throws, the worker stays alive, recycles b2, and processes subsequent tiles.
            val b4 = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
            assertTrue(queue.enqueue(b4) { nextProcessed.countDown() })
            assertTrue(nextProcessed.await(5, TimeUnit.SECONDS))
            assertTrue(b2.isRecycled)
        } finally {
            release.countDown()
            scope.cancel()
        }
    }

    @Test
    fun `selectCleanTab on open Fold previews cached category session immediately`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        memoryIndex().use { index ->
            val trash = AppTrash(volumes = { listOf(folder.root) })
            val photo = MediaRef("/storage/emulated/0/DCIM/b1.jpg", 2_000, 1L, MediaType.IMAGE)
            val audio = MediaRef("/storage/emulated/0/Audio/a1.opus", 1_000, 1L, MediaType.AUDIO)
            index.recordAll(listOf(photo, audio))
            index.setSignalsOfMany("blur", 1, mapOf(photo.path to listOf(Signal("blur", 1, Category.BLURRY, 0.9f))))
            index.setSignalsOfMany("short_audio", 1, mapOf(audio.path to listOf(Signal("short_audio", 1, Category.SHORT_AUDIO, 0.9f))))

            val gate = CompletableDeferred<Unit>()
            var blockFavorites = false
            val review = Review(
                index,
                trash,
                favorites = {
                    if (blockFavorites) gate.await()
                    emptySet()
                },
            )
            val model = ReviewViewModel(app, review)
            model.refresh()
            await { model.state.value.cleanLoaded && !model.state.value.loading }

            // Populate both category sessions on open Fold.
            model.selectCleanTab(CleanTab.PHOTOS, openFold = true)
            await { model.state.value.screen == Screen.Category(Category.BLURRY, MediaType.IMAGE) && !model.state.value.loading }
            model.selectCleanTab(CleanTab.AUDIO, openFold = true)
            await { model.state.value.screen == Screen.Category(Category.SHORT_AUDIO, MediaType.AUDIO) && !model.state.value.loading }

            // Block favorites() during refresh, then switch back to Photos: saved session must appear immediately.
            blockFavorites = true
            model.selectCleanTab(CleanTab.PHOTOS, openFold = true)
            await { model.state.value.cleanTab == CleanTab.PHOTOS && model.state.value.screen == Screen.Category(Category.BLURRY, MediaType.IMAGE) }
            assertEquals(1, model.state.value.page.size)
            gate.complete(Unit)
            await { !model.state.value.loading }
        }
    }

    @Test
    fun `prewarm loads Storage and Trash in background and openTrash does not block tab switches`(): Unit = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        memoryIndex().use { index ->
            val volume = folder.newFolder("prewarm-vol")
            val src = File(volume, "DCIM/t.jpg").apply {
                parentFile!!.mkdirs()
                writeBytes(ByteArray(128))
            }
            val appTrash = AppTrash(volumes = { listOf(volume) })
            appTrash.moveToTrash(listOf(src.toMediaRef()))
            index.record(MediaRef("/storage/emulated/0/DCIM/p.jpg", 2_000, 1L, MediaType.IMAGE))

            val gate = CompletableDeferred<Unit>()
            var blockTrash = false
            val slowTrash = object : Trash by appTrash {
                override suspend fun trashed(): List<TrashedImage> {
                    if (blockTrash) gate.await()
                    return appTrash.trashed()
                }
            }
            val model = ReviewViewModel(app, Review(index, slowTrash))
            model.prewarm()
            await { model.storagePage.state.value.loaded && model.state.value.trashed.size == 1 }

            // Storage is already warm: opening it does not trigger loading or wipe loaded files.
            val prewarmedFiles = model.storagePage.state.value.files
            model.openStorage()
            await { model.state.value.screen == Screen.Storage }
            assertFalse(model.state.value.loading)
            assertTrue(model.storagePage.state.value.files === prewarmedFiles)

            // Even while a Trash refresh is blocked on FUSE I/O, opening Trash shows cached items and allows tab switches.
            blockTrash = true
            model.openTrash()
            await { model.state.value.screen == Screen.Trash }
            assertFalse(model.state.value.loading)
            assertEquals(1, model.state.value.trashed.size)

            model.selectTrashTab(TrashDayTab.PHOTOS)
            await { model.state.value.trashTab == TrashDayTab.PHOTOS }
            gate.complete(Unit)
        }
    }

    @Test
    fun `repeated openTrash during cold load does not cancel the active listing`(): Unit = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        memoryIndex().use { index ->
            val volume = folder.newFolder("cold-trash-vol")
            val src = File(volume, "DCIM/t.jpg").apply {
                parentFile!!.mkdirs()
                writeBytes(ByteArray(128))
            }
            val appTrash = AppTrash(volumes = { listOf(volume) })
            appTrash.moveToTrash(listOf(src.toMediaRef()))

            val started = CompletableDeferred<Unit>()
            val gate = CompletableDeferred<Unit>()
            val slowTrash = object : Trash by appTrash {
                override suspend fun trashed(): List<TrashedImage> {
                    started.complete(Unit)
                    gate.await()
                    return appTrash.trashed()
                }
            }
            val model = ReviewViewModel(app, Review(index, slowTrash))
            model.openTrash()
            await { started.isCompleted }
            assertEquals(Screen.Trash, model.state.value.screen)

            // Tapping Trash again while the first cold read is in flight must keep the active read alive.
            model.openTrash()
            gate.complete(Unit)
            await { !model.state.value.loading && model.state.value.trashed.size == 1 }
            assertEquals(1, model.state.value.trashed.size)
        }
    }

    @Test
    fun `FavoritePathsCache rejects stale in-flight writes after invalidate and honours TTL and live checks`(): Unit = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        var now = 0L
        var calls = 0
        val gate = CompletableDeferred<Unit>()
        var firstBlocked = true
        var result = setOf("/old.jpg")
        val cache = FavoritePathsCache(
            resolver = app.contentResolver,
            ttlNanos = 1_000L,
            clockNanos = { now },
            query = {
                calls++
                val snapshot = result
                if (firstBlocked) {
                    firstBlocked = false
                    gate.await()
                }
                snapshot
            },
        )
        try {
            val inflight = async { cache.get() }
            while (calls == 0) delay(5)
            // Invalidate while the first read is in flight; its stale result must not be cached.
            result = setOf("/new.jpg")
            cache.invalidate()
            gate.complete(Unit)
            assertEquals(setOf("/old.jpg"), inflight.await())

            // Next get() must re-query because the earlier generation was invalidated.
            assertEquals(setOf("/new.jpg"), cache.get())
            assertEquals(2, calls)
            // Within TTL it hits the cache.
            now = 500L
            assertEquals(setOf("/new.jpg"), cache.get())
            assertEquals(2, calls)
            // Past TTL it re-queries.
            now = 1_500L
            result = setOf("/fresh.jpg")
            assertEquals(setOf("/fresh.jpg"), cache.get())
            assertEquals(3, calls)
            // live() always bypasses the cache.
            result = setOf("/live.jpg")
            assertEquals(setOf("/live.jpg"), cache.live())
            assertEquals(4, calls)
        } finally {
            cache.close()
        }
    }
}
