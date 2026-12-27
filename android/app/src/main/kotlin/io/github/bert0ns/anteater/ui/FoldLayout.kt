package io.github.bert0ns.anteater.ui

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import io.github.bert0ns.anteater.R

/** Widths of the open Fold's side panel (docs/redesign/README.md). */
val PANEL_OPEN_WIDTH = 300.dp
val PANEL_OPEN_LARGE_WIDTH = 320.dp
val PANEL_FOLDED_WIDTH = 72.dp

/** The narrowest open Fold (700 dp) beside the widest panel. */
private val MIN_DETAIL_WIDTH = 380.dp

private val EmphasizedEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private const val PANEL_MOVE_MS = 300
private const val PANEL_TEXT_FADE_MS = 100
private const val PANEL_REDUCED_MOTION_MS = 150
private const val DESTINATION_MAX_FONT_SCALE = 1.5f

/**
 * Whether the window is wide and tall enough for the open Fold layout (panel + detail and one bottom bar).
 * Phones in landscape are wide enough, but too low (docs/redesign/README.md).
 */
fun isOpenFold(width: Dp, height: Dp): Boolean = width >= 700.dp && height >= 600.dp

@Composable
fun isOpenFold(): Boolean {
    val size = LocalWindowInfo.current.containerSize
    return with(LocalDensity.current) { isOpenFold(size.width.toDp(), size.height.toDp()) }
}

/** Width of the open side panel for [fontScale]: 300 dp normally, 320 dp with large text. */
fun panelOpenWidth(fontScale: Float): Dp = if (fontScale >= LARGE_TEXT) PANEL_OPEN_LARGE_WIDTH else PANEL_OPEN_WIDTH

/** Target width of the side panel for [folded] and [fontScale]. */
fun panelTargetWidth(folded: Boolean, fontScale: Float): Dp = if (folded) PANEL_FOLDED_WIDTH else panelOpenWidth(fontScale)

/**
 * Adaptive column count with uniform 4 dp spacing and no gutter at the crease.
 * Matches the redesign table: 3 open / 4 folded in portrait, 3 open / 5 folded in landscape, 3 on phones.
 */
fun adaptiveColumns(
    paneWidth: Dp,
    minTile: Dp = 136.dp,
    spacing: Dp = Spacing.tile,
    horizontalMargin: Dp = Spacing.margin,
    minColumns: Int = 3,
): Int {
    val available = (paneWidth - horizontalMargin * 2).coerceAtLeast(0.dp)
    return ((available + spacing) / (minTile + spacing)).toInt().coerceAtLeast(minColumns)
}

/**
 * Target width of the detail pane inside [FoldSplit], updated immediately when the panel folds or unfolds so grids
 * change their column count once at the start of the movement rather than mid-animation.
 */
val LocalDetailTargetWidth = compositionLocalOf { Dp.Unspecified }

/** Open width of the enclosing [FoldSplit] panel, used to keep row heights identical when folded. */
internal val LocalPanelOpenWidth = compositionLocalOf { PANEL_OPEN_WIDTH }

/** Animated opacity of the panel's open-state text, read inside draw-phase [graphicsLayer] to avoid recomposing on every animation frame. */
internal val LocalPanelOpenAlpha = compositionLocalOf<() -> Float> { { 1f } }

/** Adaptive column count with no gutter at the crease, using [LocalDetailTargetWidth] inside [FoldSplit]. */
@Composable
fun adaptiveGridColumnCount(minTile: Dp = 136.dp, minColumns: Int = 3): Int {
    val target = LocalDetailTargetWidth.current
    val width = if (target != Dp.Unspecified) {
        target
    } else {
        with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    }
    return adaptiveColumns(width, minTile = minTile, minColumns = minColumns)
}

/** Adaptive [GridCells] with no gutter at the crease, using [LocalDetailTargetWidth] inside [FoldSplit]. */
@Composable
fun adaptiveGridCells(minTile: Dp = 136.dp, minColumns: Int = 3): GridCells = GridCells.Fixed(adaptiveGridColumnCount(minTile = minTile, minColumns = minColumns))

