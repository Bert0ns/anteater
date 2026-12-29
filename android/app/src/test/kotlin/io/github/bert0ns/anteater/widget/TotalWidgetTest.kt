package io.github.bert0ns.anteater.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.text.format.Formatter
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.ExperimentalGlanceApi
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.provideContent
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.ui.CleanTab
import io.github.bert0ns.anteater.ui.DarkPalette
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** Tests for Widget A (Total) across all states, sizes, themes, locales and font scales (docs/design.md §8). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "xxhdpi")
class TotalWidgetTest {
    private val baseContext = ApplicationProvider.getApplicationContext<Context>()

    private fun media(bytes: Long, finished: Boolean = true, unfinished: Boolean = false) = WidgetMediaFigures(
        freeableBytes = bytes,
        categories = if (bytes > 0) listOf(WidgetCategoryFigures(Category.EXACT_DUPLICATE, 1, bytes)) else emptyList(),
        hasFinishedScan = finished,
        scanUnfinished = unfinished,
    )

    private fun sampleFigures(
        photos: Long = 1_200_000_000L,
        videos: Long = 1_500_000_000L,
        audio: Long = 150_000_000L,
        files: Long = 250_000_000L,
    ): Map<MediaType, WidgetMediaFigures> = mapOf(
        MediaType.IMAGE to media(photos),
        MediaType.VIDEO to media(videos),
        MediaType.AUDIO to media(audio),
        MediaType.FILE to media(files),
    )

    @Test
    fun `total figure equals the sum of the four tabs`() {
        val figures = sampleFigures(photos = 1_000_000_000L, videos = 2_000_000_000L, audio = 50_000_000L, files = 50_000_000L)
        assertEquals(3_100_000_000L, TotalWidget.totalBytes(figures))
    }

    @Test
    fun `heaviest tab picks the largest freeable bytes and breaks ties by tab order`() {
        assertEquals(CleanTab.VIDEOS, TotalWidget.heaviestTab(sampleFigures(photos = 100, videos = 500, audio = 200, files = 300)))
        assertEquals(CleanTab.AUDIO, TotalWidget.heaviestTab(sampleFigures(photos = 100, videos = 100, audio = 400, files = 400)))
        assertEquals(CleanTab.PHOTOS, TotalWidget.heaviestTab(sampleFigures(photos = 300, videos = 300, audio = 300, files = 300)))
        assertEquals(CleanTab.FILES, TotalWidget.heaviestTab(sampleFigures(photos = 0, videos = 0, audio = 0, files = 10)))
    }

    @Test
    fun `each state links to the expected destination`() {
        val normal = WidgetState.Normal(sampleFigures(photos = 100, videos = 500, audio = 50, files = 50))
        assertEquals(Uri.parse("anteater://clean/VIDEOS"), TotalWidget.linkFor(baseContext, normal).data)
        assertEquals(Uri.parse("anteater://clean/VIDEOS"), TotalWidget.linkFor(baseContext, WidgetState.NeverScanned(setOf(MediaType.VIDEO))).data)
        assertEquals(Uri.parse("anteater://clean/PHOTOS"), TotalWidget.linkFor(baseContext, WidgetState.NeverScanned(TotalWidget.ALL_TYPES)).data)
        assertEquals(Uri.parse("anteater://clean/PHOTOS"), TotalWidget.linkFor(baseContext, WidgetState.NoAccess).data)
        assertEquals(Uri.parse("anteater://clean/PHOTOS"), TotalWidget.linkFor(baseContext, WidgetState.ScanNotFinished).data)
        assertEquals(Uri.parse("anteater://clean/PHOTOS"), TotalWidget.linkFor(baseContext, WidgetState.NothingLeft).data)
        assertEquals(Uri.parse("anteater://clean/PHOTOS"), TotalWidget.linkFor(baseContext, WidgetState.Computing).data)
    }

    @Test
    @Config(sdk = [30, 31, 36])
    fun `start button keeps at least 4_5 to 1 text contrast on the dark tile in both themes`() {
        for (night in listOf(false, true)) {
            val themed = configured(night = night, locale = Locale.ENGLISH, fontScale = 1.0f)
            val (bgProvider, fgProvider) = TotalWidget.startButtonColors(themed)
            val bg = bgProvider.getColor(themed)
            val fg = fgProvider.getColor(themed)
            val textContrast = contrastRatio(fg, bg)
            val buttonContrast = contrastRatio(bg, DarkPalette.bg)
            assertTrue("Expected text contrast >= 4.5 (night=$night), got $textContrast", textContrast >= 4.5)
            assertTrue("Expected button contrast >= 3.0 against dark tile (night=$night), got $buttonContrast", buttonContrast >= 3.0)
        }
    }

