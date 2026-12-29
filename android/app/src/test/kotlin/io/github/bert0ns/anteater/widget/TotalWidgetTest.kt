package io.github.bert0ns.anteater.widget

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.net.Uri
import android.text.format.Formatter
import android.util.TypedValue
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Tests for Widget A (Total) across all states, sizes, themes, locales and font scales (docs/design.md §8). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "xxhdpi")
class TotalWidgetTest {
    private val baseContext = ApplicationProvider.getApplicationContext<Context>()

    private fun media(bytes: Long, hasCategories: Boolean = bytes > 0, finished: Boolean = true, unfinished: Boolean = false) = WidgetMediaFigures(
        freeableBytes = bytes,
        categories = if (hasCategories) listOf(WidgetCategoryFigures(Category.EXACT_DUPLICATE, 1, bytes)) else emptyList(),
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
    fun `heaviest tab picks largest bytes, breaks zero-byte ties on categories, then tab order`() {
        assertEquals(CleanTab.VIDEOS, TotalWidget.heaviestTab(sampleFigures(photos = 100, videos = 500, audio = 200, files = 300)))
        assertEquals(CleanTab.AUDIO, TotalWidget.heaviestTab(sampleFigures(photos = 100, videos = 100, audio = 400, files = 400)))
        assertEquals(CleanTab.PHOTOS, TotalWidget.heaviestTab(sampleFigures(photos = 300, videos = 300, audio = 300, files = 300)))
        assertEquals(CleanTab.FILES, TotalWidget.heaviestTab(sampleFigures(photos = 0, videos = 0, audio = 0, files = 10)))

        // Only empty files (0 bytes) to free on FILES: must open FILES, not PHOTOS.
        val emptyFilesOnly = mapOf(
            MediaType.IMAGE to media(0, hasCategories = false),
            MediaType.VIDEO to media(0, hasCategories = false),
            MediaType.AUDIO to media(0, hasCategories = false),
            MediaType.FILE to media(0, hasCategories = true),
        )
        assertEquals(CleanTab.FILES, TotalWidget.heaviestTab(emptyFilesOnly))
    }

    @Test
    fun `each state links to the expected destination`() {
        val normal = WidgetState.Normal(sampleFigures(photos = 100, videos = 500, audio = 50, files = 50))
        assertEquals(Uri.parse("anteater://clean/VIDEOS"), TotalWidget.linkFor(baseContext, normal).data)
        assertEquals(Uri.parse("anteater://clean/VIDEOS"), TotalWidget.linkFor(baseContext, WidgetState.NeverScanned(setOf(MediaType.VIDEO))).data)
        assertEquals(Uri.parse("anteater://clean/PHOTOS"), TotalWidget.linkFor(baseContext, WidgetState.NeverScanned(TotalWidget.ALL_TYPES)).data)
        assertEquals(Uri.parse("anteater://clean/PHOTOS"), TotalWidget.linkFor(baseContext, WidgetState.NoAccess).data)
        assertEquals(Uri.parse("anteater://clean/PHOTOS"), TotalWidget.linkFor(baseContext, WidgetState.ScanNotFinished(MediaType.entries.toSet())).data)
        assertEquals(Uri.parse("anteater://clean/VIDEOS"), TotalWidget.linkFor(baseContext, WidgetState.ScanNotFinished(setOf(MediaType.VIDEO))).data)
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
    fun `inflated widget verifies exact labels, click link, talkback, dot pixels, and start pill`() = runBlocking {
        val figures = sampleFigures(photos = 1_000_000_000L, videos = 2_000_000_000L, audio = 50_000_000L, files = 50_000_000L)
        val cases = listOf(
            "normal" to WidgetState.Normal(figures),
            "nothing_left" to WidgetState.NothingLeft,
            "never_scanned" to WidgetState.NeverScanned(TotalWidget.ALL_TYPES),
            "videos_to_scan" to WidgetState.NeverScanned(setOf(MediaType.VIDEO)),
            "no_access" to WidgetState.NoAccess,
            "scan_not_finished" to WidgetState.ScanNotFinished(MediaType.entries.toSet()),
            "computing" to WidgetState.Computing,
        )
        val sizes = listOf(
            "2x2" to DpSize(156.dp, 156.dp),
            "4x2" to DpSize(336.dp, 156.dp),
        )
        for (locale in listOf(Locale.ENGLISH, Locale.ITALIAN)) {
            val ctx = configured(night = true, locale = locale, fontScale = 1.0f)
            val expectedStart = if (locale == Locale.ITALIAN) "Inizia ›" else "Start ›"
            for ((sizeName, size) in sizes) {
                val isWide = size.width >= TotalWidget.WIDE_THRESHOLD
                for ((stateName, state) in cases) {
                    val view = inflateWidget(ctx, state, size)
                    val textViews = collectTextViews(view)
                    val texts = textViews.map { it.text.toString() }

                    // 1. Exact label text.
                    val expectedMain = when (state) {
                        is WidgetState.Normal -> Formatter.formatShortFileSize(ctx, TotalWidget.totalBytes(state.figures))
                        WidgetState.NothingLeft -> if (locale == Locale.ITALIAN) "A posto" else "All done"
                        WidgetState.NoAccess -> if (locale == Locale.ITALIAN) "Serve l'accesso" else "Access needed"
                        is WidgetState.ScanNotFinished -> if (locale == Locale.ITALIAN) "Scansione non finita" else "Scan not finished"
                        is WidgetState.NeverScanned -> if (state.types == setOf(MediaType.VIDEO)) {
                            if (locale == Locale.ITALIAN) "Video da scansionare" else "Videos to scan"
                        } else {
                            if (locale == Locale.ITALIAN) "Da scansionare" else "To scan"
                        }
                        WidgetState.Computing -> null
                    }
                    if (expectedMain == null) {
                        assertTrue("Computing must show no text ($sizeName/$locale): $texts", texts.isEmpty())
                    } else {
                        assertTrue("Expected exact text '$expectedMain' in $texts ($sizeName/$stateName/$locale)", texts.contains(expectedMain))
                    }

                    // 2. Single TalkBack contentDescription (checked against literal expected text, not talkBackText itself).
                    val expectedTalkBack = when (state) {
                        is WidgetState.Normal -> if (locale == Locale.ITALIAN) "Puoi liberare $expectedMain" else "You can free $expectedMain"
                        WidgetState.Computing -> "Anteater"
                        else -> expectedMain!!
                    }
                    val descriptions = collectDescriptions(view)
                    assertEquals(
                        "Expected single TalkBack description ($sizeName/$stateName/$locale)",
                        listOf(expectedTalkBack),
                        descriptions,
                    )

                    // 3. Clickable with exact destination link.
                    val clickable = findClickable(view)
                    assertNotNull("Expected clickable view ($sizeName/$stateName/$locale)", clickable)
                    val app = shadowOf(baseContext as Application)
                    while (app.nextStartedActivity != null) Unit
                    clickable!!.performClick()
                    val started = app.nextStartedActivity
                    assertNotNull("Click did not start activity ($sizeName/$stateName/$locale)", started)
                    assertEquals(
                        "Wrong link URI ($sizeName/$stateName/$locale)",
                        TotalWidget.linkFor(ctx, state).data,
                        started.data,
                    )

                    // 4. Red dot present iff Normal.
                    val bitmap = renderBitmap(view)
                    val hasRedDot = hasRedDotPixels(bitmap)
                    if (state is WidgetState.Normal) {
                        assertTrue("Expected red dot in $sizeName/$stateName/$locale", hasRedDot)
                    } else {
                        assertFalse("Unexpected red dot in $sizeName/$stateName/$locale", hasRedDot)
                    }

                    // 5. In wide Normal, Start pill is visible and painted distinct from the dark tile.
                    if (isWide && state is WidgetState.Normal) {
                        val startTv = textViews.firstOrNull { it.text.toString() == expectedStart }
                        assertNotNull("Missing Start button '$expectedStart' in $texts", startTv)
                        val startBounds = boundsInRoot(view, startTv!!)
                        val hasAccentPixel = hasNonDarkTilePixel(bitmap, startBounds)
                        assertTrue("Start button background must differ from dark tile ($sizeName/$locale)", hasAccentPixel)
                    }
                }
            }
        }
    }

    @Test
    fun `no text is ellipsized or outside the tile across the full size and font scale grid`() = runBlocking {
        val gridSizes = listOf(
            "110x110" to DpSize(110.dp, 110.dp),
            "156x156" to DpSize(156.dp, 156.dp),
            "156x340" to DpSize(156.dp, 340.dp),
            "260x110" to DpSize(260.dp, 110.dp),
            "260x156" to DpSize(260.dp, 156.dp),
            "336x110" to DpSize(336.dp, 110.dp),
            "336x156" to DpSize(336.dp, 156.dp),
            "336x260" to DpSize(336.dp, 260.dp),
            "376x320" to DpSize(376.dp, 320.dp),
            "376x450" to DpSize(376.dp, 450.dp),
        )
        val states = listOf(
            "normal_3_1gb" to WidgetState.Normal(sampleFigures(photos = 1_000_000_000L, videos = 2_000_000_000L, audio = 50_000_000L, files = 50_000_000L)),
            "normal_1023mb" to WidgetState.Normal(sampleFigures(photos = 1_023_000_000L, videos = 0L, audio = 0L, files = 0L)),
            "nothing_left" to WidgetState.NothingLeft,
            "videos_to_scan" to WidgetState.NeverScanned(setOf(MediaType.VIDEO)),
            "scan_not_finished" to WidgetState.ScanNotFinished(MediaType.entries.toSet()),
        )
        val renderDir = (System.getenv("ANTEATER_RENDER_WIDGETS") ?: System.getProperty("anteater.renderWidgets"))
            ?.takeIf { it.isNotBlank() }
            ?.let(::File)
        renderDir?.mkdirs()

        for (locale in listOf(Locale.ENGLISH, Locale.ITALIAN)) {
            for (fontScale in listOf(1.0f, 1.5f, 2.0f)) {
                val ctx = configured(night = true, locale = locale, fontScale = fontScale)
                for ((sizeName, size) in gridSizes) {
                    for ((stateName, state) in states) {
                        val view = inflateWidget(ctx, state, size)
                        val textViews = collectTextViews(view)
                        assertTrue("Expected text for $stateName at $sizeName/$locale/${fontScale}x", textViews.isNotEmpty())
                        for (tv in textViews) {
                            val bounds = boundsInRoot(view, tv)
                            assertTrue(
                                "Text '${tv.text}' outside tile (${view.width}x${view.height}) at $bounds ($sizeName/$stateName/$locale/${fontScale}x)",
                                bounds.left >= 0 && bounds.top >= 0 && bounds.right <= view.width && bounds.bottom <= view.height && bounds.width() > 0 && bounds.height() > 0,
                            )
                            val layout = tv.layout
                            if (layout != null) {
                                for (line in 0 until layout.lineCount) {
                                    assertEquals(
                                        "Text '${tv.text}' ellipsized on line $line ($sizeName/$stateName/$locale/${fontScale}x)",
                                        0,
                                        layout.getEllipsisCount(line),
                                    )
                                    val end = layout.getLineEnd(line)
                                    assertTrue(
                                        "Text '${tv.text}' broken inside a word ($sizeName/$stateName/$locale/${fontScale}x)",
                                        end == tv.text.length || tv.text[end - 1].isWhitespace(),
                                    )
                                }
                            }
                        }
                        if (renderDir != null && stateName == "normal_3_1gb" && locale == Locale.ITALIAN && fontScale <= 1.5f) {
                            val scaleTag = if (fontScale > 1.0f) "1_5x" else "1x"
                            savePng(view, File(renderDir, "${sizeName}_${stateName}_dark_it_$scaleTag.png"))
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `the figure and Start follow the font size of the phone on the usual sizes`() = runBlocking {
        val state = WidgetState.Normal(sampleFigures(photos = 1_000_000_000L, videos = 2_000_000_000L, audio = 50_000_000L, files = 50_000_000L))
        for (fontScale in listOf(1.0f, 1.3f, 1.5f)) {
            val ctx = configured(night = true, locale = Locale.ITALIAN, fontScale = fontScale)
            fun px(sp: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, ctx.resources.displayMetrics)
            val compact = collectTextViews(inflateWidget(ctx, state, DpSize(156.dp, 156.dp))).single()
            assertEquals("2x2 figure at ${fontScale}x", px(20f), compact.textSize, 0.5f)
            for (size in listOf(DpSize(336.dp, 156.dp), DpSize(376.dp, 320.dp))) {
                val (_, figure, start) = collectTextViews(inflateWidget(ctx, state, size))
                assertTrue("Figure at $size/${fontScale}x is ${figure.textSize}, wanted ${px(26f)}", figure.textSize >= px(26f) * 0.9f)
                assertEquals("Start at $size/${fontScale}x", px(14f), start.textSize, 0.5f)
            }
        }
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

    private fun collectTextViews(view: View): List<TextView> {
        val out = mutableListOf<TextView>()
        if (view is TextView && view.text.isNotEmpty()) out.add(view)
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) out.addAll(collectTextViews(view.getChildAt(i)))
        }
        return out
    }

    private fun collectDescriptions(view: View): List<String> {
        val out = mutableListOf<String>()
        view.contentDescription?.toString()?.takeIf { it.isNotEmpty() }?.let(out::add)
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) out.addAll(collectDescriptions(view.getChildAt(i)))
        }
        return out
    }

    private fun findClickable(view: View): View? {
        if (view.hasOnClickListeners()) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) findClickable(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    private fun boundsInRoot(root: View, child: View): Rect {
        var left = child.left
        var top = child.top
        var current = child.parent
        while (current is View && current !== root) {
            left += current.left
            top += current.top
            current = current.parent
        }
        return Rect(left, top, left + child.width, top + child.height)
    }

    private fun hasRedDotPixels(bitmap: Bitmap): Boolean {
        for (y in 0 until bitmap.height step 2) {
            for (x in 0 until bitmap.width step 2) {
                val p = bitmap.getPixel(x, y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                if (r > 180 && g < 100 && b < 100) return true
            }
        }
        return false
    }

    private fun hasNonDarkTilePixel(bitmap: Bitmap, rect: Rect): Boolean {
        val x0 = rect.left.coerceIn(0, bitmap.width - 1)
        val x1 = rect.right.coerceIn(0, bitmap.width - 1)
        val y0 = rect.top.coerceIn(0, bitmap.height - 1)
        val y1 = rect.bottom.coerceIn(0, bitmap.height - 1)
        for (y in y0 until y1) {
            for (x in x0 until x1) {
                val p = bitmap.getPixel(x, y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                // Dark tile is #121619 (18, 22, 25); Start pill is a light accent (> 120 luminance).
                if (abs(r - 18) + abs(g - 22) + abs(b - 25) > 150) return true
            }
        }
        return false
    }

    private fun isAnteaterBody(argb: Int): Boolean {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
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
