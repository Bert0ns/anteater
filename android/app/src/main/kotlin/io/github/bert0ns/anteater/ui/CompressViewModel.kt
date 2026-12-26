// The state of compressing (docs/design.md §8), for the Compress page and for the compare page Storage opens: the photos and videos,
// the settings, the summaries and their previews.
package io.github.bert0ns.anteater.ui

import android.app.Application
import android.os.Build
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.compress.BatchResult
import io.github.bert0ns.anteater.compress.BatchSchedule
import io.github.bert0ns.anteater.compress.CompressibleImage
import io.github.bert0ns.anteater.compress.CompressibleVideo
import io.github.bert0ns.anteater.compress.CompressionLevel
import io.github.bert0ns.anteater.compress.Compressor
import io.github.bert0ns.anteater.compress.FrameRateCap
import io.github.bert0ns.anteater.compress.HdrTransfer
import io.github.bert0ns.anteater.compress.PlatformHeicCodec
import io.github.bert0ns.anteater.compress.Refusal
import io.github.bert0ns.anteater.compress.ResolutionCap
import io.github.bert0ns.anteater.compress.TransformerCodec
import io.github.bert0ns.anteater.compress.VideoCompressor
import io.github.bert0ns.anteater.compress.VideoPreview
import io.github.bert0ns.anteater.compress.VideoRefusal
import io.github.bert0ns.anteater.compress.busy
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.sources.favoritePaths
import io.github.bert0ns.anteater.tracing.traceSuspend
import io.github.bert0ns.anteater.trash.copyFileFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "compress"

/** How many photos a page of the list shows. */
const val COMPRESS_PAGE_SIZE = 50

/** The photos of page [page], counted from 0. */
private fun List<CompressibleImage>.pageOf(page: Int) = drop(page * COMPRESS_PAGE_SIZE).take(COMPRESS_PAGE_SIZE)

/** How many pages [size] photos take, at least one. */
fun compressPageCount(size: Int) = maxOf(1, (size + COMPRESS_PAGE_SIZE - 1) / COMPRESS_PAGE_SIZE)

/** How many of the selected photos lose each thing the copy loses at the chosen level (§9). */
data class LossCounts(val reEdit: Int = 0, val depthMap: Int = 0, val xmp: Int = 0, val c2pa: Int = 0)

/** How many photos, or videos, a summary compresses for real. */
const val MAX_COMPARED = 3

/** What a summary compares of a selection, largest first: all of it up to [MAX_COMPARED], else the largest, the middle one by size and the smallest. */
private fun <T> List<T>.compared() = if (size <= MAX_COMPARED) this else listOf(first(), this[size / 2], last())

/** A photo compressed for real at the chosen level, for the before and after. */
sealed interface SampleResult {
    data object Loading : SampleResult

    /** The compressed copy is in [file], with the EXIF of the original. */
    data class Ready(val file: File) : SampleResult

    data class Failed(val reason: Refusal) : SampleResult
}

/** One of the photos the summary compares, and its compressed copy. */
data class Sample(val photo: CompressibleImage, val preview: SampleResult)

/** The summary before confirming, with the photos it compares, largest first. */
data class Summary(val level: CompressionLevel, val samples: List<Sample>)

/**
 * The files selected on Storage that the list lacks, and why (§8): a batch has still to do them, no scan has read them, or
 * they are of a kind no batch takes.
 */
data class StorageOthers(val inQueue: Int = 0, val unread: Int = 0, val unsupported: Int = 0) {
    val total: Int get() = inQueue + unread + unsupported
}

/** How many of the photos selected on Storage the level leaves as they are, and why (§8). The last three are [StorageOthers]'. */
data class PhotoSkips(val compressedAlready: Int = 0, val noSaving: Int = 0, val inQueue: Int = 0, val unread: Int = 0, val unsupported: Int = 0) {
    val total: Int get() = compressedAlready + noSaving + inQueue + unread + unsupported
}

