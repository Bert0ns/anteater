// What the Storage page lists and what is selected on it (docs/design.md §8). ReviewViewModel owns it and applies the selection.
package io.github.bert0ns.anteater.ui

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.storage.StorageManager
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.folders.AudioSource
import io.github.bert0ns.anteater.index.StorageItem
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.review.FILE_PAGE_SIZE
import io.github.bert0ns.anteater.review.PAGE_SIZE
import io.github.bert0ns.anteater.review.ReviewOrder
import io.github.bert0ns.anteater.review.VIDEO_PAGE_SIZE
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** The four tabs of Storage, in this order. */
enum class StorageTab(val mediaType: MediaType, val pageSize: Int) {
    PHOTOS(MediaType.IMAGE, PAGE_SIZE),
    VIDEOS(MediaType.VIDEO, VIDEO_PAGE_SIZE),
    AUDIO(MediaType.AUDIO, FILE_PAGE_SIZE),
    FILES(MediaType.FILE, FILE_PAGE_SIZE),
}

/** What the Photos and Videos tabs show. */
enum class MediaFilter { ALL, TO_REVIEW, COMPRESSIBLE }

/** The bytes of the phone's storage. */
data class DeviceStorage(val usedBytes: Long, val totalBytes: Long)

/**
 * The page of Storage on screen. The selection is by path, spans the pages of a list, and is always part of [listed]:
 * another tab or filter clears it, so the count and size on the buttons are what a tap acts on.
 */
data class StorageState(
    val tab: StorageTab = StorageTab.VIDEOS,
    /** Every file by type, largest first; null until read. */
    val files: Map<MediaType, List<StorageItem>>? = null,
    val device: DeviceStorage? = null,
    val filter: MediaFilter = MediaFilter.ALL,
    val source: AudioSource? = null,
    val kind: FileKind? = null,
    val order: ReviewOrder = ReviewOrder.SIZE,
    val firstDayOfWeek: DayOfWeek = DayOfWeek.MONDAY,
    val page: Int = 0,
    val selected: Set<String> = emptySet(),
    /** What the tab and its filter show, in order. [StorageModel] keeps it. */
    val listed: List<StorageItem> = emptyList(),
) {
    val loaded: Boolean get() = files != null

    fun of(tab: StorageTab): List<StorageItem> = files?.get(tab.mediaType).orEmpty()

    fun bytes(tab: StorageTab): Long = of(tab).sumOf { it.file.size }

    val pageCount: Int get() = maxOf(1, (listed.size + tab.pageSize - 1) / tab.pageSize)
    val shownPage: Int get() = page.coerceIn(0, pageCount - 1)
    val shown: List<StorageItem> get() = listed.drop(shownPage * tab.pageSize).take(tab.pageSize)

    /** The selected files, on every page: exactly what a trash, a keep or a compression takes. */
    val chosen: List<StorageItem> by lazy { if (selected.isEmpty()) emptyList() else listed.filter { it.file.path in selected } }

    /** The part of the selection that can get smaller. The savings were computed with the list, so this cannot be late. */
    val compressible: List<StorageItem> get() = chosen.filter { it.saving > 0 }

    /** The day, week or month [item] is listed under when the audio is sorted by date. */
    fun period(item: StorageItem): LocalDate? = item.day?.let {
        when (order) {
            ReviewOrder.DAY -> it
            ReviewOrder.WEEK -> it.with(TemporalAdjusters.previousOrSame(firstDayOfWeek))
            ReviewOrder.MONTH -> it.withDayOfMonth(1)
            ReviewOrder.OFF, ReviewOrder.SIZE -> null
        }
    }

    /** [listed] again from the files, with the selection and the page inside it. */
    internal fun relisted(): StorageState {
        val all = of(tab)
        val shown = when (tab) {
            StorageTab.PHOTOS, StorageTab.VIDEOS -> when (filter) {
                MediaFilter.ALL -> all
                MediaFilter.TO_REVIEW -> all.filterNot { it.kept }
                MediaFilter.COMPRESSIBLE -> all.filter { it.saving > 0 }
            }
            StorageTab.AUDIO -> {
                val of = if (source == null) all else all.filter { it.source == source }
                // A stable sort: the files of one period stay largest first.
                if (order == ReviewOrder.SIZE || order == ReviewOrder.OFF) of else of.sortedByDescending { period(it) }
            }
            StorageTab.FILES -> if (kind == null) all else all.filter { it.kind == kind }
        }
        val kept = if (selected.isEmpty()) selected else shown.mapNotNullTo(HashSet()) { item -> item.file.path.takeIf { it in selected } }
        // A page the list no longer has is forgotten, so a later scan does not jump back to it.
        return copy(listed = shown, selected = kept).let { it.copy(page = it.shownPage) }
    }
}

