package io.github.bert0ns.anteater.review

import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaType

/** The non-empty rows of Clean, in the order used when the tab first opens. */
internal fun cleanCategories(type: MediaType, categories: List<CategorySummary>): List<CategorySummary> {
    val priority = when (type) {
        MediaType.IMAGE -> listOf(Category.EXACT_DUPLICATE, Category.NEAR_DUPLICATE, Category.DOCUMENT, Category.BURST)
        MediaType.VIDEO -> listOf(Category.EXACT_DUPLICATE, Category.NEAR_DUPLICATE, Category.TAKES, Category.SHORT_CLIPS, Category.BLURRY)
        MediaType.AUDIO, MediaType.FILE -> emptyList()
    }
    return categories.filter { it.hasDetector && it.count > 0 }
        .sortedWith(
            compareBy<CategorySummary> { priority.indexOf(it.category).let { index -> if (index < 0) Int.MAX_VALUE else index } }
                .thenByDescending { it.bytes }.thenBy { it.category.ordinal },
        )
}