/** A photo compressed once is taken again only by a level smaller than its own, so it never loses quality for nothing. */
private fun CompressibleImage.compressedAt(level: CompressionLevel) = CompressionLevel.entries.find { it.id == info.marker?.level }?.let { level <= it } == true

/** The two tabs of the Compress page (docs/design.md §8). */
enum class CompressTab { PHOTOS, VIDEOS }

/**
 * How many of the selected videos a batch leaves out, and why (§9). [belowMargin]: not worth compressing under the caps the
 * summary has now. The last three are [StorageOthers]', so zero outside a selection made on Storage.
 */
data class VideoSkips(val pq: Int = 0, val noHdrEncoder: Int = 0, val belowMargin: Int = 0, val inQueue: Int = 0, val unread: Int = 0, val unsupported: Int = 0) {
    val total: Int get() = pq + noHdrEncoder + belowMargin + inQueue + unread + unsupported
}

/** The preview clip of one of the videos the summary compares. */
sealed interface VideoPreviewState {
    /** Not asked for yet: its tab has not been the active one under these caps. */
    data object Idle : VideoPreviewState

    data object Loading : VideoPreviewState

    data class Ready(val clip: VideoPreview.Ready) : VideoPreviewState

    data class Refused(val reason: VideoRefusal) : VideoPreviewState
}

/** One of the videos the summary compares, one tab each, and its preview under the caps. */
data class VideoPreviewItem(val video: CompressibleVideo, val state: VideoPreviewState)

/** What a preview clip is made of: the video as the list read it, and the caps. */
private data class ClipKey(val video: CompressibleVideo, val resolution: ResolutionCap, val frameRate: FrameRateCap)

