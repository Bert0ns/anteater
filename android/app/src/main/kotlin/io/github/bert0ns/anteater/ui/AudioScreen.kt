// The Audio tab of Clean and "Largest audio" (docs/design.md §6.8, §8): every audio file not reviewed, as rows.
package io.github.bert0ns.anteater.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.folders.AudioSource
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.review.AudioItem
import io.github.bert0ns.anteater.review.CategorySummary
import io.github.bert0ns.anteater.review.FileCount
import io.github.bert0ns.anteater.review.ReviewOrder

/**
 * The Audio tab, under "Scan now": the space "Largest audio" can free, its row with the count and the size, then the categories
 * that have an audio detector. Until a scan has recorded audio, it says audio appears after the next scan.
 */
@Composable
fun AudioTab(
    summary: Map<AudioSource, FileCount>,
    indexed: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    categories: List<CategorySummary> = emptyList(),
    onOpenCategory: (Category) -> Unit = {},
) {
    ListTab(indexed, R.string.audio_after_scan, R.string.audio_largest, R.plurals.audio_count, summary.values.total(), onOpen, modifier) {
        categoryRows(categories, MediaType.AUDIO, R.plurals.audio_count, onOpenCategory)
    }
}

/**
 * "Largest audio": single-choice chips by source, then rows with the name, the folder, the duration once read and the size, largest first, or newest
 * first under a heading per day, week or month, as the sort menu of the top bar says. See [FileListScreen] for the rest.
 */
@Composable
fun AudioScreen(
    audio: List<AudioItem>,
    summary: Map<AudioSource, FileCount>,
    source: AudioSource?,
    order: ReviewOrder,
    page: Int,
    selected: Set<String>,
    onSource: (AudioSource?) -> Unit,
    onPage: (Int) -> Unit,
    onToggle: (String) -> Unit,
    /** Gets the selection the user saw, so an apply is of what they confirmed: trashed, or kept. */
    onApply: (paths: Set<String>, trash: Boolean) -> Unit,
    onExcludeFolder: (MediaRef) -> Unit,
    modifier: Modifier = Modifier,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    loading: Boolean = false,
) {
    val locale = LocalConfiguration.current.locales[0]
    // One player for the list (#624): the page's files play in turn, and a file the page no longer shows stops.
    val playback = rememberAudioPlayback(advance = true)
    val paths = audio.map { it.file.path }
    val durations = audio.associate { it.file.path to it.durationMs }
    LaunchedEffect(paths) { playback.setQueue(paths) }
    // A page, source or sort change stops the file at once, not only once the new page leaves it out.
    LaunchedEffect(source, order, page) { playback.stop() }
    FileListScreen(
        audio,
        // Audio has no kind of its own.
        view = { FileView(it.file.path, it.file, FileKind.OTHER) },
        listed = if (source == null) summary.values.total() else summary[source] ?: FileCount(0, 0),
        counted = R.plurals.audio_count,
        noneLeft = R.string.audio_none_left,
        chips = { toTop ->
            Choices(listOf(null) + AudioSource.entries, source, { sourceName(it) }) {
                onSource(it)
                toTop()
            }
        },
        page = page,
        selected = selected,
        onPage = onPage,
        onToggle = onToggle,
        onApply = onApply,
        onExcludeFolder = onExcludeFolder,
        modifier = modifier,
        snackbar = snackbar,
        loading = loading,
        order = order,
        heading = { item -> item.date?.let { order.label(it, locale) } },
        aboveButtons = { AudioMiniPlayer(playback) },
        beforeTrash = { trashed -> if (playback.current in trashed) playback.stop() },
        onOpenFullSize = { playback.stop() },
        fullSizeView = { files, start, marked, onMark, close, actions -> AudioFullSize(files, start, marked, onMark, close, durationMs = { path -> durations[path] }, actions = actions) },
    ) { item, isSelected, toggle, hold -> AudioRow(item.file, item.durationMs, isSelected, playback, onToggle = toggle, onHold = hold) }
}

/** The chip's name of a source, "All" for null. */
@Composable
private fun sourceName(source: AudioSource?): String = stringResource(
    when (source) {
        null -> R.string.file_kind_all
        AudioSource.VOICE_NOTES -> R.string.audio_source_voice_notes
        AudioSource.CHAT -> R.string.audio_source_chat
        AudioSource.OTHER -> R.string.file_kind_other
    },
)