    @Test
    fun `talkback produces one sentence per state in english and italian`() {
        val figures = sampleFigures(photos = 1_000_000_000L, videos = 2_000_000_000L, audio = 50_000_000L, files = 50_000_000L)
        val en = configured(night = false, locale = Locale.ENGLISH, fontScale = 1.0f)
        val it = configured(night = false, locale = Locale.ITALIAN, fontScale = 1.0f)

        val expectedEnSize = Formatter.formatShortFileSize(en, 3_100_000_000L)
        val expectedItSize = Formatter.formatShortFileSize(it, 3_100_000_000L)
        assertEquals("You can free $expectedEnSize", TotalWidget.talkBackText(en, WidgetState.Normal(figures)))
        assertEquals("Puoi liberare $expectedItSize", TotalWidget.talkBackText(it, WidgetState.Normal(figures)))
        assertEquals("All done", TotalWidget.talkBackText(en, WidgetState.NothingLeft))
        assertEquals("A posto", TotalWidget.talkBackText(it, WidgetState.NothingLeft))
        assertEquals("Videos to scan", TotalWidget.talkBackText(en, WidgetState.NeverScanned(setOf(MediaType.VIDEO))))
        assertEquals("Video da scansionare", TotalWidget.talkBackText(it, WidgetState.NeverScanned(setOf(MediaType.VIDEO))))
        assertEquals("To scan", TotalWidget.talkBackText(en, WidgetState.NeverScanned(TotalWidget.ALL_TYPES)))
        assertEquals("Da scansionare", TotalWidget.talkBackText(it, WidgetState.NeverScanned(TotalWidget.ALL_TYPES)))
        assertEquals("Access needed", TotalWidget.talkBackText(en, WidgetState.NoAccess))
        assertEquals("Serve l'accesso", TotalWidget.talkBackText(it, WidgetState.NoAccess))
        assertEquals("Scan not finished", TotalWidget.talkBackText(en, WidgetState.ScanNotFinished))
        assertEquals("Scansione non finita", TotalWidget.talkBackText(it, WidgetState.ScanNotFinished))
        assertEquals("Anteater", TotalWidget.talkBackText(en, WidgetState.Computing))
    }