data class CompressState(
    val loaded: Boolean = false,
    /** Largest first, as the index gives them. */
    val photos: List<CompressibleImage> = emptyList(),
    /** The photos that carry the marker: compressed once already. */
    val compressed: List<CompressibleImage> = emptyList(),
    val favorites: Set<String> = emptySet(),
    /** The selection was made on Storage, for the compare page: only the photos that get smaller are compressed. */
    val fromStorage: Boolean = false,
    /** Everything selected on Storage, whatever can be done with it: [selected] and [videoSelected] are the part the list has. */
    val storageSelection: Set<String> = emptySet(),
    val others: StorageOthers = StorageOthers(),
    /** The list could not be read, and there is none to show. */
    val failed: Boolean = false,
    val selected: Set<String> = emptySet(),
    /** Balanced until the user moves the slider (§8). Photos, unlike the level, are never preselected. */
    val level: CompressionLevel = CompressionLevel.BALANCED,
    val compressedExpanded: Boolean = false,
    /** The page of [photos] and of [compressed] on screen, counted from 0. */
    val page: Int = 0,
    val compressedPage: Int = 0,
    val summary: Summary? = null,
    /** Originals the last Undo could not put back, because a file other than the copy took their path. */
    val stayedInTrash: Int = 0,
    /** How many of [stayedInTrash] the user has not been told of yet. */
    val stayedUntold: Int = 0,
    /** An undo is on: it may be waiting for a scan or a batch to end. */
    val undoing: Boolean = false,
    val retentionDays: Int = 30,
    val tab: CompressTab = CompressTab.PHOTOS,
    /** False until a video scan has filled the `videos` table, so the tab says to run one. */
    val videosScanned: Boolean = false,
    /** The eligible videos with their metadata, largest first, whatever the caps: [videos] is the part the caps list. */
    val allVideos: List<CompressibleVideo> = emptyList(),
    /** 1080p and 60 fps until the user moves them: most of the saving is in the resolution, and 60 fps only drops frames of the rare faster video. */
    val resolution: ResolutionCap = ResolutionCap.P1080,
    val frameRate: FrameRateCap = FrameRateCap.FPS_60,
    val videoSelected: Set<String> = emptySet(),
    /** The summary of the videos is open. While it is, [videoSelected] keeps the videos the caps no longer list. */
    val videoSummary: Boolean = false,
    /** The videos the summary compares, largest first, empty while it is closed. */
    val videoPreviews: List<VideoPreviewItem> = emptyList(),
    /** The tab of [videoPreviews] on screen, the only one that is encoded. */
    val activeVideoPreviewTab: Int = 0,
    /** Whether the phone has a hardware HEVC encoder that keeps HLG: without one an HDR video is left as it is. */
    val hdrEncoder: Boolean = true,
) {
    /** The videos the table's bitrate says are worth compressing under the caps (§9, No marker), largest first. */
    val videos: List<CompressibleVideo> get() = allVideos.filter { it.listed(resolution, frameRate) }

    val selectedVideos: List<CompressibleVideo> get() = videos.filter { it.path in videoSelected }

    /** The videos of the selection a batch does not compress, and why. */
    val videoSkips: VideoSkips
        get() {
            val chosen = allVideos.filter { it.path in videoSelected }
            return VideoSkips(
                pq = chosen.count { it.transfer == HdrTransfer.PQ },
                noHdrEncoder = chosen.count { it.transfer == HdrTransfer.HLG && !hdrEncoder },
                // HDR comes first: no cap would make the batch take such a video.
                belowMargin = chosen.count { it.taken() && !it.listed(resolution, frameRate) },
                inQueue = others.inQueue,
                unread = others.unread,
                unsupported = others.unsupported,
            )
        }

    /** Whether the phone keeps this video's colours in a copy. */
    private fun CompressibleVideo.taken() = transfer == HdrTransfer.SDR || (transfer == HdrTransfer.HLG && hdrEncoder)

    /** The selection the batch gets: the rest would only be refused, and the result would count it. */
    val videosToCompress: List<CompressibleVideo> get() = selectedVideos.filter { it.taken() }

    fun estimatedVideoSaving(): Long = videosToCompress.sumOf { it.saving(resolution, frameRate) }

    val pagePhotos: List<CompressibleImage> get() = photos.pageOf(page)
    val pageCompressed: List<CompressibleImage> get() = compressed.pageOf(compressedPage)

    /** Largest first, as the batch runs them, whichever section a photo is in. */
    val selectedPhotos: List<CompressibleImage> get() = (photos + compressed).filter { it.path in selected }.sortedWith(compareByDescending<CompressibleImage> { it.size }.thenBy { it.path })

    private fun photosAt(level: CompressionLevel) = if (fromStorage) selectedPhotos.filter { !it.compressedAt(level) && it.saving(level) > 0 } else selectedPhotos

    /** The photos a batch at the chosen level gets: every count and size before confirming is theirs. */
    val photosToCompress: List<CompressibleImage> get() = photosAt(level)

    val photoSkips: PhotoSkips
        get() {
            val left = selectedPhotos - photosToCompress.toSet()
            val already = left.count { it.compressedAt(level) }
            return PhotoSkips(already, left.size - already, others.inQueue, others.unread, others.unsupported)
        }

    /** How many of the photos the level leaves as they are "Smallest" would take. */
    val takenBySmallest: Int get() = (photosAt(CompressionLevel.SMALLEST) - photosToCompress.toSet()).size

    /** The level the compare page opens with: the chosen one, or the first that takes something of this selection. */
    internal fun openingLevel() = (listOf(level) + CompressionLevel.entries).firstOrNull { photosAt(it).isNotEmpty() } ?: level

    /** The photos the summary compares. */
    val comparedPhotos: List<CompressibleImage> get() = photosToCompress.compared()

    /** The videos the summary compares. */
    val comparedVideos: List<CompressibleVideo> get() = videosToCompress.compared()

    fun estimatedSaving(level: CompressionLevel): Long = photosAt(level).sumOf { it.saving(level) }

    /** The Revert and Live focus data stay in a copy of the original's size and are lost only by a photo the level makes smaller. */
    fun lossCounts(level: CompressionLevel): LossCounts {
        val taken = photosAt(level)
        val resized = taken.filter { it.resizedAt(level) }.map { it.info.losses }
        val losses = taken.map { it.info.losses }
        return LossCounts(resized.count { it.reEdit }, resized.count { it.depthMap }, losses.count { it.xmp }, losses.count { it.c2pa })
    }
}

