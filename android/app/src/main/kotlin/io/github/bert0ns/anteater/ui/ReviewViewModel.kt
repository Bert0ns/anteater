package io.github.bert0ns.anteater.ui

import android.app.Application
import android.util.Log
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.diagnostics.diagnosticReport
import io.github.bert0ns.anteater.diagnostics.processExits
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.folders.AudioSource
import io.github.bert0ns.anteater.folders.HiddenFolderSummary
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.PHOTOS_AND_VIDEOS
import io.github.bert0ns.anteater.pipeline.Coverage
import io.github.bert0ns.anteater.pipeline.Indexing
import io.github.bert0ns.anteater.pipeline.ScanReport
import io.github.bert0ns.anteater.pipeline.coverage
import io.github.bert0ns.anteater.ranker.AUDIO_THRESHOLDS
import io.github.bert0ns.anteater.ranker.Preset
import io.github.bert0ns.anteater.ranker.THRESHOLDS
import io.github.bert0ns.anteater.ranker.VIDEO_THRESHOLDS
import io.github.bert0ns.anteater.review.AudioItem
import io.github.bert0ns.anteater.review.CategorySummary
import io.github.bert0ns.anteater.review.Decision
import io.github.bert0ns.anteater.review.FILE_PAGE_SIZE
import io.github.bert0ns.anteater.review.FileCount
import io.github.bert0ns.anteater.review.FileItem
import io.github.bert0ns.anteater.review.Overview
import io.github.bert0ns.anteater.review.Page
import io.github.bert0ns.anteater.review.RestoreDecision
import io.github.bert0ns.anteater.review.Review
import io.github.bert0ns.anteater.review.ReviewGroup
import io.github.bert0ns.anteater.review.ReviewOrder
import io.github.bert0ns.anteater.review.VideoItem
import io.github.bert0ns.anteater.sources.FavoriteRequests
import io.github.bert0ns.anteater.sources.FavoriteResult
import io.github.bert0ns.anteater.sources.favoritePaths
import io.github.bert0ns.anteater.storageRoots
import io.github.bert0ns.anteater.tracing.traceSuspend
import io.github.bert0ns.anteater.trash.Freed
import io.github.bert0ns.anteater.trash.TrashRetention
import io.github.bert0ns.anteater.trash.TrashedImage
import io.github.bert0ns.anteater.trash.awayFromItsVolume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.WeekFields

private const val TAG = "review"

/** The top-level places of the navigation bar, in the order it shows them. */
enum class Destination { Clean, Compress, Settings }

sealed interface Screen {
    data object Home : Screen
    data object Compress : Screen

    /** The review of one category, over the photos (the Photos tab) or the videos (the Videos tab). */
    data class Category(val category: io.github.bert0ns.anteater.model.Category, val mediaType: MediaType = MediaType.IMAGE) : Screen

    /** The trash belongs to the destination it was opened [from], which Back returns to. */
    data class Trash(val from: Destination) : Screen
    data object Settings : Screen
    data object StorageMap : Screen

    /** "Organize Downloads" (docs/design.md §8), opened [from] Settings or the Files tab of Clean, which Back returns to. */
    data class OrganizeDownloads(val from: Destination) : Screen
    data object Thresholds : Screen
    data object Licenses : Screen

    /** The diagnostic report (docs/design.md §8), opened from Settings. */
    data object Diagnostics : Screen

    /** The history of freed space (docs/design.md §8), opened from Settings. */
    data object SpaceFreed : Screen

    /** "Largest videos" (docs/design.md §6.5, §8), opened from the Videos tab of Clean. */
    data object Videos : Screen

    /** "Largest files" (docs/design.md §6.7, §8), opened from the Files tab of Clean. */
    data object Files : Screen

    /** "Largest audio" (docs/design.md §6.8, §8), opened from the Audio tab of Clean. */
    data object Audio : Screen
}

/** The destination of the bar that this screen belongs to, and the one it goes back to. */
val Screen.destination: Destination
    get() = when (this) {
        Screen.Home, is Screen.Category, Screen.Videos, Screen.Files, Screen.Audio -> Destination.Clean
        is Screen.Trash -> from
        is Screen.OrganizeDownloads -> from
        Screen.Compress -> Destination.Compress
        Screen.Settings, Screen.Thresholds, Screen.StorageMap, Screen.SpaceFreed, Screen.Licenses, Screen.Diagnostics -> Destination.Settings
    }

/** A full screen view covers the navigation bar. */
val Screen.coversNavigation: Boolean get() = this is Screen.Category || this == Screen.Videos || this == Screen.Files || this == Screen.Audio || this is Screen.Trash || this == Screen.Thresholds || this == Screen.StorageMap || this is Screen.OrganizeDownloads || this == Screen.SpaceFreed || this == Screen.Licenses || this == Screen.Diagnostics

/** What the "Free now" dialog deletes: the trash items [decision] made that are still in the trash. */
data class FreeNow(val decision: Decision, val items: List<TrashedImage>)

/** A lower retention that would purge [expiring] trashed images at the next scan, waiting for the user's confirmation. */
data class RetentionChange(val days: Int, val expiring: Int)

