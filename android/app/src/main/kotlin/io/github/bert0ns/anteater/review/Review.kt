// What the review screens show and do (docs/design.md §8): candidates in pages per category, and
// every decision applied to the trash and the index together, so each one can be undone.
package io.github.bert0ns.anteater.review

import androidx.tracing.trace
import io.github.bert0ns.anteater.compress.CompressibleImage
import io.github.bert0ns.anteater.compress.CompressibleVideo
import io.github.bert0ns.anteater.compress.CompressionLevel
import io.github.bert0ns.anteater.compress.FrameRateCap
import io.github.bert0ns.anteater.compress.HdrTransfer
import io.github.bert0ns.anteater.compress.ResolutionCap
import io.github.bert0ns.anteater.compress.showBeforeScan
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.folders.AudioSource
import io.github.bert0ns.anteater.folders.HiddenFolderSummary
import io.github.bert0ns.anteater.folders.hiddenFolderSummariesFromTotals
import io.github.bert0ns.anteater.folders.isExcluded
import io.github.bert0ns.anteater.folders.isHidden
import io.github.bert0ns.anteater.index.AudioTotal
import io.github.bert0ns.anteater.index.FileTotal
import io.github.bert0ns.anteater.index.ImageIndex
import io.github.bert0ns.anteater.index.StorageItem
import io.github.bert0ns.anteater.model.Category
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
import io.github.bert0ns.anteater.model.SignalIdentity
import io.github.bert0ns.anteater.pipeline.AUDIO_CATEGORIES
import io.github.bert0ns.anteater.pipeline.DETECTOR_CATEGORIES
import io.github.bert0ns.anteater.pipeline.FILE_CATEGORIES
import io.github.bert0ns.anteater.pipeline.FILE_ONLY_CATEGORIES
import io.github.bert0ns.anteater.pipeline.VIDEO_DETECTOR_CATEGORIES
import io.github.bert0ns.anteater.pipeline.VIDEO_ONLY_CATEGORIES
import io.github.bert0ns.anteater.ranker.AUDIO_THRESHOLDS
import io.github.bert0ns.anteater.ranker.Candidate
import io.github.bert0ns.anteater.ranker.GROUP_CATEGORIES
import io.github.bert0ns.anteater.ranker.Ranker
import io.github.bert0ns.anteater.ranker.THRESHOLDS
import io.github.bert0ns.anteater.ranker.VIDEO_THRESHOLDS
import io.github.bert0ns.anteater.tracing.traceSuspend
import io.github.bert0ns.anteater.trash.RestoredItem
import io.github.bert0ns.anteater.trash.Trash
import io.github.bert0ns.anteater.trash.TrashedImage
import io.github.bert0ns.anteater.trash.unheldPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.ref.SoftReference
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.WeekFields
import java.util.Locale

/** What the gallery's favourites add to an image. Protects it in the ranking (docs/design.md §6.2). */
private val FAVORITE_SIGNAL = Signal("favorite", 1, Protection.FAVORITE, 1f)

/** Images shown at once: a few screens of thumbnails, reviewed and applied together. */
const val PAGE_SIZE = 48

/** Audio files or files shown at once on Storage (docs/design.md §8): rows, not tiles, so more of them fit. */
const val FILE_PAGE_SIZE = 50

/** Videos shown at once in a review of single videos and on Storage (docs/design.md §8, #457): a screen or two of tiles. */
const val VIDEO_PAGE_SIZE = 16

/** The video reviews laid out as "Short clips" is: one video a group, [VIDEO_PAGE_SIZE] a page, in 2 or 4 columns. */
val SINGLE_VIDEO_CATEGORIES = setOf(Category.SHORT_CLIPS, Category.BLURRY, Category.BAD_EXPOSURE, Category.FORWARDED)

/**
 * Groups shown at once in a review whose video tiles move (docs/design.md §8, #457), in place of [PAGE_SIZE] images: 15
 * groups of video copies and [VIDEO_PAGE_SIZE] single videos. The takes keep the photos' page.
 */
private fun videoGroupsPerPage(category: Category, mediaType: MediaType): Int? = when {
    mediaType != MediaType.VIDEO -> null
    category == Category.EXACT_DUPLICATE || category == Category.NEAR_DUPLICATE -> 15
    category in SINGLE_VIDEO_CATEGORIES -> VIDEO_PAGE_SIZE
    else -> null
}

/**
 * Images reviewed together. A plain category has one image per group. A duplicate or burst group
 * also holds its best copy, which is never a candidate: it is shown, and kept, so the user can
 * compare the copies side by side.
 */
data class ReviewGroup(
    val id: String,
    val images: List<ReviewItem>,
    /** A copy sits in an excluded folder. It is not listed, so the screen says it exists. */
    val hasExcludedCopy: Boolean = false,
    /**
     * The best copy is in the trash and two or more copies are left. Nothing is preselected to trash.
     * With one copy left the group is not offered at all.
     */
    val hasTrashedBestCopy: Boolean = false,
    /** Files and audio only: the best copy sits in a hidden app folder, so it is not listed and nothing is preselected to trash. */
    val hasHiddenBestCopy: Boolean = false,
    /** The best copy sits in an excluded folder: not listed, and still the one the others are preselected against. */
    val excludedBest: String? = null,
    /** The day, week or month the group is shown under when the review is grouped by date. */
    val date: LocalDate? = null,
)

data class ReviewItem(
    val image: MediaRef,
    /** What the screen preselects: trash the candidates, keep the best copy of a group. A group with no best copy, such as takes, preselects nothing. */
    val suggestTrash: Boolean,
    /** A candidate in this category, which the counts on the page take. Not a best copy, nor a member kept earlier. */
    val isCandidate: Boolean,
    val isBest: Boolean = false,
    /** The candidate's score in this category, 0 for a best copy. */
    val score: Float = 0f,
    /**
     * The signals that make it a candidate, strongest first. A group member that is not a candidate,
     * like the best copy or a kept one, has its own signal in the category instead: it says why the
     * member is in the group, and is no reason to trash it.
     */
    val reasons: List<Signal> = emptyList(),
    /**
     * Whether keeping this image on this page records it as KEPT in the index.
     * False for a member that is a candidate in another category or a sticker, so it can be
     * marked in the page where it is listed.
     */
    val keepable: Boolean = true,
    /** The gallery marks the image as a favourite: the screen shows a heart, and trashing it asks first. */
    val isFavorite: Boolean = false,
    /** A video the index could not read: its tile and full size view draw the placeholder and never play it. */
    val unreadable: Boolean = false,
    /** A video's length from the index, so its full size view needs no retriever for it. */
    val durationMs: Long? = null,
    /**
     * Width times height from the index, for a copy's megapixels. For a video it also says whether its tile loops the
     * file or a preview (docs/design.md §8).
     */
    val pixels: Long? = null,
)

