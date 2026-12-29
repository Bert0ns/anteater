package io.github.bert0ns.anteater.widget

import android.content.Context
import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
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
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import io.github.bert0ns.anteater.MainActivity
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.ui.CleanTab
import io.github.bert0ns.anteater.ui.DarkPalette
import io.github.bert0ns.anteater.ui.categoryTitle

internal class NestWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override val previewSizeMode: PreviewSizeMode = SizeMode.Responsive(setOf(DpSize(336.dp, 224.dp)))
    override val stateDefinition = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) = provideWidget(context) { reading ->
        val type = WidgetChoice.of(currentState<Preferences>()).type
        val tab = CleanTab.entries.firstOrNull { it.mediaType == type }
        NestWidgetContent(reading.state(tab?.let { setOf(it.mediaType) } ?: TotalWidget.ALL_TYPES), tab)
    }

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        provideContent { NestWidgetContent(previewNestState(), CleanTab.PHOTOS) }
    }
}

internal class NestWidgetReceiver : AnteaterWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NestWidget()
}

internal data class NestLabel(val category: Category, val bytes: Long, val name: String, val size: String) {
    fun description(context: Context): String = context.getString(R.string.widget_nest_category_size, name, size)
}

@Composable
internal fun NestWidgetContent(state: WidgetState, fixedTab: CleanTab? = null, size: DpSize = LocalSize.current) {
    val context = LocalContext.current
    val tab = fixedTab ?: (state as? WidgetState.Normal)?.let { TotalWidget.heaviestTab(it.figures) } ?: CleanTab.PHOTOS
    val media = (state as? WidgetState.Normal)?.figures?.get(tab.mediaType)
    val caption = context.getString(
        when (tab) {
            CleanTab.PHOTOS -> R.string.widget_nest_from_photos
            CleanTab.VIDEOS -> R.string.widget_nest_from_videos
            CleanTab.AUDIO -> R.string.widget_nest_from_audio
            CleanTab.FILES -> R.string.widget_nest_from_files
        },
    )
    val total = media?.let { Formatter.formatShortFileSize(context, it.freeableBytes) }
    val labels = media?.categories.orEmpty().sortedByDescending { it.bytes }.take(5).map {
        NestLabel(it.category, it.bytes, context.getString(categoryTitle(it.category, tab.mediaType)), Formatter.formatShortFileSize(context, it.bytes))
    }

    val side = minOf(size.width.value * 0.37f, 160f)
    val artHeight = minOf(size.height.value * 0.48f, side * 160 / 164)
    val artWidth = artHeight * 164 / 160
    val headerHeight = size.height.value - artHeight - 12f
    val headerWidth = (side - 12f).dp
    val captionFit = fitText(context, caption, 13, headerWidth, (headerHeight * 0.4f).dp, bold = false)
    val totalFit = total?.let { fitText(context, it, 30, headerWidth, (headerHeight * 0.6f).dp) }
    val frame = NestFrame(10f, 10f, size.width.value - 20f, size.height.value - 20f)
    val config = context.resources.configuration
    val bubbles = remember(context, labels, frame, artHeight, captionFit.height, totalFit?.height, config.fontScale, config.densityDpi) {
        fitNest(
            context,
            labels,
            frame,
            listOf(
                NestFrame(0f, 0f, side, 14f + captionFit.height.value + (totalFit?.height?.value ?: 0f)),
                NestFrame(0f, size.height.value - artHeight, artWidth, artHeight),
            ),
        )
    }
    val description = when {
        total != null -> (
            listOf(caption, context.getString(R.string.widget_total_talkback_normal, total)) +
                labels.drop(bubbles.size).map { it.description(context) }
            ).joinToString(". ")
        state == WidgetState.Computing -> context.getString(R.string.app_name)
        else -> stateLabel(context, state)
    }
    val intent = if (fixedTab != null || state is WidgetState.Normal) MainActivity.linking(context, tab) else TotalWidget.linkFor(context, state)

    Box(modifier = GlanceModifier.fillMaxSize().background(ImageProvider(R.drawable.widget_total_background))) {
        Box(
            modifier = GlanceModifier.fillMaxSize().clickable(actionStartActivity(intent)).semantics { contentDescription = description },
        ) {
            Box(modifier = GlanceModifier.fillMaxSize(), contentAlignment = Alignment.BottomStart) {
                Image(
                    provider = ImageProvider(
                        if (total != null) R.drawable.ic_widget_total_anteater_wide_dot else R.drawable.ic_widget_total_anteater_wide,
                    ),
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    modifier = GlanceModifier.width(artWidth.dp).height(artHeight.dp),
                )
            }
            if (total != null && totalFit != null) {
                Column(modifier = GlanceModifier.padding(start = 12.dp, top = 12.dp)) {
                    NestHeading(caption, captionFit, headerWidth, bold = false)
                    NestHeading(total, totalFit, headerWidth, bold = true)
                }
            } else if (state != WidgetState.Computing) {
                Box(modifier = GlanceModifier.fillMaxSize().padding(start = (side + 4).dp, end = 12.dp), contentAlignment = Alignment.CenterStart) {
                    val width = size.width - (side + 16).dp
                    val fitted = fitText(context, description, 22, width, size.height - 24.dp, maxLines = 2)
                    NestHeading(description, fitted, width, bold = true, maxLines = 2)
                }
            }
        }
        Box(modifier = GlanceModifier.fillMaxSize()) {
            for ((i, bubble) in bubbles.withIndex()) {
                val circle = bubble.circle
                val diameter = (2 * circle.radius).dp
                Box(modifier = GlanceModifier.padding(start = (circle.x - circle.radius).dp, top = (circle.y - circle.radius).dp)) {
                    Image(
                        provider = ImageProvider(if (i == 0) R.drawable.widget_nest_primary else R.drawable.widget_nest_secondary),
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        modifier = GlanceModifier.width(diameter).height(diameter),
                    )
                }
            }
        }
        Box(modifier = GlanceModifier.fillMaxSize()) {
            for ((i, bubble) in bubbles.withIndex()) NestBubbleLabels(bubble, tab, i == 0)
        }
    }
}