data class ReviewState(
    val screen: Screen = Screen.Home,
    val categories: List<CategorySummary> = emptyList(),
    /** What all the candidates can free, each image counted once. */
    val freeableBytes: Long = 0,
    /** Nothing is indexed yet, so the home screen points to "Scan now". */
    val indexEmpty: Boolean = false,
    /** The tab of Clean the home shows, the one used last. */
    val cleanTab: CleanTab = CleanTab.PHOTOS,
    /** "Largest videos": every video not reviewed, largest first. Read with the home and again when the page opens. */
    val videos: List<VideoItem> = emptyList(),
    /** The categories with a video detector and their figures, the rows of the Videos tab. */
    val videoCategories: List<CategorySummary> = emptyList(),
    /** "Scan videos" has started once, so a category of the Videos tab that is empty is empty and does not wait for it. */
    val videoScanRan: Boolean = false,
    /** The index holds a video, reviewed or not: before that, the Videos tab says videos appear after the next scan. */
    val videosIndexed: Boolean = false,
    /** The videos the video steps have not read yet, which the Videos tab says wait for "Scan videos". */
    val videosWaiting: Int = 0,
    /** Paths of the videos selected on "Largest videos". Nothing is selected for the user. */
    val videoSelected: Set<String> = emptySet(),
    /**
     * What "Largest files" holds by kind. Read when the Files tab shows and after a scan or a change on it, never by the
     * reload of the other tabs, which do not read file rows (#597 decision 8).
     */
    val fileSummary: Map<FileKind, FileCount> = emptyMap(),
    /** The categories of the Files tab, read with [fileSummary]. */
    val fileCategories: List<CategorySummary> = emptyList(),
    /** The index holds a file, reviewed or not: before that, the Files tab says files appear after the next scan. */
    val filesIndexed: Boolean = false,
    /** The page of "Largest files" that shows, under [fileKind]. */
    val files: List<FileItem> = emptyList(),
    val filePage: Int = 0,
    /** The kind chip of "Largest files", null for All. It goes back to All each time the list opens. */
    val fileKind: FileKind? = null,
    /** Paths of the files selected on "Largest files". Nothing is selected for the user. */
    val fileSelected: Set<String> = emptySet(),
    /** What "Largest audio" holds by source, read as [fileSummary] is, for the Audio tab. */
    val audioSummary: Map<AudioSource, FileCount> = emptyMap(),
    /** The categories of the Audio tab, read with [audioSummary]. */
    val audioCategories: List<CategorySummary> = emptyList(),
    /** The index holds audio, reviewed or not: before that, the Audio tab says it appears after the next scan. */
    val audioIndexed: Boolean = false,
    /** The page of "Largest audio" that shows, under [audioSource] and in [audioOrder]. */
    val audio: List<AudioItem> = emptyList(),
    /** The last file of each page before the one that shows: a page is read from there, not from the top. */
    val audioStarts: List<AudioItem> = emptyList(),
    /** The source chip of "Largest audio", null for All. It goes back to All each time the list opens. */
    val audioSource: AudioSource? = null,
    /** By size, or under a day, week or month. Remembered. */
    val audioOrder: ReviewOrder = ReviewOrder.SIZE,
    /** Paths of the audio selected on "Largest audio". Nothing is selected for the user. */
    val audioSelected: Set<String> = emptySet(),
    val page: List<ReviewGroup> = emptyList(),
    /** Candidates the open category has left, the page included. */
    val remaining: Int = 0,
    /** The same with the skipped ones. */
    val categoryLeft: Int = 0,
    /** How many pages follow the one on screen. */
    val pagesAfter: Int = 0,
    /** Pages applied or skipped since the category was opened. */
    val pagesDone: Int = 0,
    /** Candidates the applied pages took out of the category since it was opened, and what the last one took, for its Undo. */
    val handled: Int = 0,
    val lastHandled: Int = 0,
    /** Paths marked for the trash on the current page. */
    val marked: Set<String> = emptySet(),
    val trashed: List<TrashedImage> = emptyList(),
    /** Trashed items grouped by day in [trashZone], computed off the main thread when the list or day/zone changes. */
    val trashDays: List<TrashDay> = emptyList(),
    val trashExpiry: EarliestExpiry? = null,
    val trashNow: Instant = Instant.now(),
    val trashToday: LocalDate = LocalDate.now(),
    val trashZone: ZoneId = ZoneId.systemDefault(),
    /** Trash items selected on the trash screen, by their file in the trash: an original and its compressed copy share a path. */
    val selected: Set<String> = emptySet(),
    /** The day open in the trash, or null when the user has not opened a day yet. */
    val trashDay: LocalDate? = null,
    /** The active type tab inside the open day of the trash. */
    val trashTab: TrashDayTab = TrashDayTab.ALL,
    /** The last restore from the trash, until the user undoes it or the snackbar goes. */
    val lastRestore: RestoreDecision? = null,
    /** How many files failed to delete for good from the trash, until the snackbar goes. */
    val deleteFailedCount: Int = 0,
    /** How many restored files could not be moved back to the trash on Undo, until the snackbar goes. */
    val undoRestoreFailedCount: Int = 0,
    /** Whether the open Fold's side panel is folded to its 72 dp strip; shared across all pages. */
    val panelFolded: Boolean = false,
    /** The last applied page, until the user undoes it or moves on. */
    val lastDecision: Decision? = null,
    /** The confirmations made since the category was opened, which the Undo of its end page joins. */
    val visit: List<Decision> = emptyList(),
    /** The page at the end of a category, shown in place of an empty review page, or while [holdEnd]. */
    val end: CategoryEnd? = null,
    /** An Undo of the category left files in the trash: the end page stays, to try again, though files came back to review. */
    val holdEnd: Boolean = false,
    /** The "Free now" dialog of [lastDecision], with the trash items of that page still in the trash, while it asks. */
    val freeNow: FreeNow? = null,
    /** Ids of the groups skipped in the open category. They stay unreviewed and return when it is reopened. */
    val skipped: Set<String> = emptySet(),
    /** How many pages were applied or undone: the review goes to the top of the next one when it changes. */
    val pageTurn: Int = 0,
    val loading: Boolean = false,
    val storageMap: List<Folder> = emptyList(),
    val retentionDays: Int = TrashRetention.DEFAULT_DAYS,
    val pendingRetention: RetentionChange? = null,
    val hapticsEnabled: Boolean = true,
    /** The switch in Settings that lets the night pass analyse images. */
    val imagesAtNight: Boolean = true,
    /** The switch in Settings that lets the night pass analyse videos once "Scan videos" has run. */
    val videosAtNight: Boolean = true,
    /** How the open category is grouped by date or sorted by size. Off until the user picks one. */
    val reviewOrder: ReviewOrder = ReviewOrder.OFF,
    /** Folders the user asked never to be suggested again, shown in settings. */
    val excludedFolders: List<String> = emptyList(),
    /** Preset hidden-folder rules that match files on the phone, shown in settings under excluded folders. */
    val hiddenFolders: List<HiddenFolderSummary> = emptyList(),
    /** Hidden-folder rule ids the user turned off, so their files show. */
    val shownHiddenFolders: Set<String> = emptySet(),
    /** Embeddings stored in the index, shown in settings. */
    val embeddingCount: Int = 0,
    /** What Anteater takes on the phone, shown in settings. */
    val storage: StorageUse? = null,
    /** The history of freed space, read for Settings and its own screen. Null until read. */
    val spaceFreed: List<Freed>? = null,
    /** What each detector analysed out of the images that need it, and the last finished scan, shown in settings. */
    val coverage: List<Coverage>? = null,
    val lastScan: ScanReport? = null,
    val lastScanFailed: Boolean = false,
    /** The thresholds in use, and how many candidates each category lists at them and at the defaults. */
    val thresholds: Map<Category, Float> = THRESHOLDS,
    val thresholdCounts: Map<Category, Int> = emptyMap(),
    val defaultCounts: Map<Category, Int> = emptyMap(),
    /** The same for the videos, in the "Videos" section of the thresholds screen: only the categories whose video score is graded. */
    val videoThresholds: Map<Category, Float> = VIDEO_THRESHOLDS,
    val videoThresholdCounts: Map<Category, Int> = emptyMap(),
    val videoDefaultCounts: Map<Category, Int> = emptyMap(),
    val audioThresholds: Map<Category, Float> = AUDIO_THRESHOLDS,
    val audioThresholdCounts: Map<Category, Int> = emptyMap(),
    val audioDefaultCounts: Map<Category, Int> = emptyMap(),
    /** The folder the user just excluded, until they undo it or move on. */
    val lastExclusion: String? = null,
    /** Images a restore or an undo left in the trash because a file has their path, until the snackbar goes. */
    val stayedInTrash: List<MediaRef> = emptyList(),
    /** Those of [stayedInTrash] the trash refused because their path is on another volume than its own, which needs its own reason. */
    val stayedElsewhere: List<MediaRef> = emptyList(),
    /** The last change failed and the screen is as it was, until the snackbar goes. */
    val changeFailed: Boolean = false,
    /** An apply showed the page again because an image on it became a favourite meanwhile, until the snackbar goes. */
    val favoriteAppeared: Boolean = false,
    /** A favourite shared with "Move to trash after sharing" on, while its dialog asks. */
    val sharedFavorite: MediaRef? = null,
    /** Counts the trashes after a share and their undos, which change files the Compress page lists. */
    val shareChanges: Int = 0,
    /** The diagnostic report as its screen shows it. */
    val diagnostics: String = "",
) {
    val audioPage: Int get() = audioStarts.size

    /** The number of the review page on screen, from 1, out of [pageCount]. */
    val pageNumber: Int get() = pagesDone + 1
    val pageCount: Int get() = pageNumber + pagesAfter

    /** What the category held when it was opened, or holds now: the figure of the review header. */
    val categoryTotal: Int get() = handled + categoryLeft
}

