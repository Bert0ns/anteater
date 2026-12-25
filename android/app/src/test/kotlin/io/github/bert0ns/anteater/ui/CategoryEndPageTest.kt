package io.github.bert0ns.anteater.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.review.CategorySummary
import io.github.bert0ns.anteater.trash.TrashedImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-w411dp-h891dp")
class CategoryEndPageTest {
    @get:Rule
    val compose = createComposeRule()

    private val until = Instant.parse("2027-01-23T12:00:00Z")
    private val trashed = (1..2).map {
        TrashedImage(MediaRef("/sdcard/DCIM/img$it.jpg", 1_000_000, 0), until, File("/sdcard/.anteater-trash/$it/img$it.jpg"), until)
    }
    private val end = CategoryEnd(
        trashed,
        kept = 1,
        left = 0,
        next = NextCategory(CategorySummary(Category.SCREENSHOT, 3, hasDetector = true, bytes = 3_000_000), emptyList()),
        typeDone = null,
        other = null,
        until = until,
    )

    private val done = mutableListOf<String>()

    private fun show(end: CategoryEnd = this.end, settled: Boolean = true, loading: Boolean = false, toReview: Boolean = false) {
        compose.setContent {
            CategoryEndPage(
                end,
                Category.BLURRY,
                MediaType.IMAGE,
                toReview,
                settled,
                loading,
                pageTurn = 1,
                focusedTurn = mutableIntStateOf(0),
                footerHeight = 72.dp,
                snackbar = SnackbarHostState(),
                onBack = { done += "back" },
                onUndo = { done += "undo" },
                onNext = { done += "next $it" },
                onLeave = { done += "leave $it" },
                onReviewAgain = { done += "review" },
            )
        }
    }

    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    @Test
    fun `the page says what went to the trash and offers Undo and the next category`() {
        show()

        compose.onNodeWithText("You're done with Blurry").assertIsDisplayed()
        compose.onNodeWithText("2.0 MB").assertIsDisplayed()
        compose.onNodeWithText("in the trash, with 2 photos. You kept 1.").assertIsDisplayed()
        tap("Undo and put back the 2 photos")
        tap("Go to Screenshots")

        assertEquals(listOf("undo", "next SCREENSHOT"), done)
    }

    @Test
    fun `nothing can be tapped where the Trash button was`() {
        show()

        compose.onNode(hasClickAction() and hasAnyAncestor(hasTestTag("end-footer"))).assertDoesNotExist()
        assertTrue(compose.onNodeWithTag("end-footer").getUnclippedBoundsInRoot().height >= 72.dp)
    }

    @Test
    fun `a tap right after a confirmation is ignored`() {
        show(settled = false)

        tap("Undo and put back the 2 photos")
        tap("Go to Screenshots")

        assertEquals(emptyList<String>(), done)
    }

    @Test
    fun `Undo is off while a change runs, so a double tap acts once`() {
        show(loading = true)

        compose.onNodeWithText("Undo and put back the 2 photos").assertIsNotEnabled()
    }

    @Test
    fun `at the end of a type it lists the categories and goes back to Clean or on to another type`() {
        show(
            end.copy(
                next = null,
                typeDone = listOf(CategorySummary(Category.BLURRY, 2, hasDetector = true, bytes = 2_000_000)),
                other = OtherType(CleanTab.VIDEOS, 5_000_000),
            ),
        )

        compose.onNodeWithText("You're done with the photos").assertIsDisplayed()
        tap("Undo Blurry, 2 photos")
        tap("Back to Clean")
        tap("Go to the videos, 5.0 MB")

        assertEquals(listOf("undo", "leave PHOTOS", "leave VIDEOS"), done)
    }

    @Test
    fun `after an Undo that left files in the trash it offers the review and Clean`() {
        show(toReview = true)

        tap("Review the category")
        tap("Back to Clean")

        assertEquals(listOf("review", "leave PHOTOS"), done)
    }
}
