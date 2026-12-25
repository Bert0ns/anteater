// The controls of audio playback (docs/design.md §8, #624): a row's Play/Pause button, the row itself, the pinned mini-player and the seek bar they share.
package io.github.bert0ns.anteater.ui

import android.text.format.Formatter
import android.util.LruCache
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.metadata.readAudioDurationMs
import io.github.bert0ns.anteater.model.MediaRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The leading button of an audio row: it plays or pauses [path] on [playback], and is a focus stop of its own, labelled with
 * the file's name and, when known, its [durationMs].
 */
@Composable
internal fun AudioPlayButton(path: String, durationMs: Long?, playback: AudioPlayback, modifier: Modifier = Modifier) {
    val playing = playback.loaded == path && playback.playing
    val name = File(path).name
    val label = when {
        playing -> stringResource(R.string.audio_pause_file, name)
        durationMs != null && durationMs > 0 -> stringResource(R.string.audio_play_file_length, name, audioLength(durationMs))
        else -> stringResource(R.string.audio_play_file, name)
    }
    IconButton({ playback.toggle(path) }, modifier) {
        Icon(if (playing) Pause else Icons.Filled.PlayArrow, label)
    }
}

/**
 * A row of an audio list: the Play/Pause button, the name, the folder, the duration when known, the size and a category's [reason] (the days left in the trash). A tap selects it
 * and a hold opens it full size. For a screen reader the row is a checkbox, with "Open full size" as a custom action, and the
 * Play/Pause button is a separate stop.
 */
@Composable
internal fun AudioRow(
    file: MediaRef,
    durationMs: Long?,
    selected: Boolean,
    playback: AudioPlayback,
    reason: String? = null,
    /** The file that plays, when it is not [file]'s path, as in the trash, where the row names the original. */
    playPath: String = file.path,
    onToggle: () -> Unit,
    onHold: () -> Unit,
) {
    val name = File(file.path).name
    val toggle = stringResource(if (selected) R.string.action_deselect else R.string.action_select)
    val open = stringResource(R.string.action_open_full_size)
    ListItem(
        headlineContent = { Text(name, maxLines = 2, overflow = TextOverflow.MiddleEllipsis) },
        supportingContent = {
            val folder = storageRelative("${File(file.path).parent}/").trimEnd('/')
            Text(if (reason == null) folder else "$folder\n$reason", maxLines = if (reason == null) 1 else 3, overflow = TextOverflow.MiddleEllipsis)
        },
        leadingContent = { AudioPlayButton(playPath, durationMs, playback) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(durationAndSize(durationMs, file.size))
                if (selected) SelectedCheck()
            }
        },
        colors = if (selected) ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else ListItemDefaults.colors(),
        modifier = Modifier
            .combinedClickable(onClick = onToggle, onClickLabel = toggle, onLongClick = onHold, onLongClickLabel = open)
            .semantics {
                role = Role.Checkbox
                toggleableState = ToggleableState(selected)
                customActions = listOf(
                    CustomAccessibilityAction(open) {
                        onHold()
                        true
                    },
                )
            },
    )
}

/**
 * The bar pinned above a list's action buttons while a file is loaded or could not play: the name, Play/Pause, the seek bar
 * with the position and the length, the speed and a button that stops. A file that cannot play says so, with "Open with"
 * unless [openWith] is off, as in the trash, whose files nothing opens.
 * It draws nothing when [playback] holds no file.
 */
@Composable
internal fun AudioMiniPlayer(playback: AudioPlayback, modifier: Modifier = Modifier, openWith: Boolean = true, color: Color = MaterialTheme.colorScheme.surfaceContainerHighest) {
    val path = playback.current ?: return
    Surface(modifier.fillMaxWidth(), color = color) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(File(path).name, Modifier.weight(1f).padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.titleSmall)
                if (playback.failed == null) AudioSpeedButton(playback)
                IconButton(playback::stop) { Icon(Icons.Filled.Close, stringResource(R.string.audio_stop)) }
            }
            if (playback.failed == path) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.audio_cant_play), Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
                    if (openWith) OpenWithButton(path)
                }
            } else {
                AudioTimeline(playback, path, durationMs = null)
            }
        }
    }
}

