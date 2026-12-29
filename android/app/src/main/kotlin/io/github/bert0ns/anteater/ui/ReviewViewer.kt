package io.github.bert0ns.anteater.ui

import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.review.ReviewGroup
import io.github.bert0ns.anteater.review.ReviewItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
private fun MarkChoice(marked: Boolean, enabled: Boolean = true, onToggle: () -> Unit) {
    val colors = LocalPalette.current
    val reduced = isReducedMotion()
    val colorSpec = if (reduced) snap<Color>() else tween(SHORT_MOTION_MS)
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else .4f).selectableGroup()
            .semantics { collectionInfo = CollectionInfo(rowCount = 1, columnCount = 2) }
            .background(colors.raised, CircleShape).padding(4.dp),
    ) {
        for ((index, trash) in listOf(false, true).withIndex()) {
            val selected = marked == trash
            val targetFill = if (!selected) {
                Color.Transparent
            } else if (trash) {
                colors.redc
            } else {
                colors.keepc
            }
            val targetContent = if (!selected) {
                colors.text
            } else if (trash) {
                colors.onredc
            } else {
                colors.onkeepc
            }
            val fill by animateColorAsState(targetFill, colorSpec, label = "markChoiceFill")
            val content by animateColorAsState(targetContent, colorSpec, label = "markChoiceContent")
            Row(
                Modifier.weight(1f).clip(CircleShape).background(fill)
                    .selectable(selected, enabled, Role.RadioButton) { if (!selected) onToggle() }
                    .semantics { collectionItemInfo = CollectionItemInfo(rowIndex = 0, rowSpan = 1, columnIndex = index, columnSpan = 1) }
                    .heightIn(min = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AnimatedVisibility(
                    visible = selected,
                    enter = if (reduced) EnterTransition.None else fadeIn(tween(SHORT_MOTION_MS)) + expandHorizontally(tween(SHORT_MOTION_MS)),
                    exit = if (reduced) ExitTransition.None else fadeOut(tween(SHORT_MOTION_MS)) + shrinkHorizontally(tween(SHORT_MOTION_MS)),
                ) {
                    Icon(if (trash) Icons.Default.Delete else Icons.Default.Check, null, Modifier.size(20.dp), tint = content)
                }
                Text(stringResource(if (trash) R.string.viewer_trash else R.string.action_keep), color = content, style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

@Composable
private fun MarkHint() {
    Text(stringResource(R.string.viewer_confirm), Modifier.fillMaxWidth().padding(vertical = 4.dp), color = LocalPalette.current.muted, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
}

@Composable
internal fun ReviewViewer(
    groups: List<ReviewGroup>,
    start: MediaRef,
    marked: Set<String>,
    onToggle: (MediaRef) -> Unit,
    loops: LoopPlayers,
    onExclude: (MediaRef) -> Unit,
    onFavorite: (MediaRef, Boolean) -> Unit,
    onPath: (String?) -> Unit,
) {
    val items = groups.flatMap { it.images }
    val pager = rememberPagerState(items.indexOfFirst { it.image.path == start.path }.coerceAtLeast(0)) { items.size }
    val current = items.getOrNull(pager.currentPage) ?: return
    val video = start.mediaType == MediaType.VIDEO
    val group = groups.first { current in it.images }
    val best = group.images.firstOrNull { it.isBest && it != current && !video }
    val copies = group.images.filterNot { it.isBest }
    var showingBest by rememberSaveable(current.image.path) { mutableStateOf(false) }
    val position = rememberSaveable(
        current.image.path,
        stateSaver = listSaver(
            save = { p: PhotoPosition -> listOf(p.centerU, p.centerV, p.scale) },
            restore = { PhotoPosition(it[0], it[1], it[2]) },
        ),
    ) { mutableStateOf(PhotoPosition()) }
    var geometry by remember(current.image.path, best?.image?.path) { mutableStateOf(PhotoGeometry() to PhotoGeometry()) }
    LaunchedEffect(current.image.path, best?.image?.path) {
        if (!video) {
            geometry = withContext(Dispatchers.IO) {
                try {
                    photoGeometry(File(current.image.path), best?.let { File(it.image.path) })
                } catch (_: SecurityException) {
                    // Storage access can be revoked while the viewer is open.
                    PhotoGeometry() to PhotoGeometry()
                }
            }
        }
    }
    val fold = isOpenFold()
    val paired = fold && best != null
    val preview = !fold && showingBest && best != null
    val shown = if (preview) best else current
    val playback = rememberVideoPlayback(loops = loops)
    val close = { onPath(null) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val toggle: (ReviewItem) -> Unit = {
        haptics.performHapticFeedback(Haptic.TICK.type)
        onToggle(it.image)
    }
    LaunchedEffect(pager.settledPage, items) {
        val path = items.getOrNull(pager.settledPage)?.image?.path ?: return@LaunchedEffect
        if (playback.loaded != null && playback.loaded != path) playback.stop()
        onPath(path)
    }
    ViewerDialog(close, pager.currentPage, true) { bar ->
        if (video) BarAutoHide(playback)
        val file = File(shown.image.path)
        val title = when {
            shown.isBest -> stringResource(R.string.best_copy)
            best != null -> stringResource(R.string.tile_copy, copies.indexOf(current) + 1, copies.size)
            else -> stringResource(R.string.viewer_position, pager.currentPage + 1, items.size)
        }
        val select: (ReviewItem) -> Unit = { item -> scope.launch { pager.scrollToPage(items.indexOf(item)) } }
        val header: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(close) { Icon(Icons.Default.Close, stringResource(R.string.close), tint = Color.White) }
                if (paired) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.viewer_group, group.images.size), color = Color.White)
                        Text(title, style = MaterialTheme.typography.labelSmall, color = LocalPalette.current.muted)
                    }
                    Text(stringResource(R.string.viewer_zoom), Modifier.weight(1f), color = LocalPalette.current.muted, style = MaterialTheme.typography.bodySmall)
                } else {
                    Text(title, Modifier.weight(1f), color = Color.White)
                    ViewerActions(shown, marked, onFavorite, onExclude)
                }
            }
        }
        val picture: @Composable (Modifier) -> Unit = { modifier ->
            HorizontalPager(pager, modifier.testTag("fullSize"), key = { items[it].image.path }) { index ->
                val item = items[index]
                CompositionLocalProvider(LocalPageSettled provides (index == pager.currentPage && !pager.isScrollInProgress)) {
                    if (video) {
                        if (item.unreadable) {
                            UnreadableMedia(item.image.path, video = true, onClose = close)
                        } else {
                            VideoPage(File(item.image.path), "Review.fullSize", playback, false, close)
                        }
                    } else if (item == current && paired) {
                        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Box(Modifier.weight(1f).clipToBounds()) { ZoomableImage(best.image.path, close, position, geometry.second, showUnreadable = true) }
                            Box(Modifier.weight(1f).clipToBounds()) { ZoomableImage(current.image.path, close, position, geometry.first, showUnreadable = true) }
                        }
                    } else {
                        Box(Modifier.fillMaxSize()) {
                            if (item == current) {
                                ZoomableImage(shown.image.path, close, position, if (preview) geometry.second else geometry.first, showUnreadable = true)
                            } else {
                                ZoomableImage(item.image.path, close)
                            }
                            if (item == current && best != null) {
                                val colors = LocalPalette.current
                                var toggledBest by remember(current.image.path) { mutableStateOf(false) }
                                Text(
                                    stringResource(if (preview) R.string.viewer_showing_best else R.string.viewer_show_best),
                                    Modifier.align(Alignment.BottomCenter).padding(10.dp).clip(CircleShape)
                                        .background(if (preview) colors.keepc else colors.popup.copy(alpha = .92f))
                                        .toggleable(preview, role = Role.Switch) {
                                            toggledBest = true
                                            showingBest = it
                                        }
                                        .then(if (toggledBest) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier)
                                        .padding(horizontal = 20.dp, vertical = 14.dp),
                                    color = if (preview) colors.onkeepc else colors.text,
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }
            }
        }
        val footer: @Composable () -> Unit = {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                if (paired) {
                    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        for (item in listOf(best, current)) {
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (bar.shown) {
                                        Box(Modifier.weight(1f)) { ViewerFacts(item, if (item.isBest) stringResource(R.string.best_copy) else title) }
                                    } else {
                                        Box(Modifier.weight(1f))
                                    }
                                    ViewerActions(item, marked, onFavorite, onExclude, inMenu = true)
                                }
                                MarkChoice(item.image.path in marked) { toggle(item) }
                            }
                        }
                    }
                    if (bar.shown) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                            Box(Modifier.weight(1f)) { PageStrip(group.images, current, marked, true, select) }
                            val next = groups.getOrNull(groups.indexOf(group) + 1)?.images
                            if (!next.isNullOrEmpty()) {
                                OutlinedButton({ select(next.firstOrNull { !it.isBest } ?: next.first()) }, Modifier.weight(1f)) { Text(stringResource(R.string.viewer_next_group)) }
                            }
                        }
                    }
                } else {
                    if (bar.shown) {
                        if (video) {
                            val length = current.durationMs ?: if (current.unreadable) null else rememberLengthMillis(file, "${file.path}|${current.image.size}|${current.image.mtimeNs}")
                            if (playback.failed == file.path) OpenWithButton(file.path)
                            VideoControls(playback, file, "Review.fullSize", length, current.unreadable)
                        }
                        val strip = if (best != null || current.isBest) group.images else items
                        if (fold) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f)) { ViewerFacts(shown) }
                                Box(Modifier.weight(1f)) { PageStrip(strip, current, marked, true, select) }
                            }
                        } else {
                            ViewerFacts(shown)
                            PageStrip(strip, current, marked, !preview, select)
                        }
                    }
                    MarkChoice(current.image.path in marked, !preview) { toggle(current) }
                }
                MarkHint()
            }
        }
        val screen = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
        val landscape = with(LocalDensity.current) {
            val size = LocalWindowInfo.current.containerSize
            size.height.toDp() < 500.dp && size.width > size.height
        }
        if (landscape && !fold) {
            Row(screen) {
                picture(Modifier.weight(1.3f).fillMaxSize())
                Column(Modifier.weight(1f)) {
                    header()
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Bottom) { footer() }
                }
            }
        } else {
            Column(screen) {
                header()
                picture(Modifier.weight(1f).fillMaxWidth())
                footer()
            }
        }
        val details = bar.detailsPath ?: file.path
        if (bar.details) {
            FileDetailsSheet(details, details) {
                bar.details = false
                bar.detailsPath = null
            }
        }
    }
}

