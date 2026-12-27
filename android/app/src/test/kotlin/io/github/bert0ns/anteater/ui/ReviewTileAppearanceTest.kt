package io.github.bert0ns.anteater.ui

import android.content.Context
import android.graphics.Color
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.review.ReviewGroup
import io.github.bert0ns.anteater.review.ReviewItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xhdpi")
class ReviewTileAppearanceTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun `single photo keeps brightness and shows a red border`() = checkTile(MediaType.IMAGE, false)

    @Test fun `grouped photo keeps brightness and shows a red border`() = checkTile(MediaType.IMAGE, true)

    @Test fun `single video keeps brightness and shows a red border`() = checkTile(MediaType.VIDEO, false)

    @Test fun `grouped video keeps brightness and shows a red border`() = checkTile(MediaType.VIDEO, true)

    private fun checkTile(type: MediaType, grouped: Boolean) {
        val item = MediaRef("/missing/${type.name}-$grouped.jpg", 1_000, 0, type)
        val page = listOf(ReviewGroup(item.path, listOf(ReviewItem(item, suggestTrash = true, isCandidate = true, unreadable = type == MediaType.VIDEO))))
        compose.setContent {
            var marked by remember { mutableStateOf(true) }
            AnteaterTheme(dark = false) {
                CategoryScreen(page, 1, if (marked) setOf(item.path) else emptySet(), grouped, { marked = !marked }, { _, _ -> }, {}, mediaType = type)
            }
        }
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tile = compose.onNode(hasContentDescription(context.getString(if (type == MediaType.VIDEO) R.string.selected_for_trash_other else R.string.selected_for_trash), substring = true))
        val marked = tile.captureToImage().asAndroidBitmap()
        tile.performClick()
        val kept = compose.onNode(hasContentDescription(context.getString(if (type == MediaType.VIDEO) R.string.kept_other else R.string.kept), substring = true)).captureToImage().asAndroidBitmap()
        val y = marked.height / 2
        assertEquals("image brightness for $type grouped=$grouped", kept.getPixel(marked.width / 2, y), marked.getPixel(marked.width / 2, y))
        val edge = marked.getPixel(1, y)
        assertTrue("red border for $type grouped=$grouped", Color.red(edge) > Color.green(edge) * 1.5 && Color.red(edge) > Color.blue(edge) * 1.5)
    }
}
