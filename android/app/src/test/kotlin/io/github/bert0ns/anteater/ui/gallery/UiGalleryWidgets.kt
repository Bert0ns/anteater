package io.github.bert0ns.anteater.ui.gallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceModifier
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.ui.CleanTab
import io.github.bert0ns.anteater.widget.CategoryContent
import io.github.bert0ns.anteater.widget.CategoryOnShow
import io.github.bert0ns.anteater.widget.NestWidgetContent
import io.github.bert0ns.anteater.widget.StartContent
import io.github.bert0ns.anteater.widget.StartOnShow
import io.github.bert0ns.anteater.widget.TotalWidget
import io.github.bert0ns.anteater.widget.TotalWidgetContent
import io.github.bert0ns.anteater.widget.WidgetChoice
import io.github.bert0ns.anteater.widget.WidgetState
import io.github.bert0ns.anteater.widget.inflateWidgetBatch
import io.github.bert0ns.anteater.widget.previewCategory
import io.github.bert0ns.anteater.widget.previewFigures
import org.junit.AfterClass
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Locale

/**
 * Renders every home screen widget across states, sizes (2x2, 4x2, 5x4 and open Fold), themes, languages and font scales.
 * Runs with `-PuiGallery` alongside [UiGallery] and writes into the same output folder and `index.md`.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xhdpi", application = AnteaterApp::class)
class UiGalleryWidgets(private val widgetId: String) {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun render() {
        val dir = outputDir
        assumeTrue("set -PuiGallery to write the gallery", dir != null)
        val widget = widgets.single { it.id == widgetId }
        val out = checkNotNull(dir).also { it.mkdirs() }
        val meta = File(out, ".meta").also { it.mkdirs() }
        for (locale in listOf(Locale.ENGLISH, Locale.ITALIAN)) {
            val lang = locale.language
            for (night in listOf(false, true)) {
                val theme = if (night) "dark" else "light"
                for (scale in listOf(1f, 1.5f)) {
                    val font = if (scale == 1f) "font1" else "font15"
                    for ((stateId, state) in allStates) {
                        val items: List<Pair<DpSize, @Composable () -> Unit>> = SIZES.map { (_, dpSize) ->
                            dpSize to { widget.content(state, dpSize) }
                        }
                        val views = inflateWidgetBatch(context, items, locale, scale, night)
                        for ((index, view) in views.withIndex()) {
                            val sizeName = SIZES[index].first
                            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                            view.draw(Canvas(bitmap))
                            val fileName = "widget-${widget.id}-${stateId}_${sizeName}_${lang}_${theme}_$font.png"
                            File(out, fileName).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                            File(meta, "$fileName.txt").writeText("$fileName\t${widget.title}, $stateId ($sizeName, $lang, $theme, $font)\t${widget.canDo}\n")
                        }
                    }
                }
            }
        }
    }

    private data class WidgetGalleryKind(
        val id: String,
        val title: String,
        val canDo: String,
        val content: @Composable (WidgetState, DpSize) -> Unit,
    )

    companion object {
        private val outputDir = System.getProperty("anteater.gallery.dir")?.let(::File)

        private val SIZES = listOf(
            "2x2" to DpSize(156.dp, 156.dp),
            "4x2" to DpSize(336.dp, 156.dp),
            "4x3" to DpSize(336.dp, 224.dp),
            "5x4" to DpSize(420.dp, 320.dp),
            "fold" to DpSize(680.dp, 430.dp),
        )

        private val allStates: List<Pair<String, WidgetState>> = listOf(
            "normal" to WidgetState.Normal(previewFigures()),
            "no-access" to WidgetState.NoAccess,
            "to-scan" to WidgetState.NeverScanned(TotalWidget.ALL_TYPES),
            "videos-to-scan" to WidgetState.NeverScanned(setOf(MediaType.VIDEO)),
            "scan-unfinished" to WidgetState.ScanNotFinished(setOf(MediaType.IMAGE)),
            "all-done" to WidgetState.NothingLeft,
            "computing" to WidgetState.Computing,
        )

        private fun categoryShown(state: WidgetState): CategoryOnShow = when (state) {
            is WidgetState.Normal -> previewCategory()
            is WidgetState.NeverScanned if state.types == setOf(MediaType.VIDEO) -> CategoryOnShow(state, WidgetChoice(), CleanTab.VIDEOS)
            else -> CategoryOnShow(state, WidgetChoice(MediaType.IMAGE, Category.NEAR_DUPLICATE), CleanTab.PHOTOS)
        }

        private fun startShown(state: WidgetState): StartOnShow {
            val tab = if (state is WidgetState.NeverScanned && state.types == setOf(MediaType.VIDEO)) CleanTab.VIDEOS else CleanTab.PHOTOS
            return StartOnShow(state, null, tab, (state as? WidgetState.Normal)?.figures?.get(tab.mediaType))
        }

        /** Every widget rendered by the gallery. Add one entry here for a new widget. */
        private val widgets: List<WidgetGalleryKind> = listOf(
            WidgetGalleryKind(
                id = "total",
                title = "Total widget",
                canDo = "Tap to open Clean on the heaviest tab.",
            ) { state, size -> TotalWidgetContent(state, size) },
            WidgetGalleryKind(
                id = "category",
                title = "Category widget",
                canDo = "Tap to open the category in Clean.",
            ) { state, _ -> CategoryContent(categoryShown(state), GlanceModifier) },
            WidgetGalleryKind(
                id = "nest",
                title = "Nest widget",
                canDo = "Tap a bubble to open its category, or elsewhere to open the tab.",
            ) { state, size -> NestWidgetContent(state, CleanTab.PHOTOS, size) },
            WidgetGalleryKind(
                id = "start",
                title = "Where to start widget",
                canDo = "Tap a row to open its category, Start to open the first, or elsewhere to open the tab.",
            ) { state, _ -> StartContent(startShown(state), GlanceModifier) },
        )

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun params(): List<Array<Any>> = widgets.map { arrayOf(it.id) }

        @AfterClass
        @JvmStatic
        fun writeIndex() = UiGallery.writeIndex()
    }
}
