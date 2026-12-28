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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.ConcurrentHashMap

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

/** The day, week or month a file of [day] is listed under in [order], or null when the order has none. */
private fun periodOf(day: LocalDate?, order: ReviewOrder, firstDayOfWeek: DayOfWeek): LocalDate? = day?.let {
    when (order) {
        ReviewOrder.DAY -> it
        ReviewOrder.WEEK -> it.with(TemporalAdjusters.previousOrSame(firstDayOfWeek))
        ReviewOrder.MONTH -> it.withDayOfMonth(1)
        ReviewOrder.OFF, ReviewOrder.SIZE -> null
    }
}

/**
 * Every file of Storage, with each list a tab can show and every size it says, worked out once per read and off the main
 * thread. A library has tens of thousands of files, so choosing what to see and selecting only look things up here.
 * [items] come largest first.
 */
class StorageFiles(private val items: List<StorageItem>, private val firstDayOfWeek: DayOfWeek) {
    private val byType = items.groupBy { it.file.mediaType }
    private val byPath = items.associateBy { it.file.path }
    private val media = listOf(StorageTab.PHOTOS, StorageTab.VIDEOS).associateWith { tab ->
        val all = of(tab)
        mapOf(MediaFilter.ALL to all, MediaFilter.TO_REVIEW to all.filterNot { it.kept }, MediaFilter.COMPRESSIBLE to all.filter { it.saving > 0 })
    }

    /** Audio grouped by source for the default SIZE order (already largest-first); date orders are sorted lazily on first use. */
    private val audioBySize: Map<AudioSource?, List<StorageItem>> = of(StorageTab.AUDIO).let { all ->
        mapOf<AudioSource?, List<StorageItem>>(null to all) + all.groupBy { it.source }
    }
    private val audioByOrder = ConcurrentHashMap<ReviewOrder, Map<AudioSource?, List<StorageItem>>>().apply {
        put(ReviewOrder.SIZE, audioBySize)
    }
    private val files = mapOf<FileKind?, List<StorageItem>>(null to of(StorageTab.FILES)) + of(StorageTab.FILES).groupBy { it.kind }
    private val tabBytes = StorageTab.entries.associateWith { of(it).total() }
    private val sourceBytes = audioBySize.mapValues { it.value.total() }
    private val kindBytes = files.mapValues { it.value.total() }

    private fun audioFor(order: ReviewOrder): Map<AudioSource?, List<StorageItem>> = audioByOrder.computeIfAbsent(order) { key ->
        if (key == ReviewOrder.OFF || key == ReviewOrder.SIZE) {
            audioBySize
        } else {
            val all = of(StorageTab.AUDIO)
            // A stable sort: the files of one period stay largest first.
            val sorted = all.sortedByDescending { periodOf(it.day, key, firstDayOfWeek) }
            mapOf<AudioSource?, List<StorageItem>>(null to sorted) + sorted.groupBy { it.source }
        }
    }

    private fun List<StorageItem>.total() = sumOf { it.file.size }

    /** The same files with nothing to save on those a batch has still to do ([paths]), which can't be compressed a second time. */
    fun holding(paths: Set<String>): StorageFiles {
        if (paths.none { (byPath[it]?.saving ?: 0) > 0 }) return this
        return StorageFiles(items.map { if (it.file.path in paths) it.copy(saving = 0) else it }, firstDayOfWeek)
    }

    fun of(tab: StorageTab): List<StorageItem> = byType[tab.mediaType].orEmpty()

    fun item(path: String): StorageItem? = byPath[path]

    fun bytes(tab: StorageTab): Long = tabBytes.getValue(tab)

    fun bytes(source: AudioSource?): Long = sourceBytes[source] ?: 0

    fun bytes(kind: FileKind?): Long = kindBytes[kind] ?: 0