@Composable
private fun ViewerActions(item: ReviewItem, marked: Set<String>, onFavorite: (MediaRef, Boolean) -> Unit, onExclude: (MediaRef) -> Unit, inMenu: Boolean = false) {
    val path = item.image.path
    val haptics = LocalHapticFeedback.current
    FavoriteToggle(item.isFavorite, path !in marked, if (item.image.mediaType == MediaType.VIDEO) R.string.favorite_off_marked_video else R.string.favorite_off_marked, rememberInGallery(path)) {
        haptics.performHapticFeedback(Haptic.TICK.type)
        onFavorite(item.image, it)
    }
    ViewerMenu(item.image, inMenu, onExclude)
}

@Composable
internal fun ViewerMenu(image: MediaRef, inMenu: Boolean, onExclude: (MediaRef) -> Unit) {
    val bar = LocalFullSizeBar.current
    val path = image.path
    val share = if (inMenu) shareAction(path, bar.trashAfterShare) else null
    if (share == null) ShareButton(path, thenTrash = bar.trashAfterShare)
    Box {
        var open by remember(path) { mutableStateOf(false) }
        IconButton({ open = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.storage_more), tint = Color.White) }
        DropdownMenu(open, { open = false }, Modifier.width(280.dp)) {
            DropdownMenuItem({ Text(stringResource(R.string.file_details)) }, {
                open = false
                bar.detailsPath = path
                bar.details = true
            }, leadingIcon = { Icon(Icons.Default.Info, null) })
            DropdownMenuItem({ Text(stringResource(R.string.exclude_folder)) }, {
                open = false
                onExclude(image)
            }, leadingIcon = { Icon(Icons.Default.Clear, null) })
            if (share != null) {
                DropdownMenuItem({ Text(stringResource(R.string.share)) }, {
                    open = false
                    share()
                }, leadingIcon = { Icon(ShareIcon, null) })
            }
            if (bar.offersTrashAfterShare) {
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Default.Delete, null)
                    TrashAfterShareSwitch(bar)
                }
            }
        }
    }
}

