package io.github.bert0ns.anteater.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.index.StorageItem
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.DayOfWeek

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GridColumnsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun nextGridColumnsCycles43214() {
        assertEquals(3, nextGridColumns(4))
        assertEquals(2, nextGridColumns(3))
        assertEquals(1, nextGridColumns(2))
        assertEquals(4, nextGridColumns(1))
        assertEquals(4, nextGridColumns(0))
        assertEquals(4, nextGridColumns(99))
    }

    @Test
    fun gridColumnsIconMatchesColumnCount() {
        val icons = (1..4).map { gridColumnsIcon(it) }
        assertEquals(listOf("GridColumns1", "GridColumns2", "GridColumns3", "GridColumns4"), icons.map { it.name })
        // Each icon has a distinct vector path matching its square count.
        assertEquals(4, icons.toSet().size)
        assertNotEquals(icons[0], icons[3])
    }

    @Test
    fun settingPersistsSeparatelyForPhoneAndOpenFold() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("grid_columns_test_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val first = GridColumnsSetting(prefs)
        assertNull(first.columns(openFold = false))
        assertNull(first.columns(openFold = true))

        first.setColumns(openFold = false, count = 2)
        first.setColumns(openFold = true, count = 1)

        val reloaded = GridColumnsSetting(prefs)
        assertEquals(2, reloaded.columns(openFold = false))
        assertEquals(1, reloaded.columns(openFold = true))

        // Changing phone does not affect open Fold and vice versa.
        reloaded.setColumns(openFold = false, count = 4)
        assertEquals(4, reloaded.columns(openFold = false))
        assertEquals(1, reloaded.columns(openFold = true))

        // Out-of-range values are clamped.
        reloaded.setColumns(openFold = true, count = 10)
        assertEquals(MAX_GRID_COLUMNS, reloaded.columns(openFold = true))
        reloaded.setColumns(openFold = true, count = 0)
        assertEquals(MIN_GRID_COLUMNS, reloaded.columns(openFold = true))
    }

    @Test
    fun buttonCyclesAndUpdatesTalkBackDescriptionAndPersistence() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("grid_columns_ui_test_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val setting = GridColumnsSetting(prefs)
        setting.setColumns(openFold = false, count = 4)
        setting.setColumns(openFold = true, count = 2)

        val state = GridColumnsState(
            phoneInitial = setting.columns(openFold = false),
            openFoldInitial = setting.columns(openFold = true),
            onPersist = { openFold, count -> setting.setColumns(openFold, count) },
        )

        compose.setContent {
            AnteaterTheme {
                CompositionLocalProvider(LocalGridColumns provides state) {
                    val gridColumns = LocalGridColumns.current
                    val columns = gridColumns.columns(openFold = false) ?: DEFAULT_PHONE_GRID_COLUMNS
                    GridColumnsButton(columns) { gridColumns.cycle(openFold = false) }
                }
            }
        }

        val button = compose.onNodeWithTag("grid-columns-button")
        button.assertIsDisplayed()
        button.assertContentDescriptionEquals("4 columns per row, switch to 3")

        button.performClick()
        button.assertContentDescriptionEquals("3 columns per row, switch to 2")
        assertEquals(3, setting.columns(openFold = false))
        assertEquals(2, setting.columns(openFold = true))

        button.performClick()
        button.assertContentDescriptionEquals("2 columns per row, switch to 1")
        assertEquals(2, setting.columns(openFold = false))

        button.performClick()
        button.assertContentDescriptionEquals("1 column per row, switch to 4")
        assertEquals(1, setting.columns(openFold = false))

        button.performClick()
        button.assertContentDescriptionEquals("4 columns per row, switch to 3")
        assertEquals(4, setting.columns(openFold = false))
        assertEquals(2, setting.columns(openFold = true))
    }

    @Test
    fun storageScreenShowsButtonOnMediaTabsOnly() {
        var tab by mutableStateOf(StorageTab.PHOTOS)
        compose.setContent {
            AnteaterTheme {
                StorageScreen(
                    state = StorageState(tab = tab),
                    actions = StorageActions(),
                )
            }
        }
        compose.onNodeWithTag("grid-columns-button").assertIsDisplayed()

        tab = StorageTab.VIDEOS
        compose.onNodeWithTag("grid-columns-button").assertIsDisplayed()

        tab = StorageTab.AUDIO
        compose.onNodeWithTag("grid-columns-button").assertDoesNotExist()

        tab = StorageTab.FILES
        compose.onNodeWithTag("grid-columns-button").assertDoesNotExist()
    }

    @Test
    fun initialRenderedColumnsMatchSelectorBeforeAndAfterFirstTap() {
        val items = (1..4).map { index ->
            StorageItem(
                file = MediaRef(
                    path = "/storage/emulated/0/DCIM/photo_$index.jpg",
                    size = 1_000_000L * (5 - index),
                    mtimeNs = 1_700_000_000L,
                    mediaType = MediaType.IMAGE,
                ),
            )
        }
        val state = GridColumnsState()
        compose.setContent {
            AnteaterTheme {
                CompositionLocalProvider(
                    LocalDetailTargetWidth provides 450.dp,
                    LocalGridColumns provides state,
                ) {
                    StorageScreen(
                        state = StorageState(tab = StorageTab.PHOTOS, files = StorageFiles(items, DayOfWeek.MONDAY)),
                        actions = StorageActions(),
                    )
                }
            }
        }

        fun firstRowTileCount(): Int {
            val tops = (1..4).map { compose.onNodeWithTag("photo_$it.jpg").fetchSemanticsNode().boundsInRoot.top }
            val top = tops.min()
            return tops.count { kotlin.math.abs(it - top) < 2f }
        }

        val button = compose.onNodeWithTag("grid-columns-button")
        button.assertContentDescriptionEquals("3 columns per row, switch to 2")
        assertEquals(3, firstRowTileCount())

        button.performClick()
        button.assertContentDescriptionEquals("2 columns per row, switch to 1")
        assertEquals(2, firstRowTileCount())
    }
}
