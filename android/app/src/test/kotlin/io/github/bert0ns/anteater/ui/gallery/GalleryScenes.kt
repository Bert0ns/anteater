package io.github.bert0ns.anteater.ui.gallery

import android.app.usage.StorageStatsManager
import android.os.Looper
import android.os.storage.StorageManager
import android.text.format.Formatter
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.compress.BatchResult
import io.github.bert0ns.anteater.compress.BatchState
import io.github.bert0ns.anteater.compress.FrameRateCap
import io.github.bert0ns.anteater.compress.HdrTransfer
import io.github.bert0ns.anteater.compress.JpegInfo
import io.github.bert0ns.anteater.compress.JpegStatus
import io.github.bert0ns.anteater.compress.Losses
import io.github.bert0ns.anteater.compress.Marker
import io.github.bert0ns.anteater.compress.Refusal
import io.github.bert0ns.anteater.compress.ResolutionCap
import io.github.bert0ns.anteater.compress.SlowMotion
import io.github.bert0ns.anteater.compress.VideoInfo
import io.github.bert0ns.anteater.compress.VideoRefusal
import io.github.bert0ns.anteater.compress.VideoStatus
import io.github.bert0ns.anteater.compress.previewWindow
import io.github.bert0ns.anteater.detectors.InstalledApkDetector
import io.github.bert0ns.anteater.diagnostics.Crashes
import io.github.bert0ns.anteater.folders.AudioSource
import io.github.bert0ns.anteater.metadata.VideoMetadata
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.GROUP_KEY
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.ROLE_KEY
import io.github.bert0ns.anteater.model.ReviewState
import io.github.bert0ns.anteater.model.Role
import io.github.bert0ns.anteater.pipeline.Failure
import io.github.bert0ns.anteater.pipeline.IndexWorker
import io.github.bert0ns.anteater.pipeline.Indexing
import io.github.bert0ns.anteater.pipeline.ScanKind
import io.github.bert0ns.anteater.pipeline.ScanProgress
import io.github.bert0ns.anteater.pipeline.Stats
import io.github.bert0ns.anteater.pipeline.VIDEO_METADATA_STEP
import io.github.bert0ns.anteater.review.ReviewOrder
import io.github.bert0ns.anteater.trash.Freed
import io.github.bert0ns.anteater.trash.FreedKind
import io.github.bert0ns.anteater.trash.Trash
import io.github.bert0ns.anteater.trash.TrashedImage
import io.github.bert0ns.anteater.ui.ReviewViewModel
import io.github.bert0ns.anteater.ui.Screen
import io.github.bert0ns.anteater.ui.StorageTab
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime

/** Read before the list: what a reviewer needs to know about how the images were made. */
const val NOTES = "Notes: every picture is drawn in code and the numbers are made up. " +
    "Paths in the full size view and on the map start with a temporary folder of the test, not the phone's, and its name changes at each image. " +
    "The test window has no status bar or gesture bar, so the top bar starts at the top edge. " +
    "A dialog sits at the top edge and is as wide as the screen, where the phone centers it with a margin on each side. " +
    "The dark images are the app in night mode, with its dark color scheme."

private fun Gallery.awaitModel(model: ReviewViewModel, what: String, condition: (ReviewViewModel) -> Boolean) = await(what) { !model.state.value.loading && condition(model) }

/** The screens of Storage that the redesign asks for: phones, the Fold closed and open, the three text sizes and both themes. */
private val storageVariants = (Variant.review + Variant.italianFoldClosed + Variant.foldOpen).distinct()

private fun Gallery.awaitHome(model: ReviewViewModel) = awaitModel(model, "home") {
    (it.state.value.screen == Screen.Home || it.state.value.screen is Screen.Category) &&
        (it.state.value.categories.isNotEmpty() || it.state.value.videoCategories.isNotEmpty() || it.state.value.audioCategories.isNotEmpty() || it.state.value.fileCategories.isNotEmpty())
}

private fun Gallery.clickTab(tab: Int) {
    described(str(tab))[0].performClick()
}

private fun Gallery.clickCategoryRow(name: Int) {
    val label = str(name)
    if (compose.onAllNodesWithTag("foldPanel").fetchSemanticsNodes().isNotEmpty()) {
        described(label)[0].performClick()
    } else {
        scrollTo(label)
        click(label)
    }
}

private fun Gallery.openCategory(model: ReviewViewModel, name: Int) {
    awaitHome(model)
    clickCategoryRow(name)
    awaitModel(model, "a page") { it.state.value.screen is Screen.Category && it.state.value.page.isNotEmpty() }
    awaitText(applyText(model))
}

/** The text of the button under the grid: how many images the page trashes and how many it keeps. */
private fun Gallery.applyText(model: ReviewViewModel): String {
    val state = model.state.value
    return str(R.string.apply, state.marked.size, state.page.sumOf { it.images.size } - state.marked.size)
}

private fun Gallery.goTo(model: ReviewViewModel, destination: Int, ready: (ReviewViewModel) -> Boolean) {
    awaitHome(model)
    click(str(destination))
    awaitModel(model, "the destination", ready)
}

/** The map opens from Settings, which it belongs to. */
private fun Gallery.openMap(model: ReviewViewModel, ready: (ReviewViewModel) -> Boolean) {
    goTo(model, R.string.nav_settings) { it.state.value.screen == Screen.Settings }
    scrollTo(str(R.string.storage_map))
    click(str(R.string.storage_map))
    awaitModel(model, "the map", ready)
}

private fun Gallery.openSpaceFreed(model: ReviewViewModel) {
    goTo(model, R.string.nav_settings) { it.state.value.screen == Screen.Settings }
    scrollTo(str(R.string.space_freed))
    click(str(R.string.space_freed))
    awaitModel(model, "the space freed") { it.state.value.screen == Screen.SpaceFreed }
}

/** A library of videos for Storage: from 1.8 GB down, one that cannot be read and one the gallery has hearted. Returns the one hearted and the unreadable one. */
private fun Gallery.videoLibrary(): Pair<MediaRef, MediaRef> {
    val clips = listOf(
        Triple("VID_20261019_201512.mp4", 1_820_000_000L, 612_000L),
        Triple("VID_20261011_182240.mp4", 1_460_000_000L, 484_000L),
        Triple("VID_20260926_153008.mp4", 1_110_000_000L, 356_000L),
        Triple("VID_20261024_090511.mp4", 960_000_000L, 301_000L),
        Triple("VID_20261003_214437.mp4", 640_000_000L, 205_000L),
        Triple("VID_20261014_121903.mp4", 410_000_000L, 131_000L),
        Triple("VID_20260921_170826.mp4", 255_000_000L, 82_000L),
        Triple("VID_20261030_193345.mp4", 120_000_000L, 38_000L),
        Triple("VID_20260915_111207.mp4", 64_000_000L, 21_000L),
        Triple("VID_20261001_080452.mp4", 38_000_000L, 12_000L),
    )
    val refs = clips.mapIndexed { index, (name, bytes, millis) ->
        val folder = if (index % 3 == 1) "WhatsApp/Media/WhatsApp Video" else CAMERA
        val ref = world.video(folder, name, bytes, taken(index))
        // The fifth cannot be read: it has no frame and no length.
        if (index != 4) world.show(ref.path, millis, GalleryPictures.scene(7_000 + index))
        ref
    }
    world.commit()
    runBlocking { app.index.setUnreadable(refs[4].path) }
    world.favorites += refs[1].path
    return refs[1] to refs[4]
}

/** Short camera clips and clips in a chat folder, flagged as the video detectors flag them, for the Videos tab's categories. */
private fun Gallery.clipsLibrary() {
    val clips = listOf(
        Triple("VID_20261030_193345.mp4", 41_000_000L, 4_200L),
        Triple("VID_20261029_101822.mp4", 27_000_000L, 3_100L),
        Triple("VID_20261027_164410.mp4", 66_000_000L, 7_800L),
        Triple("VID_20261024_090511.mp4", 18_000_000L, 2_400L),
        Triple("VID_20261022_201407.mp4", 93_000_000L, 9_600L),
        Triple("VID_20261019_121903.mp4", 52_000_000L, 5_900L),
        Triple("VID_20261016_183005.mp4", 31_000_000L, 3_700L),
        Triple("VID_20261012_075540.mp4", 74_000_000L, 8_300L),
        Triple("VID_20261008_142251.mp4", 22_000_000L, 2_800L),
    )
    val lengths = mutableMapOf<String, Long>()
    clips.forEachIndexed { index, (name, bytes, millis) ->
        val score = 0.4f + (index % 4) * 0.12f
        val signal = world.signal(Category.SHORT_CLIPS, score, "duration_ms" to millis.toString(), "duration_chance" to "0.400", "photo_chance" to if (index % 3 == 0) "0.500" else "0.000")
        val ref = world.video(CAMERA, name, bytes, taken(index), signal)
        world.show(ref.path, millis, GalleryPictures.scene(7_100 + index))
        lengths[ref.path] = millis
    }
    for (index in 0 until 3) {
        val ref = world.video("WhatsApp/Media/WhatsApp Video", "VID-2026101$index-WA000${index + 3}.mp4", 24_000_000L + index * 61_000_000L, taken(index + 3), world.signal(Category.FORWARDED, 1f, "messaging_folder" to "yes"))
        world.show(ref.path, 18_000L + index * 41_000L, GalleryPictures.scene(7_200 + index))
        lengths[ref.path] = 18_000L + index * 41_000L
    }
    // A camera original and WhatsApp's re-encoded copy in Sent: the same length, a tenth of the size.
    val original = world.video(CAMERA, "VID_20261021_171233.mp4", 310_000_000L, taken(2))
    val sent = world.video("WhatsApp/Media/WhatsApp Video/Sent", "VID-20261021-WA0011.mp4", 31_000_000L, taken(2), world.signal(Category.FORWARDED, 1f, "messaging_folder" to "yes"))
    world.group("sent-copy", Category.NEAR_DUPLICATE, original, listOf(sent to 1f))
    world.show(original.path, 28_400L, GalleryPictures.scene(7_300))
    world.show(sent.path, 28_400L, GalleryPictures.scene(7_300))
    lengths[original.path] = 28_400L
    lengths[sent.path] = 28_400L
    // Three takes of one moment, filmed one after the other: no best take, so every take scores 1.
    for (index in 0 until 3) {
        val take = world.video(CAMERA, "VID_20261018_1932${index}0.mp4", 140_000_000L + index * 45_000_000L, taken(5), world.signal(Category.TAKES, 1f, GROUP_KEY to "takes-1", ROLE_KEY to Role.TAKE.value))
        world.show(take.path, 21_000L + index * 6_000L, GalleryPictures.scene(7_400 + index))
        lengths[take.path] = 21_000L + index * 6_000L
    }
    world.commit()
    // The video steps have run: each video has its length, so tiles show it and none waits for a scan.
    runBlocking {
        for ((path, millis) in lengths) app.index.setVideoMetadata(path, VideoMetadata(1920, 1080, millis, 30.0, 8_000_000L, true, "video/avc", false))
    }
    app.videoScans.ran = true
}

/** Opens Storage on [tab] and waits for its files. */
private fun Gallery.openStorage(model: ReviewViewModel, tab: StorageTab) {
    shadowOf(app.getSystemService(StorageStatsManager::class.java)).setStorageDeviceFreeAndTotalBytes(StorageManager.UUID_DEFAULT, 107_000_000_000L, 256_000_000_000L)
    awaitHome(model)
    model.openStorage(tab)
    awaitModel(model, "Storage") { it.state.value.screen == Screen.Storage && it.storagePage.state.value.loaded }
}

/** [videoLibrary] with the lengths and formats the video steps find, so that most of its videos can get smaller. */
private fun Gallery.storageVideos(): Pair<MediaRef, MediaRef> {
    val (hearted, unreadable) = videoLibrary()
    runBlocking {
        val videos = app.index.storageItems().map { it.file }.filter { it.mediaType == MediaType.VIDEO && it.path != unreadable.path }
        videos.forEachIndexed { index, video ->
            val large = index % 4 != 3
            app.index.setVideoMetadata(video.path, VideoMetadata(if (large) 3840 else 1280, if (large) 2160 else 720, video.size / 3_000, 30.0, if (large) 40_000_000L else 3_000_000L, true, "video/hevc", false))
            app.index.setVideo(video.path, VideoInfo(VideoStatus.ELIGIBLE))
        }
    }
    return hearted to unreadable
}

