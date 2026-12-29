package io.github.bert0ns.anteater.ui

import android.app.Application
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.compress.CompressBatch
import io.github.bert0ns.anteater.compress.PlatformHeicCodec
import io.github.bert0ns.anteater.compress.TransformerCodec
import io.github.bert0ns.anteater.diagnostics.diagnosticReport
import io.github.bert0ns.anteater.diagnostics.processExits
import io.github.bert0ns.anteater.folders.HiddenFolderSummary
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.PHOTOS_AND_VIDEOS
import io.github.bert0ns.anteater.pipeline.Coverage
import io.github.bert0ns.anteater.pipeline.Indexing
import io.github.bert0ns.anteater.pipeline.ScanKind
import io.github.bert0ns.anteater.pipeline.ScanReport
import io.github.bert0ns.anteater.pipeline.coverage
import io.github.bert0ns.anteater.ranker.AUDIO_THRESHOLDS
import io.github.bert0ns.anteater.ranker.Preset
import io.github.bert0ns.anteater.ranker.THRESHOLDS
import io.github.bert0ns.anteater.ranker.VIDEO_THRESHOLDS
import io.github.bert0ns.anteater.review.CategorySummary
import io.github.bert0ns.anteater.review.Decision
import io.github.bert0ns.anteater.review.Overview
import io.github.bert0ns.anteater.review.Page
import io.github.bert0ns.anteater.review.RestoreDecision
import io.github.bert0ns.anteater.review.Review
import io.github.bert0ns.anteater.review.ReviewGroup
import io.github.bert0ns.anteater.review.ReviewOrder
import io.github.bert0ns.anteater.review.StorageSnapshotKey
import io.github.bert0ns.anteater.review.cleanCategories
import io.github.bert0ns.anteater.sources.FavoriteRequests
import io.github.bert0ns.anteater.sources.FavoriteResult
import io.github.bert0ns.anteater.tracing.traceSuspend
import io.github.bert0ns.anteater.trash.Freed
import io.github.bert0ns.anteater.trash.TrashRetention
import io.github.bert0ns.anteater.trash.TrashedImage
import io.github.bert0ns.anteater.trash.awayFromItsVolume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.WeekFields
import java.util.concurrent.atomic.AtomicInteger

private const val TAG = "review"
private val statDispatcher = Dispatchers.IO.limitedParallelism(6)

/**
 * The top-level places of the navigation, in the order the bar shows them. Settings is in the bar of the open Fold only:
 * closed, a gear opens it.
 */
enum class Destination { Clean, Storage, Trash, Settings }

sealed interface Screen {
    data object Home : Screen

    /** The review of one category, over the photos (the Photos tab) or the videos (the Videos tab). */
    data class Category(val category: io.github.bert0ns.anteater.model.Category, val mediaType: MediaType = MediaType.IMAGE) : Screen

    /** "Storage" (docs/design.md §8): every file from the largest. */
    data object Storage : Screen

    /** "Compress" on Storage: the selection compared before and after. */
    data object Compare : Screen

    /** The queue of compressions, opened from Storage and from its notification. */
    data object Compressions : Screen

    /** "Folders", opened from Storage. */
    data object StorageMap : Screen
    data object Trash : Screen

    /** "Organize Downloads" (docs/design.md §8), opened from Storage or from Settings. */
    data object OrganizeDownloads : Screen

    /** Settings, and below it the page of each of its entries. On the open Fold the page is beside the list. */
    data object Settings : Screen
    data object Thresholds : Screen
    data object ExcludedFolders : Screen
    data object HiddenFolders : Screen

    /** Also opened from the scan sheet of Clean. */
    data object DailyScan : Screen
    data object ScanStatus : Screen
    data object Retention : Screen

    /** The history of freed space, also opened from an empty trash. */
    data object SpaceFreed : Screen

    /** "Anteater's data": the analysis data and what the index holds. */
    data object AppData : Screen
    data object Language : Screen
    data object Appearance : Screen
    data object Haptics : Screen

    /** The diagnostic report (docs/design.md §8). */
    data object Diagnostics : Screen
    data object About : Screen
    data object Licenses : Screen
}

/** Settings or one of its pages, which read their figures while on view. */
val Screen.inSettings: Boolean
    get() = when (this) {
        Screen.Home, is Screen.Category, Screen.Storage, Screen.Compare, Screen.Compressions, Screen.StorageMap, Screen.Trash, Screen.OrganizeDownloads -> false
        Screen.Settings, Screen.Thresholds, Screen.ExcludedFolders, Screen.HiddenFolders, Screen.DailyScan, Screen.ScanStatus, Screen.Retention,
        Screen.SpaceFreed, Screen.AppData, Screen.Language, Screen.Appearance, Screen.Haptics, Screen.Diagnostics, Screen.About, Screen.Licenses,
        -> true
    }

/** Saved review state of one category while the user moves to another destination, category or the list (docs/design.md §8). */
data class CategorySession(
    val screen: Screen.Category,
    val page: List<ReviewGroup> = emptyList(),
    val remaining: Int = 0,
    val categoryLeft: Int = 0,
    val pagesAfter: Int = 0,
    val pagesDone: Int = 0,
    val handled: Int = 0,
    val lastHandled: Int = 0,
    val marked: Set<String> = emptySet(),
    /** See [ReviewState.onPhone]. */
    val onPhone: Set<String> = emptySet(),
    val skipped: Set<String> = emptySet(),
    val reviewOrder: ReviewOrder = ReviewOrder.OFF,
    val visit: List<Decision> = emptyList(),
    val holdEnd: Boolean = false,
    val lastDecision: Decision? = null,
    val pageTurn: Int = 0,
    val firstVisibleItemIndex: Int = 0,
    /** Files this visit trashed that are still in the trash, for the open Fold's finished row. */
    val trashedCount: Int = 0,
    val trashedBytes: Long = 0,
    /** Last known thumbnails for this category, so a finished row keeps its preview on the open Fold. */
    val samples: List<MediaRef> = emptyList(),
) {
    val pageNumber: Int get() = pagesDone + 1
    val pageCount: Int get() = pageNumber + pagesAfter
    val inProgress: Boolean get() = pagesDone > 0 || handled > 0 || skipped.isNotEmpty()
    val finished: Boolean get() = visit.isNotEmpty() && categoryLeft == 0

    /** The user left work here that no decision records yet: a mark changed, or the page scrolled. */
    val edited: Boolean get() = firstVisibleItemIndex > 0 || marked != page.flatMap { it.images }.filter { it.suggestTrash && !it.isFavorite }.map { it.image.path }.toSet()
}

/** What the "Free now" dialog deletes: the trash items [decision] made that are still in the trash. */
data class FreeNow(val decision: Decision, val items: List<TrashedImage>)

/** A lower retention that would purge [expiring] trashed images at the next scan, waiting for the user's confirmation. */
data class RetentionChange(val days: Int, val expiring: Int)

data class ReviewState(
    val screen: Screen = Screen.Home,
    val categories: List<CategorySummary> = emptyList(),
    /** What all the candidates can free, each image counted once. */
    val freeableBytes: Long = 0,
    /** What all video, audio and file category candidates can free, each file counted once, for the Clean tabs. */
    val videoFreeableBytes: Long = 0,
    val audioFreeableBytes: Long = 0,
    val fileFreeableBytes: Long = 0,
    /** Trash summary shown on Clean after a cleanup in this session. */
    val cleanTrashBytes: Long = 0,
    val cleanTrashNextPurge: LocalDate? = null,
    val hasCleanedInSession: Boolean = false,
    /** Per-category review state kept across destination/category switches and Fold open/close. */
    val categorySessions: Map<Screen.Category, CategorySession> = emptyMap(),
    /** Saved first visible item index of the active category grid/list. */
    val categoryScrollIndex: Int = 0,
    /** True once the user touched a category, mark, scroll or action on the open Fold, so closing keeps the review page. */
    val categoryTouched: Boolean = false,
    /** The order of the rows per tab, kept while Clean stays on screen so no row moves under a tap. */
    val stableCategoryOrder: Map<CleanTab, List<Category>> = emptyMap(),
    /** True once the first Clean overview read has completed, so cold start does not flash "nothing to clean". */
    val cleanLoaded: Boolean = false,
    /** Nothing is indexed yet, so the home screen points to "Scan now". */
    val indexEmpty: Boolean = false,
    /** The tab of Clean the home shows, the one used last. */
    val cleanTab: CleanTab = CleanTab.PHOTOS,
    /** True when the index holds at least one unreviewed video outside excluded folders. */
    val hasUnreviewedVideos: Boolean = false,
    /** The categories with a video detector and their figures, the rows of the Videos tab. */
    val videoCategories: List<CategorySummary> = emptyList(),
    /** "Scan videos" has started once, so a category of the Videos tab that is empty is empty and does not wait for it. */
    val videoScanRan: Boolean = false,
    /** The videos the video steps have not read yet, which the Videos tab says wait for "Scan videos". */
    val videosWaiting: Int = 0,
    /** The categories of the Files tab, read whichever tab shows, for the total beside its name. */
    val fileCategories: List<CategorySummary> = emptyList(),
    /** The index holds a file, reviewed or not: before that, the Files tab says files appear after the next scan. */
    val filesIndexed: Boolean = false,
    /** The categories of the Audio tab, read as [fileCategories] are. */
    val audioCategories: List<CategorySummary> = emptyList(),
    /** The index holds audio, reviewed or not: before that, the Audio tab says it appears after the next scan. */
    val audioIndexed: Boolean = false,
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
    /** The copies of the current page's groups that were files on the phone when it was shown, so one that goes later is known. */
    val onPhone: Set<String> = emptySet(),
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
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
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
    /** The kinds of scan that started and have not reached their end, so what they fill may be empty for that alone. */
    val unfinishedScans: Set<ScanKind> = emptySet(),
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
    /** A confirmation trashed nothing: the copies the page kept had gone, and it would have taken the last ones. */
    val copiesGone: Boolean = false,
    /** A favourite shared with "Move to trash after sharing" on, while its dialog asks. */
    val sharedFavorite: MediaRef? = null,
    /** Where [screen] was opened from, the latest last: what Back returns to. A destination of the bar starts it afresh. */
    val returnTo: List<Screen> = emptyList(),
    /** The diagnostic report as its screen shows it. */
    val diagnostics: String = "",
) {

    /** The destination of the bar that [screen] belongs to. */
    val destination: Destination
        get() = when (screen) {
            Screen.Home, is Screen.Category -> Destination.Clean
            Screen.Storage, Screen.Compare, Screen.Compressions, Screen.StorageMap -> Destination.Storage
            Screen.Trash -> Destination.Trash
            Screen.OrganizeDownloads -> if (returnTo.lastOrNull() == Screen.Storage) Destination.Storage else Destination.Settings
            Screen.Settings, Screen.Thresholds, Screen.ExcludedFolders, Screen.HiddenFolders, Screen.DailyScan, Screen.ScanStatus, Screen.Retention,
            Screen.SpaceFreed, Screen.AppData, Screen.Language, Screen.Appearance, Screen.Haptics, Screen.Diagnostics, Screen.About, Screen.Licenses,
            -> Destination.Settings
        }

    /** Non-empty categories in priority order, kept in [stableCategoryOrder] while Clean is open. */
    fun cleanCategoriesFor(tab: CleanTab): List<CategorySummary> {
        val raw = rawCleanCategoriesFor(tab)
        val frozen = stableCategoryOrder[tab] ?: return raw
        val rank = frozen.withIndex().associate { (i, c) -> c to i }
        return raw.sortedWith(compareBy<CategorySummary> { rank[it.category] ?: Int.MAX_VALUE }.thenByDescending { it.bytes }.thenBy { it.category.ordinal })
    }

    internal fun rawCleanCategoriesFor(tab: CleanTab): List<CategorySummary> = cleanCategories(
        tab.mediaType,
        when (tab) {
            CleanTab.PHOTOS -> categories
            CleanTab.VIDEOS -> videoCategories
            CleanTab.AUDIO -> audioCategories
            CleanTab.FILES -> fileCategories
        },
    )

    /** Total freeable bytes for [tab], counting each file at most once. */
    fun freeableBytesFor(tab: CleanTab): Long = when (tab) {
        CleanTab.PHOTOS -> freeableBytes
        CleanTab.VIDEOS -> videoFreeableBytes
        CleanTab.AUDIO -> audioFreeableBytes
        CleanTab.FILES -> fileFreeableBytes
    }

    /** The number of the review page on screen, from 1, out of [pageCount]. */
    val pageNumber: Int get() = pagesDone + 1
    val pageCount: Int get() = pageNumber + pagesAfter

    /** What the category held when it was opened, or holds now: the figure of the review header. */
    val categoryTotal: Int get() = handled + categoryLeft
}

