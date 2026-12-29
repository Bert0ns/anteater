package io.github.bert0ns.anteater.widget

import android.app.Activity
import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceModifier
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.ui.categoryTitle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale

/** Widget E: the first categories of Clean as a short list (docs/design.md §8). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xhdpi")
class StartWidgetTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @get:Rule
    val compose = createEmptyComposeRule()

    private fun row(category: Category, bytes: Long, count: Int = 7) = WidgetCategoryFigures(category, count, bytes)

    private fun media(vararg rows: WidgetCategoryFigures, bytes: Long = rows.sumOf { it.bytes }, finished: Boolean = true, unfinished: Boolean = false) = WidgetMediaFigures(bytes, rows.toList(), finished, unfinished)

    private fun reading(vararg types: Pair<MediaType, WidgetMediaFigures>, access: Boolean = true) = WidgetReading(access, WidgetFigures(MediaType.entries.associateWith { media() } + types))

    /** In the order of Clean, which is not the order of their sizes. */
    private val photos = MediaType.IMAGE to media(
        row(Category.EXACT_DUPLICATE, 164_000_000, 42),
        row(Category.NEAR_DUPLICATE, 950_000_000, 217),
        row(Category.DOCUMENT, 267_000_000, 89),
        row(Category.BURST, 192_000_000, 30),
        row(Category.BLURRY, 523_000_000, 12),
        bytes = 3_100_000_000,
    )

    @Test
    fun `the rows are the first categories of Clean, in its order and with its figures`() {
        val view = inflate(reading(photos).startFor(null), FOUR_BY_THREE)
        assertEquals(
            listOf("Exact copies, 42 photos, 164 MB.", "Similar copies, 217 photos, 0.95 GB.", "Documents and notes, 89 photos, 267 MB."),
            rows(view).map(::spoken),
        )
        assertEquals(
            listOf("From photos", "3.1 GB", "Start", "Exact copies", "42 photos", "164 MB", "Similar copies", "217 photos", "0.95 GB", "Documents and notes", "89 photos", "267 MB"),
            texts(view),
        )
    }

    @Test
    fun `the type is the one with the most to free, unless one is chosen`() {
        val videos = MediaType.VIDEO to media(row(Category.TAKES, 4_000_000_000, 3))
        val reading = reading(photos, videos)
        assertEquals(listOf("From videos", "4.0 GB"), texts(inflate(reading.startFor(null), FOUR_BY_THREE)).take(2))
        assertEquals(listOf("From photos", "3.1 GB"), texts(inflate(reading.startFor(MediaType.IMAGE), FOUR_BY_THREE)).take(2))
        // A chosen type with nothing left does not move to another.
        assertEquals(listOf("All done", "Audio"), texts(inflate(reading.startFor(MediaType.AUDIO), FOUR_BY_THREE)))
    }

    @Test
    fun `three rows at 4x3, more when taller, fewer when shorter`() {
        val shown = reading(photos).startFor(null)
        fun count(height: Int, scale: Float = 1f, locale: Locale = Locale.ENGLISH) = rows(inflate(shown, DpSize(336.dp, height.dp), locale, scale)).size
        assertEquals("at 1x", 3, count(244))
        assertEquals("at 1.5x", 3, count(244, 1.5f, Locale.ITALIAN))
        assertEquals(5, count(460))
        assertEquals(1, count(110))
        assertEquals(1, count(110, 2f))
    }

    @Test
    fun `the texts keep the phone's font size where they fit`() {
        val shown = reading(MediaType.IMAGE to media(row(Category.EXACT_DUPLICATE, 164_000_000, 42), row(Category.NEAR_DUPLICATE, 1_020_000_000, 217), bytes = 3_100_000_000)).startFor(null)
        for (scale in listOf(1f, 1.5f, 2f)) {
            // From a row that only just fits to rows with room to spare, and from a narrow name column to a wide one.
            val sizes = listOf(250, 300, 360).flatMap { width -> listOf(150, 244, 300, 460).map { width to it } }
            val views = sizes.chunked(4).flatMap { some -> tiles(shown, some.map { (width, height) -> DpSize(width.dp, height.dp) }, Locale.ENGLISH, scale, false) }
            for ((dimensions, view) in sizes.zip(views)) {
                val (width, height) = dimensions
                val metrics = context.createConfigurationContext(view.resources.configuration).resources.displayMetrics
                fun TextView.isAt(sp: Int) = assertEquals("\"$text\" at $width x $height dp, font $scale", TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp.toFloat(), metrics), textSize, 0.5f)
                val texts = views(view).filterIsInstance<TextView>().associateBy { it.text.toString() }
                // Beside Start the total has less room on a narrow tile, and the count has what the size leaves.
                if (width == 360) {
                    texts.getValue("3.1 GB").isAt(26)
                    texts.getValue("42 photos").isAt(12)
                }
                texts.getValue("Exact copies").isAt(14)
                texts.getValue("164 MB").isAt(14)
                texts["1.02 GB"]?.isAt(14)
            }
        }
    }

    @Test
    fun `one or two categories leave no blank rows`() {
        for (count in 1..2) {
            val rows = listOf(row(Category.EXACT_DUPLICATE, 5_000_000), row(Category.NEAR_DUPLICATE, 3_000_000)).take(count)
            val view = inflate(reading(MediaType.IMAGE to media(*rows.toTypedArray())).startFor(null), FOUR_BY_THREE)
            assertEquals(count, rows(view).size)
            // The rows take all the room under the total, down to the padding of the tile.
            assertEquals(view.height - 8 * view.resources.displayMetrics.density, bounds(view, rows(view).last()).bottom.toFloat(), 2f)
        }
    }

    /** Glance silently drops what follows the tenth child of a container, so a row is one child, divider included. */
    @Test
    fun `a tall tile holds ten rows at most`() {
        val rows = Category.entries.map { row(it, 1_000_000) }
        val view = inflate(reading(MediaType.IMAGE to media(*rows.toTypedArray())).startFor(null), DpSize(336.dp, 900.dp))
        assertEquals(10, rows(view).size)
    }

    @Test
    fun `a row opens its category, Start the first one, and elsewhere the tab`() {
        val view = inflate(reading(MediaType.VIDEO to media(row(Category.NEAR_DUPLICATE, 9), row(Category.TAKES, 5))).startFor(null), FOUR_BY_THREE)
        val (header, start) = views(view).filter { it.hasOnClickListeners() && it !in rows(view) }
        assertEquals("anteater://clean/VIDEOS", opened(header))
        // The margin of the tile and the room between the total and Start.
        Robolectric.buildActivity(Activity::class.java).setup().get().setContentView(view.rootView)
        shadowOf(Looper.getMainLooper()).idle()
        val total = views(header).filterIsInstance<TextView>().last()
        val between = (bounds(view, total).right + bounds(view, start).left) / 2f
        assertEquals("anteater://clean/VIDEOS", touched(view, 2f, view.height / 2f))
        assertEquals("anteater://clean/VIDEOS", touched(view, between, bounds(view, start).exactCenterY()))
        assertEquals("anteater://clean/VIDEOS/near_duplicate", opened(start))
        assertEquals(listOf("anteater://clean/VIDEOS/near_duplicate", "anteater://clean/VIDEOS/takes"), rows(view).map(::opened))
        assertTrue("Start is too small to tap", start.height >= 48 * view.resources.displayMetrics.density)
    }

    @Test
    fun `TalkBack says each text of the tile once`() {
        val shown = reading(photos).startFor(null)
        val total = "From photos, 3.1 GB."
        val rows = listOf("Exact copies, 42 photos, 164 MB.", "Similar copies, 217 photos, 0.95 GB.", "Documents and notes, 89 photos, 267 MB.")
        assertEquals(listOf(total, "Start") + rows, said(inflate(shown, FOUR_BY_THREE)))
        // Without the caption, and without the header, which leaves the total to the tile.
        assertEquals(listOf(total, "Start") + rows, said(inflate(shown, FOUR_BY_THREE, fontScale = 1.5f)))
        assertEquals(listOf(total, rows[0]), said(inflate(shown, DpSize(336.dp, 110.dp))))
        assertEquals(listOf(total, rows[0]), said(inflate(shown, DpSize(336.dp, 110.dp), fontScale = 2f)))
        // TalkBack stops on every view with a tap, and calls one without words "unlabelled".
        for (view in views(inflate(shown, FOUR_BY_THREE)).filter { it.hasOnClickListeners() }) assertTrue("$view has no words", said(view).isNotEmpty())
    }

    @Test
    fun `with no figures the widget says its state and opens the tab it is about`() {
        fun check(reading: WidgetReading, type: MediaType?, link: String, sentence: String, vararg texts: String) {
            val view = inflate(reading.startFor(type), FOUR_BY_THREE)
            assertEquals(texts.toList(), texts(view))
            assertEquals(listOf(sentence), said(view))
            assertEquals(link, opened(views(view).single { it.hasOnClickListeners() }))
        }
        check(reading(photos, access = false), null, "anteater://clean/PHOTOS", "Where to start, Access needed.", "Access needed")
        check(reading(MediaType.VIDEO to media(finished = false)), null, "anteater://clean/VIDEOS", "Where to start, Videos to scan.", "Videos to scan")
        check(reading(MediaType.VIDEO to media(finished = false)), MediaType.VIDEO, "anteater://clean/VIDEOS", "Where to start, Videos, To scan.", "To scan", "Videos")
        check(reading(MediaType.AUDIO to media(unfinished = true)), null, "anteater://clean/AUDIO", "Where to start, Scan not finished.", "Scan not finished")
        check(reading(), null, "anteater://clean/PHOTOS", "Where to start, All done.", "All done")
        check(WidgetReading(true, null), null, "anteater://clean/PHOTOS", "Where to start, loading.", "…")
    }

    @Test
    fun `the tile reads the type and its total`() {
        assertEquals("From photos, 3.1 GB.", said(inflate(reading(photos).startFor(null), FOUR_BY_THREE)).first())
    }

    @Test
    fun `nothing is cut at any size, language, font scale and theme`() {
        val long = Category.entries.map { row(it, 1_023_000_000, 123_456) }
        val shown = listOf(
            reading(MediaType.IMAGE to media(*long.toTypedArray())).startFor(null),
            reading(MediaType.VIDEO to media(row(Category.TAKES, 950_000_000, 217))).startFor(MediaType.VIDEO),
            // The longest message, over the type.
            reading(MediaType.IMAGE to media(unfinished = true)).startFor(MediaType.IMAGE),
        )
        // Each width of a 4x3 and each height at one width, and the corners: from the smallest widget to the open Fold.
        val sizes = listOf(110, 180, 250, 336, 750).map { DpSize(it.dp, 244.dp) } +
            listOf(110, 156, 460, 830).map { DpSize(336.dp, it.dp) } +
            listOf(110 to 110, 180 to 110, 250 to 110, 750 to 110, 110 to 830, 750 to 830).map { (width, height) -> DpSize(width.dp, height.dp) }
        fun check(one: StartOnShow, locale: Locale, scale: Float, night: Boolean) {
            for (some in together(sizes, one.figures?.categories.orEmpty().size)) {
                val roots = tiles(one, some, locale, scale, night)
                for ((size, root) in some.zip(roots)) check(root, one, size, "$size, font $scale, $locale, night $night")
            }
        }
        for (locale in listOf(Locale.ENGLISH, Locale.ITALIAN)) {
            for (scale in listOf(1f, 1.5f, 2f)) {
                for (one in shown) check(one, locale, scale, false)
            }
        }
        // The dark theme changes colors, not the layout.
        check(shown.first(), Locale.ITALIAN, 1f, true)
    }

    @Test
    fun `the page offers the types and saves the choice of that widget`() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        val info = AppWidgetProviderInfo().apply { provider = ComponentName(context, StartWidgetReceiver::class.java) }
        shadowOf(AppWidgetManager.getInstance(context)).addBoundWidget(7, info)
        val intent = Intent(context, StartWidgetActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 7)
        ActivityScenario.launchActivityForResult<StartWidgetActivity>(intent).use { page ->
            compose.waitUntil(5_000) { compose.onAllNodesWithText("The type with the most to free").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty() }
            compose.onNodeWithText("The type with the most to free").assertIsSelected()
            for (type in listOf("Photos", "Videos", "Files")) compose.onNodeWithText(type).assertExists()
            lateinit var activity: Activity
            page.onActivity { activity = it }
            compose.onNodeWithText("Audio").performClick()
            for (attempt in 1..500) {
                shadowOf(Looper.getMainLooper()).idle()
                if (activity.isFinishing) break
                Thread.sleep(10)
            }
            assertEquals(Activity.RESULT_OK, page.result.resultCode)
        }
        val saved = runBlocking { getAppWidgetState(context, PreferencesGlanceStateDefinition, GlanceAppWidgetManager(context).getGlanceIdBy(7)) }
        assertEquals(WidgetChoice(MediaType.AUDIO), WidgetChoice.of(saved))
    }

    /**
     * Starting a composition is what takes the time, and Glance has a limit of views in one layout, far above what one widget
     * has: as many sizes in each as stay under it.
     */
    private fun together(sizes: List<DpSize>, categories: Int): List<List<DpSize>> {
        val groups = mutableListOf<MutableList<DpSize>>()
        var rows = 0
        for (size in sizes) {
            // A header, and at most this many rows.
            val more = 1 + minOf(categories, 10, (size.height / 49.dp).toInt())
            if (groups.isEmpty() || rows + more > 32) {
                groups += mutableListOf<DpSize>()
                rows = 0
            }
            groups.last() += size
            rows += more
        }
        return groups
    }

    private fun check(root: View, shown: StartOnShow, size: DpSize, where: String) {
        val density = root.resources.displayMetrics.density
        for (view in views(root)) {
            val bounds = bounds(root, view)
            assertTrue("$view is outside the tile at $where", bounds.left >= 0 && bounds.top >= 0 && bounds.right <= root.width && bounds.bottom <= root.height)
        }
        val names = shown.figures?.categories.orEmpty().map { context.createConfigurationContext(root.resources.configuration).getString(categoryTitle(it.category, shown.tab.mediaType)) }
        for (text in views(root).filterIsInstance<TextView>()) {
            val what = "\"${text.text}\" at $where"
            val lines = text.layout
            assertTrue("$what has no width", text.width > 0)
            if (text.text.toString() in names) {
                assertEquals("$what does not end in an ellipsis", TextUtils.TruncateAt.END, text.ellipsize)
                assertEquals("$what is on more lines", 1, lines.lineCount)
            } else {
                assertEquals("$what is cut", 0, lines.getEllipsisCount(lines.lineCount - 1))
                assertEquals("$what is cut", text.text.length, lines.getLineEnd(lines.lineCount - 1))
                assertTrue("$what is on ${lines.lineCount} lines", lines.lineCount <= 2)
                assertTrue("$what is too wide", (0 until lines.lineCount).all { lines.getLineMax(it) <= text.width })
                assertTrue("$what is broken inside a word", (0 until lines.lineCount - 1).all { text.text[lines.getLineEnd(it) - 1].isWhitespace() })
            }
            assertTrue("$what is too tall: ${lines.height} in ${text.height}, row of ${(text.parent as View).height} and ${(text.parent.parent as View).height}", lines.height <= text.height)
            var view: View = text
            while (view !== root) {
                val parent = view.parent as ViewGroup
                assertTrue("$what is clipped by $parent", view.top >= 0 && view.bottom <= parent.height && view.left >= 0 && view.right <= parent.width)
                view = parent
            }
        }
        if (shown.state is WidgetState.Normal) {
            val rows = rows(root)
            assertTrue("no row at $where", rows.isNotEmpty())
            for (one in rows) assertTrue("a row of ${one.height / density} dp at $where", one.height >= 48 * density)
            // A tile wide enough for the name shows enough of it to tell the categories apart.
            val least = if (size.width >= 250.dp) 80 else 64
            for (name in views(root).filterIsInstance<TextView>().filter { it.text.toString() in names }) {
                val column = name.parent as View
                // A name that is not cut has all it needs.
                assertTrue("\"${name.text}\" has ${column.width / density} dp at $where", column.width >= least * density || name.layout.getEllipsisCount(0) == 0)
            }
        }
    }

    private fun opened(view: View): String? {
        val app = shadowOf(context as Application)
        assertNull(app.nextStartedActivity)
        view.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        return app.nextStartedActivity?.dataString
    }

    private fun touched(view: View, x: Float, y: Float): String? {
        val app = shadowOf(context as Application)
        assertNull(app.nextStartedActivity)
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) view.dispatchTouchEvent(MotionEvent.obtain(down, down, action, x, y, 0))
        shadowOf(Looper.getMainLooper()).idle()
        return app.nextStartedActivity?.dataString
    }

    private fun inflate(shown: StartOnShow, size: DpSize, locale: Locale = Locale.ENGLISH, fontScale: Float = 1f): View = tiles(shown, listOf(size), locale, fontScale, false).single()

    private fun tiles(shown: StartOnShow, sizes: List<DpSize>, locale: Locale, fontScale: Float, night: Boolean): List<View> {
        val content: @Composable () -> Unit = { StartContent(shown, GlanceModifier) }
        return inflateWidgetBatch(context, sizes.map { it to content }, locale, fontScale, night)
    }

    /** The rows are what has its own sentence and its own tap. */
    private fun rows(root: View) = views(root).filter { it.hasOnClickListeners() && spoken(it).split(", ").size == 3 }

    /** Glance puts the tap on one view and the sentence on the one inside it. */
    private fun spoken(view: View) = views(view).firstNotNullOfOrNull { it.contentDescription?.toString()?.takeIf(String::isNotEmpty) }.orEmpty()

    /**
     * What TalkBack reads in [view]: a description stands for the texts inside it, unless something in there has a tap of its
     * own, and then those are read again after it.
     */
    private fun said(view: View): List<String> {
        val description = view.contentDescription?.toString()?.takeIf(String::isNotEmpty)
        if (description != null && views(view).none { it !== view && it.hasOnClickListeners() }) return listOf(description)
        val own = listOfNotNull(description ?: (view as? TextView)?.text?.toString())
        return own + if (view is ViewGroup) (0 until view.childCount).flatMap { said(view.getChildAt(it)) } else emptyList()
    }

    private fun bounds(root: View, view: View): Rect = Rect(0, 0, view.width, view.height).also { if (view !== root) (root as ViewGroup).offsetDescendantRectToMyCoords(view, it) }

    private fun texts(view: View) = views(view).filterIsInstance<TextView>().map { it.text.toString() }

    private fun views(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { views(view.getChildAt(it)) } else emptyList()

    private companion object {
        val FOUR_BY_THREE = DpSize(336.dp, 244.dp)
    }
}
