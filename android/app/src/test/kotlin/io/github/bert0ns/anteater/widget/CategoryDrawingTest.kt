package io.github.bert0ns.anteater.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.drawable.toBitmap
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.ui.CleanTab
import io.github.bert0ns.anteater.ui.DarkPalette
import io.github.bert0ns.anteater.ui.LightPalette
import io.github.bert0ns.anteater.ui.detectorCategories
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class CategoryDrawingTest {
    private val light = themed(Configuration.UI_MODE_NIGHT_NO)
    private val dark = themed(Configuration.UI_MODE_NIGHT_YES)

    @Test
    fun `every category Clean can list has a drawing of its own that follows the theme`() {
        val pairs = CleanTab.entries.flatMap { tab -> tab.detectorCategories.map { it to tab.mediaType } }
        assertEquals(Category.entries.toSet(), pairs.map { it.first }.toSet())
        for ((category, type) in pairs) {
            val drawing = categoryDrawing(category, type)
            val (day, night) = listOf(light, dark).map { checkNotNull(it.getDrawable(drawing)).toBitmap() }
            val empty = Bitmap.createBitmap(day.width, day.height, Bitmap.Config.ARGB_8888)
            assertFalse("$category of $type is empty", day.sameAs(empty) || night.sameAs(empty))
            assertFalse("$category of $type looks the same in the dark", day.sameAs(night))
        }
        // Photos and videos share theirs. Audio and files have no picture to show.
        assertEquals(Category.entries.size + 2, pairs.map { (category, type) -> categoryDrawing(category, type) }.toSet().size)
        assertEquals(categoryDrawing(Category.EXACT_DUPLICATE, MediaType.IMAGE), categoryDrawing(Category.EXACT_DUPLICATE, MediaType.VIDEO))
    }

    @Test
    fun `the drawings use the colors of the app`() {
        for ((theme, palette) in listOf(light to LightPalette, dark to DarkPalette)) {
            assertEquals(palette.bg.toArgb(), theme.getColor(R.color.widget_drawing_bg))
            assertEquals(palette.text.toArgb(), theme.getColor(R.color.widget_drawing_text))
            assertEquals(palette.red.toArgb(), theme.getColor(R.color.widget_drawing_red))
            assertEquals(palette.keep.toArgb(), theme.getColor(R.color.widget_drawing_keep))
            assertEquals(palette.keepc.toArgb(), theme.getColor(R.color.widget_drawing_keepc))
            assertEquals(palette.onkeepc.toArgb(), theme.getColor(R.color.widget_drawing_onkeepc))
        }
    }

    private fun themed(night: Int): Context {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return context.createConfigurationContext(Configuration(context.resources.configuration).apply { uiMode = night })
    }
}
