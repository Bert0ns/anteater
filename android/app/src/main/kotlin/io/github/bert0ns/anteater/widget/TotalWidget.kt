package io.github.bert0ns.anteater.widget

import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import io.github.bert0ns.anteater.MainActivity
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.ui.CleanTab
import io.github.bert0ns.anteater.ui.DarkPalette

/** Widget A: total space the user can free across all four media types (docs/design.md §8). */
internal class TotalWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) = provideWidget(context) { reading ->
        TotalWidgetContent(reading.state(ALL_TYPES))
    }

    companion object {
        val ALL_TYPES: Set<MediaType> = MediaType.entries.toSet()

        /** Width threshold at which the widget switches from compact (2x2/3x2) to wide (4x2/5x2). */
        internal val WIDE_THRESHOLD = 260.dp

        /** Start pill colors on the fixed dark tile, resolved from resources so Android 12+ follows wallpaper changes. */
        internal fun startButtonColors(context: Context): Pair<ColorProvider, ColorProvider> = ColorProvider(Color(context.getColor(R.color.widget_total_button_bg))) to
            ColorProvider(Color(context.getColor(R.color.widget_total_button_fg)))

        /** Sum of freeable bytes across all four tabs. */
        internal fun totalBytes(figures: Map<MediaType, WidgetMediaFigures>): Long = figures.values.sumOf { it.freeableBytes }

        /** Tab with the most bytes to free, breaking ties on having categories first, then by [CleanTab.entries] order. */
        internal fun heaviestTab(figures: Map<MediaType, WidgetMediaFigures>): CleanTab = CleanTab.entries.maxWith(
            compareBy<CleanTab> { figures[it.mediaType]?.freeableBytes ?: 0L }
                .thenBy { if (figures[it.mediaType]?.categories?.isNotEmpty() == true) 1 else 0 },
        )

        /** Destination intent when the widget is tapped in [state]. */
        internal fun linkFor(context: Context, state: WidgetState): Intent = when (state) {
            is WidgetState.Normal -> MainActivity.linking(context, heaviestTab(state.figures))
            is WidgetState.NeverScanned -> MainActivity.linking(context, firstTab(state.types))
            is WidgetState.ScanNotFinished -> MainActivity.linking(context, firstTab(state.types))
            WidgetState.NoAccess, WidgetState.Computing, WidgetState.NothingLeft -> MainActivity.linking(context, CleanTab.PHOTOS)
        }

        private fun firstTab(types: Set<MediaType>) = CleanTab.entries.first { it.mediaType in types }

        /** Single TalkBack sentence describing the widget in [state]. */
        internal fun talkBackText(context: Context, state: WidgetState): String = when (state) {
            is WidgetState.Normal -> context.getString(
                R.string.widget_total_talkback_normal,
                Formatter.formatShortFileSize(context, totalBytes(state.figures)),
            )
            WidgetState.Computing -> context.getString(R.string.app_name)
            else -> stateLabel(context, state)
        }
    }
}

internal class TotalWidgetReceiver : AnteaterWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TotalWidget()
}

@Composable
internal fun TotalWidgetContent(state: WidgetState, size: DpSize = LocalSize.current) {
    val context = LocalContext.current
    val isWide = size.width >= TotalWidget.WIDE_THRESHOLD
    val hasDot = state is WidgetState.Normal
    val intent = TotalWidget.linkFor(context, state)
    val description = TotalWidget.talkBackText(context, state)

    val rootModifier = GlanceModifier
        .fillMaxSize()
        .background(ImageProvider(R.drawable.widget_total_background))
        .clickable(actionStartActivity(intent))
        .semantics { contentDescription = description }

    if (isWide) {
        WideTotalLayout(state, hasDot, size, rootModifier)
    } else {
        CompactTotalLayout(state, hasDot, size, rootModifier)
    }
}

private const val WIDE_ANTEATER_RATIO = 164f / 160f
private const val COMPACT_ANTEATER_RATIO = 100f / 128f

