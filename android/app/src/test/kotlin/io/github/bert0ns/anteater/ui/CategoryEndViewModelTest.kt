package io.github.bert0ns.anteater.ui

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.GROUP_KEY
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.ROLE_KEY
import io.github.bert0ns.anteater.model.ReviewState
import io.github.bert0ns.anteater.model.Role
import io.github.bert0ns.anteater.model.Signal
import io.github.bert0ns.anteater.model.toMediaRef
import io.github.bert0ns.anteater.review.Decision
import io.github.bert0ns.anteater.review.PAGE_SIZE
import io.github.bert0ns.anteater.review.Review
import io.github.bert0ns.anteater.trash.AppTrash
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** The end of a category and its Undo of the whole visit, over a real trash on a folder of its own. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CategoryEndViewModelTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<AnteaterApp>()
    private lateinit var volume: File
    private lateinit var trash: AppTrash
    private lateinit var review: Review
    private lateinit var model: ReviewViewModel

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        volume = folder.newFolder("sdcard")
        trash = AppTrash({ listOf(volume) })
        review = Review(app.index, trash)
        model = ReviewViewModel(app, review)
    }

    private fun file(name: String, type: MediaType = MediaType.IMAGE, bytes: Int = 10) = File(volume, name).apply {
        writeBytes(ByteArray(bytes))
        setLastModified(1_700_000_000_000)
    }.toMediaRef(type)

    private fun flagged(name: String, category: Category, score: Float = 0.9f, type: MediaType = MediaType.IMAGE, bytes: Int = 10): MediaRef = file(name, type, bytes).also {
        runBlocking {
            app.index.record(it)
            app.index.setSignals(it.path, category.name, 1, listOf(Signal(category.name, 1, category, score)))
        }
    }

    private fun blurry(name: String, score: Float = 0.9f) = flagged(name, Category.BLURRY, score)

    private fun state() = model.state.value

    private fun paths() = state().page.flatMap { group -> group.images.map { it.image.path } }

    private fun settle(done: () -> Boolean) {
        repeat(1_000) {
            shadowOf(Looper.getMainLooper()).idle()
            if (!state().loading && done()) return
            Thread.sleep(10)
        }
        throw AssertionError("never settled: ${state()}")
    }

    private fun open(category: Category = Category.BLURRY) {
        model.open(category)
        settle { (state().screen as? Screen.Category)?.category == category && (state().page.isNotEmpty() || state().end != null) }
    }

    /** Confirms the page on screen with the marks it has. */
    private fun apply() {
        val before = state().lastDecision
        val marked = state().marked
        model.applyPage(marked, paths().toSet() - marked)
        settle { state().lastDecision !== before }
    }

    private fun toggle(path: String) {
        val item = state().page.flatMap { it.images }.first { it.image.path == path }
        val marked = path in state().marked
        model.toggle(item.image)
        settle { (path in state().marked) != marked }
    }

    private fun undoCategory() {
        val turn = state().pageTurn
        model.undoCategory(turn)
        settle { state().pageTurn != turn }
    }

    private fun inTrash() = runBlocking { trash.trashed() }.map { it.original.path }.toSet()

    private fun reviewState(ref: MediaRef) = runBlocking { app.index.reviewState(ref.path) }

    @Test
    fun `undo of the category restores what this visit trashed on all its pages and nothing else`() {
        val older = file("older.jpg")
        val screenshot = flagged("screenshot.png", Category.SCREENSHOT)
        runBlocking {
            app.index.record(older)
            review.apply(listOf(older), emptyList())
        }
        open(Category.SCREENSHOT)
        apply()
        val photos = (0 until PAGE_SIZE + 2).map { blurry("p$it.jpg", if (it < PAGE_SIZE) 0.9f else 0.5f) }
        open()
        toggle(photos[0].path) // kept on the first page
        apply()
        apply()
        settle { state().end != null }
        val end = state().end!!
        assertEquals(PAGE_SIZE + 1, end.trashed.size)
        assertEquals(1, end.kept)
        assertEquals(ReviewState.KEPT, reviewState(photos[0]))

        undoCategory()

        assertEquals(setOf(older.path, screenshot.path), inTrash())
        assertTrue(photos.all { File(it.path).isFile })
        assertTrue(photos.all { reviewState(it) == ReviewState.UNREVIEWED })
        assertNull(state().end)
        assertNull(state().lastDecision)
        assertEquals(listOf(1, 2, PAGE_SIZE + 2), listOf(state().pageNumber, state().pageCount, state().categoryTotal))
        assertEquals(PAGE_SIZE, state().marked.size)
        assertEquals(emptyList<MediaRef>(), state().stayedInTrash)
    }

    @Test
    fun `files restored by hand or deleted for good are left out without an error`() {
        val a = blurry("a.jpg")
        val b = blurry("b.jpg")
        val c = blurry("c.jpg")
        open()
        apply()
        settle { state().end != null }
        runBlocking {
            review.restore(listOf(a))
            review.purge(listOf(b))
        }

        undoCategory()

        assertEquals(emptySet<String>(), inTrash())
        assertTrue(File(c.path).isFile)
        assertEquals(ReviewState.KEPT, reviewState(a)) // the restore by hand was a choice to keep it
        assertEquals(emptyList<MediaRef>(), state().stayedInTrash)
        assertEquals(listOf(c.path), paths())
    }

    @Test
    fun `a file that cannot come back stays in the trash, is counted, and undo can be tried again for it`() {
        val a = blurry("a.jpg")
        val b = blurry("b.jpg")
        open()
        apply()
        settle { state().end != null }
        File(a.path).writeText("another file took the path")

        undoCategory()

        assertEquals(listOf(a), state().stayedInTrash)
        assertEquals(setOf(a.path), inTrash())
        assertTrue(File(b.path).isFile)
        assertEquals(listOf(a.path), state().end!!.trashed.map { it.original.path })
        assertEquals(listOf(b.path), paths()) // b is back to review, behind the end page

        File(a.path).delete()
        undoCategory()

        assertEquals(emptySet<String>(), inTrash())
        assertTrue(File(a.path).isFile)
        assertNull(state().end)
        assertEquals(setOf(a.path, b.path), paths().toSet())
    }

    @Test
    fun `after a failed undo, review again shows the page`() {
        val a = blurry("a.jpg")
        val b = blurry("b.jpg")
        open()
        apply()
        settle { state().end != null }
        File(a.path).writeText("taken")
        undoCategory()

        model.reviewAgain()
        settle { state().end == null }

        assertEquals(listOf(b.path), paths())
    }

    @Test
    fun `the undo of a page and the undo of the category never act twice on a file`() {
        val photos = (0 until PAGE_SIZE + 2).map { blurry("p$it.jpg", if (it < PAGE_SIZE) 0.9f else 0.5f) }
        open()
        apply()
        apply()
        settle { state().end != null }
        val last = state().lastDecision!!

        model.undo(last)
        settle { state().lastDecision == null }

        assertNull(state().end)
        assertEquals(PAGE_SIZE, inTrash().size)
        apply()
        settle { state().end != null }
        assertEquals(PAGE_SIZE + 2, state().end!!.trashed.size)
        val stale = state().lastDecision!!

        undoCategory()
        model.undo(stale) // the snackbar of the last page, tapped too late
        settle { true }

        assertEquals(emptySet<String>(), inTrash())
        assertTrue(photos.all { File(it.path).isFile })
        assertEquals(emptyList<MediaRef>(), state().stayedInTrash)
    }

    @Test
    fun `a second tap on the undo of the category does nothing, even with files left to bring back`() {
        val a = blurry("a.jpg")
        blurry("b.jpg")
        open()
        apply()
        settle { state().end != null }
        File(a.path).writeText("taken")
        val turn = state().pageTurn
        undoCategory() // a stays in the trash, and the page stays
        File(a.path).delete()

        model.undoCategory(turn) // the second tap, made on the page that went
        settle { true }

        assertEquals(setOf(a.path), inTrash())
        assertEquals(turn + 1, state().pageTurn)
    }

    @Test
    fun `a skip that ends the category is a new page`() {
        blurry("a.jpg")
        open()
        val turn = state().pageTurn

        model.skip(state().page.mapTo(HashSet()) { it.id })
        settle { state().end != null }

        assertEquals(turn + 1, state().pageTurn) // so the title takes focus and taps wait
    }

    @Test
    fun `files restored in the trash and put back there still count at the end of the type`() {
        blurry("a.jpg")
        blurry("b.jpg")
        flagged("c.png", Category.SCREENSHOT, bytes = 20)
        open()
        apply()
        settle { state().end != null }
        model.leaveEnd(CleanTab.PHOTOS)
        settle { state().screen == Screen.Home }
        model.openTrash()
        settle { state().trashed.size == 2 }
        model.restoreTrashItems(state().trashed)
        settle { state().lastRestore != null }
        model.undoRestore(state().lastRestore!!)
        settle { state().lastRestore == null }
        assertEquals(2, inTrash().size)
        model.back()
        settle { state().screen == Screen.Home }

        open(Category.SCREENSHOT)
        apply()
        settle { state().end != null }

        assertEquals(listOf(Category.BLURRY to 20L, Category.SCREENSHOT to 20L), state().end!!.typeDone!!.map { it.category to it.bytes }.sortedBy { it.first })
    }

    @Test
    fun `deleting a page for good leaves it out of the end page`() {
        val a = blurry("a.jpg")
        open()
        apply()
        settle { state().end != null }
        val decision = state().lastDecision!!

        model.askFreeNow(decision)
        settle { state().freeNow != null }
        model.confirmFreeNow()
        settle { state().freeNow == null && state().end!!.trashed.isEmpty() }
        model.undoCategory(state().pageTurn)
        settle { true }

        assertTrue(!File(a.path).exists())
        assertEquals(emptyList<MediaRef>(), state().stayedInTrash)
    }

    @Test
    fun `a group whose best copy cannot come back has nothing marked`() {
        val refs = listOf("best.jpg", "one.jpg", "two.jpg").map { file(it) }
        runBlocking {
            refs.forEachIndexed { index, ref ->
                app.index.record(ref)
                val role = if (index == 0) Role.BEST else Role.INFERIOR
                app.index.setSignals(ref.path, "near", 1, listOf(Signal("near", 1, Category.NEAR_DUPLICATE, if (index == 0) 0f else 0.9f, mapOf(GROUP_KEY to "g", ROLE_KEY to role.value))))
            }
        }
        open(Category.NEAR_DUPLICATE)
        toggle(refs[0].path) // the user trashes the whole group, the best too
        apply()
        settle { state().end != null }
        File(refs[0].path).writeText("taken")

        undoCategory()
        model.reviewAgain()
        settle { state().end == null }

        assertTrue(state().page.single().hasTrashedBestCopy)
        assertEquals(emptySet<String>(), state().marked)
    }

    @Test
    fun `the end offers the heaviest other category of the same type`() {
        blurry("a.jpg")
        flagged("light.png", Category.SCREENSHOT, bytes = 20)
        flagged("heavy.jpg", Category.DOCUMENT, bytes = 500)
        flagged("clip.mp4", Category.SHORT_CLIPS, type = MediaType.VIDEO, bytes = 5_000)
        open()

        apply()
        settle { state().end != null }

        val next = state().end!!.next!!
        assertEquals(Category.DOCUMENT, next.summary.category)
        assertEquals(1, next.summary.count)
        assertEquals(listOf("heavy.jpg"), next.samples.map { File(it.path).name })
        assertNull(state().end!!.other)
    }

    @Test
    fun `going to the next category starts a visit of its own`() {
        blurry("a.jpg")
        val screenshot = flagged("b.png", Category.SCREENSHOT)
        flagged("c.jpg", Category.DOCUMENT)
        open()
        apply()
        settle { state().end != null }
        val turn = state().pageTurn

        model.openNext(turn, Category.SCREENSHOT)
        model.openNext(turn, Category.DOCUMENT) // a second tap, on the card that was there
        settle { paths() == listOf(screenshot.path) }

        assertEquals(Category.SCREENSHOT, (state().screen as Screen.Category).category)
        assertEquals(turn + 1, state().pageTurn) // so the new page ignores taps at first
        assertNull(state().end)
        assertNull(state().lastDecision)
        assertTrue(state().visit.isEmpty())
    }

    @Test
    fun `the end of a type lists what each category sent to the trash and offers no videos that were not scanned`() {
        blurry("a.jpg")
        flagged("b.png", Category.SCREENSHOT, bytes = 20)
        flagged("clip.mp4", Category.SHORT_CLIPS, type = MediaType.VIDEO, bytes = 5_000)
        flagged("old.zip", Category.EMPTY_TEMPORARY, type = MediaType.FILE, bytes = 100)
        open(Category.SCREENSHOT)
        apply()
        open()

        apply()
        settle { state().end != null }

        val end = state().end!!
        assertNull(end.next)
        assertEquals(listOf(Category.SCREENSHOT to 20L, Category.BLURRY to 10L), end.typeDone!!.map { it.category to it.bytes })
        assertEquals(CleanTab.FILES, end.other!!.tab)
        assertEquals(100L, end.other.bytes)
        assertEquals(1, end.trashed.size) // Undo covers the last category only
    }

    @Test
    fun `videos that were scanned are offered when they are the heaviest`() {
        app.videoScans.ran = true
        blurry("a.jpg")
        flagged("clip.mp4", Category.SHORT_CLIPS, type = MediaType.VIDEO, bytes = 5_000)
        flagged("old.zip", Category.EMPTY_TEMPORARY, type = MediaType.FILE, bytes = 100)
        open()

        apply()
        settle { state().end != null }

        assertEquals(CleanTab.VIDEOS, state().end!!.other!!.tab)
    }

    @Test
    fun `a deletion from Storage undoes alone and never joins the undo or the count of a category`() {
        val photos = (0 until PAGE_SIZE + 2).map { blurry("p$it.jpg", if (it < PAGE_SIZE) 0.9f else 0.5f) }
        val clip = file("clip.mp4", MediaType.VIDEO)
        runBlocking { app.index.record(clip) }
        open()
        apply()
        val fromCategory = inTrash()
        model.back()
        settle { state().screen == Screen.Home }

        model.openStorage(StorageTab.VIDEOS)
        settle { model.storagePage.state.value.listed.isNotEmpty() }
        model.storagePage.toggle(clip.path)
        model.applyStorage(setOf(clip.path), trash = true)
        settle { state().lastDecision != null }

        assertEquals(fromCategory + clip.path, inTrash())
        assertEquals(emptyList<Decision>(), state().visit)

        model.undo(state().lastDecision!!)
        settle { state().lastDecision == null }

        assertEquals(fromCategory, inTrash())
        assertTrue(File(clip.path).isFile)

        model.storagePage.toggle(clip.path)
        model.applyStorage(setOf(clip.path), trash = true)
        settle { state().lastDecision != null }
        model.back()
        settle { state().screen == Screen.Home }
        open()
        apply()
        settle { state().end != null }

        // The category kept its visit while the user was away (#723), and only that: the video is Storage's.
        assertEquals(photos.map { it.path }.toSet(), state().end!!.trashed.map { it.original.path }.toSet())

        undoCategory()

        assertEquals(setOf(clip.path), inTrash())
    }

    @Test
    fun `leaving the end page drops the visit and opens Clean on the tab asked`() {
        blurry("a.jpg")
        open()
        apply()
        settle { state().end != null }

        model.leaveEnd(CleanTab.FILES)
        settle { state().screen == Screen.Home }

        assertEquals(CleanTab.FILES, state().cleanTab)
        assertEquals(CleanTab.FILES, app.cleanTab.tab)
        assertNull(state().end)
        assertTrue(state().visit.isEmpty())
        open()
        assertNotNull(state().end)
        assertEquals(0, state().end!!.trashed.size)
    }
}
