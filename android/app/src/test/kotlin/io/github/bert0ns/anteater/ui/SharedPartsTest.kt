package io.github.bert0ns.anteater.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The shared parts of the redesign: tabs with a size, the action bar and the chip with a menu. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // real text widths, so the layouts have something to fit
@Config(sdk = [36], qualifiers = "w750dp-h832dp")
class SharedPartsTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(fontScale: Float = 1f, content: @Composable () -> Unit) {
        RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent { AnteaterTheme(dark = false, content = content) }
    }

    private val Float.asDp get() = with(Density(compose.density.density)) { toDp() }

    private fun widthOf(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.width.asDp

    private fun assertTargets() {
        val minimum = with(compose.density) { 48.dp.toPx() } - 1f // layout rounds to whole pixels
        val controls = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes()
        assertTrue(controls.isNotEmpty())
        for (control in controls) {
            val bounds = control.touchBoundsInRoot
            assertTrue("${control.config} is ${bounds.width} x ${bounds.height} px", bounds.width >= minimum && bounds.height >= minimum)
        }
    }

    private val tabs = listOf(SizeTab("Photos", "2.8 GB"), SizeTab("Videos", "to scan"), SizeTab("Audio", "30 MB"), SizeTab("Files", "all done", done = true))

    private fun tabWidths(): List<Dp> = compose.onAllNodesWithTag("sizeTab").fetchSemanticsNodes().map { it.size.width.toFloat().asDp }

    @Test
    fun `tabs share the width equally, say their size and are targets of 48 dp`() {
        var selected by mutableIntStateOf(0)
        show { SizeTabs(tabs, selected, { selected = it }, Modifier.width(411.dp)) }
        val widths = tabWidths()
        assertEquals(4, widths.size)
        widths.forEach { assertEquals(((411 - 32) / 4f), it.value, 1f) }
        compose.onNodeWithText("Videos").performClick()
        assertEquals(1, selected)
        compose.onNodeWithText("Videos").assertIsSelected()
        assertEquals(listOf("Videos", "to scan"), compose.onNodeWithText("Videos").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.map { it.text })
        assertTargets()
    }

    @Test
    fun `tabs too wide for their row keep their text and scroll instead of being cut`() {
        show(fontScale = 2f) { SizeTabs(tabs, 0, {}, Modifier.width(300.dp)) }
        assertTrue(tabWidths().sumOf { it.value.toDouble() } > 268)
        assertTargets()
    }

    @Test
    fun `tabs that scroll open with the selected one on screen`() {
        show(fontScale = 2f) { SizeTabs(tabs, 3, {}, Modifier.width(300.dp)) }
        compose.onNodeWithText("Files").assertIsDisplayed()
    }

    // The narrow panel of the open Fold, with a long label beside a short one. Touch bounds are padded to 48 dp by
    // Compose, so this reads the laid out width.
    private val panelTabs = listOf(SizeTab("Foto", "2,8 GB"), SizeTab("Video", "da scansionare"), SizeTab("Audio", "a posto", done = true), SizeTab("File", "9 GB"))

    private fun assertTabsAtLeast48(fontScale: Float) {
        show(fontScale) { SizeTabs(panelTabs, 0, {}, Modifier.width(300.dp)) }
        val widths = tabWidths()
        assertTrue("$widths", widths.all { it >= 47.5.dp })
    }

    @Test
    fun `a short tab beside a long one is still 48 dp wide`() = assertTabsAtLeast48(1f)

    @Test
    fun `a short tab beside a long one is still 48 dp wide at font scale 1,15`() = assertTabsAtLeast48(1.15f)

    @Test
    fun `the panel's tabs all fit at font scale 1,5, a long label on two lines`() {
        show(fontScale = 1.5f) { SizeTabs(listOf(SizeTab("Foto", "3,0 GB"), SizeTab("Video", "da scansionare"), SizeTab("Audio", "? GB"), SizeTab("File", "? GB")), 1, {}, Modifier.width(PANEL_OPEN_LARGE_WIDTH)) }
        val widths = tabWidths()
        assertTrue("$widths", widths.sumOf { it.value.toDouble() } <= 288.5)
    }

    @Test
    fun `a tab with a spoken text says that and not its two lines`() {
        show { SizeTabs(listOf(SizeTab("Photos", "2.8 GB", spoken = "Photos, 2.8 GB to free")), 0, {}) }
        val node = compose.onNodeWithContentDescription("Photos, 2.8 GB to free").fetchSemanticsNode()
        assertEquals(null, node.config.getOrNull(SemanticsProperties.Text))
    }

    private fun actions(onMain: () -> Unit = {}, onOther: () -> Unit = {}) = listOf(
        PageAction("Trash 45, keep 3", bin = true, onClick = onMain),
        PageAction("Skip", ActionStyle.OTHER, onClick = onOther),
    )

    @Test
    fun `the action bar gives the first action the room the other leaves`() {
        val done = mutableListOf<String>()
        show { ActionBar(actions({ done += "main" }, { done += "other" }), Modifier.width(411.dp)) }
        assertTrue(widthOf("Trash 45, keep 3") > widthOf("Skip") * 2)
        compose.onNodeWithText("Trash 45, keep 3").performClick()
        compose.onNodeWithText("Skip").performClick()
        assertEquals(listOf("main", "other"), done)
        assertTargets()
    }

    @Test
    fun `in the Fold's bar the first action is 248 dp wide and the second 96`() {
        show { FoldActions(actions(), Modifier.width(450.dp)) }
        assertEquals(248f, widthOf("Trash 45, keep 3").value, 1f)
        assertEquals(96f, widthOf("Skip").value, 1f)
        assertTargets()
    }

    @Test
    fun `in the Fold's bar one action alone is 352 dp wide`() {
        show { FoldActions(listOf(PageAction("Restore 41") {}), Modifier.width(450.dp)) }
        assertEquals(352f, widthOf("Restore 41").value, 1f)
    }

    @Test
    fun `with large text the Fold's bar gives up its fixed widths and both actions stay on screen`() {
        show(fontScale = 1.5f) { FoldActions(actions(), Modifier.width(430.dp)) }
        val main = compose.onNodeWithText("Trash 45, keep 3").fetchSemanticsNode().boundsInRoot
        val other = compose.onNodeWithText("Skip").fetchSemanticsNode().boundsInRoot
        assertTrue(main.right <= other.left)
        assertTrue(other.right.asDp <= 430.dp)
        assertTargets()
    }

    private fun boundsOf(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot

    @Test
    fun `with large text the action bar stacks its actions at full width`() {
        show(fontScale = 1.5f) { ActionBar(actions(), Modifier.width(360.dp)) }
        val main = boundsOf("Trash 45, keep 3")
        val other = boundsOf("Skip")
        assertTrue("$main $other", main.bottom <= other.top)
        assertEquals(360f - 32f, main.width.asDp.value, 1f)
        assertEquals(360f - 32f, other.width.asDp.value, 1f)
        assertTargets()
    }

    // The pairs of two wide buttons in the drawings, with their labels and widths.
    private val wide = mapOf(
        "selection" to listOf(
            PageAction("Comprimi 2 di 3", ActionStyle.KEEP, detail = "risparmi circa 3,8 GB") {},
            PageAction("Cestina 3", ActionStyle.DELETE, detail = "6,3 GB", bin = true, foldWidth = 160.dp) {},
        ),
        "trash" to listOf(
            PageAction("Ripristina 41", foldWidth = 210.dp) {},
            PageAction("Elimina 41", ActionStyle.OTHER, foldWidth = 160.dp) {},
        ),
        "compress" to listOf(
            PageAction("Comprimi 3 foto") {},
            PageAction("Programma", ActionStyle.OTHER, foldWidth = 160.dp) {},
        ),
    )

    /** Every pair stays side by side inside the right half of the bar, with no text cut and no button squeezed. */
    private fun assertWidePairsFit(fontScale: Float) {
        var pair by mutableStateOf("selection")
        show(fontScale) { FoldActions(wide.getValue(pair), Modifier.width(450.dp)) }
        for ((name, actions) in wide) {
            pair = name
            compose.waitForIdle()
            val (first, second) = actions.map { boundsOf(it.text) }
            val sizes = "$name at $fontScale: ${first.width.asDp} and ${second.width.asDp}"
            assertTrue(sizes, first.right <= second.left)
            assertTrue(sizes, first.left >= 0f && second.right.asDp <= 450.5.dp)
            assertTrue(sizes, first.width.asDp >= 140.dp && second.width.asDp >= 96.dp)
            for (text in actions.flatMap { listOfNotNull(it.text, it.detail) }) assertNotCut(text)
            assertTargets()
        }
    }

    private fun assertNotCut(text: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        // Not hasVisualOverflow: the layout read here keeps the width offered to the text, not the one it took.
        val layout = layouts.single()
        val cut = (0 until layout.lineCount).any { layout.isLineEllipsized(it) || layout.getLineRight(it) - layout.getLineLeft(it) > layout.size.width + 1 }
        assertFalse("$text is cut", cut || layout.didOverflowHeight)
    }

    @Test
    fun `in the Fold's bar two wide actions fit at font scale 1,15`() = assertWidePairsFit(1.15f)

    @Test
    fun `in the Fold's bar two wide actions fit at font scale 1,3`() = assertWidePairsFit(1.3f)

    @Test
    fun `in the Fold's bar two wide actions fit at font scale 1,5`() = assertWidePairsFit(1.5f)

    private val options = listOf(FilterOption("All", "3 GB"), FilterOption("Voice notes", "1.1 GB"))

    @Test
    fun `the chip opens a menu with the sizes, and says when a filter is on`() {
        var selected by mutableIntStateOf(0)
        show { FilterMenuChip(options, selected, { selected = it }, Modifier.fillMaxSize()) }
        compose.onNodeWithContentDescription("Filter: All, 3 GB").assertExists()
        assertTargets()
        compose.onNodeWithContentDescription("Filter: All, 3 GB").performClick()
        compose.onNodeWithText("1.1 GB").assertExists()
        assertTargets()
        compose.onNodeWithText("Voice notes").performClick()
        assertEquals(1, selected)
        compose.onNodeWithContentDescription("Filter: Voice notes, 1.1 GB, on").assertExists()
    }
}
