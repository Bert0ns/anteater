// The trash (docs/design.md §9): what is in it, how long it stays, and the way back.
package io.github.bert0ns.anteater.ui

import android.text.format.Formatter
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.files.fileKind
import io.github.bert0ns.anteater.folders.isStickerFolder
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.PHOTOS_AND_VIDEOS
import io.github.bert0ns.anteater.trash.TrashedImage
import java.io.File
import java.time.Duration
import java.time.Instant
import kotlin.math.ceil

private const val MILLIS_PER_DAY = 86_400_000.0

/** The tabs of the trash (#526): stickers, videos, audio and files apart from the photos, as thousands of them would bury the rest. */
enum class TrashTab(@StringRes val label: Int, @StringRes val empty: Int, @PluralsRes val title: Int) {
    PHOTOS(R.string.tab_photos, R.string.trash_empty_photos, R.plurals.trash_section_images),
    VIDEOS(R.string.tab_videos, R.string.trash_empty_videos, R.plurals.trash_section_videos),
    AUDIO(R.string.tab_audio, R.string.trash_empty_audio, R.plurals.audio_count),
    FILES(R.string.tab_files, R.string.trash_empty_files, R.plurals.trash_section_files),
    STICKERS(R.string.tab_stickers, R.string.trash_empty_stickers, R.plurals.trash_section_stickers),
}

private fun firstNonEmptyTab(byTab: Map<TrashTab, List<TrashedImage>>) = TrashTab.entries.firstOrNull { byTab[it].orEmpty().isNotEmpty() } ?: TrashTab.PHOTOS

/** The tab [item] is listed in. A sticker is an image: a `.webp` sticker that is a ZIP is a file. */
private fun tabOf(item: TrashedImage) = when (item.original.mediaType) {
    MediaType.VIDEO -> TrashTab.VIDEOS
    MediaType.AUDIO -> TrashTab.AUDIO
    MediaType.FILE -> TrashTab.FILES
    MediaType.IMAGE -> if (isStickerFolder(item.original.path)) TrashTab.STICKERS else TrashTab.PHOTOS
}