/** Photos for Storage: large ones that can get smaller, one compressed already, one kept and one the gallery has hearted. */
private fun Gallery.storagePhotos() {
    val photos = (0 until 11).map { world.picture(CAMERA, cameraName(taken(it)), GalleryPictures.scene(1_400 + it), 24_000_000L - it * 1_900_000L, taken(it)) }
    world.commit()
    runBlocking {
        photos.forEachIndexed { index, photo ->
            val marker = if (index == 1) Marker(1, "balanced", null) else null
            app.index.setJpegBeforeScan(photo.path, JpegInfo(JpegStatus.ELIGIBLE, quality = 95, marker = marker), 8000, 6000)
        }
        app.index.setReviewState(photos[3].path, ReviewState.KEPT)
    }
    world.favorites += photos[2].path
}

/** Three photos of [storagePhotos] on the compare page, one of them compressed at Balanced already. */
private fun Gallery.comparePhotos() {
    storagePhotos()
    val model = app(compress = CompressSetup(indexed = true))
    openStorage(model, StorageTab.PHOTOS)
    repeat(3) { tap(cameraName(taken(it))) }
    click(str(R.string.storage_compress, 3))
    awaitText(str(R.string.compress_loss_title))
}

/** The frame each video has where its preview starts, which the comparison shows under the players. */
private fun Gallery.previewFrames() = runBlocking {
    app.index.compressibleVideos().orEmpty().forEachIndexed { index, video ->
        ShadowMediaMetadataRetriever.addFrame(video.path, previewWindow(video.durationMs, video.slowMotion) { it }.first.startMs * 1000, GalleryPictures.scene(1_500 + index, 640, 360))
    }
}

private fun Gallery.queue(vararg states: BatchState) {
    storagePhotos()
    val model = app(compress = CompressSetup(batches = GalleryBatches(*states)))
    openStorage(model, StorageTab.PHOTOS)
    model.openOverStorage(Screen.Compressions)
    awaitText(str(R.string.queue_title))
}

private fun Gallery.queue(videos: Boolean, state: BatchState) {
    storagePhotos()
    val batches = GalleryBatches(state, mediaType = if (videos) MediaType.VIDEO else MediaType.IMAGE)
    val model = app(compress = CompressSetup(batches = batches))
    openStorage(model, StorageTab.PHOTOS)
    model.openOverStorage(Screen.Compressions)
    awaitText(str(R.string.queue_title))
}

/** Files for Storage: documents, archives, installers, one of them of an app already on the phone. */
private fun Gallery.storageFiles() {
    world.file("Download", "backup-2025.zip", 1_480_000_000L, taken(0))
    world.file("Download", "ubuntu-24.04-desktop-arm64-with-a-rather-long-name.iso", 920_000_000L, taken(1))
    world.file("Download", "messaggi.apk", 86_000_000L, taken(2), world.signal(Category.INSTALLED_APK, 1f))
    world.file("Documents", "Tesi di laurea.pdf", 41_000_000L, taken(3))
    world.file("Download", "game-setup.apk", 33_000_000L, taken(4))
    world.file("Documents", "presentazione.pptx", 18_000_000L, taken(5))
    world.file("Download", "dati.csv", 6_400_000L, taken(6))
    world.commit()
}

private fun Gallery.tap(name: String) = compose.onNodeWithTag(name).performClick()

private fun Gallery.hold(name: String) = compose.onNodeWithTag(name).performTouchInput { longClick() }

/** Selects the two large videos of [videoLibrary] that the trash scenes move. */
private fun Gallery.selectTwoVideos() {
    tap("VID_20261019_201512.mp4")
    tap("VID_20260926_153008.mp4")
    awaitText(str(R.string.storage_trash, 2))
}

/** The video of [videoLibrary] at [name], at full size and playing. */
private fun Gallery.playAtFullSize(name: String) {
    hold(name)
    awaitTag("fullSize")
    await("the video plays") { described(str(R.string.video_pause)).fetchSemanticsNodes().isNotEmpty() }
}

/** Audio for Storage and the trash: voice notes, chat audio, music and a recording, and a `.wma` the player cannot play. */
private fun Gallery.audioLibrary(): List<MediaRef> {
    val files = listOf(
        Triple("Music", "Live at the Roundhouse.wav", 412_000_000L),
        Triple("Music", "Old mixtape.wma", 96_000_000L),
        Triple("Recordings", "Lecture 2026-10-14.m4a", 61_000_000L),
        Triple("Music", "Summer road trip.mp3", 9_400_000L),
        Triple("WhatsApp/Media/WhatsApp Audio", "AUD-20261011-WA0007.m4a", 4_100_000L),
        Triple("WhatsApp/Media/WhatsApp Voice Notes/202642", "PTT-20261019-WA0003.opus", 1_200_000L),
        Triple("WhatsApp/Media/WhatsApp Voice Notes/202641", "PTT-20261009-WA0012.opus", 640_000L),
    )
    val refs = files.mapIndexed { index, (folder, name, bytes) -> world.audio(folder, name, bytes, taken(index)) }
    world.commit()
    return refs
}

/** [audioLibrary] with the lengths the audio steps find. */
private fun Gallery.storageAudio() {
    val seconds = listOf(2_480L, 5_712L, 3_852L, 246L, 95L, 872L, 590L)
    val refs = audioLibrary()
    runBlocking { refs.zip(seconds).forEach { (ref, length) -> app.index.setDuration(ref.path, length * 1_000) } }
}

/** The trash with the audio of [audioLibrary] in it, open on its day. */
private fun Gallery.openTrashedAudio() {
    val audio = audioLibrary()
    world.trashed(audio) { 0L }
    val model = app(world.model())
    openTrash(model)
    awaitModel(model, "the items") { it.state.value.trashed.isNotEmpty() }
    openFirstTrashDay(model)
    awaitText("Live at the Roundhouse.wav")
}

private fun Gallery.openFirstTrashDay(model: ReviewViewModel) {
    val day = model.state.value.trashed.first().trashedAt.atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    model.openTrashDay(day)
    awaitModel(model, "the day") { it.state.value.trashDay == day }
}

private fun Gallery.openTrash(model: ReviewViewModel) {
    awaitHome(model)
    // Until #724 the open Fold reaches the trash from a row of Clean's panel, which a folded panel hides.
    if (compose.onAllNodesWithContentDescription(str(R.string.trash)).fetchSemanticsNodes().isEmpty()) model.openTrash() else clickDescription(str(R.string.trash))
    awaitModel(model, "the trash") { it.state.value.screen is Screen.Trash }
}

/** Short recordings and voice notes, one of them a `.wma` the player cannot play. */
private fun Gallery.shortAudio(): List<MediaRef> {
    val files = listOf(
        "WhatsApp/Media/WhatsApp Voice Notes/202644" to "PTT-20261104-WA0011.opus",
        "Recordings" to "Registrazione 12.m4a",
        "Music" to "Prova microfono.wma",
        "WhatsApp/Media/WhatsApp Audio" to "AUD-20261020-WA0002.m4a",
        "WhatsApp/Media/WhatsApp Voice Notes/202642" to "PTT-20261019-WA0003.opus",
        "Recordings" to "Registrazione 9.m4a",
    )
    val refs = files.mapIndexed { index, (folder, name) ->
        world.audio(folder, name, 900_000L - index * 60_000L, taken(index), world.signal(Category.SHORT_AUDIO, 0.99f - index * 0.01f))
    }
    world.commit()
    runBlocking { refs.forEachIndexed { index, ref -> app.index.setDuration(ref.path, 1_000L + index % 4 * 1_000L) } }
    return refs
}

/** Installers of apps the phone has: one of the version installed, one of an older one. */
private fun Gallery.installers() {
    val versions = listOf("chat-4.2.apk" to ("5" to "5"), "maps.apk" to ("3" to "9"), "weather-widget.apk" to ("7" to "7"))
    versions.forEachIndexed { index, (name, installed) ->
        val signal = world.signal(Category.INSTALLED_APK, 1f, InstalledApkDetector.VERSION_KEY to installed.first, InstalledApkDetector.INSTALLED_VERSION_KEY to installed.second)
        world.file(DOWNLOAD, name, 84_000_000L - index * 21_000_000L, taken(index), signal)
    }
    world.commit()
}

/** Two groups of identical files, as a document saved twice leaves them. */
private fun Gallery.fileCopies() {
    val groups = listOf(
        "Dispensa fisica.pdf" to listOf("Documents", DOWNLOAD, "WhatsApp/Media/WhatsApp Documents"),
        "Foto viaggio.zip" to listOf("Documents", DOWNLOAD),
    )
    groups.forEachIndexed { group, (name, folders) ->
        val bytes = 12_000_000L - group * 4_000_000L
        val refs = folders.map { world.file(it, name, bytes, taken(group)) }
        world.group("file-copies-$group", Category.EXACT_DUPLICATE, refs.first(), refs.drop(1).map { it to 1f })
    }
    world.commit()
}

/** Two groups of copies of a video, one of three, as a chat leaves them. */
private fun Gallery.videoCopies() {
    val lengths = mutableMapOf<String, Long>()
    listOf(3, 2).forEachIndexed { group, size ->
        val refs = (0 until size).map { copy ->
            val folder = if (copy == 0) CAMERA else "WhatsApp/Media/WhatsApp Video"
            val ref = world.video(folder, "VID_2026101${group}_17123$copy.mp4", 210_000_000L - group * 40_000_000L - copy * 55_000_000L, taken(group))
            world.show(ref.path, 48_000L + group * 22_000L, GalleryPictures.scene(7_500 + group))
            lengths[ref.path] = 48_000L + group * 22_000L
            ref
        }
        world.group("video-copies-$group", Category.NEAR_DUPLICATE, refs.first(), refs.drop(1).map { it to 0.95f - group * 0.01f })
    }
    world.commit()
    runBlocking {
        for ((path, millis) in lengths) app.index.setVideoMetadata(path, VideoMetadata(1920, 1080, millis, 30.0, 8_000_000L, true, "video/avc", false))
    }
    app.videoScans.ran = true
}

/** Opens a category of the Audio or Files tab, [tab]. */
private fun Gallery.openFileCategory(model: ReviewViewModel, tab: Int, name: Int) {
    awaitHome(model)
    clickTab(tab)
    awaitModel(model, "the categories") { model.state.value.run { fileCategories + audioCategories }.any { it.count > 0 } }
    clickCategoryRow(name)
    awaitModel(model, "a page") { it.state.value.screen is Screen.Category && it.state.value.page.isNotEmpty() }
    awaitText(applyText(model))
}

/** Keeps [file], a row of the page. */
private fun Gallery.keep(file: MediaRef) {
    described(File(file.path).nameWithoutExtension + ",")[0].performClick()
}

/** Keeps the tiles at [positions] of the marked ones, from the first, one after the other. */
private fun Gallery.keep(vararg positions: Int) {
    for (position in positions) described(str(R.string.selected_for_trash))[position].performClick()
}

/** Taps the button under the grid with a favourite marked, which asks first. */
private fun Gallery.applyWithFavorite(model: ReviewViewModel) {
    val trash = model.state.value.marked.size
    click(applyText(model))
    awaitText(plural(R.plurals.summary_title, trash, trash))
}

/** Taps the button under the grid, which applies the page at once (D6). */
private fun Gallery.confirmApply(model: ReviewViewModel) {
    click(applyText(model))
    awaitText(str(R.string.undo))
}

/** A short category of blurry photos and another of screenshots, so one confirmation ends a category. */
private fun Gallery.endLibrary() {
    repeat(23) { world.picture(CAMERA, cameraName(taken(it)), GalleryPictures.blurred(GalleryPictures.scene(1_000 + it)), 4_200_000L - it * 60_000L, taken(it), world.signal(Category.BLURRY, 0.99f - it * 0.01f)) }
    repeat(6) { world.picture(SCREENSHOTS, "Screenshot_2026102$it-101500.png", GalleryPictures.screenshot(3_000 + it), 1_900_000L, taken(it), world.signal(Category.SCREENSHOT, 0.9f - it * 0.01f)) }
    world.commit()
}

/** Confirms the page, which was the last one, and waits for the Undo snackbar to leave the end page. */
private fun Gallery.finishCategory(model: ReviewViewModel) {
    click(applyText(model))
    awaitModel(model, "the end of the category") { it.state.value.end != null }
    compose.mainClock.advanceTimeBy(15_000)
}