/** The speed button: it shows the speed, and a tap goes to the next of [AUDIO_SPEEDS]. */
@Composable
internal fun AudioSpeedButton(playback: AudioPlayback, color: Color = Color.Unspecified) {
    val text = speedText(playback.speed)
    val label = stringResource(R.string.video_speed_label, text)
    TextButton(
        playback::cycleSpeed,
        Modifier.semantics { contentDescription = label },
        colors = if (color == Color.Unspecified) ButtonDefaults.textButtonColors() else ButtonDefaults.textButtonColors(contentColor = color),
    ) { Text(text, Modifier.clearAndSetSemantics {}) }
}

/**
 * Play/Pause, then a seek bar with the position and the length, of [path]. [durationMs] is the length the index gave, used
 * until the player has read its own. The seek bar shows only once a length is known. The position is polled while it plays.
 */
@Composable
internal fun AudioTimeline(playback: AudioPlayback, path: String, durationMs: Long?, color: Color = Color.Unspecified) {
    val here = playback.loaded == path
    val total = (if (here && playback.durationMs > 0) playback.durationMs else durationMs) ?: 0
    val position = if (here) playback.positionMs.coerceAtMost(total) else 0
    LaunchedEffect(playback.playing, here) {
        while (here && playback.playing) {
            playback.sync()
            delay(AUDIO_POSITION_INTERVAL_MS)
        }
    }
    val tint = if (color == Color.Unspecified) LocalContentColor.current else color
    Row(verticalAlignment = Alignment.CenterVertically) {
        val playing = here && playback.playing
        IconButton({ playback.toggle(path) }) {
            Icon(if (playing) Pause else Icons.Filled.PlayArrow, stringResource(if (playing) R.string.audio_pause else R.string.audio_play), tint = tint)
        }
        if (total > 0) {
            var dragging by remember(path) { mutableStateOf<Float?>(null) }
            val seek = stringResource(R.string.audio_seek)
            Slider(
                dragging ?: (position.toFloat() / total),
                { dragging = it },
                Modifier.weight(1f).semantics { contentDescription = seek },
                onValueChangeFinished = {
                    dragging?.let { playback.seekTo(path, (it * total).toLong()) }
                    dragging = null
                },
                colors = if (color == Color.Unspecified) {
                    SliderDefaults.colors()
                } else {
                    SliderDefaults.colors(thumbColor = color, activeTrackColor = color, inactiveTrackColor = color.copy(alpha = 0.3f))
                },
            )
            Text(
                "${formatLength(dragging?.let { (it * total).toLong() } ?: position)} / ${audioLength(total)}",
                Modifier.padding(horizontal = 8.dp),
                color = tint,
                style = MaterialTheme.typography.labelMedium,
            )
        } else {
            Box(Modifier.weight(1f))
        }
    }
}

private const val AUDIO_POSITION_INTERVAL_MS = 250L

/**
 * An audio file's duration beside its size, "00:42 · 180 kB", or the size alone while the duration is unknown (docs/design.md §4).
 * A length of 0 is no length: it shows the size alone, never "00:00".
 */
@Composable
internal fun durationAndSize(durationMs: Long?, size: Long): String = listOfNotNull(durationMs?.takeIf { it > 0 }?.let(::audioLength), Formatter.formatShortFileSize(LocalContext.current, size)).joinToString(" · ")

/** An audio file's length as "00:42". A voice note shorter than a second reads "00:01", as one that exists is never "00:00" long. */
internal fun audioLength(millis: Long): String = formatLength(millis.coerceAtLeast(1000))

private val audioLengths = LruCache<String, Long>(500)

/**
 * The length of an audio file the index has none for, such as a trashed one, read from the file with the scan's reader, or null
 * until it is read or when it cannot be. Kept by path, as a video tile keeps its length.
 */
@Composable
internal fun rememberAudioLength(file: File): Long? {
    val read = remember(file) { mutableStateOf(audioLengths[file.path]) }
    LaunchedEffect(file) {
        if (read.value != null) return@LaunchedEffect
        val millis = withContext(Dispatchers.IO) { runCatching { readAudioDurationMs(file) }.getOrNull() } ?: NO_LENGTH
        audioLengths.put(file.path, millis)
        read.value = millis
    }
    return read.value?.takeIf { it != NO_LENGTH }
}
