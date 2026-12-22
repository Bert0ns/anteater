// The full size view of a file (docs/design.md §8): its content or its icon, with the name, the folder, the size and the date in the bar.
package io.github.bert0ns.anteater.ui

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.model.MediaRef
import java.io.File

/** A file as the view shows it: the file at [path], which was [original] before it moved to the trash, or is it still. */
internal data class FileView(val path: String, val original: MediaRef, val kind: FileKind)

/**
 * The [files] of a list at full size, from [start], over the viewer of the photos: swipe to page, a tap hides or shows the bar,
 * one swipe down closes, and the checkbox says whether the list has the file selected. The date is only shown (D5). [actions]
 * adds to the bar what is specific to the screen. There is no share button.
 */
@Composable
internal fun FileFullSize(
    files: List<FileView>,
    start: String,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    onClose: () -> Unit,
    actions: @Composable ColumnScope.(FileView) -> Unit,
) {
    val context = LocalContext.current
    FullSizeViewer(
        files.map { it.path },
        start,
        onClose,
        image = { page -> files.getOrNull(page)?.let { FileKindPage(it, onClose) } },
        shareable = false,
        original = { files.getOrNull(it)?.original?.path.orEmpty() },
    ) { page ->
        val file = files.getOrNull(page) ?: return@FullSizeViewer // the list emptied under the dialog; the screen closes it next
        FullSizeToggle(file.path in selected, stringResource(R.string.video_tile_selected), MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary) { onToggle(file.path) }
        val original = File(file.original.path)
        FullSizeBar(original.path, favorite = false, folder = storageRelative("${original.parent}/").trimEnd('/')) {
            Text(original.name, color = Color.White, style = MaterialTheme.typography.titleMedium)
            val size = Formatter.formatShortFileSize(context, file.original.size)
            val date = formatDate(context, file.original.mtimeNs / 1_000_000)
            Text(stringResource(R.string.scan_joined, size, date), color = Color.White, style = MaterialTheme.typography.bodyMedium)
            actions(file)
        }
    }
}

/** The page behind the bar: the [file]'s content, or its icon, with the gestures of a photo. */
@Composable
private fun FileKindPage(file: FileView, onClose: () -> Unit) {
    val bar = LocalFullSizeBar.current
    val tapLabel = if (bar.screenReader) stringResource(R.string.close) else null
    val tap = { if (bar.tapPhoto()) onClose() }
    Box(
        Modifier.fillMaxSize()
            .swipeBar(bar, onClose, closesAtOnce = true)
            .clickable(interactionSource = null, indication = null, onClickLabel = tapLabel, onClick = tap),
        contentAlignment = Alignment.Center,
    ) {
        FileContentPage(file, tap) { Icon(painterResource(iconOf(file.original)), null, Modifier.size(128.dp), tint = Color.White) }
    }
}