/**
 * The state of the Storage page. Choosing what to see and selecting are immediate; [reload] reads the files again, after
 * a change to them.
 */
class StorageModel(
    private val read: suspend () -> List<StorageItem>,
    private val device: suspend () -> DeviceStorage?,
) {
    private val mutableState = MutableStateFlow(StorageState())
    val state: StateFlow<StorageState> = mutableState.asStateFlow()

    /** The page as it opens on [tab]: unfiltered, on the first page, with nothing selected. */
    fun open(tab: StorageTab, order: ReviewOrder, firstDayOfWeek: DayOfWeek) {
        mutableState.value = StorageState(tab = tab, order = order, firstDayOfWeek = firstDayOfWeek)
    }

    /** Reads the files again. A selected file that left the list leaves the selection; [clearSelection] after it was acted on. */
    suspend fun reload(clearSelection: Boolean = false) {
        val files = read().groupBy { it.file.mediaType }
        val storage = device()
        mutableState.update { it.copy(files = files, device = storage, selected = if (clearSelection) emptySet() else it.selected).relisted() }
    }

    fun selectTab(tab: StorageTab) = change { if (tab == it.tab) it else it.copy(tab = tab, filter = MediaFilter.ALL, source = null, kind = null).fromTheTop() }

    fun setFilter(filter: MediaFilter) = change { if (filter == it.filter) it else it.copy(filter = filter).fromTheTop() }

    fun setSource(source: AudioSource?) = change { if (source == it.source) it else it.copy(source = source).fromTheTop() }

    fun setKind(kind: FileKind?) = change { if (kind == it.kind) it else it.copy(kind = kind).fromTheTop() }

    /** The same files in another order, so the selection stays. */
    fun setOrder(order: ReviewOrder) = change { if (order == it.order) it else it.copy(order = order, page = 0).relisted() }

    fun showPage(page: Int) = change { it.copy(page = page.coerceIn(0, it.pageCount - 1)) }

    /** A file that left the list while the tap waited has no selection to flip. */
    fun toggle(path: String) = change { state ->
        when {
            path in state.selected -> state.copy(selected = state.selected - path)
            state.listed.any { it.file.path == path } -> state.copy(selected = state.selected + path)
            else -> state
        }
    }

    fun selectPage() = change { state -> state.copy(selected = state.selected + state.shown.map { it.file.path }) }

    fun clearSelection() = change { it.copy(selected = emptySet()) }

    /** The heart of [path] after the gallery changed it, without reading the files again. */
    fun setFavorite(path: String, favorite: Boolean) = change { state ->
        state.copy(files = state.files?.mapValues { (_, items) -> items.map { if (it.file.path == path) it.copy(favorite = favorite) else it } }).relisted()
    }

    private fun StorageState.fromTheTop() = copy(page = 0, selected = emptySet()).relisted()

    private inline fun change(crossinline change: (StorageState) -> StorageState) = mutableState.update { change(it) }
}

/** The used and total bytes of the phone's storage, or null when Android does not say. */
internal suspend fun deviceStorageOf(context: Context): DeviceStorage? = withContext(Dispatchers.IO) {
    runCatching {
        val stats = context.getSystemService(StorageStatsManager::class.java)
        val total = stats.getTotalBytes(StorageManager.UUID_DEFAULT)
        DeviceStorage(total - stats.getFreeBytes(StorageManager.UUID_DEFAULT), total).takeIf { total > 0 }
    }.getOrNull()
}