/**
 * A video as the Videos tab counts it and its full size view shows it (docs/design.md §6.5). [durationMs] and [pixels], its width times its height, are null until
 * the video steps have read the file, and an [unreadable] one stays in the list: the screen shows a placeholder and says so.
 */
data class VideoItem(val video: MediaRef, val durationMs: Long?, val unreadable: Boolean, val isFavorite: Boolean, val pixels: Long? = null)

/** How many unreviewed files there are of a kind, or audio files of a source, and their size. */
data class FileCount(val count: Int, val bytes: Long)

data class CategorySummary(val category: Category, val count: Int, val hasDetector: Boolean = true, val bytes: Long = 0, val samples: List<MediaRef> = emptyList())

/** The home screen: every category, and the size of all the candidates together, each image counted once. */
data class Overview(val categories: List<CategorySummary>, val freeableBytes: Long)

/**
 * The groups shown now, and how many candidates the category has left, these included: [remaining] leaves the skipped
 * ones out and [total] counts them. [pagesAfter] is how many pages follow this one.
 */
data class Page(val groups: List<ReviewGroup>, val remaining: Int, val total: Int = remaining, val pagesAfter: Int = 0)

/** What an image in [Decision.kept] had before: its review state, and the signals and detectors it was kept with. */
data class PreviousReview(val state: ReviewState, val kept: Set<SignalIdentity>, val detectors: Set<String>)

/**
 * What restoring from the trash did, so Undo can put the restored files back into the trash with their old dates
 * without restarting retention (docs/design.md §9).
 */
data class RestoreDecision(
    val restored: List<RestoredItem>,
    val failed: List<TrashedImage>,
    val previous: Map<String, PreviousReview> = emptyMap(),
)

/**
 * What applying a page did, so it can be undone. [previous] holds what each image to trash or keep had before, and [items] the
 * trash items the page made, which name exactly what "Free now" may delete (docs/design.md §9). [afterShare]: no page, but
 * one file trashed after a share ([Review.trashShared]).
 */
data class Decision(
    val trashed: List<MediaRef>,
    val kept: List<MediaRef>,
    val failed: List<MediaRef>,
    val previous: Map<String, PreviousReview> = emptyMap(),
    val items: List<TrashedImage> = emptyList(),
    val afterShare: Boolean = false,
)

/** One ranking and the index it came from, valid while the index is at [version]. */
private class Ranking(
    val version: Long,
    val images: List<IndexedMedia>,
    val excluded: List<String>,
    val thresholds: Map<Category, Float>,
    val videoThresholds: Map<Category, Float>,
    val audioThresholds: Map<Category, Float>,
    /** The candidates the review offers: without those of a group it hides (see [GroupMembers.isHidden]). */
    val byCategory: Map<Category, List<Candidate>>,
    /** The candidates with those of hidden groups: a hidden group can come back, so its copies stay undecided. */
    val ranked: Map<Category, List<Candidate>>,
    val groups: Map<Category, GroupMembers>,
    /** The favourites the ranking was built with; a different set builds it again. */
    val favorites: Set<String>,
    val roots: List<String>,
    val shownHidden: Set<String>,
) {
    /** Every unreviewed video outside excluded folders, largest first, derived lazily from [images]. */
    val largestVideos: List<VideoItem> by lazy {
        images.asSequence()
            .filter { it.ref.mediaType == MediaType.VIDEO && it.reviewState == ReviewState.UNREVIEWED && !isExcluded(it.ref.path, excluded) }
            .sortedWith(compareByDescending<IndexedMedia> { it.ref.size }.thenBy { it.ref.path })
            .map { VideoItem(it.ref, it.durationMs, it.unreadable, it.ref.path in favorites, it.pixels) }
            .toList()
    }
}

/** Cache key shared by file and audio aggregate summaries. */
private data class SummaryCacheKey(
    val filesVersion: Long,
    val excluded: List<String>,
    val roots: List<String>,
    val shownHidden: Set<String>,
)

/** Cached aggregate summary for files or audio, valid while [key] matches. */
private class CachedSummary<T>(val key: SummaryCacheKey, val value: T)

/** Fingerprint of everything [Review.storage] reads, used to skip redundant reloads when switching back to Storage. */
internal data class StorageSnapshotKey(
    val version: Long,
    val filesVersion: Long,
    val storageVersion: Long,
    val roots: List<String>,
    val shownHidden: Set<String>,
    val held: Set<String>,
    val favorites: Set<String>,
    val zone: ZoneId,
)

/** The files Settings reports: [count] and [bytes] of every file out of the trash, [hidden] of them in a hidden app folder. */
data class IndexedFiles(val count: Int, val bytes: Long, val hidden: Int)

/** [count] files of [bytes] in all, in the one folder [folder]. */
private data class FolderSize(val folder: String, val count: Int, val bytes: Long)

/** What the index holds about the groups of one category, minus what the review never lists (see [Review.groups]). */
private data class GroupMembers(
    val members: Map<String, List<Pair<IndexedMedia, Role>>>,
    val withExcludedCopy: Set<String>,
    val withTrashedBestCopy: Set<String>,
    val hasNonTrashedBest: Set<String>,
    /** The best copy is a sticker, left out of the group's page but still there. */
    val withStickerBestCopy: Set<String>,
    /** The best copy is a file or an audio file in a hidden app folder, left out too. */
    val withHiddenBestCopy: Set<String>,
    /** The path of each best copy left out for its excluded folder. */
    val excludedBest: Map<String, String>,
) {
    /**
     * A group with no best copy to show and one listed copy or none: the best copy is in the trash or gone from
     * the index, and there is nothing to compare the copy with. Not offered, and not counted. Only the review
     * hides it: the index is untouched, so restoring the best copy brings the group back as it was.
     */
    fun isHidden(group: String) = group !in hasNonTrashedBest && group !in withStickerBestCopy && group !in withHiddenBestCopy && members[group].orEmpty().size <= 1
}

