// The parts of a review page (docs/design.md §8): its header, the header of a group of copies, the expand mark of a tile
// and the row of an audio file or a file.
package io.github.bert0ns.anteater.ui

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.materialIcon
import androidx.compose.material.icons.materialPath
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.review.ReviewGroup
import io.github.bert0ns.anteater.review.ReviewItem
import java.io.File

/**
 * The top of a review page: back, the category with the page under it, the "i" that reads the hint again and the sort
 * menu, then how far the pages are. Focus goes to the title when [pageTurn] changes, so a screen reader hears the new page.
 */
@Composable
internal fun ReviewHeader(
    title: String?,
    subtitle: String?,
    pageNumber: Int,
    pageCount: Int,
    pageTurn: Int,
    onBack: () -> Unit,
    onInfo: (() -> Unit)?,
    sortMenu: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    columnsButton: @Composable () -> Unit = {},
    /** The last page turn the title took focus for. A screen with more than one header shares it between them. */
    focusedTurn: MutableIntState = remember { mutableIntStateOf(pageTurn) },
    showBack: Boolean = true,
    /** Moves TalkBack focus to the title whenever the category or page changes. */
    focusKey: Any = pageTurn,
) {
    val focus = remember { FocusRequester() }
    val lastFocusKey = remember { arrayOf<Any>(focusKey) }
    LaunchedEffect(pageTurn, focusKey) {
        if ((pageTurn != focusedTurn.intValue || focusKey != lastFocusKey[0]) && title != null) focus.requestFocus()
        focusedTurn.intValue = pageTurn
        lastFocusKey[0] = focusKey
    }
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (showBack) {
                IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
            }
            Column(Modifier.weight(1f).padding(start = if (showBack) 8.dp else 12.dp, end = 8.dp)) {
                if (title != null) {
                    Text(
                        title,
                        Modifier.focusRequester(focus).focusable().semantics { heading() },
                        style = MaterialTheme.typography.headlineSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (onInfo != null) {
                IconButton(onInfo) { Icon(Icons.Outlined.Info, stringResource(R.string.review_info)) }
            }
            columnsButton()
            sortMenu()
        }
        if (pageCount > 1) {
            // The subtitle says the page, so the bar says nothing more.
            LinearProgressIndicator(
                progress = { pageNumber.toFloat() / pageCount },
                Modifier.fillMaxWidth().padding(horizontal = Spacing.margin, vertical = 4.dp).clearAndSetSemantics { testTag = "page-progress" },
                color = MaterialTheme.colorScheme.onSurface,
                trackColor = LocalPalette.current.track,
            )
        }
    }
}

/** "3 similar photos" and "Keep all", which takes the marks off the group. */
@Composable
internal fun GroupHeader(group: ReviewGroup, category: Category?, mediaType: MediaType, markedCount: Int, onKeepAll: () -> Unit) {
    val count = group.images.size
    val videos = mediaType == MediaType.VIDEO
    val title = when {
        category == Category.BURST -> pluralStringResource(R.plurals.group_burst, count, count)
        category == Category.TAKES -> pluralStringResource(R.plurals.group_takes, count, count)
        category == Category.NEAR_DUPLICATE -> pluralStringResource(if (videos) R.plurals.group_similar_videos else R.plurals.group_similar, count, count)
        mediaType == MediaType.VIDEO -> pluralStringResource(R.plurals.group_identical_videos, count, count)
        mediaType == MediaType.AUDIO -> pluralStringResource(R.plurals.group_identical_audio, count, count)
        mediaType == MediaType.IMAGE -> pluralStringResource(R.plurals.group_identical, count, count)
        else -> {
            val size = Formatter.formatShortFileSize(LocalContext.current, group.images.first().image.size)
            pluralStringResource(R.plurals.group_identical_files, count, count, size)
        }
    }
    val state = pluralStringResource(if (mediaType == MediaType.IMAGE) R.plurals.group_marked else R.plurals.group_marked_other, markedCount, markedCount)
    val keepAll = stringResource(if (mediaType == MediaType.IMAGE) R.string.keep_all else R.string.keep_all_other)
    val described = stringResource(R.string.keep_all_group, keepAll, title)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            Modifier.weight(1f).semantics {
                heading()
                stateDescription = state
            },
            style = MaterialTheme.typography.titleSmall,
        )
        TextButton(
            onKeepAll,
            Modifier.semantics { contentDescription = described },
            enabled = markedCount > 0,
            colors = ButtonDefaults.textButtonColors(contentColor = LocalPalette.current.keep),
        ) { Text(keepAll, Modifier.clearAndSetSemantics {}, fontWeight = FontWeight.Medium) }
    }
}

