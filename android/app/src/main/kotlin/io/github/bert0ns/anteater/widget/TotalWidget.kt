package io.github.bert0ns.anteater.widget

import android.content.Context
import android.content.Intent
import android.os.Build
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
import androidx.glance.appwidget.cornerRadius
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

        /** Start pill colors on the fixed dark tile: always light accent with dark ink so contrast stays >= 4.5:1 in both themes. */
        internal fun startButtonColors(context: Context): Pair<ColorProvider, ColorProvider> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ColorProvider(Color(context.getColor(android.R.color.system_accent1_200))) to
                ColorProvider(Color(context.getColor(android.R.color.system_accent1_800)))
        } else {
            ColorProvider(DarkPalette.pri) to ColorProvider(DarkPalette.onpri)
        }

        /** Sum of freeable bytes across all four tabs. */
        internal fun totalBytes(figures: Map<MediaType, WidgetMediaFigures>): Long = figures.values.sumOf { it.freeableBytes }

        /** Tab with the most bytes to free, breaking ties by [CleanTab.entries] order. */
        internal fun heaviestTab(figures: Map<MediaType, WidgetMediaFigures>): CleanTab = CleanTab.entries.maxBy { figures[it.mediaType]?.freeableBytes ?: 0L }

        /** Destination intent when the widget is tapped in [state]. */
        internal fun linkFor(context: Context, state: WidgetState): Intent = when (state) {
            is WidgetState.Normal -> MainActivity.linking(context, heaviestTab(state.figures))
            is WidgetState.NeverScanned -> MainActivity.linking(
                context,
                if (state.types == setOf(MediaType.VIDEO)) CleanTab.VIDEOS else CleanTab.PHOTOS,
            )
            WidgetState.NoAccess, WidgetState.Computing, WidgetState.ScanNotFinished, WidgetState.NothingLeft -> MainActivity.linking(context, CleanTab.PHOTOS)
        }

        /** Single TalkBack sentence describing the widget in [state]. */
        internal fun talkBackText(context: Context, state: WidgetState): String = when (state) {
            is WidgetState.Normal -> context.getString(
                R.string.widget_total_talkback_normal,
                Formatter.formatShortFileSize(context, totalBytes(state.figures)),
            )
            WidgetState.NoAccess -> context.getString(R.string.widget_state_access_needed)
            is WidgetState.NeverScanned -> context.getString(
                if (state.types == setOf(MediaType.VIDEO)) R.string.widget_state_videos_to_scan else R.string.widget_state_to_scan,
            )
            WidgetState.ScanNotFinished -> context.getString(R.string.widget_state_scan_not_finished)
            WidgetState.NothingLeft -> context.getString(R.string.widget_state_all_done)
            WidgetState.Computing -> context.getString(R.string.app_name)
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
        .background(ColorProvider(DarkPalette.bg))
        .cornerRadius(24.dp)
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
    val (buttonBg, buttonFg) = TotalWidget.startButtonColors(context)
    val imageHeight = size.height
    val imageWidth = imageHeight * WIDE_ANTEATER_RATIO

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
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
                .padding(start = 8.dp, end = 16.dp, top = 14.dp, bottom = 14.dp),
            horizontalAlignment = Alignment.End,
            verticalAlignment = if (state is WidgetState.Normal) Alignment.Top else Alignment.CenterVertically,
        ) {
            when (state) {
                is WidgetState.Normal -> {
                    Text(
                        text = context.getString(R.string.widget_total_you_can_free),
                        style = TextStyle(
                            color = ColorProvider(DarkPalette.muted),
                            fontSize = 12.sp,
                            textAlign = TextAlign.End,
                        ),
                        maxLines = 1,
                    )
                    Text(
                        text = Formatter.formatShortFileSize(context, TotalWidget.totalBytes(state.figures)),
                        style = TextStyle(
                            color = ColorProvider(DarkPalette.text),
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.End,
                        ),
                        maxLines = 1,
                    )
                    Spacer(modifier = GlanceModifier.defaultWeight())
                    Box(
                        modifier = GlanceModifier
                            .background(buttonBg)
                            .cornerRadius(20.dp)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "${context.getString(R.string.clean_start)} ›",
                            style = TextStyle(
                                color = buttonFg,
                                fontSize = 14.sp,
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
                            fontSize = 18.sp,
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
    val reservedBottom = when (state) {
        is WidgetState.Normal -> (28.dp * fontScale) + 14.dp
        WidgetState.Computing -> 16.dp
        else -> (42.dp * fontScale) + 14.dp
    }
    val imageHeight = (size.height - reservedBottom).coerceAtLeast(48.dp)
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
                modifier = GlanceModifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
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
                        fontSize = if (isNormal) 20.sp else 16.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.End,
                    ),
                    maxLines = if (isNormal) 1 else 2,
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
    WidgetState.ScanNotFinished -> context.getString(R.string.widget_state_scan_not_finished)
    WidgetState.NothingLeft -> context.getString(R.string.widget_state_all_done)
    is WidgetState.Normal, WidgetState.Computing -> ""
}