@Composable
private fun WideTotalLayout(state: WidgetState, hasDot: Boolean, size: DpSize, modifier: GlanceModifier) {
    val context = LocalContext.current
    val fontScale = context.resources.configuration.fontScale.coerceAtLeast(1f)
    val (_, buttonFg) = TotalWidget.startButtonColors(context)
    val textMin = (132.dp * (1f + (fontScale - 1f) * 0.45f)).coerceAtMost(size.width * 0.65f)
    val maxImageWidth = (size.width - textMin).coerceAtLeast(48.dp)
    val imageHeight = minOf(size.height, maxImageWidth / WIDE_ANTEATER_RATIO)
    val imageWidth = imageHeight * WIDE_ANTEATER_RATIO

    val textAreaWidth = (size.width - imageWidth - 20.dp).value.coerceAtLeast(80f)
    val isShort = size.height < (125.dp + 12.dp * (fontScale - 1f))
    val verticalPad = if (isShort) 8.dp else 14.dp
    val figureSp = minOf(26f, textAreaWidth / (4.8f * fontScale), if (isShort) 22f / fontScale * 1.25f else 26f).coerceAtLeast(12f).sp
    val buttonSp = minOf(14f, textAreaWidth / (5.5f * fontScale), if (isShort) 18f / fontScale else 14f).coerceAtLeast(10f).sp
    val stateSp = minOf(18f, textAreaWidth / (6.5f * fontScale)).coerceAtLeast(11f).sp

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.Bottom,
    ) {
        Image(
            provider = ImageProvider(if (hasDot) R.drawable.ic_widget_total_anteater_wide_dot else R.drawable.ic_widget_total_anteater_wide),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = GlanceModifier.width(imageWidth).height(imageHeight),
        )
        Column(
            modifier = GlanceModifier
                .defaultWeight()
                .fillMaxHeight()
                .padding(start = 4.dp, end = 14.dp, top = verticalPad, bottom = verticalPad),
            horizontalAlignment = Alignment.End,
            verticalAlignment = if (state is WidgetState.Normal) Alignment.Top else Alignment.CenterVertically,
        ) {
            when (state) {
                is WidgetState.Normal -> {
                    if (!isShort) {
                        Text(
                            text = context.getString(R.string.widget_total_you_can_free),
                            style = TextStyle(
                                color = ColorProvider(DarkPalette.muted),
                                fontSize = minOf(12f, textAreaWidth / (8.5f * fontScale)).coerceAtLeast(9f).sp,
                                textAlign = TextAlign.End,
                            ),
                            maxLines = 1,
                        )
                    }
                    Text(
                        text = Formatter.formatShortFileSize(context, TotalWidget.totalBytes(state.figures)),
                        style = TextStyle(
                            color = ColorProvider(DarkPalette.text),
                            fontSize = figureSp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.End,
                        ),
                        maxLines = 1,
                    )
                    Spacer(modifier = GlanceModifier.defaultWeight())
                    Box(
                        modifier = GlanceModifier
                            .background(ImageProvider(R.drawable.widget_total_button))
                            .padding(horizontal = if (isShort) 12.dp else 16.dp, vertical = if (isShort) 5.dp else 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "${context.getString(R.string.clean_start)} ›",
                            style = TextStyle(
                                color = buttonFg,
                                fontSize = buttonSp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                        )
                    }
                }
                WidgetState.Computing -> Unit
                else -> {
                    Text(
                        text = stateLabel(context, state),
                        style = TextStyle(
                            color = ColorProvider(DarkPalette.text),
                            fontSize = stateSp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.End,
                        ),
                        maxLines = 2,
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactTotalLayout(state: WidgetState, hasDot: Boolean, size: DpSize, modifier: GlanceModifier) {
    val context = LocalContext.current
    val fontScale = context.resources.configuration.fontScale.coerceAtLeast(1f)
    val isSmall = size.width < 130.dp
    val sidePad = if (isSmall) 8.dp else 12.dp
    val bottomPad = if (isSmall) 8.dp else 12.dp
    val textWidth = (size.width - sidePad * 2).value.coerceAtLeast(60f)

    val figureSp = minOf(20f, textWidth / (4.9f * fontScale)).coerceAtLeast(10f).sp
    val labelSp = minOf(16f, textWidth / (7.5f * fontScale)).coerceAtLeast(9f).sp

    val reservedBottom = when (state) {
        is WidgetState.Normal -> ((figureSp.value * fontScale) * 1.4f).dp + bottomPad + 4.dp
        WidgetState.Computing -> 16.dp
        else -> ((labelSp.value * fontScale) * 2.8f).dp + bottomPad + 4.dp
    }
    val maxHeight = (size.height - reservedBottom).coerceAtLeast(44.dp)
    val maxWidth = (size.width * 0.72f).coerceAtLeast(44.dp)
    val imageHeight = minOf(maxHeight, maxWidth / COMPACT_ANTEATER_RATIO)
    val imageWidth = imageHeight * COMPACT_ANTEATER_RATIO

    Box(modifier = modifier) {
        Image(
            provider = ImageProvider(if (hasDot) R.drawable.ic_widget_total_anteater_compact_dot else R.drawable.ic_widget_total_anteater_compact),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = GlanceModifier.width(imageWidth).height(imageHeight),
        )
        if (state !is WidgetState.Computing) {
            Box(
                modifier = GlanceModifier.fillMaxSize().padding(start = sidePad, end = sidePad, bottom = bottomPad),
                contentAlignment = Alignment.BottomEnd,
            ) {
                val isNormal = state is WidgetState.Normal
                val text = if (isNormal) {
                    Formatter.formatShortFileSize(context, TotalWidget.totalBytes(state.figures))
                } else {
                    stateLabel(context, state)
                }
                Text(
                    text = text,
                    style = TextStyle(
                        color = ColorProvider(DarkPalette.text),
                        fontSize = if (isNormal) figureSp else labelSp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.End,
                    ),
                    maxLines = if (isNormal) 1 else 3,
                )
            }
        }
    }
}

private fun stateLabel(context: Context, state: WidgetState): String = when (state) {
    WidgetState.NoAccess -> context.getString(R.string.widget_state_access_needed)
    is WidgetState.NeverScanned -> context.getString(
        if (state.types == setOf(MediaType.VIDEO)) R.string.widget_state_videos_to_scan else R.string.widget_state_to_scan,
    )
    is WidgetState.ScanNotFinished -> context.getString(R.string.widget_state_scan_not_finished)
    WidgetState.NothingLeft -> context.getString(R.string.widget_state_all_done)
    is WidgetState.Normal, WidgetState.Computing -> ""
}