/** A video's length on its tile, with the play mark. The tile's description says it. */
@Composable
internal fun LengthLabel(length: String, modifier: Modifier = Modifier) = Row(
    modifier.clip(MaterialTheme.shapes.small).background(PhotoLabelColor).padding(start = 4.dp, end = 7.dp, top = 3.dp, bottom = 3.dp).clearAndSetSemantics {},
    horizontalArrangement = Arrangement.spacedBy(2.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(Icons.Filled.PlayArrow, null, Modifier.size(14.dp), tint = Color.White)
    if (length.isNotEmpty()) Text(length, color = Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
}

/**
 * The mark at a tile's bottom corner that opens it full size, as a long press does. A screen reader has that as an action
 * of the tile, so it skips the mark.
 */
@Composable
internal fun ExpandMark(onClick: () -> Unit, modifier: Modifier = Modifier) {
    // The clearing comes before the click in the chain, or the click stays as a stop of its own with no name.
    Box(modifier.size(48.dp).clearAndSetSemantics { testTag = "expand" }.clickable(onClick = onClick).padding(MarkInset), Alignment.BottomEnd) {
        Box(Modifier.size(28.dp).background(ExpandGround, CircleShape), Alignment.Center) {
            Icon(OpenInFullIcon, null, Modifier.size(16.dp), tint = Color.White)
        }
    }
}

private val ExpandGround = Color(0xFF0A0C0E).copy(alpha = 0.66f)

/** Two arrows going apart, the "open in full" of Material. The core icon set has none and the extended one is large. */
internal val OpenInFullIcon: ImageVector = materialIcon("Expand") {
    materialPath {
        moveTo(21f, 11f)
        verticalLineTo(3f)
        horizontalLineToRelative(-8f)
        lineToRelative(3.29f, 3.29f)
        lineToRelative(-10f, 10f)
        lineTo(3f, 13f)
        verticalLineToRelative(8f)
        horizontalLineToRelative(8f)
        lineToRelative(-3.29f, -3.29f)
        lineToRelative(10f, -10f)
        close()
    }
}

/** A quaver, for an audio file that cannot play, where the play button was. */
private val NoteIcon: ImageVector = materialIcon("Note") {
    materialPath {
        moveTo(12f, 3f)
        verticalLineToRelative(10.55f)
        curveToRelative(-0.59f, -0.34f, -1.27f, -0.55f, -2f, -0.55f)
        curveToRelative(-2.21f, 0f, -4f, 1.79f, -4f, 4f)
        reflectiveCurveToRelative(1.79f, 4f, 4f, 4f)
        reflectiveCurveToRelative(4f, -1.79f, 4f, -4f)
        verticalLineTo(7f)
        horizontalLineToRelative(4f)
        verticalLineTo(3f)
        close()
    }
}

/**
 * The reason a row shows: only one that says more than the category's name, which for now is that an installer's version
 * is installed already, or a newer one.
 */
private fun rowReason(item: ReviewItem): Reason? = item.reasons.firstNotNullOfOrNull(::reasonOf)
    ?.takeIf { it.id == R.string.reason_installed_apk_same || it.id == R.string.reason_installed_apk_newer }

/**
 * A file of an audio or file category: Play, or the icon of its kind, the name over its folder, the size, the bin or the
 * check and the expand mark. A tap marks, a long press opens it full size, and a screen reader has one stop with those as
 * actions, and Play.
 */
@Composable
internal fun CategoryRow(item: ReviewItem, marked: Boolean, playback: AudioPlayback?, onToggle: () -> Unit, onOpen: () -> Unit) {
    val path = item.image.path
    val name = File(path).name
    // A screen reader says an audio file's name without its ending, and a file's whole, as the ending says what it is.
    val spokenName = if (playback != null) File(path).nameWithoutExtension else name
    // A chat app files voice notes by week, "202644", which says nothing: the folder above names them.
    val parent = File(path).parentFile
    val folder = (parent?.takeUnless { it.name.all(Char::isDigit) } ?: parent?.parentFile)?.name.orEmpty()
    val length = item.durationMs?.takeIf { it > 0 }
    val cannotPlay = playback != null && (!canPlayAudio(path) || playback.failed == path)
    val playing = playback != null && playback.loaded == path && playback.playing
    val size = Formatter.formatShortFileSize(LocalContext.current, item.image.size)
    // With large text the size would leave the name a few letters.
    val largeText = LocalDensity.current.fontScale >= LARGE_TEXT
    val detail = listOfNotNull(folder, if (cannotPlay) stringResource(R.string.audio_not_playable) else length?.let(::audioLength)).joinToString(" · ")
    val reason = rowReason(item)?.text()
    val state = stringResource(if (marked) R.string.selected_for_trash_other else R.string.kept_other)
    val described = stringResource(
        R.string.tile_description,
        listOfNotNull(spokenName, length?.let { spokenLength(it) }, size, stringResource(R.string.row_folder, folder), reason).joinToString(", "),
        state,
    )
    val toggle = stringResource(if (marked) R.string.action_keep else R.string.action_trash)
    val open = stringResource(R.string.action_open_full_size)
    val play = stringResource(if (playing) R.string.audio_pause else R.string.audio_play)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp)
            .combinedClickable(onClick = onToggle, onClickLabel = toggle, onLongClick = onOpen, onLongClickLabel = open)
            .semantics {
                contentDescription = described
                customActions = buildList {
                    if (playback != null && !cannotPlay) {
                        add(
                            CustomAccessibilityAction(play) {
                                playback.toggle(path)
                                true
                            },
                        )
                    }
                    add(
                        CustomAccessibilityAction(toggle) {
                            onToggle()
                            true
                        },
                    )
                    add(
                        CustomAccessibilityAction(open) {
                            onOpen()
                            true
                        },
                    )
                }
            }
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (playback != null && !cannotPlay) {
            IconButton(
                { playback.toggle(path) },
                Modifier.clip(CircleShape).background(LocalPalette.current.card).clearAndSetSemantics { testTag = "play $name" },
            ) { Icon(if (playing) Pause else Icons.Filled.PlayArrow, null) }
        } else {
            Box(Modifier.size(48.dp), Alignment.Center) {
                if (playback != null) {
                    Icon(NoteIcon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Icon(painterResource(iconOf(item.image)), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        // The row's description says all of it.
        Column(Modifier.weight(1f).padding(start = 4.dp).clearAndSetSemantics {}) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            if (reason != null) Text(reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (largeText) Text(size, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        }
        if (!largeText) Text(size, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        if (marked) TrashMark() else KeptMark()
        Box(Modifier.size(48.dp).clearAndSetSemantics { testTag = "expand" }.clickable(onClick = onOpen), Alignment.Center) {
            Icon(OpenInFullIcon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A length in words, as a screen reader says it: "1 second", "2 minutes, 5 seconds". */
@Composable
internal fun spokenLength(millis: Long): String {
    val seconds = (millis.coerceAtLeast(1000) / 1000).toInt()
    val minutes = seconds / 60
    val rest = seconds % 60
    return listOfNotNull(
        if (minutes > 0) pluralStringResource(R.plurals.spoken_minutes, minutes, minutes) else null,
        if (rest > 0) pluralStringResource(R.plurals.spoken_seconds, rest, rest) else null,
    ).joinToString(", ")
}

/** The sentence of a category, then what the marks mean: the hint of the first page and of the "i". */
@Composable
internal fun reviewHint(category: Category?, mediaType: MediaType, nothingMarked: Boolean): String {
    val videos = mediaType == MediaType.VIDEO
    val why = category?.let {
        stringResource(
            when (it) {
                Category.EXACT_DUPLICATE -> R.string.hint_exact_duplicate
                Category.NEAR_DUPLICATE -> R.string.hint_near_duplicate
                Category.BURST -> R.string.hint_burst
                Category.BLURRY -> R.string.hint_blurry
                Category.BAD_EXPOSURE -> if (videos) R.string.hint_bad_exposure_videos else R.string.hint_bad_exposure
                Category.SCREENSHOT -> R.string.hint_screenshot
                Category.DOCUMENT -> R.string.hint_document
                Category.FORWARDED -> if (videos) R.string.hint_forwarded_videos else R.string.hint_forwarded
                Category.STICKER -> R.string.hint_sticker
                Category.TAKES -> R.string.hint_takes
                Category.SHORT_CLIPS -> R.string.hint_short_clips
                Category.EMPTY_TEMPORARY -> R.string.hint_empty_temporary
                Category.SHORT_AUDIO -> R.string.hint_short_audio
                Category.INSTALLED_APK -> R.string.hint_installed_apk
            },
        )
    }
    val marks = stringResource(
        when {
            nothingMarked -> R.string.hint_nothing_marked
            mediaType == MediaType.IMAGE -> R.string.hint_marks
            else -> R.string.hint_marks_other
        },
    )
    return listOfNotNull(why, marks).joinToString(" ")
}