/** A camera roll for the Compress page: from a 200 MP shot to ordinary phone photos, and three that were compressed before. */
private fun Gallery.cameraRoll(): CompressSetup {
    val eligible = JpegInfo(JpegStatus.ELIGIBLE, quality = 92)
    fun marked(level: String) = JpegInfo(JpegStatus.ELIGIBLE, quality = 85, marker = Marker(1, level, "2026-10-21T20:04:00Z"))
    val photos = listOf(
        world.compressible("IMG_20261019_181144.jpg", 11, 24.1, 16320, 12240, JpegInfo(JpegStatus.ELIGIBLE, quality = 94, losses = GalleryWorld.reEdited)),
        world.compressible("IMG_20261011_120533.jpg", 12, 15.2, 8160, 6120, JpegInfo(JpegStatus.ELIGIBLE, quality = 93)),
        world.compressible("IMG_20260927_093208.jpg", 13, 14.7, 8160, 6120, JpegInfo(JpegStatus.ELIGIBLE, quality = 93, losses = Losses(xmp = true))),
        world.compressible("IMG_20261024_201457.jpg", 14, 9.8, 4624, 3472, eligible),
        world.compressible("IMG_20261003_150911.jpg", 15, 7.1, 4000, 3000, eligible),
        world.compressible("IMG_20261008_112340.jpg", 16, 6.8, 4000, 3000, eligible),
        world.compressible("IMG_20260921_174502.jpg", 17, 6.2, 4000, 3000, eligible),
        world.compressible("IMG_20261014_183422.jpg", 18, 5.9, 4000, 3000, eligible),
        world.compressible("IMG_20261030_082219.jpg", 19, 5.4, 4000, 3000, eligible),
        world.compressible("IMG_20260915_134008.jpg", 20, 4.8, 4000, 3000, eligible),
        world.compressible("IMG_20261001_192756.jpg", 21, 4.4, 4000, 3000, eligible),
        world.compressible("IMG_20260929_101133.jpg", 22, 4.1, 4000, 3000, eligible),
        world.compressible("IMG_20260918_163845.jpg", 23, 3.9, 4000, 3000, eligible),
        world.compressible("IMG_20261021_194201.jpg", 24, 3.1, 4000, 3000, marked("balanced")),
        world.compressible("IMG_20261021_194230.jpg", 25, 2.8, 4000, 3000, marked("high")),
        world.compressible("IMG_20261021_194302.jpg", 26, 1.4, 3000, 2250, marked("smallest")),
    )
    return CompressSetup(photos, favorites = setOf(photos[1].path, photos[7].path))
}

/** Videos for the Compress page: 4K HLG ones at 60 and 30 fps, a slow motion clip, an HDR10 one, a small one that is not listed and a 1080p one that only just is. */
private fun Gallery.videoRoll(): CompressSetup {
    val videos = listOf(
        world.compressibleVideo("20261019_181144.mp4", 31, 912.0, 114_000),
        world.compressibleVideo("20261011_120533.mp4", 32, 502.0, 33_000),
        world.compressibleVideo("20261024_201457.mp4", 33, 301.0, 80_000, frameRate = 30.0),
        world.compressibleVideo("20261003_150911.mp4", 34, 244.0, 42_700, frameRate = 30.0, transfer = HdrTransfer.SDR, slowMotion = SlowMotion(268, 18_900, 3)),
        world.compressibleVideo("20261008_112340.mp4", 35, 180.0, 21_000, transfer = HdrTransfer.PQ),
        world.compressibleVideo("20260921_174502.mp4", 36, 64.0, 60_000, 1920, 1080, 30.0, HdrTransfer.SDR),
        world.compressibleVideo("20261014_183422.mp4", 37, 44.0, 25_000, 1920, 1080, 30.0, HdrTransfer.SDR),
    )
    return CompressSetup(cameraRoll().photos, videos, favorites = setOf(videos[1].path))
}

private fun Gallery.openVideoTab(model: ReviewViewModel, setup: CompressSetup) {
    goTo(model, R.string.nav_compress) { it.state.value.screen == Screen.Compress }
    click(str(R.string.tab_videos))
    val shown = setup.videos.orEmpty().count { it.listed(ResolutionCap.P1080, FrameRateCap.FPS_60) }
    if (setup.videos != null) awaitText(plural(R.plurals.compress_videos_heading, shown, shown))
}

/** Selects the first [count] videos. The button of the first selection covers the last tiles, so each one is scrolled to first. */
private fun Gallery.selectVideos(setup: CompressSetup, count: Int) {
    for (video in setup.videos!!.take(count)) {
        val name = File(video.path).name
        scrollTo(hasContentDescription(name, substring = true))
        described(name)[0].performScrollTo().performClick()
    }
}

private fun Gallery.openCompress(model: ReviewViewModel, setup: CompressSetup) {
    goTo(model, R.string.nav_compress) { it.state.value.screen == Screen.Compress }
    if (setup.photos.isEmpty()) return
    awaitText(plural(R.plurals.compress_photos_heading, setup.photos.count { it.info.marker == null }, setup.photos.count { it.info.marker == null }))
    val first = setup.photos.firstOrNull { it.info.marker == null } ?: return
    await("the photos") { described(File(first.path).name).fetchSemanticsNodes().isNotEmpty() }
}

private fun Gallery.select(setup: CompressSetup, vararg positions: Int) {
    for (position in positions) described(File(setup.photos[position].path).name)[0].performClick()
}

private fun Gallery.summary(setup: CompressSetup, model: ReviewViewModel) {
    openCompress(model, setup)
    select(setup, 0, 1, 3)
    click(plural(R.plurals.compress_continue, 3, 3))
    awaitText(plural(R.plurals.compress_summary_title, 3, 3))
}

private fun Gallery.scanRunning(step: String, done: Int, total: Int, leftMs: Long? = null) {
    RunningScanWorker.progress = ScanProgress(step, done, total, leftMs)
    Indexing.scanNow(app)
    val stopPrefix = str(R.string.scan_btn_stop_spoken, 1, 5).substringBefore(",")
    await("scan running") { described(stopPrefix).fetchSemanticsNodes().isNotEmpty() }
}