@Composable
fun TrashScreen(
    trashed: List<TrashedImage>,
    selected: Set<String>,
    onSelect: (TrashedImage) -> Unit,
    onSelectAll: (List<TrashedImage>, Boolean) -> Unit,
    onRestore: () -> Unit,
    /**
     * Gets the trash items the user confirmed deleting for good, by their file in the trash: the selection, or the whole
     * trash. An original and its compressed copy share a path, so the path cannot tell them apart.
     */
    onDelete: (Set<String>) -> Unit,
    modifier: Modifier = Modifier,
    /** The list is still being read: the progress bar above says so, and the screen does not claim the trash is empty. */
    loading: Boolean = false,
) {
    var confirmDelete by remember { mutableStateOf(false) }
    var fullSize by remember { mutableStateOf<TrashedImage?>(null) }
    // With a selection the button deletes only it, and only an empty selection empties the trash.
    val targets = if (selected.isEmpty()) trashed else trashed.filter { it.file.path in selected }
    val byTab = trashed.groupBy(::tabOf)
    // Until the user picks a tab, the screen shows the first one with items, also when the list arrives after it opened.
    var chosenTab by rememberSaveable { mutableStateOf<TrashTab?>(null) }
    val activeTab = chosenTab ?: firstNonEmptyTab(byTab)
    val currentItems = byTab[activeTab].orEmpty()
    // One player for the Audio tab (#624). Another tab, a restore or a delete takes the file off the list, which stops it.
    val audio = rememberAudioPlayback(advance = true)
    val audioPaths = if (activeTab == TrashTab.AUDIO) currentItems.map { it.file.path } else emptyList()
    LaunchedEffect(audioPaths) { audio.setQueue(audioPaths) }
    val letGo: (Set<String>) -> Unit = { paths -> if (audio.current in paths) audio.stop() }
    Column(modifier.fillMaxSize()) {
        if (trashed.isEmpty()) {
            if (!loading) Text(stringResource(R.string.trash_empty), Modifier.padding(16.dp))
            return@Column
        }
        // Scrollable, so five labels are never cut short on a narrow screen.
        PrimaryScrollableTabRow(activeTab.ordinal, edgePadding = 0.dp) {
            for (tab in TrashTab.entries) {
                Tab(tab == activeTab, { chosenTab = tab }, text = { Text(stringResource(tab.label), maxLines = 1) })
            }
        }
        if (currentItems.isEmpty()) {
            Text(stringResource(activeTab.empty), Modifier.weight(1f).padding(16.dp))
        } else {
            // How long the trash keeps images is in Settings. Here the hint says how to look before restoring.
            Text(stringResource(R.string.trash_hint), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
            // A grid per tab, so a scroll position does not carry over from one tab to the next.
            key(activeTab) {
                LazyVerticalGrid(GridCells.Adaptive(110.dp), Modifier.weight(1f), rememberLazyGridState()) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "section-${activeTab.title}") {
                        val all = currentItems.all { it.file.path in selected }
                        Row(Modifier.padding(start = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(pluralStringResource(activeTab.title, currentItems.size, currentItems.size), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                            TextButton({ onSelectAll(currentItems, !all) }) {
                                Text(stringResource(if (all) R.string.deselect_all else R.string.select_all))
                            }
                        }
                    }
                    val onHold: (TrashedImage) -> Unit = {
                        audio.stop()
                        fullSize = it
                    }
                    when (activeTab) {
                        TrashTab.AUDIO -> trashAudio(currentItems, selected, audio, onSelect, onHold)
                        TrashTab.FILES -> trashFiles(currentItems, selected, onSelect, onHold)
                        else -> trashItems(currentItems, selected, onSelect, onHold)
                    }
                }
            }
        }
        if (activeTab == TrashTab.AUDIO) AudioMiniPlayer(audio, openWith = false)
        // With nothing selected, emptying the trash is the only action. With a selection, deleting it for good weighs
        // less than Restore: a text button, in the error color. The selection holds across the tabs.
        if (selected.isEmpty()) {
            // A trashed file frees nothing until the retention ends, and people trash videos to get space now.
            val held = Formatter.formatShortFileSize(LocalContext.current, trashed.sumOf { it.original.size })
            Text(stringResource(R.string.trash_holds, held), Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), style = MaterialTheme.typography.bodySmall)
            OutlinedButton(
                { confirmDelete = true },
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
            ) { Text(stringResource(R.string.empty_trash)) }
        } else {
            Buttons(Modifier.fillMaxWidth().padding(16.dp)) {
                Button({
                    letGo(selected)
                    onRestore()
                }) { Text(stringResource(R.string.restore, selected.size)) }
                TextButton({ confirmDelete = true }, colors = destructive()) { Text(stringResource(R.string.delete_selected, selected.size)) }
            }
        }
    }
    if (confirmDelete) {
        val files = targets.map { it.file.path }.toSet()
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(pluralStringResource(if (targets.any { it.original.mediaType != MediaType.IMAGE }) R.plurals.delete_files_title else R.plurals.empty_trash_title, targets.size, targets.size)) },
            text = { Text(stringResource(R.string.empty_trash_body, Formatter.formatShortFileSize(LocalContext.current, targets.sumOf { it.original.size }))) },
            confirmButton = {
                TextButton({
                    confirmDelete = false
                    letGo(files)
                    onDelete(files)
                }, colors = destructive()) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton({ confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    // A restore or a delete can take the image out of the trash while it is open, and a first tab that fills in can take it out of the tab.
    LaunchedEffect(currentItems, fullSize) {
        if (fullSize != null && fullSize !in currentItems) fullSize = null
    }
    // Trashed audio plays at full size with its days left (#624), and nothing opens it or excludes its folder from here.
    fullSize?.takeIf { it.original.mediaType == MediaType.AUDIO }?.let { start ->
        val byPath = currentItems.associateBy { it.file.path }
        val views = currentItems.map { FileView(it.file.path, it.original, fileKind(it.original.path)) }
        AudioFullSize(views, start.file.path, selected, onToggle = { path -> byPath[path]?.let(onSelect) }, onClose = { fullSize = null }) { file ->
            byPath[file.path]?.let { DaysLeft(it) }
        }
    }
    // A trashed file shows its days left, and nothing opens it or excludes its folder from here.
    fullSize?.takeIf { it.original.mediaType == MediaType.FILE }?.let { start ->
        val byPath = currentItems.associateBy { it.file.path }
        val views = currentItems.map { FileView(it.file.path, it.original, fileKind(it.original.path)) }
        FileFullSize(views, start.file.path, selected, onToggle = { path -> byPath[path]?.let(onSelect) }, onClose = { fullSize = null }) { file ->
            byPath[file.path]?.let { DaysLeft(it) }
        }
    }
    fullSize?.takeIf { it.original.mediaType in PHOTOS_AND_VIDEOS }?.let { start ->
        val close = { fullSize = null }
        val playback = rememberVideoPlayback()
        // A video that leaves the trash while it plays leaves the pager's page where it was, so no swipe stops it.
        val paths = currentItems.map { it.file.path }
        LaunchedEffect(paths) { if (playback.loaded != null && playback.loaded !in paths) playback.stop() }
        val image: @Composable (Int) -> Unit = { page ->
            currentItems.getOrNull(page)?.let { item ->
                if (item.isVideo) {
                    // The index has no record of a trashed video, so it plays once the retriever has read its length, and not at all when it cannot.
                    val read = rememberLengthRead(item.file)
                    VideoPage(item.file, "Trash.fullSize", playback, read == NO_LENGTH, close, autoplay = read != null)
                } else {
                    ZoomableImage(item.file.path, close)
                }
            }
        }
        FullSizeViewer(paths, start.file.path, onClose = close, image = image, onPage = { if (playback.loaded != paths.getOrNull(it)) playback.stop() }, shareable = false, original = { currentItems.getOrNull(it)?.original?.path ?: paths[it] }) { page ->
            val item = currentItems.getOrNull(page) ?: return@FullSizeViewer
            FullSizeToggle(item.file.path in selected, stringResource(R.string.tile_selected), MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary) { onSelect(item) }
            FullSizeBar(item.original.path, item.favorite, playback = playback.takeIf { item.isVideo }) {
                if (item.isVideo) {
                    // A video whose length cannot be read is the placeholder with no controls, as in "Largest videos".
                    val read = rememberLengthRead(item.file)
                    val length = read?.takeIf { it != NO_LENGTH }
                    VideoControls(playback, item.file, "Trash.fullSize", length, unreadable = read == NO_LENGTH)
                    Text(videoDetails(item.original.size, length?.let(::formatLength)), color = Color.White, style = MaterialTheme.typography.bodyMedium)
                }
                DaysLeft(item)
            }
        }
    }
}

@Composable
private fun DaysLeft(item: TrashedImage) {
    Text(pluralStringResource(R.plurals.trash_tile_days_left, daysLeft(item).toInt(), daysLeft(item)), color = Color.White, style = MaterialTheme.typography.bodyMedium)
}

private val TrashedImage.isVideo get() = original.mediaType == MediaType.VIDEO

private fun daysLeft(item: TrashedImage) = ceil(Duration.between(Instant.now(), item.purgeAt).toMillis() / MILLIS_PER_DAY).toLong().coerceAtLeast(0)

private fun LazyGridScope.trashItems(trashed: List<TrashedImage>, selected: Set<String>, onSelect: (TrashedImage) -> Unit, onHold: (TrashedImage) -> Unit) {
    items(trashed, key = { it.file.path }) { item ->
        val daysLeft = daysLeft(item)
        val isSelected = item.file.path in selected
        val open = stringResource(R.string.action_open_full_size)
        val daysText = stringResource(R.string.days_left, daysLeft)
        val spokenDays = pluralStringResource(R.plurals.trash_tile_days_left, daysLeft.toInt(), daysLeft)
        val duration = if (item.isVideo) rememberDuration(item.file) else null
        val details = if (item.isVideo) videoDetails(item.original.size, duration) else null
        val description = stringResource(R.string.tile_description, File(item.original.path).name, listOfNotNull(details, spokenDays).joinToString(". "))
        Box(
            Modifier.aspectRatio(1f).padding(2.dp)
                .border(if (isSelected) 3.dp else 0.dp, if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent)
                .combinedClickable(role = Role.Checkbox, onClick = { onSelect(item) }, onLongClick = { onHold(item) }, onLongClickLabel = open)
                .semantics {
                    contentDescription = description
                    this.selected = isSelected
                    customActions = listOf(
                        CustomAccessibilityAction(open) {
                            onHold(item)
                            true
                        },
                    )
                },
        ) {
            if (item.isVideo) {
                VideoFrame(item.file, "Trash.videoTile", Modifier.fillMaxSize())
                Row(Modifier.align(Alignment.TopStart).clearAndSetSemantics {}.background(Color.Black.copy(alpha = 0.6f)).padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.PlayArrow, null, Modifier.size(16.dp), tint = Color.White)
                    if (duration != null) Text(duration, color = Color.White, style = MaterialTheme.typography.labelSmall)
                }
                Text(
                    Formatter.formatShortFileSize(LocalContext.current, item.original.size),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.BottomEnd).clearAndSetSemantics {}.background(Color.Black.copy(alpha = 0.6f)).padding(4.dp),
                )
            } else {
                TracedAsyncImage(File(item.file.path), "Trash.tile", null, Modifier.fillMaxSize(), tile = true)
            }
            if (isSelected) SelectedCheck(Modifier.align(Alignment.TopEnd).padding(4.dp))
            Text(
                daysText,
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomStart).clearAndSetSemantics {}.background(Color.Black.copy(alpha = 0.6f)).padding(4.dp),
            )
        }
    }
}

