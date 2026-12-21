package io.github.bert0ns.anteater.ui

import android.graphics.Bitmap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfPageTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a page is read on its own, not as part of the tap that holds it`() {
        compose.setContent {
            Column(Modifier.clickable {}) { PdfPage(1, 12, 0.5f, Bitmap.createBitmap(10, 20, Bitmap.Config.ARGB_8888)) }
        }

        compose.onNodeWithContentDescription("Page 2 of 12").assertHasNoClickAction()
    }
}
