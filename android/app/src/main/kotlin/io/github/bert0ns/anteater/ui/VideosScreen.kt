// The tile and the full size view of a video (docs/design.md §6.5, §8), which Storage shows.
package io.github.bert0ns.anteater.ui

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.review.VideoItem
import java.io.File

/** The length the index read, or else the one the tile reads from the file, as the trash does: a video scan is not needed to show it. */
@Composable
private fun VideoItem.lengthText(): String? = durationMs?.let(::formatLength) ?: if (unreadable) null else rememberDuration(File(video.path), "${video.path}|${video.size}|${video.mtimeNs}")

/**
 * A frame with its length and size, and the clip or the slideshow over it while it moves, by [motion]. A tap selects it and
 * a long press opens it full size. A video that cannot be read draws a placeholder and says so. The videos of Storage use it.
 */
@Composable
internal fun VideoTile(item: VideoItem, selected: Boolean, motion: TileMotion, onHold: () -> Unit, onToggle: () -> Unit) {
    val path = item.video.path
    val size = Formatter.formatShortFileSize(LocalContext.current, item.video.size)
    val length = item.lengthText()
    val parts = buildList {
        add(stringResource(R.string.tile_description, File(path).name, videoDetails(item.video.size, length)))
        if (item.unreadable) add(stringResource(R.string.video_unreadable))
        add(stringResource(if (selected) R.string.video_tile_selected else R.string.video_tile_not_selected))
        if (item.isFavorite) add(stringResource(R.string.favorite_video))
    }
    val toggle = stringResource(if (selected) R.string.action_deselect else R.string.action_select)
    val open = stringResource(R.string.action_open_full_size)
    Box(
        Modifier.aspectRatio(1f).padding(2.dp)
            .border(if (selected) 3.dp else 0.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
            .combinedClickable(onClick = onToggle, onClickLabel = toggle, onLongClick = onHold, onLongClickLabel = open)
            .semantics {
                role = Role.Checkbox
                this.selected = selected
                contentDescription = parts.joinToString(". ")
                customActions = listOf(
                    CustomAccessibilityAction(toggle) {
                        onToggle()
                        true
                    },
                    CustomAccessibilityAction(open) {
                        onHold()
                        true
                    },
                )
            },
    ) {
        VideoFrame(File(path), "Videos.tile", Modifier.fillMaxSize(), unreadable = item.unreadable)
        motion.Over(item.video, item.durationMs, Modifier.fillMaxSize())
        // The description says all of this, so the visible texts stay out of the screen reader's way.
        Row(Modifier.align(Alignment.TopStart).clearAndSetSemantics {}.background(Color.Black.copy(alpha = 0.6f)).padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.PlayArrow, null, Modifier.size(16.dp), tint = Color.White)
            if (length != null) Text(length, color = Color.White, style = MaterialTheme.typography.labelSmall)
        }
        Text(size, Modifier.align(Alignment.BottomStart).background(Color.Black.copy(alpha = 0.6f)).padding(4.dp).clearAndSetSemantics {}, color = Color.White, style = MaterialTheme.typography.labelSmall)
        // The heart sits at the bottom right, and at the top right once selected, beside the check.
        if (selected) {
            Row(Modifier.align(Alignment.TopEnd).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                SelectedCheck()
                if (item.isFavorite) FavoriteHeart(Modifier.clearAndSetSemantics {})
            }
        } else if (item.isFavorite) {
            FavoriteHeart(Modifier.align(Alignment.BottomEnd).padding(4.dp).clearAndSetSemantics {})
        }
    }
}

/**
 * The videos of the list at full size, over the viewer the review and Storage share: a tap on a video plays it, with the controls
 * and the strip of frames in the bar, a swipe to another video stops it, and a heart makes the video a gallery favourite or takes
 * that off (§8). Without [onFavorite] the heart only shows a favourite.
 */
@Composable
internal fun VideosFullSize(videos: List<VideoItem>, start: VideoItem, selected: Set<String>, onToggle: (String) -> Unit, onFavorite: ((MediaRef, Boolean) -> Unit)?, loops: LoopPlayers, onClose: () -> Unit, onExclude: (MediaRef) -> Unit) {
    val haptics = LocalHapticFeedback.current
    val playback = rememberVideoPlayback(loops = loops)
    // A video that leaves the list while it plays leaves the pager's page where it was, so no swipe stops it.
    val paths = videos.map { it.video.path }
    LaunchedEffect(paths) { if (playback.loaded != null && playback.loaded !in paths) playback.stop() }
    val image: @Composable (Int) -> Unit = { page ->
        videos.getOrNull(page)?.let {
            if (it.unreadable) UnreadableMedia(it.video.path, video = true, onClose = onClose) else VideoPage(File(it.video.path), "Videos.fullSize", playback, false, onClose)
        }
    }
    FullSizeViewer(videos.map { it.video.path }, start.video.path, onClose, image, onPage = { if (playback.loaded != paths.getOrNull(it)) playback.stop() }, customHeader = { videos.getOrNull(it)?.unreadable == true }) { page ->
        val item = videos.getOrNull(page) ?: return@FullSizeViewer // the list emptied under the dialog; the screen closes it next

        // A selected video is one the user means to trash, and a favourite and a trash contradict each other, as in the review.
        val heart: @Composable () -> Unit = if (onFavorite == null) {
            { if (item.isFavorite) FavoriteHeart() }
        } else {
            {
                FavoriteToggle(item.isFavorite, enabled = item.video.path !in selected, offReason = R.string.favorite_off_selected_video, inGallery = rememberInGallery(item.video.path)) {
                    haptics.performHapticFeedback(Haptic.TICK.type)
                    onFavorite(item.video, it)
                }
            }
        }
        if (item.unreadable) {
            Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color.Black).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).testTag("unreadableTopBar"), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClose) { Icon(Icons.Default.Close, stringResource(R.string.close), tint = Color.White) }
                Text(stringResource(R.string.storage_kind_video), Modifier.weight(1f), color = Color.White)
                heart()
                ViewerMenu(item.video, false, onExclude)
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).padding(16.dp).testTag("unreadableBottomBar")) {
                Text(File(item.video.path).name, color = Color.White)
                val folder = File(item.video.path).parentFile?.name.orEmpty()
                val size = Formatter.formatShortFileSize(LocalContext.current, item.video.size)
                Text(if (folder.isEmpty()) size else "$folder · $size", color = LocalPalette.current.muted)
                Button({ onToggle(item.video.path) }, Modifier.fillMaxWidth()) {
                    Text(stringResource(if (item.video.path in selected) R.string.action_deselect else R.string.action_select))
                }
            }
            return@FullSizeViewer
        }
        FullSizeToggle(item.video.path in selected, stringResource(R.string.video_tile_selected), MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary) { onToggle(item.video.path) }
        FullSizeBar(item.video.path, item.isFavorite, heart = heart, playback = playback) {
            val file = File(item.video.path)
            val length = item.durationMs ?: if (item.unreadable) null else rememberLengthMillis(file, "${item.video.path}|${item.video.size}|${item.video.mtimeNs}")
            if (playback.failed == file.path) OpenWithButton(file.path)
            VideoControls(playback, file, "Videos.fullSize", length, false)
            Text(videoDetails(item.video.size, item.lengthText()), color = Color.White, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
