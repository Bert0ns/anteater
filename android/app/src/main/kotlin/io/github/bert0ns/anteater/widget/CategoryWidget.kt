package io.github.bert0ns.anteater.widget

import android.content.Context
import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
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
import androidx.glance.layout.fillMaxHeight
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
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import io.github.bert0ns.anteater.MainActivity
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.ui.CleanTab
import io.github.bert0ns.anteater.ui.categoryTitle
import io.github.bert0ns.anteater.ui.countPlural
import io.github.bert0ns.anteater.ui.title

/** One category with its drawing: the one the user picked, or the heaviest (docs/design.md §8). */
internal class CategoryWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override val previewSizeMode: PreviewSizeMode = SizeMode.Responsive(setOf(DpSize(156.dp, 156.dp), DpSize(336.dp, 156.dp)))

    override suspend fun provideGlance(context: Context, id: GlanceId) = provideWidget(context) { reading ->
        CategoryContent(reading.categoryFor(WidgetChoice.of(currentState<Preferences>())))
    }

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        provideContent { CategoryContent(previewCategory()) }
    }
}

internal class CategoryWidgetReceiver : AnteaterWidgetReceiver() {
    override val glanceAppWidget = CategoryWidget()
}

/** What the widget shows: [choice] is the category on show, or the default when the heaviest has none. A tap opens [tab]. */
internal data class CategoryOnShow(val state: WidgetState, val choice: WidgetChoice, val tab: CleanTab, val figures: WidgetCategoryFigures? = null)

internal fun WidgetReading.categoryFor(choice: WidgetChoice): CategoryOnShow {
    val state = state(choice.type?.let(::setOf) ?: MediaType.entries.toSet(), choice.category)
    if (state is WidgetState.Normal) {
        // The first of the equal ones: the tabs in their order, and the categories in the order of Clean, as the record has them.
        val (tab, figures) = CleanTab.entries
            .flatMap { tab -> state.figures[tab.mediaType]?.categories.orEmpty().map { tab to it } }
            .filter { (_, figures) -> choice.category == null || figures.category == choice.category }
            .maxBy { (_, figures) -> figures.bytes }
        return CategoryOnShow(state, WidgetChoice(tab.mediaType, figures.category), tab, figures)
    }
    val types = when {
        choice.type != null -> setOf(choice.type)
        state is WidgetState.NeverScanned -> state.types
        state is WidgetState.ScanNotFinished -> state.types
        else -> MediaType.entries.toSet()
    }
    return CategoryOnShow(state, choice, CleanTab.entries.first { it.mediaType in types })
}

/** The size, or what the state says in its place. */
private fun CategoryOnShow.headline(context: Context): String = when (state) {
    is WidgetState.Normal -> Formatter.formatShortFileSize(context, checkNotNull(figures).bytes)
    WidgetState.Computing -> "…"
    // A widget on videos already says so.
    is WidgetState.NeverScanned if choice.type != null -> context.getString(R.string.widget_state_to_scan)
    else -> stateLabel(context, state)
}

private fun CategoryOnShow.name(context: Context): String = context.getString(choice.category?.let { categoryTitle(it, tab.mediaType) } ?: R.string.widget_category_heaviest)

/** The type, if it is not photos. */
private fun CategoryOnShow.type(context: Context): String? = choice.type?.takeIf { it != MediaType.IMAGE }?.let { context.getString(tab.title) }

private fun CategoryOnShow.count(context: Context): String? = figures?.let { context.resources.getQuantityString(countPlural(tab.mediaType), it.count, it.count) }

/** All the widget says, in one sentence. */
internal fun CategoryOnShow.spoken(context: Context): String {
    val name = name(context)
    // The count names the type too.
    count(context)?.let { return context.getString(R.string.clean_row_spoken, name, it, headline(context)) }
    val state = if (state == WidgetState.Computing) context.getString(R.string.widget_state_computing) else headline(context)
    return type(context)?.let { context.getString(R.string.clean_row_spoken, name, it, state) } ?: context.getString(R.string.widget_spoken_state, name, state)
}

private val PADDING = 14.dp
private val GAP = 8.dp
private val BUTTON_HEIGHT = 44.dp

/** From here up the texts and the drawing go side by side: a 3x2 on most launchers, and a 4x2 on all. */
private val WIDE = 240.dp

/** Below this a drawing says nothing. */
private val SMALLEST_DRAWING = 28.dp

@Composable
internal fun CategoryContent(shown: CategoryOnShow, root: GlanceModifier = GlanceModifier.appWidgetBackground()) {
    val context = LocalContext.current
    val size = LocalSize.current
    val room = Room(context, size.width - PADDING * 2, size.height - PADDING * 2)
    val modifier = root
        .fillMaxSize()
        .pill(R.drawable.widget_background, WidgetColors.bg)
        .clickable(actionStartActivity(MainActivity.linking(context, shown.tab, shown.choice.category)))
        .semantics { contentDescription = shown.spoken(context) }
        .padding(PADDING)
    if (size.width >= WIDE) Wide(shown, room, modifier) else Small(shown, room, modifier)
}

/** The drawing over the size and the name, and the type if it is not photos. */
@Composable
private fun Small(shown: CategoryOnShow, room: Room, modifier: GlanceModifier) {
    val context = LocalContext.current
    val lines = room.fitting(shown.headline(context, 24), name(shown.name(context)), shown.type(context)?.let { detail(it) })
    val drawing = room.height - lines.height - GAP
    Column(modifier) {
        if (drawing >= SMALLEST_DRAWING) Box(GlanceModifier.fillMaxWidth().height(drawing), Alignment.TopCenter) { Drawing(shown, room.width, drawing) }
        Spacer(GlanceModifier.defaultWeight())
        for ((line, fitted) in lines) line.Draw(fitted)
    }
}

