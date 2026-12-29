package io.github.bert0ns.anteater.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.ExperimentalGlanceApi
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.runComposition
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.size
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.ui.CleanTab
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale
import androidx.work.Configuration as WorkConfiguration

/** Widgets B and C: what they show, how it fits, and the choice of the category (docs/design.md §8). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xhdpi")
class CategoryWidgetTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @get:Rule
    val compose = createEmptyComposeRule()

    private fun row(category: Category, bytes: Long, count: Int = 7) = WidgetCategoryFigures(category, count, bytes)

    private fun media(vararg rows: WidgetCategoryFigures, finished: Boolean = true, unfinished: Boolean = false) = WidgetMediaFigures(rows.sumOf { it.bytes }, rows.toList(), finished, unfinished)

    private fun reading(vararg types: Pair<MediaType, WidgetMediaFigures>, access: Boolean = true) = WidgetReading(access, WidgetFigures(MediaType.entries.associateWith { media() } + types))

    @Test
    fun `the heaviest is the one with the most bytes, then the first tab, then the first in Clean`() {
        fun heaviest(vararg types: Pair<MediaType, WidgetMediaFigures>) = reading(*types).categoryFor(WidgetChoice()).choice
        val photos = MediaType.IMAGE to media(row(Category.DOCUMENT, 5), row(Category.BURST, 5))
        val files = MediaType.FILE to media(row(Category.INSTALLED_APK, 5))
        assertEquals(WidgetChoice(MediaType.IMAGE, Category.DOCUMENT), heaviest(files, photos))
        assertEquals(WidgetChoice(MediaType.VIDEO, Category.TAKES), heaviest(files, photos, MediaType.VIDEO to media(row(Category.TAKES, 6))))
        // Reviewed to the end, it leaves its place to the next.
        assertEquals(WidgetChoice(MediaType.FILE, Category.INSTALLED_APK), heaviest(files))
        // Empty files free no space, and are still there to delete.
        assertEquals(WidgetChoice(MediaType.FILE, Category.EMPTY_TEMPORARY), heaviest(MediaType.FILE to media(row(Category.EMPTY_TEMPORARY, 0))))
    }

    @Test
    fun `a chosen category stays, also when it is empty`() {
        val reading = reading(MediaType.IMAGE to media(row(Category.NEAR_DUPLICATE, 9)), MediaType.VIDEO to media(row(Category.NEAR_DUPLICATE, 3)))
        val videos = WidgetChoice(MediaType.VIDEO, Category.NEAR_DUPLICATE)
        assertEquals(3L, reading.categoryFor(videos).figures?.bytes)
        assertEquals(CleanTab.VIDEOS, reading.categoryFor(videos).tab)
        val empty = WidgetChoice(MediaType.VIDEO, Category.TAKES)
        assertEquals(CategoryOnShow(WidgetState.NothingLeft, empty, CleanTab.VIDEOS), reading.categoryFor(empty))
    }

    @Test
    fun `with no figures the tap opens the tab the state is about`() {
        val unscanned = MediaType.VIDEO to media(finished = false)
        assertEquals(CleanTab.VIDEOS, reading(unscanned).categoryFor(WidgetChoice()).tab)
        assertEquals(CleanTab.VIDEOS, reading(MediaType.VIDEO to media(unfinished = true)).categoryFor(WidgetChoice()).tab)
        assertEquals(CleanTab.PHOTOS, reading().categoryFor(WidgetChoice()).tab)
        assertEquals(CleanTab.AUDIO, reading(access = false).categoryFor(WidgetChoice(MediaType.AUDIO, Category.SHORT_AUDIO)).tab)
        assertEquals("Videos to scan", texts(inflate(reading(unscanned).categoryFor(WidgetChoice()), SMALL)).first())
    }

    @Test
    fun `one sentence says all of the widget`() {
        val reading = reading(MediaType.VIDEO to media(row(Category.NEAR_DUPLICATE, 3_000_000)))
        val similar = WidgetChoice(MediaType.VIDEO, Category.NEAR_DUPLICATE)
        fun spoken(reading: WidgetReading, choice: WidgetChoice) = reading.categoryFor(choice).spoken(context)
        assertEquals("Similar copies, 7 videos, 3.0 MB.", spoken(reading, similar))
        assertEquals("Takes of one moment, Videos, All done.", spoken(reading, WidgetChoice(MediaType.VIDEO, Category.TAKES)))
        assertEquals("Blurry, Access needed.", spoken(reading(access = false), WidgetChoice(MediaType.IMAGE, Category.BLURRY)))
        assertEquals("The heaviest, loading.", spoken(WidgetReading(true, null), WidgetChoice()))
        val view = inflate(reading.categoryFor(similar), LARGE)
        assertEquals(listOf("Similar copies, 7 videos, 3.0 MB."), views(view).mapNotNull { it.contentDescription?.toString() }.filter { it.isNotEmpty() })
        assertEquals(1, views(view).count { it.hasOnClickListeners() })
    }

    @Test
    fun `the texts fit at every size and font scale, and long names take two lines`() {
        val readings = listOf(
            reading(MediaType.IMAGE to media(row(Category.DOCUMENT, 1_023_000_000, 12_345))) to WidgetChoice(MediaType.IMAGE, Category.DOCUMENT),
            reading(MediaType.VIDEO to media(row(Category.TAKES, 950_000_000, 217))) to WidgetChoice(MediaType.VIDEO, Category.TAKES),
            reading(MediaType.IMAGE to media(unfinished = true)) to WidgetChoice(),
            reading(access = false) to WidgetChoice(MediaType.VIDEO, Category.TAKES),
        )
        val sizes = listOf(110, 156, 239, 240, 336).flatMap { width -> listOf(110, 156, 340).map { DpSize(width.dp, it.dp) } }
        for (locale in listOf(Locale.ENGLISH, Locale.ITALIAN)) {
            for (scale in listOf(1f, 1.5f, 2f)) {
                for (night in listOf(false, true)) {
                    for ((reading, choice) in readings) {
                        val shown = reading.categoryFor(choice)
                        for ((size, root) in sizes.zip(inflateWidgets(context, sizes, locale, scale, night) { CategoryContent(shown, GlanceModifier) })) checkTexts(root, shown, "$size, font $scale, $locale")
                    }
                }
            }
        }
    }

    private fun checkTexts(root: View, shown: CategoryOnShow, where: String) {
        for (text in views(root).filterIsInstance<TextView>()) {
            val what = "\"${text.text}\" at $where"
            val lines = text.layout
            assertEquals("$what is cut", 0, lines.getEllipsisCount(lines.lineCount - 1))
            assertEquals("$what is cut", text.text.length, lines.getLineEnd(lines.lineCount - 1))
            assertTrue("$what is on ${lines.lineCount} lines", lines.lineCount <= 2)
            assertTrue("$what is too tall", lines.height <= text.height)
            assertTrue("$what is too wide", (0 until lines.lineCount).all { lines.getLineMax(it) <= text.width })
            assertTrue("$what is broken inside a word", (0 until lines.lineCount - 1).all { text.text[lines.getLineEnd(it) - 1].isWhitespace() })
            var bottom = text.height
            var view: View = text
            while (view !== root) {
                bottom += view.top
                view = view.parent as View
            }
            assertTrue("$what ends at $bottom of ${root.height}", bottom <= root.height)
        }
        if (shown.state is WidgetState.Normal) assertEquals(where, root.width >= 240 * root.resources.displayMetrics.density, texts(root).any { it == "Start" || it == "Inizia" })
    }

    @Test
    fun `a choice this version does not know is the default`() {
        for (choice in listOf(WidgetChoice(), WidgetChoice(MediaType.FILE), WidgetChoice(MediaType.VIDEO, Category.TAKES))) {
            val state = mutablePreferencesOf()
            WidgetChoice(MediaType.AUDIO, Category.SHORT_AUDIO).save(state)
            choice.save(state)
            assertEquals(choice, WidgetChoice.of(state))
        }
        val category = stringPreferencesKey("category")
        assertEquals(WidgetChoice(), WidgetChoice.of(mutablePreferencesOf(stringPreferencesKey("type") to "image", category to "gone")))
    }

    @Test
    fun `each widget keeps its own choice, which goes away with it`() {
        place(7, 8)
        configure(7).use { page ->
            shows("The heaviest")
            compose.onNodeWithText("The heaviest").assertIsSelected()
            compose.onNode(hasScrollAction()).performScrollToNode(hasText("Takes of one moment"))
            var activity: Activity? = null
            page.onActivity { activity = it }
            compose.onNodeWithText("Takes of one moment").performClick()
            waitFor { activity!!.isFinishing }
            assertEquals(Activity.RESULT_OK, page.result.resultCode)
            assertEquals(7, page.result.resultData.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0))
        }
        assertEquals(WidgetChoice(MediaType.VIDEO, Category.TAKES), saved(7))
        assertEquals(WidgetChoice(), saved(8))

        context.sendBroadcast(
            Intent(AppWidgetManager.ACTION_APPWIDGET_DELETED, null, context, CategoryWidgetReceiver::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 7),
        )
        waitFor { saved(7) == WidgetChoice() }
    }

    @Test
    fun `leaving the page without a choice cancels, and it takes only a category widget`() {
        place(7)
        configure(7).use { page ->
            shows("The heaviest")
            compose.onNodeWithContentDescription("Cancel").performClick()
            assertEquals(Activity.RESULT_CANCELED, page.result.resultCode)
            assertEquals(7, page.result.resultData.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0))
        }
        configure(99).use { assertEquals(Activity.RESULT_CANCELED, it.result.resultCode) }
    }

    private fun configure(id: Int) = ActivityScenario.launchActivityForResult<CategoryWidgetActivity>(
        Intent(context, CategoryWidgetActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
    )

    /** The page waits for the saved choice, which is on disk. */
    private fun shows(text: String) = compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty() }

    private fun saved(id: Int) = runBlocking { WidgetChoice.of(getAppWidgetState(context, PreferencesGlanceStateDefinition, GlanceAppWidgetManager(context).getGlanceIdBy(id))) }

    private fun place(vararg ids: Int) {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, WorkConfiguration.Builder().setExecutor(SynchronousExecutor()).build())
        val category = AppWidgetProviderInfo().apply { provider = ComponentName(context, CategoryWidgetReceiver::class.java) }
        for (id in ids) shadowOf(AppWidgetManager.getInstance(context)).addBoundWidget(id, category)
    }

    private fun waitFor(condition: () -> Boolean) {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        assertFalse("timed out", true)
    }

    private fun inflate(shown: CategoryOnShow, size: DpSize, locale: Locale = Locale.ENGLISH, fontScale: Float = 1f, night: Boolean = false): View = inflateWidgets(context, listOf(size), locale, fontScale, night) { CategoryContent(shown, GlanceModifier) }.single()

    private fun texts(view: View) = views(view).filterIsInstance<TextView>().map { it.text.toString() }

    private fun views(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { views(view.getChildAt(it)) } else emptyList()

    private companion object {
        val SMALL = DpSize(156.dp, 156.dp)
        val LARGE = DpSize(336.dp, 156.dp)
    }
}

