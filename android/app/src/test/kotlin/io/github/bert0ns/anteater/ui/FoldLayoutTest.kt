package io.github.bert0ns.anteater.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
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

/** The open Fold base: detection, remembered panel state, foldable panel, one bottom bar and adaptive columns. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w750dp-h832dp")
class FoldLayoutTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(fontScale: Float = 1f, content: @Composable () -> Unit) {
        RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent { AnteaterTheme(dark = false, content = content) }
    }

    private val Float.asDp get() = with(Density(compose.density.density)) { toDp() }

    private fun assertTargets() {
        val minimum = with(compose.density) { 48.dp.toPx() } - 1f
        val controls = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes()
        assertTrue(controls.isNotEmpty())
        for (control in controls) {
            val bounds = control.touchBoundsInRoot
            assertTrue("${control.config} is ${bounds.width} x ${bounds.height} px", bounds.width >= minimum && bounds.height >= minimum)
        }
    }

    @Test
    fun `open Fold rule includes portrait and landscape Fold and excludes phones in landscape`() {
        // Measured Fold7 sizes (#714)
        assertTrue(isOpenFold(750.dp, 832.dp))
        assertTrue(isOpenFold(832.dp, 750.dp))
        // Closed Fold and phones, portrait and landscape
        assertFalse(isOpenFold(411.dp, 960.dp))
        assertFalse(isOpenFold(960.dp, 411.dp))
        assertFalse(isOpenFold(411.dp, 891.dp))
        assertFalse(isOpenFold(891.dp, 411.dp))
        assertFalse(isOpenFold(360.dp, 640.dp))
        assertFalse(isOpenFold(640.dp, 360.dp))
    }

    @Test
    fun `adaptive columns match the redesign table with no gutter at the crease`() {
        // Portrait open (750 - 300 = 450), large text open (750 - 320 = 430), folded (750 - 72 = 678)
        assertEquals(3, adaptiveColumns(450.dp))
        assertEquals(3, adaptiveColumns(430.dp))
        assertEquals(4, adaptiveColumns(678.dp))
        // Landscape open (832 - 300 = 532), folded (832 - 72 = 760)
        assertEquals(3, adaptiveColumns(532.dp))
        assertEquals(5, adaptiveColumns(760.dp))
        // Closed Fold and small phone
        assertEquals(3, adaptiveColumns(411.dp))
        assertEquals(3, adaptiveColumns(360.dp))
    }

    @Test
    fun `panel setting remembers the folded state`() {
        val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("fold_test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val setting = PanelSetting(prefs)
        assertFalse(setting.folded)
        setting.folded = true
        assertTrue(PanelSetting(prefs).folded)
        setting.folded = false
        assertFalse(PanelSetting(prefs).folded)
    }

    @Test
    fun `panel is 300 dp open, 72 dp folded, and keeps icon, thumbnail and foot button in place`() {
        var folded by mutableStateOf(false)
        var targetWidth by mutableStateOf(Dp.Unspecified)
        show {
            FoldSplit(
                folded = folded,
                onToggleFold = { folded = !folded },
                panelHeader = { Text("2.8 GB") },
                panelRows = { isFolded, alpha ->
                    Column {
                        FoldPanelRow(
                            selected = true,
                            folded = isFolded,
                            openAlpha = alpha,
                            leading = { Box(Modifier.size(48.dp).background(Color.Gray)) },
                            title = "Blurry",
                            subtitle = "128 photos",
                            spokenDescription = "Blurry, 128 photos, selected",
                            onClick = {},
                        )
                    }
                },
                panelFoot = { isFolded, alpha ->
                    FoldPanelFoot(
                        folded = isFolded,
                        openAlpha = alpha,
                        button = { IconButton(onClick = {}) { Icon(Icons.Filled.Refresh, "Scan") } },
                        content = { Text("today, 03:12") },
                    )
                },
                detail = {
                    targetWidth = LocalDetailTargetWidth.current
                    Text("Detail")
                },
            )
        }

        val openPanel = compose.onNodeWithTag("foldPanel").fetchSemanticsNode()
        assertEquals(300f, openPanel.size.width.toFloat().asDp.value, 1f)
        assertEquals("List", openPanel.config.getOrNull(SemanticsProperties.PaneTitle))
        assertEquals("Details", compose.onNodeWithTag("foldDetail").fetchSemanticsNode().config.getOrNull(SemanticsProperties.PaneTitle))
        assertEquals(450f, targetWidth.value, 1f)

        val toggleOpenX = compose.onNodeWithTag("foldToggle").fetchSemanticsNode().boundsInRoot.left
        val rowLeadingOpenX = compose.onNodeWithTag("foldRowLeading", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.left
        val footButtonOpenX = compose.onNodeWithTag("foldFootButton").fetchSemanticsNode().boundsInRoot.left
        assertEquals(toggleOpenX, rowLeadingOpenX, 1f)
        assertEquals(toggleOpenX, footButtonOpenX, 1f)
        assertTargets()

        compose.onNodeWithContentDescription("Fold the list").performClick()
        compose.waitForIdle()

        val foldedPanel = compose.onNodeWithTag("foldPanel").fetchSemanticsNode()
        assertEquals(72f, foldedPanel.size.width.toFloat().asDp.value, 1f)
        assertEquals(678f, targetWidth.value, 1f)
        assertEquals(toggleOpenX, compose.onNodeWithTag("foldToggle").fetchSemanticsNode().boundsInRoot.left, 1f)
        assertEquals(rowLeadingOpenX, compose.onNodeWithTag("foldRowLeading", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.left, 1f)
        assertEquals(footButtonOpenX, compose.onNodeWithTag("foldFootButton").fetchSemanticsNode().boundsInRoot.left, 1f)
        compose.onNodeWithContentDescription("Unfold the list").assertExists()
        assertTargets()
    }

    @Test
    fun `panel widens to 320 dp with large text and still folds to 72 dp`() {
        var folded by mutableStateOf(false)
        show(fontScale = 1.5f) {
            FoldSplit(
                folded = folded,
                onToggleFold = { folded = !folded },
                panelHeader = { Text("2.8 GB") },
                panelRows = { _, _ -> },
                detail = { Text("Detail") },
            )
        }
        assertEquals(320f, compose.onNodeWithTag("foldPanel").fetchSemanticsNode().size.width.toFloat().asDp.value, 1f)
        compose.onNodeWithContentDescription("Fold the list").performClick()
        compose.waitForIdle()
        assertEquals(72f, compose.onNodeWithTag("foldPanel").fetchSemanticsNode().size.width.toFloat().asDp.value, 1f)
        assertTargets()
    }

    @Test
    fun `reduced motion crossfades the panel without getting stuck`() {
        var folded by mutableStateOf(false)
        show {
            FoldSplit(
                folded = folded,
                onToggleFold = { folded = !folded },
                reducedMotion = true,
                panelHeader = { Text("2.8 GB") },
                panelRows = { _, _ -> },
                detail = { Text("Detail") },
            )
        }
        assertEquals(300f, compose.onNodeWithTag("foldPanel").fetchSemanticsNode().size.width.toFloat().asDp.value, 1f)
        compose.onNodeWithContentDescription("Fold the list").performClick()
        compose.waitForIdle()
        assertEquals(72f, compose.onNodeWithTag("foldPanel").fetchSemanticsNode().size.width.toFloat().asDp.value, 1f)
        compose.onNodeWithContentDescription("Unfold the list").assertExists()
    }

    @Test
    fun `bottom bar holds destinations on the left and page actions on the right without moving destinations`() {
        var showActions by mutableStateOf(true)
        var selected by mutableIntStateOf(0)
        show {
            val destinations = listOf(
                FoldDestination("Clean", Destination.Clean.icon, selected == 0) { selected = 0 },
                FoldDestination("Compress", Destination.Compress.icon, selected == 1) { selected = 1 },
                FoldDestination("Settings", Icons.Filled.Settings, selected == 2) { selected = 2 },
            )
            FoldScaffold(destinations) {
                Column(Modifier.fillMaxSize()) {
                    Text("Page")
                    if (showActions) {
                        ActionBar(
                            listOf(
                                PageAction("Trash 45, keep 3", bin = true) {},
                                PageAction("Skip", ActionStyle.OTHER) {},
                            ),
                        )
                    }
                }
            }
        }

        val bar = compose.onNodeWithTag("foldBottomBar").fetchSemanticsNode()
        assertEquals("Navigation", bar.config.getOrNull(SemanticsProperties.PaneTitle))
        val destsBefore = compose.onAllNodesWithTag("foldDestination").fetchSemanticsNodes().map { it.boundsInRoot }
        assertEquals(3, destsBefore.size)
        destsBefore.forEach { assertEquals(75f, it.width.asDp.value, 1f) }
        compose.onNodeWithText("Trash 45, keep 3").assertIsDisplayed()
        compose.onNodeWithText("Skip").assertIsDisplayed()
        assertTargets()

        showActions = false
        compose.waitForIdle()
        val destsAfter = compose.onAllNodesWithTag("foldDestination").fetchSemanticsNodes().map { it.boundsInRoot }
        assertEquals(destsBefore, destsAfter)

        compose.onNodeWithText("Settings").performClick()
        assertEquals(2, selected)
        compose.onNodeWithText("Settings").assertIsSelected()
    }

    @Test
    fun `destinations widen to 80 dp with large text and keep 48 dp targets`() {
        show(fontScale = 1.5f) {
            FoldBottomBar(
                destinations = listOf(
                    FoldDestination("Clean", Destination.Clean.icon, true) {},
                    FoldDestination("Compress", Destination.Compress.icon, false) {},
                    FoldDestination("Trash", Icons.Filled.Delete, false) {},
                    FoldDestination("Settings", Icons.Filled.Settings, false) {},
                ),
                actions = listOf(
                    PageAction("Trash 45, keep 3", bin = true) {},
                    PageAction("Skip", ActionStyle.OTHER) {},
                ),
            )
        }
        val dests = compose.onAllNodesWithTag("foldDestination").fetchSemanticsNodes()
        assertEquals(4, dests.size)
        dests.forEach { assertEquals(80f, it.size.width.toFloat().asDp.value, 1f) }
        assertTargets()
    }

    @Test
    fun `opening and closing the Fold keeps in-page state when using movable content`() {
        var openFold by mutableStateOf(false)
        show {
            val page = remember {
                movableContentOf {
                    var count by remember { mutableIntStateOf(0) }
                    Button(onClick = { count++ }) { Text("Count: $count") }
                }
            }
            if (openFold) {
                FoldScaffold(listOf(FoldDestination("Clean", Destination.Clean.icon, true) {})) { page() }
            } else {
                Box(Modifier.fillMaxSize()) { page() }
            }
        }
        compose.onNodeWithText("Count: 0").performClick()
        compose.onNodeWithText("Count: 1").assertExists()

        openFold = true
        compose.waitForIdle()
        compose.onNodeWithText("Count: 1").assertExists()

        openFold = false
        compose.waitForIdle()
        compose.onNodeWithText("Count: 1").assertExists()
    }
}