/** Remembers whether the side panel of the open Fold is folded to its 72 dp strip: one value for all pages. */
class PanelSetting(private val preferences: SharedPreferences) {
    var folded: Boolean
        get() = preferences.getBoolean(KEY, false)
        set(value) = preferences.edit { putBoolean(KEY, value) }

    private companion object {
        const val KEY = "panel_folded"
    }
}

/** True when the user has disabled animations in system accessibility settings. */
fun isReducedMotion(context: Context): Boolean = try {
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
} catch (_: SecurityException) {
    false
}

@Composable
fun isReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) { isReducedMotion(context) }
}

/** One top-level destination in the left half of the open Fold's bottom bar. */
data class FoldDestination(
    val label: String,
    val icon: ImageVector,
    val selected: Boolean,
    val onClick: () -> Unit,
)

/** Holds the actions the active page places in the right half of [FoldBottomBar]. */
internal class FoldBarActions {
    var actions by mutableStateOf<List<PageAction>>(emptyList())
        internal set
}

internal val LocalFoldBarActions = compositionLocalOf<FoldBarActions?> { null }

/** Registers [actions] in the open Fold's shared bottom bar while this composable is active. */
@Composable
fun FoldPageActions(actions: List<PageAction>) {
    val host = LocalFoldBarActions.current ?: return
    SideEffect { host.actions = actions }
    DisposableEffect(host) { onDispose { host.actions = emptyList() } }
}

/**
 * Outer frame for the open Fold: the page content above, and one [FoldBottomBar] drawn once below it so the
 * destinations stay still as the user moves between pages.
 */
@Composable
fun FoldScaffold(
    destinations: List<FoldDestination>,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val barActions = remember { FoldBarActions() }
    val showBar = destinations.isNotEmpty() || barActions.actions.isNotEmpty()
    CompositionLocalProvider(LocalFoldBarActions provides barActions) {
        Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .then(if (showBar) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier),
                ) { content() }
                if (showBar) FoldBottomBar(destinations, barActions.actions)
            }
        }
    }
}

/**
 * One bottom bar for the open Fold: destinations on the left (75 dp each, 80 dp with large text) and the page's
 * [actions] on the right via [FoldActions]. Draws its card background behind the navigation bar and adds the real
 * [WindowInsets.navigationBars] inset. TalkBack visits the page's actions before the destinations.
 */
