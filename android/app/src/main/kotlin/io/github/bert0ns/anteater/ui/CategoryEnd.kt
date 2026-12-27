// What the page at the end of a category shows, and how its Undo joins the confirmations of one visit
// (docs/design.md §8). The page itself is CategoryEndPage.kt.
package io.github.bert0ns.anteater.ui

import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.review.CategorySummary
import io.github.bert0ns.anteater.review.Decision
import io.github.bert0ns.anteater.trash.TrashedImage
import java.time.Instant

data class CategoryEnd(
    /** What this visit to the category trashed and is still in the trash: what Undo brings back. */
    val trashed: List<TrashedImage>,
    /** How many files this visit kept. */
    val kept: Int,
    /** Skipped candidates, or the ones an Undo brought back. */
    val left: Int,
    /** The heaviest other category of the same type with something in it, or null. */
    val next: NextCategory?,
    /** At the end of a type, what each of its categories sent to the trash while the app was open, heaviest first. */
    val typeDone: List<CategorySummary>?,
    /** At the end of a type, the heaviest other type with something in it. Videos only once they were scanned. */
    val other: OtherType?,
    /** The first day one of the files the page counts can be purged. */
    val until: Instant?,
)

data class NextCategory(val summary: CategorySummary, val samples: List<MediaRef>)

data class OtherType(val tab: CleanTab, val bytes: Long)

val MediaType.tab: CleanTab
    get() = when (this) {
        MediaType.IMAGE -> CleanTab.PHOTOS
        MediaType.VIDEO -> CleanTab.VIDEOS
        MediaType.AUDIO -> CleanTab.AUDIO
        MediaType.FILE -> CleanTab.FILES
    }

/**
 * The confirmations of [visit] as one, over [items], what they trashed and is still in the trash, for [Review.undo]. A
 * path goes back to the state it had before the first of them. A file that was kept and trashed later comes back with
 * the trashed ones, and one restored by hand since is left as the user left it.
 */
internal fun joined(visit: List<Decision>, items: List<TrashedImage>): Decision {
    val previous = buildMap { visit.forEach { decision -> decision.previous.forEach { (path, before) -> putIfAbsent(path, before) } } }
    val trashed = visit.flatMapTo(HashSet()) { decision -> decision.trashed.map { it.path } }
    val kept = visit.flatMap { it.kept }.filterNot { it.path in trashed }.distinctBy { it.path }
    return Decision(items.map { it.original }, kept, visit.flatMap { it.failed }, previous, items)
}
