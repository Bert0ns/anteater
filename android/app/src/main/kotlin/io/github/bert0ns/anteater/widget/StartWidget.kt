package io.github.bert0ns.anteater.widget

import android.content.Context
import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import androidx.datastore.preferences.core.Preferences
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.PreviewSizeMode
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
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
import io.github.bert0ns.anteater.ui.categoryTitle
import io.github.bert0ns.anteater.ui.countPlural
import io.github.bert0ns.anteater.ui.title

/** The total of one type and its first categories, in the order of Clean (docs/design.md §8). */
internal class StartWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override val previewSizeMode: PreviewSizeMode = SizeMode.Responsive(setOf(DpSize(336.dp, 244.dp)))

    override suspend fun provideGlance(context: Context, id: GlanceId) = provideWidget(context) { reading ->
        StartContent(reading.startFor(WidgetChoice.of(currentState<Preferences>()).type))
    }

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        provideContent { StartContent(previewStart()) }
    }
}

internal class StartWidgetReceiver : AnteaterWidgetReceiver() {
    override val glanceAppWidget = StartWidget()
}

/** What the widget shows. [type] is the one the user picked, or null, and [figures] has the rows of [tab] if there are any. */
internal data class StartOnShow(val state: WidgetState, val type: MediaType?, val tab: CleanTab, val figures: WidgetMediaFigures? = null)

internal fun WidgetReading.startFor(type: MediaType?): StartOnShow {
    val state = state(type?.let(::setOf) ?: MediaType.entries.toSet())
    val tab = when {
        type != null -> CleanTab.entries.first { it.mediaType == type }
        state is WidgetState.Normal -> TotalWidget.heaviestTab(state.figures)
        state is WidgetState.NeverScanned -> CleanTab.entries.first { it.mediaType in state.types }
        state is WidgetState.ScanNotFinished -> CleanTab.entries.first { it.mediaType in state.types }
        else -> CleanTab.PHOTOS
    }
    return StartOnShow(state, type, tab, (state as? WidgetState.Normal)?.figures?.get(tab.mediaType))
}

/** What the widget says in place of the list. */
private fun StartOnShow.message(context: Context): String = when (state) {
    WidgetState.Computing -> "…"
    // The type is written under it.
    is WidgetState.NeverScanned if type != null -> context.getString(R.string.widget_state_to_scan)
    else -> stateLabel(context, state)
}

/** All the tile says outside its rows, in one sentence. */
private fun StartOnShow.spoken(context: Context): String {
    figures?.let { return context.getString(R.string.widget_spoken_state, context.getString(tab.fromCaption), Formatter.formatShortFileSize(context, it.freeableBytes)) }
    val name = context.getString(R.string.widget_start_name)
    val message = if (state == WidgetState.Computing) context.getString(R.string.widget_state_computing) else message(context)
    return type?.let { context.getString(R.string.clean_row_spoken, name, context.getString(tab.title), message) }
        ?: context.getString(R.string.widget_spoken_state, name, message)
}

private val SIDE = 16.dp
private val GAP = 8.dp
private val HEADER_GAP = 4.dp
private val DIVIDER = 1.dp
private val TAP = 48.dp
private val DRAWING = 40.dp

/** The rows a 4x3 is for. */
private const val FIRST_ROWS = 3

/** Glance takes ten children at most. */
private const val MOST_ROWS = 10

@Composable
internal fun StartContent(shown: StartOnShow, root: GlanceModifier = GlanceModifier.appWidgetBackground()) {
    val context = LocalContext.current
    val modifier = root.fillMaxSize().pill(R.drawable.widget_background, WidgetColors.bg)
    val tab = GlanceModifier.clickable(actionStartActivity(MainActivity.linking(context, shown.tab)))
    val sentence = GlanceModifier.semantics { contentDescription = shown.spoken(context) }
    if (shown.figures == null) Message(shown, modifier.then(tab).then(sentence)) else Categories(shown, shown.figures, modifier, tab, sentence)
}