    fun listed(state: StorageState): List<StorageItem> = when (state.tab) {
        StorageTab.PHOTOS, StorageTab.VIDEOS -> media.getValue(state.tab).getValue(state.filter)
        StorageTab.AUDIO -> audioFor(state.order)[state.source].orEmpty()
        StorageTab.FILES -> files[state.kind].orEmpty()
    }

    /** Whether [listed] holds [path], without reading it through. */
    fun lists(state: StorageState, path: String): Boolean {
        val item = byPath[path] ?: return false
        if (item.file.mediaType != state.tab.mediaType) return false
        return when (state.tab) {
            StorageTab.PHOTOS, StorageTab.VIDEOS -> when (state.filter) {
                MediaFilter.ALL -> true
                MediaFilter.TO_REVIEW -> !item.kept
                MediaFilter.COMPRESSIBLE -> item.saving > 0
            }
            StorageTab.AUDIO -> state.source == null || item.source == state.source
            StorageTab.FILES -> state.kind == null || item.kind == state.kind
        }
    }
}

/**
 * The page of Storage on screen. The selection is by path, spans the pages of a list, and is always part of [listed]:
 * another tab or filter clears it, so the count and size on the buttons are what a tap acts on.
 */
data class StorageState(
    val tab: StorageTab = StorageTab.VIDEOS,
    /** Null until read. */
    val files: StorageFiles? = null,
    val device: DeviceStorage? = null,
    val filter: MediaFilter = MediaFilter.ALL,
    val source: AudioSource? = null,
    val kind: FileKind? = null,
    val order: ReviewOrder = ReviewOrder.SIZE,
    val firstDayOfWeek: DayOfWeek = DayOfWeek.MONDAY,
    val page: Int = 0,
    val selected: Set<String> = emptySet(),
    /** The hearts the gallery changed since the files were read. */
    val hearts: Map<String, Boolean> = emptyMap(),
) {
    val loaded: Boolean get() = files != null

    /** What the tab and its filter show, in order. */
    val listed: List<StorageItem> get() = files?.listed(this).orEmpty()

    fun of(tab: StorageTab): List<StorageItem> = files?.of(tab).orEmpty()

    fun bytes(tab: StorageTab): Long = files?.bytes(tab) ?: 0

    val pageCount: Int get() = maxOf(1, (listed.size + tab.pageSize - 1) / tab.pageSize)
    val shownPage: Int get() = page.coerceIn(0, pageCount - 1)
    val shown: List<StorageItem> by lazy {
        val all = listed
        val from = shownPage * tab.pageSize
        val slice = all.subList(from, minOf(from + tab.pageSize, all.size))
        if (hearts.isEmpty()) slice else slice.map(::hearted)
    }

    /** The selected files, on every page: exactly what a trash, a keep or a compression takes. */
    val chosen: List<StorageItem> by lazy { selected.mapNotNull { files?.item(it) }.map(::hearted).sortedByDescending { it.file.size } }

    /** The part of the selection that can get smaller. The savings were computed with the list, so this cannot be late. */
    val compressible: List<StorageItem> get() = chosen.filter { it.saving > 0 }

    /** The day, week or month [item] is listed under when the audio is sorted by date. */
    fun period(item: StorageItem): LocalDate? = if (order == ReviewOrder.OFF || order == ReviewOrder.SIZE) null else periodOf(item.day, order, firstDayOfWeek)

    private fun hearted(item: StorageItem) = hearts[item.file.path]?.let { item.copy(favorite = it) } ?: item

    /** The selection inside the list and the page inside its pages, after either changed. */
    internal fun settled(): StorageState {
        val kept = if (selected.isEmpty()) selected else selected.filterTo(HashSet()) { files?.lists(this, it) == true }
        // A page the list no longer has is forgotten, so a later scan does not jump back to it.
        return copy(selected = kept).let { it.copy(page = it.shownPage) }
    }
}

/**
 * The state of the Storage page. Choosing what to see and selecting are immediate; [reload] reads the files again, after
 * a change to them.
 */