/** The name, the size, the count and Start, with the drawing beside them. Start goes under the drawing if the texts leave it no room. */
@Composable
private fun Wide(shown: CategoryOnShow, room: Room, modifier: GlanceModifier) {
    val context = LocalContext.current
    val right = min(room.height * 1.5f, room.width * 0.44f)
    val left = Room(context, room.width - right - GAP, room.height)
    val lines = left.fitting(name(shown.name(context)), shown.headline(context, 30), (shown.count(context) ?: shown.type(context))?.let { detail(it) })
    val start = shown.state is WidgetState.Normal
    val startLeft = start && lines.height + GAP + BUTTON_HEIGHT <= room.height
    val drawing = if (start && !startLeft) room.height - GAP - BUTTON_HEIGHT else room.height
    Row(modifier) {
        Column(GlanceModifier.width(left.width).fillMaxHeight()) {
            for ((line, fitted) in lines) line.Draw(fitted)
            if (startLeft) {
                Spacer(GlanceModifier.defaultWeight())
                Start(left.width)
            }
        }
        Spacer(GlanceModifier.width(GAP))
        Column(GlanceModifier.width(right).fillMaxHeight(), horizontalAlignment = Alignment.End) {
            if (drawing >= SMALLEST_DRAWING) Box(GlanceModifier.fillMaxWidth().height(drawing), Alignment.Center) { Drawing(shown, right, drawing) }
            if (start && !startLeft) {
                Spacer(GlanceModifier.defaultWeight())
                Start(right)
            }
        }
    }
}

/** The category's drawing. With no category, or nothing left in it, the anteater without its dot, in the color of the text. */
@Composable
private fun Drawing(shown: CategoryOnShow, width: Dp, height: Dp) {
    val category = shown.choice.category
    if (category == null || shown.state == WidgetState.NothingLeft) {
        Image(ImageProvider(anteater(dot = false)), null, GlanceModifier.size(min(width, height)), colorFilter = ColorFilter.tint(WidgetColors.text))
    } else {
        val drawn = min(height, width / 1.5f)
        Image(ImageProvider(categoryDrawing(category, shown.tab.mediaType)), null, GlanceModifier.size(drawn * 1.5f, drawn))
    }
}

/** Looks like a button, at most [width] wide. It has no tap of its own. */
@Composable
internal fun Start(width: Dp) {
    val context = LocalContext.current
    val text = Line(context.getString(R.string.clean_start), 14, FontWeight.Medium, WidgetColors.onpri, 1)
    val alone = fitText(context, text.text, text.maxSp, width - 32.dp, BUTTON_HEIGHT)
    val beside = fitText(context, text.text, text.maxSp, width - 52.dp, BUTTON_HEIGHT)
    Row(
        GlanceModifier.height(BUTTON_HEIGHT).pill(R.drawable.widget_button, WidgetColors.pri).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        text.Draw(alone)
        // Only where it does not make the text smaller.
        if (beside.size == alone.size) {
            Spacer(GlanceModifier.width(4.dp))
            Image(ImageProvider(R.drawable.ic_widget_chevron), null, GlanceModifier.size(16.dp), colorFilter = ColorFilter.tint(WidgetColors.onpri))
        }
    }
}

/** A rounded [shape] in [color]. Glance rounds a plain color only from Android 12. */
internal fun GlanceModifier.pill(shape: Int, color: ColorProvider) = background(ImageProvider(shape), colorFilter = ColorFilter.tint(color))

private data class Line(val text: String, val maxSp: Int, val weight: FontWeight, val color: ColorProvider, val maxLines: Int) {
    @Composable
    fun Draw(fitted: FittedText) = Text(text, style = TextStyle(color, fitted.size, weight), maxLines = maxLines)
}

private fun name(text: String) = Line(text, 13, FontWeight.Medium, WidgetColors.text, 2)

private fun detail(text: String) = Line(text, 12, FontWeight.Normal, WidgetColors.muted, 1)

/** A size on one line, up to [maxSp], and a state on two. */
private fun CategoryOnShow.headline(context: Context, maxSp: Int): Line {
    val figure = state is WidgetState.Normal || state == WidgetState.Computing
    return Line(headline(context), if (figure) maxSp else 17, FontWeight.Bold, WidgetColors.text, if (figure) 1 else 2)
}

/** The space for the texts. */
private class Room(private val context: Context, val width: Dp, val height: Dp) {
    /** [lines] made to fit whole: a little smaller, or without the last one, the type or the count, which TalkBack still says. */
    fun fitting(vararg lines: Line?): List<Pair<Line, FittedText>> {
        val all = lines.filterNotNull()
        val tries = listOf(10, 9, 8).map { all to it } + (10 downTo 5).map { all.take(2) to it }
        val sized = tries.asSequence().map { (kept, tenths) -> kept.map { it to fit(it.copy(maxSp = it.maxSp * tenths / 10), width, height) } }
        return sized.firstOrNull { it.height <= height } ?: sized.last()
    }

    fun fit(line: Line, width: Dp, height: Dp) = fitText(context, line.text, line.maxSp, width, height, line.maxLines, bold = line.weight != FontWeight.Normal)
}

private val List<Pair<Line, FittedText>>.height: Dp get() = fold(0.dp) { sum, (_, fitted) -> sum + fitted.height }