/** The anteater without its dot over the line of the state, and the type if the user picked one. */
@Composable
private fun Message(shown: StartOnShow, modifier: GlanceModifier) {
    val context = LocalContext.current
    val size = LocalSize.current
    val width = size.width - SIDE * 2
    val height = size.height - GAP * 2
    val message = shown.message(context)
    val line = fitText(context, message, 18, width, height * 0.6f, maxLines = 2)
    val type = shown.type?.let { context.getString(shown.tab.title) }
    val under = type?.let { fitText(context, it, 12, width, height * 0.25f, bold = false) }
    val drawing = min(min(height - line.height - (under?.height ?: 0.dp) - GAP, width), 96.dp)
    Column(modifier.padding(horizontal = SIDE, vertical = GAP), Alignment.CenterVertically, Alignment.CenterHorizontally) {
        if (drawing >= 28.dp) {
            Image(ImageProvider(anteater(dot = false)), null, GlanceModifier.size(drawing), colorFilter = ColorFilter.tint(WidgetColors.text))
            Spacer(GlanceModifier.height(GAP))
        }
        Text(message, style = TextStyle(WidgetColors.text, line.size, FontWeight.Bold, textAlign = TextAlign.Center), maxLines = 2)
        if (type != null && under != null) Text(type, style = TextStyle(WidgetColors.muted, under.size), maxLines = 1)
    }
}

/** What the header holds: the less it holds, the lower it is. */
private enum class Header(val caption: Boolean, val start: Boolean) {
    FULL(true, true),
    NO_CAPTION(false, true),
    TOTAL(false, false),
    NONE(false, false),
}

@Composable
private fun Categories(shown: StartOnShow, figures: WidgetMediaFigures, modifier: GlanceModifier, tab: GlanceModifier, sentence: GlanceModifier) {
    val context = LocalContext.current
    val size = LocalSize.current
    val width = size.width - SIDE * 2
    val top = if (size.height < 180.dp) 6.dp else 12.dp
    val bottom = if (size.height < 180.dp) 6.dp else 8.dp
    val height = size.height - top - bottom

    // The height of one line at the phone's font size.
    fun line(sp: Int) = fitText(context, "0", sp, width, height).height
    val nameLine = line(14)
    val countLine = line(12)
    val rowHeight = max(TAP, nameLine + countLine) + DIVIDER

    val total = Formatter.formatShortFileSize(context, figures.freeableBytes)
    val start = context.getString(R.string.clean_start)
    val startWidth = textWidth(context, start, 14) + 52.dp
    val besideStart = width - startWidth - GAP
    val roomForStart = besideStart >= max(80.dp, textWidth(context, total, 18))

    fun headerHeight(header: Header) = if (header == Header.NONE) {
        0.dp
    } else {
        val texts = line(26) + if (header.caption) line(12) else 0.dp
        max(texts, if (header.start && roomForStart) TAP else 0.dp) + HEADER_GAP
    }
    fun rowsUnder(header: Header) = ((height - headerHeight(header)) / rowHeight).toInt()
    // The caption gives way to one of the first three rows, then Start and the total to the only row.
    val wanted = figures.categories.size.coerceAtMost(FIRST_ROWS)
    val header = listOf(Header.FULL, Header.NO_CAPTION).maxBy { rowsUnder(it).coerceAtMost(wanted) }.takeIf { rowsUnder(it) > 0 }
        ?: Header.TOTAL.takeIf { rowsUnder(it) > 0 }
        ?: Header.NONE
    val below = height - headerHeight(header)
    val rows = figures.categories.take(rowsUnder(header).coerceIn(1, MOST_ROWS))
    val room = below / rows.size - DIVIDER
    // The two lines of a row share what is left over, or what there is when they do not fit at the phone's font size.
    val spare = room - nameLine - countLine
    val nameHeight = if (spare >= 0.dp) nameLine + spare / 2 else room * (nameLine / (nameLine + countLine))
    val layout = RowLayout.of(context, rows, width, room, nameHeight, room - nameHeight)

    val withStart = header.start && roomForStart
    val headerRoom = headerHeight(header) - HEADER_GAP

    // The tab's tap and sentence are on one view behind the list. It holds the texts of the header, which its sentence
    // stands for, and no view with a tap of its own, or TalkBack would read those texts again.
    Box(modifier) {
        Box(GlanceModifier.fillMaxSize().then(tab).then(sentence)) {
            if (header != Header.NONE) {
                val left = if (withStart) besideStart else width
                Column(GlanceModifier.padding(start = SIDE, top = top).height(top + headerRoom), verticalAlignment = Alignment.CenterVertically) {
                    if (header.caption) {
                        val caption = context.getString(shown.tab.fromCaption)
                        val fitted = fitText(context, caption, 12, left, line(12), bold = false)
                        Text(caption, style = TextStyle(WidgetColors.muted, fitted.size), maxLines = 1)
                    }
                    val fitted = fitText(context, total, 26, left, line(26))
                    Text(total, style = TextStyle(WidgetColors.text, fitted.size, FontWeight.Bold), maxLines = 1)
                }
            }
        }
        Column(GlanceModifier.fillMaxSize().padding(start = SIDE, end = SIDE, top = top, bottom = bottom)) {
            if (header != Header.NONE) {
                Row(GlanceModifier.fillMaxWidth().height(headerRoom), Alignment.End, Alignment.CenterVertically) {
                    if (withStart) {
                        val first = MainActivity.linking(context, shown.tab, rows.first().category)
                        Box(GlanceModifier.height(TAP).clickable(actionStartActivity(first)), Alignment.Center) { Start(startWidth) }
                    }
                }
                Spacer(GlanceModifier.height(HEADER_GAP))
            }
            Column(GlanceModifier.fillMaxWidth().defaultWeight()) {
                for (row in rows) CategoryRow(shown.tab, row, layout, GlanceModifier.fillMaxWidth().defaultWeight())
            }
        }
    }
}