@Composable
private fun NestBubbleLabels(bubble: NestBubble, tab: CleanTab, largest: Boolean) {
    val context = LocalContext.current
    val (label, circle, size, name) = bubble
    val half = circle.radius * NEST_SQUARE_RATIO
    val square = (2 * half).dp
    val color = ColorProvider(Color(context.getColor(if (largest) R.color.widget_nest_primary_text else R.color.widget_nest_secondary_text)))
    val squareModifier = GlanceModifier.width(square).height(square).semantics { contentDescription = label.description(context) }
    Box(modifier = GlanceModifier.padding(start = (circle.x - half).dp, top = (circle.y - half).dp)) {
        Box(
            modifier = if (square >= 48.dp) squareModifier.clickable(actionStartActivity(MainActivity.linking(context, tab, label.category))) else squareModifier,
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = label.size,
                    modifier = GlanceModifier.width(square),
                    style = TextStyle(color = color, fontSize = size.size, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
                    maxLines = 1,
                )
                Text(
                    text = label.name,
                    modifier = GlanceModifier.width(square),
                    style = TextStyle(color = color, fontSize = name.size, textAlign = TextAlign.Center),
                    maxLines = 2,
                )
            }
        }
    }
}

@Composable
private fun NestHeading(text: String, fitted: FittedText, width: Dp, bold: Boolean, maxLines: Int = 1) {
    Text(
        text = text,
        modifier = GlanceModifier.width(width),
        style = TextStyle(
            color = ColorProvider(if (bold) DarkPalette.text else DarkPalette.muted),
            fontSize = fitted.size,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        ),
        maxLines = maxLines,
    )
}