class Review(
    private val index: ImageIndex,
    private val trash: Trash,
    /** Read on every call, so a threshold the user changes applies to the next list without a scan. */
    private val thresholds: () -> Map<Category, Float> = { THRESHOLDS },
    /** The thresholds of the videos, for the categories that have one of their own (docs/design.md §6.1). */
    private val videoThresholds: () -> Map<Category, Float> = { VIDEO_THRESHOLDS },
    /** The same for audio. */
    private val audioThresholds: () -> Map<Category, Float> = { AUDIO_THRESHOLDS },
    private val detectorCategories: Set<Category> = DETECTOR_CATEGORIES,
    private val videoDetectorCategories: Set<Category> = VIDEO_DETECTOR_CATEGORIES,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val firstDayOfWeek: () -> DayOfWeek = { WeekFields.of(Locale.getDefault()).firstDayOfWeek },
    /** The paths the gallery marks as favourites, asked on every ranking and again before an apply: it changes without a scan. */
    private val favorites: suspend () -> Set<String> = { emptySet() },
    /** Always-live gallery favourites check for destructive trash confirmations (docs/design.md §6.2). */
    private val liveFavorites: suspend () -> Set<String> = favorites,
    /** Volume roots and the hidden-folder rules the user turned off (docs/design.md §4). */
    private val roots: () -> List<String> = { emptyList() },
    private val shownHidden: () -> Set<String> = { emptySet() },
) {
    /**
     * The last ranking, reused until the index or the thresholds change, so the home and a category opened from it
     * read and rank the index once. Only one is kept, about 23 MB with 10,000 images on the JVM, and soft: the system
     * can take it back when memory runs short, and the next call reads the index again.
     */
    @Volatile
    private var last = SoftReference<Ranking>(null)

    @Volatile
    private var lastFiles = SoftReference<Ranking>(null)

    @Volatile
    private var lastAudio = SoftReference<Ranking>(null)

    @Volatile
    private var lastFileSummary = SoftReference<CachedSummary<Map<FileKind, FileCount>>>(null)

    @Volatile
    private var lastAudioSummary = SoftReference<CachedSummary<Map<AudioSource, FileCount>>>(null)

    /** For tests that write while the index is read. */
    internal var readImages: suspend () -> List<IndexedMedia> = index::indexedMedia

    /** For tests: what the system does to [last] when memory runs short. */
    internal fun dropRanking() {
        last.clear()
        lastFiles.clear()
        lastAudio.clear()
        lastFileSummary.clear()
        lastAudioSummary.clear()
    }

    /**
     * Every category in fixed order, with its candidate count and size, and whether it has a detector,
     * and the union of all the candidates by path. The figures of two categories overlap, so they are
     * not added. One ranking serves both, so the home screen reads the index once. The figures are those of one
     * [mediaType], and the figures of one never count the other's files. The videos' list holds only the categories
     * that have a video detector.
     */
    suspend fun overview(mediaType: MediaType = MediaType.IMAGE): Overview = withContext(Dispatchers.Default) {
        traceSuspend("Review.overview") { summarize(ranking().byCategory, mediaType) }
    }

    /** The overview of each media type from one ranking: the home reads both tabs at once. */
    suspend fun overviews(): Map<MediaType, Overview> = withContext(Dispatchers.Default) {
        traceSuspend("Review.overview") {
            val byCategory = ranking().byCategory
            MediaType.entries.associateWith { summarize(byCategory, it) }
        }
    }

    /** The four tabs of Clean, including the rankings for files and audio. */
    internal suspend fun cleanOverviews(): Map<MediaType, Overview> = overviews() + mapOf(
        MediaType.FILE to fileOverview(),
        MediaType.AUDIO to audioOverview(),
    )

    private fun summarize(all: Map<Category, List<Candidate>>, mediaType: MediaType): Overview {
        val byCategory = all.mapValues { (_, candidates) -> candidates.of(mediaType) }
        val listed = when (mediaType) {
            MediaType.IMAGE -> Category.entries - VIDEO_ONLY_CATEGORIES - FILE_ONLY_CATEGORIES
            MediaType.VIDEO -> Category.entries.filter { it in videoDetectorCategories }
            MediaType.AUDIO, MediaType.FILE -> emptyList()
        }
        val categories = listed.map { category ->
            val candidates = byCategory[category].orEmpty()
            val samples = if (mediaType in PHOTOS_AND_VIDEOS) candidates.take(2).map { it.image.ref } else emptyList()
            CategorySummary(category, candidates.size, mediaType == MediaType.VIDEO || category in detectorCategories, candidates.sumOf { it.image.ref.size }, samples)
        }
        val union = byCategory.values.flatten().associate { it.image.ref.path to it.image.ref.size }
        return Overview(categories, union.values.sum())
    }

    /**
     * Every video the user has not reviewed, flagged or not, largest first, outside the excluded folders (docs/design.md
     * §6.5). A list and not a ranking: it needs no signal, and drops no video (D4). A favourite keeps its place by size.
     */
    suspend fun largestVideos(): List<VideoItem> = withContext(Dispatchers.Default) {
        val version = index.version
        val favorites = favorites()
        val cached = last.get()?.takeIf { it.version == version && it.favorites == favorites }
        if (cached != null) return@withContext cached.largestVideos
        val excluded = index.excludedFolders()
        index.unreviewedVideos().filterNot { isExcluded(it.ref.path, excluded) }.map { VideoItem(it.ref, it.durationMs, it.unreadable, it.ref.path in favorites, it.pixels) }
    }

    /** Whether any unreviewed video exists outside excluded folders, without sorting or querying favourites. */
    suspend fun hasUnreviewedVideos(): Boolean = withContext(Dispatchers.Default) {
        val version = index.version
        val cached = last.get()?.takeIf { it.version == version }
        if (cached != null) {
            return@withContext cached.images.any {
                it.ref.mediaType == MediaType.VIDEO && it.reviewState == ReviewState.UNREVIEWED && !isExcluded(it.ref.path, cached.excluded)
            }
        }
        val excluded = index.excludedFolders()
        index.unreviewedVideos().any { !isExcluded(it.ref.path, excluded) }
    }

    /** Cheap key covering every input to [storage]; unchanged key means Storage need not re-read tens of thousands of rows. */
    internal suspend fun storageSnapshotKey(held: Set<String>): StorageSnapshotKey = StorageSnapshotKey(
        version = index.version,
        filesVersion = index.filesVersion,
        storageVersion = index.storageVersion,
        roots = roots(),
        shownHidden = shownHidden(),
        held = held,
        favorites = favorites(),
        zone = zone(),
    )

    /**
     * What Storage lists (docs/design.md §8): every file outside the excluded folders and not in the trash, kept ones included,
     * largest first, with what compressing each photo or video would save. Files and audio leave out the hidden folders
     * too (§4). A photo or video a batch still has to do ([held]) can't be compressed a second time.
     */
    suspend fun storage(sdk: Int, heicEncoder: Boolean, hdrEncoder: () -> Boolean, held: Set<String>): List<StorageItem> = coroutineScope {
        val excludedDeferred = async(Dispatchers.IO) { index.excludedFolders() }
        val favoritesDeferred = async(Dispatchers.IO) { favorites() }
        val photosDeferred = async(Dispatchers.Default) { index.compressible(sdk, heicEncoder).associate { it.path to savingOf(it) } }
        val videosDeferred = async(Dispatchers.Default) {
            val hdr = hdrEncoder()
            index.compressibleVideos().orEmpty().associate { it.path to savingOf(it, hdr) }
        }
        val itemsDeferred = async(Dispatchers.IO) { index.storageItems() }
        val roots = roots()
        val shown = shownHidden()
        val excluded = excludedDeferred.await()
        val favorites = favoritesDeferred.await()
        val photos = photosDeferred.await()
        val videos = videosDeferred.await()
        val items = itemsDeferred.await()
        withContext(Dispatchers.Default) {
            items
                .filterNot { item -> isExcluded(item.file.path, excluded) || item.file.mediaType !in PHOTOS_AND_VIDEOS && isHidden(item.file.path, roots, shown) }
                .map { item ->
                    val path = item.file.path
                    item.copy(favorite = path in favorites, saving = if (path in held) 0 else photos[path] ?: videos[path] ?: 0)
                }
        }
    }

    /** At "Balanced", or at "Smallest" once compressed at "Balanced": a photo at "Smallest" has no smaller level left (§8). */
    private fun savingOf(photo: CompressibleImage): Long = when (photo.info.marker?.level) {
        CompressionLevel.SMALLEST.id -> 0
        CompressionLevel.BALANCED.id -> photo.saving(CompressionLevel.SMALLEST)
        else -> photo.saving(CompressionLevel.BALANCED)
    }

    /** Under the caps a compression starts with, and only for a video its batch would take (§9). */
    private fun savingOf(video: CompressibleVideo, hdrEncoder: Boolean): Long {
        val taken = video.transfer == HdrTransfer.SDR || video.transfer == HdrTransfer.HLG && hdrEncoder
        return if (taken && video.listed(ResolutionCap.P1080, FrameRateCap.FPS_60)) video.saving(ResolutionCap.P1080, FrameRateCap.FPS_60) else 0
    }

    private suspend fun summaryCacheKey() = SummaryCacheKey(index.filesVersion, index.excludedFolders(), roots(), shownHidden())

    /** The unreviewed audio by source, from one aggregate query. A source with no file is left out. */
    suspend fun audioSummary(): Map<AudioSource, FileCount> = withContext(Dispatchers.Default) {
        val key = summaryCacheKey()
        lastAudioSummary.get()?.takeIf { it.key == key }?.let { return@withContext it.value }
        val result = outsideExcludedAndHidden(index.audioTotals(unreviewedOnly = true), key.excluded, key.roots, key.shownHidden) { it.folder }
            .groupBy { it.source }
            .mapValues { (_, rows) -> FileCount(rows.sumOf { it.count }, rows.sumOf { it.bytes }) }
        lastAudioSummary = SoftReference(CachedSummary(key, result))
        result
    }

    /** Whether a scan has recorded audio: until then the Audio tab says it appears after the next scan. */
    suspend fun hasAudio(): Boolean = index.hasAudio()

    private suspend fun <T> outsideExcludedAndHidden(totals: List<T>, folder: (T) -> String): List<T> = outsideExcludedAndHidden(totals, index.excludedFolders(), roots(), shownHidden(), folder)

    private fun <T> outsideExcludedAndHidden(
        totals: List<T>,
        excluded: List<String>,
        roots: List<String>,
        shown: Set<String>,
        folder: (T) -> String,
    ): List<T> = totals.filterNot { isExcluded("${folder(it)}/", excluded) || isHidden("${folder(it)}/", roots, shown) }

    /** The unreviewed files by kind, from one aggregate query (#597 decision 8). A kind with no file is left out. */
    suspend fun fileSummary(): Map<FileKind, FileCount> = withContext(Dispatchers.Default) {
        val key = summaryCacheKey()
        lastFileSummary.get()?.takeIf { it.key == key }?.let { return@withContext it.value }
        val result = outsideExcludedAndHidden(index.unreviewedFileTotals(), key.excluded, key.roots, key.shownHidden) { it.folder }
            .groupBy { it.kind }
            .mapValues { (_, rows) -> FileCount(rows.sumOf { it.count }, rows.sumOf { it.bytes }) }
        lastFileSummary = SoftReference(CachedSummary(key, result))
        result
    }

    /** The categories that have a file detector, with their candidate count and size, as the Files tab lists them. */
    suspend fun fileCategories(): List<CategorySummary> = fileOverview().categories

    /** The file categories and their union freeable size, each file counted once. */
    suspend fun fileOverview(): Overview = overviewOf(MediaType.FILE, FILE_CATEGORIES)

    /** The same for the Audio tab. */
    suspend fun audioCategories(): List<CategorySummary> = audioOverview().categories

    /** The audio categories and their union freeable size, each file counted once. */
    suspend fun audioOverview(): Overview = overviewOf(MediaType.AUDIO, AUDIO_CATEGORIES)

    private suspend fun overviewOf(mediaType: MediaType, categories: Set<Category>): Overview = withContext(Dispatchers.Default) {
        val byCategory = rankingOf(mediaType).byCategory
        val summaries = categories.map { category ->
            val candidates = byCategory[category].orEmpty()
            CategorySummary(category, candidates.size, bytes = candidates.sumOf { it.image.ref.size })
        }
        val union = categories.flatMap { byCategory[it].orEmpty() }.associate { it.image.ref.path to it.image.ref.size }
        Overview(summaries, union.values.sum())
    }

    /** Whether a scan has recorded a file: until then the Files tab says files appear after the next scan. */
    suspend fun hasFiles(): Boolean = index.hasFiles()

    /** How many candidates of a [mediaType] each category would list at [thresholds], [videoThresholds] and [audioThresholds], which are the ones in use by default. */
    suspend fun counts(
        thresholds: Map<Category, Float> = this.thresholds(),
        videoThresholds: Map<Category, Float> = this.videoThresholds(),
        mediaType: MediaType = MediaType.IMAGE,
        audioThresholds: Map<Category, Float> = this.audioThresholds(),
    ): Map<Category, Int> = withContext(Dispatchers.Default) {
        traceSuspend("Review.counts") {
            val byCategory = rankingOf(mediaType, thresholds, videoThresholds, audioThresholds).byCategory
            Category.entries.associateWith { byCategory[it].orEmpty().of(mediaType).size }
        }
    }

    // Traced here and not in Ranker, whose tests run on the plain JVM, where android.os.Trace is not there.
    private fun rank(
        thresholds: Map<Category, Float>,
        videoThresholds: Map<Category, Float>,
        audioThresholds: Map<Category, Float>,
        images: List<IndexedMedia>,
        excluded: Collection<String>,
        roots: Collection<String>,
        shownHidden: Set<String>,
    ) = trace("Ranker.rank") { Ranker(thresholds, videoThresholds, audioThresholds).rank(images, excluded, roots, shownHidden) }

    /**
     * The version is read before the index, so a read that a write overtakes is kept under the version before the
     * write and not used after it. Excluded folders are writes to the index too, so the version covers them.
     */
    private suspend fun ranking(thresholds: Map<Category, Float> = this.thresholds(), videoThresholds: Map<Category, Float> = this.videoThresholds()): Ranking {
        val version = index.version
        val favorites = favorites()
        val roots = roots()
        val shownHidden = shownHidden()
        val cached = last.get()?.takeIf { it.version == version }
        if (
            cached != null &&
            cached.thresholds == thresholds &&
            cached.videoThresholds == videoThresholds &&
            cached.favorites == favorites &&
            cached.roots == roots &&
            cached.shownHidden == shownHidden
        ) {
            return cached
        }
        val images = cached?.images ?: readImages()
        val excluded = cached?.excluded ?: index.excludedFolders()
        val groups = cached?.takeIf { it.roots == roots && it.shownHidden == shownHidden }?.groups
        return build(version, images, excluded, thresholds, videoThresholds, favorites, roots, shownHidden, groups).also(::store)
    }

    /**
     * The photos' and videos' ranking, or the files' or the audio's own. File and audio rankings are cached by
     * [ImageIndex.filesVersion], excluded folders, thresholds and hidden-folder settings so tab switches and
     * returning to Clean avoid repeating SQLite scans and re-ranking.
     */
    private suspend fun rankingOf(
        mediaType: MediaType,
        thresholds: Map<Category, Float> = if (mediaType in PHOTOS_AND_VIDEOS) this.thresholds() else THRESHOLDS,
        videoThresholds: Map<Category, Float> = if (mediaType in PHOTOS_AND_VIDEOS) this.videoThresholds() else VIDEO_THRESHOLDS,
        audioThresholds: Map<Category, Float> = if (mediaType == MediaType.AUDIO) this.audioThresholds() else AUDIO_THRESHOLDS,
    ): Ranking {
        if (mediaType in PHOTOS_AND_VIDEOS) return ranking(thresholds, videoThresholds)
        val version = index.filesVersion
        val excluded = index.excludedFolders()
        val roots = roots()
        val shownHidden = shownHidden()
        val slot = if (mediaType == MediaType.AUDIO) lastAudio else lastFiles
        val cached = slot.get()?.takeIf { it.version == version }
        if (
            cached != null &&
            cached.excluded == excluded &&
            cached.thresholds == thresholds &&
            cached.audioThresholds == audioThresholds &&
            cached.roots == roots &&
            cached.shownHidden == shownHidden
        ) {
            return cached
        }
        val categories = if (mediaType == MediaType.AUDIO) AUDIO_CATEGORIES else FILE_CATEGORIES
        val images = cached?.images ?: index.flaggedFiles(mediaType, categories)
        val groups = cached?.takeIf { it.excluded == excluded && it.roots == roots && it.shownHidden == shownHidden }?.groups
        val built = build(version, images, excluded, thresholds, videoThresholds, emptySet(), roots, shownHidden, groups, audioThresholds = audioThresholds)
        synchronized(this) {
            val current = if (mediaType == MediaType.AUDIO) lastAudio.get() else lastFiles.get()
            if (built.version >= (current?.version ?: Long.MIN_VALUE)) {
                if (mediaType == MediaType.AUDIO) lastAudio = SoftReference(built) else lastFiles = SoftReference(built)
            }
        }
        return built
    }

    private fun build(
        version: Long,
        images: List<IndexedMedia>,
        excluded: List<String>,
        thresholds: Map<Category, Float>,
        videoThresholds: Map<Category, Float>,
        favorites: Set<String>,
        roots: List<String>,
        shownHidden: Set<String>,
        cachedGroups: Map<Category, GroupMembers>? = null,
        audioThresholds: Map<Category, Float> = AUDIO_THRESHOLDS,
    ): Ranking {
        // A copy, so a caller that changes its map afterwards does not change the key.
        val key = thresholds.toMap()
        val videoKey = videoThresholds.toMap()
        val audioKey = audioThresholds.toMap()
        val groups = cachedGroups ?: GROUP_CATEGORIES.associateWith { groupMembers(it, images, excluded, roots, shownHidden) }
        // The favourite signal is not stored: the gallery can change it any time, and a scan is no reason to wait.
        val protected = if (favorites.isEmpty()) images else images.map { if (it.ref.path in favorites) it.copy(signals = it.signals + FAVORITE_SIGNAL) else it }
        val ranked = Ranker.byCategory(rank(key, videoKey, audioKey, protected, excluded, roots, shownHidden))
        val byCategory = ranked.mapValues { (category, candidates) ->
            val members = groups[category] ?: return@mapValues candidates
            candidates.filterNot { candidate -> candidate.hiddenIn(category, members) }
        }
        return Ranking(version, images, excluded, key, videoKey, audioKey, byCategory, ranked, groups, favorites, roots, shownHidden)
    }

    private fun List<Candidate>.of(mediaType: MediaType) = filter { it.image.ref.mediaType == mediaType }

    /** Whether every group the candidate is in under [category] is hidden. One in no group at all is never hidden. */
    private fun Candidate.hiddenIn(category: Category, members: GroupMembers): Boolean {
        val groups = reasons.filter { it.kind == category }.mapNotNull { it.evidence[GROUP_KEY] }
        return groups.isNotEmpty() && groups.all(members::isHidden)
    }

    /** A slow read from before a write must not replace what a read after it stored. */
    private fun store(ranking: Ranking) = synchronized(this) {
        if (ranking.version >= (last.get()?.version ?: Long.MIN_VALUE)) last = SoftReference(ranking)
    }

    /**
     * The first page of a category: groups in the ranker's order, never split across pages. Groups
     * whose id is in [skipped] are left out, and they are not counted in the remaining candidates.
     * With a date [grouping], the newest date comes first and the ranker's order holds inside each date.
     * With [ReviewOrder.SIZE], the group with the most bytes to trash comes first and the ranker's order breaks a tie.
     */
    suspend fun page(category: Category, skipped: Set<String> = emptySet(), grouping: ReviewOrder = ReviewOrder.OFF, mediaType: MediaType = MediaType.IMAGE): Page = withContext(Dispatchers.Default) {
        traceSuspend("Review.page") {
            val ranking = rankingOf(mediaType)
            // A file or audio category is already largest first, and has no capture date to group by.
            val order = if (mediaType !in PHOTOS_AND_VIDEOS) ReviewOrder.OFF else grouping
            val candidates = ranking.byCategory[category].orEmpty().of(mediaType)
            val (hidden, groups) = (
                if (category in GROUP_CATEGORIES) {
                    val otherCandidates = ranking.ranked.filterKeys { it != category }.values.flatten().map { it.image.ref.path }.toSet()
                    groups(category, candidates, ranking.groups.getValue(category), ranking.favorites, otherCandidates)
                } else {
                    singles(category, candidates, order, ranking.favorites)
                }
                )
                .let { all -> if (order == ReviewOrder.SIZE) all.sortedByDescending { group -> group.images.filter { it.isCandidate }.sumOf { it.image.size } } else all }
                .partition { it.id in skipped }
            // Every page is laid out, to know how many follow the first.
            val pages = mutableListOf<MutableList<ReviewGroup>>()
            var size = 0
            val groupLimit = videoGroupsPerPage(category, mediaType)
            val rows = if (mediaType !in PHOTOS_AND_VIDEOS) FILE_PAGE_SIZE else PAGE_SIZE
            for (group in groups) {
                val last = pages.lastOrNull()
                if (last == null || if (groupLimit != null) last.size >= groupLimit else size + group.images.size > rows) {
                    pages += mutableListOf(group)
                    size = group.images.size
                } else {
                    last += group
                    size += group.images.size
                }
            }
            val skippedCandidates = hidden.sumOf { group -> group.images.count { it.isCandidate } }
            Page(pages.firstOrNull().orEmpty(), candidates.size - skippedCandidates, candidates.size, (pages.size - 1).coerceAtLeast(0))
        }
    }

    /**
     * Moves [toTrash] to the trash and keeps [toKeep]. A file that changed or went missing since
     * its scan stays where it is and in the review: it is listed in [Decision.failed]. One to keep that is
     * gone from disk and from the index is left out. The files and the rows change together even if the
     * caller's scope ends meanwhile, and so do [undo] and [restore].
     */
    suspend fun apply(toTrash: List<MediaRef>, toKeep: List<MediaRef>): Decision = withContext(NonCancellable) {
        // Read first: a file on disk without a row fails here, before any file moves. One that is gone from disk
        // too, deleted in the gallery and then forgotten by a scan, has no entry and is not touched.
        val previous = (toTrash + toKeep).mapNotNull {
            try {
                it.path to PreviousReview(index.reviewState(it.path), index.keptSignals(it.path), index.keptDetectors(it.path))
            } catch (e: NoSuchElementException) {
                if (File(it.path).exists()) throw e
                null
            }
        }.toMap()
        val items = trash.moveToTrash(toTrash.filter { it.path in previous })
        val moved = items.map { it.original }
        val kept = toKeep.filter { it.path in previous }
        moved.forEach { index.setReviewState(it.path, ReviewState.TRASHED) }
        kept.forEach { index.setReviewState(it.path, ReviewState.KEPT) }
        Decision(moved, kept, toTrash - moved.toSet(), previous, items)
    }

    /** Trashes one file the user shared, wherever it was listed. */
    suspend fun trashShared(image: MediaRef): Decision = apply(listOf(image), emptyList()).copy(afterShare = true)

    /**
     * Trashes the marked images of the page, keeps the unselected members that are not candidates
     * elsewhere, and leaves candidates in other categories unreviewed so they can be marked on
     * the page where they are listed.
     */
    suspend fun applyPage(page: Page, marked: Set<String> = emptySet()): Decision = applyPage(page.groups, marked)

    suspend fun applyPage(groups: List<ReviewGroup>, marked: Set<String> = emptySet()): Decision {
        val items = groups.flatMap { it.images }
        val toTrash = items.filter { it.image.path in marked }.map { it.image }
        val toKeep = items.filter { it.image.path !in marked && it.keepable }.map { it.image }
        return apply(toTrash, toKeep)
    }

    /**
     * Puts every image of a decision back as it was before: trashed ones in their folder, and trashed and kept ones in the
     * state and with the kept signals they had, so a keep made for a new signal is undone for that signal too. A kept image the index no longer has is left out: the scan forgot it or changed
     * it, and writing the old size back would reset it. Returns the images that stayed in the trash because
     * their path is taken.
     */
    suspend fun undo(decision: Decision): List<MediaRef> = withContext(NonCancellable) {
        // Restored from the Trash page meanwhile: back in its folder, so it did not stay in the trash.
        val back = withContext(Dispatchers.IO) { decision.items.filter { !it.file.isFile && File(it.original.path).isFile }.map { it.original } }
        // By item, not by path: an equal file trashed at another time stays where it is.
        val restored = trash.restoreItems(decision.items).map { it.item.original }
        restored.forEach {
            index.record(it)
            val before = decision.previous[it.path]
            if (before == null) index.setReviewState(it.path, ReviewState.UNREVIEWED) else index.restoreReviewState(it.path, before.state, before.kept, before.detectors)
        }
        decision.kept.forEach {
            // Trashed since, from Storage or another category, it stays as the trash has it.
            val now = try {
                index.reviewState(it.path)
            } catch (_: NoSuchElementException) {
                null
            }
            if (now != ReviewState.KEPT) return@forEach
            val before = decision.previous[it.path] ?: PreviousReview(ReviewState.UNREVIEWED, emptySet(), emptySet())
            index.restoreReviewState(it.path, before.state, before.kept, before.detectors)
        }
        // One for one: of two equal files, one can come back and the other stay.
        decision.trashed.toMutableList().also { stayed -> (restored + back).forEach(stayed::remove) }
    }

    /**
     * Which of [images] the gallery marks as favourites right now, not when the page was read. A file or audio file is never
     * one, so those alone ask nothing.
     */
    suspend fun favoritesAmong(images: Collection<MediaRef>): Set<String> {
        if (images.none { it.mediaType in PHOTOS_AND_VIDEOS }) return emptySet()
        val favorites = liveFavorites()
        return images.map { it.path }.filterTo(HashSet()) { it in favorites }
    }

    suspend fun trashed(): List<TrashedImage> = trash.trashed()

    /** How many trashed images are older than [retention] at [now]: what the next scan would delete for good. */
    suspend fun expiring(retention: Duration, now: Instant = Instant.now()): Int = trash.trashed().count { it.trashedAt + retention <= now && it.seenAt + retention <= now }

    /**
     * Restoring from the trash is a decision to keep: the image is not suggested again for the same reasons.
     * Returns the images that came back; one whose path is taken stays in the trash. An image with no row
     * in the index, like after a reinstall (the trash survives it, the index does not), gets one, and stays
     * unreviewed: it has no signals yet, so there is nothing to remember it was kept with. A row that was not
     * trashed belonged to the compressed copy that took the original's path: it keeps its state, and the kept
     * signals of the original it still holds (docs/design.md §9).
     */
    suspend fun restore(images: List<MediaRef>): List<MediaRef> = withContext(NonCancellable) {
        val copies = runCatching { trash.trashed().associate { it.original to it.compressedCopy } }.getOrDefault(emptyMap())
        val before = images.associate { it.path to runCatching { index.reviewState(it.path) }.getOrNull() }
        val copyBefore = images.mapNotNull { copies[it]?.takeIf { c -> c.path != it.path } }
            .associate { it.path to runCatching { index.reviewState(it.path) }.getOrNull() }
        val restored = trash.restore(images)
        restored.forEach {
            val copy = copies[it]?.takeIf { c -> c.path != it.path }
            if (copy != null) runCatching { index.setReviewState(copy.path, ReviewState.TRASHED) }
            val fresh = index.record(it)
            // The row lost what the scan read from the file that was there, such as a compressed copy: the compress page lists the original again at once.
            if (fresh && it.mediaType in PHOTOS_AND_VIDEOS) runCatching { showBeforeScan(index, it.path) }
            val state = before[it.path] ?: copy?.let { c -> copyBefore[c.path] }
            if (fresh && state != null && state != ReviewState.TRASHED) {
                if (before[it.path] == null) index.setReviewState(it.path, state)
                return@forEach
            }
            index.setReviewState(it.path, if (fresh) ReviewState.UNREVIEWED else ReviewState.KEPT)
        }
        restored
    }

    /**
     * Restores exact trash [items] and records what came back so [undoRestore] can put them back with their old
     * trash dates (docs/design.md §9). Items whose original path is occupied stay in the trash and appear in
     * [RestoreDecision.failed].
     */
    suspend fun restoreItems(items: List<TrashedImage>): RestoreDecision = withContext(NonCancellable) {
        val paths = items.flatMap { listOfNotNull(it.original.path, it.compressedCopy?.path) }.distinct()
        val previous = paths.mapNotNull { path ->
            runCatching {
                path to PreviousReview(index.reviewState(path), index.keptSignals(path), index.keptDetectors(path))
            }.getOrNull()
        }.toMap()
        val restored = trash.restoreItems(items)
        restored.forEach { entry ->
            val original = entry.item.original
            val copy = entry.item.compressedCopy?.takeIf { it.path != original.path }
            if (copy != null && entry.displacedCopy != null) {
                runCatching { index.setReviewState(copy.path, ReviewState.TRASHED) }
            }
            val fresh = index.record(original)
            if (fresh && original.mediaType in PHOTOS_AND_VIDEOS) runCatching { showBeforeScan(index, original.path) }
            val state = previous[original.path]?.state ?: copy?.let { previous[it.path]?.state }
            if (fresh && state != null && state != ReviewState.TRASHED) {
                if (previous[original.path] == null) index.setReviewState(original.path, state)
                return@forEach
            }
            index.setReviewState(original.path, if (fresh) ReviewState.UNREVIEWED else ReviewState.KEPT)
        }
        val restoredFiles = restored.mapTo(HashSet()) { it.item.file.path }
        val failed = items.filter { it.file.path !in restoredFiles }
        RestoreDecision(restored, failed, previous)
    }

    /**
     * Undoes a restore by moving [RestoreDecision.restored] back to the trash while keeping their original trash dates,
     * putting back only copies displaced by that restore, and restoring index rows to their previous state.
     */
    suspend fun undoRestore(decision: RestoreDecision): List<TrashedImage> = withContext(NonCancellable) {
        if (decision.restored.isEmpty()) return@withContext emptyList()
        val moved = trash.undoRestoreItems(decision.restored)
        val movedCounts = moved.groupingBy { it.original }.eachCount().toMutableMap()
        val failed = mutableListOf<TrashedImage>()
        for (entry in decision.restored) {
            val original = entry.item.original
            val left = movedCounts[original] ?: 0
            if (left > 0) {
                movedCounts[original] = left - 1
                val displaced = entry.displacedCopy?.original
                if (displaced != null && displaced.path == original.path) {
                    // Same-path compression copy is back on disk: record its size/mtime and restore its previous state.
                    index.record(displaced)
                    if (displaced.mediaType in PHOTOS_AND_VIDEOS) runCatching { showBeforeScan(index, displaced.path) }
                    val before = decision.previous[displaced.path]
                    if (before != null) {
                        index.restoreReviewState(displaced.path, before.state, before.kept, before.detectors)
                    } else {
                        index.setReviewState(displaced.path, ReviewState.UNREVIEWED)
                    }
                } else {
                    val before = decision.previous[original.path]
                    if (before != null) {
                        index.restoreReviewState(original.path, before.state, before.kept, before.detectors)
                    } else {
                        index.setReviewState(original.path, ReviewState.TRASHED)
                    }
                    if (displaced != null) {
                        // Cross-path compression copy (e.g. PNG -> WebP) is back on disk: restore its row and state.
                        index.record(displaced)
                        if (displaced.mediaType in PHOTOS_AND_VIDEOS) runCatching { showBeforeScan(index, displaced.path) }
                        val copyBefore = decision.previous[displaced.path]
                        if (copyBefore != null) {
                            index.restoreReviewState(displaced.path, copyBefore.state, copyBefore.kept, copyBefore.detectors)
                        } else {
                            index.setReviewState(displaced.path, ReviewState.UNREVIEWED)
                        }
                    }
                }
            } else {
                failed += entry.item
            }
        }
        failed
    }

    /** Which of [items] are still in the trash: a restore or a delete may have taken some since. */
    suspend fun stillTrashed(items: List<TrashedImage>): List<TrashedImage> = withContext(Dispatchers.IO) { items.filter { it.file.isFile } }

    /** Deletes exactly [items] from the trash for good, never another item with an equal original, and forgets their rows as [purge] does. Returns the originals deleted. */
    suspend fun purgeItems(items: List<TrashedImage>): List<MediaRef> {
        val deleted = trash.purgeItems(items.map { it.file })
        index.forgetTrashed(trash.unheldPaths(deleted))
        return deleted
    }

    /** Deletes images from the trash for good, and from the index with them. An image the trash could not delete keeps its row, and so does a new file now at its path. Returns the ones deleted. */
    suspend fun purge(images: List<MediaRef>): List<MediaRef> {
        val deleted = trash.purge(images)
        index.forgetTrashed(trash.unheldPaths(deleted))
        return deleted
    }

    /**
     * Never suggests the folder of [image] again, subfolders included, and returns the folder. Its
     * images stay in the index with their signals, so removing the exclusion needs no new scan.
     */
    suspend fun excludeFolderOf(image: MediaRef): String = File(image.path).parent!!.also { excludeFolder(it) }

    suspend fun excludeFolder(folder: String) = index.excludeFolder(folder)

    suspend fun removeExcludedFolder(folder: String) = index.removeExcludedFolder(folder)

    /** Images and videos neither in the trash nor in an excluded folder, for the storage map (§6.3, §8). */
    suspend fun notTrashedMedia(): List<MediaRef> {
        val excluded = index.excludedFolders()
        return index.notTrashedMedia().filterNot { isExcluded(it.path, excluded) }
    }

    /** Files neither in the trash, in an excluded folder nor in a hidden app folder (docs/design.md §4, §6.3). */
    suspend fun notTrashedFiles(): List<MediaRef> {
        val excluded = index.excludedFolders()
        val roots = roots()
        val shown = shownHidden()
        return index.notTrashedFiles().filterNot { isExcluded(it.path, excluded) || isHidden(it.path, roots, shown) }
    }

    /** The files the storage map counts, by folder and kind: neither in the trash, in an excluded folder nor in a hidden app folder (docs/design.md §8). */
    suspend fun visibleFileTotals(): List<FileTotal> = outsideExcludedAndHidden(index.fileTotals()) { it.folder }

    /** The audio the storage map counts, as [visibleFileTotals] does the files. */
    suspend fun visibleAudioTotals(): List<AudioTotal> = outsideExcludedAndHidden(index.audioTotals()) { it.folder }

    /** Every file not in the trash, excluded and hidden folders included, and how many of them sit in a hidden app folder, for Settings (docs/design.md §8). */
    suspend fun indexedFiles(): IndexedFiles = indexed(index.fileTotals().map { FolderSize(it.folder, it.count, it.bytes) })

    /** The same for the audio. */
    suspend fun indexedAudio(): IndexedFiles = indexed(index.audioTotals().map { FolderSize(it.folder, it.count, it.bytes) })

    private fun indexed(totals: List<FolderSize>): IndexedFiles {
        val roots = roots()
        val shown = shownHidden()
        return IndexedFiles(totals.sumOf { it.count }, totals.sumOf { it.bytes }, totals.filter { isHidden("${it.folder}/", roots, shown) }.sumOf { it.count })
    }

    /** Non-trashed files and audio matching each preset hidden-folder rule, for Settings (docs/design.md §8). */
    suspend fun hiddenFolderSummaries(): List<HiddenFolderSummary> = hiddenFolderSummariesFromTotals(index.filesAndAudioFolderTotals(), roots())

    private suspend fun singles(category: Category, candidates: List<Candidate>, grouping: ReviewOrder, favorites: Set<String>): List<ReviewGroup> {
        val groups = candidates.map {
            ReviewGroup(it.image.ref.path, listOf(ReviewItem(it.image.ref, suggestTrash = true, isCandidate = true, score = score(it, category), reasons = it.reasons, isFavorite = it.image.ref.path in favorites, unreadable = it.image.unreadable, durationMs = it.image.durationMs, pixels = it.image.pixels)))
        }
        if (!grouping.byDate) return groups
        val capturedAt = index.capturedAt()
        val zone = zone()
        val firstDay = firstDayOfWeek()
        return groups
            .map { it.copy(date = grouping.start(imageDate(it.images.single().image, capturedAt[it.id], zone), firstDay)) }
            .sortedByDescending { it.date } // stable: the ranker's order holds inside a date
    }

    /** Members in an [excluded] folder, hidden app folder (for files and audio) or stickers are left out: the review never lists, trashes or keeps them here. */
    private fun groupMembers(
        category: Category,
        images: List<IndexedMedia>,
        excluded: List<String>,
        roots: List<String>,
        shownHidden: Set<String>,
    ): GroupMembers {
        val members = mutableMapOf<String, MutableList<Pair<IndexedMedia, Role>>>()
        val withExcludedCopy = mutableSetOf<String>()
        val withTrashedBestCopy = mutableSetOf<String>()
        val hasNonTrashedBest = mutableSetOf<String>()
        val withStickerBestCopy = mutableSetOf<String>()
        val withHiddenBestCopy = mutableSetOf<String>()
        val excludedBest = mutableMapOf<String, String>()
        for (image in images) {
            val inHiddenFolder = image.ref.mediaType !in PHOTOS_AND_VIDEOS && isHidden(image.ref.path, roots, shownHidden)
            val isExcluded = isExcluded(image.ref.path, excluded)
            for (signal in image.signals) {
                if (signal.kind != category) continue
                val group = signal.evidence[GROUP_KEY] ?: continue
                val role = Role.entries.firstOrNull { it.value == signal.evidence[ROLE_KEY] } ?: continue
                if (image.reviewState == ReviewState.TRASHED) {
                    if (role == Role.BEST) withTrashedBestCopy += group
                    continue
                }
                if (inHiddenFolder) {
                    if (role == Role.BEST) withHiddenBestCopy += group
                    continue
                }
                if (isExcluded) {
                    withExcludedCopy += group
                    if (role == Role.BEST) {
                        hasNonTrashedBest += group
                        excludedBest[group] = image.ref.path
                    }
                    continue
                }
                // Every scanned image has a sticker score, 0 outside sticker folders: only a passing one makes a sticker.
                if (image.signals.any { it.kind == Category.STICKER && it.score >= THRESHOLDS.getValue(Category.STICKER) }) {
                    if (role == Role.BEST) withStickerBestCopy += group
                    continue
                }
                if (role == Role.BEST) {
                    hasNonTrashedBest += group
                }
                members.getOrPut(group) { mutableListOf() } += image to role
            }
        }
        return GroupMembers(members, withExcludedCopy, withTrashedBestCopy, hasNonTrashedBest, withStickerBestCopy, withHiddenBestCopy, excludedBest)
    }

    private fun groups(
        category: Category,
        candidates: List<Candidate>,
        groupMembers: GroupMembers,
        favorites: Set<String>,
        otherCandidates: Set<String> = emptySet(),
    ): List<ReviewGroup> {
        val order = LinkedHashSet<String>()
        val candidateScores = mutableMapOf<String, Float>()
        val candidateReasons = mutableMapOf<String, List<Signal>>()
        for (candidate in candidates) {
            for (signal in candidate.reasons.filter { it.kind == category }) {
                signal.evidence[GROUP_KEY]?.let(order::add)
            }
            candidateScores[candidate.image.ref.path] = score(candidate, category)
            candidateReasons[candidate.image.ref.path] = candidate.reasons
        }
        return order.map { group ->
            val hasBest = group in groupMembers.hasNonTrashedBest
            val items = groupMembers.members[group].orEmpty().map { (image, role) ->
                val best = role == Role.BEST
                ReviewItem(
                    image = image.ref,
                    suggestTrash = hasBest && !best && image.ref.path in candidateScores,
                    isCandidate = image.ref.path in candidateScores,
                    isBest = best,
                    score = candidateScores[image.ref.path] ?: 0f,
                    reasons = candidateReasons[image.ref.path] ?: image.signals.filter { it.kind == category },
                    keepable = image.ref.path !in otherCandidates,
                    isFavorite = image.ref.path in favorites,
                    unreadable = image.unreadable,
                    durationMs = image.durationMs,
                    pixels = image.pixels,
                )
            }
            ReviewGroup(
                id = group,
                images = items.sortedByDescending { it.isBest },
                hasExcludedCopy = group in groupMembers.withExcludedCopy,
                hasTrashedBestCopy = !hasBest && group in groupMembers.withTrashedBestCopy,
                hasHiddenBestCopy = !hasBest && group in groupMembers.withHiddenBestCopy,
                excludedBest = groupMembers.excludedBest[group],
            )
        }
    }

    private fun score(candidate: Candidate, category: Category) = candidate.reasons.filter { it.kind == category }.maxOf { it.score }
}