@Composable
fun FoldBottomBar(
    destinations: List<FoldDestination>,
    actions: List<PageAction>,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val large = density.fontScale >= LARGE_TEXT
    val itemWidth = if (large) 80.dp else 75.dp
    // Cap destination label growth at 1.5x so adjacent labels never touch above 1.5 font scale.
    val labelSize = with(density) { (12f * minOf(density.fontScale, DESTINATION_MAX_FONT_SCALE)).dp.toSp() }
    val labelLineHeight = with(density) { (16f * minOf(density.fontScale, DESTINATION_MAX_FONT_SCALE)).dp.toSp() }
    val barTitle = stringResource(R.string.fold_pane_bar)
    Surface(
        modifier
            .fillMaxWidth()
            .testTag("foldBottomBar")
            .semantics {
                paneTitle = barTitle
                isTraversalGroup = true
            },
        color = LocalPalette.current.card,
    ) {
        Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars)) {
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Row(
                    Modifier
                        .selectableGroup()
                        .semantics {
                            isTraversalGroup = true
                            traversalIndex = 1f
                            collectionInfo = CollectionInfo(rowCount = 1, columnCount = destinations.size)
                        },
                ) {
                    destinations.forEachIndexed { index, destination ->
                        val iconTint = if (destination.selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                        val textColor = if (destination.selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                        Column(
                            Modifier
                                .width(itemWidth)
                                .heightIn(min = 60.dp)
                                .testTag("foldDestination")
                                .selectable(destination.selected, role = Role.Tab, onClick = destination.onClick)
                                .semantics {
                                    collectionItemInfo = CollectionItemInfo(0, 1, index, 1)
                                }
                                .padding(top = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                Modifier
                                    .size(width = 60.dp, height = 32.dp)
                                    .clip(CircleShape)
                                    .background(if (destination.selected) MaterialTheme.colorScheme.primary else Color.Transparent),
                                Alignment.Center,
                            ) {
                                Icon(destination.icon, contentDescription = null, tint = iconTint)
                            }
                            Text(
                                destination.label,
                                Modifier.padding(top = 4.dp),
                                color = textColor,
                                fontSize = labelSize,
                                lineHeight = labelLineHeight,
                                fontWeight = if (destination.selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
                FoldActions(
                    actions,
                    Modifier.weight(1f).semantics {
                        isTraversalGroup = true
                        traversalIndex = 0f
                    },
                )
            }
        }
    }
}

/**
 * Two-pane open Fold layout: a foldable side panel on the left (300 dp open, 320 dp with large text, 72 dp folded)
 * and the live detail page on the right. The toggle icon, row thumbnails and foot button stay at the same horizontal
 * coordinate (x = 12..60 dp) in both states. Uses a 150 ms crossfade when [reducedMotion] is on.
 */
@Composable
fun FoldSplit(
    folded: Boolean,
    onToggleFold: () -> Unit,
    panelHeader: @Composable (openAlpha: Float) -> Unit,
    panelRows: @Composable (folded: Boolean, openAlpha: Float) -> Unit,
    modifier: Modifier = Modifier,
    panelSubheader: (@Composable (folded: Boolean, openAlpha: Float) -> Unit)? = null,
    panelFoot: (@Composable (folded: Boolean, openAlpha: Float) -> Unit)? = null,
    canFold: Boolean = true,
    navigationIcon: (@Composable () -> Unit)? = null,
    reducedMotion: Boolean = isReducedMotion(),
    detail: @Composable () -> Unit,
) {
    val openWidth = panelOpenWidth(LocalDensity.current.fontScale)
    val effectiveFolded = canFold && folded
    val listPaneTitle = stringResource(R.string.fold_pane_list)
    val detailPaneTitle = stringResource(R.string.fold_pane_detail)
    BoxWithConstraints(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
        val targetPanelWidth = if (effectiveFolded) PANEL_FOLDED_WIDTH else openWidth
        val targetDetailWidth = (maxWidth - targetPanelWidth).coerceAtLeast(0.dp)
        Row(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalPanelOpenWidth provides openWidth) {
                if (reducedMotion) {
                    Surface(
                        Modifier
                            .width(targetPanelWidth)
                            .fillMaxHeight()
                            .testTag("foldPanel")
                            .semantics { paneTitle = listPaneTitle },
                        color = LocalPalette.current.card,
                    ) {
                        Crossfade(
                            targetState = effectiveFolded,
                            animationSpec = tween(PANEL_REDUCED_MOTION_MS),
                            label = "foldPanelCrossfade",
                        ) { isFolded ->
                            PanelBody(
                                folded = isFolded,
                                openAlpha = if (isFolded) 0f else 1f,
                                openWidth = openWidth,
                                canFold = canFold,
                                onToggleFold = onToggleFold,
                                navigationIcon = navigationIcon,
                                panelHeader = panelHeader,
                                panelSubheader = panelSubheader,
                                panelRows = panelRows,
                                panelFoot = panelFoot,
                            )
                        }
                    }
                } else {
                    val transition = updateTransition(targetState = effectiveFolded, label = "foldPanel")
                    val panelWidthState = transition.animateDp(
                        transitionSpec = { tween(PANEL_MOVE_MS, easing = EmphasizedEasing) },
                        label = "panelWidth",
                    ) { if (it) PANEL_FOLDED_WIDTH else openWidth }
                    val openAlphaState = transition.animateFloat(
                        transitionSpec = {
                            if (targetState) {
                                tween(PANEL_TEXT_FADE_MS, delayMillis = 0)
                            } else {
                                tween(PANEL_TEXT_FADE_MS, delayMillis = PANEL_MOVE_MS - PANEL_TEXT_FADE_MS)
                            }
                        },
                        label = "openAlpha",
                    ) { if (it) 0f else 1f }
                    val settledFolded by remember(effectiveFolded) {
                        derivedStateOf { effectiveFolded && panelWidthState.value == PANEL_FOLDED_WIDTH }
                    }
                    val innerWidth = if (settledFolded) PANEL_FOLDED_WIDTH else openWidth
                    val alphaProvider = remember(openAlphaState) { { openAlphaState.value } }
                    CompositionLocalProvider(LocalPanelOpenAlpha provides alphaProvider) {
                        Surface(
                            Modifier
                                .layout { measurable, constraints ->
                                    val w = panelWidthState.value.roundToPx().coerceIn(constraints.minWidth, constraints.maxWidth)
                                    val placeable = measurable.measure(constraints.copy(minWidth = w, maxWidth = w))
                                    layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
                                }
                                .fillMaxHeight()
                                .clipToBounds()
                                .testTag("foldPanel")
                                .semantics { paneTitle = listPaneTitle },
                            color = LocalPalette.current.card,
                        ) {
                            // Align TopStart so requiredWidth never centers the inner column while the panel shrinks.
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopStart) {
                                Box(Modifier.requiredWidth(innerWidth).fillMaxHeight()) {
                                    PanelBody(
                                        folded = settledFolded,
                                        openAlpha = 1f,
                                        openWidth = openWidth,
                                        canFold = canFold,
                                        onToggleFold = onToggleFold,
                                        navigationIcon = navigationIcon,
                                        panelHeader = panelHeader,
                                        panelSubheader = panelSubheader,
                                        panelRows = panelRows,
                                        panelFoot = panelFoot,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            CompositionLocalProvider(LocalDetailTargetWidth provides targetDetailWidth) {
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .testTag("foldDetail")
                        .semantics { paneTitle = detailPaneTitle }
                        .atLeastWide(MIN_DETAIL_WIDTH),
                ) {
                    detail()
                }
            }
        }
    }
}

/**
 * While the Fold closes, one frame can still draw this layout at the phone's width. A grid squeezed into what is left
 * beside the panel loses its scroll, so the detail is never measured narrower than it can be on an open Fold.
 */
private fun Modifier.atLeastWide(min: Dp): Modifier = layout { measurable, constraints ->
    val width = maxOf(constraints.maxWidth, min.roundToPx())
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(0, 0) }
}

@Composable
private fun PanelBody(
    folded: Boolean,
    openAlpha: Float,
    openWidth: Dp,
    canFold: Boolean,
    onToggleFold: () -> Unit,
    navigationIcon: (@Composable () -> Unit)?,
    panelHeader: @Composable (openAlpha: Float) -> Unit,
    panelSubheader: (@Composable (folded: Boolean, openAlpha: Float) -> Unit)?,
    panelRows: @Composable (folded: Boolean, openAlpha: Float) -> Unit,
    panelFoot: (@Composable (folded: Boolean, openAlpha: Float) -> Unit)?,
) {
    Column(Modifier.fillMaxSize()) {
        // Measure the header at openWidth in both states so the toggle icon stays at the exact same (left, top).
        Layout(
            content = {
                Box(Modifier.size(48.dp), Alignment.Center) {
                    if (canFold) {
                        val actionLabel = stringResource(if (folded) R.string.fold_panel_expand else R.string.fold_panel_collapse)
                        val stateLabel = stringResource(if (folded) R.string.fold_panel_collapsed else R.string.fold_panel_expanded)
                        IconButton(
                            onClick = onToggleFold,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("foldToggle")
                                .semantics {
                                    stateDescription = stateLabel
                                    liveRegion = LiveRegionMode.Polite
                                },
                        ) {
                            Icon(PanelIcon, contentDescription = actionLabel)
                        }
                    } else if (navigationIcon != null) {
                        navigationIcon()
                    }
                }
                val panelAlpha = LocalPanelOpenAlpha.current
                Box(
                    Modifier
                        .graphicsLayer { alpha = if (folded) 0f else openAlpha * panelAlpha() }
                        .then(if (folded) Modifier.clearAndSetSemantics {} else Modifier),
                ) {
                    panelHeader(openAlpha)
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { measurables, constraints ->
            val padStart = 12.dp.roundToPx()
            val padTop = 8.dp.roundToPx()
            val padEnd = 12.dp.roundToPx()
            val padBottom = 4.dp.roundToPx()
            val gap = 12.dp.roundToPx()
            val minHeight = 68.dp.roundToPx()
            val icon = measurables[0].measure(Constraints.fixed(48.dp.roundToPx(), 48.dp.roundToPx()))
            val headerMaxWidth = (openWidth.roundToPx() - padStart - icon.width - gap - padEnd).coerceAtLeast(0)
            val header = measurables[1].measure(Constraints(maxWidth = headerMaxWidth))
            val contentHeight = maxOf(icon.height, header.height)
            val totalHeight = maxOf(minHeight, contentHeight + padTop + padBottom)
            val innerHeight = totalHeight - padTop - padBottom
            layout(constraints.maxWidth, totalHeight) {
                icon.placeRelative(padStart, padTop + (innerHeight - icon.height) / 2)
                if (!folded) {
                    header.placeRelative(padStart + icon.width + gap, padTop + (innerHeight - header.height) / 2)
                }
            }
        }
        if (panelSubheader != null) {
            val panelAlpha = LocalPanelOpenAlpha.current
            // Measure both open and folded subheaders so the list below starts at the exact same y in both states.
            Layout(
                content = {
                    Box(
                        Modifier
                            .graphicsLayer { alpha = if (folded) 0f else openAlpha * panelAlpha() }
                            .then(if (folded) Modifier.clearAndSetSemantics {} else Modifier),
                    ) {
                        panelSubheader(false, openAlpha)
                    }
                    Box(if (!folded) Modifier.clearAndSetSemantics {} else Modifier) {
                        panelSubheader(true, 0f)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { measurables, constraints ->
                val openPlaceable = measurables[0].measure(Constraints.fixedWidth(openWidth.roundToPx()))
                val foldedPlaceable = measurables[1].measure(Constraints.fixedWidth(PANEL_FOLDED_WIDTH.roundToPx()))
                val totalHeight = maxOf(openPlaceable.height, foldedPlaceable.height)
                layout(constraints.maxWidth, totalHeight) {
                    if (folded) {
                        foldedPlaceable.placeRelative(0, totalHeight - foldedPlaceable.height)
                    } else {
                        openPlaceable.placeRelative(0, totalHeight - openPlaceable.height)
                    }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            panelRows(folded, openAlpha)
        }
        if (panelFoot != null) {
            Column(Modifier.fillMaxWidth().testTag("foldPanelFoot")) {
                HorizontalDivider()
                panelFoot(folded, openAlpha)
            }
        }
    }
}

/**
 * One row of the open Fold's side panel. Its 48 dp [leading] thumbnail or icon sits at x = 12..60 dp in both open
 * and folded states, matching the toggle icon above and the foot button below.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FoldPanelRow(
    selected: Boolean,
    folded: Boolean,
    openAlpha: Float,
    leading: @Composable () -> Unit,
    title: String,
    spokenDescription: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleMaxLines: Int = 1,
    index: Int = -1,
    badge: (@Composable () -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val palette = LocalPalette.current
    val indicatorColor = palette.pri
    val openWidth = LocalPanelOpenWidth.current
    Box(
        modifier
            .fillMaxWidth()
            .drawBehind {
                if (selected) {
                    val width = 4.dp.toPx()
                    val inset = 10.dp.toPx()
                    val radius = 4.dp.toPx()
                    drawRoundRect(
                        color = indicatorColor,
                        topLeft = Offset(0f, inset),
                        size = Size(width, (size.height - inset * 2).coerceAtLeast(0f)),
                        cornerRadius = CornerRadius(radius, radius),
                    )
                }
            }
            .padding(horizontal = 6.dp),
    ) {
        val rowModifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) palette.raised else Color.Transparent)
            .then(if (onClick != null) Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick, role = Role.Tab) else Modifier)
            .semantics(mergeDescendants = true) {
                contentDescription = spokenDescription
                if (onClick != null) this.selected = selected else disabled()
                if (index >= 0) collectionItemInfo = CollectionItemInfo(rowIndex = index, rowSpan = 1, columnIndex = 0, columnSpan = 1)
            }
        val silent = Modifier.clearAndSetSemantics {}
        val panelAlpha = LocalPanelOpenAlpha.current
        // Measure the text column at openWidth in both states so row pitch and thumbnail positions never jump on fold.
        Layout(
            content = {
                Box(Modifier.size(48.dp).testTag("foldRowLeading"), Alignment.Center) {
                    CompositionLocalProvider(LocalContentColor provides if (selected) palette.text else palette.muted) {
                        leading()
                    }
                    if (folded && badge != null) {
                        Box(Modifier.align(Alignment.TopEnd)) { badge() }
                    }
                }
                Column(silent.graphicsLayer { alpha = if (folded) 0f else openAlpha * panelAlpha() }) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = if (onClick != null) palette.text else palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle != null) {
                        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = palette.muted, maxLines = subtitleMaxLines, overflow = TextOverflow.Ellipsis)
                    }
                }
                Box(Modifier.graphicsLayer { alpha = if (folded) 0f else openAlpha * panelAlpha() }) {
                    if (badge != null) badge()
                }
            },
            modifier = rowModifier,
        ) { measurables, constraints ->
            val pad = 6.dp.roundToPx()
            val gap = 12.dp.roundToPx()
            val badgeGap = 8.dp.roundToPx()
            val minHeight = 60.dp.roundToPx()
            val leadingPlaceable = measurables[0].measure(Constraints.fixed(48.dp.roundToPx(), 48.dp.roundToPx()))
            val badgePlaceable = measurables[2].measure(Constraints())
            val badgeReserve = if (badgePlaceable.width > 0) badgePlaceable.width + badgeGap else 0
            val openInnerWidth = openWidth.roundToPx() - pad * 4 // 6 dp outer + 6 dp inner on both sides
            val textMaxWidth = (openInnerWidth - leadingPlaceable.width - gap - badgeReserve).coerceAtLeast(0)
            val textPlaceable = measurables[1].measure(Constraints(maxWidth = textMaxWidth))
            val totalHeight = maxOf(minHeight, maxOf(leadingPlaceable.height, textPlaceable.height, badgePlaceable.height) + pad * 2)
            layout(constraints.maxWidth, totalHeight) {
                leadingPlaceable.placeRelative(pad, (totalHeight - leadingPlaceable.height) / 2)
                if (!folded) {
                    textPlaceable.placeRelative(pad + leadingPlaceable.width + gap, (totalHeight - textPlaceable.height) / 2)
                    if (badgePlaceable.width > 0) {
                        badgePlaceable.placeRelative(constraints.maxWidth - pad - badgePlaceable.width, (totalHeight - badgePlaceable.height) / 2)
                    }
                }
            }
        }
    }
}

/**
 * Foot of the side panel that stays fixed below the scrolling rows. Its 48 dp [button] sits at x = 12..60 dp in both
 * open and folded states so it never moves when the panel folds.
 */
@Composable
fun FoldPanelFoot(
    folded: Boolean,
    openAlpha: Float,
    button: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    content: (@Composable () -> Unit)? = null,
    progress: (@Composable () -> Unit)? = null,
) {
    val panelAlpha = LocalPanelOpenAlpha.current
    Column(modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        if (!folded && progress != null) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).graphicsLayer { alpha = openAlpha * panelAlpha() }) {
                progress()
            }
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(48.dp).testTag("foldFootButton"), Alignment.Center) { button() }
            if (!folded && content != null) {
                Box(Modifier.weight(1f).padding(start = 12.dp).graphicsLayer { alpha = openAlpha * panelAlpha() }) { content() }
            }
        }
    }
}

/** Panel fold/unfold icon from the redesign specification (docs/redesign/gen.py). */
val PanelIcon: ImageVector = ImageVector.Builder("Panel", 24.dp, 24.dp, 24f, 24f).apply {
    path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
        moveTo(5f, 4f)
        horizontalLineTo(19f)
        curveTo(20.1f, 4f, 21f, 4.9f, 21f, 6f)
        verticalLineTo(18f)
        curveTo(21f, 19.1f, 20.1f, 20f, 19f, 20f)
        horizontalLineTo(5f)
        curveTo(3.9f, 20f, 3f, 19.1f, 3f, 18f)
        verticalLineTo(6f)
        curveTo(3f, 4.9f, 3.9f, 4f, 5f, 4f)
        close()
        moveTo(10f, 6f)
        verticalLineTo(18f)
        horizontalLineTo(19f)
        verticalLineTo(6f)
        close()
    }
}.build()
