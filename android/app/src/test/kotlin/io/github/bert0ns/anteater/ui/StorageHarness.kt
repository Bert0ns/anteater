package io.github.bert0ns.anteater.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.folders.AudioSource
import io.github.bert0ns.anteater.index.StorageItem
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.review.ReviewOrder
import io.github.bert0ns.anteater.review.VideoItem
import kotlinx.coroutines.runBlocking
import java.time.DayOfWeek
import java.time.LocalDate

internal fun storageFile(
    path: String,
    size: Long,
    type: MediaType,
    kept: Boolean = false,
    unreadable: Boolean = false,
    durationMs: Long? = null,
    pixels: Long? = null,
    kind: FileKind? = null,
    compressed: Boolean = false,
    installedApk: Boolean = false,
    source: AudioSource? = null,
    day: LocalDate? = null,
    favorite: Boolean = false,
    saving: Long = 0,
) = StorageItem(MediaRef(path, size, 0, type), kept, unreadable, durationMs, pixels, kind, compressed, installedApk, source, day, favorite, saving)

internal fun photo(name: String, size: Long, kept: Boolean = false, compressed: Boolean = false, favorite: Boolean = false, saving: Long = 0) = storageFile("/sdcard/DCIM/$name", size, MediaType.IMAGE, kept = kept, compressed = compressed, favorite = favorite, saving = saving)

internal fun VideoItem.stored() = StorageItem(video, false, unreadable, durationMs, pixels, null, false, false, null, null, isFavorite)

/** The Storage page over a list of its own, wired as the view model wires it. [apply] is what a test does with a trash or a keep. */
internal class StorageHarness(
    files: List<StorageItem>,
    tab: StorageTab,
    order: ReviewOrder = ReviewOrder.SIZE,
    device: DeviceStorage? = DeviceStorage(64_000_000_000, 128_000_000_000),
) {
    /** The files on the phone; setting them reads them again, as after a scan. */
    var files = files
        set(value) {
            field = value
            reload()
        }
    var applied: Set<String>? = null
    var trashed: Boolean? = null
    var compressed: Pair<StorageTab, Set<String>>? = null
    var apply: (Set<String>, Boolean) -> Unit = { _, _ -> }
    val model = StorageModel({ this.files }, { device })

    init {
        model.open(tab, order, DayOfWeek.MONDAY)
        reload()
    }

    fun reload(clearSelection: Boolean = false) = runBlocking { model.reload(clearSelection) }

    val state get() = model.state.value

    val actions = StorageActions(
        onTab = model::selectTab,
        onFilter = model::setFilter,
        onSource = model::setSource,
        onKind = model::setKind,
        onOrder = model::setOrder,
        onPage = model::showPage,
        onToggle = model::toggle,
        onSelectPage = model::selectPage,
        onClearSelection = model::clearSelection,
        onApply = { paths, trash ->
            applied = paths
            trashed = trash
            apply(paths, trash)
        },
        onCompress = { onTab, paths -> compressed = onTab to paths },
    )

    @Composable
    fun Page(actions: StorageActions = this.actions, canPlay: Boolean = true) {
        val state by model.state.collectAsState()
        StorageScreen(state, actions, canPlay = canPlay)
    }
}
