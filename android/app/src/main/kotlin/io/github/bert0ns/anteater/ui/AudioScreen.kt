// The Audio tab of Clean (docs/design.md §6.8, §8).
package io.github.bert0ns.anteater.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.folders.AudioSource
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.review.AudioItem
import io.github.bert0ns.anteater.review.CategorySummary
import io.github.bert0ns.anteater.review.FileCount
import io.github.bert0ns.anteater.review.ReviewOrder

/**
 * The Audio tab, under "Scan now": the space "Largest audio" can free, its row with the count and the size, then the categories
 * that have an audio detector. Until a scan has recorded audio, it says audio appears after the next scan.
 */
@Composable
fun AudioTab(
    summary: Map<AudioSource, FileCount>,
    indexed: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    categories: List<CategorySummary> = emptyList(),
    onOpenCategory: (Category) -> Unit = {},
) {
    ListTab(indexed, R.string.audio_after_scan, R.string.audio_largest, R.plurals.audio_count, summary.values.total(), onOpen, modifier) {
        categoryRows(categories, MediaType.AUDIO, R.plurals.audio_count, onOpenCategory)
    }
}
