// Quick grid column selector (4 -> 3 -> 2 -> 1 -> 4) shared across media grids (docs/design.md §8).
package io.github.bert0ns.anteater.ui

import android.content.SharedPreferences
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import io.github.bert0ns.anteater.R

/** Minimum and maximum number of items per row supported by the grid column selector. */
const val MIN_GRID_COLUMNS = 1
const val MAX_GRID_COLUMNS = 4

/** Default column counts when the user has not chosen one yet. */
const val DEFAULT_PHONE_GRID_COLUMNS = 3
const val DEFAULT_OPEN_FOLD_GRID_COLUMNS = 4

/** Default column count for [openFold]: 4 on the open Fold, 3 on a phone or closed Fold. */
fun defaultGridColumns(openFold: Boolean): Int = if (openFold) DEFAULT_OPEN_FOLD_GRID_COLUMNS else DEFAULT_PHONE_GRID_COLUMNS

/** Cycles the column count in the order 4 -> 3 -> 2 -> 1 -> 4. */
fun nextGridColumns(current: Int): Int = when (current) {
    4 -> 3
    3 -> 2
    2 -> 1
    else -> 4
}

/** Persists the user's grid column count separately for closed phone and open Fold layouts. */
class GridColumnsSetting(private val preferences: SharedPreferences) {
    fun columns(openFold: Boolean): Int? {
        val key = key(openFold)
        if (!preferences.contains(key)) return null
        return preferences.getInt(key, defaultGridColumns(openFold)).coerceIn(MIN_GRID_COLUMNS, MAX_GRID_COLUMNS)
    }

    fun setColumns(openFold: Boolean, count: Int) {
        preferences.edit { putInt(key(openFold), count.coerceIn(MIN_GRID_COLUMNS, MAX_GRID_COLUMNS)) }
    }

    private fun key(openFold: Boolean): String = if (openFold) KEY_OPEN_FOLD else KEY_PHONE

    private companion object {
        const val KEY_PHONE = "grid_columns_phone"
        const val KEY_OPEN_FOLD = "grid_columns_open_fold"
    }
}

/**
 * Reactive holder for the grid column counts on phone and open Fold layouts.
 * Shared through [LocalGridColumns] so cycling in one media grid updates every other grid immediately.
 */
@Stable
class GridColumnsState(
    phoneInitial: Int? = null,
    openFoldInitial: Int? = null,
    private val onPersist: (openFold: Boolean, columns: Int) -> Unit = { _, _ -> },
) {
    var phoneColumns by mutableStateOf(phoneInitial?.coerceIn(MIN_GRID_COLUMNS, MAX_GRID_COLUMNS))
        private set

    var openFoldColumns by mutableStateOf(openFoldInitial?.coerceIn(MIN_GRID_COLUMNS, MAX_GRID_COLUMNS))
        private set

    fun columns(openFold: Boolean): Int? = if (openFold) openFoldColumns else phoneColumns

    fun cycle(openFold: Boolean, fallback: Int = defaultGridColumns(openFold)) {
        val current = columns(openFold) ?: fallback.coerceIn(MIN_GRID_COLUMNS, MAX_GRID_COLUMNS)
        set(openFold, nextGridColumns(current))
    }

    fun set(openFold: Boolean, count: Int) {
        val clamped = count.coerceIn(MIN_GRID_COLUMNS, MAX_GRID_COLUMNS)
        if (openFold) openFoldColumns = clamped else phoneColumns = clamped
        onPersist(openFold, clamped)
    }
}

/** Provides the shared [GridColumnsState] to every media grid screen. */
val LocalGridColumns = compositionLocalOf { GridColumnsState() }

/** Top-bar icon button that cycles the grid column count (4 -> 3 -> 2 -> 1 -> 4). */
@Composable
internal fun GridColumnsButton(
    columns: Int,
    modifier: Modifier = Modifier,
    onCycle: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val current = columns.coerceIn(MIN_GRID_COLUMNS, MAX_GRID_COLUMNS)
    val next = nextGridColumns(current)
    val description = pluralStringResource(R.plurals.grid_columns_action, current, current, next)
    IconButton(
        onClick = {
            haptics.performHapticFeedback(Haptic.TICK.type)
            onCycle()
        },
        modifier = modifier.testTag("grid-columns-button"),
    ) {
        Icon(gridColumnsIcon(current), contentDescription = description)
    }
}

/** Returns the icon whose number of squares matches [columns] (1, 2, 3, or 4). */
internal fun gridColumnsIcon(columns: Int): ImageVector = when (columns.coerceIn(MIN_GRID_COLUMNS, MAX_GRID_COLUMNS)) {
    1 -> GridColumns1Icon
    2 -> GridColumns2Icon
    3 -> GridColumns3Icon
    else -> GridColumns4Icon
}

private val GridColumns1Icon: ImageVector by lazy { buildGridColumnsIcon(1) }
private val GridColumns2Icon: ImageVector by lazy { buildGridColumnsIcon(2) }
private val GridColumns3Icon: ImageVector by lazy { buildGridColumnsIcon(3) }
private val GridColumns4Icon: ImageVector by lazy { buildGridColumnsIcon(4) }

private fun buildGridColumnsIcon(count: Int): ImageVector {
    val fill = SolidColor(Color.Black)
    return ImageVector.Builder(
        name = "GridColumns$count",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = fill) {
            when (count) {
                1 -> addRoundedSquare(left = 5f, top = 5f, size = 14f, radius = 2f)
                2 -> {
                    addRoundedSquare(left = 2f, top = 7.75f, size = 8.5f, radius = 1.5f)
                    addRoundedSquare(left = 13.5f, top = 7.75f, size = 8.5f, radius = 1.5f)
                }
                3 -> {
                    addRoundedSquare(left = 2f, top = 9.25f, size = 5.5f, radius = 1f)
                    addRoundedSquare(left = 9.25f, top = 9.25f, size = 5.5f, radius = 1f)
                    addRoundedSquare(left = 16.5f, top = 9.25f, size = 5.5f, radius = 1f)
                }
                else -> {
                    addRoundedSquare(left = 2f, top = 10f, size = 4f, radius = 0.8f)
                    addRoundedSquare(left = 7.33f, top = 10f, size = 4f, radius = 0.8f)
                    addRoundedSquare(left = 12.67f, top = 10f, size = 4f, radius = 0.8f)
                    addRoundedSquare(left = 18f, top = 10f, size = 4f, radius = 0.8f)
                }
            }
        }
    }.build()
}

private fun PathBuilder.addRoundedSquare(left: Float, top: Float, size: Float, radius: Float) {
    val right = left + size
    val bottom = top + size
    moveTo(left + radius, top)
    lineTo(right - radius, top)
    quadTo(right, top, right, top + radius)
    lineTo(right, bottom - radius)
    quadTo(right, bottom, right - radius, bottom)
    lineTo(left + radius, bottom)
    quadTo(left, bottom, left, bottom - radius)
    lineTo(left, top + radius)
    quadTo(left, top, left + radius, top)
    close()
}
