package io.github.bert0ns.anteater.review

import io.github.bert0ns.anteater.compress.JpegInfo
import io.github.bert0ns.anteater.compress.JpegStatus
import io.github.bert0ns.anteater.compress.Marker
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.folders.AudioSource
import io.github.bert0ns.anteater.folders.HiddenFolderSummary
import io.github.bert0ns.anteater.index.ExcludedFolderRow
import io.github.bert0ns.anteater.index.FileTotal
import io.github.bert0ns.anteater.index.memoryIndex
import io.github.bert0ns.anteater.metadata.VideoMetadata
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.GROUP_KEY
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.ROLE_KEY
import io.github.bert0ns.anteater.model.ReviewState
import io.github.bert0ns.anteater.model.Role
import io.github.bert0ns.anteater.model.Signal
import io.github.bert0ns.anteater.model.toMediaRef
import io.github.bert0ns.anteater.ranker.AUDIO_THRESHOLDS
import io.github.bert0ns.anteater.ranker.THRESHOLDS
import io.github.bert0ns.anteater.ranker.VIDEO_THRESHOLDS
import io.github.bert0ns.anteater.trash.AppTrash
import io.github.bert0ns.anteater.trash.Swap
import io.github.bert0ns.anteater.trash.Trash
import io.github.bert0ns.anteater.trash.TrashedImage
import io.github.bert0ns.anteater.trash.copyFileFor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.time.Duration
import java.time.Instant
import java.util.Properties
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
class ReviewTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val index = memoryIndex()
    private val volume by lazy { folder.newFolder("storage") }
    private var thresholds: Map<Category, Float> = THRESHOLDS
    private var videoThresholds: Map<Category, Float> = VIDEO_THRESHOLDS
    private var audioThresholds: Map<Category, Float> = AUDIO_THRESHOLDS
    private var favorites: Set<String> = emptySet()
    private var shownHidden: Set<String> = emptySet()
    private val review by lazy { Review(index, AppTrash({ listOf(volume) }), thresholds = { thresholds }, videoThresholds = { videoThresholds }, audioThresholds = { audioThresholds }, favorites = { favorites }, roots = { listOf(volume.path) }, shownHidden = { shownHidden }) }

    @After
    fun close() = index.close()

    private fun image(path: String, vararg signals: Signal): MediaRef = runBlocking {
        val file = File(volume, path).apply {
            parentFile!!.mkdirs()
            writeText(path)
        }
        val ref = file.toMediaRef()
        index.record(ref)
        signals.groupBy { it.detectorId }.forEach { (id, s) -> index.setSignals(ref.path, id, 1, s) }
        ref
    }

    private fun blurry(score: Float) = Signal("blur", 1, Category.BLURRY, score)

    private fun duplicate(group: String, role: Role) = Signal(
        "exact_duplicate",
        1,
        Category.EXACT_DUPLICATE,
        if (role == Role.BEST) 0f else 1f,
        mapOf(GROUP_KEY to group, ROLE_KEY to role.value),
    )

    private fun nearDuplicate(group: String, role: Role, score: Float = if (role == Role.BEST) 0f else 0.8f) = Signal(
        "near_duplicate",
        2,
        Category.NEAR_DUPLICATE,
        score,
        mapOf(GROUP_KEY to group, ROLE_KEY to role.value, "distance" to "4"),
    )

    private fun burst(group: String, role: Role) = Signal(
        "burst",
        1,
        Category.BURST,
        if (role == Role.BEST) 0f else 0.8f,
        mapOf(GROUP_KEY to group, ROLE_KEY to role.value),
    )

    private fun test(block: suspend Review.() -> Unit) = runBlocking { review.block() }

    private fun shown(page: Page) = page.groups.flatMap { g -> g.images.map { it.image } }

    @Test
    fun `a favourite stays a candidate, is flagged and comes after the same image that is not`() = test {
        val favourite = image("a.jpg", blurry(0.9f))
        val other = image("b.jpg", blurry(0.9f))
        favorites = setOf(favourite.path)

        val items = page(Category.BLURRY).groups.flatMap { it.images }

        assertEquals(listOf(other, favourite), items.map { it.image })
        assertEquals(listOf(false, true), items.map { it.isFavorite })
        assertTrue(items.all { it.suggestTrash }) // recall over precision: it is still offered
        assertEquals(2, overview().categories.single { it.category == Category.BLURRY }.count)
    }

    @Test
    fun `a favourite copy of a group is flagged too`() = test {
        image("DCIM/d.jpg", duplicate("g", Role.BEST))
        val copy = image("Download/d.jpg", duplicate("g", Role.INFERIOR))
        favorites = setOf(copy.path)

        val items = page(Category.EXACT_DUPLICATE).groups.single().images

        assertEquals(listOf(false, true), items.map { it.isFavorite })
    }

    @Test
    fun `a change of favourites in the gallery applies on the next read, with no scan`() = test {
        val a = image("a.jpg", blurry(0.9f))
        image("b.jpg", blurry(0.9f))
        suspend fun flagged() = page(Category.BLURRY).groups.flatMap { it.images }.filter { it.isFavorite }.map { it.image }

        assertEquals(emptyList<MediaRef>(), flagged())

        favorites = setOf(a.path)
        assertEquals(listOf(a), flagged())

        favorites = emptySet()
        assertEquals(emptyList<MediaRef>(), flagged())
    }

    @Test
    fun `asks the gallery now which of the images are favourites`() = test {
        val a = image("a.jpg", blurry(0.9f))
        val b = image("b.jpg", blurry(0.9f))
        val c = image("c.jpg", blurry(0.9f))
        favorites = setOf(a.path, c.path)

        assertEquals(setOf(a.path), favoritesAmong(listOf(a, b)))
        assertEquals(emptySet<String>(), favoritesAmong(listOf(b)))
    }

    @Test
    fun `every category is listed in fixed order with its count and detector flag`() = test {
        image("a.jpg", blurry(0.9f))
        image("b.jpg", blurry(0.8f))
        image("c.jpg", blurry(0.1f))
        image("DCIM/d.jpg", duplicate("g", Role.BEST))
        image("Download/d.jpg", duplicate("g", Role.INFERIOR))

        val categories = overview().categories
        assertEquals(
            listOf(
                CategorySummary(Category.EXACT_DUPLICATE, 1, hasDetector = true, bytes = 14),
                CategorySummary(Category.NEAR_DUPLICATE, 0, hasDetector = true),
                CategorySummary(Category.BURST, 0, hasDetector = true),
                CategorySummary(Category.BLURRY, 2, hasDetector = true, bytes = 10),
                CategorySummary(Category.BAD_EXPOSURE, 0, hasDetector = true),
                CategorySummary(Category.SCREENSHOT, 0, hasDetector = true),
                CategorySummary(Category.DOCUMENT, 0, hasDetector = true),
                CategorySummary(Category.FORWARDED, 0, hasDetector = true),
                CategorySummary(Category.STICKER, 0, hasDetector = true),
            ),
            categories.map { it.copy(samples = emptyList()) },
        )
        assertEquals(2, categories.single { it.category == Category.BLURRY }.samples.size)
    }

    @Test
    fun `a category counts the bytes of its candidates and leaves out the best copy of a group`() = test {
        image("a.jpg", blurry(0.9f)) // 5 bytes: the file holds its own path
        image("bb.jpg", blurry(0.8f)) // 6
        image("c.jpg", blurry(0.1f)) // below the threshold, not a candidate
        image("DCIM/d.jpg", duplicate("g", Role.BEST))
        image("Download/d.jpg", duplicate("g", Role.INFERIOR)) // 14

        val bytes = overview().categories.associate { it.category to it.bytes }

        assertEquals(11L, bytes[Category.BLURRY])
        assertEquals(14L, bytes[Category.EXACT_DUPLICATE])
        assertEquals(0L, bytes[Category.SCREENSHOT])
    }

    @Test
    fun `changing a threshold changes the lists on the next read, with no new scan`() = test {
        image("a.jpg", blurry(0.9f))
        image("b.jpg", blurry(0.6f))
        image("c.jpg", blurry(0.45f))
        suspend fun blurryCount() = overview().categories.single { it.category == Category.BLURRY }.count

        assertEquals(3, blurryCount())

        thresholds = THRESHOLDS + (Category.BLURRY to 0.7f)
        assertEquals(1, blurryCount())
        assertEquals(1, page(Category.BLURRY).remaining)

        thresholds = THRESHOLDS + (Category.BLURRY to 0.1f)
        assertEquals(3, blurryCount())
    }

    @Test
    fun `a lowered threshold does not list a kept image again`() = test {
        val kept = image("a.jpg", blurry(0.3f))
        index.setReviewState(kept.path, ReviewState.KEPT)

        thresholds = THRESHOLDS + (Category.BLURRY to 0.2f)

        assertEquals(0, overview().categories.single { it.category == Category.BLURRY }.count)
        assertEquals(ReviewState.KEPT, index.reviewState(kept.path))
    }

    @Test
    fun `at the lowest threshold the best copy of a group is still not a candidate`() = test {
        image("DCIM/d.jpg", duplicate("g", Role.BEST))
        image("Download/d.jpg", duplicate("g", Role.INFERIOR))

        thresholds = THRESHOLDS + (Category.EXACT_DUPLICATE to Thresholds.MIN)

        val group = page(Category.EXACT_DUPLICATE).groups.single()
        assertEquals(listOf(false, true), group.images.map { it.suggestTrash })
        assertEquals(1, overview().categories.single { it.category == Category.EXACT_DUPLICATE }.count)
    }

    @Test
    fun `candidate counts at other thresholds leave the ones in use alone`() = test {
        image("a.jpg", blurry(0.9f))
        image("b.jpg", blurry(0.45f))
        image("c.jpg", Signal("document", 1, Category.DOCUMENT, 0.3f))

        val counts = counts(THRESHOLDS + (Category.BLURRY to 0.7f))

        assertEquals(1, counts[Category.BLURRY])
        assertEquals(1, counts[Category.DOCUMENT])
        assertEquals(0, counts[Category.SCREENSHOT])
        assertEquals(2, overview().categories.single { it.category == Category.BLURRY }.count)
    }

    @Test
    fun `a page preselects every candidate, most likely first, and fits a page`() = test {
        repeat(PAGE_SIZE + 5) { image("img$it.jpg", blurry(0.5f + it / 200f)) }

        val page = page(Category.BLURRY).groups

        assertEquals(PAGE_SIZE + 5, page(Category.BLURRY).remaining)
        assertEquals(PAGE_SIZE, page.size)
        assertTrue(page.all { group -> group.images.single().suggestTrash })
        assertEquals(page.map { it.images.single().score }.sortedDescending(), page.map { it.images.single().score })
    }

    @Test
    fun `a page says how many pages follow it, and counts the skipped candidates in the total only`() = test {
        repeat(PAGE_SIZE * 2 + 1) { image("img$it.jpg", blurry(0.9f)) }

        val first = page(Category.BLURRY)
        val second = page(Category.BLURRY, skipped = first.groups.map { it.id }.toSet())

        assertEquals(2, first.pagesAfter)
        assertEquals(PAGE_SIZE * 2 + 1, first.total)
        assertEquals(1, second.pagesAfter)
        assertEquals(PAGE_SIZE + 1, second.remaining)
        assertEquals(PAGE_SIZE * 2 + 1, second.total)
    }

    @Test
    fun `sorting by size lists the largest first, drops nothing, and breaks a tie by confidence`() = test {
        val small = image("a.jpg", blurry(0.9f)) // 5 bytes
        val large = image("long/path/c.jpg", blurry(0.5f)) // 15
        val tieHigh = image("bb.jpg", blurry(0.8f)) // 6
        val tieLow = image("cc.jpg", blurry(0.6f)) // 6

        val page = page(Category.BLURRY, grouping = ReviewOrder.SIZE)

        assertEquals(listOf(large, tieHigh, tieLow, small), shown(page))
        assertEquals(4, page.remaining)
        assertTrue(page.groups.all { it.date == null && it.images.single().suggestTrash })
    }

    @Test
    fun `sorting by size also orders a category without date order`() = test {
        val small = image("a.jpg", Signal("sticker", 1, Category.STICKER, 1f))
        val large = image("long/c.jpg", Signal("sticker", 1, Category.STICKER, 1f))

        assertEquals(listOf(large, small), shown(page(Category.STICKER, grouping = ReviewOrder.SIZE)))
    }

    @Test
    fun `sorting a group category by size puts the group with the most bytes to trash first`() = test {
        image("DCIM/best1.jpg", duplicate("small", Role.BEST))
        val small = image("DCIM/small.jpg", duplicate("small", Role.INFERIOR))
        image("DCIM/best2.jpg", duplicate("large", Role.BEST))
        val large1 = image("DCIM/large-one.jpg", duplicate("large", Role.INFERIOR))
        val large2 = image("DCIM/large-two.jpg", duplicate("large", Role.INFERIOR))

        val page = page(Category.EXACT_DUPLICATE, grouping = ReviewOrder.SIZE)

        assertEquals(listOf("large", "small"), page.groups.map { it.id })
        assertEquals(listOf(large1, large2), page.groups.first().images.filter { it.suggestTrash }.map { it.image })
        assertEquals(listOf(small), page.groups.last().images.filter { it.suggestTrash }.map { it.image })
        assertEquals(3, page.remaining)
    }

    @Test
    fun `a group is sorted by the bytes of its copies to trash, not by its best copy`() = test {
        image("DCIM/a-very-long-name-for-a-large-best-copy.jpg", duplicate("bigBest", Role.BEST))
        image("Download/a.jpg", duplicate("bigBest", Role.INFERIOR))
        image("DCIM/b.jpg", duplicate("smallBest", Role.BEST))
        image("Download/a-much-longer-name-for-the-copy-to-trash.jpg", duplicate("smallBest", Role.INFERIOR))

        assertEquals(listOf("smallBest", "bigBest"), page(Category.EXACT_DUPLICATE, grouping = ReviewOrder.SIZE).groups.map { it.id })
    }

    @Test
    fun `sorting by size pages through every candidate once, never splits a group and never goes up in size`() = test {
        repeat(40) { group ->
            image("DCIM/g$group-best.jpg", duplicate("g$group", Role.BEST))
            repeat(group % 3 + 1) { copy -> image("Download/g$group-c$copy-${"x".repeat(group % 7)}.jpg", duplicate("g$group", Role.INFERIOR)) }
        }
        repeat(2 * PAGE_SIZE + 7) { image("single-$it-${"y".repeat(it % 11)}.jpg", blurry(0.5f + it / 1000f)) }

        for ((category, total) in listOf(Category.EXACT_DUPLICATE to 79, Category.BLURRY to 2 * PAGE_SIZE + 7)) {
            val seen = mutableListOf<ReviewGroup>()
            val skipped = mutableSetOf<String>()
            while (true) {
                val page = page(category, skipped, ReviewOrder.SIZE)
                if (page.groups.isEmpty()) break
                assertEquals(total - seen.sumOf { group -> group.images.count { it.suggestTrash } }, page.remaining)
                assertTrue(page.groups.sumOf { it.images.size } <= PAGE_SIZE)
                seen += page.groups
                skipped += page.groups.map { it.id }
            }
            val toTrash = seen.flatMap { group -> group.images.filter { it.suggestTrash }.map { it.image.path } }
            assertEquals(total, toTrash.size)
            assertEquals(total, toTrash.toSet().size)
            val bytes = seen.map { group -> group.images.filter { it.suggestTrash }.sumOf { it.image.size } }
            assertEquals(bytes.sortedDescending(), bytes)
        }
    }

    @Test
    fun `the freeable total drops a trashed and a kept image and gets them back on undo`() = test {
        val a = image("a.jpg", blurry(0.9f)) // 5 bytes
        val b = image("bb.jpg", blurry(0.9f)) // 6
        image("ccc.jpg", blurry(0.9f)) // 7
        assertEquals(18L, overview().freeableBytes)

        val decision = apply(listOf(a), listOf(b))

        assertEquals(7L, overview().freeableBytes)
        undo(decision)
        assertEquals(18L, overview().freeableBytes)
    }

    @Test
    fun `the freeable total counts an image once however many categories list it, and not a best copy`() = test {
        image("a.jpg", blurry(0.9f), Signal("shot", 1, Category.SCREENSHOT, 0.9f)) // 5 bytes, two categories
        image("bb.jpg", blurry(0.9f)) // 6
        image("c.jpg", blurry(0.1f)) // below the threshold
        image("DCIM/best.jpg", duplicate("g", Role.BEST))
        image("Download/d.jpg", duplicate("g", Role.INFERIOR)) // 14

        val overview = overview()

        assertEquals(25L, overview.freeableBytes)
        assertEquals(30L, overview.categories.sumOf { it.bytes }) // the per-category figures still overlap
    }

    @Test
    fun `the freeable total leaves out excluded and trashed images`() = test {
        val kept = image("Family/a.jpg", blurry(0.9f))
        image("Other/bb.jpg", blurry(0.9f)) // 12 bytes
        excludeFolderOf(kept)

        assertEquals(12L, overview().freeableBytes)
    }

    @Test
    fun `skipped groups leave the page and the count without changing their review state`() = test {
        val first = image("a.jpg", blurry(0.9f))
        val second = image("b.jpg", blurry(0.8f))

        val page = page(Category.BLURRY, skipped = setOf(first.path))

        assertEquals(listOf(second), page.groups.flatMap { g -> g.images.map { it.image } })
        assertEquals(1, page.remaining)
        assertEquals(ReviewState.UNREVIEWED, index.reviewState(first.path))
        assertEquals(2, page(Category.BLURRY).remaining)
    }

    @Test
    fun `skipping a duplicate group leaves out its best copy too`() = test {
        image("DCIM/Camera/a.jpg", duplicate("g", Role.BEST))
        image("WhatsApp/a.jpg", duplicate("g", Role.INFERIOR))

        val page = page(Category.EXACT_DUPLICATE, skipped = setOf("g"))

        assertEquals(emptyList<ReviewGroup>(), page.groups)
        assertEquals(0, page.remaining)
    }

    @Test
    fun `a duplicate group shows its best copy first, kept, next to the copies to trash`() = test {
        val best = image("DCIM/Camera/a.jpg", duplicate("g", Role.BEST))
        val copy = image("WhatsApp/a.jpg", duplicate("g", Role.INFERIOR))

        val group = page(Category.EXACT_DUPLICATE).groups.single()

        assertEquals(listOf(ReviewItem(best, false, isCandidate = false, isBest = true, reasons = listOf(duplicate("g", Role.BEST))), ReviewItem(copy, true, isCandidate = true, score = 1f, reasons = listOf(duplicate("g", Role.INFERIOR)))), group.images)
        assertFalse(group.hasExcludedCopy)
    }

    @Test
    fun `a near-duplicate group shows its best copy first, kept, next to the copies to trash`() = test {
        val best = image("DCIM/Camera/a.jpg", nearDuplicate("g", Role.BEST))
        val copy = image("WhatsApp/a.jpg", nearDuplicate("g", Role.INFERIOR))

        val group = page(Category.NEAR_DUPLICATE).groups.single()

        assertEquals(listOf(ReviewItem(best, false, isCandidate = false, isBest = true, reasons = listOf(nearDuplicate("g", Role.BEST))), ReviewItem(copy, true, isCandidate = true, score = 0.8f, reasons = listOf(nearDuplicate("g", Role.INFERIOR)))), group.images)
    }

    @Test
    fun `an item carries every reason it is a candidate for, strongest first`() = test {
        val dark = Signal("exposure", 1, Category.BAD_EXPOSURE, 1f, mapOf("case" to "dark"))
        image("a.jpg", dark, blurry(0.9f))

        val item = page(Category.BLURRY).groups.single().images.single()

        assertEquals(listOf(dark, blurry(0.9f)), item.reasons)
    }

    @Test
    fun `a group member that is not a candidate shows the line of its own group signal`() = test {
        val best = image("DCIM/Camera/a.jpg", nearDuplicate("g", Role.BEST))
        val copy = image("WhatsApp/a.jpg", nearDuplicate("g", Role.INFERIOR))
        val weak = image("Download/a.jpg", nearDuplicate("g", Role.INFERIOR, score = 0.3f))

        val group = page(Category.NEAR_DUPLICATE).groups.single()

        assertEquals(
            ReviewItem(weak, false, isCandidate = false, score = 0f, reasons = listOf(nearDuplicate("g", Role.INFERIOR, score = 0.3f))),
            group.images.single { it.image == weak },
        )
        assertEquals(listOf(best, copy, weak).toSet(), group.images.map { it.image }.toSet())
    }

    @Test
    fun `excluding the folder of an image hides its images from every category and the counts`() = test {
        val kept = image("Pictures/Family/a.jpg", blurry(0.9f), Signal("shot", 1, Category.SCREENSHOT, 0.9f))
        val sub = image("Pictures/Family/2020/b.jpg", blurry(0.9f))
        val other = image("Pictures/Other/c.jpg", blurry(0.9f))

        excludeFolderOf(kept)

        assertEquals(listOf(other), shown(page(Category.BLURRY)))
        assertEquals(1, page(Category.BLURRY).remaining)
        assertEquals(0, overview().categories.first { it.category == Category.SCREENSHOT }.count)
        assertEquals(1, overview().categories.first { it.category == Category.BLURRY }.count)
        assertEquals(listOf(File(kept.path).parent), index.excludedFolders())
        assertEquals(ReviewState.UNREVIEWED, index.reviewState(sub.path))
    }

    @Test
    fun `removing the exclusion brings the images back without a new scan`() = test {
        val a = image("Pictures/Family/a.jpg", blurry(0.9f))
        excludeFolderOf(a)

        removeExcludedFolder(File(a.path).parent!!)

        assertEquals(listOf(a), shown(page(Category.BLURRY)))
        assertEquals(emptyList<String>(), index.excludedFolders())
    }

    @Test
    fun `a group is still offered for the copies outside an excluded folder, and the excluded copy stays out of it`() = test {
        val best = image("DCIM/Camera/a.jpg", duplicate("g", Role.BEST))
        val copy = image("WhatsApp/a.jpg", duplicate("g", Role.INFERIOR))
        val excludedCopy = image("Family/a.jpg", duplicate("g", Role.INFERIOR))

        excludeFolderOf(excludedCopy)

        val group = page(Category.EXACT_DUPLICATE).groups.single()
        assertEquals(listOf(ReviewItem(best, false, isCandidate = false, isBest = true, reasons = listOf(duplicate("g", Role.BEST))), ReviewItem(copy, true, isCandidate = true, score = 1f, reasons = listOf(duplicate("g", Role.INFERIOR)))), group.images)
        assertTrue(group.hasExcludedCopy)
        assertEquals(ReviewState.UNREVIEWED, index.reviewState(excludedCopy.path))
    }

    @Test
    fun `when the best copy is excluded the others are still offered, without it, and it is never touched`() = test {
        val best = image("Family/a.jpg", duplicate("g", Role.BEST))
        val copy = image("WhatsApp/a.jpg", duplicate("g", Role.INFERIOR))

        excludeFolderOf(best)

        val group = page(Category.EXACT_DUPLICATE).groups.single()
        assertEquals(listOf(ReviewItem(copy, true, isCandidate = true, score = 1f, reasons = listOf(duplicate("g", Role.INFERIOR)))), group.images)
        assertTrue(group.hasExcludedCopy)
    }

    @Test
    fun `a group whose only candidates are excluded is not offered`() = test {
        image("DCIM/Camera/a.jpg", duplicate("g", Role.BEST))
        val excludedCopy = image("Family/a.jpg", duplicate("g", Role.INFERIOR))

        excludeFolderOf(excludedCopy)

        assertEquals(emptyList<ReviewGroup>(), page(Category.EXACT_DUPLICATE).groups)
        assertEquals(0, page(Category.EXACT_DUPLICATE).remaining)
    }

    @Test
    fun `a group with a trashed best copy and two copies left has no suggestTrash member`() = test {
        val best = image("DCIM/Camera/a.jpg", duplicate("g", Role.BEST))
        val copy = image("WhatsApp/a.jpg", duplicate("g", Role.INFERIOR))
        val other = image("Download/a.jpg", duplicate("g", Role.INFERIOR))

        apply(listOf(best), emptyList())

        val group = page(Category.EXACT_DUPLICATE).groups.single()
        assertTrue(group.hasTrashedBestCopy)
        assertEquals(
            listOf(
                ReviewItem(other, suggestTrash = false, isCandidate = true, score = 1f, reasons = listOf(duplicate("g", Role.INFERIOR))),
                ReviewItem(copy, suggestTrash = false, isCandidate = true, score = 1f, reasons = listOf(duplicate("g", Role.INFERIOR))),
            ),
            group.images.sortedBy { it.image.path },
        )
        assertEquals(2, page(Category.EXACT_DUPLICATE).remaining)
        assertEquals(2, counts().getValue(Category.EXACT_DUPLICATE))
    }

    @Test
    fun `a group with a trashed best copy and one copy left is not offered, and no figure counts it`() = test {
        val best = image("DCIM/Camera/a.jpg", duplicate("g", Role.BEST))
        val copy = image("WhatsApp/a.jpg", duplicate("g", Role.INFERIOR))

        apply(listOf(best), emptyList())

        assertLoneCopyHidden(Category.EXACT_DUPLICATE)
        assertEquals(ReviewState.UNREVIEWED, index.reviewState(copy.path))
    }

    @Test
    fun `a near-duplicate and a burst group with a trashed best copy and one copy left are not offered either`() = test {
        val nearBest = image("DCIM/Camera/n1.jpg", nearDuplicate("n", Role.BEST))
        image("WhatsApp/n2.jpg", nearDuplicate("n", Role.INFERIOR))
        val burstBest = image("DCIM/Camera/b1.jpg", burst("b", Role.BEST))
        image("DCIM/Camera/b2.jpg", burst("b", Role.INFERIOR))

        apply(listOf(nearBest, burstBest), emptyList())

        assertLoneCopyHidden(Category.NEAR_DUPLICATE)
        assertLoneCopyHidden(Category.BURST)
    }

    @Test
    fun `a lone copy comes back as a normal group when its best copy is restored`() = test {
        val best = image("DCIM/Camera/a.jpg", duplicate("g", Role.BEST))
        val copy = image("WhatsApp/a.jpg", duplicate("g", Role.INFERIOR))
        apply(listOf(best), emptyList())
        assertLoneCopyHidden(Category.EXACT_DUPLICATE)

        restore(listOf(best))

        val group = page(Category.EXACT_DUPLICATE).groups.single()
        assertFalse(group.hasTrashedBestCopy)
        assertEquals(listOf(best, copy), group.images.map { it.image })
        assertEquals(listOf(false, true), group.images.map { it.suggestTrash })
        assertEquals(1, counts().getValue(Category.EXACT_DUPLICATE))
    }

    @Test
    fun `a hidden copy is not marked kept from another category, so its group can come back`() = test {
        val best = image("DCIM/Camera/a.jpg", duplicate("g", Role.BEST))
        val copy = image("WhatsApp/a.jpg", duplicate("g", Role.INFERIOR), burst("b", Role.BEST))
        val shot = image("WhatsApp/b.jpg", burst("b", Role.INFERIOR))
        apply(listOf(best), emptyList())

        applyPage(page(Category.BURST), setOf(shot.path))
        assertEquals(ReviewState.UNREVIEWED, index.reviewState(copy.path))

        restore(listOf(best))
        assertEquals(listOf(best, copy), page(Category.EXACT_DUPLICATE).groups.single().images.map { it.image })
    }

    @Test
    fun `a copy stays offered when its best copy is a sticker that is still there`() = test {
        image("WhatsApp/Stickers/a.webp", duplicate("g", Role.BEST), Signal("sticker", 1, Category.STICKER, 1f))
        val copy = image("WhatsApp/a.jpg", duplicate("g", Role.INFERIOR))

        assertEquals(listOf(copy), page(Category.EXACT_DUPLICATE).groups.single().images.map { it.image })
        assertEquals(1, counts().getValue(Category.EXACT_DUPLICATE))
    }

    @Test
    fun `a lone copy next to a copy in an excluded folder is not offered when the best copy is in the trash`() = test {
        val best = image("DCIM/Camera/a.jpg", duplicate("g", Role.BEST))
        val copy = image("WhatsApp/a.jpg", duplicate("g", Role.INFERIOR))
        val excludedCopy = image("Family/a.jpg", duplicate("g", Role.INFERIOR))
        apply(listOf(best), emptyList())

        excludeFolderOf(excludedCopy)

        assertLoneCopyHidden(Category.EXACT_DUPLICATE)
        assertEquals(ReviewState.UNREVIEWED, index.reviewState(copy.path))
    }

    @Test
    fun `a lone copy whose best copy is gone from the index is not offered`() = test {
        val best = image("DCIM/Camera/a.jpg", duplicate("g", Role.BEST))
        image("WhatsApp/a.jpg", duplicate("g", Role.INFERIOR))
        apply(listOf(best), emptyList())

        purge(trashed().map { it.original })

        assertLoneCopyHidden(Category.EXACT_DUPLICATE)
    }

    @Test
    fun `a lone copy that is a candidate in another category stays there, and only there`() = test {
        val best = image("DCIM/Camera/a.jpg", duplicate("g", Role.BEST))
        image("WhatsApp/a.jpg", duplicate("g", Role.INFERIOR), blurry(0.9f)) // 5 + 5 + 1 bytes: the file holds its path
        apply(listOf(best), emptyList())

        assertEquals(emptyList<ReviewGroup>(), page(Category.EXACT_DUPLICATE).groups)
        assertEquals(1, page(Category.BLURRY).groups.size)
        assertEquals(1, counts().getValue(Category.BLURRY))
        assertEquals(0, counts().getValue(Category.EXACT_DUPLICATE))
        assertEquals(File(volume, "WhatsApp/a.jpg").length(), overview().freeableBytes)
    }

    @Test
    fun `hidden groups do not keep the other groups off the page, and skip still works`() = test {
        repeat(PAGE_SIZE) { i ->
            val best = image("DCIM/Camera/h$i.jpg", duplicate("h$i", Role.BEST))
            image("WhatsApp/h$i.jpg", duplicate("h$i", Role.INFERIOR))
            apply(listOf(best), emptyList())
        }
        val visibleBest = image("DCIM/Camera/v.jpg", duplicate("v", Role.BEST))
        val visibleCopy = image("WhatsApp/v.jpg", duplicate("v", Role.INFERIOR))

        val first = page(Category.EXACT_DUPLICATE)

        assertEquals(listOf(visibleBest, visibleCopy), shown(first))
        assertEquals(1, first.remaining)
        assertEquals(Page(emptyList(), 0, total = 1), page(Category.EXACT_DUPLICATE, skipped = setOf("v")))
        assertEquals(1, overview().categories.first { it.category == Category.EXACT_DUPLICATE }.count)
    }

    private suspend fun Review.assertLoneCopyHidden(category: Category) {
        assertEquals(Page(emptyList(), 0), page(category))
        assertEquals(0, counts().getValue(category))
        val summary = overview().categories.first { it.category == category }
        assertEquals(0, summary.count)
        assertEquals(0L, summary.bytes)
        assertEquals(0L, overview().freeableBytes)
    }

    @Test
    fun `a near-duplicate group with a sticker member and one with a blurry candidate are not marked kept by applying the page`() = test {
        val best = image("DCIM/Camera/best.jpg", nearDuplicate("g", Role.BEST))
        val sticker = image("WhatsApp/sticker.jpg", nearDuplicate("g", Role.INFERIOR), Signal("sticker", 1, Category.STICKER, 1f))
        val blurry = image("WhatsApp/blurry.jpg", nearDuplicate("g", Role.INFERIOR), blurry(0.9f))
        val plain = image("WhatsApp/plain.jpg", nearDuplicate("g", Role.INFERIOR))

        val p = page(Category.NEAR_DUPLICATE)
        val group = p.groups.single()
        assertEquals(listOf(best, blurry, plain), group.images.map { it.image })

        applyPage(p)

        assertEquals(ReviewState.KEPT, index.reviewState(best.path))
        assertEquals(ReviewState.KEPT, index.reviewState(plain.path))
        assertEquals(ReviewState.UNREVIEWED, index.reviewState(blurry.path))
        assertEquals(ReviewState.UNREVIEWED, index.reviewState(sticker.path))
    }

    @Test
    fun `group members that are not stickers stay on the page, though every scanned image has a sticker score`() = test {
        val notSticker = Signal("sticker", 1, Category.STICKER, 0f)
        val best = image("DCIM/Camera/best.jpg", nearDuplicate("g", Role.BEST), notSticker)
        val copy = image("DCIM/Camera/copy.jpg", nearDuplicate("g", Role.INFERIOR), notSticker)

        assertEquals(listOf(best, copy), page(Category.NEAR_DUPLICATE).groups.single().images.map { it.image })
    }

    @Test
    fun `applying trashes and keeps, and the page moves on`() = test {
        val bad = image("bad.jpg", blurry(0.9f))
        val good = image("good.jpg", blurry(0.8f))

        val decision = apply(listOf(bad), listOf(good))

        val unreviewed = PreviousReview(ReviewState.UNREVIEWED, emptySet(), emptySet())
        assertEquals(Decision(listOf(bad), listOf(good), emptyList(), mapOf(bad.path to unreviewed, good.path to unreviewed)), decision.copy(items = emptyList()))
        assertEquals(listOf(bad), decision.items.map { it.original })
        assertFalse(File(bad.path).exists())
        assertEquals(ReviewState.TRASHED, index.reviewState(bad.path))
        assertEquals(ReviewState.KEPT, index.reviewState(good.path))
        assertEquals(emptyList<ReviewGroup>(), page(Category.BLURRY).groups)
    }

    @Test
    fun `a file changed since its scan is not trashed and stays in the review`() = test {
        val changed = image("a.jpg", blurry(0.9f))
        File(changed.path).appendText(" edited")

        val decision = apply(listOf(changed), emptyList())

        assertEquals(listOf(changed), decision.failed)
        assertEquals(ReviewState.UNREVIEWED, index.reviewState(changed.path))
        assertEquals(1, page(Category.BLURRY).groups.size)
    }

    @Test
    fun `undo puts every image back as it was`() = test {
        val bad = image("bad.jpg", blurry(0.9f))
        val good = image("good.jpg", blurry(0.8f))
        val decision = apply(listOf(bad), listOf(good))

        assertEquals(emptyList<MediaRef>(), undo(decision))

        assertEquals(bad, File(bad.path).toMediaRef())
        assertEquals(ReviewState.UNREVIEWED, index.reviewState(bad.path))
        assertEquals(ReviewState.UNREVIEWED, index.reviewState(good.path))
        assertEquals(2, page(Category.BLURRY).groups.size)
    }

    @Test
    fun `undo does not say an image already restored from the trash stayed there`() = test {
        val bad = image("bad.jpg", blurry(0.9f))
        val worse = image("worse.jpg", blurry(0.95f))
        val decision = apply(listOf(bad, worse), emptyList())
        restore(listOf(bad))

        assertEquals(emptyList<MediaRef>(), undo(decision))

        assertTrue(File(bad.path).exists() && File(worse.path).exists())
        assertEquals(ReviewState.KEPT, index.reviewState(bad.path)) // as the trash page left it
    }

    @Test
    fun `restoring from the trash keeps the image`() = test {
        val image = image("a.jpg", blurry(0.9f))
        apply(listOf(image), emptyList())

        assertEquals(listOf(image), restore(listOf(image)))

        assertTrue(File(image.path).exists())
        assertEquals(ReviewState.KEPT, index.reviewState(image.path))
        assertEquals(emptyList<ReviewGroup>(), page(Category.BLURRY).groups)
        assertEquals(emptyList<Any>(), trashed())
    }

    @Test
    fun `restored audio is audio again, also when the trash recorded it as a file before audio had its type`() = test {
        val song = audio("Music/song.mp3", 10)
        val voice = audio("Music/voice.opus", 20)
        apply(listOf(song, voice), emptyList())
        val origin = File(trashed().single { it.original == voice }.file.parentFile, "origin.properties")
        val props = Properties().apply { origin.inputStream().use(::load) }
        props["media_type"] = "file" // as a build before #622 wrote it
        origin.outputStream().use { props.store(it, null) }
        index.forget(listOf(voice.path))

        assertEquals(setOf(song, voice), restore(trashed().map { it.original }).toSet())

        assertEquals(listOf(song, voice), index.images(setOf(MediaType.AUDIO)))
        assertEquals(emptyList<MediaRef>(), index.images(setOf(MediaType.FILE)))
        assertEquals(ReviewState.KEPT, index.reviewState(song.path))
        assertEquals(ReviewState.UNREVIEWED, index.reviewState(voice.path))
    }

    @Test
    fun `restoring a compressed photo keeps its review state, and purging its copy keeps the row`() = test {
        val image = image("a.jpg", blurry(0.9f))
        index.setReviewState(image.path, ReviewState.KEPT)
        val copy = copyFileFor(File(image.path)).apply { writeText("small") }
        val swapped = (AppTrash({ listOf(volume) }).replaceWithCopy(image, copy) as Swap.Swapped).copy
        index.record(swapped)

        assertEquals(listOf(image), restore(listOf(image)))

        assertEquals(listOf(image), index.images())
        assertEquals(ReviewState.KEPT, index.reviewState(image.path))
        assertEquals(setOf(blurry(0.9f).identity), index.keptSignals(image.path))
        assertEquals(listOf(swapped), trashed().map { it.original })
        purge(listOf(swapped))
        assertEquals(listOf(image), index.images())
        assertEquals(image, File(image.path).toMediaRef())
    }

    @Test
    fun `purging a compressed original keeps the row of its copy waiting in the trash`() = test {
        val image = image("a.jpg", blurry(0.9f))
        val copy = copyFileFor(File(image.path)).apply { writeText("small") }
        val swapped = (AppTrash({ listOf(volume) }).replaceWithCopy(image, copy) as Swap.Swapped).copy
        index.record(swapped)
        apply(listOf(swapped), emptyList())

        purge(listOf(image))

        assertEquals(listOf(swapped), index.images())
        assertEquals(ReviewState.TRASHED, index.reviewState(image.path))
    }

    @Test
    fun `undo into an empty index puts the trashed file back with a row, and adds none for a kept one`() = test {
        val bad = image("bad.jpg", blurry(0.9f))
        val good = image("good.jpg", blurry(0.8f))
        val decision = apply(listOf(bad), listOf(good))
        index.forget(listOf(bad.path, good.path)) // a reinstall: the trash survives, the index does not

        assertEquals(emptyList<MediaRef>(), undo(decision))

        assertTrue(File(bad.path).exists())
        assertEquals(ReviewState.UNREVIEWED, index.reviewState(bad.path))
        assertEquals(listOf(bad), index.images()) // the kept image gets no row: its file never left, and a scan will find it
    }

    @Test
    fun `restoring into an empty index brings the file back and creates its row unreviewed`() = test {
        val image = image("a.jpg", blurry(0.9f))
        apply(listOf(image), emptyList())
        index.forget(listOf(image.path))

        assertEquals(listOf(image), restore(listOf(image)))

        assertTrue(File(image.path).exists())
        assertEquals(ReviewState.UNREVIEWED, index.reviewState(image.path))
        assertEquals(emptyList<Any>(), trashed())
    }

    @Test
    fun `restoring an image whose row has changed since is unreviewed, not trashed`() = test {
        val image = image("a.jpg", blurry(0.9f))
        apply(listOf(image), emptyList())
        index.record(image.copy(size = image.size + 1)) // the row no longer matches the file in the trash

        assertEquals(listOf(image), restore(listOf(image)))

        assertEquals(ReviewState.UNREVIEWED, index.reviewState(image.path))
    }

    @Test
    fun `undo leaves in the trash an image whose path is taken, and says so`() = test {
        val bad = image("bad.jpg", blurry(0.9f))
        val good = image("good.jpg", blurry(0.8f))
        val decision = apply(listOf(bad), listOf(good))
        File(bad.path).writeText("another file")

        assertEquals(listOf(bad), undo(decision))

        assertEquals("another file", File(bad.path).readText())
        assertEquals(ReviewState.TRASHED, index.reviewState(bad.path))
        assertEquals(listOf(bad), trashed().map { it.original })
        assertEquals(ReviewState.UNREVIEWED, index.reviewState(good.path))
    }

    @Test
    fun `restoring an image whose path is taken leaves it in the trash and trashed in the index`() = test {
        val image = image("a.jpg", blurry(0.9f))
        apply(listOf(image), emptyList())
        File(image.path).writeText("another file")

        assertEquals(emptyList<MediaRef>(), restore(listOf(image)))

        assertEquals(ReviewState.TRASHED, index.reviewState(image.path))
        assertEquals(listOf(image), trashed().map { it.original })
    }

    @Test
    fun `undo keeps a member kept in an earlier session kept, with the signals it was kept with`() = test {
        val best = image("DCIM/best.jpg", nearDuplicate("g", Role.BEST))
        val copy = image("DCIM/copy.jpg", nearDuplicate("g", Role.INFERIOR))
        apply(emptyList(), listOf(best)) // kept in an earlier session
        val kept = index.indexedMedia().single { it.ref.path == best.path }.seenWhenKept
        val detectors = index.keptDetectors(best.path)
        assertTrue(kept.isNotEmpty() && detectors.isNotEmpty())

        val p = page(Category.NEAR_DUPLICATE)
        val decision = applyPage(p, setOf(copy.path))
        assertEquals(ReviewState.KEPT, index.reviewState(best.path))
        assertEquals(emptyList<MediaRef>(), undo(decision))

        assertEquals(ReviewState.KEPT, index.reviewState(best.path))
        assertEquals(kept, index.indexedMedia().single { it.ref.path == best.path }.seenWhenKept)
        assertEquals(detectors, index.keptDetectors(best.path))
        assertEquals(ReviewState.UNREVIEWED, index.reviewState(copy.path))
        assertTrue(File(copy.path).exists())
    }

    /** Deleted in the gallery, then forgotten by a scan, while the page was open. */
    private fun vanish(image: MediaRef) = runBlocking {
        File(image.path).delete()
        index.forget(listOf(image.path))
    }

    @Test
    fun `a marked image that is gone from disk and index fails alone, and undo restores the others`() = test {
        val gone = image("a.jpg", blurry(0.9f))
        val other = image("b.jpg", blurry(0.8f))
        vanish(gone)

        val decision = apply(listOf(gone, other), emptyList())

        assertEquals(listOf(other), decision.trashed)
        assertEquals(listOf(gone), decision.failed)
        assertEquals(emptyList<MediaRef>(), undo(decision))
        assertTrue(File(other.path).exists())
        assertEquals(ReviewState.UNREVIEWED, index.reviewState(other.path))
        assertEquals(listOf(other), index.images())
    }

    @Test
    fun `an image to keep that is gone from disk and index is left out`() = test {
        val bad = image("bad.jpg", blurry(0.9f))
        val gone = image("a.jpg", blurry(0.8f))
        val good = image("b.jpg", blurry(0.7f))
        vanish(gone)

        val decision = apply(listOf(bad), listOf(gone, good))

        assertEquals(listOf(bad), decision.trashed)
        assertEquals(listOf(good), decision.kept)
        assertEquals(emptyList<MediaRef>(), decision.failed)
        assertEquals(ReviewState.KEPT, index.reviewState(good.path))
        assertEquals(emptyList<MediaRef>(), undo(decision))
        assertTrue(File(bad.path).exists())
        assertEquals(ReviewState.UNREVIEWED, index.reviewState(good.path))
    }

    @Test
    fun `a file on disk without a row moves nothing`() = test {
        val unknown = image("a.jpg", blurry(0.9f))
        val other = image("b.jpg", blurry(0.8f))
        index.forget(listOf(unknown.path))

        for ((toTrash, toKeep) in listOf(listOf(unknown, other) to emptyList(), listOf(other) to listOf(unknown))) {
            assertTrue(runCatching { apply(toTrash, toKeep) }.exceptionOrNull() is NoSuchElementException)
        }

        assertTrue(File(unknown.path).exists() && File(other.path).exists())
        assertEquals(emptyList<Any>(), trashed())
        assertEquals(ReviewState.UNREVIEWED, index.reviewState(other.path))
    }

    @Test
    fun `undo of a trashed image that was kept keeps it again, with the signals it was kept with`() = test {
        val image = image("a.jpg", blurry(0.9f))
        apply(emptyList(), listOf(image)) // kept in an earlier session
        val kept = index.keptSignals(image.path)
        val detectors = index.keptDetectors(image.path)
        assertTrue(kept.isNotEmpty() && detectors.isNotEmpty())

        val decision = apply(listOf(image), emptyList()) // from Storage, which lists kept files too
        assertEquals(emptyList<MediaRef>(), undo(decision))

        assertEquals(ReviewState.KEPT, index.reviewState(image.path))
        assertEquals(kept, index.keptSignals(image.path))
        assertEquals(detectors, index.keptDetectors(image.path))
        assertEquals(emptyList<ReviewGroup>(), page(Category.BLURRY).groups)
    }

    @Test
    fun `a kept image stays out for the first result of a detector that had not run when it was kept`() = test {
        val image = image("a.jpg", blurry(0.9f))
        apply(emptyList(), listOf(image))

        index.setSignals(image.path, "document", 1, listOf(Signal("document", 1, Category.DOCUMENT, 0.9f)))

        assertEquals(emptyList<ReviewGroup>(), page(Category.DOCUMENT).groups)
    }

    @Test
    fun `a kept image comes back when a group forms after that detector's first result`() = test {
        val image = image("DCIM/a.jpg", blurry(0.9f))
        apply(emptyList(), listOf(image))
        index.setSignals(image.path, "near_duplicate", 2, listOf(nearDuplicate("g", Role.BEST)))
        assertEquals(emptyList<ReviewGroup>(), page(Category.NEAR_DUPLICATE).groups)

        val best = image("DCIM/best.jpg", nearDuplicate("g", Role.BEST))
        index.setSignals(image.path, "near_duplicate", 2, listOf(nearDuplicate("g", Role.INFERIOR)))

        assertEquals(listOf(best, image), shown(page(Category.NEAR_DUPLICATE)))
    }

    @Test
    fun `undo of a keep made for a new signal brings the image back for it, and not for the old one`() = test {
        val exposure = Signal("exposure", 1, Category.BAD_EXPOSURE, 0.9f)
        val image = image("a.jpg", blurry(0.9f))
        index.setSignals(image.path, "exposure", 1, emptyList()) // ran, found nothing
        apply(emptyList(), listOf(image)) // kept for BLURRY
        index.setSignals(image.path, "exposure", 1, listOf(exposure)) // a new signal makes it a candidate again
        assertEquals(listOf(image), shown(page(Category.BAD_EXPOSURE)))

        val decision = applyPage(page(Category.BAD_EXPOSURE))
        assertEquals(emptyList<ReviewGroup>(), page(Category.BAD_EXPOSURE).groups)
        undo(decision)

        assertEquals(listOf(image), shown(page(Category.BAD_EXPOSURE)))
        assertEquals(ReviewState.KEPT, index.reviewState(image.path))
        assertEquals(emptyList<ReviewGroup>(), page(Category.BLURRY).groups)
    }

    @Test
    fun `undo of a keep leaves a file trashed since as the trash has it`() = test {
        val kept = image("DCIM/keep.jpg", blurry(0.9f))
        val marked = image("DCIM/trash.jpg", blurry(0.8f))
        val decision = apply(listOf(marked), listOf(kept))
        apply(listOf(kept), emptyList()) // from Storage, or from another category

        undo(decision)

        assertEquals(ReviewState.TRASHED, index.reviewState(kept.path))
        assertEquals(ReviewState.UNREVIEWED, index.reviewState(marked.path))
        assertEquals(listOf(marked), shown(page(Category.BLURRY)))
    }

    @Test
    fun `undo of a keep does not reset a row a scan recorded again with a new size`() = test {
        val image = image("a.jpg", blurry(0.9f))
        val decision = apply(emptyList(), listOf(image))
        val changed = image.copy(size = image.size + 5)
        index.record(changed) // a scan found the file changed
        index.setSignals(image.path, "blur", 1, listOf(blurry(0.9f)))

        undo(decision)

        assertEquals(listOf(changed), index.images())
        assertEquals(1, index.signals(image.path).size)
        assertEquals(ReviewState.UNREVIEWED, index.reviewState(image.path))
    }

    @Test
    fun `undo of a keep does not bring back a row a scan forgot`() = test {
        val image = image("a.jpg", blurry(0.9f))
        val decision = apply(emptyList(), listOf(image))
        index.forget(listOf(image.path)) // the file is gone

        assertEquals(emptyList<MediaRef>(), undo(decision))

        assertEquals(emptyList<MediaRef>(), index.images())
    }

    @Test
    fun `an apply that cannot read a row fails before it moves any file`() = test {
        val bad = image("bad.jpg", blurry(0.9f))
        val ghost = File(volume, "ghost.jpg").apply { writeText("x") }.toMediaRef() // never recorded

        runCatching { apply(listOf(bad), listOf(ghost)) }.also { assertTrue(it.isFailure) }

        assertTrue(File(bad.path).exists())
        assertEquals(ReviewState.UNREVIEWED, index.reviewState(bad.path))
    }

    @Test
    fun `undo makes unreviewed again a member the page kept for the first time`() = test {
        val best = image("DCIM/best.jpg", nearDuplicate("g", Role.BEST))
        val copy = image("DCIM/copy.jpg", nearDuplicate("g", Role.INFERIOR))

        val decision = applyPage(page(Category.NEAR_DUPLICATE), setOf(copy.path))
        assertEquals(ReviewState.KEPT, index.reviewState(best.path))
        undo(decision)

        assertEquals(ReviewState.UNREVIEWED, index.reviewState(best.path))
        assertEquals(emptySet<Any>(), index.indexedMedia().single { it.ref.path == best.path }.seenWhenKept)
    }

    @Test
    fun `a shorter retention counts the trashed images it would purge`() = test {
        val old = image("old.jpg", blurry(0.9f))
        val recent = image("recent.jpg", blurry(0.8f))
        apply(listOf(old, recent), emptyList())

        val inTenDays = Instant.now() + Duration.ofDays(10)

        assertEquals(2, expiring(Duration.ofDays(7), inTenDays))
        assertEquals(0, expiring(Duration.ofDays(14), inTenDays))
        assertEquals(0, expiring(Duration.ofDays(7)))
    }

    @Test
    fun `expiring only counts images whose trashed_at and seen_at both passed retention`() = test {
        val now = Instant.now()
        val trashRoot = File(volume, ".anteater-trash").apply { mkdirs() }
        val folder = File(trashRoot, "custom-item").apply { mkdirs() }
        val imgFile = File(folder, "custom.jpg").apply { writeText("data") }
        val props = Properties().apply {
            setProperty("path", "${volume.path}/DCIM/custom.jpg")
            setProperty("size", imgFile.length().toString())
            setProperty("mtime_ns", "1700000000000000000")
            // trashed 30 days ago, but only seen 5 days ago
            setProperty("trashed_at", (now - Duration.ofDays(30)).toString())
            setProperty("seen_at", (now - Duration.ofDays(5)).toString())
        }
        File(folder, "origin.properties").outputStream().use { props.store(it, null) }

        // Retention 14 days: trashed_at + 14d is in the past, but seen_at + 14d is in the future
        assertEquals(0, expiring(Duration.ofDays(14), now))

        // Retention 4 days: both trashed_at + 4d and seen_at + 4d are in the past
        assertEquals(1, expiring(Duration.ofDays(4), now))
    }

    @Test
    fun `purging deletes from the trash and forgets the image`() = test {
        val image = image("a.jpg", blurry(0.9f))
        apply(listOf(image), emptyList())

        purge(listOf(image))

        assertEquals(emptyList<Any>(), trashed())
        assertEquals(emptyList<MediaRef>(), index.images())
    }

    @Test
    fun `purging keeps the row of an image the trash could not delete`() = runBlocking {
        val stuck = image("a.jpg", blurry(0.9f))
        val deleted = image("b.jpg", blurry(0.8f))
        val real = AppTrash({ listOf(volume) })
        val review = Review(
            index,
            object : Trash by real {
                override suspend fun purge(images: List<MediaRef>) = real.purge(images - stuck)
            },
        )
        review.apply(listOf(stuck, deleted), emptyList())

        review.purge(listOf(stuck, deleted))

        assertEquals(listOf(stuck), review.trashed().map { it.original })
        assertEquals(ReviewState.TRASHED, index.reviewState(stuck.path))
        assertEquals(listOf(stuck), index.images())
    }

    /** Moves files for real, then stops at [gate] before it returns: the point where a scope that ends is felt. */
    private inner class GatedTrash(private val real: Trash, private val started: CompletableDeferred<Unit>, private val gate: CompletableDeferred<Unit>) : Trash by real {
        override suspend fun moveToTrash(images: List<MediaRef>) = real.moveToTrash(images).also { pause() }

        override suspend fun restore(images: List<MediaRef>) = real.restore(images).also { pause() }

        override suspend fun restoreItems(items: List<TrashedImage>) = real.restoreItems(items).also { pause() }

        private suspend fun pause() {
            started.complete(Unit)
            gate.await()
        }
    }

    /** Runs [action] on a review whose scope is cancelled once the files have moved, and lets it finish. */
    private fun cancelledAfterMoving(action: suspend Review.() -> Unit) = runBlocking {
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val review = Review(index, GatedTrash(AppTrash({ listOf(volume) }), started, gate))
        val job = launch { review.action() }
        started.await()
        job.cancel()
        gate.complete(Unit)
        job.join()
    }

    @Test
    fun `purging does not forget the row of a new file now at the path`() = test {
        val old = image("a.jpg", blurry(0.9f))
        apply(listOf(old), emptyList())
        val written = File(volume, "a.jpg").apply { writeText("a different picture") }.toMediaRef()
        index.record(written) // a new file at the trashed path: its row starts unreviewed
        index.setReviewState(written.path, ReviewState.KEPT)

        purge(listOf(old))

        assertEquals(emptyList<Any>(), trashed())
        assertEquals(listOf(written), index.images())
        assertEquals(ReviewState.KEPT, index.reviewState(written.path))
    }

    @Test
    fun `a scope that ends after the files moved still marks them trashed and kept`() {
        val trashed = image("a.jpg", blurry(0.9f))
        val kept = image("b.jpg", blurry(0.8f))

        cancelledAfterMoving { apply(listOf(trashed), listOf(kept)) }

        assertEquals(ReviewState.TRASHED, runBlocking { index.reviewState(trashed.path) })
        assertEquals(ReviewState.KEPT, runBlocking { index.reviewState(kept.path) })
    }

    @Test
    fun `a scope that ends after a restore still keeps the image`() {
        val image = image("a.jpg", blurry(0.9f))
        runBlocking { review.apply(listOf(image), emptyList()) }

        cancelledAfterMoving { restore(listOf(image)) }

        assertEquals(ReviewState.KEPT, runBlocking { index.reviewState(image.path) })
    }

    @Test
    fun `a scope that ends after an undo still makes the image unreviewed`() {
        val image = image("a.jpg", blurry(0.9f))
        val decision = runBlocking { review.apply(listOf(image), emptyList()) }

        cancelledAfterMoving { undo(decision) }

        assertEquals(ReviewState.UNREVIEWED, runBlocking { index.reviewState(image.path) })
    }

    /** Trashes "a.jpg", then a file equal to it in path, size and date, one decision each. */
    private suspend fun Review.trashEqualFiles(): List<Decision> {
        val ref = image("a.jpg", blurry(0.9f))
        val first = apply(listOf(ref), emptyList())
        val twin = File(volume, "a.jpg").apply { writeText("a.jpg") }
        Files.setLastModifiedTime(twin.toPath(), FileTime.from(ref.mtimeNs, TimeUnit.NANOSECONDS))
        assertEquals(ref, twin.toMediaRef())
        index.record(ref)
        return listOf(first, apply(listOf(ref), emptyList()))
    }

    @Test
    fun `undo restores the item its own decision made, not an equal file trashed before`() = test {
        val (first, second) = trashEqualFiles()

        undo(second)

        assertTrue(first.items.single().file.isFile)
        assertFalse(second.items.single().file.exists())
    }

    @Test
    fun `undo of two equal files counts the one that cannot come back`() = test {
        val (first, second) = trashEqualFiles()

        val stayed = undo(second.copy(trashed = first.trashed + second.trashed, items = first.items + second.items))

        assertEquals(first.trashed, stayed)
    }

    @Test
    fun `the ranking runs off the calling thread and gives the same results`() = test {
        image("a.jpg", blurry(0.9f))
        image("DCIM/d.jpg", duplicate("g", Role.BEST))
        image("DCIM/e.jpg", duplicate("g", Role.INFERIOR))
        val caller = Thread.currentThread()
        val readOn = mutableSetOf<Thread>()
        val spying = Review(index, AppTrash({ listOf(volume) }), thresholds = {
            readOn += Thread.currentThread()
            THRESHOLDS
        })

        val page = spying.page(Category.BLURRY)
        val overview = spying.overview()

        assertEquals(page, review.page(Category.BLURRY))
        assertEquals(overview, review.overview())
        assertEquals(review.counts(), spying.counts(THRESHOLDS))
        assertTrue(readOn.isNotEmpty() && caller !in readOn)
    }

    /** Writes behind the index's back, so its version stays: a review that reads the index again sees it, a cached one does not. */
    private fun blurryCount(overview: Overview) = overview.categories.single { it.category == Category.BLURRY }.count

    private suspend fun trashUnseen(image: MediaRef) = index.database.dao().setReviewState(image.path, ReviewState.TRASHED.value)

    @Test
    fun `a cached review does not see a change that bypasses the index version, until a write`() = test {
        val a = image("a.jpg", blurry(0.9f))
        val before = overview()

        trashUnseen(a)

        assertEquals(before, overview())
        index.excludeFolder("/elsewhere")
        assertEquals(0, overview().categories.single { it.category == Category.BLURRY }.count)
    }

    @Test
    fun `audio neither invalidates the photos' ranking nor shows in a page before it has its own`() = test {
        val a = image("a.jpg", blurry(0.9f))
        val before = overview()
        trashUnseen(a)

        val song = audio("Music/song.mp3", 10)
        audio("Music/copy.mp3", 10)
        index.setSignals(song.path, "exact_duplicate", 1, listOf(duplicate("g", Role.INFERIOR)))
        index.setReviewState(song.path, ReviewState.UNREVIEWED)

        assertEquals(emptyList<ReviewGroup>(), page(Category.EXACT_DUPLICATE, mediaType = MediaType.AUDIO).groups)
        assertEquals(emptyList<ReviewGroup>(), page(Category.EXACT_DUPLICATE, mediaType = MediaType.FILE).groups)
        assertEquals(before, overview())
    }

    @Test
    fun `opening a category after the home reuses the ranking the home computed`() = test {
        val a = image("a.jpg", blurry(0.9f))
        overview()

        trashUnseen(a)

        assertEquals(listOf(a), shown(page(Category.BLURRY)))
    }

    @Test
    fun `a threshold change ranks again from the cached images and excluded folders without reading the index`() = test {
        val a = image("a.jpg", blurry(0.9f))
        val b = image("b/b.jpg", blurry(0.5f))
        overview()
        thresholds = THRESHOLDS + (Category.BLURRY to 0.4f)
        val fresh = Review(index, AppTrash({ listOf(volume) }), thresholds = { thresholds })
        val expected = fresh.counts()

        trashUnseen(a)
        index.database.dao().insertExcludedFolder(ExcludedFolderRow(File(b.path).parent!!))

        assertEquals(expected, counts())
        assertEquals(2, expected.getValue(Category.BLURRY))
    }

    @Test
    fun `a ranking the system took back is read again from the index`() = test {
        val a = image("a.jpg", blurry(0.9f))
        overview()
        trashUnseen(a)

        dropRanking()

        assertEquals(0, blurryCount(overview()))
    }

    @Test
    fun `a write during the read leaves the ranking for the next read to replace`() = test {
        val a = image("a.jpg", blurry(0.9f))
        readImages = { index.indexedMedia().also { index.setReviewState(a.path, ReviewState.TRASHED) } }
        assertEquals(1, blurryCount(overview()))

        readImages = index::indexedMedia

        assertEquals(0, blurryCount(overview()))
    }

    @Test
    fun `a read that a write overtakes does not replace the ranking stored after the write`() = test {
        val a = image("a.jpg", blurry(0.9f))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = AtomicBoolean(true)
        readImages = {
            if (first.getAndSet(false)) {
                entered.complete(Unit)
                release.await()
            }
            index.indexedMedia()
        }
        coroutineScope {
            val slow = async { overview() }
            entered.await()
            index.excludeFolder("/elsewhere")
            overview()
            release.complete(Unit)
            slow.await()
        }

        trashUnseen(a)

        assertEquals(1, blurryCount(overview()))
    }

    @Test
    fun `changing the thresholds map after a call does not change what the cache holds for it`() = test {
        image("a.jpg", blurry(0.9f))
        image("b.jpg", blurry(0.5f))
        val mutable = (THRESHOLDS + (Category.BLURRY to 0.4f)).toMutableMap()
        assertEquals(2, counts(mutable).getValue(Category.BLURRY))

        mutable[Category.BLURRY] = 0.95f

        assertEquals(0, counts(mutable).getValue(Category.BLURRY))
    }

    @Test
    fun `a cached review gives what a fresh one gives after every kind of write`() = test {
        val a = image("a.jpg", blurry(0.9f))
        val b = image("DCIM/b.jpg", duplicate("g", Role.BEST))
        val c = image("DCIM/c.jpg", duplicate("g", Role.INFERIOR))
        val d = image("other/d.jpg", nearDuplicate("n", Role.BEST))
        val e = image("other/e.jpg", nearDuplicate("n", Role.INFERIOR), blurry(0.3f))
        val writes: List<suspend () -> Unit> = listOf(
            { image("f.jpg", blurry(0.95f)) },
            { index.setSignals(a.path, "blur", 1, listOf(blurry(0.2f))) },
            { apply(listOf(c), listOf(e)) },
            { undo(apply(listOf(a), listOf(b))) },
            { restore(listOf(c)) },
            { thresholds = THRESHOLDS + (Category.BLURRY to 0.25f) },
            { excludeFolderOf(d) },
            { removeExcludedFolder(File(d.path).parent!!) },
            { index.setReviewState(e.path, ReviewState.UNREVIEWED) },
            { index.forgetAnalyses(listOf(e.path), listOf("near_duplicate")) },
            { index.record(File(a.path).apply { appendText(" edited") }.toMediaRef()) },
            { index.forget(listOf(b.path)) },
            { thresholds = THRESHOLDS },
        )
        for (write in writes) {
            write()
            val fresh = Review(index, AppTrash({ listOf(volume) }), thresholds = { thresholds })
            assertEquals(fresh.overview(), overview())
            assertEquals(fresh.counts(THRESHOLDS), counts(THRESHOLDS))
            for (category in Category.entries) {
                assertEquals(fresh.page(category), page(category))
            }
            assertEquals(fresh.counts(), counts())
        }
    }

    @Test
    fun `a video is in no category and no figure, and it is on the storage map until it is trashed or its folder is excluded`() = runBlocking {
        val photo = image("DCIM/a.jpg", blurry(0.9f))
        val video = File(volume, "DCIM/clip.mp4").apply { writeText("clip") }.toMediaRef(MediaType.VIDEO)
        index.record(video)
        index.setSignals(video.path, "blur", 1, listOf(blurry(0.9f)))

        val overview = review.overview()

        assertEquals(1, overview.categories.single { it.category == Category.BLURRY }.count)
        assertEquals(photo.size, overview.freeableBytes)
        assertEquals(listOf(photo, video), review.notTrashedMedia())

        index.setReviewState(video.path, ReviewState.TRASHED)
        assertEquals(listOf(photo), review.notTrashedMedia())

        index.setReviewState(video.path, ReviewState.UNREVIEWED)
        review.excludeFolder(File(video.path).parent!!)
        assertEquals(emptyList<MediaRef>(), review.notTrashedMedia())
    }

    private fun video(path: String, bytes: Int): MediaRef = runBlocking {
        val file = File(volume, path).apply {
            parentFile!!.mkdirs()
            writeBytes(ByteArray(bytes))
        }
        file.toMediaRef(MediaType.VIDEO).also { index.record(it) }
    }

    private fun duplicateVideo(path: String, bytes: Int, group: String, role: Role): MediaRef = video(path, bytes).also { runBlocking { index.setSignals(it.path, "exact_duplicate", 1, listOf(duplicate(group, role))) } }

    @Test
    fun `exact duplicate videos are a category of the videos, counted apart from the photos`() = test {
        val photo = image("DCIM/a.jpg", duplicate("p", Role.BEST))
        val photoCopy = image("Download/a.jpg", duplicate("p", Role.INFERIOR))
        duplicateVideo("DCIM/Camera/clip.mp4", 300, "v", Role.BEST)
        val copy = duplicateVideo("Download/clip.mp4", 300, "v", Role.INFERIOR)

        val videos = overview(MediaType.VIDEO)
        val photos = overview()

        assertEquals(listOf(Category.EXACT_DUPLICATE, Category.NEAR_DUPLICATE, Category.BLURRY, Category.BAD_EXPOSURE, Category.FORWARDED, Category.TAKES, Category.SHORT_CLIPS), videos.categories.map { it.category })
        assertEquals(listOf(1, 0, 0, 0, 0, 0, 0), videos.categories.map { it.count })
        assertEquals(copy.size, videos.freeableBytes)
        assertEquals(1, photos.categories.single { it.category == Category.EXACT_DUPLICATE }.count)
        assertEquals(photoCopy.size, photos.freeableBytes)
        assertEquals(listOf(photo, photoCopy), shown(page(Category.EXACT_DUPLICATE)))
    }

    @Test
    fun `a favourite video copy stays a candidate, is flagged and its group comes after the same group without one`() = test {
        duplicateVideo("DCIM/Camera/a.mp4", 300, "fav", Role.BEST)
        val favourite = duplicateVideo("Download/a.mp4", 300, "fav", Role.INFERIOR)
        duplicateVideo("DCIM/Camera/b.mp4", 300, "plain", Role.BEST)
        val other = duplicateVideo("Download/b.mp4", 300, "plain", Role.INFERIOR)
        favorites = setOf(favourite.path)

        val copies = page(Category.EXACT_DUPLICATE, mediaType = MediaType.VIDEO).groups.flatMap { it.images }.filter { it.isCandidate }

        assertEquals(listOf(other, favourite), copies.map { it.image })
        assertEquals(listOf(false, true), copies.map { it.isFavorite })
        assertEquals(2, overview(MediaType.VIDEO).categories.single { it.category == Category.EXACT_DUPLICATE }.count)
    }

    @Test
    fun `a group of videos is a page with its best copy beside the copies to trash`() = test {
        val best = duplicateVideo("DCIM/Camera/clip.mp4", 300, "v", Role.BEST)
        val copy = duplicateVideo("WhatsApp/Media/WhatsApp Video/Sent/clip.mp4", 300, "v", Role.INFERIOR)

        val items = page(Category.EXACT_DUPLICATE, mediaType = MediaType.VIDEO).groups.single().images

        assertEquals(listOf(best, copy), items.map { it.image })
        assertEquals(listOf(true, false), items.map { it.isBest })
        assertEquals(listOf(false, true), items.map { it.suggestTrash })
    }

    @Test
    fun `the videos' list holds only the categories with a video detector`() = test {
        val clip = video("DCIM/clip.mp4", 100)
        index.setSignals(clip.path, "blur", 1, listOf(blurry(0.9f)))

        assertEquals(
            listOf(Category.EXACT_DUPLICATE, Category.NEAR_DUPLICATE, Category.BLURRY, Category.BAD_EXPOSURE, Category.FORWARDED, Category.TAKES, Category.SHORT_CLIPS),
            overview(MediaType.VIDEO).categories.map { it.category },
        )
    }

    @Test
    fun `a video is listed at its own threshold, which the photos' threshold cannot raise past it`() = test {
        val clip = video("DCIM/clip.mp4", 100)
        index.setSignals(clip.path, "blur", 1, listOf(blurry(0.2f)))
        image("a.jpg", blurry(0.2f))
        suspend fun blurryVideos() = overview(MediaType.VIDEO).categories.single { it.category == Category.BLURRY }.count

        thresholds = THRESHOLDS + (Category.BLURRY to 1f)

        assertEquals(1, blurryVideos()) // 0.2 is past the video threshold of 0.15
        assertEquals(0, overview().categories.single { it.category == Category.BLURRY }.count)
        videoThresholds = VIDEO_THRESHOLDS + (Category.BLURRY to 0.3f)
        assertEquals(0, blurryVideos())
        assertEquals(1, counts(thresholds, VIDEO_THRESHOLDS, MediaType.VIDEO)[Category.BLURRY])
    }

    @Test
    fun `the videos' similar copies threshold unmarks the weaker copies and hides the weaker groups, and the photos' leaves them alone`() = test {
        fun clip(path: String, group: String, role: Role, score: Float) = video(path, 100).also { v ->
            runBlocking { index.setSignals(v.path, "near_duplicate", 5, listOf(nearDuplicate(group, role, score))) }
        }
        clip("DCIM/a.mp4", "strong", Role.BEST, 0f)
        val close = clip("Download/a.mp4", "strong", Role.INFERIOR, 0.95f)
        clip("Download/a2.mp4", "strong", Role.INFERIOR, 0.6f)
        clip("DCIM/b.mp4", "weak", Role.BEST, 0f)
        clip("Download/b.mp4", "weak", Role.INFERIOR, 0.55f)
        image("p.jpg", nearDuplicate("photos", Role.BEST))
        image("q.jpg", nearDuplicate("photos", Role.INFERIOR, 0.55f))
        suspend fun groups() = page(Category.NEAR_DUPLICATE, mediaType = MediaType.VIDEO).groups
        suspend fun photos() = page(Category.NEAR_DUPLICATE).groups.map { it.id }

        thresholds = THRESHOLDS + (Category.NEAR_DUPLICATE to 1f)
        assertEquals(setOf("strong", "weak"), groups().map { it.id }.toSet())
        assertEquals(emptyList<String>(), photos())

        thresholds = THRESHOLDS
        videoThresholds = VIDEO_THRESHOLDS + (Category.NEAR_DUPLICATE to 0.7f)
        assertEquals(listOf("strong"), groups().map { it.id })
        assertEquals(listOf(close), groups().single().images.filter { it.suggestTrash }.map { it.image })
        assertEquals(listOf("photos"), photos())
    }

    @Test
    fun `a video of a group carries what the index read of it, so the page can draw the placeholder of one that cannot be read`() = test {
        val best = duplicateVideo("DCIM/Camera/clip.mov", 300, "v", Role.BEST)
        val copy = duplicateVideo("Download/clip.mov", 300, "v", Role.INFERIOR)
        index.setUnreadable(copy.path)
        index.setVideoMetadata(best.path, VideoMetadata(3840, 2160, 61_000, 30.0, 1000, true, "video/avc", false, null, null))

        val items = page(Category.EXACT_DUPLICATE, mediaType = MediaType.VIDEO).groups.single().images

        assertEquals(listOf(best, copy), items.map { it.image })
        assertEquals(listOf(false, true), items.map { it.unreadable })
        assertEquals(listOf(61_000L, null), items.map { it.durationMs })
        assertEquals(listOf(3840L * 2160, null), items.map { it.pixels }) // the best copy's tile loops a preview (docs/design.md §8)
    }

    @Test
    fun `trashing the copy of a video group empties the category, and undo brings it back`() = test {
        duplicateVideo("DCIM/Camera/clip.mp4", 300, "v", Role.BEST)
        val copy = duplicateVideo("Download/clip.mp4", 300, "v", Role.INFERIOR)

        val decision = applyPage(page(Category.EXACT_DUPLICATE, mediaType = MediaType.VIDEO), setOf(copy.path))

        assertEquals(listOf(copy), decision.trashed)
        assertEquals(0, overview(MediaType.VIDEO).categories.single { it.category == Category.EXACT_DUPLICATE }.count)
        undo(decision)
        assertEquals(1, overview(MediaType.VIDEO).categories.single { it.category == Category.EXACT_DUPLICATE }.count)
    }

    private fun take(path: String, role: Role = Role.TAKE, group: String = "t", bytes: Int = 300): MediaRef = video(path, bytes).also {
        runBlocking { index.setSignals(it.path, "takes", 1, listOf(Signal("takes", 1, Category.TAKES, 1f, mapOf(GROUP_KEY to group, ROLE_KEY to role.value, "takes" to "3")))) }
    }

    @Test
    fun `a page of video copies holds 15 groups, whatever the number of copies in them`() = test {
        // Groups of 4, so 15 of them hold 60 videos, past the 48 images of a page of photos.
        repeat(20) {
            duplicateVideo("DCIM/Camera/v$it.mp4", 300, "exact$it", Role.BEST)
            video("DCIM/Camera/n$it.mp4", 300).also { v -> runBlocking { index.setSignals(v.path, "near_duplicate", 2, listOf(nearDuplicate("near$it", Role.BEST))) } }
            for (copy in 1..3) {
                duplicateVideo("Download/v$it-$copy.mp4", 300, "exact$it", Role.INFERIOR)
                video("Download/n$it-$copy.mp4", 300).also { v -> runBlocking { index.setSignals(v.path, "near_duplicate", 2, listOf(nearDuplicate("near$it", Role.INFERIOR, 1f))) } }
            }
        }

        for (category in listOf(Category.EXACT_DUPLICATE, Category.NEAR_DUPLICATE)) {
            val groups = page(category, mediaType = MediaType.VIDEO).groups
            assertEquals(15, groups.size)
            assertEquals(60, groups.sumOf { it.images.size })
        }
    }

    @Test
    fun `a page of short clips, blurry, badly exposed or forwarded videos holds 16 videos`() = test {
        val signals = listOf(
            Signal("short_clips", 1, Category.SHORT_CLIPS, 0.9f),
            Signal("blur", 1, Category.BLURRY, 1f),
            Signal("exposure", 1, Category.BAD_EXPOSURE, 1f),
            Signal("forwarded", 2, Category.FORWARDED, 1f),
        )
        repeat(30) { i -> video("DCIM/Camera/clip$i.mp4", 300).also { v -> runBlocking { signals.forEach { index.setSignals(v.path, it.detectorId, it.detectorVersion, listOf(it)) } } } }

        for (category in listOf(Category.SHORT_CLIPS, Category.BLURRY, Category.BAD_EXPOSURE, Category.FORWARDED)) {
            assertEquals(category.name, 16, page(category, mediaType = MediaType.VIDEO).groups.size)
            assertEquals(category.name, 30, page(category, mediaType = MediaType.VIDEO).remaining)
        }
    }

    @Test
    fun `a group of takes left with one take after the other went to the trash is not offered`() = test {
        val first = take("DCIM/Camera/1.mp4")
        take("DCIM/Camera/2.mp4")

        apply(listOf(first), emptyList())

        assertEquals(emptyList<ReviewGroup>(), page(Category.TAKES, mediaType = MediaType.VIDEO).groups)
        assertEquals(0, overview(MediaType.VIDEO).categories.single { it.category == Category.TAKES }.count)
    }

    @Test
    fun `largest first puts the takes that free the most first`() = test {
        take("DCIM/Camera/a1.mp4", group = "small", bytes = 100)
        take("DCIM/Camera/a2.mp4", group = "small", bytes = 100)
        take("DCIM/Camera/b1.mp4", group = "big", bytes = 900)
        take("DCIM/Camera/b2.mp4", group = "big", bytes = 900)

        assertEquals(listOf("big", "small"), page(Category.TAKES, grouping = ReviewOrder.SIZE, mediaType = MediaType.VIDEO).groups.map { it.id })
    }

    @Test
    fun `the suggested order puts a group of takes with a large video before groups of small ones`() = test {
        take("DCIM/Camera/a1.mp4", group = "small", bytes = 100)
        take("DCIM/Camera/a2.mp4", group = "small", bytes = 100)
        take("DCIM/Camera/c1.mp4", group = "smaller", bytes = 50)
        take("DCIM/Camera/c2.mp4", group = "smaller", bytes = 50)
        take("DCIM/Camera/b1.mp4", group = "big", bytes = 900)
        take("DCIM/Camera/b2.mp4", group = "big", bytes = 10)

        assertEquals(listOf("big", "small", "smaller"), page(Category.TAKES, mediaType = MediaType.VIDEO).groups.map { it.id })
    }

    @Test
    fun `the takes of one moment are a page of videos where every take counts and none is preselected`() = test {
        val takes = listOf(take("DCIM/Camera/1.mp4", Role.SHORT_TAKE), take("DCIM/Camera/2.mp4"), take("DCIM/Camera/3.mp4"))

        val page = page(Category.TAKES, mediaType = MediaType.VIDEO)
        val items = page.groups.single().images

        assertEquals(takes.toSet(), items.map { it.image }.toSet())
        assertTrue(items.none { it.suggestTrash || it.isBest })
        assertTrue(items.all { it.isCandidate })
        assertEquals(3, page.remaining)
        assertEquals(3, overview(MediaType.VIDEO).categories.single { it.category == Category.TAKES }.count)
        assertFalse("a category of videos only has no row on the Photos tab", overview().categories.any { it.category == Category.TAKES })
    }

    @Test
    fun `skipping a group of takes takes its takes off what is left`() = test {
        take("DCIM/Camera/1.mp4")
        take("DCIM/Camera/2.mp4")

        assertEquals(0, page(Category.TAKES, skipped = setOf("t"), mediaType = MediaType.VIDEO).remaining)
    }

    @Test
    fun `applying a page of takes with none marked keeps them all`() = test {
        take("DCIM/Camera/1.mp4")
        take("DCIM/Camera/2.mp4")

        val decision = applyPage(page(Category.TAKES, mediaType = MediaType.VIDEO), emptySet())

        assertEquals(2, decision.kept.size)
        assertEquals(0, overview(MediaType.VIDEO).categories.single { it.category == Category.TAKES }.count)
    }

    @Test
    fun `largest videos lists every unreviewed video by size, the trashed, kept and excluded ones left out`() = test {
        val small = video("Movies/small.mp4", 10)
        val big = video("Movies/big.mp4", 300)
        val middle = video("Movies/middle.mp4", 50)
        val kept = video("Movies/kept.mp4", 400)
        val trashed = video("Movies/trashed.mp4", 500)
        val hidden = video("Family/hidden.mp4", 600)
        image("DCIM/a.jpg", blurry(0.9f))
        index.setReviewState(kept.path, ReviewState.KEPT)
        index.setReviewState(trashed.path, ReviewState.TRASHED)
        excludeFolder(File(hidden.path).parent!!)

        assertEquals(listOf(big, middle, small), largestVideos().map { it.video })
    }

    @Test
    fun `largest videos flags a favourite and keeps its place by size, and marks an unreadable one`() = test {
        val big = video("Movies/big.mp4", 300)
        val broken = video("Movies/broken.mp4", 200)
        val small = video("Movies/small.mp4", 10)
        index.setUnreadable(broken.path)
        index.setVideoMetadata(small.path, VideoMetadata(1920, 1080, 61_000, 30.0, 1000, true, "video/avc", false, null, null))
        favorites = setOf(big.path)

        val items = largestVideos()

        assertEquals(listOf(big, broken, small), items.map { it.video })
        assertEquals(listOf(true, false, false), items.map { it.isFavorite })
        assertEquals(listOf(false, true, false), items.map { it.unreadable })
        assertEquals(listOf(null, null, 61_000L), items.map { it.durationMs })
        assertEquals(listOf(null, null, 1920L * 1080), items.map { it.pixels }) // its tile loops the file (docs/design.md §8)
    }

    @Test
    fun `trashing and keeping videos works as for images, and undo puts them back in the list`() = test {
        val big = video("Movies/big.mp4", 300)
        val middle = video("Movies/middle.mp4", 50)
        val small = video("Movies/small.mp4", 10)

        val decision = apply(listOf(big), listOf(middle))

        assertEquals(listOf(big), decision.trashed)
        assertEquals(listOf(small), largestVideos().map { it.video })
        assertFalse(File(big.path).exists())

        undo(decision)

        assertEquals(listOf(big, middle, small), largestVideos().map { it.video })
        assertTrue(File(big.path).exists())
    }

    private fun file(path: String, bytes: Int): MediaRef = runBlocking {
        val file = File(volume, path).apply {
            parentFile!!.mkdirs()
            writeBytes(ByteArray(bytes))
        }
        file.toMediaRef(MediaType.FILE).also { index.record(it) }
    }

    private fun audio(path: String, bytes: Int): MediaRef = runBlocking {
        val file = File(volume, path).apply {
            parentFile!!.mkdirs()
            writeBytes(ByteArray(bytes))
        }
        file.toMediaRef(MediaType.AUDIO).also { index.record(it) }
    }

    private fun voiceNote(path: String, bytes: Int, modified: String): MediaRef = runBlocking {
        val file = File(volume, path).apply {
            parentFile!!.mkdirs()
            writeBytes(ByteArray(bytes))
            setLastModified(Instant.parse("${modified}T12:00:00Z").toEpochMilli())
        }
        file.toMediaRef(MediaType.AUDIO).also { index.record(it) }
    }

    /** What Storage lists of [type], read with every codec at hand. */
    private suspend fun Review.listed(type: MediaType, held: Set<String> = emptySet()) = storage(36, true, { true }, held).filter { it.file.mediaType == type }

    @Test
    fun `Storage lists every audio file not in the trash by size, then path, outside excluded and hidden folders`() = test {
        val small = audio("Music/small.mp3", 10)
        val big = audio("Music/big.wav", 300)
        val tieB = audio("Music/b.mp3", 50)
        val tieA = audio("Music/a.mp3", 50)
        val kept = audio("Music/kept.mp3", 400)
        index.setReviewState(kept.path, ReviewState.KEPT)
        index.setReviewState(audio("Music/trashed.mp3", 500).path, ReviewState.TRASHED)
        audio("Family/excluded.mp3", 600)
        audio("WhatsApp/Backups/hidden.opus", 700)
        excludeFolder(File(volume, "Family").path)

        val listed = listed(MediaType.AUDIO)

        assertEquals(listOf(kept, big, tieA, tieB, small), listed.map { it.file })
        assertEquals(listOf(true, false, false, false, false), listed.map { it.kept })
    }

    @Test
    fun `Storage carries the duration the scan read, and none before it does`() = test {
        val read = audio("Music/read.mp3", 300)
        audio("Music/unread.mp3", 200)
        index.batch(listOf(read.path)) { index.setDuration(read.path, 42_000) }

        assertEquals(listOf(42_000L, null), listed(MediaType.AUDIO).map { it.durationMs })
    }

    @Test
    fun `Storage says what compressing a photo saves, at the next level for one compressed already, and nothing once none is left`() = test {
        suspend fun jpeg(name: String, marker: String?): MediaRef {
            val ref = file("DCIM/$name", 8_000).copy(mediaType = MediaType.IMAGE)
            index.forget(listOf(ref.path))
            index.record(ref)
            index.setJpegBeforeScan(ref.path, JpegInfo(JpegStatus.ELIGIBLE, quality = 95, marker = marker?.let { Marker(1, it, null) }), 4000, 3000)
            return ref
        }
        val fresh = jpeg("fresh.jpg", null)
        val once = jpeg("once.jpg", "balanced")
        val smallest = jpeg("smallest.jpg", "smallest")

        val savings = listed(MediaType.IMAGE).associate { it.file.path to (it.compressed to it.saving) }

        assertTrue(savings.getValue(fresh.path).let { (compressed, saving) -> !compressed && saving > 0 })
        assertTrue(savings.getValue(once.path).let { (compressed, saving) -> compressed && saving > 0 })
        assertEquals(true to 0L, savings.getValue(smallest.path))
        // A photo a batch holds is not offered again.
        assertEquals(listOf(0L, 0L, 0L), listed(MediaType.IMAGE, held = setOf(fresh.path, once.path, smallest.path)).map { it.saving })
    }

    @Test
    fun `the sources tell voice notes and chat audio from the rest by folder and name`() = test {
        val whatsapp = "Android/media/com.whatsapp/WhatsApp/Media"
        val note = audio("$whatsapp/WhatsApp Voice Notes/202601/PTT-20260102-WA0001.opus", 60)
        val business = audio("Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Voice Notes/x.opus", 50)
        val copied = audio("Download/PTT-20260103-WA0002.opus", 40)
        val forwarded = audio("$whatsapp/WhatsApp Audio/AUD-20260102-WA0003.m4a", 30)
        val telegram = audio("Telegram/Telegram Audio/song.mp3", 20)
        val music = audio("Music/PTT-song.mp3", 10)

        val bySource = listed(MediaType.AUDIO).groupBy({ it.source }, { it.file })

        assertEquals(listOf(note, business, copied), bySource[AudioSource.VOICE_NOTES])
        assertEquals(listOf(forwarded, telegram), bySource[AudioSource.CHAT])
        assertEquals(listOf(music), bySource[AudioSource.OTHER])
        assertEquals(
            mapOf(AudioSource.VOICE_NOTES to FileCount(3, 150), AudioSource.CHAT to FileCount(2, 50), AudioSource.OTHER to FileCount(1, 10)),
            audioSummary(),
        )
    }

    @Test
    fun `the day of an audio file is the one in its voice note name, in any case, before its mtime`() = test {
        // A restore of a WhatsApp backup gives every voice note the mtime of the restore.
        voiceNote("Voice/PTT-20260105-WA0001.opus", 90, "2026-03-20")
        voiceNote("Music/big.mp3", 80, "2026-03-02")
        voiceNote("Voice/PTT-20260231-WA0002.opus", 50, "2026-02-01") // not a date
        voiceNote("Download/ptt-20260107-wa0001.opus", 10, "2026-03-20")

        assertEquals(listOf("2026-01-05", "2026-03-02", "2026-02-01", "2026-01-07"), listed(MediaType.AUDIO).map { it.day.toString() })
    }

    @Test
    fun `settings, the storage map and the hidden folder switches count audio`() = test {
        audio("Music/a.mp3", 100)
        audio("WhatsApp/Backups/b.opus", 40)
        index.setReviewState(audio("Music/kept.mp3", 5).path, ReviewState.KEPT)
        index.setReviewState(audio("Music/trashed.mp3", 500).path, ReviewState.TRASHED)
        file("Download/a.pdf", 10)

        assertEquals(IndexedFiles(count = 3, bytes = 145, hidden = 1), indexedAudio())
        assertEquals(listOf("Music" to 105L), visibleAudioTotals().map { it.folder.removePrefix("${volume.path}/") to it.bytes })
        assertEquals(listOf(HiddenFolderSummary("whatsapp_backups", 1, 40)), hiddenFolderSummaries())
    }

    @Test
    fun `Storage lists every file not in the trash by size, then path, with its kind, outside excluded and hidden folders`() = test {
        val small = file("Download/small.pdf", 10)
        val big = file("Download/big.zip", 300)
        val tieB = file("Download/b.apk", 50)
        val tieA = file("Download/a.bin", 50)
        val kept = file("Download/kept.pdf", 400)
        val trashed = file("Download/trashed.pdf", 500)
        file("Family/excluded.pdf", 600)
        file("WhatsApp/Databases/msgstore.db.crypt14", 700)
        index.setReviewState(kept.path, ReviewState.KEPT)
        index.setReviewState(trashed.path, ReviewState.TRASHED)
        excludeFolder(File(volume, "Family").path)

        val listed = listed(MediaType.FILE)

        assertEquals(listOf(kept, big, tieA, tieB, small), listed.map { it.file })
        assertEquals(listOf(FileKind.DOCUMENT, FileKind.ARCHIVE, FileKind.OTHER, FileKind.APK, FileKind.DOCUMENT), listed.map { it.kind })
    }

    @Test
    fun `trashing a file moves it to the trash and off Storage, and undo puts it back`() = test {
        val big = file("Download/big.zip", 300)
        val small = file("Download/small.pdf", 10)

        val decision = apply(listOf(big), emptyList())

        assertEquals(listOf(big), decision.trashed)
        assertFalse(File(big.path).exists())
        assertEquals(listOf(small), listed(MediaType.FILE).map { it.file })
        assertEquals(MediaType.FILE, trashed().single().original.mediaType)

        undo(decision)

        assertTrue(File(big.path).exists())
        assertEquals(listOf(big, small), listed(MediaType.FILE).map { it.file })
    }

    @Test
    fun `the file summary counts the unreviewed files of each kind`() = test {
        file("Download/a.pdf", 10)
        file("Documents/b.pdf", 20)
        file("Download/c.zip", 300)
        val kept = file("Download/kept.pdf", 400)
        file("Family/excluded.pdf", 600)
        file("Pictures/.thumbnails/cache.bin", 50)
        video("Movies/clip.mp4", 800)
        index.setReviewState(kept.path, ReviewState.KEPT)
        excludeFolder(File(volume, "Family").path)

        assertEquals(mapOf(FileKind.DOCUMENT to FileCount(2, 30), FileKind.ARCHIVE to FileCount(1, 300)), fileSummary())

        shownHidden = setOf("dot_folders")
        assertEquals(FileCount(1, 50), fileSummary()[FileKind.OTHER])
    }

    @Test
    fun `hidden app folders leave out files from counts and lists until shown, without touching photos or videos`() = test {
        fun recordFile(rel: String, size: Int, type: MediaType = MediaType.FILE) = File(volume, rel).run {
            parentFile!!.mkdirs()
            writeBytes(ByteArray(size))
            toMediaRef(type)
        }
        val db = recordFile("WhatsApp/Databases/msgstore.db.crypt14", 300)
        val dotDb = recordFile("WhatsApp/Databases/.old/older.crypt14", 200)
        val dotFile = recordFile("Pictures/.thumbnails/cache.bin", 50)
        val doc = recordFile("Download/report.pdf", 100)
        val trashedDot = recordFile("Pictures/.thumbnails/trashed.bin", 999)
        val voice = recordFile("Pictures/.thumbnails/voice.opus", 70, MediaType.AUDIO)
        val photo = image("Pictures/.thumbnails/pic.jpg", blurry(0.9f))
        val clip = recordFile("WhatsApp/Backups/clip.mp4", 400, MediaType.VIDEO)
        index.recordAll(listOf(db, dotDb, dotFile, doc, trashedDot, clip, voice))
        index.setReviewState(trashedDot.path, ReviewState.TRASHED)

        // Photos and videos in hidden folders are never hidden.
        assertEquals(setOf(photo, clip), notTrashedMedia().toSet())
        assertEquals(listOf(doc), notTrashedFiles())
        assertEquals(
            listOf(
                HiddenFolderSummary("whatsapp_databases", count = 2, bytes = 500),
                HiddenFolderSummary("dot_folders", count = 3, bytes = 320),
            ),
            hiddenFolderSummaries(),
        )

        // Turning a rule off shows its files at once, while a doubly-matched file waits for both.
        shownHidden = setOf("whatsapp_databases")
        assertEquals(setOf(db, doc), notTrashedFiles().toSet())

        shownHidden = setOf("whatsapp_databases", "dot_folders")
        assertEquals(setOf(db, dotDb, dotFile, doc), notTrashedFiles().toSet())
    }

    @Test
    fun `file totals for the map leave out excluded and hidden folders, and Settings counts every file and the hidden ones apart`() = test {
        fun recordFile(rel: String, size: Int) = File(volume, rel).run {
            parentFile!!.mkdirs()
            writeBytes(ByteArray(size))
            toMediaRef(MediaType.FILE)
        }
        val db = recordFile("WhatsApp/Databases/msgstore.db.crypt14", 300)
        val dot = recordFile("Pictures/.thumbnails/cache.bin", 50)
        val doc = recordFile("Download/report.pdf", 100)
        val excludedDoc = recordFile("Download/Old/old.pdf", 10)
        val trashed = recordFile("Download/gone.pdf", 999)
        index.recordAll(listOf(db, dot, doc, excludedDoc, trashed))
        index.setReviewState(trashed.path, ReviewState.TRASHED)
        index.excludeFolder("${volume.path}/Download/Old")

        assertEquals(
            listOf(FileTotal("${volume.path}/Download", FileKind.DOCUMENT, 1, 100)),
            visibleFileTotals(),
        )
        assertEquals(IndexedFiles(count = 4, bytes = 460, hidden = 2), indexedFiles())

        // A rule the user turned off no longer hides its files.
        shownHidden = setOf("whatsapp_databases")
        assertEquals(setOf("Download", "WhatsApp/Databases"), visibleFileTotals().map { it.folder.removePrefix("${volume.path}/") }.toSet())
        assertEquals(IndexedFiles(count = 4, bytes = 460, hidden = 1), indexedFiles())
    }

    private fun file(path: String, bytes: Int, vararg signals: Signal): MediaRef = file(path, bytes).also {
        runBlocking { if (signals.isNotEmpty()) index.setSignals(it.path, "exact_duplicate", 1, signals.toList()) }
    }

    private suspend fun Review.fileDuplicates() = fileCategories().single { it.category == Category.EXACT_DUPLICATE }

    @Test
    fun `the files' categories count their copies, largest first, and the photos and videos never do`() = test {
        val best = file("Download/small.pdf", 10, duplicate("small", Role.BEST))
        val copy = file("Download/Old/small.pdf", 10, duplicate("small", Role.INFERIOR))
        val bigBest = file("Download/big.zip", 300, duplicate("big", Role.BEST))
        val bigCopy = file("Download/Old/big.zip", 300, duplicate("big", Role.INFERIOR))

        assertEquals(CategorySummary(Category.EXACT_DUPLICATE, 2, bytes = 310), fileDuplicates())
        assertEquals(listOf(listOf(bigBest, bigCopy), listOf(best, copy)), page(Category.EXACT_DUPLICATE, mediaType = MediaType.FILE).groups.map { g -> g.images.map { it.image } })
        assertEquals(listOf(false, true), page(Category.EXACT_DUPLICATE, mediaType = MediaType.FILE).groups.first().images.map { it.suggestTrash })
        assertTrue(overviews().values.all { overview -> overview.categories.all { it.count == 0 } })
        assertEquals(emptyList<ReviewGroup>(), page(Category.EXACT_DUPLICATE).groups)
    }

    @Test
    fun `the counts of the files are those of their category`() = test {
        file("Download/a.pdf", 10, duplicate("g", Role.BEST))
        file("Download/Old/a.pdf", 10, duplicate("g", Role.INFERIOR))

        assertEquals(1, counts(mediaType = MediaType.FILE)[Category.EXACT_DUPLICATE])
        assertEquals(0, counts()[Category.EXACT_DUPLICATE])
    }

    @Test
    fun `a selection of files and audio alone never asks the gallery for its favourites`() = runBlocking {
        var asked = 0
        val review = Review(index, AppTrash({ listOf(volume) }), favorites = {
            asked++
            emptySet()
        })

        review.favoritesAmong(listOf(file("Download/a.pdf", 10), audio("Music/a.mp3", 10)))
        assertEquals(0, asked)

        review.favoritesAmong(listOf(image("a.jpg")))
        assertEquals(1, asked)
    }

    @Test
    fun `trashing a file's copy empties its category, and undo brings it back`() = test {
        file("Download/a.pdf", 10, duplicate("g", Role.BEST))
        val copy = file("Download/Old/a.pdf", 10, duplicate("g", Role.INFERIOR))

        val decision = applyPage(page(Category.EXACT_DUPLICATE, mediaType = MediaType.FILE), setOf(copy.path))

        assertEquals(listOf(copy), decision.trashed)
        assertEquals(0, fileDuplicates().count)

        undo(decision)

        assertEquals(1, fileDuplicates().count)
    }

    @Test
    fun `a file whose best copy is in a hidden app folder is offered with nothing preselected`() = test {
        file("WhatsApp/Backups/a.bin", 100, duplicate("g", Role.BEST))
        val copy = file("Download/a.bin", 100, duplicate("g", Role.INFERIOR))

        val group = page(Category.EXACT_DUPLICATE, mediaType = MediaType.FILE).groups.single()

        assertEquals(listOf(copy), group.images.map { it.image })
        assertTrue(group.hasHiddenBestCopy)
        assertFalse(group.images.single().suggestTrash)

        shownHidden = setOf("whatsapp_backups")
        val shown = page(Category.EXACT_DUPLICATE, mediaType = MediaType.FILE).groups.single()
        assertFalse(shown.hasHiddenBestCopy)
        assertEquals(listOf(false, true), shown.images.map { it.suggestTrash })
    }

    @Test
    fun `toggling a hidden app folder updates the files' category at once with no scan`() = test {
        file("WhatsApp/Backups/a.bin", 100, duplicate("hidden", Role.INFERIOR))
        file("WhatsApp/Backups/b.bin", 100, duplicate("hidden", Role.BEST))
        file("Download/c.bin", 50, duplicate("seen", Role.INFERIOR))
        file("Download/d.bin", 50, duplicate("seen", Role.BEST))

        assertEquals(1, fileDuplicates().count)

        shownHidden = setOf("whatsapp_backups")
        assertEquals(2, fileDuplicates().count)
    }

    private fun audio(path: String, bytes: Int, group: String, role: Role): MediaRef = audio(path, bytes).also {
        runBlocking { index.setSignals(it.path, "exact_duplicate", 1, listOf(duplicate(group, role))) }
    }

    private suspend fun Review.audioDuplicates() = audioCategories().single { it.category == Category.EXACT_DUPLICATE }

    @Test
    fun `the audio's categories count its copies, largest first, apart from the files, the photos and the videos`() = test {
        val best = audio("Music/small.mp3", 10, "audio:small", Role.BEST)
        val copy = audio("Music/Old/small.mp3", 10, "audio:small", Role.INFERIOR)
        val bigBest = audio("Music/big.wav", 300, "audio:big", Role.BEST)
        val bigCopy = audio("Music/Old/big.wav", 300, "audio:big", Role.INFERIOR)
        file("Download/a.pdf", 10, duplicate("file:g", Role.BEST))
        file("Download/Old/a.pdf", 10, duplicate("file:g", Role.INFERIOR))

        assertEquals(listOf(CategorySummary(Category.EXACT_DUPLICATE, 2, bytes = 310), CategorySummary(Category.SHORT_AUDIO, 0)), audioCategories())
        val groups = page(Category.EXACT_DUPLICATE, mediaType = MediaType.AUDIO).groups
        assertEquals(listOf(listOf(bigBest, bigCopy), listOf(best, copy)), groups.map { g -> g.images.map { it.image } })
        assertEquals(listOf(false, true), groups.first().images.map { it.suggestTrash })
        assertEquals(1, fileDuplicates().count)
        assertEquals(2, counts(mediaType = MediaType.AUDIO)[Category.EXACT_DUPLICATE])
        assertEquals(0, counts()[Category.EXACT_DUPLICATE])
    }

    @Test
    fun `short audio is held to the audio's threshold and lists the larger of two equal scores first`() = test {
        fun short(path: String, bytes: Int, durationMs: Int) = audio(path, bytes).also {
            runBlocking { index.setSignals(it.path, "short_audio", 1, listOf(Signal("short_audio", 1, Category.SHORT_AUDIO, 1f - durationMs / 9000f))) }
        }
        val one = short("WhatsApp/PTT-1.opus", 10, 1000)
        val big = short("WhatsApp/PTT-2.opus", 40, 1000)
        val four = short("WhatsApp/PTT-3.opus", 30, 4000)

        assertEquals(3, counts(mediaType = MediaType.AUDIO)[Category.SHORT_AUDIO])
        val listed = page(Category.SHORT_AUDIO, mediaType = MediaType.AUDIO).groups.flatMap { g -> g.images.map { it.image } }
        assertEquals(listOf(big, four, one), listed)

        audioThresholds = mapOf(Category.SHORT_AUDIO to 0.65f)
        assertEquals(2, counts(mediaType = MediaType.AUDIO)[Category.SHORT_AUDIO])
        // The photos' sliders never reach audio.
        assertEquals(2, counts(THRESHOLDS + (Category.SHORT_AUDIO to 1f), mediaType = MediaType.AUDIO)[Category.SHORT_AUDIO])
    }

    @Test
    fun `short audio is preselected for the trash`() = test {
        audio("WhatsApp/PTT-1.opus", 10).also {
            index.setSignals(it.path, "short_audio", 1, listOf(Signal("short_audio", 1, Category.SHORT_AUDIO, 0.9f)))
        }

        val items = page(Category.SHORT_AUDIO, mediaType = MediaType.AUDIO).groups.single().images

        assertEquals(listOf(true), items.map { it.suggestTrash })
        assertEquals(listOf(true), items.map { it.isCandidate })
    }

    @Test
    fun `an audio category carries the duration the scan read, and none before it does`() = test {
        val best = audio("Music/a.opus", 10, "audio:g", Role.BEST)
        val copy = audio("Music/Old/a.opus", 10, "audio:g", Role.INFERIOR)
        index.batch(listOf(copy.path)) { index.setDuration(copy.path, 4_200) }

        val items = page(Category.EXACT_DUPLICATE, mediaType = MediaType.AUDIO).groups.single().images

        assertEquals(listOf(best to null, copy to 4_200L), items.map { it.image to it.durationMs })
    }

    @Test
    fun `trashing an audio copy empties its category, and undo brings it back`() = test {
        audio("Music/a.mp3", 10, "audio:g", Role.BEST)
        val copy = audio("Music/Old/a.mp3", 10, "audio:g", Role.INFERIOR)

        val decision = applyPage(page(Category.EXACT_DUPLICATE, mediaType = MediaType.AUDIO), setOf(copy.path))

        assertEquals(listOf(copy), decision.trashed)
        assertEquals(0, audioDuplicates().count)

        undo(decision)

        assertEquals(1, audioDuplicates().count)
    }

    @Test
    fun `audio whose best copy is in a hidden app folder is offered with nothing preselected`() = test {
        audio("WhatsApp/Backups/a.opus", 100, "audio:g", Role.BEST)
        val copy = audio("Music/a.opus", 100, "audio:g", Role.INFERIOR)

        val group = page(Category.EXACT_DUPLICATE, mediaType = MediaType.AUDIO).groups.single()

        assertEquals(listOf(copy), group.images.map { it.image })
        assertTrue(group.hasHiddenBestCopy)
        assertFalse(group.images.single().suggestTrash)
    }

    @Test
    fun `audio copies never reach the home reload of the photos and videos`() = test {
        val photo = image("a.jpg", blurry(0.9f))
        var reads = 0
        readImages = {
            reads++
            index.indexedMedia()
        }
        val before = overviews()
        val copies = listOf(audio("Music/a.mp3", 10), audio("Music/Old/a.mp3", 10))

        // As the scan stores its run on audio.
        index.setGroupSignals("exact_duplicate", 1, copies.zip(listOf(Role.BEST, Role.INFERIOR)).associate { (ref, role) -> ref.path to listOf(duplicate("audio:g", role)) })
        index.setGroupFingerprint("exact_duplicate:audio", 1, "fingerprint")

        assertEquals(before, overviews())
        assertEquals("the ranking was not built again", 1, reads)
        assertEquals(listOf(photo), index.indexedMedia().map { it.ref })
    }

    private fun installedApk(path: String, bytes: Int): MediaRef = file(path, bytes).also {
        runBlocking { index.setSignals(it.path, "installed_apk", 1, listOf(Signal("installed_apk", 1, Category.INSTALLED_APK, 1f))) }
    }

    @Test
    fun `a file category lists its flagged files largest first, outside excluded and hidden folders`() = test {
        val small = installedApk("Download/small.apk", 100)
        val big = installedApk("Download/big.apk", 900)
        installedApk("Excluded/other.apk", 500)
        installedApk("Pictures/.thumbnails/cached.apk", 600)
        file("Download/unflagged.apk", 700)
        excludeFolder(File(volume, "Excluded").path)

        assertEquals(listOf(CategorySummary(Category.EXACT_DUPLICATE, 0), CategorySummary(Category.EMPTY_TEMPORARY, 0), CategorySummary(Category.INSTALLED_APK, 2, bytes = 1000)), fileCategories())
        val page = page(Category.INSTALLED_APK, mediaType = MediaType.FILE)
        assertEquals(listOf(big, small), shown(page))
        assertEquals(2, page.remaining)
        assertEquals(listOf(true, true), page.groups.flatMap { it.images }.map { it.suggestTrash })
    }

    @Test
    fun `a file category applies a page as the others do, and undoes it`() = test {
        val gone = installedApk("Download/gone.apk", 900)
        val kept = installedApk("Download/kept.apk", 100)

        val decision = applyPage(page(Category.INSTALLED_APK, mediaType = MediaType.FILE), setOf(gone.path))

        assertEquals(listOf(gone), decision.trashed)
        assertEquals(listOf(kept), decision.kept)
        assertEquals(listOf(CategorySummary(Category.EXACT_DUPLICATE, 0), CategorySummary(Category.EMPTY_TEMPORARY, 0), CategorySummary(Category.INSTALLED_APK, 0)), fileCategories())
        undo(decision)
        assertEquals(listOf(gone, kept), shown(page(Category.INSTALLED_APK, mediaType = MediaType.FILE)))
    }

    @Test
    fun `an empty file is listed and trashed, though it frees nothing`() = test {
        val empty = file("Download/empty.txt", 0)
        index.setSignals(empty.path, "empty_temporary", 1, listOf(Signal("empty_temporary", 1, Category.EMPTY_TEMPORARY, 1f)))

        assertEquals(1, fileCategories().single { it.category == Category.EMPTY_TEMPORARY }.count)
        assertEquals(listOf(empty), applyPage(page(Category.EMPTY_TEMPORARY, mediaType = MediaType.FILE), setOf(empty.path)).trashed)
    }

    @Test
    fun `a file category is on neither the Photos tab nor the Videos tab`() = test {
        installedApk("Download/app.apk", 100)

        val overviews = overviews()

        for (mediaType in listOf(MediaType.IMAGE, MediaType.VIDEO)) {
            assertEquals(emptyList<CategorySummary>(), overviews.getValue(mediaType).categories.filter { it.category == Category.INSTALLED_APK })
        }
    }

    @Test
    fun `undoing a restore keeps the old trash date, handles partial restores, collisions and process death`() = runBlocking {
        var now = Instant.parse("2026-10-01T12:00:00Z")
        val clock = object : java.time.Clock() {
            override fun instant() = now
            override fun getZone() = java.time.ZoneOffset.UTC
            override fun withZone(zone: java.time.ZoneId) = this
        }
        val appTrash = AppTrash({ listOf(volume) }, clock)
        val rev = Review(index, appTrash)

        val a = image("DCIM/a.jpg", blurry(0.9f))
        val b = image("DCIM/b.jpg", blurry(0.9f))
        val originalDate = now
        val apply = rev.apply(listOf(a, b), emptyList())
        assertEquals(2, apply.items.size)

        // Advance 15 days and put a colliding file at b's path so the restore is partial.
        now = originalDate + Duration.ofDays(15)
        File(b.path).writeText("new file with same name")

        val restored = rev.restoreItems(appTrash.trashed())
        assertEquals(listOf(a), restored.restored.map { it.item.original })
        assertEquals(listOf(b), restored.failed.map { it.original })
        assertEquals(ReviewState.KEPT, index.reviewState(a.path))
        assertEquals(ReviewState.TRASHED, index.reviewState(b.path))
        assertEquals("new file with same name", File(b.path).readText())

        // Undo the partial restore: a goes back to trash with originalDate; b and its replacement are untouched.
        val undoFailed = rev.undoRestore(restored)
        assertTrue(undoFailed.isEmpty())
        assertEquals(ReviewState.TRASHED, index.reviewState(a.path))
        assertEquals("new file with same name", File(b.path).readText())
        val storedA = appTrash.trashed().single { it.original == a }
        assertEquals(originalDate, storedA.trashedAt)
        assertEquals(originalDate + Duration.ofDays(30), storedA.purgeAt)

        // Restore a again, then simulate process death (new Review over the same index and trash, no in-memory Undo).
        val secondRestore = rev.restoreItems(listOf(storedA))
        assertEquals(listOf(a), secondRestore.restored.map { it.item.original })
        val afterRestart = Review(index, appTrash)
        assertTrue(File(a.path).isFile)
        assertEquals(ReviewState.KEPT, index.reviewState(a.path))
        assertEquals(listOf(b), afterRestart.trashed().map { it.original })
    }

    @Test
    fun `undoing a restored compressed original restores same-path and PNG-to-WebP index rows`() = runBlocking {
        val appTrash = AppTrash({ listOf(volume) })
        val rev = Review(index, appTrash)

        // Same-path JPEG compression.
        val jpgFile = File(volume, "DCIM/photo.jpg").apply {
            parentFile!!.mkdirs()
            writeText("0".repeat(4000))
        }
        val jpgOrig = jpgFile.toMediaRef()
        index.record(jpgOrig)
        index.setReviewState(jpgOrig.path, ReviewState.KEPT)
        val jpgCopyFile = copyFileFor(jpgFile, MediaType.IMAGE, "jpg").apply { writeText("1".repeat(1000)) }
        val jpgSwap = appTrash.replaceWithCopy(jpgOrig, jpgCopyFile) as Swap.Swapped
        index.record(jpgSwap.copy)

        val jpgItem = appTrash.trashed().single { it.original.path == jpgOrig.path }
        val jpgRestore = rev.restoreItems(listOf(jpgItem))
        assertEquals(4000L, index.media(jpgOrig.path)!!.size)

        assertTrue(rev.undoRestore(jpgRestore).isEmpty())
        assertEquals(1000L, File(jpgOrig.path).length())
        assertEquals(1000L, index.media(jpgOrig.path)!!.size)
        assertEquals(ReviewState.KEPT, index.reviewState(jpgOrig.path))

        // Cross-path PNG -> WebP compression.
        val pngFile = File(volume, "DCIM/shot.png").apply {
            parentFile!!.mkdirs()
            writeText("0".repeat(5000))
        }
        val pngOrig = pngFile.toMediaRef()
        index.record(pngOrig)
        val webpTarget = File(volume, "DCIM/shot.webp")
        val webpCopyFile = copyFileFor(pngFile, MediaType.IMAGE, "webp").apply { writeText("1".repeat(1200)) }
        val pngSwap = appTrash.replaceWithCopy(pngOrig, webpCopyFile, webpTarget) as Swap.Swapped
        index.record(pngSwap.copy)
        index.setReviewState(pngSwap.copy.path, ReviewState.KEPT)

        val pngItem = appTrash.trashed().single { it.original.path == pngOrig.path }
        val pngRestore = rev.restoreItems(listOf(pngItem))
        assertEquals(ReviewState.TRASHED, index.reviewState(webpTarget.path))

        assertTrue(rev.undoRestore(pngRestore).isEmpty())
        assertTrue(webpTarget.isFile)
        assertEquals(1200L, index.media(webpTarget.path)!!.size)
        assertEquals(ReviewState.KEPT, index.reviewState(webpTarget.path))
    }
}