class CompressViewModel @JvmOverloads constructor(
    application: Application,
    val batches: CompressBatches = DeviceBatches(application),
    private val photos: suspend () -> List<CompressibleImage> = { (application as AnteaterApp).index.compressible(Build.VERSION.SDK_INT, PlatformHeicCodec.available) },
    private val favorites: suspend () -> Set<String> = { favoritePaths(application.contentResolver) },
    /** The listable videos, or null before a video scan. */
    private val videos: suspend () -> List<CompressibleVideo>? = { (application as AnteaterApp).index.compressibleVideos() },
    private val encodesHlg: () -> Boolean = { TransformerCodec(application).encodesHlg() },
    private val retentionDays: () -> Int = { (application as AnteaterApp).trashRetention.days },
    /** Compresses the first file at the level into the third, like a real compression, and says why it could not. */
    preview: (suspend (File, CompressionLevel, File) -> Refusal?)? = null,
    /** One for each photo compared, named like a compressed copy so only the trash may delete them. */
    private val previewFiles: List<File> = List(MAX_COMPARED) { copyFileFor(File(application.cacheDir, "preview")) },
    /** Deletes a preview file, through the trash. */
    private val discard: (File) -> Unit = { (application as AnteaterApp).trash.discardCopy(it) },
    /** Encodes a short clip of a video under the caps into the file, like [VideoCompressor.preview]. */
    videoPreview: (suspend (MediaRef, ResolutionCap, FrameRateCap, File) -> VideoPreview)? = null,
    /** A new file for each clip, named like a compressed copy so only the trash may delete it. */
    private val videoPreviewFile: () -> File = { copyFileFor(File(application.cacheDir, "preview"), MediaType.VIDEO) },
    /** Whether a file selected on Storage is still the one the index lists, by its size. */
    private val present: (String, Long) -> Boolean = { path, size -> File(path).length() == size },
    /** Whether a file selected on Storage that the list lacks is still on the phone. */
    private val exists: (String) -> Boolean = { File(it).exists() },
    /** The photos and videos no scan has read yet, so no list has them. */
    private val unread: suspend () -> Set<String> = { (application as AnteaterApp).index.let { index -> (index.jpegsToRead() + index.videosToRead()).mapTo(HashSet()) { it.path } } },
) : AndroidViewModel(application) {
    private val mutableState = MutableStateFlow(CompressState())
    val state: StateFlow<CompressState> = mutableState.asStateFlow()
    private var refreshJob: Job? = null
    private var previewJob: Job? = null
    private val makePreview = preview ?: (application as AnteaterApp).let { Compressor.forDevice(it, it.trash, it.index)::preview }
    private val makeVideoPreview = videoPreview ?: (application as AnteaterApp).let { VideoCompressor.forDevice(it, it.trash, it.index)::preview }
    private var videoPreviewJob: Job? = null

    /** The level the user chose last: an automatic one, for a selection the chosen level takes nothing of, is not kept. */
    private var chosenLevel = CompressionLevel.BALANCED

    /** True from [select] until the list is read, when the compare page picks its opening level. */
    private var opening = false
    private var encoding: ClipKey? = null

    /** The clips made since the video summary opened, so going back to a tab or a cap encodes nothing again. */
    private val videoClips = mutableMapOf<ClipKey, VideoPreview.Ready>()

    /** The refused ones, so reading the list again encodes none a second time. Opening its tab again does. */
    private val videoRefusals = mutableMapOf<ClipKey, VideoRefusal>()

    init {
        // An open summary makes its previews once the queue stops, and stops them when a batch starts under it (#580).
        viewModelScope.launch {
            batches.state.map { it.busy }.distinctUntilChanged().drop(1).collect {
                // The previews already made stay: only those still to make wait.
                if (mutableState.value.summary?.samples?.any { it.preview == SampleResult.Loading } == true) makePreviews(fresh = false)
                showVideoPreviews()
            }
        }
    }

    /**
     * Reads the list again: after a scan, a batch, or when the page opens. A newer refresh replaces an older
     * one still in flight so a slow read never overwrites a newer list. A selected photo that left the list is dropped.
     */
    fun refresh() {
        refreshJob?.cancel()
        mutableState.update { it.copy(failed = false) }
        refreshJob = viewModelScope.launch {
            try {
                val (all, favorite, days) = traceSuspend("Compress.list") {
                    Triple(photos(), favorites(), withContext(Dispatchers.IO) { retentionDays() })
                }
                val (allVideos, hdr) = traceSuspend("Compress.videos") { videos() to withContext(Dispatchers.IO) { runCatching(encodesHlg).getOrDefault(false) } }
                ensureActive()
                val opened = mutableState.value
                val held = batches.held()
                val listed = all.associate { it.path to it.size } + allVideos.orEmpty().associate { it.path to it.size }
                val chosen = if (opened.fromStorage) sortSelection(opened.storageSelection, listed, held) else null
                // A file a batch still has to do is in that batch, not in the list (#580).
                val left = held + chosen?.gone.orEmpty()
                val (done, todo) = all.filterNot { it.path in left }.partition { it.info.marker != null }
                val summaryWasOpen = mutableState.value.videoSummary
                mutableState.update { state ->
                    val selected = (chosen?.usable ?: state.selected) intersect all.mapNotNullTo(HashSet()) { it.path.takeIf { path -> path !in left } }
                    state.copy(
                        loaded = true,
                        photos = todo,
                        compressed = done,
                        page = state.page.coerceAtMost(compressPageCount(todo.size) - 1),
                        compressedPage = state.compressedPage.coerceAtMost(compressPageCount(done.size) - 1),
                        favorites = favorite,
                        selected = selected,
                        others = chosen?.others ?: StorageOthers(),
                        retentionDays = days,
                        summary = state.summary.takeIf { selected == state.selected },
                        videosScanned = allVideos != null,
                        allVideos = allVideos.orEmpty().filterNot { it.path in left },
                        hdrEncoder = hdr,
                    ).let { next ->
                        // On the summary the caps do not drop a video yet: only one that left the list does.
                        val kept = (chosen?.usable ?: state.videoSelected) intersect (if (state.videoSummary || chosen != null) next.allVideos else next.videos).mapTo(HashSet()) { it.path }
                        next.copy(videoSelected = kept, videoSummary = (state.videoSummary || chosen != null) && kept.isNotEmpty())
                    }
                }
                if (mutableState.value.videoSummary) {
                    showVideoPreviews()
                } else if (summaryWasOpen) {
                    closeVideoSummary()
                }
                if (opening) {
                    opening = false
                    mutableState.update { it.copy(level = it.openingLevel()) }
                }
                if (mutableState.value.fromStorage) showPreviews()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not read the photos", e)
                mutableState.update { it.copy(failed = !it.loaded) }
            }
        }
    }

    /** Storage's selection against what the list has: [usable] can be compared, [gone] left the phone, [others] stay. */
    private class Chosen(val usable: Set<String>, val gone: Set<String>, val others: StorageOthers)

    private suspend fun sortSelection(selection: Set<String>, listed: Map<String, Long>, held: Set<String>): Chosen = withContext(Dispatchers.IO) {
        val (here, gone) = selection.partition { path ->
            val size = listed[path]
            if (size == null || path in held) exists(path) else present(path, size)
        }
        val (inQueue, free) = here.partition { it in held }
        val (usable, unlisted) = free.partition { it in listed }
        val notRead = if (unlisted.isEmpty()) emptySet() else unread()
        val waiting = unlisted.count { it in notRead }
        Chosen(usable.toHashSet(), gone.toHashSet(), StorageOthers(inQueue.size, waiting, unlisted.size - waiting))
    }

    fun chooseTab(tab: CompressTab) = mutableState.update { it.copy(tab = tab) }

    /**
     * The compare page's selection: [paths] of one tab, as selected on Storage (docs/design.md §8). The videos' caps go back
     * to the ones Storage counted them with. Nothing is compared until [refresh] has read the list, which drops what it does
     * not list.
     */
    fun select(tab: CompressTab, paths: Set<String>) {
        refreshJob?.cancel()
        closeCompare()
        opening = true
        mutableState.update { state ->
            val videos = tab == CompressTab.VIDEOS
            state.copy(
                fromStorage = true,
                loaded = false,
                failed = false,
                storageSelection = paths,
                others = StorageOthers(),
                tab = tab,
                level = chosenLevel,
                selected = if (videos) emptySet() else paths,
                videoSelected = if (videos) paths else emptySet(),
                videoSummary = videos,
                resolution = ResolutionCap.P1080,
                frameRate = FrameRateCap.FPS_60,
            )
        }
    }

    /**
     * Stops the previews and deletes their files, when the compare page is left. The selection goes too: it is Storage's,
     * and a read still on its way, or the queue page's, must not compress previews for a page that is gone.
     */
    fun closeCompare() {
        refreshJob?.cancel()
        closeSummary()
        closeVideoSummary()
        mutableState.update { it.withoutStorageSelection().copy(selected = emptySet(), videoSelected = emptySet()) }
    }

    private fun CompressState.withoutStorageSelection() = copy(storageSelection = emptySet(), others = StorageOthers(), failed = false)

    fun toggleVideo(path: String) = mutableState.update { it.copy(videoSelected = if (path in it.videoSelected) it.videoSelected - path else it.videoSelected + path) }

    fun selectAllVideos(select: Boolean) = mutableState.update { it.copy(videoSelected = if (select) it.videos.mapTo(HashSet()) { video -> video.path } else emptySet()) }

    /**
     * A cap changes which videos are worth compressing: a selected video the new caps no longer list is dropped. On the
     * summary it stays selected, so caps can be compared, and the previews follow the new ones.
     */
    fun chooseResolution(resolution: ResolutionCap) {
        mutableState.update { it.copy(resolution = resolution).capped() }
        showVideoPreviews()
    }

    fun chooseFrameRate(frameRate: FrameRateCap) {
        mutableState.update { it.copy(frameRate = frameRate).capped() }
        showVideoPreviews()
    }

    private fun CompressState.capped() = if (videoSummary) this else copy(videoSelected = videoSelected intersect videos.mapTo(HashSet()) { it.path })

    private fun CompressState.withoutVideoSummary() = copy(videoSummary = false, videoPreviews = emptyList(), activeVideoPreviewTab = 0).capped()

    private fun batchBusy() = batches.state.value.busy

    /** Opens the summary of the videos, and encodes the preview of the first one it compares. */
    fun openVideoSummary() {
        if (mutableState.value.selectedVideos.isEmpty()) return
        mutableState.update { it.copy(videoSummary = true) }
        showVideoPreviews()
    }

    fun selectVideoPreviewTab(index: Int) {
        val video = mutableState.value.videoPreviews.getOrNull(index)?.video ?: return
        videoRefusals.keys.removeAll { it.video == video }
        mutableState.update { it.copy(activeVideoPreviewTab = index) }
        showVideoPreviews()
    }

    fun closeVideoSummary() {
        dropVideoPreviews()
        mutableState.update { it.withoutVideoSummary() }
    }

    /**
     * Makes the tabs of the video summary match its selection and caps. The active tab stays on its video if that is still
     * compared, else it goes to the first. Only the active tab is encoded, and an encode of anything else stops.
     */
    private fun showVideoPreviews() {
        val state = mutableState.value
        if (!state.videoSummary) return
        // A clip is a second encode: it waits for the queue to stop, which calls this again (#580).
        val busy = batchBusy()
        val videos = state.comparedVideos
        val shown = state.videoPreviews.getOrNull(state.activeVideoPreviewTab)?.video?.path
        val tab = videos.indexOfFirst { it.path == shown }.coerceAtLeast(0)
        val keys = videos.map { ClipKey(it, state.resolution, state.frameRate) }
        val wanted = keys.getOrNull(tab)?.takeIf { it !in videoClips && it !in videoRefusals && !busy }
        val running = videoPreviewJob?.isActive == true && encoding == wanted
        if (!running) videoPreviewJob?.cancel()
        val items = keys.mapIndexed { index, key ->
            val clip = videoClips[key]
            val refusal = videoRefusals[key]
            VideoPreviewItem(
                key.video,
                if (clip != null) {
                    VideoPreviewState.Ready(clip)
                } else if (refusal != null) {
                    VideoPreviewState.Refused(refusal)
                } else if (index == tab) {
                    VideoPreviewState.Loading
                } else {
                    VideoPreviewState.Idle
                },
            )
        }
        mutableState.update { it.copy(videoPreviews = items, activeVideoPreviewTab = tab) }
        if (wanted == null || running) return
        encoding = wanted
        videoPreviewJob = viewModelScope.launch {
            val video = wanted.video
            val result = makeVideoPreview(MediaRef(video.path, video.size, video.mtimeNs, MediaType.VIDEO), wanted.resolution, wanted.frameRate, videoPreviewFile())
            // An encode that would not stop returns after its job was cancelled: nobody else would delete its clip.
            if (!isActive) {
                if (result is VideoPreview.Ready) discardPreview(result.file)
                return@launch
            }
            val preview = when (result) {
                is VideoPreview.Ready -> VideoPreviewState.Ready(result.also { videoClips[wanted] = it })
                is VideoPreview.Refused -> VideoPreviewState.Refused(result.reason.also { videoRefusals[wanted] = it })
            }
            mutableState.update { state -> state.copy(videoPreviews = state.videoPreviews.map { if (it.video == video) it.copy(state = preview) else it }) }
        }
    }

    private fun dropVideoPreviews() {
        videoPreviewJob?.cancel()
        videoClips.values.forEach { discardPreview(it.file) }
        videoClips.clear()
        videoRefusals.clear()
    }

    /** Adds a batch of the selected videos that can be compressed, largest first, to the queue, now or as [schedule] says. Says whether it did. */
    fun confirmVideos(schedule: BatchSchedule? = null): Boolean {
        val state = mutableState.value
        val paths = state.videosToCompress.map { it.path }
        if (paths.isEmpty()) return false
        dropVideoPreviews()
        val started = batches.startVideos(paths, state.resolution, state.frameRate, schedule)
        mutableState.update { if (started) it.withoutStorageSelection().copy(videoSelected = emptySet(), stayedInTrash = 0).withoutVideoSummary() else it.withoutVideoSummary() }
        refresh()
        return started
    }

    fun toggle(path: String) = mutableState.update { it.copy(selected = if (path in it.selected) it.selected - path else it.selected + path) }

    /** Selects or clears the photos of the current page. The other pages keep their selection, and the already compressed ones are only picked one by one. */
    fun selectAll(select: Boolean) = mutableState.update {
        val shown = it.pagePhotos.map { photo -> photo.path }
        it.copy(selected = if (select) it.selected + shown else it.selected - shown.toSet())
    }

    fun goToPage(page: Int) = mutableState.update { it.copy(page = page.coerceIn(0, compressPageCount(it.photos.size) - 1)) }

    fun goToCompressedPage(page: Int) = mutableState.update { it.copy(compressedPage = page.coerceIn(0, compressPageCount(it.compressed.size) - 1)) }

    fun chooseLevel(level: CompressionLevel) {
        chosenLevel = level
        opening = false
        mutableState.update { it.copy(level = level) }
        if (mutableState.value.let { it.fromStorage && it.loaded }) showPreviews()
    }

    /** The compare page's previews follow what it compares: made again only when the level or the photos changed. */
    private fun showPreviews() {
        val state = mutableState.value
        val made = state.summary
        if (made != null && made.level == state.level && made.samples.map { it.photo } == state.comparedPhotos) return
        openSummary()
    }

    /**
     * On the summary, once the slider settles on a new level, makes the previews again at it, so the comparison shows the
     * level the user would get. The previews of the old level stop, and none of their results lands.
     */
    fun remakePreviews() {
        if (mutableState.value.let { it.summary != null && it.summary.level != it.level }) openSummary()
    }

    fun toggleCompressed() = mutableState.update { it.copy(compressedExpanded = !it.compressedExpanded) }

    /** Opens the summary, and compresses the photos it compares at the chosen level, one after the other. */
    fun openSummary() = makePreviews(fresh = true)

    /** Makes the summary's previews, all of them when [fresh], or else only those it has not made yet. */
    private fun makePreviews(fresh: Boolean) {
        val state = mutableState.value
        val level = state.level
        val photos = state.comparedPhotos
        previewJob?.cancel()
        if (photos.isEmpty()) {
            mutableState.update { it.copy(summary = null) }
            return
        }
        val kept = state.summary?.takeIf { !fresh && it.level == level && it.samples.map { sample -> sample.photo } == photos }
        val summary = kept ?: Summary(level, photos.map { photo -> Sample(photo, SampleResult.Loading) })
        mutableState.update { it.copy(summary = summary) }
        previewJob = viewModelScope.launch {
            // A preview is a second full decode: it never runs next to a batch's, and waits for the queue to stop (#580).
            batches.state.first { !it.busy }
            // One at a time: each is a full decode and encode of a photo, and the first shows while the others are made.
            photos.forEachIndexed { index, photo ->
                if (summary.samples[index].preview != SampleResult.Loading) return@forEachIndexed
                val refusal = makePreview(File(photo.path), level, previewFiles[index])
                val result = if (refusal == null) SampleResult.Ready(previewFiles[index]) else SampleResult.Failed(refusal)
                // The summary may have been closed meanwhile, or opened again at another level: a decode that would not stop
                // returns here after its job was cancelled, and its result is not the summary's.
                ensureActive()
                mutableState.update { state -> state.copy(summary = state.summary?.let { if (it.level != level) it else it.copy(samples = it.samples.mapIndexed { i, sample -> if (i == index) sample.copy(preview = result) else sample }) }) }
            }
        }
    }

    fun closeSummary() {
        dropPreview()
        mutableState.update { it.copy(summary = null) }
    }

    private fun dropPreview() {
        previewJob?.cancel()
        previewFiles.forEach(::discardPreview)
    }

    private fun discardPreview(file: File) {
        runCatching { discard(file) }.onFailure { Log.w(TAG, "Could not delete the preview", it) }
    }

    override fun onCleared() {
        dropPreview()
        dropVideoPreviews()
    }

    /** Adds a batch of the selected photos, largest first, to the queue, now or as [schedule] says. Says whether it did. */
    fun confirm(schedule: BatchSchedule? = null): Boolean {
        val state = mutableState.value
        val level = state.level
        val paths = state.photosToCompress.map { it.path }
        if (paths.isEmpty()) return false
        dropPreview()
        // False when other batches hold every photo, which the list no longer shows.
        val started = batches.start(paths, level, schedule)
        mutableState.update { if (started) it.withoutStorageSelection().copy(selected = emptySet(), summary = null, stayedInTrash = 0) else it.copy(summary = null) }
        refresh()
        return started
    }

    fun stayedTold() = mutableState.update { it.copy(stayedUntold = 0) }

    /**
     * Puts the originals of a finished batch back. The undo waits for a scan or a batch that runs, which can take
     * minutes, so [CompressState.undoing] says so meanwhile. The state goes to Idle, and the list is read again.
     */
    fun undo(result: BatchResult) {
        if (mutableState.value.undoing) return
        mutableState.update { it.copy(undoing = true) }
        viewModelScope.launch {
            try {
                // Not cancellable: a restore stopped halfway would leave originals in the trash.
                val stayed = withContext(NonCancellable) { batches.undo(result) }
                mutableState.update { it.copy(stayedInTrash = stayed.size, stayedUntold = if (stayed.isEmpty()) it.stayedUntold else stayed.size) }
            } catch (e: Exception) {
                Log.w(TAG, "Could not undo the batch", e)
            } finally {
                mutableState.update { it.copy(undoing = false) }
            }
            refresh()
        }
    }
}