/** What the launcher shows of [content] at each of [sizes]. One composition draws them all, because starting one is what takes the time. */
@OptIn(ExperimentalGlanceApi::class)
internal fun inflateWidgets(base: Context, sizes: List<DpSize>, locale: Locale, fontScale: Float, night: Boolean, content: @Composable () -> Unit): List<View> {
    val context = base.createConfigurationContext(
        Configuration(base.resources.configuration).apply {
            setLocale(locale)
            this.fontScale = fontScale
            uiMode = if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        },
    )
    val widget = object : GlanceAppWidget() {
        override suspend fun provideGlance(context: Context, id: GlanceId) = provideContent {
            // Glance takes ten children at most.
            Column {
                for (some in sizes.chunked(10)) {
                    Column {
                        for (size in some) CompositionLocalProvider(LocalSize provides size) { Box(GlanceModifier.size(size.width, size.height)) { content() } }
                    }
                }
            }
        }
    }
    val remote = runBlocking { widget.runComposition(context, sizes = listOf(DpSize(500.dp, 9000.dp))).first() }
    val root = FrameLayout(context)
    root.addView(remote.apply(context, root), FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    root.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
    root.layout(0, 0, root.measuredWidth, root.measuredHeight)
    fun widgets(view: View): List<View> = if (view.hasOnClickListeners()) {
        listOf(view)
    } else if (view is ViewGroup) {
        (0 until view.childCount).flatMap { widgets(view.getChildAt(it)) }
    } else {
        emptyList()
    }
    return widgets(root).also { assertEquals(sizes.size, it.size) }
}