class ReviewViewModel @JvmOverloads constructor(
    application: Application,
    private val review: Review = (application as AnteaterApp).let {
        Review(
            it.index,
            it.trash,
            thresholds = { it.thresholds.values },
            videoThresholds = { it.thresholds.videoValues },
            audioThresholds = { it.thresholds.audioValues },
            favorites = { favoritePaths(it.contentResolver) },
            // The locale the screen formats its date labels with (LocalConfiguration), so a week and its label agree.
            firstDayOfWeek = { WeekFields.of(it.resources.configuration.locales[0]).firstDayOfWeek },
            roots = { storageRoots(it) },
            shownHidden = { it.hiddenFolders.shown },
        )
    },
    /**
     * Asks the user to mark the image at the path as a favourite, or to take the mark off. True once they agreed.
     * A file that left MediaStore since the heart was offered gets a toast with the reason (#524), as a tap on the dimmed heart does.
     */
    private val askFavorite: suspend (path: String, favorite: Boolean) -> Boolean = { path, favorite ->
        val result = FavoriteRequests.set(application.contentResolver, path, favorite)
        if (result == FavoriteResult.NOT_IN_GALLERY) {
            withContext(Dispatchers.Main) { Toast.makeText(application, R.string.favorite_off_not_in_gallery, Toast.LENGTH_SHORT).show() }
        }
        result == FavoriteResult.GRANTED
    },
) : AndroidViewModel(application) {
    private val app = application as AnteaterApp

    /** What each category sent to the trash while the app was open, which the end of a type lists. */
    private val trashedByCategory = mutableMapOf<Screen.Category, List<TrashedImage>>()
    private val mutableState = MutableStateFlow(ReviewState())
    private val changes = Mutex()
    val state: StateFlow<ReviewState> = mutableState.asStateFlow()

    /** "Move to trash after sharing". Here, so a recreation of the activity behind the other app does not lose the share. */
    val shareThenTrash = ShareThenTrash(application, { app.index.media(it) }, ::sharedAndBack)

    override fun onCleared() = shareThenTrash.release()

    init {
        // The first read of the preferences can block, so it stays off the main thread.
        load {
            withContext(Dispatchers.IO) {
                it.copy(
                    retentionDays = app.trashRetention.days,
                    hapticsEnabled = app.haptics.enabled,
                    imagesAtNight = app.imageScans.atNight,
                    videosAtNight = app.videoScans.atNight,
                    cleanTab = app.cleanTab.tab,
                    panelFolded = app.panel.folded,
                    shownHiddenFolders = app.hiddenFolders.shown,
                )
            }
        }
        // With the daily scan off, the app start empties the expired trash (docs/design.md §4). Here, not in the activity,
        // so a rotation does not start it again.
        viewModelScope.launch(Dispatchers.IO) { Indexing.purgeWithoutDaily(app) }
    }

    /**
     * A newer refresh replaces an older one that still waits. One that already runs cannot stop inside
     * the ranking: it finishes and its result is dropped, so only the latest read of the index counts.
     */
    fun refresh() {
        refreshJob?.cancel()
        refreshJob = load {
            val lastScan = withContext(Dispatchers.IO) { app.lastScan.report }
            it.copy(indexEmpty = photosUnscanned(lastScan), lastScan = lastScan).withOverviews(review.overviews()).withVideos().withFileSummary().withAudioSummary()
        }
    }

    private var refreshJob: Job? = null

    /** The home loads itself when it comes up, which is what granting access does, so only another screen needs this. */
    fun refreshAfterAccessGranted() {
        if (state.value.screen != Screen.Home) refresh()
    }

    fun open(category: Category, mediaType: MediaType = MediaType.IMAGE) = load { it.opened(category, mediaType) }

    /** The end page's way to the next category. [turn] is the page it was on, so a second tap opens nothing. */
    fun openNext(turn: Int, category: Category) = load { state ->
        val mediaType = (state.screen as? Screen.Category)?.mediaType ?: return@load state
        if (state.pageTurn != turn) state else state.opened(category, mediaType).copy(pageTurn = turn + 1)
    }

    private suspend fun ReviewState.opened(category: Category, mediaType: MediaType): ReviewState {
        val grouping = app.reviewOrder[category]
        return copy(screen = Screen.Category(category, mediaType), lastDecision = null, lastExclusion = null, skipped = emptySet(), reviewOrder = grouping, pagesDone = 0, handled = 0, lastHandled = 0, visit = emptyList(), end = null, holdEnd = false)
            .showing(pageFor(category, this, skipped = emptySet(), grouping = grouping, mediaType = mediaType))
    }

    /** Leaves the end page for Clean, on [tab]. */
    fun leaveEnd(tab: CleanTab) = load {
        app.cleanTab.tab = tab
        it.copy(cleanTab = tab).home()
    }

    /** Shows the files an Undo brought back, where others stayed in the trash. */
    fun reviewAgain() = load { if (it.holdEnd) it.copy(holdEnd = false, pageTurn = it.pageTurn + 1) else it }

    /**
     * Brings back every file the category sent to the trash since it was opened, on all its pages, through the trash.
     * Those restored or deleted for good in the meantime are left out. The ones that cannot come back stay in the trash
     * and on the end page, to try again. [turn] is the page the button was on, so a second tap does nothing.
     */
    fun undoCategory(turn: Int) = load { state ->
        val category = (state.screen as? Screen.Category)?.category ?: return@load state
        if (state.end == null || state.pageTurn != turn) return@load state
        val items = review.stillTrashed(state.visit.flatMap { it.items })
        if (items.isEmpty()) return@load state
        val decision = joined(state.visit, items)
        val stayed = review.undo(decision)
        val left = review.stillTrashed(items)
        val remainder = decision.copy(trashed = left.map { it.original }, kept = emptyList(), items = left)
        state.copy(
            visit = if (left.isEmpty()) emptyList() else listOf(remainder),
            holdEnd = left.isNotEmpty(),
            lastDecision = null,
            freeNow = null,
            stayedInTrash = stayed,
            stayedElsewhere = elsewhere(items, stayed),
            skipped = emptySet(),
            pageTurn = turn + 1,
            pagesDone = 0,
            handled = 0,
            lastHandled = 0,
        ).showing(pageFor(category, state, skipped = emptySet()))
    }

    /** The tab Clean opens on from now on, and shows now. */
    fun selectCleanTab(tab: CleanTab) {
        app.cleanTab.tab = tab
        if (tab == CleanTab.FILES || tab == CleanTab.AUDIO) load { it.copy(cleanTab = tab).withFileSummary().withAudioSummary() } else queue { it.copy(cleanTab = tab) }
    }

    /** Opens "Largest files" on All, read again, with nothing selected for the user (docs/design.md §8). */
    fun openFiles() = load {
        it.copy(screen = Screen.Files, lastDecision = null, lastExclusion = null, fileKind = null, filePage = 0, fileSelected = emptySet()).withFiles()
    }

    /** Shows the files of [kind], or all of them, from the first page. The selection keeps only the files still listed. */
    fun setFileKind(kind: FileKind?) = load { if (kind == it.fileKind) it else it.copy(fileKind = kind, filePage = 0).withFiles() }

    /** A page is applied as a whole, as a category's: the selection keeps only the files on the new page. */
    fun showFilePage(page: Int) = load { it.copy(filePage = page).withFiles() }

    /** A file that left the list while the tap waited for a change has no selection to flip. */
    fun toggleFile(path: String) = queue {
        if (it.files.none { item -> item.file.path == path }) return@queue it
        it.copy(fileSelected = if (path in it.fileSelected) it.fileSelected - path else it.fileSelected + path)
    }

    /** Trashes the files in [paths], or keeps them: the selection the user saw, as on "Largest videos". Files have no favourites. */
    fun applyFiles(paths: Set<String>, trash: Boolean) = load { state ->
        if (state.screen != Screen.Files || paths.isEmpty() || paths != state.fileSelected) return@load state
        val chosen = state.files.filter { it.file.path in paths }.map { it.file }
        val decision = if (trash) review.apply(chosen, emptyList()) else review.apply(emptyList(), chosen)
        state.copy(lastDecision = decision, fileSelected = emptySet()).withFiles()
    }

    /** Opens "Largest audio" on All, read again, with nothing selected for the user (docs/design.md §8). */
    fun openAudio() = load {
        it.copy(screen = Screen.Audio, lastDecision = null, lastExclusion = null, audioSource = null, audioOrder = app.reviewOrder.audio, audioStarts = emptyList(), audioSelected = emptySet()).withAudio()
    }

    /** Shows the audio of [source], or all of it, from the first page. The selection keeps only the files still listed. */
    fun setAudioSource(source: AudioSource?) = load { if (source == it.audioSource) it else it.copy(audioSource = source, audioStarts = emptyList()).withAudio() }

    /** Remembered, and the list starts again from its first page. */
    fun setAudioOrder(order: ReviewOrder) = load { state ->
        if (order == state.audioOrder) return@load state
        app.reviewOrder.audio = order
        state.copy(audioOrder = order, audioStarts = emptyList()).withAudio()
    }

    /**
     * The next page or an earlier one, the only ones the screen asks for. A page is applied as a whole, as one of "Largest files":
     * the selection keeps only the audio on the new page. The tab's figures do not change, so they are not read again.
     */
    fun showAudioPage(page: Int) = load {
        val starts = when {
            page < it.audioPage -> it.audioStarts.take(page)
            page == it.audioPage + 1 && it.audio.isNotEmpty() -> it.audioStarts + it.audio.last()
            else -> return@load it
        }
        it.copy(audioStarts = starts).withAudioRows()
    }

    /** A file that left the list while the tap waited for a change has no selection to flip. */
    fun toggleAudio(path: String) = queue {
        if (it.audio.none { item -> item.file.path == path }) return@queue it
        it.copy(audioSelected = if (path in it.audioSelected) it.audioSelected - path else it.audioSelected + path)
    }

    /** Trashes the audio in [paths], or keeps it: the selection the user saw, as on "Largest files". Audio has no favourites. */
    fun applyAudio(paths: Set<String>, trash: Boolean) = load { state ->
        if (state.screen != Screen.Audio || paths.isEmpty() || paths != state.audioSelected) return@load state
        val chosen = state.audio.filter { it.file.path in paths }.map { it.file }
        val decision = if (trash) review.apply(chosen, emptyList()) else review.apply(emptyList(), chosen)
        state.copy(lastDecision = decision, audioSelected = emptySet()).withAudio()
    }

    /** Opens "Largest videos", read again: the videos change with each scan and each trash. Nothing is selected for the user. */
    fun openVideos() = load {
        it.copy(screen = Screen.Videos, lastDecision = null, lastExclusion = null, videoSelected = emptySet()).withVideos()
    }

    /** A video that left the list while the tap waited for a change has no selection to flip. */
    fun toggleVideo(path: String) = queue {
        if (it.videos.none { item -> item.video.path == path }) return@queue it
        it.copy(videoSelected = if (path in it.videoSelected) it.videoSelected - path else it.videoSelected + path)
    }

    /**
     * Trashes the videos in [paths], or keeps them: the selection the user saw, so a confirmation of one that is no longer on
     * screen does nothing. A favourite is not trashed unless the dialog asked about it (§6.2): one the gallery marked since
     * shows the list again with the new heart and the selection, and trashes nothing.
     */
    fun applyVideos(paths: Set<String>, trash: Boolean) = load { state ->
        if (state.screen != Screen.Videos || paths.isEmpty() || paths != state.videoSelected) return@load state
        val chosen = state.videos.filter { it.video.path in paths }.map { it.video }
        if (trash) {
            val confirmed = state.videos.filter { it.isFavorite }.map { it.video.path }
            if (!confirmed.containsAll(review.favoritesAmong(chosen))) return@load state.withVideos().copy(favoriteAppeared = true)
        }
        val decision = if (trash) review.apply(chosen, emptyList()) else review.apply(emptyList(), chosen)
        state.copy(lastDecision = decision, videoSelected = emptySet()).withVideos()
    }

    /** Remembered for the category, and applied to the page at once. The user's marks on images that stay on the page stay. */
    fun setReviewOrder(grouping: ReviewOrder) = load { state ->
        val category = (state.screen as? Screen.Category)?.category ?: return@load state
        if (grouping !in ReviewOrder.optionsFor(category)) return@load state
        app.reviewOrder[category] = grouping
        state.copy(reviewOrder = grouping).showing(pageFor(category, state, grouping = grouping), keepMarksOf = state)
    }

    /**
     * The screen comes up at once, empty and loading, and fills when the list is read: a big trash takes a second.
     * A read that fails puts back the screen the user was on, as any failed change leaves it.
     */
    fun openTrash() = load { before ->
        val opened = before.copy(
            screen = Screen.Trash(before.screen.destination),
            trashed = emptyList(),
            trashDays = emptyList(),
            trashExpiry = null,
            selected = emptySet(),
            trashDay = null,
            trashTab = TrashDayTab.ALL,
            lastRestore = null,
        )
        mutableState.value = opened.copy(loading = true)
        val trashed = try {
            traceSuspend("Trash.list") { review.trashed() }
        } catch (e: Exception) {
            if (e !is CancellationException) mutableState.value = before.copy(loading = true)
            throw e
        }
        val freed = readSpaceFreed()
        opened.withTrashed(trashed).copy(spaceFreed = freed)
    }

    /** Re-reads the trash and recomputes day grouping off the main thread when the calendar day or time zone changes. */
    fun refreshTrashClock(now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()) = load { state ->
        val today = now.atZone(zone).toLocalDate()
        if (today == state.trashToday && zone == state.trashZone) return@load state
        val trashed = review.trashed()
        val remainingPaths = trashed.mapTo(HashSet()) { it.file.path }
        val updated = state.withTrashed(trashed, now, zone)
        val keptSelection = if (state.trashDay != null) {
            val openDayPaths = updated.trashDay?.let { day ->
                updated.trashDays.firstOrNull { it.date == day }?.items?.mapTo(HashSet()) { it.file.path }
            }.orEmpty()
            state.selected intersect openDayPaths
        } else {
            state.selected intersect remainingPaths
        }
        updated.copy(selected = keptSelection)
    }

    /** Toggles the open Fold's side panel and remembers the choice across all pages. */
    fun togglePanelFolded() = queue { state ->
        val next = !state.panelFolded
        app.panel.folded = next
        state.copy(panelFolded = next)
    }

    /** Opens [day] in the trash (or closes the day on the phone when null), resetting the tab and clearing selection. */
    fun openTrashDay(day: LocalDate?) = queue { state ->
        if (state.trashDay == day) state else state.copy(trashDay = day, trashTab = TrashDayTab.ALL, selected = emptySet())
    }

    /** Pins [day] when [ReviewState.trashDay] is still null, keeping the active tab and selection intact. */
    fun touchTrashDay(day: LocalDate) = queue { state ->
        if (state.trashDay == null) state.copy(trashDay = day) else state
    }

    fun selectTrashTab(tab: TrashDayTab) = queue { it.copy(trashTab = tab) }

    fun clearTrashSelection() = queue { it.copy(selected = emptySet()) }

    /** Only the embeddings go: the next scan computes them again. */
    fun deleteEmbeddings() {
        val deleted = load { state ->
            app.index.deleteEmbeddings()
            state.copy(embeddingCount = app.index.embeddingCount())
        }
        refreshStorage(after = deleted)
    }

    /** Measures the sizes each time it opens, after the screen is up: the trash and the index change elsewhere and in scans. */
    fun openSettings() = showSettings(onlyIfOpen = false)

    /** Reads settings again after a scan changed something. Does nothing once the user has left it, even if this was queued before. */
    fun reloadSettings() = showSettings(onlyIfOpen = true)

    private fun showSettings(onlyIfOpen: Boolean) {
        load {
            if (onlyIfOpen && it.screen != Screen.Settings) return@load it
            it.copy(
                screen = Screen.Settings,
                excludedFolders = app.index.excludedFolders(),
                embeddingCount = app.index.embeddingCount(),
                spaceFreed = readSpaceFreed(),
                storage = if (it.screen == Screen.Settings) it.storage else null, // a scan re-opens it: keep the old sizes meanwhile
                shownHiddenFolders = withContext(Dispatchers.IO) { app.hiddenFolders.shown },
            )
        }
        refreshStorage()
        refreshHiddenFolders()
        refreshScanStatus()
    }

    private fun refreshHiddenFolders() {
        hiddenFoldersJob?.cancel()
        hiddenFoldersJob = viewModelScope.launch {
            val summaries = withContext(Dispatchers.Default) { review.hiddenFolderSummaries() }
            load { if (it.screen == Screen.Settings) it.copy(hiddenFolders = summaries) else it }
        }
    }

    private var hiddenFoldersJob: Job? = null

    /** Read again each time: the trash and the compression write it in the background. */
    fun openSpaceFreed() = load { it.copy(screen = Screen.SpaceFreed, spaceFreed = readSpaceFreed()) }

    private suspend fun readSpaceFreed() = withContext(Dispatchers.IO) { app.spaceFreed.records() }

    /** Counts outside the lock of [load] too, and under the same rule as [refreshStorage]. */
    private fun refreshScanStatus() {
        scanStatusJob?.cancel() // a slower, older read must not overwrite a newer one
        scanStatusJob = viewModelScope.launch { readScanStatus() }
    }

    private var scanStatusJob: Job? = null

    private suspend fun readScanStatus() {
        val coverage = withContext(Dispatchers.Default) { app.index.coverage() }
        val lastScan = withContext(Dispatchers.IO) { app.lastScan.report }
        val lastScanFailed = withContext(Dispatchers.IO) { app.lastScan.failed }
        load { if (it.screen == Screen.Settings) it.copy(coverage = coverage, lastScan = lastScan, lastScanFailed = lastScanFailed) else it }
    }

    /**
     * Measures outside the lock of [load]: it only reads, so Back and other changes need not wait for a big trash.
     * The sizes are kept only if settings is still open, and are written in the order of the loads before them.
     */
    private fun refreshStorage(after: Job? = null) = viewModelScope.launch {
        after?.join()
        val storage = measureStorage(app, review)
        load { if (it.screen == Screen.Settings) it.copy(storage = storage) else it }
    }

    /** Hides the folder of a category's image or of a file of "Largest files" or "Largest audio", subfolders included, and shows the page again without it. */
    fun excludeFolder(image: MediaRef) = load { state ->
        val category = (state.screen as? Screen.Category)?.category
        if (category == null && state.screen != Screen.Files && state.screen != Screen.Audio) return@load state
        val folder = review.excludeFolderOf(image)
        val shown = when {
            category != null -> state.showing(pageFor(category, state), keepMarksOf = state)
            state.screen == Screen.Audio -> state.recountingAudioPages().withAudio()
            else -> state.withFiles()
        }
        shown.copy(lastExclusion = folder)
    }

    /** Hides the folder from the storage map and from the review, subfolders included. The map starts again from its root. */
    fun excludeFolder(folder: String) = load { state ->
        review.excludeFolder(folder)
        state.copy(storageMap = storageMapRoot(), lastExclusion = folder)
    }

    fun undoExclusion() = load { state ->
        val folder = state.lastExclusion ?: return@load state
        review.removeExcludedFolder(folder)
        val undone = state.copy(lastExclusion = null)
        when (val screen = state.screen) {
            is Screen.Category -> undone.showing(pageFor(screen.category, state), keepMarksOf = state)
            Screen.StorageMap -> undone.copy(storageMap = storageMapRoot())
            Screen.Files -> undone.withFiles()
            Screen.Audio -> undone.recountingAudioPages().withAudio()
            Screen.Settings -> undone.copy(excludedFolders = app.index.excludedFolders())
            else -> undone
        }
    }

    /** Dismisses [folder], the exclusion the snackbar shows, and only while it is still the last one. */
    fun dismissExclusion(folder: String) = queue { if (it.lastExclusion == folder) it.copy(lastExclusion = null) else it }

    fun removeExcludedFolder(folder: String) = load { state ->
        review.removeExcludedFolder(folder)
        state.copy(excludedFolders = app.index.excludedFolders())
    }

    /** Asks first when the new retention would purge trashed images at the next scan: that cannot be undone. */
    fun chooseRetention(days: Int) = load { state ->
        val expiring = if (days < state.retentionDays) review.expiring(Duration.ofDays(days.toLong())) else 0
        if (expiring > 0) state.copy(pendingRetention = RetentionChange(days, expiring)) else state.withRetention(days)
    }

    fun confirmRetention() = load { state -> state.pendingRetention?.let { state.withRetention(it.days) } ?: state }

    fun setHaptics(enabled: Boolean) {
        app.haptics.enabled = enabled
        queue { it.copy(hapticsEnabled = enabled) }
    }

    fun setImagesAtNight(enabled: Boolean) {
        app.imageScans.atNight = enabled
        queue { it.copy(imagesAtNight = enabled) }
    }

    fun setVideosAtNight(enabled: Boolean) {
        app.videoScans.atNight = enabled
        queue { it.copy(videosAtNight = enabled) }
    }

    fun setHiddenFolder(rule: String, hidden: Boolean) {
        app.hiddenFolders.setShown(rule, !hidden)
        queue { it.copy(shownHiddenFolders = app.hiddenFolders.shown) }
        refreshIndexedFiles()
    }

    /** Reads the "Indexed audio" and "Indexed files" rows again, so a switch changes how many sit in hidden folders at once. Does nothing while the sizes are still being measured: they read the new setting. */
    private fun refreshIndexedFiles() {
        viewModelScope.launch {
            val (audio, files) = withContext(Dispatchers.Default) { review.indexedAudio() to review.indexedFiles() }
            load { state ->
                val storage = state.storage
                if (state.screen == Screen.Settings && storage != null) {
                    state.copy(storage = storage.copy(audio = MediaTotal(audio.count, audio.bytes), hiddenAudio = audio.hidden, files = MediaTotal(files.count, files.bytes), hiddenFiles = files.hidden))
                } else {
                    state
                }
            }
        }
    }

    fun cancelRetention() = queue { it.copy(pendingRetention = null) }

    private fun ReviewState.withRetention(days: Int): ReviewState {
        app.trashRetention.days = days
        return copy(retentionDays = days, pendingRetention = null)
    }

    /** Reads counts for the defaults and current thresholds; reloaded when opened and when a scan progresses. */
    fun openThresholds() = showThresholds(onlyIfOpen = false)

    /** Made each time it opens, and kept as shown: what the user shares is what they read. */
    fun openDiagnostics() = load {
        val overviews = review.overviews().mapValues { (_, overview) -> overview.categories }
        val counts = overviews + mapOf(MediaType.AUDIO to review.audioCategories(), MediaType.FILE to review.fileCategories())
        val report = withContext(Dispatchers.IO) { diagnosticReport(counts, app.lastScan.report, app.lastScan.failed, processExits(app), app.crashes.recent()) }
        it.copy(screen = Screen.Diagnostics, diagnostics = report)
    }

    fun openLicenses() = queue { it.copy(screen = Screen.Licenses) }

    fun openOrganizeDownloads() = queue { it.copy(screen = Screen.OrganizeDownloads(it.screen.destination)) }

    /** Reads the counts again after a scan changed something. Does nothing once the user has left the screen, even if this was queued before. */
    fun reloadThresholds() = showThresholds(onlyIfOpen = true)

    private fun showThresholds(onlyIfOpen: Boolean) = load {
        if (onlyIfOpen && it.screen != Screen.Thresholds) return@load it
        it.copy(
            screen = Screen.Thresholds,
            defaultCounts = review.counts(THRESHOLDS),
            videoDefaultCounts = review.counts(THRESHOLDS, VIDEO_THRESHOLDS, MediaType.VIDEO),
            audioDefaultCounts = review.counts(THRESHOLDS, VIDEO_THRESHOLDS, MediaType.AUDIO, AUDIO_THRESHOLDS),
        ).withThresholds()
    }

    /** Applies at once: the signals are in the index, so the lists only need ranking again. */
    fun setThreshold(category: Category, value: Float) = load {
        app.thresholds[category] = value
        it.withThresholds()
    }

    /** The same for a video's threshold, which only the categories with a graded video score have. */
    fun setVideoThreshold(category: Category, value: Float) = load {
        app.thresholds.setVideo(category, value)
        it.withThresholds()
    }

    /** The same for an audio file's threshold. */
    fun setAudioThreshold(category: Category, value: Float) = load {
        app.thresholds.setAudio(category, value)
        it.withThresholds()
    }

    /** Sets every slider of every section to the preset's value. */
    fun applyPreset(preset: Preset) = load {
        app.thresholds.apply(preset)
        it.withThresholds()
    }

    fun resetThresholds() = load {
        app.thresholds.reset()
        it.withThresholds()
    }

    /** "Largest videos" read again, with whether the index holds any video at all and how many wait for "Scan videos". The selection keeps the videos still listed. */
    private suspend fun ReviewState.withVideos(): ReviewState {
        val videos = review.largestVideos()
        return copy(videoScanRan = withContext(Dispatchers.IO) { app.videoScans.ran }, videos = videos, videosIndexed = videos.isNotEmpty() || app.index.hasVideos(), videosWaiting = app.index.videosWaiting(), videoSelected = videoSelected intersect videos.mapTo(HashSet()) { it.video.path })
    }

    /** The Files tab's figures, read only while it shows: the other tabs never read file rows (#597 decision 8). */
    private suspend fun ReviewState.withFileSummary(): ReviewState = if (cleanTab != CleanTab.FILES && screen != Screen.Files) this else copy(fileSummary = review.fileSummary(), fileCategories = review.fileCategories(), filesIndexed = review.hasFiles())

    /** The page of "Largest files" read again, with the tab's figures. The selection keeps the files still listed. */
    private suspend fun ReviewState.withFiles(): ReviewState {
        val all = review.largestFiles(fileKind, (filePage + 1) * FILE_PAGE_SIZE)
        // A keep or a trash can empty the last page: the last one left shows, from the same read.
        val shownPage = filePage.coerceAtMost((all.size - 1).coerceAtLeast(0) / FILE_PAGE_SIZE)
        val page = all.drop(shownPage * FILE_PAGE_SIZE)
        return copy(files = page, filePage = shownPage, fileSelected = fileSelected intersect page.mapTo(HashSet()) { it.file.path }).withFileSummary()
    }

    /** The Audio tab's figures, read only while it shows, as the Files tab's. */
    private suspend fun ReviewState.withAudioSummary(): ReviewState = if (cleanTab != CleanTab.AUDIO && screen != Screen.Audio) this else copy(audioSummary = review.audioSummary(), audioCategories = review.audioCategories(), audioIndexed = review.hasAudio())

    /** The page of "Largest audio" read again, with the tab's figures. The selection keeps the files still listed. */
    private suspend fun ReviewState.withAudio(): ReviewState = withAudioRows().withAudioSummary()

    private suspend fun ReviewState.withAudioRows(): ReviewState {
        var starts = audioStarts
        var page = review.largestAudio(audioSource, audioOrder, after = starts.lastOrNull())
        // A keep or a trash can empty the last page: the last one left shows.
        while (page.isEmpty() && starts.isNotEmpty()) {
            starts = starts.dropLast(1)
            page = review.largestAudio(audioSource, audioOrder, after = starts.lastOrNull())
        }
        return copy(audio = page, audioStarts = starts, audioSelected = audioSelected intersect page.mapTo(HashSet()) { it.file.path })
    }

    /** Excluding a folder, its Undo, or the Undo of a decision changes the pages before this one too: they are counted again from the top. */
    private suspend fun ReviewState.recountingAudioPages(): ReviewState {
        if (audioPage == 0) return this
        val before = review.largestAudio(audioSource, audioOrder, audioPage * FILE_PAGE_SIZE)
        return copy(audioStarts = before.chunked(FILE_PAGE_SIZE).filter { it.size == FILE_PAGE_SIZE }.map { it.last() })
    }

    private fun ReviewState.withOverviews(overviews: Map<MediaType, Overview>): ReviewState {
        val photos = overviews.getValue(MediaType.IMAGE)
        return copy(categories = photos.categories, freeableBytes = photos.freeableBytes, videoCategories = overviews.getValue(MediaType.VIDEO).categories)
    }

    private suspend fun ReviewState.withThresholds(): ReviewState {
        val thresholds = app.thresholds.values
        val videoThresholds = app.thresholds.videoValues
        val audioThresholds = app.thresholds.audioValues
        return copy(
            thresholds = thresholds,
            thresholdCounts = review.counts(thresholds, videoThresholds),
            videoThresholds = videoThresholds,
            videoThresholdCounts = review.counts(thresholds, videoThresholds, MediaType.VIDEO),
            audioThresholds = audioThresholds,
            audioThresholdCounts = review.counts(thresholds, videoThresholds, MediaType.AUDIO, audioThresholds),
        )
    }

    /** Opens the destination of the navigation bar, keeping what the user left in it. */
    fun selectDestination(destination: Destination) {
        when (destination) {
            Destination.Clean -> showHome()
            Destination.Compress -> load { it.copy(screen = Screen.Compress) }
            Destination.Settings -> openSettings()
        }
    }

    /** The map is read again, as the index changes elsewhere, and keeps the folder the user had zoomed into when it is still there. */
    fun openStorageMap() = load { state ->
        val trail = storageMapRoot().toMutableList()
        for (folder in state.storageMap.drop(1)) {
            trail += trail.last().children.firstOrNull { it.path == folder.path } ?: break
        }
        state.copy(screen = Screen.StorageMap, storageMap = trail)
    }

    private suspend fun storageMapRoot() = traceSuspend("StorageMap.build") { listOf(buildFolderTree(review.notTrashedMedia(), review.visibleFileTotals(), review.visibleAudioTotals())) }

    fun zoomStorageMap(folder: Folder) = load { state ->
        state.copy(storageMap = state.storageMap + folder)
    }

    fun back() {
        val from = state.value
        load { state ->
            when {
                state.screen == Screen.StorageMap && state.storageMap.size > 1 ->
                    state.copy(storageMap = state.storageMap.dropLast(1))
                // The map, the thresholds, the freed space, the licenses and the report open from Settings, and go back to it, as does Organize Downloads opened there.
                state.screen == Screen.Thresholds || state.screen == Screen.StorageMap || state.screen == Screen.OrganizeDownloads(Destination.Settings) || state.screen == Screen.SpaceFreed || state.screen == Screen.Licenses || state.screen == Screen.Diagnostics -> state.copy(screen = Screen.Settings)
                // The trash opens from the top bar of every destination, and goes back to it.
                state.screen == Screen.Trash(Destination.Compress) -> state.copy(screen = Screen.Compress)
                state.screen == Screen.Trash(Destination.Settings) -> state.copy(screen = Screen.Settings)
                else -> state.home()
            }
        }
        // Settings comes back read again, as when it opens: a scan, an exclusion or a purge may have changed it meanwhile.
        val toSettings = from.screen == Screen.Thresholds || from.screen == Screen.OrganizeDownloads(Destination.Settings) || from.screen == Screen.SpaceFreed || (from.screen == Screen.StorageMap && from.storageMap.size <= 1) || from.screen == Screen.Licenses || from.screen == Screen.Diagnostics || from.screen == Screen.Trash(Destination.Settings)
        if (toSettings) showSettings(onlyIfOpen = true)
    }

    private fun showHome() = load { it.home() }

    /**
     * The home read again, with what [refresh] reads: a scan reloads the home only while it shows (HomeReloads), so one that
     * moved on or ended while another screen showed has left the empty index and the last scan to read here.
     */
    private suspend fun ReviewState.home(): ReviewState {
        val lastScan = withContext(Dispatchers.IO) { app.lastScan.report }
        return copy(screen = Screen.Home, page = emptyList(), visit = emptyList(), end = null, holdEnd = false, videoSelected = emptySet(), fileSelected = emptySet(), audioSelected = emptySet(), lastDecision = null, lastExclusion = null, skipped = emptySet(), indexEmpty = photosUnscanned(lastScan), lastScan = lastScan)
            .withOverviews(review.overviews()).withVideos().withFileSummary().withAudioSummary()
    }

    /**
     * The Photos tab's first-scan state: no image indexed, or only "Scan videos" has run, which records the images it walks
     * past and analyses none. A report from a build before it reads as a photo scan, and an install that never started
     * "Scan videos" goes by the index alone.
     */
    private suspend fun photosUnscanned(lastScan: ScanReport?): Boolean = app.index.imageCount() == 0 || lastScan?.imagesAt == null && withContext(Dispatchers.IO) { app.videoScans.ran }

    /** An image that left the page while the tap waited for a change has no mark to flip. */
    fun toggle(image: MediaRef) = queue {
        if (it.page.none { group -> group.images.any { item -> item.image.path == image.path } }) return@queue it
        it.copy(marked = if (image.path in it.marked) it.marked - image.path else it.marked + image.path)
    }

    /** Takes the marks off [paths], a whole group kept at once. Unlike [toggle], asking twice changes nothing more. */
    fun keep(paths: Set<String>) = queue { it.copy(marked = it.marked - paths) }

    /**
     * Makes [image], a photo or a video, a gallery favourite, or takes the mark off, once the user agreed to the system dialog.
     * One marked for the trash on a page, or selected on "Largest videos", is left alone, as the screen offers no heart for it:
     * the marks of the screen that shows count, not those another screen left behind. The page or the list on screen is not
     * read again: it keeps its items and marks, and only the heart changes. A ranking built later reads the favourites again by itself.
     */
    fun setFavorite(image: MediaRef, favorite: Boolean) {
        viewModelScope.launch {
            val shown = state.value
            if (image.path in (if (shown.screen == Screen.Videos) shown.videoSelected else shown.marked)) return@launch
            val granted = try {
                askFavorite(image.path, favorite)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not ask for the favourite", e)
                false
            }
            if (granted) queue { it.copy(page = it.page.withFavorite(image.path, favorite), videos = it.videos.map { item -> if (item.video.path == image.path) item.copy(isFavorite = favorite) else item }) }
        }
    }

    private fun List<ReviewGroup>.withFavorite(path: String, favorite: Boolean) = map { group ->
        group.copy(images = group.images.map { if (it.image.path == path) it.copy(isFavorite = favorite) else it })
    }

    /**
     * Trashes [toTrash], keeps [toKeep] and shows the next page. They are what the user confirmed, so a
     * confirmation of a page that is no longer on screen, like a second tap during an apply, does nothing.
     */
    fun applyPage(toTrash: Set<String>, toKeep: Set<String>) = load { state ->
        val screen = state.screen as? Screen.Category ?: return@load state
        val category = screen.category
        val shown = state.page.flatMap { group -> group.images.map { it.image.path } }.toSet()
        if (toTrash != state.marked || toTrash + toKeep != shown) return@load state
        // The dialog asked about the favourites the page showed. One the gallery marked since is a favourite
        // nobody confirmed: show the page again, with its hearts and marks, and trash nothing. Files have no favourites.
        val items = state.page.flatMap { group -> group.images }
        val confirmed = items.filter { it.isFavorite }.map { it.image.path }
        if (screen.mediaType in PHOTOS_AND_VIDEOS && !confirmed.containsAll(review.favoritesAmong(items.filter { it.image.path in toTrash }.map { it.image }))) {
            return@load state.showing(pageFor(category, state), keepMarksOf = state).copy(favoriteAppeared = true)
        }
        val decision = review.applyPage(state.page, toTrash)
        remember(screen, decision)
        val next = state.showing(pageFor(category, state))
        // What left the category. A page whose files all stayed where they were is still the same page.
        val left = (state.categoryLeft - next.categoryLeft).coerceAtLeast(0)
        next.copy(
            lastDecision = decision,
            visit = state.visit + decision,
            pageTurn = state.pageTurn + 1,
            pagesDone = state.pagesDone + if (left > 0) 1 else 0,
            handled = state.handled + left,
            lastHandled = left,
        )
    }

    /** Leaves the groups [ids] for later without deciding anything: their images stay unreviewed. */
    fun skip(ids: Set<String>) = load { state ->
        val category = (state.screen as? Screen.Category)?.category ?: return@load state
        val skipped = state.skipped + ids
        val next = state.showing(pageFor(category, state, skipped))
        // A skip that ends the category leads to a new page too: taps wait and its title takes focus.
        next.copy(skipped = skipped, pagesDone = state.pagesDone + 1, pageTurn = if (next.page.isEmpty()) state.pageTurn + 1 else state.pageTurn)
    }

    /** The user is back from sharing [image] with "Move to trash after sharing" on. A favourite asks first (D6). */
    private fun sharedAndBack(image: MediaRef) {
        load { state ->
            if (review.favoritesAmong(listOf(image)).isNotEmpty()) state.copy(sharedFavorite = image) else state.trashingShared(image)
        }
    }

    fun confirmSharedFavorite() = load { state -> state.sharedFavorite?.let { state.copy(sharedFavorite = null).trashingShared(it) } ?: state }

    fun cancelSharedFavorite() = queue { it.copy(sharedFavorite = null) }

    private suspend fun ReviewState.trashingShared(image: MediaRef): ReviewState {
        shareThenTrash.close()
        val decision = review.trashShared(image)
        val screen = screen as? Screen.Category ?: return copy(lastDecision = decision).afterShareChange()
        remember(screen, decision)
        return copy(lastDecision = decision, visit = visit + decision).afterShareChange()
    }

    private fun remember(category: Screen.Category, decision: Decision) {
        trashedByCategory[category] = trashedByCategory[category].orEmpty() + decision.items
    }

    /**
     * The screen read again after a file was trashed after a share, or put back: the user's marks stay, except in a group
     * whose best copy is in the trash, where nothing is preselected and an old mark could take the last good copy.
     */
    private suspend fun ReviewState.afterShareChange(): ReviewState {
        val changed = copy(shareChanges = shareChanges + 1)
        return when (val screen = screen) {
            is Screen.Category -> {
                val next = changed.showing(pageFor(screen.category, this), keepMarksOf = copy(page = page.filterNot { it.hasTrashedBestCopy }))
                val orphans = next.page.filter { it.hasTrashedBestCopy }.flatMap { group -> group.images.map { it.image.path } }
                next.copy(marked = next.marked - orphans.toSet())
            }
            Screen.Videos -> changed.withVideos()
            Screen.Files -> changed.withFiles()
            Screen.Audio -> changed.withAudio()
            Screen.Home -> changed.withOverviews(review.overviews()).withVideos().withFileSummary().withAudioSummary()
            is Screen.Trash -> changed.withTrashed(review.trashed())
            else -> changed
        }
    }

    /** Undoes [decision], the one the snackbar shows, and only while it is still the last one: an older Undo must not undo a newer page. */
    fun undo(decision: Decision) = load { state ->
        if (state.lastDecision != decision) return@load state
        val stayed = review.undo(decision)
        val elsewhere = elsewhere(decision.items, stayed)
        // What stayed in the trash is still for the category's Undo, and nothing else of this one.
        val remainder = decision.copy(trashed = stayed, kept = emptyList(), items = decision.items.filter { it.original in stayed })
        val visit = if (decision in state.visit) state.visit - decision + listOfNotNull(remainder.takeIf { stayed.isNotEmpty() }) else state.visit
        val undone = state.copy(lastDecision = null, visit = visit, stayedInTrash = stayed, stayedElsewhere = elsewhere)
        if (decision.afterShare) return@load undone.afterShareChange()
        if (state.screen == Screen.Videos) return@load undone.withVideos()
        if (state.screen == Screen.Files) return@load undone.withFiles()
        if (state.screen == Screen.Audio) return@load undone.recountingAudioPages().withAudio()
        val category = (state.screen as? Screen.Category)?.category ?: return@load undone
        undone.showing(pageFor(category, state)).copy(
            pageTurn = state.pageTurn + 1,
            pagesDone = state.pagesDone - if (state.lastHandled > 0) 1 else 0,
            handled = state.handled - state.lastHandled,
            lastHandled = 0,
        )
    }

    /**
     * Opens the "Free now" dialog of [decision], the page the snackbar shows, with what that page still has in the trash:
     * a restore or a delete on the trash screen may have taken some. With nothing left, or for an older page, it opens nothing.
     */
    fun askFreeNow(decision: Decision) = load { state ->
        if (state.lastDecision != decision) return@load state
        val left = review.stillTrashed(decision.items)
        state.copy(freeNow = if (left.isEmpty()) null else FreeNow(decision, left))
    }

    fun cancelFreeNow() = queue { it.copy(freeNow = null) }

    /**
     * Deletes for good the trash items the dialog listed, and no other item, once the user confirmed it (D6). The
     * files are gone, so the page's Undo is too. A second confirm finds no dialog and does nothing.
     */
    fun confirmFreeNow() = load { state ->
        val asked = state.freeNow ?: return@load state
        review.purgeItems(asked.items)
        val updated = state.copy(
            freeNow = null,
            lastDecision = state.lastDecision.takeUnless { it == asked.decision },
            selected = state.selected - asked.items.map { it.file.path }.toSet(),
        )
        if (state.screen is Screen.Trash) updated.withTrashed(review.trashed()) else updated
    }

    /** Dismisses [decision], the one the snackbar shows, and only while it is still the last one: a late dismiss must not drop the Undo of the next apply. */
    fun dismissUndo(decision: Decision) = queue { if (it.lastDecision == decision) it.copy(lastDecision = null) else it }

    /** Dismisses [images], the ones the snackbar shows, and only while they are still the last. */
    fun dismissStayedInTrash(images: List<MediaRef>) = queue { if (it.stayedInTrash == images) it.copy(stayedInTrash = emptyList(), stayedElsewhere = emptyList()) else it }

    /** Which of [stayed] the trash refused because their item is away from its volume, from [items], the trash items asked for. */
    private fun elsewhere(items: List<TrashedImage>, stayed: List<MediaRef>): List<MediaRef> = items.filter { it.original in stayed && it.awayFromItsVolume }.map { it.original }

    fun dismissChangeFailed() = queue { it.copy(changeFailed = false) }

    fun dismissFavoriteAppeared() = queue { it.copy(favoriteAppeared = false) }

    fun select(item: TrashedImage) = queue {
        val path = item.file.path
        it.copy(selected = if (path in it.selected) it.selected - path else it.selected + path)
    }

    fun selectAll(items: List<TrashedImage>, select: Boolean) = queue {
        val paths = items.map { item -> item.file.path }.toSet()
        it.copy(selected = if (select) it.selected + paths else it.selected - paths)
    }

    /**
     * Restores [items] from the trash (or the current selection when null), recording a [RestoreDecision] so Undo can
     * put the restored files back into the trash without restarting retention. Ignores a second tap for items already gone.
     */
    fun restoreTrashItems(items: List<TrashedImage>?) = load { state ->
        val currentByFile = state.trashed.associateBy { it.file.path }
        val targets = if (items != null) {
            items.mapNotNull { currentByFile[it.file.path] }
        } else {
            state.trashed.filter { it.file.path in state.selected }
        }
        if (targets.isEmpty()) return@load state
        val decision = review.restoreItems(targets)
        val stayed = decision.failed.map { it.original }
        val trashed = review.trashed()
        val remainingPaths = trashed.mapTo(HashSet()) { it.file.path }
        val restoredPaths = decision.restored.mapTo(HashSet()) { it.item.file.path }
        state.withTrashed(trashed).copy(
            selected = (state.selected - restoredPaths) intersect remainingPaths,
            lastRestore = decision.takeIf { it.restored.isNotEmpty() } ?: state.lastRestore,
            stayedInTrash = stayed,
            stayedElsewhere = elsewhere(targets, stayed),
        )
    }

    /** Undoes [decision], moving the restored files back to the trash with their original trash dates. */
    fun undoRestore(decision: RestoreDecision) = load { state ->
        if (state.lastRestore != decision) return@load state
        val failed = review.undoRestore(decision)
        val updated = state.withTrashed(review.trashed()).copy(
            lastRestore = null,
            undoRestoreFailedCount = failed.size,
        )
        updated.afterShareChange()
    }

    fun dismissRestoreUndo(decision: RestoreDecision) = queue { if (it.lastRestore == decision) it.copy(lastRestore = null) else it }

    fun dismissDeleteFailed() = queue { it.copy(deleteFailedCount = 0) }

    fun dismissUndoRestoreFailed() = queue { it.copy(undoRestoreFailedCount = 0) }

    /**
     * Deletes for good the exact trash items whose files are [files], the ones the user confirmed: the selection, or the
     * whole trash. A file that could not be deleted stays visible and the user is told.
     */
    fun deleteFromTrash(files: Set<String>) = load { state ->
        val targets = state.trashed.filter { it.file.path in files }
        if (targets.isEmpty()) return@load state
        review.purgeItems(targets)
        val trashed = review.trashed()
        val remainingPaths = trashed.mapTo(HashSet()) { it.file.path }
        val failedCount = targets.count { it.file.path in remainingPaths }
        state.withTrashed(trashed).copy(
            selected = state.selected intersect remainingPaths,
            deleteFailedCount = failedCount,
            spaceFreed = readSpaceFreed(),
        )
    }

    private suspend fun ReviewState.withTrashed(
        trashed: List<TrashedImage>,
        now: Instant = Instant.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): ReviewState = withContext(Dispatchers.Default) {
        val today = now.atZone(zone).toLocalDate()
        val days = groupTrashByDay(trashed, now, zone)
        val expiry = earliestExpiry(trashed, zone)
        val keptDay = trashDay?.takeIf { day -> days.any { it.date == day } }
        copy(
            trashed = trashed,
            trashDays = days,
            trashExpiry = expiry,
            trashNow = now,
            trashToday = today,
            trashZone = zone,
            trashDay = keptDay,
        )
    }

    /** The end page of the category on screen, when it has no page left or an Undo left files in the trash. */
    private suspend fun ReviewState.withEnd(): ReviewState {
        val screen = screen as? Screen.Category ?: return copy(visit = emptyList(), end = null, holdEnd = false)
        if (page.isNotEmpty() && !holdEnd) return copy(end = null)
        return copy(end = categoryEnd(screen))
    }

    private suspend fun ReviewState.categoryEnd(screen: Screen.Category): CategoryEnd {
        val mediaType = screen.mediaType
        val trashed = review.stillTrashed(visit.flatMap { it.items })
        val gone = visit.flatMapTo(HashSet()) { decision -> decision.trashed.map { it.path } }
        val kept = visit.flatMapTo(HashSet()) { decision -> decision.kept.map { it.path } }.count { it !in gone }
        val overviews = review.overviews()
        suspend fun categoriesOf(type: MediaType) = when (type) {
            MediaType.IMAGE, MediaType.VIDEO -> overviews.getValue(type).categories.filter { it.hasDetector }
            MediaType.AUDIO -> review.audioCategories()
            MediaType.FILE -> review.fileCategories()
        }.filter { it.count > 0 }
        val next = categoriesOf(mediaType).filter { it.category != screen.category }.maxByOrNull { it.bytes }?.let { summary ->
            // Files and audio have no picture to stack.
            val samples = if (mediaType in PHOTOS_AND_VIDEOS) {
                review.page(summary.category, mediaType = mediaType).groups.flatMap { it.images }.filter { it.isCandidate }.take(2).map { it.image }
            } else {
                emptyList()
            }
            NextCategory(summary, samples)
        }
        val done = if (next != null || categoryLeft > 0) {
            null
        } else {
            // By original and date, not by file: restored in the Trash page and put back by that restore's Undo, a file is in a new item.
            val inTrash = review.trashed().associateBy { it.original to it.trashedAt }
            trashedByCategory.filterKeys { it.mediaType == mediaType }
                .mapValues { (_, items) -> items.mapNotNull { inTrash[it.original to it.trashedAt] }.distinct() }
                .filterValues { it.isNotEmpty() }
        }
        val typeDone = done
            ?.map { (category, items) -> CategorySummary(category.category, items.size, bytes = items.sumOf { it.original.size }) }
            ?.sortedByDescending { it.bytes }
        val other = if (next != null) {
            null
        } else {
            val videosScanned = withContext(Dispatchers.IO) { app.videoScans.ran }
            MediaType.entries.filter { it != mediaType && (it != MediaType.VIDEO || videosScanned) }
                .mapNotNull { type ->
                    val categories = categoriesOf(type)
                    // The photos' and videos' own total counts each file once.
                    val bytes = overviews[type]?.takeIf { type in PHOTOS_AND_VIDEOS }?.freeableBytes ?: categories.sumOf { it.bytes }
                    if (categories.isEmpty()) null else OtherType(type.tab, bytes)
                }
                .maxByOrNull { it.bytes }
        }
        val counted = done?.values?.flatten() ?: trashed
        return CategoryEnd(trashed, kept, categoryLeft, next, typeDone, other, counted.minOfOrNull { it.purgeAt })
    }

    /** The one way to read a page, so none forgets the skipped groups or the review order of the open category. */
    private suspend fun pageFor(
        category: Category,
        state: ReviewState,
        skipped: Set<String> = state.skipped,
        grouping: ReviewOrder = state.reviewOrder,
        mediaType: MediaType = (state.screen as? Screen.Category)?.mediaType ?: MediaType.IMAGE,
    ) = review.page(category, skipped, grouping, mediaType)

    /**
     * Items the page suggests for the trash start marked, except gallery favourites, which start kept. With [keepMarksOf], images that were
     * already on its page keep the user's marks.
     */
    private fun ReviewState.showing(page: Page, keepMarksOf: ReviewState? = null): ReviewState {
        val before = keepMarksOf?.page.orEmpty().flatMap { group -> group.images.map { it.image.path } }.toSet()
        val marked = page.groups.flatMap { it.images }
            .filter { if (keepMarksOf != null && it.image.path in before) it.image.path in keepMarksOf.marked else it.suggestTrash && !it.isFavorite }
            .map { it.image.path }.toSet()
        return copy(page = page.groups, remaining = page.remaining, categoryLeft = page.total, pagesAfter = page.pagesAfter, marked = marked)
    }

    /** A change that needs no loading, in the same line as [load]: it never lands between a load's read and its write. */
    private fun queue(change: (ReviewState) -> ReviewState) = viewModelScope.launch {
        changes.withLock { mutableState.update(change) }
    }

    /**
     * One change at a time: the index and the trash see decisions in the order they were made. A change
     * that fails leaves the state as it was and reports it, so one bad row or volume cannot kill the process.
     */
    private fun load(change: suspend (ReviewState) -> ReviewState) = viewModelScope.launch {
        changes.withLock {
            mutableState.update { it.copy(loading = true) }
            try {
                val changed = change(mutableState.value)
                // The change is made: a read of the end page that fails must not put the old screen back.
                val ended = try {
                    changed.withEnd()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Could not read the end of the category", e)
                    changed.copy(end = null)
                }
                mutableState.value = ended.copy(loading = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Change failed", e)
                mutableState.update { it.copy(loading = false, changeFailed = true) }
            }
        }
    }
}
