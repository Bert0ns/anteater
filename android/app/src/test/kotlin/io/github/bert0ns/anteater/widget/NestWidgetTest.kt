package io.github.bert0ns.anteater.widget

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.VectorDrawable
import android.os.Looper
import android.text.format.Formatter
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.ExperimentalGlanceApi
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.provideContent
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.ui.CleanTab
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NestWidgetTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val categories = listOf(
        WidgetCategoryFigures(Category.NEAR_DUPLICATE, 7, 950_000_000),
        WidgetCategoryFigures(Category.BLURRY, 12, 523_000_000),
        WidgetCategoryFigures(Category.SCREENSHOT, 9, 485_000_000),
        WidgetCategoryFigures(Category.FORWARDED, 4, 350_000_000),
        WidgetCategoryFigures(Category.DOCUMENT, 6, 267_000_000),
    )
    private val normal = normal(3100_000_000L, categories)

    @Test
    fun `widget draws the tab total and dispatches each bubble's tap separately from the background`() = runBlocking {
        val ctx = configured(Locale.ITALIAN, night = true, scale = 1f)
        // The categories can overlap, so their sum is deliberately greater than the tab total.
        val total = 1950_000_000L
        val root = inflate(ctx, normal(total, categories), DpSize(460.dp, 320.dp), attach = true)
        val expectedBytes = Formatter.formatShortFileSize(ctx, total)
        assertTrue(root.descendants().filterIsInstance<TextView>().any { it.text.toString() == expectedBytes })
        val views = root.descendants().filter { it.contentDescription != null }.toList()
        assertEquals(6, views.size)
        val descriptions = listOf("Copie simili", "Sfocate", "Screenshot", "Inoltrate", "Documenti e appunti")
        for ((i, category) in categories.withIndex()) {
            val label = "${descriptions[i]}, ${Formatter.formatShortFileSize(ctx, category.bytes)}"
            val target = views.single { it.contentDescription == label }
            var x = target.width / 2f
            var y = target.height / 2f
            var child = target
            while (child !== root) {
                x += child.left
                y += child.top
                child = child.parent as View
            }
            assertEquals("anteater://clean/PHOTOS/${category.category.value}", tap(root, x, y))
        }
        assertEquals("anteater://clean/PHOTOS", tap(root, 16f, 16f))
    }

    @Test
    fun `widget shows and links every state`() = runBlocking {
        val cases = listOf(
            Triple(WidgetState.NoAccess, "Access needed", "PHOTOS"),
            Triple(WidgetState.NeverScanned(setOf(MediaType.VIDEO)), "Videos to scan", "VIDEOS"),
            Triple(WidgetState.ScanNotFinished(setOf(MediaType.AUDIO)), "Scan not finished", "AUDIO"),
            Triple(WidgetState.NothingLeft, "All done", "PHOTOS"),
            Triple(WidgetState.Computing, null, "PHOTOS"),
        )
        for ((state, label, tab) in cases) {
            val view = inflate(app, state, DpSize(336.dp, 156.dp), attach = true)
            assertEquals(label, view.descendants().filterIsInstance<TextView>().singleOrNull()?.text?.toString())
            assertEquals("anteater://clean/$tab", tap(view, 10f, 10f))
        }
    }

    @Test
    fun `default follows the heaviest tab while a fixed type stays selected`() = runBlocking {
        val size = DpSize(336.dp, 156.dp)
        val state = normal(3100_000_000L, categories)
        val videos = WidgetMediaFigures(4500_000_000L, categories.take(1), hasFinishedScan = true, scanUnfinished = false)
        val both = WidgetState.Normal(state.figures + (MediaType.VIDEO to videos))
        val automatic = inflate(app, both, size, attach = true)
        val fixed = inflate(app, both, size, CleanTab.PHOTOS, attach = true)
        assertEquals("anteater://clean/VIDEOS", tap(automatic, 10f, 10f))
        assertEquals("anteater://clean/PHOTOS", tap(fixed, 10f, 10f))
        val empty = inflate(app, WidgetState.NothingLeft, size, CleanTab.VIDEOS, attach = true)
        assertEquals("anteater://clean/VIDEOS", tap(empty, 10f, 10f))
    }

    @Test
    fun `renders localized text across the size theme and font scale grid`() = runBlocking {
        val sizes = listOf(
            "short" to DpSize(260.dp, 110.dp),
            "4x2" to DpSize(336.dp, 156.dp),
            "4x3" to DpSize(336.dp, 224.dp),
            "5x4" to DpSize(420.dp, 320.dp),
            "fold" to DpSize(680.dp, 430.dp),
        )
        for (locale in listOf(Locale.ENGLISH, Locale.ITALIAN)) {
            for (night in listOf(false, true)) {
                for (scale in listOf(1f, 1.5f, 2f)) {
                    val context = configured(locale, night, scale)
                    for ((name, size) in sizes) {
                        val view = inflate(context, normal, size)
                        val texts = view.descendants().filterIsInstance<TextView>().toList()
                        assertTrue(texts.size > 2)
                        for (text in texts) {
                            assertTrue(text.height > 0)
                            assertWholeLines(text.layout, text.text)
                        }
                        assertTrue(texts.drop(2).all { it.textSize >= 9 * context.resources.displayMetrics.density })
                        val anteater = view.descendants().filterIsInstance<ImageView>().single { it.drawable is VectorDrawable }
                        val artwork = texts.take(2).map { bounds(view, it) } + bounds(view, anteater)
                        val ovals = view.descendants().filterIsInstance<ImageView>().filter { (it.drawable as? GradientDrawable)?.shape == GradientDrawable.OVAL }.toList()
                        assertEquals((texts.size - 2) / 2, ovals.size)
                        for (oval in ovals) {
                            val rect = bounds(view, oval)
                            assertTrue(artwork.none { Rect.intersects(it, rect) })
                        }
                        if (locale == Locale.ITALIAN && (night && scale == 1f || !night && scale == 2f)) {
                            save(view, "$name-${if (night) "night" else "day"}-$scale")
                        }
                    }
                }
            }
        }
        val context = configured(Locale.ENGLISH, night = false, scale = 1f)
        save(inflate(context, normal(categories.first().bytes, categories.take(1)), DpSize(336.dp, 156.dp)), "one")
        save(inflate(context, WidgetState.NothingLeft, DpSize(336.dp, 156.dp)), "all-done")
    }

    @Test
    fun `tiny categories stay out of the picture and zero bytes have no area`() {
        val first = NestLabel(Category.NEAR_DUPLICATE, 100, "Similar copies", "100 MB")
        val small = NestLabel(Category.SCREENSHOT, 1, "Screenshots", "1 MB")
        val frame = NestFrame(116f, 10f, 210f, 136f)
        assertEquals(listOf(first), fitNest(app, listOf(first, small), frame).map { it.label })
        assertTrue(fitNest(app, listOf(small.copy(bytes = 0)), frame).isEmpty())
    }

    @Test
    fun `a long name in first or second place never lets a lighter bubble take its place`() {
        val frame = NestFrame(116f, 10f, 210f, 136f)
        val first = NestLabel(Category.NEAR_DUPLICATE, 100, "Similar copies", "100 MB")
        val second = NestLabel(Category.BLURRY, 80, "Blurry", "80 MB")
        val third = NestLabel(Category.SCREENSHOT, 70, "Screenshots", "70 MB")
        val longName = "Screenshots".repeat(12)
        assertTrue(fitNest(app, listOf(first.copy(name = longName), second, third), frame).isEmpty())
        assertEquals(listOf(first), fitNest(app, listOf(first, second.copy(name = longName), third), frame).map { it.label })
    }

    @Test
    fun `the compact tab target announces omitted categories and their sizes`() = runBlocking {
        val context = configured(Locale.ITALIAN, night = true, scale = 1.5f)
        val heavy = WidgetCategoryFigures(Category.BAD_EXPOSURE, 7, 1_100_000_000)
        val last = WidgetCategoryFigures(Category.DOCUMENT, 6, 1_000)
        val figures = listOf(heavy) + categories.take(3) + last
        val root = inflate(context, normal(2_000_000_000, figures), DpSize(336.dp, 156.dp))
        val descriptions = root.descendants().mapNotNull { it.contentDescription?.toString() }.toList()
        val tab = descriptions.single { it.startsWith("Dalle foto.") }
        assertTrue(tab.contains("Documenti e appunti, ${Formatter.formatShortFileSize(context, last.bytes)}"))
        val heavyLabel = "Troppo scure o troppo chiare, ${Formatter.formatShortFileSize(context, heavy.bytes)}"
        assertTrue(descriptions.any { it.contains(heavyLabel) })
        if (tab.contains(heavyLabel)) assertEquals(listOf(tab), descriptions)
    }

    @Test
    fun `a bubble with an undersized tap square opens the tab`() = runBlocking {
        val context = configured(Locale.ENGLISH, night = false, scale = 1f)
        val large = WidgetCategoryFigures(Category.NEAR_DUPLICATE, 7, 100_000_000)
        val small = WidgetCategoryFigures(Category.BLURRY, 4, 36_000_000)
        val root = inflate(context, normal(large.bytes, listOf(large, small)), DpSize(336.dp, 110.dp), attach = true)
        val description = "Blurry, ${Formatter.formatShortFileSize(context, small.bytes)}"
        val target = root.descendants().single { it.contentDescription == description }
        assertTrue(target.width < 48 * context.resources.displayMetrics.density)
        val targetBounds = bounds(root, target)
        assertEquals("anteater://clean/PHOTOS", tap(root, targetBounds.exactCenterX(), targetBounds.exactCenterY()))
    }

    private fun bounds(root: View, view: View): Rect = Rect(0, 0, view.width, view.height).also {
        (root as ViewGroup).offsetDescendantRectToMyCoords(view, it)
    }

    private fun assertWholeLines(layout: android.text.Layout, text: CharSequence) {
        assertEquals(text.length, layout.getLineEnd(layout.lineCount - 1))
        for (line in 0 until layout.lineCount) {
            assertEquals(0, layout.getEllipsisCount(line))
            val end = layout.getLineEnd(line)
            assertTrue("'$text' breaks inside a word", end == text.length || text[end - 1].isWhitespace())
        }
    }

    private fun tap(view: View, x: Float, y: Float): String? {
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(0, 0, action, x, y, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
        }
        shadowOf(Looper.getMainLooper()).idle()
        return shadowOf(app).nextStartedActivity?.dataString
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) for (i in 0 until childCount) yieldAll(getChildAt(i).descendants())
    }

    @OptIn(ExperimentalGlanceApi::class)
    private suspend fun inflate(context: Context, state: WidgetState, size: DpSize, tab: CleanTab? = null, attach: Boolean = false): View {
        val widget = object : GlanceAppWidget() {
            override suspend fun provideGlance(context: Context, id: GlanceId) = provideContent { NestWidgetContent(state, tab, size) }
        }
        val root = FrameLayout(context)
        if (attach) Robolectric.buildActivity(Activity::class.java).setup().get().setContentView(root)
        val view = widget.compose(context, size = size).apply(context, root)
        val density = context.resources.displayMetrics.density
        val width = (size.width.value * density).toInt()
        val height = (size.height.value * density).toInt()
        root.addView(view, FrameLayout.LayoutParams(width, height))
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, width, height)
        return root
    }

    private fun save(view: View, name: String) {
        val directory = (System.getenv("ANTEATER_RENDER_NEST") ?: System.getProperty("anteater.renderNest"))?.let(::File) ?: return
        directory.mkdirs()
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun configured(locale: Locale, night: Boolean, scale: Float): Context = app.createConfigurationContext(
        Configuration(app.resources.configuration).apply {
            setLocale(locale)
            uiMode = if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            fontScale = scale
            densityDpi = 420
        },
    )

    private fun normal(bytes: Long, categories: List<WidgetCategoryFigures>) = WidgetState.Normal(mapOf(MediaType.IMAGE to WidgetMediaFigures(bytes, categories, hasFinishedScan = true, scanUnfinished = false)))
}