class StorageModel(
    private val read: suspend () -> List<StorageItem>,
    private val device: suspend () -> DeviceStorage?,
    private val onLoaded: () -> Unit = {},
    /** What the batches have still to do now, asked off the main thread. */
    private val held: () -> Set<String> = { emptySet() },
) {
    private val mutableState = MutableStateFlow(StorageState())
    val state: StateFlow<StorageState> = mutableState.asStateFlow()

    /** How many times [hold] was called, so a read sees that a batch started under it. */
    private var holds = 0

    /** The page as it opens on [tab]: unfiltered, on the first page, with nothing selected. */
    fun open(tab: StorageTab, order: ReviewOrder, firstDayOfWeek: DayOfWeek) {
        mutableState.value = StorageState(tab = tab, order = order, firstDayOfWeek = firstDayOfWeek)
    }

    /**
     * Reads the files again. A selected file that left the list leaves the selection, and so do those just [acted] on.
     * What was chosen while the read ran stays: a read that arrives late undoes no tap.
     */
    suspend fun reload(acted: Set<String> = emptySet()) = coroutineScope {
        val firstDayOfWeek = state.value.firstDayOfWeek
        val storageDeferred = async { device() }
        val files = withContext(Dispatchers.Default) { StorageFiles(read(), firstDayOfWeek) }
        val storage = storageDeferred.await()
        // A batch may have started since the read began, or start while its files are taken out.
        var current: StorageFiles
        do {
            val seen = holds
            current = withContext(Dispatchers.Default) { files.holding(held()) }
        } while (seen != holds)
        mutableState.update { it.copy(files = current, device = storage, hearts = emptyMap(), selected = it.selected - acted).settled() }
        // Else the list is not what the read found, and the next opening reads it again.
        if (current === files) onLoaded()
    }

    /**
     * What the batches have still to do changed: it leaves what can be compressed at once, without waiting for the files to
     * be read again (#775). A file no longer held is offered again only by a new read, which knows what became of it.
     */
    suspend fun hold() {
        holds++
        val before = state.value.files ?: return
        val after = withContext(Dispatchers.Default) { before.holding(held()) }
        // A read that ended meanwhile has applied them itself.
        mutableState.update { if (it.files === before) it.copy(files = after).settled() else it }
    }

    /** Refreshes only the phone's free/total bytes when the file list itself is already up to date. */
    suspend fun refreshDevice() {
        val storage = device()
        mutableState.update { it.copy(device = storage) }
    }

    fun selectTab(tab: StorageTab) = change { if (tab == it.tab) it else it.copy(tab = tab, filter = MediaFilter.ALL, source = null, kind = null).fromTheTop() }

    fun setFilter(filter: MediaFilter) = change { if (filter == it.filter) it else it.copy(filter = filter).fromTheTop() }

    fun setSource(source: AudioSource?) = change { if (source == it.source) it else it.copy(source = source).fromTheTop() }

    fun setKind(kind: FileKind?) = change { if (kind == it.kind) it else it.copy(kind = kind).fromTheTop() }

    /** The same files in another order, so the selection stays. */
    fun setOrder(order: ReviewOrder) = change { if (order == it.order) it else it.copy(order = order, page = 0) }

    fun showPage(page: Int) = change { it.copy(page = page.coerceIn(0, it.pageCount - 1)) }

    /** A file that left the list while the tap waited has no selection to flip. */
    fun toggle(path: String) = change { state ->
        when {
            path in state.selected -> state.copy(selected = state.selected - path)
            state.files?.lists(state, path) == true -> state.copy(selected = state.selected + path)
            else -> state
        }
    }

    fun selectPage() = change { state -> state.copy(selected = state.selected + state.shown.map { it.file.path }) }

    fun clearSelection() = change { it.copy(selected = emptySet()) }

    /** The heart of [path] after the gallery changed it, without reading the files again. */
    fun setFavorite(path: String, favorite: Boolean) = change { it.copy(hearts = it.hearts + (path to favorite)) }

    private fun StorageState.fromTheTop() = copy(page = 0, selected = emptySet()).settled()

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