    @Test
    fun `every state renders cleanly in compact and wide sizes`() = runBlocking {
        val normal = WidgetState.Normal(sampleFigures(photos = 1_000_000_000L, videos = 2_000_000_000L, audio = 50_000_000L, files = 50_000_000L))
        val states = listOf(
            "normal" to normal,
            "nothing_left" to WidgetState.NothingLeft,
            "never_scanned" to WidgetState.NeverScanned(TotalWidget.ALL_TYPES),
            "videos_to_scan" to WidgetState.NeverScanned(setOf(MediaType.VIDEO)),
            "no_access" to WidgetState.NoAccess,
            "scan_not_finished" to WidgetState.ScanNotFinished,
            "computing" to WidgetState.Computing,
        )
        val sizes = listOf(
            "2x2" to DpSize(156.dp, 156.dp),
            "3x2" to DpSize(230.dp, 156.dp),
            "4x2" to DpSize(336.dp, 156.dp),
            "5x2" to DpSize(420.dp, 156.dp),
        )
        val renderDir = (System.getenv("ANTEATER_RENDER_WIDGETS") ?: System.getProperty("anteater.renderWidgets"))
            ?.takeIf { it.isNotBlank() }
            ?.let(::File)
        renderDir?.mkdirs()

        val configs = if (renderDir != null) {
            listOf(
                Triple(false, Locale.ENGLISH, 1.0f),
                Triple(true, Locale.ENGLISH, 1.0f),
                Triple(false, Locale.ITALIAN, 1.0f),
                Triple(true, Locale.ITALIAN, 1.0f),
                Triple(true, Locale.ENGLISH, 1.5f),
                Triple(true, Locale.ITALIAN, 1.5f),
            )
        } else {
            listOf(
                Triple(false, Locale.ENGLISH, 1.0f),
                Triple(true, Locale.ITALIAN, 1.5f),
            )
        }

        for ((night, locale, fontScale) in configs) {
            val ctx = configured(night, locale, fontScale)
            for ((sizeName, size) in sizes) {
                for ((stateName, state) in states) {
                    val view = inflateWidget(ctx, state, size)
                    val texts = collectTexts(view)
                    when (state) {
                        is WidgetState.Normal -> {
                            val expectedSize = Formatter.formatShortFileSize(ctx, TotalWidget.totalBytes(state.figures))
                            assertTrue("Missing size '$expectedSize' in $texts", texts.any { it.contains(expectedSize) })
                            if (size.width >= TotalWidget.WIDE_THRESHOLD) {
                                assertTrue("Missing Start button in wide layout: $texts", texts.any { it.contains("Start") || it.contains("Inizia") })
                            }
                        }
                        WidgetState.Computing -> assertTrue("Computing should make no text claim: $texts", texts.isEmpty())
                        else -> assertTrue("Expected state label for $stateName in $texts", texts.isNotEmpty())
                    }
                    if (renderDir != null) {
                        val themeTag = if (night) "dark" else "light"
                        val scaleTag = if (fontScale > 1.0f) "1_5x" else "1x"
                        val out = File(renderDir, "${sizeName}_${stateName}_${themeTag}_${locale.language}_$scaleTag.png")
                        savePng(view, out)
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalGlanceApi::class)
    private suspend fun inflateWidget(context: Context, state: WidgetState, size: DpSize): View {
        val widget = object : GlanceAppWidget() {
            override val sizeMode: SizeMode = SizeMode.Exact
            override suspend fun provideGlance(context: Context, id: GlanceId) = provideContent {
                TotalWidgetContent(state = state, size = size)
            }
        }
        val remoteViews = widget.compose(context, size = size)
        val density = context.resources.displayMetrics.density
        val widthPx = (size.width.value * density).toInt()
        val heightPx = (size.height.value * density).toInt()
        val container = FrameLayout(context)
        val view = remoteViews.apply(context, container)
        container.addView(view, FrameLayout.LayoutParams(widthPx, heightPx))
        container.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY),
        )
        container.layout(0, 0, widthPx, heightPx)
        return container
    }

    private fun collectTexts(view: View): List<String> {
        val out = mutableListOf<String>()
        if (view is TextView && view.text.isNotEmpty()) out.add(view.text.toString())
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) out.addAll(collectTexts(view.getChildAt(i)))
        }
        return out
    }

    @Test
    fun `anteater is flush with the left edge in all sizes and bottom edge in wide sizes`() = runBlocking {
        val state = WidgetState.Normal(sampleFigures(photos = 1_000_000_000L, videos = 2_000_000_000L, audio = 50_000_000L, files = 50_000_000L))
        val sizes = listOf(
            "2x2" to DpSize(156.dp, 156.dp),
            "3x2" to DpSize(230.dp, 156.dp),
            "4x2" to DpSize(336.dp, 156.dp),
            "5x2" to DpSize(420.dp, 156.dp),
        )
        for (fontScale in listOf(1.0f, 1.5f)) {
            val ctx = configured(night = true, locale = Locale.ENGLISH, fontScale = fontScale)
            for ((name, size) in sizes) {
                val bitmap = renderBitmap(inflateWidget(ctx, state, size))
                val leftHasBody = (0 until bitmap.height).any { y -> isAnteaterBody(bitmap.getPixel(0, y)) }
                assertTrue("Expected anteater body on column 0 for $name at fontScale=$fontScale", leftHasBody)
                if (size.width >= TotalWidget.WIDE_THRESHOLD) {
                    val lastRow = bitmap.height - 1
                    val bottomHasBody = (0 until bitmap.width).any { x -> isAnteaterBody(bitmap.getPixel(x, lastRow)) }
                    assertTrue("Expected anteater body on last row for $name at fontScale=$fontScale", bottomHasBody)
                }
            }
        }
    }

    private fun isAnteaterBody(argb: Int): Boolean {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        // Anteater body color is #F4F1EA (244, 241, 234).
        return r > 200 && g > 200 && b > 200
    }

    private fun renderBitmap(view: View): Bitmap {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        return bitmap
    }

    private fun savePng(view: View, file: File) {
        val bitmap = renderBitmap(view)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun configured(night: Boolean, locale: Locale, fontScale: Float): Context {
        val config = Configuration(baseContext.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            setLocale(locale)
            this.fontScale = fontScale
        }
        return baseContext.createConfigurationContext(config)
    }

    private fun contrastRatio(a: Color, b: Color): Double {
        val l1 = a.luminance().toDouble()
        val l2 = b.luminance().toDouble()
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }
}