/** An audio file is the row of an audio list (#624): Play/Pause, its name, its folder, its length read from the trashed file, its size and its days left. */
private fun LazyGridScope.trashAudio(trashed: List<TrashedImage>, selected: Set<String>, playback: AudioPlayback, onSelect: (TrashedImage) -> Unit, onHold: (TrashedImage) -> Unit) {
    items(trashed, key = { it.file.path }, span = { GridItemSpan(maxLineSpan) }) { item ->
        // Spelled out, as a screen reader reads the row's text.
        val days = pluralStringResource(R.plurals.trash_tile_days_left, daysLeft(item).toInt(), daysLeft(item))
        AudioRow(item.original, rememberAudioLength(item.file), item.file.path in selected, playback, reason = days, playPath = item.file.path, onToggle = { onSelect(item) }, onHold = { onHold(item) })
    }
}

/** A file is a row: its icon, its name, its size and its days left. */
private fun LazyGridScope.trashFiles(trashed: List<TrashedImage>, selected: Set<String>, onSelect: (TrashedImage) -> Unit, onHold: (TrashedImage) -> Unit) {
    items(trashed, key = { it.file.path }, span = { GridItemSpan(maxLineSpan) }) { item ->
        val daysLeft = daysLeft(item)
        val isSelected = item.file.path in selected
        val name = File(item.original.path).name
        val size = Formatter.formatShortFileSize(LocalContext.current, item.original.size)
        val spokenDays = pluralStringResource(R.plurals.trash_tile_days_left, daysLeft.toInt(), daysLeft)
        val description = stringResource(R.string.tile_description, name, "$size. $spokenDays")
        val open = stringResource(R.string.action_open_full_size)
        val content = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
        val secondary = if (isSelected) content else MaterialTheme.colorScheme.onSurfaceVariant
        Row(
            Modifier.fillMaxWidth()
                .background(if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                .combinedClickable(role = Role.Checkbox, onClick = { onSelect(item) }, onLongClick = { onHold(item) }, onLongClickLabel = open)
                .clearAndSetSemantics {
                    contentDescription = description
                    this.selected = isSelected
                    customActions = listOf(
                        CustomAccessibilityAction(open) {
                            onHold(item)
                            true
                        },
                    )
                }
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(iconOf(item.original)), null, Modifier.size(32.dp), tint = secondary)
            Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                Text(name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, color = content, style = MaterialTheme.typography.bodyLarge)
                Text("$size · ${stringResource(R.string.days_left, daysLeft)}", style = MaterialTheme.typography.bodySmall, color = secondary)
            }
            if (isSelected) SelectedCheck()
        }
    }
}