/** How every row of a widget is laid out, so that they line up. */
private data class RowLayout(val drawing: Dp?, val stacked: Boolean, val text: Dp, val size: Dp, val nameHeight: Dp, val detailHeight: Dp) {
    companion object {
        fun of(context: Context, rows: List<WidgetCategoryFigures>, width: Dp, room: Dp, nameHeight: Dp, detailHeight: Dp): RowLayout {
            // One dp more than the widest size, so that rounding to pixels does not shrink it.
            val size = rows.maxOf { textWidth(context, Formatter.formatShortFileSize(context, it.bytes), 14) } + 1.dp
            val drawn = min(DRAWING, room - GAP)
            val besideDrawing = width - drawn * 1.5f - GAP - GAP - size
            // A narrow tile drops the drawing, and a narrower one puts the size under the name in place of the count.
            val drawing = drawn.takeIf { besideDrawing >= 88.dp }
            val alone = width - GAP - size
            val stacked = drawing == null && alone < 72.dp
            val text = when {
                drawing != null -> besideDrawing
                stacked -> width
                else -> alone
            }
            return RowLayout(drawing, stacked, text, if (stacked) width else size, nameHeight, detailHeight)
        }
    }
}

/** The drawing, the name over the count, and the size. TalkBack says the three of them in one sentence. */
@Composable
private fun CategoryRow(tab: CleanTab, figures: WidgetCategoryFigures, layout: RowLayout, modifier: GlanceModifier) {
    val context = LocalContext.current
    val name = context.getString(categoryTitle(figures.category, tab.mediaType))
    val count = context.resources.getQuantityString(countPlural(tab.mediaType), figures.count, figures.count)
    val size = Formatter.formatShortFileSize(context, figures.bytes)
    val spoken = context.getString(R.string.clean_row_spoken, name, count, size)

    @Composable
    fun Line(text: String, maxSp: Int, height: Dp, weight: FontWeight, color: ColorProvider, width: Dp) {
        val fitted = fitText(context, text, maxSp, width, height, bold = weight != FontWeight.Normal)
        Text(text, style = TextStyle(color, fitted.size, weight), maxLines = 1)
    }

    @Composable
    fun Size(height: Dp) = Line(size, 14, height, FontWeight.Bold, WidgetColors.text, layout.size)

    Column(modifier.clickable(actionStartActivity(MainActivity.linking(context, tab, figures.category))).semantics { contentDescription = spoken }) {
        Box(GlanceModifier.fillMaxWidth().height(DIVIDER).background(WidgetColors.line)) {}
        Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
            if (layout.drawing != null) {
                Image(ImageProvider(categoryDrawing(figures.category, tab.mediaType)), null, GlanceModifier.size(layout.drawing * 1.5f, layout.drawing))
                Spacer(GlanceModifier.width(GAP))
            }
            Column(GlanceModifier.defaultWeight()) {
                // Not made smaller to fit the width: a long name ends in an ellipsis.
                Line(name, 14, layout.nameHeight, FontWeight.Medium, WidgetColors.text, Dp.Infinity)
                if (layout.stacked) Size(layout.detailHeight) else Line(count, 12, layout.detailHeight, FontWeight.Normal, WidgetColors.muted, layout.text)
            }
            if (!layout.stacked) {
                Spacer(GlanceModifier.width(GAP))
                Size(layout.nameHeight)
            }
        }
    }
}