/** 03:12 this morning, when the nightly scan ends. */
private fun Gallery.lastNight(): Long {
    val zdt = world.clock.now.atZone(java.time.ZoneId.systemDefault())
    return java.util.Calendar.getInstance().apply {
        set(zdt.year, zdt.monthValue - 1, zdt.dayOfMonth, 3, 12, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis
}

private fun Gallery.settings(model: ReviewViewModel) {
    world.library(others = true)
    world.commit()
    runBlocking {
        app.index.excludeFolder("/sdcard/Pictures/Memes")
        app.index.excludeFolder("/sdcard/WhatsApp/Media/WhatsApp Video")
    }
    app.lastScan.record(
        Stats(images = 2_350, newOrChanged = 18, unreadable = 2, unreadablePaths = listOf("/sdcard/Download/broken.jpg", "/sdcard/Pictures/old.heic"))
            .also { it.failures += Failure("/sdcard/DCIM/Camera/IMG_20261014_183422.jpg", "blur", "OutOfMemoryError: bitmap too large") },
        finishedAt = world.clock.now.toEpochMilli() - 5 * 3_600_000L,
        durationMs = 412_000,
    )
    goTo(model, R.string.nav_settings) { it.state.value.screen == Screen.Settings && it.state.value.coverage != null && it.state.value.storage != null }
}

val scenes: List<Scene> = listOf(
    // Clean
    Scene("clean-results", "Clean, the home with a finished scan", "See how many images each category lists and how much they can free, and when the last scan ran. Open a category, scan again, open the trash from the top bar, or use the bar to go to Compress or Settings.", Variant.review) {
        world.library()
        world.commit()
        app.lastScan.record(Stats(images = 2_350), finishedAt = lastNight(), durationMs = 412_000)
        val model = app()
        awaitHome(model)
        await("clean ready") {
            compose.onAllNodesWithTag("cleanStart").fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithTag("foldPanel").fetchSemanticsNodes().isNotEmpty()
        }
    },
    Scene("clean-first-run", "Clean, first run with nothing scanned", "Start the first scan with Scan now. The categories are empty until it ends.", Variant.base) {
        world.commit(scanned = false)
        val model = app()
        awaitModel(model, "an empty index") { it.state.value.indexEmpty }
        awaitText(str(R.string.scan_empty))
    },
    Scene("clean-scanning", "Clean, a scan running in its detector phase", "Watch the phase, the count and the time left. Stop the scan, open a category that already has candidates, or leave the app while the scan goes on.", Variant.review) {
        world.library()
        world.commit()
        val model = app()
        awaitHome(model)
        scanRunning("detectors", 4_320, 10_220, 11 * 60_000L)
    },
    Scene("clean-scanning-first", "Clean, the first scan still finding files", "Watch the count of images found so far. Nothing can be reviewed yet.", Variant.base) {
        world.commit(scanned = false)
        val model = app()
        awaitModel(model, "an empty index") { it.state.value.indexEmpty }
        scanRunning("scan", 1_230, 0)
    },
    Scene("clean-scan-sheet", "Clean, the scan sheet open", "Start or schedule a photo or video scan, or toggle the daily scan.", Variant.full + Variant.foldOpen) {
        world.library()
        world.commit()
        app.lastScan.record(Stats(images = 2_350), finishedAt = lastNight(), durationMs = 412_000)
        val model = app()
        awaitHome(model)
        if (compose.onAllNodesWithTag("cleanScanHeader").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithTag("cleanScanHeader").performClick()
        } else {
            described(str(R.string.scan_date_spoken, "").substringBefore(":"))[0].performClick()
        }
        await("scan sheet") { compose.onAllNodesWithTag("scanSheet").fetchSemanticsNodes().isNotEmpty() }
    },
    Scene("clean-scan-sheet-running", "Clean, the scan sheet while a scan runs", "Read the stage, the count and the time left, or stop the scan.", Variant.base + Variant.foldOpen) {
        world.library()
        world.commit()
        val model = app()
        awaitHome(model)
        scanRunning("detectors", 4_320, 10_220, 11 * 60_000L)
        if (compose.onAllNodesWithTag("cleanScanHeader").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithTag("cleanScanHeader").performClick()
        } else {
            described(str(R.string.scan_open_sheet_action))[0].performClick()
        }
        await("scan sheet") { compose.onAllNodesWithTag("scanSheet").fetchSemanticsNodes().isNotEmpty() }
        awaitText(str(R.string.scan_sheet_running_title))
    },
    Scene("clean-after-cleanup", "Clean, after trashing a category", "On phone, Continue and the trash summary row appear. On the open Fold, the finished category stays in the panel with a check.", Variant.full + Variant.foldOpen) {
        repeat(4) { world.picture(CAMERA, "IMG_2026101${it}_120000.jpg", GalleryPictures.scene(400 + it), 4_200_000L, taken(it), world.signal(Category.BLURRY, 0.9f - it * 0.02f)) }
        repeat(4) { world.picture(SCREENSHOTS, "Screenshot_2026101${it}_120000.png", GalleryPictures.screenshot(500 + it), 2_100_000L, taken(it), world.signal(Category.SCREENSHOT, 0.9f - it * 0.02f)) }
        world.commit()
        app.lastScan.record(Stats(images = 2_350), finishedAt = lastNight(), durationMs = 412_000)
        val model = app()
        openCategory(model, R.string.category_blurry)
        click(applyText(model))
        awaitModel(model, "end of blurry") { it.state.value.end != null }
        if (compose.onAllNodesWithTag("foldPanel").fetchSemanticsNodes().isNotEmpty()) {
            described(str(R.string.category_screenshot))[0].performClick()
            awaitModel(model, "screenshot open") { it.state.value.screen == Screen.Category(Category.SCREENSHOT) }
        } else {
            model.back()
            awaitModel(model, "back to clean") { it.state.value.screen == Screen.Home }
            awaitText(str(R.string.clean_continue))
        }
    },
    Scene("clean-fold-folded", "Clean on open Fold with the panel folded", "See the folded 72 dp strip with the type cell and thumbnails beside the review grid.", Variant.foldOpen) {
        app.panel.folded = true
        world.library()
        world.commit()
        val model = app()
        awaitHome(model)
        await("folded type cell") { compose.onAllNodesWithTag("foldTypeCell").fetchSemanticsNodes().isNotEmpty() }
    },
    Scene("clean-fold-folded-scanning", "Clean on open Fold with the panel folded during a scan", "The scan button becomes a stop button inside a filling ring with minutes left.", Variant.foldOpen) {
        app.panel.folded = true
        world.library()
        world.commit()
        val model = app()
        awaitHome(model)
        scanRunning("detectors", 4_320, 10_220, 11 * 60_000L)
    },
    Scene("clean-fold-type-menu", "Clean on open Fold with the folded type menu open", "Switch type or open the scan sheet while the panel is folded.", Variant.foldOpen) {
        app.panel.folded = true
        world.library()
        world.commit()
        app.lastScan.record(Stats(images = 2_350), finishedAt = lastNight(), durationMs = 412_000)
        val model = app()
        awaitHome(model)
        compose.onNodeWithTag("foldTypeCell").performClick()
        awaitText(str(R.string.clean_fold_menu_scan))
    },
    Scene("clean-videos-unscanned", "Clean, Videos tab before the first video scan", "Start Scan videos or schedule it for tonight.", Variant.full + Variant.foldOpen) {
        world.library()
        world.commit()
        val model = app()
        awaitHome(model)
        clickTab(R.string.tab_videos)
        awaitText(str(R.string.clean_videos_unscanned_title))
    },
    Scene("clean-all-done", "Clean, nothing left to clean among the photos", "Read that the photos are done and see in the tabs what is left among the audio and the files.", Variant.full + Variant.foldOpen) {
        repeat(3) { world.picture(CAMERA, "IMG_2026101${it}_120000.jpg", GalleryPictures.scene(700 + it), 4_200_000L, taken(it)) }
        shortAudio()
        installers()
        app.lastScan.record(Stats(images = 2_350), finishedAt = lastNight(), durationMs = 412_000)
        val model = app()
        awaitHome(model)
        awaitText(str(R.string.clean_all_done_photos))
    },
    Scene("clean-audio", "Clean, Audio tab with its categories", "See audio categories sorted heaviest first.", Variant.base) {
        shortAudio()
        val model = app()
        awaitHome(model)
        clickTab(R.string.tab_audio)
        awaitText(str(R.string.category_short_audio))
    },
    Scene("clean-files", "Clean, Files tab with its categories", "See file categories sorted heaviest first.", Variant.base) {
        installers()
        fileCopies()
        val model = app()
        awaitHome(model)
        clickTab(R.string.tab_files)
        awaitText(str(R.string.category_installed_apk))
    },
    // Review
    Scene("review-near-duplicates", "Review of Similar copies, groups with their best copy", "Compare each best copy with its copies, tap a photo to flip its mark, hold one to see it full size, trash the marked ones or skip the page.", Variant.review) {
        world.library(pictures = setOf(Category.NEAR_DUPLICATE))
        world.commit()
        val model = app()
        openCategory(model, R.string.category_near_duplicate)
        keep(1)
    },
    Scene("review-blurry", "Review of Blurry photos, three kept", "Tap a photo to keep it or mark it for the trash, hold one to see it full size, trash the marked ones or skip the page.", Variant.review) {
        world.library(pictures = setOf(Category.BLURRY))
        world.commit()
        val model = app()
        openCategory(model, R.string.category_blurry)
        keep(2, 5, 8)
    },
    Scene("review-short-audio", "Review of Short audio, the second file playing", "Play a file from its row, tap a row to keep it or mark it for the trash, open it full size with the expand mark, then trash the marked ones or skip the page.", Variant.review) {
        val audio = shortAudio()
        val model = app()
        openFileCategory(model, R.string.tab_audio, R.string.category_short_audio)
        keep(audio[3])
        compose.onNodeWithTag("play ${File(audio[1].path).name}", useUnmergedTree = true).performClick()
        await("the mini-player") { described(str(R.string.audio_stop)).fetchSemanticsNodes().isNotEmpty() }
    },
    Scene("review-installed-apks", "Review of Installed APKs", "Tap an installer to keep it or mark it for the trash, open it full size with the expand mark, then trash the marked ones or skip the page.", Variant.full) {
        installers()
        val model = app()
        openFileCategory(model, R.string.tab_files, R.string.category_installed_apk)
    },
    Scene("review-identical-files", "Review of identical files, two groups", "Tap a row to keep it or mark it for the trash, keep a whole group with Keep all, open a file full size with the expand mark, then trash the marked ones or skip the page.", Variant.full) {
        fileCopies()
        val model = app()
        openFileCategory(model, R.string.tab_files, R.string.category_exact_duplicate)
    },
    Scene("review-second-page", "Review of Blurry photos, the second page, with no hint", "Review it as the first. The i beside the sort menu reads the hint again.", Variant.base) {
        world.library(pictures = setOf(Category.BLURRY))
        world.commit()
        val model = app()
        openCategory(model, R.string.category_blurry)
        click(str(R.string.skip))
        awaitModel(model, "the next page") { it.state.value.pageNumber == 2 && !it.state.value.loading }
        compose.mainClock.advanceTimeBy(1_000)
    },
    Scene("review-info", "Review, the hint read again from the i", "Read why the photos are here and what the marks mean, then close.", Variant.base) {
        world.library(pictures = setOf(Category.BLURRY))
        world.commit()
        val model = app()
        openCategory(model, R.string.category_blurry)
        clickDescription(str(R.string.review_info))
        awaitText(str(R.string.close))
    },
    Scene("review-video-copies", "Review of Similar copies of videos", "Compare each best copy with its copies by length and size, keep a whole group, or trash the marked ones.", Variant.full) {
        videoCopies()
        val model = app()
        awaitHome(model)
        clickTab(R.string.tab_videos)
        clickCategoryRow(R.string.category_near_duplicate)
        awaitModel(model, "a page") { it.state.value.screen is Screen.Category && it.state.value.page.isNotEmpty() }
        awaitText(applyText(model))
    },
    Scene("review-screenshots", "Review of Screenshots", "Tap a screenshot to keep it or mark it for the trash, hold one to see it full size, trash the marked ones or skip the page.", Variant.base) {
        world.library(pictures = setOf(Category.SCREENSHOT))
        world.commit()
        val model = app()
        openCategory(model, R.string.category_screenshot)
    },
    Scene("review-exposure", "Review of Too dark or too bright photos, photos already dark that are dimmed or kept", "Tell the dimmed photos from the kept ones by the bin and the check, and flip a mark.", Variant.full) {
        world.library(pictures = setOf(Category.BAD_EXPOSURE))
        world.commit()
        val model = app()
        openCategory(model, R.string.category_bad_exposure)
        keep(0, 2)
    },
    Scene("review-order-menu", "Review with the date order menu open", "Choose how the page is ordered: off, by day, by week, by month or largest first.", Variant.base) {
        world.library(pictures = setOf(Category.BLURRY))
        world.commit()
        val model = app()
        openCategory(model, R.string.category_blurry)
        compose.onNodeWithContentDescription(str(R.string.review_order)).performClick()
        awaitText(str(R.string.review_order_week))
    },
    Scene("review-by-day", "Review of Blurry photos grouped by day", "Read the photos under their dates, newest first, and review them as usual.", Variant.base) {
        world.library(pictures = setOf(Category.BLURRY))
        world.commit()
        val model = app()
        openCategory(model, R.string.category_blurry)
        compose.onNodeWithContentDescription(str(R.string.review_order)).performClick()
        click(str(R.string.review_order_day))
        awaitModel(model, "the day order") { it.state.value.reviewOrder == ReviewOrder.DAY && it.state.value.page.isNotEmpty() }
    },
    Scene("review-full-size", "Review, a photo at full size with why it is a candidate", "Swipe to the next photo, pinch to zoom, tick or untick the checkbox that marks it for the trash, find the heart, which is off while the photo is marked, read its folder, never suggest the folder again, or close the view.", Variant.base) {
        world.library(pictures = setOf(Category.BLURRY))
        world.commit()
        val model = app()
        openCategory(model, R.string.category_blurry)
        val itemPath = model.state.value.page.flatMap { it.images }[1].image.path
        val targetFile = File(itemPath)
        val large = GalleryPictures.blurred(GalleryPictures.scene(1_001, width = 1080, height = 810))
        GalleryPictures.write(targetFile, large, targetFile.length())
        described(str(R.string.selected_for_trash))[1].performTouchInput { longClick() }
        awaitTag("fullSize")
    },
    Scene("review-full-size-favorite", "Review, a favourite at full size with its heart on", "Tap the heart to take the photo out of the gallery favourites, or swipe to a photo that is not one and heart it. The system asks first.", Variant.base) {
        world.library(pictures = setOf(Category.BAD_EXPOSURE))
        world.commit()
        val model = app()
        openCategory(model, R.string.category_bad_exposure)
        scrollToEnd()
        described(str(R.string.favorite))[0].performTouchInput { longClick() }
        awaitTag("fullSize")
        await(str(R.string.favorite_remove)) { described(str(R.string.favorite_remove)).fetchSemanticsNodes().isNotEmpty() }
    },
    Scene("review-favorites", "Review of Too dark or too bright photos, favourites kept at the end", "Find the gallery favourites, which start kept with a heart, and decide whether to trash them anyway.", Variant.base) {
        world.library(pictures = setOf(Category.BAD_EXPOSURE))
        world.commit()
        val model = app()
        openCategory(model, R.string.category_bad_exposure)
        scrollToEnd()
    },
    Scene("review-summary-favorite", "Review, the confirmation when a favourite is marked", "Read the warning that a favourite goes to the trash, then confirm with the stronger button or cancel.", Variant.base) {
        world.library(pictures = setOf(Category.BAD_EXPOSURE))
        world.commit()
        val model = app()
        openCategory(model, R.string.category_bad_exposure)
        scrollToEnd()
        described(str(R.string.favorite))[0].performClick()
        applyWithFavorite(model)
    },
    Scene("review-snackbar-undo", "Review, the next page with the Undo snackbar right after tapping the trash button", "Read how many images went to the trash and how much space they take, undo the last page from the snackbar, or go on with the next page.", Variant.base) {
        world.library(pictures = setOf(Category.BLURRY))
        world.commit()
        val model = app()
        openCategory(model, R.string.category_blurry)
        confirmApply(model)
    },
    Scene("review-end-category", "The end of a category, after its last page", "Read how much went to the trash and until when it stays there, put all of it back with one tap, or go on to the next category.", Variant.review) {
        endLibrary()
        val model = app()
        openCategory(model, R.string.category_blurry)
        keep(0, 1)
        finishCategory(model)
    },
    Scene("review-end-type", "The end of the photos, after the last category", "Read what each category sent to the trash, put the last one back, go back to Clean or on to the files.", Variant.review) {
        endLibrary()
        installers()
        val model = app()
        openCategory(model, R.string.category_blurry)
        finishCategory(model)
        val next = str(R.string.end_go, str(R.string.category_screenshot))
        awaitText(next)
        // Below the fold of a low window.
        compose.onNodeWithText(next).performScrollTo().performClick()
        awaitModel(model, "the next category") { it.state.value.end == null && it.state.value.page.isNotEmpty() }
        compose.mainClock.advanceTimeBy(1_000)
        finishCategory(model)
    },
    Scene("review-snackbar-free-now", "Review, the snackbar after a page that trashed more than 1 GB", "Read how much went to the trash, free that space now or undo the page. The photos here are made larger than real ones. A page of videos reaches 1 GB much sooner, as storage-videos-snackbar-free-now shows.", Variant.base) {
        bigPage(world)
        val model = app()
        openCategory(model, R.string.category_blurry)
        confirmApply(model)
        awaitText(freeNowLabel(model))
    },
    Scene("review-free-now-confirm", "Review, the confirmation before freeing the space of the last page", "Read how many files go for good, that only the ones just trashed go and that they cannot be restored, then delete them or cancel.", Variant.base) {
        bigPage(world)
        val model = app()
        openCategory(model, R.string.category_blurry)
        confirmApply(model)
        click(freeNowLabel(model))
        val count = model.state.value.lastDecision!!.trashed.size
        awaitText(plural(R.plurals.delete_files_title, count, count))
    },
    Scene("review-favorite-appeared", "Review, the page back after a photo on it became a favourite", "Read why nothing went to the trash, find the new heart, then trash the page again or keep the favourite.", Variant.base) {
        world.library(pictures = setOf(Category.BLURRY))
        world.commit()
        val model = app()
        openCategory(model, R.string.category_blurry)
        world.favorites += model.state.value.marked.first() // hearted in the gallery while the page was open
        click(applyText(model))
        awaitText(str(R.string.favorite_appeared_snackbar))
    },
    Scene("review-excluded-snackbar", "Review, after excluding a photo's folder", "Undo the exclusion from the snackbar. The photos of that folder left the page.", Variant.base) {
        world.library(pictures = setOf(Category.BLURRY))
        world.commit()
        val model = app()
        openCategory(model, R.string.category_blurry)
        described(str(R.string.selected_for_trash))[0].performTouchInput { longClick() }
        awaitTag("fullSize")
        click(str(R.string.exclude_folder))
        awaitText(str(R.string.undo))
    },
    // Videos
    Scene("videos-tab", "Clean, the Videos tab", "See how many videos Scan videos has not analysed yet, how many wait for a review and how much space they can free. Start Scan videos, or open the largest videos. The Photos tab is one tap away, and the tab used last opens first.", Variant.wide) {
        world.library()
        videoLibrary()
        app.videoScans.ran = true
        val model = app()
        awaitHome(model)
        clickTab(R.string.tab_videos)
        await("videos tab") {
            compose.onAllNodesWithText(str(R.string.videos_largest)).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithTag("foldPanel").fetchSemanticsNodes().isNotEmpty()
        }
    },
    Scene("videos-tab-categories", "Clean, the Videos tab with its categories", "See the video categories next to Largest videos, each with how many videos it lists and how much space they take. Open one, or start Scan videos.", Variant.full + Variant.foldOpen) {
        clipsLibrary()
        val model = app()
        awaitHome(model)
        clickTab(R.string.tab_videos)
        await("video categories") {
            compose.onAllNodesWithText(str(R.string.category_short_clips)).fetchSemanticsNodes().isNotEmpty() ||
                described(str(R.string.category_short_clips)).fetchSemanticsNodes().isNotEmpty()
        }
    },
    Scene("review-short-clips", "Review of Short clips, a page of tiles with a frame, the length and the size", "Tap a clip to keep it or mark it for the trash, hold one to see it full size, trash the marked ones or skip the page.", Variant.base) {
        clipsLibrary()
        val model = app()
        awaitHome(model)
        clickTab(R.string.tab_videos)
        clickCategoryRow(R.string.category_short_clips)
        awaitModel(model, "a page") { it.state.value.screen is Screen.Category && it.state.value.page.isNotEmpty() }
        awaitText(applyText(model))
    },
    Scene("videos-tab-before-scan", "Clean, the Videos tab before the first video scan", "Start Scan videos or schedule it for tonight.", Variant.base) {
        world.library()
        world.commit()
        val model = app()
        awaitHome(model)
        clickTab(R.string.tab_videos)
        awaitText(str(R.string.clean_videos_unscanned_title))
    },
    Scene("videos-tab-no-videos", "Clean, the Videos tab once a scan found no video", "Read that the phone has no video. Scan videos looks again.", Variant.base) {
        world.library()
        world.commit()
        app.lastScan.record(Stats(images = 2_350), finishedAt = lastNight())
        val model = app()
        awaitHome(model)
        clickTab(R.string.tab_videos)
        awaitText(str(R.string.videos_none_found))
    },
    Scene("videos-tab-scanning", "Clean, a photo scan running, seen from the Videos tab", "Watch the photo scan's phase and count from either tab and stop it. Scan videos comes back when it ends.", Variant.base) {
        world.library()
        videoLibrary()
        val model = app()
        awaitHome(model)
        clickTab(R.string.tab_videos)
        scanRunning("detectors", 4_320, 10_220, 11 * 60_000L)
    },
    Scene("videos-tab-video-scan", "Clean, Scan videos reading the videos", "Watch the video scan's own phases, its count and the time left, and stop it. What it finished stays.", Variant.wide) {
        world.library()
        videoLibrary()
        val model = app()
        awaitHome(model)
        clickTab(R.string.tab_videos)
        RunningScanWorker.progress = ScanProgress(VIDEO_METADATA_STEP, 312, 1_419, 9 * 60_000L)
        Indexing.scanVideos(app)
        val stopPrefix = str(R.string.scan_btn_stop_spoken, 1, 4).substringBefore(",")
        await("video scan running") { described(stopPrefix).fetchSemanticsNodes().isNotEmpty() }
    },
    Scene("clean-video-scan", "Clean, the Photos tab while Scan videos runs", "Read that the video scan is running, follow its phase and stop it. Scan now comes back when it ends.", Variant.base) {
        world.library()
        world.commit()
        val model = app()
        awaitHome(model)
        RunningScanWorker.progress = ScanProgress("scan", 3_870, 0)
        Indexing.scanVideos(app)
        val stopPrefix = str(R.string.scan_btn_stop_spoken, 1, 4).substringBefore(",")
        await("video scan running") { described(stopPrefix).fetchSemanticsNodes().isNotEmpty() }
    },
    Scene("clean-scan-waiting", "Clean, the Photos tab while a Scan videos waits to start", "Read that a video scan is about to start, as after the phone restarted in the middle of one, and stop it. Scan now comes back when it ends.", Variant.base) {
        world.library()
        world.commit()
        val model = app()
        awaitHome(model)
        // A request WorkManager put back after its process was killed: it waits, here for its delay, to start again.
        val request = OneTimeWorkRequestBuilder<IndexWorker>().addTag(Indexing.TAG).addTag(Indexing.VIDEO_TAG).setInitialDelay(Duration.ofHours(1)).build()
        WorkManager.getInstance(app).enqueueUniqueWork(Indexing.WORK, ExistingWorkPolicy.KEEP, request)
        val stopPrefix = str(R.string.scan_btn_stop_spoken, 1, 4).substringBefore(",")
        await("scan waiting") { described(stopPrefix).fetchSemanticsNodes().isNotEmpty() }
    },
    Scene("clean-scan-schedule", "Clean, the sheet that schedules a photo scan", "Pick the time the scan starts after, today or tomorrow, choose whether it waits for the charger, and schedule it.", Variant.base) {
        world.library()
        world.commit()
        val model = app()
        awaitHome(model)
        compose.onNodeWithTag("cleanScanHeader").performClick()
        await("scan sheet") { compose.onAllNodesWithTag("scanSheet").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText(str(R.string.scan_schedule))[0].performClick()
        awaitText(str(R.string.scan_schedule_confirm))
    },
    Scene("clean-scan-scheduled", "Clean, the scan sheet with a scan scheduled for tonight", "Read when the scheduled scan starts and that it waits for the charger, cancel it, or scan now anyway.", Variant.base) {
        world.library()
        world.commit()
        val model = app()
        awaitHome(model)
        Indexing.schedule(app, LocalTime.of(23, 0), ScanKind.VIDEOS, charging = true)
        compose.onNodeWithTag("cleanScanHeader").performClick()
        await("the scheduled scan") { described(str(R.string.scan_schedule_cancel_videos)).fetchSemanticsNodes().isNotEmpty() }
    },
    Scene("storage-videos", "Storage, the videos with nothing selected", "Read how full the phone is and what each type holds, look at the videos from the largest, filter them, open Folders, tap one to select it or hold it to see it full size.", storageVariants) {
        storageVideos()
        openStorage(app(), StorageTab.VIDEOS)
        awaitTag("VID_20261019_201512.mp4")
    },
    Scene("storage-videos-selected", "Storage, two videos selected", "Read how many videos and how many GB are selected, compress the ones that can get smaller with what that saves, move them to the trash, or cancel the selection.", storageVariants) {
        storageVideos()
        val model = app()
        openStorage(model, StorageTab.VIDEOS)
        selectTwoVideos()
    },
    Scene("storage-videos-menu", "Storage, the menu of a selection", "Select the whole page, mark the files as kept, or read what can be compressed.", Variant.base + Variant.italianFold) {
        storageVideos()
        val model = app()
        openStorage(model, StorageTab.VIDEOS)
        selectTwoVideos()
        described(str(R.string.storage_more))[0].performClick()
        awaitText(str(R.string.storage_mark_kept))
    },
    Scene("storage-photos", "Storage, the photos with their labels", "See which photos are compressed, kept or favourites, and tap to select.", Variant.wide + Variant.italianFoldClosed) {
        storagePhotos()
        openStorage(app(), StorageTab.PHOTOS)
    },
    Scene("storage-photos-filter", "Storage, the photos that can get smaller", "Read that a filter is on, change it, or select among what it shows.", Variant.base) {
        storagePhotos()
        val model = app()
        openStorage(model, StorageTab.PHOTOS)
        clickDescription(str(R.string.filter_description_plain, str(R.string.storage_filter_all_photos)))
        click(str(R.string.storage_filter_compressible))
    },
    Scene("storage-photos-recompress", "Storage, a selection with a photo compressed already", "Read that one photo would be compressed a second time, then compress, trash or cancel.", Variant.wide) {
        storagePhotos()
        val model = app()
        openStorage(model, StorageTab.PHOTOS)
        tap(cameraName(taken(0)))
        tap(cameraName(taken(1)))
        awaitText(str(R.string.storage_compress, 2))
    },
    Scene("storage-compare-photos", "Compress from Storage, three photos", "Drag the line or pinch to compare before and after, look at the other photos, choose the level, read what the sizes become, which photo stays as it is and what is lost, then compress now, schedule it or leave.", storageVariants) {
        comparePhotos()
    },
    Scene("storage-compare-videos", "Compress from Storage, two videos", "Compare a few seconds before and after, pause them, choose the resolution and frame rate, read what the sizes become and what is lost, then compress now, schedule it or leave.", storageVariants) {
        storageVideos()
        previewFrames()
        val model = app(compress = CompressSetup(indexed = true))
        openStorage(model, StorageTab.VIDEOS)
        selectTwoVideos()
        click(str(R.string.storage_compress, 2))
        await("the comparison plays") { described(str(R.string.video_pause)).fetchSemanticsNodes().isNotEmpty() }
    },
    Scene("storage-compare-mixed", "Compress from Storage, three videos of which one is HDR10", "Read that one of the three stays as it is and why, compare the other two, then compress them, schedule it or leave.", storageVariants) {
        storageVideos()
        runBlocking { app.index.setVideo(app.index.storageItems().first { it.file.path.endsWith("VID_20261011_182240.mp4") }.file.path, VideoInfo(VideoStatus.ELIGIBLE, HdrTransfer.PQ)) }
        previewFrames()
        val model = app(compress = CompressSetup(indexed = true))
        openStorage(model, StorageTab.VIDEOS)
        selectTwoVideos()
        tap("VID_20261011_182240.mp4")
        click(str(R.string.storage_compress_of, 2, 3))
        await("the comparison plays") { described(str(R.string.video_pause)).fetchSemanticsNodes().isNotEmpty() }
    },
    Scene("storage-compare-unreadable", "Compress from Storage, a list that cannot be read", "Read that the files could not be read, then try again or leave.", Variant.base) {
        storagePhotos()
        val model = app(compress = CompressSetup(unreadable = true))
        openStorage(model, StorageTab.PHOTOS)
        tap(cameraName(taken(0)))
        click(str(R.string.storage_compress, 1))
        awaitText(str(R.string.compare_list_failed))
    },
    Scene("storage-undo-stayed", "Storage, after an Undo that left an original in the trash", "Read that one original stayed in the trash and where to restore it, or close the message.", Variant.wide) {
        storagePhotos()
        val original = MediaRef("/sdcard/DCIM/Camera/a.jpg", 1, 1)
        val finished = BatchState.Finished(BatchResult(total = 1, compressed = 1, refused = emptyMap(), savedBytes = 4_000_000, originals = listOf(original)))
        val scan = CompletableDeferred<Unit>()
        val model = app(compress = CompressSetup(batches = GalleryBatches(finished, stayed = listOf(original), scan = scan)))
        openStorage(model, StorageTab.PHOTOS)
        model.openOverStorage(Screen.Compressions)
        click(str(R.string.compress_result_undo))
        // Back on Storage while the Undo still waits for a scan.
        model.back()
        awaitModel(model, "Storage") { it.state.value.screen == Screen.Storage }
        scan.complete(Unit)
        awaitText(app.resources.getQuantityString(R.plurals.compress_undo_stayed, 1, 1))
    },
    Scene("storage-compare-nothing", "Compress from Storage, a level that takes nothing", "Read why the photo stays as it is at this level, choose a smaller one, or leave.", Variant.base) {
        storagePhotos()
        val model = app(compress = CompressSetup(indexed = true))
        openStorage(model, StorageTab.PHOTOS)
        tap(cameraName(taken(1)))
        click(str(R.string.storage_compress, 1))
        awaitText(str(R.string.compress_loss_title))
        click(str(R.string.compress_level_balanced))
    },
    Scene("storage-compare-schedule", "Compress from Storage, the sheet that schedules it", "Pick the time the compression starts after, choose whether it waits for the charger, and schedule it.", Variant.base) {
        comparePhotos()
        click(str(R.string.scan_schedule))
        awaitText(str(R.string.compress_schedule_confirm))
    },
    Scene("storage-compressions", "The queue of compressions, opened from Storage", "Follow the running batch, pause it, resume, schedule or end the paused one, read the result of the finished one and restore its originals.", storageVariants) {
        queue(
            BatchState.Running(done = 4, total = 12, savedBytes = 41_300_000),
            BatchState.Paused(done = 2, total = 5, savedBytes = 2_100_000_000),
            BatchState.Queued(done = 0, total = 3, savedBytes = 0),
            BatchState.Finished(BatchResult(total = 12, compressed = 10, refused = mapOf(Refusal.NOT_SMALLER to 2), savedBytes = 96_000_000, originals = emptyList())),
        )
    },
    Scene("storage-compressions-scheduled", "The queue with a scheduled video compression", "Read when it starts and that the phone may stop it, allow background use, start it now or cancel it.", Variant.wide) {
        queue(videos = true, state = BatchState.Scheduled(LocalTime.of(23, 0), charging = true, done = 0, total = 2, savedBytes = 0))
    },
    Scene("storage-audio", "Storage, the audio with nothing selected", "Look at the audio files from the largest, filter them by source, sort them by date, play one with the button at the start of its row, tap a row to select it, hold it or tap the corner to see it full size.", storageVariants) {
        storageAudio()
        openStorage(app(), StorageTab.AUDIO)
        awaitTag("Live at the Roundhouse.wav")
    },
    Scene("storage-audio-selected", "Storage, two audio files selected", "Keep them, trash them, or cancel the selection.", Variant.wide) {
        storageAudio()
        val model = app()
        openStorage(model, StorageTab.AUDIO)
        tap("Live at the Roundhouse.wav")
        tap("Summer road trip.mp3")
        awaitText(str(R.string.storage_keep, 2))
    },
    Scene("storage-audio-filter", "Storage, the sources of the audio", "Read how much each source holds and pick one.", Variant.base) {
        storageAudio()
        val model = app()
        openStorage(model, StorageTab.AUDIO)
        described(str(R.string.filter_description, str(R.string.file_kind_all), ""))[0].performClick()
        awaitText(str(R.string.audio_source_voice_notes))
    },
    Scene("storage-audio-filtered", "Storage, the voice notes only", "Read how much the voice notes hold, select among them, or go back to every source from the filter.", Variant.wide) {
        storageAudio()
        val model = app()
        openStorage(model, StorageTab.AUDIO)
        model.storagePage.setSource(AudioSource.VOICE_NOTES)
        compose.waitForIdle()
        awaitTag("PTT-20261019-WA0003.opus")
    },
    Scene("storage-files", "Storage, the files with nothing selected", "Open Organize Downloads, filter the files by kind, tap one to select it, or hold it to see it full size.", storageVariants) {
        storageFiles()
        openStorage(app(), StorageTab.FILES)
        awaitTag("backup-2025.zip")
    },
    Scene("storage-queue", "Storage, a compression running", "Read how far the batch is and what it saved, pause it, or open the queue.", Variant.wide) {
        storageVideos()
        val model = app(compress = CompressSetup(batches = GalleryBatches(BatchState.Running(done = 4, total = 12, savedBytes = 41_300_000))))
        openStorage(model, StorageTab.VIDEOS)
    },
    Scene("storage-page-end", "Storage, the end of a page", "Go to the next or the previous page. The selection of another page stays.", Variant.base) {
        repeat(20) { world.video(CAMERA, "VID_202610${10 + it}_120000.mp4", 900_000_000L - it * 30_000_000L, taken(it)) }
        world.commit()
        val model = app()
        openStorage(model, StorageTab.VIDEOS)
        scrollToEnd()
    },
    Scene("storage-videos-favorite", "Storage, the confirmation when a favourite is selected", "Read that one of the videos is a favourite in the gallery, then move it to the trash anyway or cancel.", Variant.base) {
        storageVideos()
        val model = app()
        openStorage(model, StorageTab.VIDEOS)
        tap("VID_20261011_182240.mp4")
        click(str(R.string.storage_trash, 1))
        awaitText(plural(R.plurals.storage_favorites_title, 1, 1))
    },
    Scene("storage-videos-full-size", "Storage, a video at full size", "The video starts playing, muted, as the view opens, and the sound icon says it is off. Pause it with a tap, drag the seek bar, jump to one of the five frames, unmute it, select it with the checkbox, swipe to the next one, which stops this one and plays that, or close the view. Robolectric draws no video, so the picture stays the frame.", Variant.base) {
        storageVideos()
        val model = app()
        openStorage(model, StorageTab.VIDEOS)
        playAtFullSize("VID_20261019_201512.mp4")
    },
    Scene("storage-videos-paused", "Storage, a video paused at full size", "Play the video again with the button over the frame or the one in the bar, or tap the picture.", Variant.base) {
        storageVideos()
        val model = app()
        openStorage(model, StorageTab.VIDEOS)
        playAtFullSize("VID_20261019_201512.mp4")
        described(str(R.string.video_pause))[0].performClick()
        await("the video pauses") { described(str(R.string.video_play)).fetchSemanticsNodes().isNotEmpty() }
    },
    Scene("storage-videos-play-failed", "Storage, a video that fails to play", "Read that the video cannot be played. The frame stays, and the video can still be selected, kept or trashed.", Variant.base) {
        storageVideos()
        val model = app()
        openStorage(model, StorageTab.VIDEOS)
        hold("VID_20261019_201512.mp4")
        awaitTag("fullSize")
        await("the video plays") { players.made.isNotEmpty() }
        players.made.single { it.builtOn == Looper.getMainLooper().thread }.fail() // the tiles have players of their own
        awaitText(str(R.string.video_play_failed))
    },
    Scene("storage-videos-unreadable-full-size", "Storage, a video that cannot be read at full size", "Read that the video cannot be read. It stays in the list so it can still be kept or trashed.", Variant.base) {
        storageVideos()
        val model = app()
        openStorage(model, StorageTab.VIDEOS)
        scrollTo(hasTestTag("VID_20261003_214437.mp4"))
        hold("VID_20261003_214437.mp4")
        awaitTag("fullSize")
    },
    Scene("storage-videos-snackbar-free-now", "Storage, the snackbar after trashing more than 1 GB", "Read how much went to the trash, free that space now or undo. The videos left the list.", Variant.base) {
        storageVideos()
        val model = app()
        openStorage(model, StorageTab.VIDEOS)
        selectTwoVideos()
        click(str(R.string.storage_trash, 2))
        awaitText(str(R.string.undo))
        awaitText(freeNowLabel(model))
    },
    Scene("storage-empty", "Storage, before a scan found a video", "Read that videos appear after the next scan, go to another tab, or go back.", Variant.base) {
        world.picture(CAMERA, cameraName(taken(0)), GalleryPictures.scene(1_500), 3_000_000L, taken(0))
        world.commit()
        val model = app()
        openStorage(model, StorageTab.VIDEOS)
        awaitText(str(R.string.videos_after_scan))
    },
    Scene("storage-videos-favorite-appeared", "Storage, the list back after a selected video became a favourite", "Read why nothing went to the trash, find the new heart, then trash it again or keep it.", Variant.base) {
        storageVideos()
        val model = app()
        openStorage(model, StorageTab.VIDEOS)
        tap("VID_20261019_201512.mp4")
        world.favorites += model.storagePage.state.value.selected.first() // hearted in the gallery while the list was open
        click(str(R.string.storage_trash, 1))
        awaitText(str(R.string.favorite_appeared_videos_snackbar))
    },
    // Trash
    Scene("storage-audio-playing", "Storage, a file playing in the mini-player", "Pause or play the file from its row or from the bar above the buttons, drag the seek bar, change the speed between 1x, 1.5x and 2x, or stop it with the X. The next file plays when this one ends.", Variant.wide) {
        storageAudio()
        openStorage(app(), StorageTab.AUDIO)
        compose.onNodeWithTag("play Lecture 2026-10-14.m4a", useUnmergedTree = true).performClick()
        await("the mini-player") { described(str(R.string.audio_stop)).fetchSemanticsNodes().isNotEmpty() }
        described(str(R.string.video_speed_label, "1x"))[0].performClick()
        val comma = java.text.DecimalFormatSymbols.getInstance(app.resources.configuration.locales[0]).decimalSeparator
        await("the speed") { described(str(R.string.video_speed_label, "1${comma}5x")).fetchSemanticsNodes().isNotEmpty() }
    },
    Scene("storage-audio-cant-play", "Storage, a file the app cannot play", "Read that the file cannot be played. It can still be selected, kept or trashed, and opened in another app from its full size view.", Variant.base) {
        storageAudio()
        openStorage(app(), StorageTab.AUDIO)
        awaitTag("Old mixtape.wma")
    },
    Scene("storage-audio-full-size", "Storage, a file at full size", "Nothing plays until a tap: play it with the button in the bar or a tap on the page, drag the seek bar, change the speed, which stays for the next files, select it with the checkbox, open it in another app, never suggest its folder again, swipe to the next one, which stops this one, or close the view.", Variant.base) {
        storageAudio()
        openStorage(app(), StorageTab.AUDIO)
        hold("Live at the Roundhouse.wav")
        awaitTag("fullSize")
        described(str(R.string.audio_play))[0].performClick()
        await("the audio plays") { described(str(R.string.audio_pause)).fetchSemanticsNodes().isNotEmpty() }
    },
    Scene("trash-audio", "Trash, the Audio tab", "Play a trashed file from its row to hear it before restoring it, read its days left, select files to restore or delete them for good, or hold one to see it full size.", Variant.base) {
        openTrashedAudio()
        described(str(R.string.audio_play_file, "Summer road trip.mp3"))[0].performClick()
        await("the mini-player") { described(str(R.string.audio_stop)).fetchSemanticsNodes().isNotEmpty() }
    },
    Scene("trash-audio-full-size", "Trash, an audio file at full size", "Play the trashed file, drag the seek bar, change the speed, read its folder and its days left, tick the checkbox to select it, swipe to the next one, or close the view.", Variant.base) {
        openTrashedAudio()
        compose.onNodeWithText("Live at the Roundhouse.wav").performTouchInput { longClick() }
        awaitTag("fullSize")
    },
    Scene("trash-empty", "Trash, empty", "Read that the trash is empty, how long files stay, and how much space was freed so far.", Variant.base + Variant.italianFold) {
        world.commit(scanned = false)
        app.spaceFreed.add(listOf(Freed(LocalDate.now(), io.github.bert0ns.anteater.trash.FreedKind.DELETED_VIDEOS, 41_000_000_000L)))
        val model = app()
        openTrash(model)
        awaitText(str(R.string.trash_empty_title))
    },
    Scene("trash-loading", "Trash, opened while a big trash is still being read", "Wait under the progress bar for the photos to appear, or go back.", Variant.base) {
        world.commit(scanned = false)
        val reading = object : Trash by world.trash {
            override suspend fun trashed(): List<TrashedImage> = awaitCancellation()
        }
        val model = app(world.model(reading))
        awaitHome(model)
        clickDescription(str(R.string.trash))
        await("the trash, still reading") { model.state.value.screen is Screen.Trash && model.state.value.loading }
    },
    Scene("trash-items", "Trash grouped by day, nothing selected", "See how much space the trash still takes, when the first files expire, restore a whole day in one tap, open a day, or empty the trash. On the open Fold the days sit in the left panel with Empty the trash at its foot.", Variant.full + Variant.italianFoldClosed + Variant.foldOpen) {
        val model = app(trashed(this))
        openTrash(model)
        awaitModel(model, "the items") { it.state.value.trashed.isNotEmpty() }
    },
    Scene("trash-day", "Trash, one day open with tabs for photos, stickers, audio and files", "Switch between types inside a day with stickers apart from photos, play trashed audio, or select single files.", Variant.full + Variant.italianFoldClosed) {
        val model = app(trashed(this))
        openTrash(model)
        awaitModel(model, "the items") { it.state.value.trashed.isNotEmpty() }
        val days = model.state.value.trashed.map { it.trashedAt.atZone(java.time.ZoneId.systemDefault()).toLocalDate() }.distinct().sortedDescending()
        model.openTrashDay(days[1])
        awaitModel(model, "the second day") { it.state.value.trashDay == days[1] }
    },
    Scene("trash-selected", "Trash, one day with three files selected", "Restore the selected files, delete only those for good, or clear the selection. On the open Fold, Empty the trash at the foot of the panel is disabled while files are selected.", Variant.base + Variant.italianDark + Variant.foldOpen) {
        val model = app(trashed(this))
        openTrash(model)
        awaitModel(model, "the items") { it.state.value.trashed.isNotEmpty() }
        openFirstTrashDay(model)
        for (position in listOf(0, 1, 2)) described("IMG_")[position].performClick()
        awaitText(str(R.string.restore, 3))
    },
    Scene("trash-fold-folded", "Trash on the open Fold with the day panel folded", "See the days as thumbnails with days left in the narrow strip, widen the grid, and restore from the bottom bar.", Variant.foldOpen) {
        val model = app(trashed(this))
        openTrash(model)
        awaitModel(model, "the items") { it.state.value.trashed.isNotEmpty() }
        compose.onNodeWithTag("foldToggle").performClick()
        awaitModel(model, "panel folded") { it.state.value.panelFolded }
    },
    Scene("trash-restored-undo", "Trash, Undo snackbar right after restoring files", "Undo the restore to move the files back into the trash with their original trash dates.", Variant.base) {
        val model = app(trashed(this))
        openTrash(model)
        awaitModel(model, "the items") { it.state.value.trashed.isNotEmpty() }
        val days = model.state.value.trashed.map { it.trashedAt.atZone(java.time.ZoneId.systemDefault()).toLocalDate() }.distinct().sortedDescending()
        model.openTrashDay(days[1])
        awaitModel(model, "the second day") { it.state.value.trashDay == days[1] }
        for (position in listOf(0, 1)) described("IMG_")[position].performClick()
        click(str(R.string.restore, 2))
        awaitText(str(R.string.undo))
    },
    Scene("trash-empty-confirm", "Trash, the confirmation before emptying it", "Read how much space deleting frees and that it is permanent, then delete everything or cancel.", Variant.base) {
        val model = app(trashed(this))
        openTrash(model)
        awaitModel(model, "the items") { it.state.value.trashed.isNotEmpty() }
        click(str(R.string.trash_empty_action))
        val count = model.state.value.trashed.size
        awaitText(plural(R.plurals.delete_files_title, count, count))
    },
    Scene("trash-full-size", "Trash, a photo at full size", "Look at a trashed photo before restoring it or deleting it for good, tick the checkbox to select it, read its folder and its days left, swipe to the next one, or close the view.", Variant.base) {
        val model = app(trashed(this))
        openTrash(model)
        awaitModel(model, "the items") { it.state.value.trashed.isNotEmpty() }
        openFirstTrashDay(model)
        described("IMG_")[0].performTouchInput { longClick() }
        awaitTag("fullSize")
    },
    Scene("trash-video-full-size", "Trash, a video at full size", "Look at a frame of a trashed video, with its length and size and the strip of frames across it, see it play before restoring it or deleting it for good, tick the checkbox to select it, read its folder and its days left, swipe to the next one, or close the view.", Variant.base) {
        val model = app(trashed(this))
        openTrash(model)
        awaitModel(model, "the items") { it.state.value.trashed.isNotEmpty() }
        openFirstTrashDay(model)
        openTrashedVideos()
        described("VID_")[0].performTouchInput { longClick() }
        awaitTag("fullSize")
    },
    Scene("trash-video-unreadable", "Trash, a video that cannot be read", "Read the note on the placeholder where the frame would be. The video can still be restored or deleted for good.", Variant.base) {
        val model = app(trashed(this, unreadable = setOf(1)))
        openTrash(model)
        awaitModel(model, "the items") { it.state.value.trashed.isNotEmpty() }
        openFirstTrashDay(model)
        openTrashedVideos()
        awaitText(str(R.string.video_unreadable))
    },
    Scene("trash-videos", "Trash, the Videos tab inside a day", "Read each video's length and size on its frame, select videos to bring them back or to delete them for good, or hold one to see it full size.", Variant.base) {
        val model = app(trashed(this))
        openTrash(model)
        awaitModel(model, "the items") { it.state.value.trashed.isNotEmpty() }
        openFirstTrashDay(model)
        openTrashedVideos()
    },
    // Compress
    Scene("compress-empty", "Compress, nothing to compress", "Read why the list is empty, or open the sheet of what can be compressed.", Variant.base) {
        world.commit(scanned = false)
        val setup = CompressSetup()
        val model = app(compress = setup)
        openCompress(model, setup)
        awaitText(str(R.string.compress_none))
    },
    Scene("compress-list", "Compress, the list with nothing selected", "Pick photos, change the level, open what can be compressed from the info icon, see the photos compressed before, or open the trash from the top bar.", Variant.full) {
        val setup = cameraRoll()
        val model = app(compress = setup)
        openCompress(model, setup)
    },
    Scene("compress-selected", "Compress, three photos selected with the Continue button", "Change the level to see the saving, select more or fewer photos, or continue to the summary.", Variant.wide) {
        val setup = cameraRoll()
        val model = app(compress = setup)
        openCompress(model, setup)
        select(setup, 0, 1, 3)
        awaitText(plural(R.plurals.compress_continue, 3, 3))
    },
    Scene("compress-videos", "Compress, the Videos tab with nothing selected", "Pick the videos to compress, change the resolution and the frame rate, or go back to the photos. The videos worth compressing come largest first, and the hearted one is a favourite in the gallery.", Variant.full) {
        val setup = videoRoll()
        openVideoTab(app(compress = setup), setup)
    },
    Scene("compress-videos-selected", "Compress, three videos selected with the saving", "Change the resolution or the frame rate and see the saving of the selection and the list change, select more or fewer videos, or continue to the summary.", Variant.wide) {
        val setup = videoRoll()
        openVideoTab(app(compress = setup), setup)
        for (position in 0..2) described(File(setup.videos!![position].path).name)[0].performClick()
        awaitText(plural(R.plurals.compress_videos_continue, 3, 3))
    },
    Scene("compress-videos-before-scan", "Compress, the Videos tab before a video scan", "Read that the videos show up after Scan videos has run on Clean, or go back to the photos.", Variant.base) {
        val setup = CompressSetup(cameraRoll().photos, videos = null)
        openVideoTab(app(compress = setup), setup)
        awaitText(str(R.string.compress_videos_not_scanned))
    },
    Scene("compress-videos-none", "Compress, the Videos tab with no video worth compressing", "Read why the list is empty, and lower the resolution or the frame rate to list more.", Variant.base) {
        val setup = CompressSetup(cameraRoll().photos, videos = listOf(world.compressibleVideo("20261014_183422.mp4", 37, 12.0, 25_000, 1920, 1080, 30.0, HdrTransfer.SDR)))
        goTo(app(compress = setup), R.string.nav_compress) { it.state.value.screen == Screen.Compress }
        click(str(R.string.tab_videos))
        awaitText(str(R.string.compress_videos_none))
    },
    Scene("compress-videos-summary", "Compress, the summary of videos with the slow motion warning", "Read what the copies lose, that HDR stays HLG and which videos are left as they are, change the settings, then compress or cancel.", Variant.full) {
        val setup = videoRoll()
        openVideoTab(app(compress = setup), setup)
        selectVideos(setup, 5)
        click(plural(R.plurals.compress_videos_continue, 5, 5))
        awaitText(plural(R.plurals.compress_video_summary_title, 4, 4))
    },
    Scene("compress-videos-summary-end", "Compress, the summary of videos scrolled to what the copies lose", "Read the warning about slow motion and how long the originals stay in the trash, then compress or cancel.", Variant.base) {
        val setup = videoRoll()
        openVideoTab(app(compress = setup), setup)
        selectVideos(setup, 5)
        click(plural(R.plurals.compress_videos_continue, 5, 5))
        awaitText(plural(R.plurals.compress_video_summary_title, 4, 4))
        scrollToEnd(inDialog = true)
    },
    Scene("compress-videos-result", "Compress, the result of a batch of videos with Undo", "Read how many videos were compressed and how much space they saved, why the others were left as they are, close the result with Done, or undo the batch.", Variant.base) {
        val result = BatchResult(5, 3, mapOf(VideoRefusal.NOT_SMALLER to 1, VideoRefusal.LOW_SPACE to 1), 1_480_000_000, emptyList(), mediaType = MediaType.VIDEO)
        val model = app(compress = CompressSetup(cameraRoll().photos, batches = GalleryBatches(BatchState.Finished(result))))
        goTo(model, R.string.nav_compress) { it.state.value.screen == Screen.Compress }
        awaitText(str(R.string.compress_result_done))
    },
    Scene("compress-formats", "Compress, the sheet about supported formats", "Read the two short lists of what is compressed and what is not. Close the sheet to go on.", Variant.base) {
        val setup = cameraRoll()
        val model = app(compress = setup)
        openCompress(model, setup)
        clickDescription(str(R.string.compress_formats_open))
        awaitText(str(R.string.compress_sheet_title))
    },
    Scene("compress-summary", "Compress, the summary with the level and the before and after slider", "Change the level and see the previews made again, drag the line to compare the original and the compressed copy, pinch to zoom, read the saving, then compress or cancel.", Variant.full) {
        val setup = cameraRoll()
        summary(setup, app(compress = setup))
    },
    Scene("compress-summary-no-loss", "Compress, the summary of photos that lose nothing that matters", "Read that the date, the place and the camera details stay, in a neutral box with no warning, then compress or cancel.", Variant.base) {
        val setup = cameraRoll()
        val model = app(compress = setup)
        openCompress(model, setup)
        select(setup, 3, 4)
        click(plural(R.plurals.compress_continue, 2, 2))
        awaitText(plural(R.plurals.compress_summary_title, 2, 2))
        scrollToEnd(inDialog = true)
    },
    Scene("compress-summary-losses", "Compress, the summary scrolled to what the copy loses", "Read what the compressed copy loses and how long the originals stay in the trash, then compress or cancel.", Variant.base) {
        val setup = cameraRoll()
        summary(setup, app(compress = setup))
        scrollToEnd(inDialog = true)
    },
    Scene("compress-full-size", "Compress, a photo at full size from the list", "Swipe through the photos of the page, zoom to the full resolution, select or deselect this photo, or tap to close.", Variant.base) {
        val setup = cameraRoll()
        val model = app(compress = setup)
        openCompress(model, setup)
        described(File(setup.photos[0].path).name)[0].performTouchInput { longClick() }
        awaitTag("fullSize")
    },
    Scene("compress-running", "Compress, a batch running", "Watch how many photos are done and how much space they saved so far, or pause after the photo in progress.", Variant.base) {
        val setup = CompressSetup(cameraRoll().photos, batches = GalleryBatches(BatchState.Running(done = 4, total = 12, savedBytes = 41_300_000)))
        val model = app(compress = setup)
        goTo(model, R.string.nav_compress) { it.state.value.screen == Screen.Compress }
        awaitText(str(R.string.compress_pause))
    },
    Scene("compress-queue", "Compress, a queue of batches above the list", "See the batch that runs, one that starts after it and one scheduled for tonight, pause or cancel each, and choose more photos below them for another batch.", Variant.base) {
        val setup = CompressSetup(
            cameraRoll().photos,
            batches = GalleryBatches(
                BatchState.Running(done = 4, total = 12, savedBytes = 41_300_000),
                BatchState.Queued(done = 0, total = 3, savedBytes = 0),
                BatchState.Scheduled(LocalTime.of(23, 0), charging = true, done = 0, total = 20, savedBytes = 0),
            ),
        )
        val model = app(compress = setup)
        goTo(model, R.string.nav_compress) { it.state.value.screen == Screen.Compress }
        awaitText(str(R.string.compress_pause))
    },
    Scene("compress-paused", "Compress, a paused batch", "Read how many photos are left and how much space the batch saved so far, then resume it, schedule its resume for later, or end it to see the result.", Variant.base) {
        val setup = CompressSetup(cameraRoll().photos, batches = GalleryBatches(BatchState.Paused(done = 5, total = 12, savedBytes = 41_300_000)))
        val model = app(compress = setup)
        goTo(model, R.string.nav_compress) { it.state.value.screen == Screen.Compress }
        awaitText(str(R.string.compress_end_batch))
    },
    Scene("compress-paused-schedule", "Compress, the sheet that schedules the resume of a paused batch", "Pick the time the batch goes on after, today or tomorrow, choose whether it waits for the charger, and schedule it.", Variant.base) {
        val setup = CompressSetup(cameraRoll().photos, batches = GalleryBatches(BatchState.Paused(done = 5, total = 12, savedBytes = 41_300_000)))
        val model = app(compress = setup)
        goTo(model, R.string.nav_compress) { it.state.value.screen == Screen.Compress }
        click(str(R.string.scan_schedule))
        awaitText(str(R.string.compress_schedule_confirm))
    },
    Scene("compress-scheduled", "Compress, a batch scheduled for tonight", "Read when the batch starts, that it waits for the charger and how many photos it has, then start it now or cancel it.", Variant.base) {
        val setup = CompressSetup(cameraRoll().photos, batches = GalleryBatches(BatchState.Scheduled(LocalTime.of(23, 0), charging = true, done = 0, total = 12, savedBytes = 0)))
        val model = app(compress = setup)
        goTo(model, R.string.nav_compress) { it.state.value.screen == Screen.Compress }
        awaitText(str(R.string.compress_start_now))
    },
    Scene("compress-scheduled-resume", "Compress, a paused batch scheduled to resume", "Read when the batch goes on, how many photos are left and how much space it saved so far, then start it now or cancel it to see the result.", Variant.base) {
        val setup = CompressSetup(cameraRoll().photos, batches = GalleryBatches(BatchState.Scheduled(LocalTime.of(7, 30), charging = false, done = 5, total = 12, savedBytes = 41_300_000)))
        val model = app(compress = setup)
        goTo(model, R.string.nav_compress) { it.state.value.screen == Screen.Compress }
        awaitText(str(R.string.compress_start_now))
    },
    Scene("compress-waiting-scan", "Compress, a batch waiting for the scan to end", "Read that the batch starts when the scan ends and which phase the scan is in, or pause it.", Variant.base) {
        val setup = CompressSetup(cameraRoll().photos, batches = GalleryBatches(BatchState.WaitingForScan(total = 12)))
        val model = app(compress = setup)
        goTo(model, R.string.nav_compress) { it.state.value.screen == Screen.Compress }
        RunningScanWorker.progress = ScanProgress("embedded_detectors", 840, 1_900, 4 * 60_000L)
        Indexing.scanNow(app)
        awaitText(str(R.string.compress_waiting_scan))
        awaitText(str(R.string.scan_phase_classification), substring = true)
    },
    Scene("compress-result", "Compress, the result of a batch with Undo", "Read how many photos were compressed and how much space they saved, close the result with Done, or undo the batch to bring the originals back.", Variant.wide) {
        val roll = cameraRoll()
        val result = BatchResult(12, 10, mapOf(Refusal.NOT_SMALLER to 2), 96_400_000, emptyList())
        val model = app(compress = CompressSetup(roll.photos, batches = GalleryBatches(BatchState.Finished(result))))
        goTo(model, R.string.nav_compress) { it.state.value.screen == Screen.Compress }
        awaitText(str(R.string.compress_result_done))
    },
    Scene("compress-result-partial", "Compress, a batch that stopped early with refusals", "Read why some photos were left as they are, how many were not reached, and how many favourites lost their mark, then undo or close.", Variant.base) {
        val roll = cameraRoll()
        val result = BatchResult(12, 6, mapOf(Refusal.NOT_SMALLER to 2, Refusal.LOW_MEMORY to 1, Refusal.GAIN_MAP_LOST to 1), 52_100_000, emptyList())
        val model = app(compress = CompressSetup(roll.photos, batches = GalleryBatches(BatchState.Finished(result, favoritesLost = 2))))
        goTo(model, R.string.nav_compress) { it.state.value.screen == Screen.Compress }
        awaitText(str(R.string.compress_result_done))
    },
    Scene("compress-compressed-before", "Compress, the photos compressed before, expanded", "Read which level each photo was compressed at, select one to compress it again, or collapse the section.", Variant.base) {
        val setup = cameraRoll()
        val model = app(compress = setup)
        openCompress(model, setup)
        val heading = plural(R.plurals.compress_already_heading, 3, 3)
        scrollTo(heading)
        click(heading)
        awaitText(str(R.string.compress_already_hint))
        scrollToEnd()
    },
    // Map
    Scene("map-root", "Storage map, opened from Settings, the treemap of the whole library", "Read the names on the larger folders, tap a folder to select it and read its size, open it, or go back to Settings.", Variant.full) {
        world.library(others = true)
        world.commit()
        val model = app()
        openMap(model) { it.state.value.screen == Screen.StorageMap && it.state.value.storageMap.isNotEmpty() }
    },
    Scene("map-zoomed", "Storage map, zoomed into Pictures", "Read the folder's name in the top bar, go back to the whole map, tap a subfolder to select it, or zoom further.", Variant.base + Variant.italianLargeText) {
        world.library(others = true)
        world.commit()
        val model = app()
        openMap(model) { it.state.value.screen == Screen.StorageMap && it.state.value.storageMap.isNotEmpty() }
        click("Pictures") // a row selects its folder, as a block does
        click(str(R.string.storage_map_open))
        awaitModel(model, "the zoom") { it.state.value.storageMap.size > 1 }
    },
    Scene("map-selected", "Storage map, a folder selected with its details", "Read the folder's name, size and count and how much of its space is video, open it with Show contents, or exclude it from the review and the map.", Variant.base + Variant.italianDark + Variant.italianLargeText) {
        world.library(others = true)
        world.commit()
        val model = app()
        openMap(model) { it.state.value.screen == Screen.StorageMap && it.state.value.storageMap.isNotEmpty() }
        compose.onNodeWithTag("storage_map").performTouchInput { click(Offset(60f, 60f)) }
        awaitText(str(R.string.storage_map_exclude))
    },
    Scene("map-selected-videos", "Storage map, a folder that holds videos selected", "Read how much of the folder's space is video, next to its size and count, or open it to find the videos.", Variant.base + Variant.italianDark) {
        world.library(others = true)
        world.commit()
        val model = app()
        openMap(model) { it.state.value.screen == Screen.StorageMap && it.state.value.storageMap.isNotEmpty() }
        click("DCIM") // a row selects its folder, as a block does
        awaitText("Video:", substring = true)
    },
    Scene("map-excluded-snackbar", "Storage map, after excluding a folder", "Undo the exclusion from the snackbar. The map starts again from its root without the folder.", Variant.base) {
        world.library(others = true)
        world.commit()
        val model = app()
        openMap(model) { it.state.value.screen == Screen.StorageMap && it.state.value.storageMap.isNotEmpty() }
        compose.onNodeWithTag("storage_map").performTouchInput { click(Offset(60f, 60f)) }
        click(str(R.string.storage_map_exclude))
        awaitText(str(R.string.undo))
    },
    Scene("map-empty", "Storage map, nothing found yet", "Read that no images or videos were found yet. Scan from Clean to fill the map.", Variant.base) {
        world.commit(scanned = false)
        val model = app()
        openMap(model) { it.state.value.screen == Screen.StorageMap }
        awaitText(str(R.string.storage_map_empty))
    },
    // Space freed
    Scene("space-freed", "Space freed, opened from Settings: the all-time total, the chart and each source", "Read how much space was freed in all, switch the chart between 7 days, 30 days and all time, or read how much deleting and compressing photos and videos gave.", Variant.full) {
        val today = LocalDate.now()
        val days = listOf(0L to 210_000_000L, 1L to 40_000_000L, 3L to 1_300_000_000L, 5L to 380_000_000L, 12L to 900_000_000L, 40L to 2_100_000_000L, 95L to 650_000_000L)
        app.spaceFreed.add(days.mapIndexed { index, (ago, bytes) -> Freed(today.minusDays(ago), FreedKind.entries[index % FreedKind.entries.size], bytes) })
        openSpaceFreed(app())
    },
    Scene("space-freed-empty", "Space freed, nothing recorded yet", "Read that no space was freed yet and what would show here, or go back to Settings.", Variant.base) {
        openSpaceFreed(app())
    },
    // Settings
    Scene("settings-top", "Settings, the top: what the user changes", "Choose how long the trash keeps images, remove an excluded folder, open the storage map or the detection thresholds, turn the haptics off, or keep videos out of the night scan.", Variant.full) {
        settings(app())
    },
    Scene("settings-bottom", "Settings, scrolled to the end", "Read how many images and videos are indexed and the space they take, the storage the app takes, delete the analysis data, or read the version and open the website or the source.", Variant.base) {
        settings(app())
        scrollToEnd()
    },
    Scene("settings-scan-status", "Settings, the scans and storage", "Read what the last scan did, how long it took, and how many images each step analysed.", Variant.base) {
        settings(app())
        scrollTo(str(R.string.settings_scan_status_hint))
    },
    Scene("settings-retention-menu", "Settings, the choices of how long the trash keeps images", "Choose 7, 14, 30, 60 or 90 days.", Variant.base) {
        settings(app())
        scrollTo(str(R.string.settings_trash_retention))
        click(str(R.string.settings_trash_retention))
        awaitText(plural(R.plurals.settings_trash_days, 7, 7))
    },
    Scene("settings-retention-confirm", "Settings, the confirmation before a shorter retention deletes trashed photos", "Read how many trashed photos the new retention deletes at the next scan, then delete them or cancel.", Variant.base) {
        val model = app(trashed(this))
        settings(model)
        scrollTo(str(R.string.settings_trash_retention))
        click(str(R.string.settings_trash_retention))
        click(plural(R.plurals.settings_trash_days, 7, 7))
        awaitModel(model, "the question") { it.state.value.pendingRetention != null }
    },
    Scene("settings-delete-embeddings", "Settings, the confirmation before deleting the analysis data", "Read that the analysis data comes back at the next scan, then delete it or cancel.", Variant.base) {
        settings(app())
        scrollTo(str(R.string.settings_delete_embeddings))
        click(str(R.string.settings_delete_embeddings))
        awaitText(str(R.string.settings_delete_embeddings_confirm))
    },
    Scene("thresholds", "Detection thresholds", "Pick a sensitivity preset, move a slider to list more or fewer images in a category, read how many that adds or removes, or reset to the defaults.", Variant.full) {
        world.library()
        world.commit()
        val model = app()
        goTo(model, R.string.nav_settings) { it.state.value.screen == Screen.Settings }
        scrollTo(str(R.string.settings_thresholds))
        click(str(R.string.settings_thresholds))
        awaitModel(model, "the thresholds") { it.state.value.screen == Screen.Thresholds && it.state.value.thresholdCounts.isNotEmpty() }
    },
    Scene("diagnostics", "Diagnostic report, opened from Settings", "Read the whole report, then share it as text with another app.", Variant.full) {
        world.library()
        world.commit()
        Crashes.forDevice(app).add(IllegalStateException("not in the report", IOException("nor this")), "5.0.1 (50001)")
        val model = app()
        // The rows above grow when the counts and the storage arrive, and push this one off the screen.
        goTo(model, R.string.nav_settings) { it.state.value.screen == Screen.Settings && it.state.value.coverage != null && it.state.value.storage != null }
        scrollTo(str(R.string.diagnostics))
        click(str(R.string.diagnostics))
        awaitModel(model, "the report") { it.state.value.screen == Screen.Diagnostics }
    },
    // Permissions
    Scene("permission-all-files", "First run, the screen that asks for All files access", "Open the system settings to grant All files access. Nothing else in the app works before that.", Variant.wide) {
        launchMainActivity(allFilesAccess = false)
        awaitText(str(R.string.access_title))
    },
) + partScenes

/** The label of the snackbar's offer, with the size of the last page as the app writes it in the scene's language. */
private fun Gallery.freeNowLabel(model: ReviewViewModel) = str(R.string.free_now, Formatter.formatShortFileSize(app, model.state.value.lastDecision!!.trashed.sumOf { it.size }))

private fun Gallery.openTrashedVideos() {
    described(str(R.string.tab_videos))[0].performClick()
    await("the videos") { described("VID_").fetchSemanticsNodes().isNotEmpty() }
    settle()
}

/** Twelve blurry photos of about 92 MB each: one page that trashes more than 1 GB. */
private fun bigPage(world: GalleryWorld) {
    repeat(12) { world.picture(CAMERA, cameraName(taken(it)), GalleryPictures.blurred(GalleryPictures.scene(1_000 + it)), 92_000_000L + it * 100_000L, taken(it), world.signal(Category.BLURRY, 0.99f - it * 0.01f)) }
    world.commit()
}

/**
 * Photos, videos, screenshots, stickers, audio and files in the trash grouped across three days (today, 6 days ago, and
 * 22 days ago), with the app on the empty home.
 */
private fun trashed(gallery: Gallery, unreadable: Set<Int> = emptySet()): ReviewViewModel = with(gallery) {
    val todayPhotos = (0 until 8).map { world.picture(CAMERA, cameraName(taken(it)), GalleryPictures.scene(5_000 + it), 3_500_000L + it * 90_000L, taken(it)) }
    val todayVideos = (0 until 3).map { world.video(CAMERA, "VID_20261020_18${it}500.mp4", 180_000_000L + it * 230_000_000L, taken(it)) }
    val todayShots = (0 until 3).map { world.picture(SCREENSHOTS, "Screenshot_2026102$it-1${it}2030.png", GalleryPictures.screenshot(5_100 + it), 1_800_000L, taken(it)) }
    val midPhotos = (8 until 12).map { world.picture(CAMERA, cameraName(taken(it)), GalleryPictures.scene(5_000 + it), 2_400_000L + it * 60_000L, taken(it)) }
    val midStickers = (0 until 4).map { world.picture(STICKERS, "${500_000 + it}-$it.webp", GalleryPictures.sticker(5_200 + it), 120_000L, taken(it)) }
    val midAudio = listOf(
        world.audio("Recordings", "Intervista vecchia.m4a", 36_000_000L, taken(2)),
        world.audio("WhatsApp/Media/WhatsApp Audio", "AUD-20261002-WA0001.m4a", 4_000_000L, taken(3)),
    )
    val midFiles = listOf(
        world.file("Download", "Vecchi appunti.zip", 148_000_000L, taken(4)),
        world.file("Download", "gioco.apk", 61_000_000L, taken(5)),
    )
    val oldPhotos = (12 until 16).map { world.picture(CAMERA, cameraName(taken(it)), GalleryPictures.scene(5_000 + it), 4_100_000L, taken(it)) }
    world.commit(scanned = false)
    world.trashed(todayPhotos + todayVideos + todayShots) { 0L }
    world.trashed(midPhotos + midStickers + midAudio + midFiles) { 6L }
    world.trashed(oldPhotos) { 22L }
    world.showVideos(unreadable) { GalleryPictures.scene(5_300 + it) }
    return world.model()
}
