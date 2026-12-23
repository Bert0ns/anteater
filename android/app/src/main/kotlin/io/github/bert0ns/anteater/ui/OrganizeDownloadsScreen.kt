// "Organize Downloads" (docs/design.md §8), opened from Settings and from the Files tab of Clean.
package io.github.bert0ns.anteater.ui

import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.files.destinationFolder
import io.github.bert0ns.anteater.files.movableDownloads
import io.github.bert0ns.anteater.files.organizeDownloads
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.storageRoots
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Reads `Download/` from disk, moves what the user selects and reads it again. [busy] while a scan or a compression
 * batch runs, which the move must not overlap. [onMoved] runs after a move, even one the user went back from while it ran.
 */
@Composable
fun OrganizeDownloadsScreen(busy: Boolean, snackbar: SnackbarHostState, onMoved: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var files by remember { mutableStateOf<List<MediaRef>?>(null) }
    var selected by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var moving by remember { mutableStateOf(false) }
    var reads by remember { mutableIntStateOf(0) }
    LaunchedEffect(reads) {
        val read = withContext(Dispatchers.IO) { movableDownloads(storageRoots(context)) }
        files = read
        selected = selected.intersect(read.mapTo(HashSet()) { it.path })
    }
    val failed = stringResource(R.string.open_with_failed)
    OrganizeDownloads(
        files,
        selected,
        onSelect = { paths, select -> selected = if (select) selected + paths else selected - paths },
        onMove = {
            val chosen = files.orEmpty().filter { it.path in selected }
            moving = true
            scope.launch {
                val result = try {
                    organizeDownloads(context, (context.applicationContext as AnteaterApp).index, chosen)
                } finally {
                    moving = false
                    onMoved()
                }
                reads++
                val moved = resources.getQuantityString(R.plurals.organize_moved, result.moved.size, result.moved.size)
                val skipped = if (result.collisions == 0) "" else " " + resources.getQuantityString(R.plurals.organize_collisions, result.collisions, result.collisions)
                snackbar.showSnackbar(moved + skipped, withDismissAction = true)
            }
        },
        onOpen = { path -> scope.launch { if (!openWith(context, path)) Toast.makeText(context, failed, Toast.LENGTH_SHORT).show() } },
        busy = busy,
        moving = moving,
        modifier = modifier,
    )
}

/**
 * The movable [files] in a section for each destination folder, with a checkbox each. Null [files] while they are read.
 * Move is off while a scan or compression runs ([busy]) and while a move runs ([moving]).
 */
@Composable
internal fun OrganizeDownloads(
    files: List<MediaRef>?,
    selected: Set<String>,
    onSelect: (paths: Set<String>, select: Boolean) -> Unit,
    onMove: () -> Unit,
    onOpen: (path: String) -> Unit,
    busy: Boolean,
    moving: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        if (files != null && files.isEmpty()) {
            Text(stringResource(R.string.organize_empty), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
        }
        LazyColumn(Modifier.weight(1f)) {
            for ((type, section) in files.orEmpty().groupBy { it.mediaType }.toSortedMap()) {
                val paths = section.mapTo(HashSet()) { it.path }
                val all = selected.containsAll(paths)
                item(key = type.name) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${destinationFolder(type)}/", style = MaterialTheme.typography.titleMedium)
                            Text(pluralStringResource(R.plurals.files_count, section.size, section.size), style = MaterialTheme.typography.bodyMedium)
                        }
                        TextButton({ onSelect(paths, !all) }) { Text(stringResource(if (all) R.string.deselect_all else R.string.select_all)) }
                    }
                }
                items(section, key = { it.path }) { file ->
                    val path = file.path
                    DownloadRow(file, path in selected, { onSelect(setOf(path), path !in selected) }, { onOpen(path) })
                }
            }
        }
        if (selected.isNotEmpty()) {
            if (busy) {
                Text(stringResource(R.string.organize_wait), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium)
            }
            Buttons(Modifier.fillMaxWidth().padding(16.dp)) {
                Button(onMove, enabled = !busy && !moving) { Text(pluralStringResource(R.plurals.organize_move, selected.size, selected.size)) }
            }
        }
    }
}

/** A file's icon, name, size and checkbox. A tap selects it, and a hold opens it in another app to look at it first. */
@Composable
private fun DownloadRow(file: MediaRef, selected: Boolean, onToggle: () -> Unit, onOpen: () -> Unit) {
    val open = stringResource(R.string.open_with)
    val icon = when (file.mediaType) {
        MediaType.IMAGE -> R.drawable.ic_file_image
        MediaType.VIDEO -> R.drawable.ic_file_video
        else -> iconOf(file)
    }
    ListItem(
        headlineContent = { Text(File(file.path).name, maxLines = 2, overflow = TextOverflow.MiddleEllipsis) },
        supportingContent = { Text(Formatter.formatShortFileSize(LocalContext.current, file.size)) },
        leadingContent = { Icon(painterResource(icon), null) },
        trailingContent = { Checkbox(selected, onCheckedChange = null) },
        modifier = Modifier
            .combinedClickable(onClick = onToggle, onLongClick = onOpen, onLongClickLabel = open)
            .semantics(mergeDescendants = true) {
                role = Role.Checkbox
                toggleableState = ToggleableState(selected)
                customActions = listOf(
                    CustomAccessibilityAction(open) {
                        onOpen()
                        true
                    },
                )
            },
    )
}