@Composable
private fun ViewerFacts(item: ReviewItem, title: String? = null) {
    val file = File(item.image.path)
    val locale = LocalConfiguration.current.locales[0]
    Column(Modifier.heightIn(max = 100.dp).verticalScroll(rememberScrollState())) {
        val reasons = if (title == null) item.reasons.mapNotNull(::reasonOf) else emptyList()
        if (reasons.isEmpty()) Text(title ?: file.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        for (reason in reasons) Text(reason.text(), color = Color.White, style = MaterialTheme.typography.titleSmall)
        val size = Formatter.formatShortFileSize(LocalContext.current, item.image.size)
        val facts = listOfNotNull(size, item.pixels?.let { "${megapixelsText(it, locale)} MP" }, item.durationMs?.let(::formatLength), stringResource(R.string.favorite).takeIf { item.isFavorite })
        Row {
            Text(file.parentFile?.name.orEmpty(), Modifier.weight(1f, fill = false), color = LocalPalette.current.muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(" · " + facts.joinToString(" · "), color = LocalPalette.current.muted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun PageStrip(items: List<ReviewItem>, current: ReviewItem, marked: Set<String>, enabled: Boolean, onSelect: (ReviewItem) -> Unit) {
    val state = rememberLazyListState()
    LaunchedEffect(current.image.path) { state.scrollToItem((items.indexOf(current) - 2).coerceAtLeast(0)) }
    LazyRow(Modifier.fillMaxWidth().alpha(if (enabled) 1f else .4f).padding(vertical = 8.dp), state) {
        items(items.size, key = { items[it].image.path }) { index ->
            val item = items[index]
            val file = File(item.image.path)
            val shape = RoundedCornerShape(8.dp)
            val edge = if (item == current) Modifier.border(2.dp, Color.White, shape) else Modifier
            val video = item.image.mediaType == MediaType.VIDEO
            val stateLabel = stringResource(
                if (file.path in marked) {
                    if (video) R.string.selected_for_trash_other else R.string.selected_for_trash
                } else {
                    if (video) R.string.kept_other else R.string.kept
                },
            )
            Box(Modifier.size(56.dp).semantics { contentDescription = "${file.name}. $stateLabel" }.then(edge).clip(shape).selectable(item == current, enabled) { onSelect(item) }.padding(4.dp).clip(shape)) {
                if (video) {
                    VideoFrame(file, "Review.strip", Modifier.fillMaxSize(), unreadable = item.unreadable, small = true)
                } else {
                    TracedAsyncImage(file, "Review.strip", null, Modifier.fillMaxSize(), tile = true, meta = item.image)
                }
                val corner = Modifier.align(Alignment.TopEnd).size(18.dp)
                if (file.path in marked) TrashMark(corner) else KeptMark(corner)
            }
        }
    }
}

@Composable
internal fun UnreadableMedia(path: String, video: Boolean, onClose: (() -> Unit)? = null) {
    val tap = if (onClose != null) Modifier.clickable(interactionSource = null, indication = null, onClickLabel = stringResource(R.string.close), onClick = onClose) else Modifier
    Column(
        Modifier.fillMaxSize().background(LocalPalette.current.card).then(tap).padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Default.Warning, null, Modifier.size(44.dp), tint = LocalPalette.current.muted)
        Text(stringResource(R.string.video_unreadable), style = MaterialTheme.typography.titleLarge, color = Color.White)
        Text(stringResource(if (video) R.string.viewer_video_error else R.string.viewer_photo_error), textAlign = TextAlign.Center, color = LocalPalette.current.muted)
        OpenWithButton(path)
    }
}
