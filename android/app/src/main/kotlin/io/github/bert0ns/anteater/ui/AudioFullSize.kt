// The full size view of an audio file (docs/design.md §8, #624): FileFullSize's view, with the file's own player in a bar that stays.
package io.github.bert0ns.anteater.ui

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.model.MediaRef
import java.io.File

/**
 * An audio file as the view shows it: the file at [path], which was [original] before it moved to the trash, or is it still,
 * and its length from the index when it has one.
 */
internal data class AudioView(val path: String, val original: MediaRef, val durationMs: Long? = null)

/**
 * The audio [files] of a list at full size, from [start]: swipe to page, one swipe down closes, and the checkbox says whether
 * the list has the file selected. Nothing plays until a tap: Play/Pause on the bar or a tap on the page. The bar never hides,
 * the speed stays across pages until the view closes, a file plays once without looping, and a swipe to another page or a
 * close stops it. A file the player cannot play says "Can't play". [actions] adds to the bar what is specific to the screen:
 * "Open with" and the folder's exclusion on a list, the days left in the trash. There is no share button.
 */
@Composable
internal fun AudioFullSize(
    files: List<AudioView>,
    start: String,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    onClose: () -> Unit,
    actions: @Composable ColumnScope.(AudioView) -> Unit,
) {
    val context = LocalContext.current
    val playback = rememberAudioPlayback(advance = false)
    val paths = files.map { it.path }
    // A file that leaves the list while it plays, by a trash or an exclusion, stops.
    LaunchedEffect(paths) { playback.setQueue(paths) }
    FullSizeViewer(
        paths,
        start,
        onClose,
        image = { page -> files.getOrNull(page)?.let { AudioPage(it.path, playback, onClose) } },
        onPage = { playback.stop() },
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
            if (playback.failed == file.path || !canPlayAudio(file.path)) {
                Text(stringResource(R.string.audio_cant_play), color = Color.White, style = MaterialTheme.typography.bodyMedium)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { AudioTimeline(playback, file.path, file.durationMs, Color.White) }
                    AudioSpeedButton(playback, Color.White)
                }
            }
            actions(file)
        }
    }
}

/** The page behind the bar: the audio icon. A tap plays or pauses the file, and a swipe down closes the view. */
@Composable
private fun AudioPage(path: String, playback: AudioPlayback, onClose: () -> Unit) {
    val bar = LocalFullSizeBar.current
    val playable = canPlayAudio(path) && playback.failed != path
    val tap = stringResource(if (playback.loaded == path && playback.playing) R.string.audio_pause else R.string.audio_play)
    Box(
        Modifier.fillMaxSize()
            .swipeBar(bar, onClose, closesAtOnce = true)
            .clickable(interactionSource = null, indication = null, enabled = playable, onClickLabel = tap) { playback.toggle(path) },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.ic_file_audio), null, Modifier.size(128.dp), tint = Color.White)
    }
}