class ReviewViewModel @JvmOverloads constructor(
    application: Application,
    private val review: Review = (application as AnteaterApp).newReview(),
    private val clock: Clock = Clock.systemDefaultZone(),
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

    /** The screen Clean was showing before the user moved to another destination, so returning to Clean restores it. */
    private var lastCleanScreen: Screen = Screen.Home

    /** Storage keeps its tab, filter and selection once it has been opened. */
    private var storageOpened = false

    /** True once the trash has been loaded at least once in this ViewModel. */
    @Volatile
    private var trashLoaded = false

    /** Background prewarm jobs started after Clean finishes its initial load. */
    private var prewarmed = false
    private var storagePrewarmJob: Job? = null
    private var trashPrewarmJob: Job? = null
    private var trashRead: Job? = null

    /** The last category opened in each Clean tab, so switching tabs on the open Fold returns to it. */
    private val lastTabCategory = mutableMapOf<CleanTab, Screen.Category>()
    private val mutableState = MutableStateFlow(ReviewState())
    private val changes = Mutex()
    private val activeLoads = AtomicInteger(0)
    val state: StateFlow<ReviewState> = mutableState.asStateFlow()

    /** Hardware HLG encoder support is fixed for the process lifetime; avoid probing MediaCodecList on every Storage reload. */
    private val hlgEncoderAvailable: Boolean by lazy { runCatching { TransformerCodec(app).encodesHlg() }.getOrDefault(false) }

    /** Fingerprint of the inputs used for the last completed Storage read, so switching back to Storage skips redundant reloads. */
    @Volatile
    private var pendingStorageKey: StorageSnapshotKey? = null

    @Volatile
    private var lastStorageKey: StorageSnapshotKey? = null

    /** Live scroll row of the open category, updated during fling without emitting a new [ReviewState] on every row. */
    private data class LiveCategoryScroll(val screen: Screen.Category, val pageTurn: Int, val index: Int)

    @Volatile
    private var liveCategoryScroll: LiveCategoryScroll? = null

    /** The Storage page's list and selection, in a state of its own (docs/design.md §8). */
    val storagePage = StorageModel(
        read = {
            val held = DeviceBatches(app).held()
            pendingStorageKey = review.storageSnapshotKey(held)
            review.storage(Build.VERSION.SDK_INT, PlatformHeicCodec.available, { hlgEncoderAvailable }, held)
        },
        device = { deviceStorageOf(app) },
        onLoaded = { lastStorageKey = pendingStorageKey },
        held = { DeviceBatches(app).held() },
    )

    init {
        viewModelScope.launch {
            CompressBatch.state.drop(1).map { withContext(Dispatchers.Default) { DeviceBatches(app).held() } }.distinctUntilChanged().collect {
                // The list will not match its key. Before the hold, so a batch cancelled while it runs still causes a new read.
                lastStorageKey = null
                storagePage.hold()
            }
        }
    }

    /** "Move to trash after sharing". Here, so a recreation of the activity behind the other app does not lose the share. */
    val shareThenTrash = ShareThenTrash(application, { app.index.media(it) }, ::sharedAndBack)

    override fun onCleared() = shareThenTrash.release()

    /**
     * Quietly warms Storage and Trash caches in the background after Clean's initial load finishes so the first
     * tap on Storage or Trash does not pay cold SQLite or FUSE listing latency. Never holds [changes] during I/O.
     */
    fun prewarm() {
        if (prewarmed) return
        prewarmed = true
        if (!storageOpened && !storagePage.state.value.loaded) {
            storagePrewarmJob = viewModelScope.launch {
                try {
                    val order = withContext(Dispatchers.IO) { app.reviewOrder.audio }
                    val firstDay = WeekFields.of(app.resources.configuration.locales[0]).firstDayOfWeek
                    if (!storageOpened && !storagePage.state.value.loaded) {
                        storagePage.open(StorageTab.VIDEOS, order, firstDay)
                    }
                    storagePage.reload()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Could not prewarm Storage", e)
                }
            }
        }
        if (!trashLoaded) {
            trashPrewarmJob = viewModelScope.launch {
                try {
                    val beforeCount = changes.withLock { changeCount }
                    val trashed = traceSuspend("Trash.list") { review.trashed() }
                    val spaceFreed = readSpaceFreed()
                    val grouped = mutableState.value.withTrashed(trashed)
                    changes.withLock {
                        if (!trashLoaded && changeCount == beforeCount) {
                            trashLoaded = true
                            mutableState.update { state ->
                                state.withGroupedTrash(grouped).copy(
                                    spaceFreed = state.spaceFreed ?: spaceFreed,
                                )
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Could not prewarm Trash", e)
                }
            }
        }
    }

    init {
        // The first read of the preferences can block, so it stays off the main thread.
        load {
            storagePage.setOrder(withContext(Dispatchers.IO) { app.reviewOrder.audio })
            withContext(Dispatchers.IO) {
                it.copy(
                    retentionDays = app.trashRetention.days,
                    hapticsEnabled = app.haptics.enabled,
                    themeMode = app.appearance.themeMode,
                    dynamicColor = app.appearance.dynamicColor,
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
     * The list is on screen, so its rows keep their order and nothing moves under a tap.
     */
    fun refresh() {
        // With a category open, the figures are those of the panel beside it: read outside the lock, its buttons stay on.
        if (state.value.screen is Screen.Category) return refreshPanelInBackground()
        refreshJob?.cancel()
        refreshJob = load {
            val lastScan = withContext(Dispatchers.IO) { app.lastScan.report }
            it.copy(indexEmpty = photosUnscanned(lastScan), lastScan = lastScan)
                .withCleanData(keepOrder = true)
        }
    }

    private var refreshJob: Job? = null
    private var panelRefreshJob: Job? = null

    /** Whether Clean's panel shows beside a category, as on the open Fold. Until the screen says otherwise, it does. */
    private var panelShown = true

    /** The open Fold shows Clean beside a category, and reads its figures again when it opens; a phone does not. */
    fun showPanel(shown: Boolean) {
        panelShown = shown
        if (shown && state.value.screen is Screen.Category) refreshPanelInBackground()
    }

    /** How many changes have started. Figures read before one of them are out of date. */
    private var changeCount = 0

    /**
     * Reads Clean's totals, rows and trash summary again for the panel of the open Fold, after the change that runs
     * has put its page on screen. It reads outside the lock of [load], so the next tap does not wait for a big trash,
     * and starts over when another change started meanwhile.
     */
    private fun refreshPanelInBackground() {
        // Apart from the panel, whose read ends with the screen.
        refreshWidgetFigures()
        // On a phone a category hides Clean, and the home reads everything again when it comes back.
        if (!panelShown && state.value.screen is Screen.Category) return
        panelRefreshJob?.cancel()
        panelRefreshJob = viewModelScope.launch {
            try {
                var written = false
                while (!written) {
                    val (before, snapshot) = changes.withLock { changeCount to mutableState.value }
                    val lastScan = withContext(Dispatchers.IO) { app.lastScan.report }
                    val read = snapshot.withSummaries().copy(lastScan = lastScan, indexEmpty = photosUnscanned(lastScan))
                    val trashed = trashFigures(review.trashed())
                    changes.withLock {
                        written = before == changeCount
                        if (written) mutableState.update { it.withSummariesOf(read).withKeptOrder(previous = it, keep = true).withLiveTrashSummary(trashed) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not read the figures of Clean", e)
            }
        }
    }

    /** A change made on any screen affects a widget on the launcher, also when the app is left right after it. */
    private fun refreshWidgetFigures() = app.widgetFigures.requestRefresh(review::cleanOverviews)

    /** The home loads itself when it comes up, which is what granting access does, so only another screen needs this. */
    fun refreshAfterAccessGranted() {
        if (state.value.screen != Screen.Home) refresh()
    }

    fun open(category: Category, mediaType: MediaType = MediaType.IMAGE, touched: Boolean = true) = load {
        val target = Screen.Category(category, mediaType)
        val saved = it.savingCurrentCategory()
        saved.categorySessions[target]?.let { existing ->
            mutableState.value = saved.previewingSession(target, existing, touched = touched)
        }
        saved.opened(category, mediaType, touched = touched).copy(returnTo = emptyList())
    }

    /** Opens the first non-empty category of [cleanTab] when entering the open Fold, untouched until the user interacts. */
    fun ensureFoldCategory() = load { state ->
        if (state.screen != Screen.Home) return@load state
        val tab = state.cleanTab
        if (tab == CleanTab.VIDEOS && !state.videoScanRan) return@load state
        val remembered = lastTabCategory[tab]
        val candidates = state.cleanCategoriesFor(tab)
        val target = when {
            remembered != null && (candidates.any { it.category == remembered.category } || state.categorySessions[remembered]?.finished == true) -> remembered
            candidates.isNotEmpty() -> Screen.Category(candidates.first().category, tab.mediaType)
            else -> null
        } ?: return@load state
        val opened = state.opened(target.category, target.mediaType, touched = false)
        // An Undo still pending on the list is the latest one, as when a category comes back from another destination.
        opened.copy(lastDecision = state.lastDecision ?: opened.lastDecision, lastExclusion = state.lastExclusion)
    }

    /**
     * False for a tap made on a category that is no longer the one open: it waited while another one loaded, and
     * must not land there. A null [on] is a caller with no category of its own.
     */
    private fun ReviewState.isOn(on: Screen.Category?) = on == null || screen == on

    /** Marks the open category as touched, so closing the Fold keeps its review page. */
    fun touchCategory(on: Screen.Category? = null) = queue { state ->
        if (!state.isOn(on) || state.screen !is Screen.Category || state.categoryTouched) state else state.copy(categoryTouched = true)
    }

    /** Records the live scroll index while flinging, without emitting a new [ReviewState] until scrolling settles or navigation saves the session. */
    fun recordCategoryScroll(index: Int, on: Screen.Category, pageTurn: Int) {
        val current = state.value
        if (current.screen == on && current.pageTurn == pageTurn) {
            liveCategoryScroll = LiveCategoryScroll(on, pageTurn, index)
        }
    }

    /** Saves the first visible item of the open category, for when the user comes back to it. */
    fun saveCategoryScroll(index: Int, on: Screen.Category? = null) = queue { state ->
        val current = state.screen as? Screen.Category ?: return@queue state
        if (!state.isOn(on) || state.categoryScrollIndex == index) return@queue state
        liveCategoryScroll = null
        val session = state.categorySessions[current]?.copy(firstVisibleItemIndex = index)
        state.copy(
            categoryScrollIndex = index,
            categorySessions = if (session != null) state.categorySessions + (current to session) else state.categorySessions,
        )
    }

    /** Called when the Fold closes: resets any untouched auto-selected category back to Home, whatever screen is open. */
    fun collapseFromFold() = load { state ->
        if (state.categoryTouched) return@load state
        lastCleanScreen = Screen.Home
        // Nor does Back lead to it from a page opened over it.
        val closed = state.copy(returnTo = state.returnTo.map { if (it is Screen.Category) Screen.Home else it })
        if (closed.screen is Screen.Category) {
            // Nothing was decided in an untouched category: a pending Undo is from elsewhere, and stays.
            closed.savingCurrentCategory().home(keepUndo = true)
        } else {
            closed
        }
    }

    /** The end page's way to the next category. [turn] is the page it was on, so a second tap opens nothing. */
    fun openNext(turn: Int, category: Category, on: Screen.Category? = null) = load { state ->
        val current = state.screen as? Screen.Category ?: return@load state
        if (!state.isOn(on) || state.pageTurn != turn) state else state.opened(category, current.mediaType, touched = true).copy(pageTurn = turn + 1, returnTo = emptyList())
    }

    /** [returning] brings back the category Clean was showing, from another destination: nothing of it changes. */
    private suspend fun ReviewState.opened(category: Category, mediaType: MediaType, touched: Boolean, returning: Boolean = false): ReviewState {
        val saved = savingCurrentCategory()
        liveCategoryScroll = null
        val target = Screen.Category(category, mediaType)
        lastCleanScreen = target
        lastTabCategory[mediaType.tab] = target
        val existing = saved.categorySessions[target]
        if (existing != null) {
            val firstPass = pageFor(category, saved, skipped = existing.skipped, grouping = existing.reviewOrder, mediaType = mediaType)
            // Opened again with nothing but skipped files left: they come back, as the end page says. The visit's Undo stays.
            val resetSkips = !returning && firstPass.groups.isEmpty() && existing.skipped.isNotEmpty()
            val effectiveSkipped = if (resetSkips) emptySet() else existing.skipped
            val livePage = if (resetSkips) pageFor(category, saved, skipped = emptySet(), grouping = existing.reviewOrder, mediaType = mediaType) else firstPass
            val prevState = saved.copy(page = existing.page, marked = existing.marked, onPhone = existing.onPhone)
            val liveDecision = existing.lastDecision?.takeIf { review.stillTrashed(it.items).isNotEmpty() || it.kept.isNotEmpty() }
            val restored = saved.copy(
                screen = target,
                cleanTab = mediaType.tab,
                // Coming back from another destination, the Undo still pending is the latest one, also one of Storage's.
                lastDecision = saved.lastDecision.takeIf { returning } ?: liveDecision,
                lastExclusion = saved.lastExclusion.takeIf { returning },
                skipped = effectiveSkipped,
                reviewOrder = existing.reviewOrder,
                pagesDone = if (resetSkips) 0 else existing.pagesDone,
                handled = if (resetSkips) 0 else existing.handled,
                lastHandled = if (resetSkips) 0 else existing.lastHandled,
                visit = existing.visit,
                end = null,
                holdEnd = existing.holdEnd,
                pageTurn = existing.pageTurn,
                categoryScrollIndex = if (resetSkips) 0 else existing.firstVisibleItemIndex,
                categoryTouched = touched || existing.inProgress || existing.finished || existing.edited,
            ).showing(livePage, keepMarksOf = prevState)
            return restored.syncingCurrentSession()
        }
        val grouping = app.reviewOrder[category]
        val fresh = saved.copy(
            screen = target,
            cleanTab = mediaType.tab,
            lastDecision = null,
            lastExclusion = null,
            skipped = emptySet(),
            reviewOrder = grouping,
            pagesDone = 0,
            handled = 0,
            lastHandled = 0,
            visit = emptyList(),
            end = null,
            holdEnd = false,
            categoryScrollIndex = 0,
            categoryTouched = touched,
        ).showing(pageFor(category, saved, skipped = emptySet(), grouping = grouping, mediaType = mediaType))
        return fresh.syncingCurrentSession()
    }

    /** Leaves the end page for Clean, on [tab], dropping the finished category's session so skipped files return on reopen. */
    fun leaveEnd(tab: CleanTab, on: Screen.Category? = null) = load { state ->
        if (!state.isOn(on)) return@load state
        app.cleanTab.tab = tab
        val finished = state.screen as? Screen.Category
        lastCleanScreen = Screen.Home
        if (finished != null && lastTabCategory[finished.mediaType.tab] == finished) {
            lastTabCategory.remove(finished.mediaType.tab)
        }
        val cleaned = if (finished != null) state.copy(categorySessions = state.categorySessions - finished) else state
        cleaned.copy(cleanTab = tab, returnTo = emptyList()).home()
    }

    /** Shows the files an Undo brought back, where others stayed in the trash. */
    fun reviewAgain(on: Screen.Category? = null) = load { if (it.holdEnd && it.isOn(on)) it.copy(holdEnd = false, pageTurn = it.pageTurn + 1).syncingCurrentSession() else it }

    /**
     * Brings back every file the category sent to the trash since it was opened, on all its pages, through the trash.
     * Those restored or deleted for good in the meantime are left out. The ones that cannot come back stay in the trash
     * and on the end page, to try again. [turn] is the page the button was on, so a second tap does nothing.
     */
    fun undoCategory(turn: Int, on: Screen.Category? = null) = load { state ->
        val screen = state.screen as? Screen.Category ?: return@load state
        val category = screen.category
        if (!state.isOn(on) || state.end == null || state.pageTurn != turn) return@load state
        val items = review.stillTrashed(state.visit.flatMap { it.items })
        if (items.isEmpty()) return@load state
        val decision = joined(state.visit, items)
        val stayed = review.undo(decision)
        refreshWidgetFigures()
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
            categoryScrollIndex = 0,
        ).showing(pageFor(category, state, skipped = emptySet())).withCleanData(keepOrder = true).syncingCurrentSession()
    }

    /** Shows a saved [CategorySession] immediately so tab and category switches do not wait for page refresh. */
    private fun ReviewState.previewingSession(target: Screen.Category, existing: CategorySession, touched: Boolean): ReviewState = copy(
        screen = target,
        cleanTab = target.mediaType.tab,
        page = existing.page,
        remaining = existing.remaining,
        categoryLeft = existing.categoryLeft,
        pagesAfter = existing.pagesAfter,
        pagesDone = existing.pagesDone,
        handled = existing.handled,
        lastHandled = existing.lastHandled,
        marked = existing.marked,
        onPhone = existing.onPhone,
        skipped = existing.skipped,
        reviewOrder = existing.reviewOrder,
        visit = existing.visit,
        holdEnd = existing.holdEnd,
        pageTurn = existing.pageTurn,
        categoryScrollIndex = existing.firstVisibleItemIndex,
        categoryTouched = touched || existing.inProgress || existing.finished || existing.edited,
        returnTo = emptyList(),
    )

    /** The tab Clean opens on from now on, and shows now. On the open Fold, selects its first (or last) category. */
    fun selectCleanTab(tab: CleanTab, openFold: Boolean = false) {
        app.cleanTab.tab = tab
        // A queued tap may land on a category, which must save its session before leaving.
        val current = state.value
        val ready = current.screen == Screen.Home && current.cleanLoaded
        if (!openFold && ready && !changes.isLocked) {
            queue { it.copy(cleanTab = tab, returnTo = emptyList()) }
            return
        }
        load { state ->
            val saved = state.savingCurrentCategory()
            val selected = saved.copy(cleanTab = tab, returnTo = emptyList())
            if (!openFold && saved.screen is Screen.Category) return@load selected.home()
            val updated = if (saved.cleanLoaded) {
                selected
            } else {
                selected.withFileSummary().withAudioSummary()
            }
            if (!openFold) {
                updated
            } else {
                if (tab == CleanTab.VIDEOS && !updated.videoScanRan) {
                    lastCleanScreen = Screen.Home
                    updated.copy(screen = Screen.Home)
                } else {
                    val remembered = lastTabCategory[tab]
                    val candidates = updated.cleanCategoriesFor(tab)
                    val target = when {
                        remembered != null && (candidates.any { it.category == remembered.category } || updated.categorySessions[remembered]?.finished == true) -> remembered
                        candidates.isNotEmpty() -> Screen.Category(candidates.first().category, tab.mediaType)
                        else -> null
                    }
                    if (target != null) {
                        val existing = updated.categorySessions[target]
                        if (existing != null) {
                            mutableState.value = updated.previewingSession(target, existing, touched = false)
                        } else if (updated.cleanLoaded) {
                            mutableState.value = updated
                        }
                        updated.opened(target.category, target.mediaType, touched = false)
                    } else {
                        lastCleanScreen = Screen.Home
                        updated.copy(screen = Screen.Home)
                    }
                }
            }
        }
    }

    /** "Storage" as the user left it. The page shows at once; skips re-reading the index if nothing changed since the last load. */
    fun openStorage() {
        trashRead?.cancel()
        if (!storageOpened) {
            storageOpened = true
            if (!storagePage.state.value.loaded && storagePrewarmJob?.isActive != true) {
                storagePage.open(StorageTab.VIDEOS, storagePage.state.value.order, WeekFields.of(app.resources.configuration.locales[0]).firstDayOfWeek)
            }
        }
        queue { it.savingCurrentCategory().copy(screen = Screen.Storage, returnTo = emptyList()) }
        reloadStorage(force = false)
    }

    /** Opens a page of Storage's: [Screen.Compare] or [Screen.Compressions]. Back returns to it. */
    fun openOverStorage(screen: Screen) {
        storageRead?.cancel()
        queue { if (it.screen == Screen.Storage) it.copy(screen = screen, returnTo = it.returnTo + it.screen, lastDecision = null, lastExclusion = null) else it }
    }

    /** Leaves [page], if it still shows: it closes itself once, however many times it asks. */
    fun closeOverStorage(page: Screen) {
        load { if (it.screen == page) it.steppingBack(it.returnTo) else it }
    }

    /**
     * Reads Storage's files again, if it shows, outside [changes] so tab and destination taps never block on it.
     * A newer call, a mutation on Storage, or leaving the page cancels an in-flight read.
     */
    fun reloadStorage(force: Boolean = true) {
        storageRead?.cancel()
        if (force) storagePrewarmJob?.cancel()
        storageRead = viewModelScope.launch {
            var showedLoading = false
            try {
                // Wait for any queued navigation/mutation to commit before checking screen and snapshot key.
                changes.withLock {}
                if (mutableState.value.screen != Screen.Storage) return@launch
                if (!force) storagePrewarmJob?.join()
                if (mutableState.value.screen != Screen.Storage) return@launch
                val upToDate = !force &&
                    storagePage.state.value.loaded &&
                    lastStorageKey != null &&
                    review.storageSnapshotKey(DeviceBatches(app).held()) == lastStorageKey
                if (upToDate) {
                    storagePage.refreshDevice()
                } else {
                    if (!storagePage.state.value.loaded || force) {
                        if (mutableState.value.screen == Screen.Storage) {
                            showedLoading = true
                            activeLoads.incrementAndGet()
                            mutableState.update { if (it.screen == Screen.Storage) it.copy(loading = true) else it }
                        }
                    }
                    storagePage.reload()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not read Storage", e)
                mutableState.update { it.copy(changeFailed = true) }
            } finally {
                if (showedLoading) {
                    val stillLoading = activeLoads.decrementAndGet() > 0
                    mutableState.update { it.copy(loading = stillLoading) }
                }
            }
        }
    }

    /** Every way out of Storage cancels it, so none waits for its files to be read. */
    private var storageRead: Job? = null

    fun setStorageOrder(order: ReviewOrder) {
        storagePage.setOrder(order)
        app.reviewOrder.audio = order
    }

    /**
     * Trashes or keeps [paths], the selection the user saw on Storage, so a second tap finds it cleared and does nothing.
     * As on the videos, a favourite the gallery marked since the list was read stops the trash (§6.2).
     */
    fun applyStorage(paths: Set<String>, trash: Boolean) {
        storageRead?.cancel()
        load { state ->
            val page = storagePage.state.value
            val chosen = page.chosen
            if (state.screen != Screen.Storage || paths.isEmpty() || paths != page.selected) return@load state
            val files = chosen.map { it.file }
            if (trash) {
                app.favoritesCache.invalidate()
                val confirmed = chosen.filter { it.favorite }.map { it.file.path }
                if (!confirmed.containsAll(review.favoritesAmong(files))) {
                    storagePage.reload()
                    return@load state.copy(favoriteAppeared = true)
                }
            }
            val decision = if (trash) review.apply(files, emptyList()) else review.apply(emptyList(), files)
            storagePage.reload(acted = paths)
            refreshWidgetFigures()
            state.copy(lastDecision = decision)
        }
    }

    /** Remembered for the category, and applied to the page at once. The user's marks on images that stay on the page stay. */
    fun setReviewOrder(grouping: ReviewOrder, on: Screen.Category? = null) = load { state ->
        if (!state.isOn(on)) return@load state
        val category = (state.screen as? Screen.Category)?.category ?: return@load state
        if (grouping !in ReviewOrder.optionsFor(category)) return@load state
        app.reviewOrder[category] = grouping
        liveCategoryScroll = null
        state.copy(reviewOrder = grouping, categoryScrollIndex = 0, categoryTouched = true)
            .showing(pageFor(category, state, grouping = grouping), keepMarksOf = state)
            .syncingCurrentSession()
    }

    /**
     * The screen comes up at once with cached items (or empty and loading on the first cold visit) and refreshes off
     * [changes] so day, tab and destination taps never wait on FUSE trash listings. A read that fails puts back the
     * screen the user was on, as any failed change leaves it.
     */
    fun openTrash() {
        storageRead?.cancel()
        if (mutableState.value.screen == Screen.Trash) return
        trashRead?.cancel()
        trashRead = viewModelScope.launch {
            var before: ReviewState? = null
            var beforeCount = 0
            var holdingLoad = false
            try {
                val entered = changes.withLock {
                    val current = mutableState.value
                    if (current.screen == Screen.Trash) return@withLock false
                    changeCount++
                    beforeCount = changeCount
                    before = current
                    val showLoading = !trashLoaded
                    if (showLoading) {
                        activeLoads.incrementAndGet()
                        holdingLoad = true
                    }
                    mutableState.value = current.savingCurrentCategory().copy(
                        screen = Screen.Trash,
                        returnTo = emptyList(),
                        loading = showLoading || activeLoads.get() > 0,
                    )
                    true
                }
                if (!entered) return@launch
                val trashed = traceSuspend("Trash.list") { review.trashed() }
                val spaceFreed = readSpaceFreed()
                val grouped = mutableState.value.withTrashed(trashed)
                val paths = trashed.mapTo(HashSet()) { it.file.path }
                changes.withLock {
                    val stillLoading = if (holdingLoad) {
                        holdingLoad = false
                        activeLoads.decrementAndGet() > 0
                    } else {
                        activeLoads.get() > 0
                    }
                    val current = mutableState.value
                    if (current.screen == Screen.Trash && changeCount == beforeCount) {
                        trashLoaded = true
                        val keptDay = current.trashDay?.takeIf { day -> grouped.trashDays.any { it.date == day } }
                        mutableState.value = current.withGroupedTrash(grouped).copy(
                            trashDay = keptDay,
                            selected = if (current.trashDay != null && keptDay == null) emptySet() else current.selected intersect paths,
                            spaceFreed = spaceFreed,
                            loading = stillLoading,
                        )
                    } else if (!stillLoading) {
                        mutableState.update { it.copy(loading = false) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not read the trash", e)
                changes.withLock {
                    val stillLoading = if (holdingLoad) {
                        holdingLoad = false
                        activeLoads.decrementAndGet() > 0
                    } else {
                        activeLoads.get() > 0
                    }
                    val prev = before
                    if (prev != null && mutableState.value.screen == Screen.Trash && changeCount == beforeCount) {
                        mutableState.value = prev.copy(loading = stillLoading, changeFailed = true)
                    } else if (!stillLoading) {
                        mutableState.update { it.copy(loading = false) }
                    }
                }
            } finally {
                if (holdingLoad) {
                    holdingLoad = false
                    val stillLoading = activeLoads.decrementAndGet() > 0
                    mutableState.update { it.copy(loading = stillLoading) }
                }
            }
        }
    }

    private fun ReviewState.withGroupedTrash(grouped: ReviewState): ReviewState = copy(
        trashed = grouped.trashed,
        trashDays = grouped.trashDays,
        trashExpiry = grouped.trashExpiry,
        trashNow = grouped.trashNow,
        trashToday = grouped.trashToday,
        trashZone = grouped.trashZone,
    )

    /** The trash page's list read again. What left the trash meanwhile leaves the selection. */
    private suspend fun ReviewState.withTrashList(trashed: List<TrashedImage>): ReviewState {
        val updated = withTrashed(trashed)
        val paths = trashed.mapTo(HashSet()) { it.file.path }
        return updated.copy(selected = if (trashDay != null && updated.trashDay == null) emptySet() else selected intersect paths, spaceFreed = readSpaceFreed())
    }

    /** Re-reads the trash and recomputes day grouping off the main thread when the calendar day or time zone changes. */
    fun refreshTrashClock(now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()) {
        val today = now.atZone(zone).toLocalDate()
        val current = mutableState.value
        if (today == current.trashToday && zone == current.trashZone) return
        load { state ->
            if (today == state.trashToday && zone == state.trashZone) return@load state
            trashRead?.cancel()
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

    /** The gear: Settings over the page on view, which Back returns to. */
    fun openSettings() {
        storageRead?.cancel()
        trashRead?.cancel()
        load {
            val opened = it.savingCurrentCategory().copy(screen = Screen.Settings, returnTo = it.returnTo + it.screen, storage = null)
            mutableState.value = opened
            opened.withSettings()
        }
        refreshSettingsFigures()
    }

    /**
     * The page of a Settings entry, from its list, from another entry beside the list on the open Fold, or from elsewhere:
     * "Organize Downloads" from Storage, the daily scan from the scan sheet, the freed space from an empty trash. Back returns
     * there.
     */
    fun openSettingsPage(page: Screen) {
        storageRead?.cancel()
        trashRead?.cancel()
        val alreadyInSettings = state.value.destination == Destination.Settings
        val figuresMissing = state.value.storage == null || state.value.coverage == null
        load { state ->
            val inSettings = state.destination == Destination.Settings
            val returnTo = when {
                state.screen == page -> state.returnTo
                // Another entry of the list beside the page takes its place, and that of a step below it, however they were reached.
                inSettings && state.screen != Screen.Settings -> state.returnTo.dropLastWhile { it != Screen.Settings && (it.inSettings || it == Screen.OrganizeDownloads) }
                else -> state.returnTo + state.screen
            }
            val showing = state.savingCurrentCategory().copy(screen = page, returnTo = returnTo, storage = state.storage.takeIf { inSettings })
            if (page != Screen.Diagnostics && page != Screen.Thresholds) mutableState.value = showing
            val opened = showing.withSettings()
            when (page) {
                Screen.Thresholds -> opened.withThresholdCounts()
                Screen.Diagnostics -> opened.copy(diagnostics = report())
                else -> opened
            }
        }
        if (page != Screen.OrganizeDownloads && (!alreadyInSettings || figuresMissing)) refreshSettingsFigures()
    }

    /** Reads settings again after a scan changed something. Does nothing once the user has left it, even if this was queued before. */
    fun reloadSettings() {
        load { if (it.destination == Destination.Settings) it.withSettings() else it }
        refreshSettingsFigures()
    }

    private suspend fun ReviewState.withSettings(): ReviewState = withContext(Dispatchers.IO) {
        copy(
            excludedFolders = app.index.excludedFolders(),
            embeddingCount = app.index.embeddingCount(),
            spaceFreed = app.spaceFreed.records(),
            shownHiddenFolders = app.hiddenFolders.shown,
            thresholds = app.thresholds.values,
            videoThresholds = app.thresholds.videoValues,
            audioThresholds = app.thresholds.audioValues,
        )
    }

    /** The figures that are slow to read, filled in once the page is up. */
    private fun refreshSettingsFigures() {
        refreshStorage()
        refreshHiddenFolders()
        refreshScanStatus()
    }

    private fun refreshHiddenFolders() {
        hiddenFoldersJob?.cancel()
        hiddenFoldersJob = viewModelScope.launch {
            val summaries = withContext(Dispatchers.Default) { review.hiddenFolderSummaries() }
            queue { if (it.destination == Destination.Settings) it.copy(hiddenFolders = summaries) else it }
        }
    }

    private var hiddenFoldersJob: Job? = null

    /** Read again each time: the trash and the compression write it in the background. */
    fun openSpaceFreed() = openSettingsPage(Screen.SpaceFreed)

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
        queue { if (it.destination == Destination.Settings) it.copy(coverage = coverage, lastScan = lastScan, lastScanFailed = lastScanFailed) else it }
    }

    /**
     * Measures outside the lock of [load]: it only reads, so Back and other changes need not wait for a big trash.
     * The sizes are kept only if settings is still open, and are written in the order of the loads before them.
     */
    private fun refreshStorage(after: Job? = null) = viewModelScope.launch {
        after?.join()
        val storage = withContext(Dispatchers.Default) { measureStorage(app, review) }
        queue { if (it.destination == Destination.Settings) it.copy(storage = storage) else it }
    }

    /** Hides the folder of a category's image or of a file of Storage, subfolders included, and shows the page again without it. */
    fun excludeFolder(image: MediaRef) {
        storageRead?.cancel()
        load { state ->
            val category = (state.screen as? Screen.Category)?.category
            if (category == null && state.screen != Screen.Storage) return@load state
            val folder = review.excludeFolderOf(image)
            val shown = if (category != null) state.showing(pageFor(category, state), keepMarksOf = state) else state.also { storagePage.reload() }
            if (category != null) refreshPanelInBackground() else refreshWidgetFigures()
            shown.copy(lastExclusion = folder)
        }
    }

    /** Hides the folder from the storage map and from the review, subfolders included. The map starts again from its root. */
    fun excludeFolder(folder: String) = load { state ->
        review.excludeFolder(folder)
        refreshWidgetFigures()
        state.copy(storageMap = storageMapRoot(), lastExclusion = folder)
    }

    fun undoExclusion() {
        storageRead?.cancel()
        load { state ->
            val folder = state.lastExclusion ?: return@load state
            review.removeExcludedFolder(folder)
            val undone = state.copy(lastExclusion = null)
            refreshWidgetFigures()
            when (val screen = state.screen) {
                is Screen.Category -> {
                    refreshPanelInBackground()
                    undone.showing(pageFor(screen.category, state), keepMarksOf = state)
                }
                Screen.StorageMap -> undone.copy(storageMap = storageMapRoot())
                Screen.Storage -> undone.also { storagePage.reload() }
                Screen.Home -> undone.withCleanData(keepOrder = true)
                else -> if (screen.inSettings) undone.copy(excludedFolders = app.index.excludedFolders()) else undone
            }
        }
    }

    /** Dismisses [folder], the exclusion the snackbar shows, and only while it is still the last one. */
    fun dismissExclusion(folder: String) = queue { if (it.lastExclusion == folder) it.copy(lastExclusion = null) else it }

    fun removeExcludedFolder(folder: String) = load { state ->
        review.removeExcludedFolder(folder)
        refreshWidgetFigures()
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

    fun setThemeMode(mode: ThemeMode) {
        app.appearance.themeMode = mode
        queue { it.copy(themeMode = mode) }
    }

    fun setDynamicColor(enabled: Boolean) {
        app.appearance.dynamicColor = enabled
        queue { it.copy(dynamicColor = enabled) }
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
        refreshWidgetFigures()
        queue { it.copy(shownHiddenFolders = app.hiddenFolders.shown) }
        refreshIndexedFiles()
    }

    /** Reads the "Indexed audio" and "Indexed files" rows again, so a switch changes how many sit in hidden folders at once. Does nothing while the sizes are still being measured: they read the new setting. */
    private fun refreshIndexedFiles() {
        viewModelScope.launch {
            val (audio, files) = withContext(Dispatchers.Default) { review.indexedAudio() to review.indexedFiles() }
            load { state ->
                val storage = state.storage
                if (state.screen.inSettings && storage != null) {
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

    /** Made each time it opens, and kept as shown: what the user shares is what they read. */
    private suspend fun report(): String {
        val overviews = review.overviews().mapValues { (_, overview) -> overview.categories }
        val counts = overviews + mapOf(MediaType.AUDIO to review.audioCategories(), MediaType.FILE to review.fileCategories())
        return withContext(Dispatchers.IO) { diagnosticReport(counts, app.lastScan.report, app.lastScan.failed, processExits(app), app.crashes.recent()) }
    }

    fun openLicenses() = queue { it.copy(screen = Screen.Licenses, returnTo = it.returnTo + it.screen) }

    fun openOrganizeDownloads() = openSettingsPage(Screen.OrganizeDownloads)

    /**
     * Reads the counts again after a scan changed something, and for the open Fold, which shows the thresholds beside the
     * list of Settings before the user picks an entry. Does nothing once the user has left, even if this was queued before.
     */
    fun reloadThresholds() = load { if (it.screen == Screen.Thresholds || panelShown && it.screen == Screen.Settings) it.withThresholdCounts() else it }

    private suspend fun ReviewState.withThresholdCounts(): ReviewState {
        val defaultCounts = review.counts(THRESHOLDS)
        val videoDefaultCounts = review.counts(THRESHOLDS, VIDEO_THRESHOLDS, MediaType.VIDEO)
        val audioDefaultCounts = review.counts(THRESHOLDS, VIDEO_THRESHOLDS, MediaType.AUDIO, AUDIO_THRESHOLDS)
        val thresholds = app.thresholds.values
        val videoThresholds = app.thresholds.videoValues
        val audioThresholds = app.thresholds.audioValues
        val sameMedia = thresholds == THRESHOLDS && videoThresholds == VIDEO_THRESHOLDS
        return copy(
            defaultCounts = defaultCounts,
            videoDefaultCounts = videoDefaultCounts,
            audioDefaultCounts = audioDefaultCounts,
            thresholds = thresholds,
            thresholdCounts = if (sameMedia) defaultCounts else review.counts(thresholds, videoThresholds),
            videoThresholds = videoThresholds,
            videoThresholdCounts = if (sameMedia) videoDefaultCounts else review.counts(thresholds, videoThresholds, MediaType.VIDEO),
            audioThresholds = audioThresholds,
            audioThresholdCounts = if (audioThresholds == AUDIO_THRESHOLDS) audioDefaultCounts else review.counts(thresholds, videoThresholds, MediaType.AUDIO, audioThresholds),
        )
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

    /** The Videos tab's scan state, unreviewed presence and waiting count. */
    private suspend fun ReviewState.withVideos(): ReviewState = copy(
        videoScanRan = withContext(Dispatchers.IO) { app.videoScans.ran },
        hasUnreviewedVideos = review.hasUnreviewedVideos(),
        videosWaiting = app.index.videosWaiting(),
    )

    /** The Files tab's categories and freeable total. */
    private suspend fun ReviewState.withFileSummary(overview: Overview? = null): ReviewState {
        val summary = overview ?: review.fileOverview()
        val hasFiles = review.hasFiles()
        return copy(fileCategories = summary.categories, fileFreeableBytes = summary.freeableBytes, filesIndexed = hasFiles)
    }

    /** The Audio tab's categories and freeable total. */
    private suspend fun ReviewState.withAudioSummary(overview: Overview? = null): ReviewState {
        val summary = overview ?: review.audioOverview()
        val hasAudio = review.hasAudio()
        return copy(audioCategories = summary.categories, audioFreeableBytes = summary.freeableBytes, audioIndexed = hasAudio)
    }

    private fun ReviewState.withOverviews(overviews: Map<MediaType, Overview>): ReviewState {
        val photos = overviews.getValue(MediaType.IMAGE)
        val videos = overviews.getValue(MediaType.VIDEO)
        return copy(
            categories = photos.categories,
            freeableBytes = photos.freeableBytes,
            videoCategories = videos.categories,
            videoFreeableBytes = videos.freeableBytes,
        )
    }

    private suspend fun ReviewState.withCleanOverviews(): ReviewState {
        val overviews = app.widgetFigures.record(review::cleanOverviews)
        return withOverviews(overviews).withVideos()
            .withFileSummary(overviews.getValue(MediaType.FILE))
            .withAudioSummary(overviews.getValue(MediaType.AUDIO))
    }

    /** Every figure of Clean read again from the index. */
    private suspend fun ReviewState.withSummaries(): ReviewState = withCleanOverviews().withScanOutcome().copy(cleanLoaded = true)

    /** What Clean needs besides the index to say a type is clean, and the total it shows then. */
    private suspend fun ReviewState.withScanOutcome(): ReviewState = withContext(Dispatchers.IO) {
        copy(lastScanFailed = app.lastScan.failed, unfinishedScans = ScanKind.entries.filterTo(HashSet()) { app.lastScan.unfinished(it) }, spaceFreed = app.spaceFreed.records())
    }

    /** The figures of Clean [read] outside the lock, and nothing else of it: marks and selections may have changed since. */
    private fun ReviewState.withSummariesOf(read: ReviewState) = copy(
        categories = read.categories,
        freeableBytes = read.freeableBytes,
        videoCategories = read.videoCategories,
        videoFreeableBytes = read.videoFreeableBytes,
        audioCategories = read.audioCategories,
        audioFreeableBytes = read.audioFreeableBytes,
        fileCategories = read.fileCategories,
        fileFreeableBytes = read.fileFreeableBytes,
        hasUnreviewedVideos = read.hasUnreviewedVideos,
        videoScanRan = read.videoScanRan,
        videosWaiting = read.videosWaiting,
        audioIndexed = read.audioIndexed,
        filesIndexed = read.filesIndexed,
        lastScan = read.lastScan,
        indexEmpty = read.indexEmpty,
        lastScanFailed = read.lastScanFailed,
        unfinishedScans = read.unfinishedScans,
        spaceFreed = read.spaceFreed,
        cleanLoaded = true,
    )

    /**
     * Clean read again: totals, rows and trash summary, off the main thread. The rows follow priority and size when the user
     * comes to Clean, and keep their order with [keepOrder], while the list is on screen.
     */
    private suspend fun ReviewState.withCleanData(keepOrder: Boolean = false): ReviewState {
        val ordered = withSummaries().withKeptOrder(previous = this, keep = keepOrder)
        val needsTrash = trashedByCategory.isNotEmpty() || ordered.categorySessions.values.any { it.visit.isNotEmpty() }
        val trashed = if (needsTrash) review.trashed() else emptyList()
        return ordered.withLiveTrashSummary(trashFigures(trashed))
    }

    /**
     * The order of the rows of each tab, from the one [previous] showed: rows stay, the finished ones too, and new
     * categories go to the end. Without [keep], only a tab with a finished row holds its order, so that row stays in
     * its place; the others follow priority and size.
     */
    private fun ReviewState.withKeptOrder(previous: ReviewState, keep: Boolean): ReviewState {
        val order = CleanTab.entries.mapNotNull { tab ->
            val finished = categorySessions.values.filter { it.screen.mediaType == tab.mediaType && it.finished }.map { it.screen.category }
            if (!keep && finished.isEmpty()) return@mapNotNull null
            val live = rawCleanCategoriesFor(tab).map { it.category }
            val shown = previous.stableCategoryOrder[tab]?.takeIf { it.isNotEmpty() }
                ?: (previous.rawCleanCategoriesFor(tab).map { it.category } + finished)
            tab to (shown.filter { it in live || it in finished } + live + finished).distinct()
        }.toMap()
        return copy(stableCategoryOrder = order)
    }

    /**
     * The trash as Clean looks things up in it, by original and date: restored in the Trash page and put back by that
     * restore's Undo, a file is in a new item.
     */
    private class TrashFigures(val byOriginal: Map<Pair<MediaRef, Instant>, TrashedImage>, val bytes: Long)

    /** A big trash takes a while to go through, so off the main thread. */
    private suspend fun trashFigures(trashed: List<TrashedImage>) = withContext(Dispatchers.Default) {
        TrashFigures(trashed.associateBy { it.original to it.trashedAt }, trashed.sumOf { it.original.size })
    }

    /** Updates Clean's trash summary and every saved category's live trashed count from the [trash]. */
    private fun ReviewState.withLiveTrashSummary(trash: TrashFigures): ReviewState {
        val byOriginal = trash.byOriginal
        val sessionItems = trashedByCategory.values.flatten().mapNotNull { byOriginal[it.original to it.trashedAt] }
        // The row says when today's files go, so the older files in the trash do not count.
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val sessionPurge = sessionItems.filter { it.trashedAt.atZone(zone).toLocalDate() == today }.minOfOrNull { it.purgeAt }?.atZone(zone)?.toLocalDate()
        val refreshedSessions = if (categorySessions.isEmpty()) {
            categorySessions
        } else {
            categorySessions.mapValues { (_, session) ->
                if (session.visit.isEmpty()) {
                    session.copy(trashedCount = 0, trashedBytes = 0)
                } else {
                    val live = session.visit.flatMap { it.items }.mapNotNull { byOriginal[it.original to it.trashedAt] }.distinctBy { it.file.path }
                    session.copy(trashedCount = live.size, trashedBytes = live.sumOf { it.original.size })
                }
            }
        }
        return copy(
            hasCleanedInSession = sessionItems.isNotEmpty(),
            cleanTrashBytes = if (sessionItems.isNotEmpty()) trash.bytes else 0L,
            cleanTrashNextPurge = sessionPurge,
            categorySessions = refreshedSessions,
        )
    }

    /** Saves the currently open category into [ReviewState.categorySessions] without overwriting live trash counts. */
    private fun ReviewState.savingCurrentCategory(newTrashItems: List<TrashedImage> = emptyList()): ReviewState {
        val active = screen as? Screen.Category ?: return this
        val existing = categorySessions[active]
        val existingSamples = existing?.samples.orEmpty()
        val liveSamples = cleanCategoriesFor(active.mediaType.tab).firstOrNull { it.category == active.category }?.samples.orEmpty()
        val trashedCount = when {
            visit.isEmpty() -> 0
            newTrashItems.isNotEmpty() -> (existing?.trashedCount ?: 0) + newTrashItems.size
            existing != null -> existing.trashedCount
            else -> visit.flatMap { it.items }.distinctBy { it.file.path }.size
        }
        val trashedBytes = when {
            visit.isEmpty() -> 0L
            newTrashItems.isNotEmpty() -> (existing?.trashedBytes ?: 0L) + newTrashItems.sumOf { it.original.size }
            existing != null -> existing.trashedBytes
            else -> visit.flatMap { it.items }.distinctBy { it.file.path }.sumOf { it.original.size }
        }
        val liveScroll = liveCategoryScroll?.takeIf { it.screen == active && it.pageTurn == pageTurn }?.index
        val session = CategorySession(
            screen = active,
            page = page,
            remaining = remaining,
            categoryLeft = categoryLeft,
            pagesAfter = pagesAfter,
            pagesDone = pagesDone,
            handled = handled,
            lastHandled = lastHandled,
            marked = marked,
            onPhone = onPhone,
            skipped = skipped,
            reviewOrder = reviewOrder,
            visit = visit,
            holdEnd = holdEnd,
            // An Undo of Storage's, still pending, is not the category's.
            lastDecision = lastDecision?.takeIf { it in visit },
            pageTurn = pageTurn,
            firstVisibleItemIndex = liveScroll ?: categoryScrollIndex,
            trashedCount = trashedCount,
            trashedBytes = trashedBytes,
            samples = liveSamples.ifEmpty { existingSamples },
        )
        return copy(categorySessions = categorySessions + (active to session))
    }

    private fun ReviewState.syncingCurrentSession(newTrashItems: List<TrashedImage> = emptyList()): ReviewState = savingCurrentCategory(newTrashItems)

    /**
     * A tap on a destination of the bar. Each one comes back as the user left it: moving between them drops no mark, no
     * selection and no pending Undo.
     */
    fun selectDestination(destination: Destination) {
        when (destination) {
            Destination.Clean -> {
                storageRead?.cancel()
                trashRead?.cancel()
                load { before ->
                    if (before.destination == destination) return@load before
                    val previous = lastCleanScreen as? Screen.Category
                    if (previous != null) {
                        val existing = before.categorySessions[previous]
                        if (existing != null && before.cleanLoaded) {
                            // Show the saved category immediately so switching back to Clean on the open Fold does not stall.
                            mutableState.value = before.previewingSession(previous, existing, touched = before.categoryTouched)
                        }
                        val refreshed = before.opened(previous.category, previous.mediaType, touched = before.categoryTouched, returning = true).copy(returnTo = emptyList())
                        refreshPanelInBackground()
                        return@load refreshed
                    }
                    if (!before.cleanLoaded) return@load before.showingClean().copy(returnTo = emptyList())
                    val home = before.homeScreen(keepUndo = true).copy(returnTo = emptyList())
                    mutableState.value = home
                    home.readHome()
                }
            }
            Destination.Storage -> openStorage()
            Destination.Trash -> openTrash()
            Destination.Settings -> {
                storageRead?.cancel()
                trashRead?.cancel()
                load {
                    if (it.destination == destination) return@load it
                    val opened = it.savingCurrentCategory().copy(screen = Screen.Settings, returnTo = emptyList(), storage = null)
                    mutableState.value = opened
                    opened.withSettings()
                }
                refreshSettingsFigures()
            }
        }
    }

    /**
     * A tap on a notification: the queue of compressions, or else Clean after a scan. Back returns to what the user was
     * doing, which is as they left it.
     */
    fun openFromNotification(compressions: Boolean) {
        storageRead?.cancel()
        trashRead?.cancel()
        load { state ->
            val wanted = if (compressions) state.screen == Screen.Compressions else state.destination == Destination.Clean
            if (wanted) return@load state
            val shown = if (compressions) state.savingCurrentCategory().copy(screen = Screen.Compressions) else state.showingClean()
            shown.copy(returnTo = state.returnTo + state.screen)
        }
    }

    /**
     * A tap on a widget: [category] of [tab], or the tab when it is null or has nothing left. Back returns to what the user
     * was doing, which is as they left it, and a pending Undo stays.
     */
    fun openFromLink(tab: CleanTab, category: Category?) {
        storageRead?.cancel()
        trashRead?.cancel()
        load { state ->
            withContext(Dispatchers.IO) { app.cleanTab.tab = tab }
            val target = category?.let { Screen.Category(it, tab.mediaType) }
                ?.takeIf { pageFor(it.category, state, skipped = emptySet(), mediaType = it.mediaType).total > 0 }
            val current = state.screen
            val beside = panelShown && current is Screen.Category && current.mediaType == tab.mediaType
            when {
                target != null && current == target || target == null && beside -> state
                target == null && current == Screen.Home -> state.copy(cleanTab = tab)
                else -> {
                    val shown = if (target != null) {
                        // The open Fold shows Clean's figures beside it, which another destination left as they were.
                        if (panelShown && state.destination != Destination.Clean) refreshPanelInBackground()
                        state.opened(target.category, target.mediaType, touched = true)
                    } else {
                        lastCleanScreen = Screen.Home
                        state.savingCurrentCategory().home(keepUndo = true).copy(cleanTab = tab)
                    }
                    shown.copy(
                        lastDecision = state.lastDecision ?: shown.lastDecision,
                        lastExclusion = state.lastExclusion,
                        // On the open Fold the list is beside the category, so Back does not stop on it.
                        returnTo = if (current == Screen.Home && panelShown) state.returnTo else state.returnTo + current,
                    )
                }
            }
        }
    }

    /** Clean as the user left it: the category that was open, or the list read again. */
    private suspend fun ReviewState.showingClean(): ReviewState {
        val previous = lastCleanScreen as? Screen.Category ?: return savingCurrentCategory().home(keepUndo = true)
        return opened(previous.category, previous.mediaType, touched = categoryTouched, returning = true).withCleanData()
    }

    /** The map is read again, as the index changes elsewhere, and keeps the folder the user had zoomed into when it is still there. */
    fun openStorageMap() {
        storageRead?.cancel()
        trashRead?.cancel()
        load { state ->
            val trail = storageMapRoot().toMutableList()
            for (folder in state.storageMap.drop(1)) {
                trail += trail.last().children.firstOrNull { it.path == folder.path } ?: break
            }
            val returnTo = if (state.screen == Screen.StorageMap) state.returnTo else state.returnTo + state.screen
            state.savingCurrentCategory().copy(screen = Screen.StorageMap, storageMap = trail, returnTo = returnTo)
        }
    }

    private suspend fun storageMapRoot() = traceSuspend("StorageMap.build") { listOf(buildFolderTree(review.notTrashedMedia(), review.visibleFileTotals(), review.visibleAudioTotals())) }

    fun zoomStorageMap(folder: Folder) = load { state ->
        state.copy(storageMap = state.storageMap + folder)
    }

    /**
     * One step back: out of a zoomed folder, then to where the page was opened from, and from a destination to Clean.
     * [besideList] is the open Fold, where the list of Settings shows beside its page, so Back does not stop on it.
     */
    fun back(besideList: Boolean = false) {
        // Leaving Storage or Trash does not wait for a read to end.
        if (state.value.screen == Screen.Storage) storageRead?.cancel()
        if (state.value.screen == Screen.Trash) trashRead?.cancel()
        load { state ->
            if (state.screen == Screen.StorageMap && state.storageMap.size > 1) return@load state.copy(storageMap = state.storageMap.dropLast(1))
            // Beside its list, a page of Settings has no list to go back to. A page a notification opened over Settings does.
            val beside = besideList && state.destination == Destination.Settings && state.returnTo.lastOrNull() == Screen.Settings
            val trail = if (beside) state.returnTo.dropLast(1) else state.returnTo
            state.steppingBack(trail)
        }
    }

    /** The last screen of [trail] shown again, read afresh: a scan, a move or a purge may have changed it meanwhile. */
    private suspend fun ReviewState.steppingBack(trail: List<Screen>): ReviewState {
        val target = trail.lastOrNull()
        if (target == null) {
            if (screen !is Screen.Category) return showingClean().copy(returnTo = emptyList())
            lastCleanScreen = Screen.Home
            return savingCurrentCategory().home().copy(returnTo = emptyList())
        }
        // A category being left, over whatever a notification opened it on, keeps its page and marks.
        val left = savingCurrentCategory()
        val shown = when (target) {
            Screen.Home -> {
                lastCleanScreen = Screen.Home
                left.home(keepUndo = true)
            }
            is Screen.Category -> left.opened(target.category, target.mediaType, touched = categoryTouched, returning = true).withCleanData()
            Screen.Trash -> left.copy(screen = target).withTrashList(review.trashed())
            Screen.Storage -> {
                // "Folders" and "Organize Downloads" move and exclude files. It waits for this change to end.
                reloadStorage()
                left.copy(screen = target)
            }
            else -> if (target.inSettings) {
                refreshSettingsFigures()
                left.copy(screen = target).withSettings()
            } else {
                left.copy(screen = target)
            }
        }
        return shown.copy(returnTo = trail.dropLast(1))
    }

    private suspend fun ReviewState.withThresholds(): ReviewState {
        refreshWidgetFigures()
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

    /**
     * The home read again, with what [refresh] reads: a scan reloads the home only while it shows (HomeReloads), so one that
     * moved on or ended while another screen showed has left the empty index and the last scan to read here.
     */
    private suspend fun ReviewState.home(keepUndo: Boolean = false): ReviewState = homeScreen(keepUndo).readHome()

    private fun ReviewState.homeScreen(keepUndo: Boolean): ReviewState = copy(screen = Screen.Home, page = emptyList(), marked = emptySet(), onPhone = emptySet(), visit = emptyList(), end = null, holdEnd = false, lastDecision = lastDecision.takeIf { keepUndo }, lastExclusion = lastExclusion.takeIf { keepUndo }, skipped = emptySet())

    private suspend fun ReviewState.readHome(): ReviewState {
        val lastScan = withContext(Dispatchers.IO) { app.lastScan.report }
        return copy(indexEmpty = photosUnscanned(lastScan), lastScan = lastScan).withCleanData()
    }

    /**
     * The Photos tab's first-scan state: no image indexed, or only "Scan videos" has run, which records the images it walks
     * past and analyses none. A report from a build before it reads as a photo scan, and an install that never started
     * "Scan videos" goes by the index alone.
     */
    private suspend fun photosUnscanned(lastScan: ScanReport?): Boolean = app.index.imageCount() == 0 || lastScan?.imagesAt == null && withContext(Dispatchers.IO) { app.videoScans.ran }

    /** An image that left the page while the tap waited for a change has no mark to flip. */
    fun toggle(image: MediaRef, on: Screen.Category? = null) = queue {
        if (!it.isOn(on) || it.page.none { group -> group.images.any { item -> item.image.path == image.path } }) return@queue it
        it.copy(
            marked = if (image.path in it.marked) it.marked - image.path else it.marked + image.path,
            categoryTouched = true,
        ).syncingCurrentSession()
    }

    /** Takes the marks off [paths], a whole group kept at once. Unlike [toggle], asking twice changes nothing more. */
    fun keep(paths: Set<String>, on: Screen.Category? = null) = queue {
        if (!it.isOn(on)) it else it.copy(marked = it.marked - paths, categoryTouched = true).syncingCurrentSession()
    }

    /**
     * Makes [image], a photo or a video, a gallery favourite, or takes the mark off, once the user agreed to the system dialog.
     * One marked for the trash on a page, or selected on Storage, is left alone, as the screen offers no heart for it:
     * the marks of the screen that shows count, not those another screen left behind. The page or the list on screen is not
     * read again: it keeps its items and marks, and only the heart changes. A ranking built later reads the favourites again by itself.
     */
    fun setFavorite(image: MediaRef, favorite: Boolean) {
        viewModelScope.launch {
            val shown = state.value
            if (image.path in (if (shown.screen == Screen.Storage) storagePage.state.value.selected else shown.marked)) return@launch
            val granted = try {
                askFavorite(image.path, favorite)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not ask for the favourite", e)
                false
            }
            if (granted) {
                app.favoritesCache.invalidate()
                // In turn with the reads of Storage, so one that started before the change cannot put the old heart back.
                queue {
                    changeCount++ // a read of Clean's figures that is running has the old heart
                    storagePage.setFavorite(image.path, favorite)
                    it.copy(page = it.page.withFavorite(image.path, favorite))
                }
            }
        }
    }

    private fun List<ReviewGroup>.withFavorite(path: String, favorite: Boolean) = map { group ->
        group.copy(images = group.images.map { if (it.image.path == path) it.copy(isFavorite = favorite) else it })
    }

    /**
     * Trashes [toTrash], keeps [toKeep] and shows the next page. They are what the user confirmed, so a
     * confirmation of a page that is no longer on screen, like a second tap during an apply, does nothing.
     */
    fun applyPage(toTrash: Set<String>, toKeep: Set<String>, on: Screen.Category? = null) = load { state ->
        if (!state.isOn(on)) return@load state
        val screen = state.screen as? Screen.Category ?: return@load state
        val category = screen.category
        val shown = state.page.flatMap { group -> group.images.map { it.image.path } }.toSet()
        if (toTrash != state.marked || toTrash + toKeep != shown) return@load state
        // The dialog asked about the favourites the page showed. One the gallery marked since is a favourite
        // nobody confirmed: show the page again, with its hearts and marks, and trash nothing. Files have no favourites.
        val items = state.page.flatMap { group -> group.images }
        val confirmed = items.filter { it.isFavorite }.map { it.image.path }
        if (screen.mediaType in PHOTOS_AND_VIDEOS) {
            app.favoritesCache.invalidate()
            if (!confirmed.containsAll(review.favoritesAmong(items.filter { it.image.path in toTrash }.map { it.image }))) {
                return@load state.showing(pageFor(category, state), keepMarksOf = state).copy(favoriteAppeared = true).syncingCurrentSession()
            }
        }
        // The last guard: the page may have been on screen while the gallery or a scan took the copies it kept.
        if (state.wouldLoseEveryCopy(toTrash)) {
            return@load state.showing(pageFor(category, state), keepMarksOf = state).copy(copiesGone = true).syncingCurrentSession()
        }
        val decision = review.applyPage(state.page, toTrash)
        remember(screen, decision)
        val next = state.showing(pageFor(category, state))
        // What left the category. A page whose files all stayed where they were is still the same page.
        val left = (state.categoryLeft - next.categoryLeft).coerceAtLeast(0)
        val result = next.copy(
            lastDecision = decision,
            visit = state.visit + decision,
            pageTurn = state.pageTurn + 1,
            pagesDone = state.pagesDone + if (left > 0) 1 else 0,
            handled = state.handled + left,
            lastHandled = left,
            categoryScrollIndex = 0,
            categoryTouched = true,
            hasCleanedInSession = state.hasCleanedInSession || decision.items.isNotEmpty(),
        ).syncingCurrentSession(newTrashItems = decision.items)
        refreshPanelInBackground()
        result
    }

    /** Leaves the groups [ids] for later without deciding anything: their images stay unreviewed. */
    fun skip(ids: Set<String>, on: Screen.Category? = null) = load { state ->
        if (!state.isOn(on)) return@load state
        val category = (state.screen as? Screen.Category)?.category ?: return@load state
        val skipped = state.skipped + ids
        val next = state.showing(pageFor(category, state, skipped))
        liveCategoryScroll = null
        // A skip that ends the category leads to a new page too: taps wait and its title takes focus.
        next.copy(
            skipped = skipped,
            pagesDone = state.pagesDone + 1,
            pageTurn = if (next.page.isEmpty()) state.pageTurn + 1 else state.pageTurn,
            categoryScrollIndex = 0,
            categoryTouched = true,
        ).syncingCurrentSession()
    }

    /** The user is back from sharing [image] with "Move to trash after sharing" on. A favourite asks first (D6). */
    private fun sharedAndBack(image: MediaRef) {
        load { state ->
            app.favoritesCache.invalidate()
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
        val changed = copy(lastDecision = decision, visit = visit + decision).afterShareChange().syncingCurrentSession(newTrashItems = decision.items)
        refreshPanelInBackground()
        return changed
    }

    private fun remember(category: Screen.Category, decision: Decision) {
        trashedByCategory[category] = trashedByCategory[category].orEmpty() + decision.items
    }

    /**
     * The screen read again after a file was trashed after a share, or put back. The user's marks stay as [showing] keeps them.
     */
    private suspend fun ReviewState.afterShareChange(): ReviewState {
        refreshWidgetFigures()
        return when (val screen = screen) {
            is Screen.Category -> showing(pageFor(screen.category, this), keepMarksOf = this)
            Screen.Storage -> also { storagePage.reload() }
            Screen.Home -> withCleanOverviews()
            Screen.Trash -> withTrashed(review.trashed())
            else -> this
        }
    }

    /** Undoes [decision], the one the snackbar shows, and only while it is still the last one: an older Undo must not undo a newer page. */
    fun undo(decision: Decision) {
        storageRead?.cancel()
        trashRead?.cancel()
        load { state ->
            if (state.lastDecision != decision) return@load state
            val stayed = review.undo(decision)
            val elsewhere = elsewhere(decision.items, stayed)
            // What stayed in the trash is still for the category's Undo, and nothing else of this one.
            val remainder = decision.copy(trashed = stayed, kept = emptyList(), items = decision.items.filter { it.original in stayed })
            val visit = if (decision in state.visit) state.visit - decision + listOfNotNull(remainder.takeIf { stayed.isNotEmpty() }) else state.visit
            // Also update whichever saved category session owns [decision], even if Undo was tapped from another screen.
            val updatedSessions = state.categorySessions.mapValues { (_, session) ->
                if (decision in session.visit || session.lastDecision == decision) {
                    val nextVisit = if (decision in session.visit) {
                        session.visit - decision + listOfNotNull(remainder.takeIf { stayed.isNotEmpty() })
                    } else {
                        session.visit
                    }
                    val undoneCount = (decision.items.size - stayed.size).coerceAtLeast(0)
                    val undoneBytes = (decision.items.sumOf { it.original.size } - remainder.items.sumOf { it.original.size }).coerceAtLeast(0L)
                    // A file trashed after a share is no page, so the page counters stay.
                    val pageHandled = if (decision.afterShare) 0 else session.lastHandled
                    session.copy(
                        visit = nextVisit,
                        lastDecision = if (session.lastDecision == decision) null else session.lastDecision,
                        pagesDone = (session.pagesDone - if (pageHandled > 0) 1 else 0).coerceAtLeast(0),
                        handled = (session.handled - pageHandled).coerceAtLeast(0),
                        lastHandled = session.lastHandled - pageHandled,
                        // The page that comes back is another one: it opens at its top.
                        pageTurn = session.pageTurn + 1,
                        firstVisibleItemIndex = 0,
                        trashedCount = (session.trashedCount - undoneCount).coerceAtLeast(0),
                        trashedBytes = (session.trashedBytes - undoneBytes).coerceAtLeast(0L),
                    )
                } else {
                    session
                }
            }
            val undone = state.copy(lastDecision = null, visit = visit, categorySessions = updatedSessions, stayedInTrash = stayed, stayedElsewhere = elsewhere)
            if (decision.afterShare) {
                if (state.screen is Screen.Category) refreshPanelInBackground()
                return@load undone.afterShareChange()
            }
            if (state.screen == Screen.Storage) {
                refreshWidgetFigures()
                return@load undone.also { storagePage.reload() }
            }
            if (state.screen is Screen.Trash) {
                refreshWidgetFigures()
                val trashed = review.trashed()
                return@load undone.withTrashed(trashed).withLiveTrashSummary(trashFigures(trashed))
            }
            val category = (state.screen as? Screen.Category)?.category
            if (category == null) {
                refreshPanelInBackground()
                return@load undone
            }
            // One of Storage's, undone from a category: the page is read again and its counters stay.
            if (decision !in state.visit) {
                refreshPanelInBackground()
                return@load undone.showing(pageFor(category, state), keepMarksOf = state).syncingCurrentSession()
            }
            val next = undone.showing(pageFor(category, state)).copy(
                pageTurn = state.pageTurn + 1,
                pagesDone = state.pagesDone - if (state.lastHandled > 0) 1 else 0,
                handled = state.handled - state.lastHandled,
                lastHandled = 0,
                categoryScrollIndex = 0,
            ).syncingCurrentSession()
            refreshPanelInBackground()
            next
        }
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
    fun confirmFreeNow() {
        storageRead?.cancel()
        trashRead?.cancel()
        load { state ->
            val asked = state.freeNow ?: return@load state
            review.purgeItems(asked.items)
            val trashed = review.trashed()
            val updated = state.withoutUndo(asked.decision).copy(
                freeNow = null,
                selected = state.selected - asked.items.map { it.file.path }.toSet(),
            ).withLiveTrashSummary(trashFigures(trashed))
            if (state.screen == Screen.Storage) storagePage.reload()
            if (state.screen == Screen.Trash) updated.withTrashed(trashed) else updated
        }
    }

    /** Dismisses [decision], the one the snackbar shows, and only while it is still the last one: a late dismiss must not drop the Undo of the next apply. */
    fun dismissUndo(decision: Decision) = queue { it.withoutUndo(decision) }

    /** The Undo of [decision] is gone, dismissed or deleted for good: no saved category brings it back. */
    private fun ReviewState.withoutUndo(decision: Decision) = copy(
        lastDecision = lastDecision.takeUnless { it == decision },
        categorySessions = categorySessions.mapValues { (_, session) -> if (session.lastDecision == decision) session.copy(lastDecision = null) else session },
    )

    /** Dismisses [images], the ones the snackbar shows, and only while they are still the last. */
    fun dismissStayedInTrash(images: List<MediaRef>) = queue { if (it.stayedInTrash == images) it.copy(stayedInTrash = emptyList(), stayedElsewhere = emptyList()) else it }

    /** Which of [stayed] the trash refused because their item is away from its volume, from [items], the trash items asked for. */
    private fun elsewhere(items: List<TrashedImage>, stayed: List<MediaRef>): List<MediaRef> = items.filter { it.original in stayed && it.awayFromItsVolume }.map { it.original }

    fun dismissChangeFailed() = queue { it.copy(changeFailed = false) }

    fun dismissFavoriteAppeared() = queue { it.copy(favoriteAppeared = false) }

    fun dismissCopiesGone() = queue { it.copy(copiesGone = false) }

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
    fun restoreTrashItems(items: List<TrashedImage>?) {
        trashRead?.cancel()
        load { state ->
            val currentByFile = state.trashed.associateBy { it.file.path }
            val targets = if (items != null) {
                items.mapNotNull { currentByFile[it.file.path] }
            } else {
                state.trashed.filter { it.file.path in state.selected }
            }
            if (targets.isEmpty()) return@load state
            val decision = review.restoreItems(targets)
            if (decision.restored.isNotEmpty()) refreshWidgetFigures()
            val stayed = decision.failed.map { it.original }
            val trashed = review.trashed()
            val remainingPaths = trashed.mapTo(HashSet()) { it.file.path }
            val restoredPaths = decision.restored.mapTo(HashSet()) { it.item.file.path }
            state.withTrashed(trashed).withLiveTrashSummary(trashFigures(trashed)).copy(
                selected = (state.selected - restoredPaths) intersect remainingPaths,
                lastRestore = decision.takeIf { it.restored.isNotEmpty() } ?: state.lastRestore,
                stayedInTrash = stayed,
                stayedElsewhere = elsewhere(targets, stayed),
            )
        }
    }

    /** Undoes [decision], moving the restored files back to the trash with their original trash dates. */
    fun undoRestore(decision: RestoreDecision) {
        trashRead?.cancel()
        load { state ->
            if (state.lastRestore != decision) return@load state
            val failed = review.undoRestore(decision)
            val trashed = review.trashed()
            val updated = state.withTrashed(trashed).withLiveTrashSummary(trashFigures(trashed)).copy(
                lastRestore = null,
                undoRestoreFailedCount = failed.size,
            )
            if (state.screen is Screen.Category) refreshPanelInBackground()
            updated.afterShareChange()
        }
    }

    fun dismissRestoreUndo(decision: RestoreDecision) = queue { if (it.lastRestore == decision) it.copy(lastRestore = null) else it }

    fun dismissDeleteFailed() = queue { it.copy(deleteFailedCount = 0) }

    fun dismissUndoRestoreFailed() = queue { it.copy(undoRestoreFailedCount = 0) }

    /**
     * Deletes for good the exact trash items whose files are [files], the ones the user confirmed: the selection, or the
     * whole trash. A file that could not be deleted stays visible and the user is told.
     */
    fun deleteFromTrash(files: Set<String>) {
        trashRead?.cancel()
        load { state ->
            val targets = state.trashed.filter { it.file.path in files }
            if (targets.isEmpty()) return@load state
            review.purgeItems(targets)
            val trashed = review.trashed()
            val remainingPaths = trashed.mapTo(HashSet()) { it.file.path }
            val failedCount = targets.count { it.file.path in remainingPaths }
            state.withTrashed(trashed).withLiveTrashSummary(trashFigures(trashed)).copy(
                selected = state.selected intersect remainingPaths,
                deleteFailedCount = failedCount,
                spaceFreed = readSpaceFreed(),
            )
        }
    }

    private suspend fun ReviewState.withTrashed(
        trashed: List<TrashedImage>,
        now: Instant = clock.instant(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): ReviewState = withContext(Dispatchers.Default) {
        val today = now.atZone(zone).toLocalDate()
        val unchanged = trashed == this@withTrashed.trashed && today == trashToday && zone == trashZone && (trashDays.isNotEmpty() || trashed.isEmpty())
        val days = if (unchanged) trashDays else groupTrashByDay(trashed, now, zone)
        val expiry = if (unchanged) trashExpiry else earliestExpiry(trashed, zone)
        val keptDay = trashDay?.takeIf { day -> days.any { it.date == day } }
        copy(
            trashed = trashed,
            selected = if (selected.isEmpty()) selected else selected intersect trashed.mapTo(HashSet()) { it.file.path }, // what left the trash is not selected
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
     * Shows [page], the first time or again with the marks of [keepMarksOf]. It goes by what is on the phone now, not
     * only by what the index says (docs/design.md §8): nothing is suggested in a group whose best copy is missing, and a
     * group that lost a copy since its marks, with every copy left marked, comes back with nothing marked.
     */
    private suspend fun ReviewState.showing(page: Page, keepMarksOf: ReviewState? = null): ReviewState {
        // Single-item categories have no best copy or sibling copies to verify on disk.
        val needsDiskCheck = page.groups.any { it.images.size > 1 || it.excludedBest != null || it.images.any { item -> item.isBest } }
        val onPhone = if (needsDiskCheck) stillOnPhone(page.groups) else emptySet()
        val groups = if (needsDiskCheck) {
            page.groups.map { group ->
                val best = group.images.firstOrNull { it.isBest }?.image?.path ?: group.excludedBest
                if (best == null || best in onPhone) group else group.copy(images = group.images.map { it.copy(suggestTrash = false) })
            }
        } else {
            page.groups
        }
        val marked = groups.flatMapTo(HashSet()) { marksOf(it, onPhone, keepMarksOf) }
        return copy(page = groups, remaining = page.remaining, categoryLeft = page.total, pagesAfter = page.pagesAfter, marked = marked, onPhone = onPhone)
    }

    /**
     * The marks [group] comes with. The images it suggests start marked, except gallery favourites. Those already on the
     * page of [before] keep the user's marks, unless the group suggests again, as when its best copy is back.
     */
    private fun marksOf(group: ReviewGroup, onPhone: Set<String>, before: ReviewState?): List<String> {
        val suggested = group.images.filter { it.suggestTrash && !it.isFavorite }.map { it.image.path }
        val copies = group.copies()
        val old = before?.page.orEmpty().filter { other -> other.copies().any { it in copies } }
        if (before == null || old.isEmpty() || suggested.isNotEmpty() && old.none { other -> other.images.any { it.suggestTrash } }) return suggested
        val known = old.flatMap { other -> other.images.map { it.image.path } }.toSet()
        val wasBest = old.flatMap { other -> other.images.filter { it.isBest }.map { it.image.path } }.toSet()
        val marked = group.images.filter { item ->
            val path = item.image.path
            // A copy that has just become the best one does not keep its old mark.
            if (path in known) path in before.marked && !(item.isBest && path !in wasBest) else path in suggested
        }.map { it.image.path }
        if (copies.any { it in onPhone && it !in marked }) return marked
        // Every copy left is marked. That holds only if the user marked them all, and none has gone since.
        val had = old.flatMapTo(HashSet()) { it.copies() }
        val lost = had.any { it in before.onPhone && !(it in copies && it in onPhone) }
        val automatic = marked.any { it in onPhone && it !in before.marked }
        // A single image is not a group of copies: there is no other copy to lose.
        return if ((had + copies).size > 1 && (lost || automatic)) emptyList() else marked
    }

    /** Every copy of the group the review knows of: the listed ones, and a best copy it does not list. */
    private fun ReviewGroup.copies(): List<String> = images.map { it.image.path } + listOfNotNull(excludedBest)

    /** Which copies of [groups] are files on the phone now: the gallery or the trash may have taken some since a scan. */
    private suspend fun stillOnPhone(groups: List<ReviewGroup>): Set<String> {
        val paths = groups.flatMapTo(LinkedHashSet()) { it.copies() }
        if (paths.isEmpty()) return emptySet()
        return coroutineScope {
            paths.map { path -> async(statDispatcher) { path.takeIf { File(it).isFile } } }
                .awaitAll()
                .filterNotNullTo(HashSet())
        }
    }

    /**
     * True if trashing [toTrash] would take every copy of a group still on the phone, only because the copies the page
     * kept have gone since it showed them. A user who saw them gone and marks all the others does it on purpose.
     */
    private suspend fun ReviewState.wouldLoseEveryCopy(toTrash: Set<String>): Boolean {
        if (page.none { it.images.size > 1 || it.excludedBest != null }) return false
        val now = stillOnPhone(page)
        return page.any { group ->
            val copies = group.copies()
            val left = copies.filter { it in now }
            left.isNotEmpty() && left.all { it in toTrash } && copies.any { it !in toTrash && it in onPhone && it !in now }
        }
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
            changeCount++
            val before = mutableState.value
            activeLoads.incrementAndGet()
            var holdingLoad = true
            mutableState.value = before.copy(loading = true)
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
                holdingLoad = false
                val stillLoading = activeLoads.decrementAndGet() > 0
                mutableState.value = ended.copy(loading = stillLoading)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Change failed", e)
                holdingLoad = false
                val stillLoading = activeLoads.decrementAndGet() > 0
                mutableState.value = before.copy(loading = stillLoading, changeFailed = true)
            } finally {
                if (holdingLoad) {
                    holdingLoad = false
                    val stillLoading = activeLoads.decrementAndGet() > 0
                    mutableState.update { it.copy(loading = stillLoading) }
                }
            }
        }
    }
}
