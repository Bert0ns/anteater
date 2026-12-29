package io.github.bert0ns.anteater.ui

import android.content.ComponentName
import android.content.Intent
import android.content.IntentSender
import android.os.Looper
import android.os.Parcelable
import android.provider.MediaStore
import android.service.chooser.ChooserResult
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.App
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.GROUP_KEY
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.ROLE_KEY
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import io.github.bert0ns.anteater.model.ReviewState as IndexState

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ShareThenTrashTest {
    @get:Rule
    val folder = TemporaryFolder()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = ApplicationProvider.getApplicationContext<AnteaterApp>()
    private val favorites = mutableSetOf<String>()
    private lateinit var volume: File
    private lateinit var trash: AppTrash

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        app.notificationPreferences.permissionRequested = true // or the first activity started is the permission request
        volume = folder.newFolder("storage")
        trash = AppTrash({ listOf(volume) })
        FakeMediaStore.images = emptyMap()
        FakeMediaStore.videos = emptyMap()
        FakeMediaStore.failing = false
        FakeMediaStore.gate = null
        Robolectric.setupContentProvider(FakeMediaStore::class.java, MediaStore.AUTHORITY)
    }

    private fun model() = ReviewViewModel(app, Review(app.index, trash, favorites = { favorites.toSet() }))

    /** A blurry photo on disk, in the index and in MediaStore. */
    private fun photo(name: String, score: Float = 0.9f): MediaRef {
        val image = File(volume, name).apply { writeText(name) }.toMediaRef()
        runBlocking {
            app.index.record(image)
            app.index.setSignals(image.path, "blur", 1, listOf(Signal("blur", 1, Category.BLURRY, score)))
        }
        FakeMediaStore.images += image.path to (FakeMediaStore.images.size + 1L to "image/jpeg")
        return image
    }

    private fun clip(name: String): MediaRef {
        val video = File(volume, name).apply { writeText(name) }.toMediaRef(MediaType.VIDEO)
        runBlocking { app.index.record(video) }
        return video
    }

    private fun settle(model: ReviewViewModel, done: (ReviewState) -> Boolean) {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idle()
            if (!model.state.value.loading && done(model.state.value)) return
            Thread.sleep(10)
        }
        throw AssertionError("never settled: ${model.state.value}")
    }

    private fun paths(state: ReviewState) = state.page.flatMap { group -> group.images.map { it.image.path } }

    private fun arm(model: ReviewViewModel, image: MediaRef): IntentSender = runBlocking { model.shareThenTrash.arm(image.path)!! }

    /** What the share sheet does once the user picks an app, or, with [result], one of its own actions. */
    private fun pick(sender: IntentSender, result: Int? = null) {
        val fillIn = result?.let { Intent().putExtra(Intent.EXTRA_CHOOSER_RESULT, chooserResult(it)) }
        sender.sendIntent(app, 0, fillIn, null, null)
        shadowOf(Looper.getMainLooper()).idle()
    }

    // The platform builds it, and has no public constructor.
    private fun chooserResult(type: Int): Parcelable = ChooserResult::class.java
        .getDeclaredConstructor(Int::class.javaPrimitiveType, ComponentName::class.java, Boolean::class.javaPrimitiveType)
        .apply { isAccessible = true }
        .newInstance(type, null, false)

    private fun leaveAndReturn(model: ReviewViewModel, sender: IntentSender? = null) {
        model.shareThenTrash.paused()
        sender?.let(::pick)
        model.shareThenTrash.resumed()
    }

    /** Lets any trash that was wrongly started finish before the test looks. */
    private fun idle(model: ReviewViewModel) {
        model.cancelRetention()
        shadowOf(Looper.getMainLooper()).idle()
        settle(model) { true }
    }

    private fun openBlurry(model: ReviewViewModel, count: Int) {
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == count }
    }

    @Test
    fun `a file trashed after a share comes back with the Undo of the category`() {
        val shared = photo("a.jpg")
        val other = photo("b.jpg", 0.8f)
        val model = model()
        openBlurry(model, 2)
        leaveAndReturn(model, arm(model, shared))
        settle(model) { it.lastDecision != null }
        model.applyPage(model.state.value.marked, emptySet())
        settle(model) { it.end != null }
        assertEquals(2, model.state.value.end!!.trashed.size)

        model.undoCategory(model.state.value.pageTurn)
        settle(model) { it.end == null }

        assertTrue(File(shared.path).exists())
        assertTrue(File(other.path).exists())
    }

    @Test
    fun `an Undo tapped on Settings brings a shared file back to the widgets`() {
        fun bytes() = app.widgetFigures.read()?.byType?.getValue(MediaType.IMAGE)?.freeableBytes
        app.widgetFigures.isWidgetPlaced = { true }
        val shared = photo("a.jpg")
        val model = model()
        openBlurry(model, 1)
        leaveAndReturn(model, arm(model, shared))
        settle(model) { it.lastDecision != null && bytes() == 0L }
        model.selectDestination(Destination.Settings)
        settle(model) { it.destination == Destination.Settings }

        model.undo(model.state.value.lastDecision!!)

        settle(model) { bytes() == shared.size }
    }

    @Test
    fun `a shared file goes to the trash once an app was picked and the user is back, and Undo puts it back`() {
        val shared = photo("a.jpg")
        val other = photo("b.jpg", 0.8f)
        val model = model()
        openBlurry(model, 2)
        model.toggle(other) // the user keeps it: the mark must survive
        settle(model) { other.path !in it.marked }

        val sender = arm(model, shared)
        model.shareThenTrash.paused()
        pick(sender)
        idle(model)
        assertTrue("nothing moves while the user is away", File(shared.path).exists())
        model.shareThenTrash.resumed()
        settle(model) { it.lastDecision != null }

        assertFalse(File(shared.path).exists())
        assertEquals(listOf(shared), runBlocking { trash.trashed().map { it.original } })
        assertTrue(model.state.value.lastDecision!!.afterShare)
        assertEquals(listOf(other.path), paths(model.state.value))
        assertEquals(emptySet<String>(), model.state.value.marked)

        model.undo(model.state.value.lastDecision!!)
        settle(model) { it.lastDecision == null }

        assertTrue(File(shared.path).exists())
        assertEquals(IndexState.UNREVIEWED, runBlocking { app.index.reviewState(shared.path) })
        assertEquals(setOf(shared.path), model.state.value.marked) // back as a candidate, and the other stays kept
    }

    @Test
    fun `Undo of a shared file counts it in the Clean panel again`() {
        val shared = photo("a.jpg")
        photo("b.jpg", 0.8f)
        val model = model()
        openBlurry(model, 2)
        leaveAndReturn(model, arm(model, shared))
        settle(model) { it.cleanCategoriesFor(CleanTab.PHOTOS).singleOrNull()?.count == 1 }

        model.undo(model.state.value.lastDecision!!)

        settle(model) { it.cleanCategoriesFor(CleanTab.PHOTOS).singleOrNull()?.count == 2 }
    }

    @Test
    fun `Undo of a shared file from another page takes no review page back`() {
        repeat(PAGE_SIZE + 2) { photo("p%02d.jpg".format(it), 0.9f - it / 1000f) }
        val model = model()
        openBlurry(model, PAGE_SIZE)
        model.keep(paths(model.state.value).toSet())
        model.applyPage(emptySet(), paths(model.state.value).toSet())
        settle(model) { it.pagesDone == 1 && paths(it).size == 2 }
        val handled = model.state.value.handled
        leaveAndReturn(model, arm(model, MediaRef(paths(model.state.value).first(), 1, 0)))
        settle(model) { it.lastDecision?.afterShare == true }

        model.selectDestination(Destination.Settings)
        settle(model) { it.screen == Screen.Settings }
        model.undo(model.state.value.lastDecision!!)
        settle(model) { it.lastDecision == null }
        model.selectDestination(Destination.Clean)
        settle(model) { it.screen == Screen.Category(Category.BLURRY) }

        assertEquals(1, model.state.value.pagesDone)
        assertEquals(handled, model.state.value.handled)
    }

    @Test
    fun `a dismissed share sheet trashes nothing`() {
        val shared = photo("a.jpg")
        val model = model()
        openBlurry(model, 1)

        arm(model, shared)
        leaveAndReturn(model)
        leaveAndReturn(model)
        idle(model)

        assertTrue(File(shared.path).exists())
        assertNull(model.state.value.lastDecision)
    }

    @Test
    fun `the sheet's own Copy and Edit trash nothing, and a picked app does`() {
        val shared = photo("a.jpg")
        val model = model()
        openBlurry(model, 1)

        for (action in listOf(ChooserResult.CHOOSER_RESULT_COPY, ChooserResult.CHOOSER_RESULT_EDIT)) {
            val sender = arm(model, shared)
            model.shareThenTrash.paused()
            pick(sender, action)
            model.shareThenTrash.resumed()
            idle(model)
            assertTrue(File(shared.path).exists())
        }

        val sender = arm(model, shared)
        model.shareThenTrash.paused()
        pick(sender, ChooserResult.CHOOSER_RESULT_SELECTED_COMPONENT)
        model.shareThenTrash.resumed()
        settle(model) { it.lastDecision != null }
        assertFalse(File(shared.path).exists())
    }

    @Test
    fun `a pick that is reported after the user is back still counts`() {
        val shared = photo("a.jpg")
        val model = model()
        openBlurry(model, 1)

        val sender = arm(model, shared)
        leaveAndReturn(model)
        pick(sender)
        settle(model) { it.lastDecision != null }

        assertFalse(File(shared.path).exists())
    }

    @Test
    fun `a new share forgets the one that waited`() {
        val first = photo("a.jpg")
        val model = model()
        openBlurry(model, 1)

        val sender = arm(model, first)
        model.shareThenTrash.disarm() // a plain share starts
        model.shareThenTrash.paused()
        runCatching { pick(sender) } // cancelled with the share it belonged to
        model.shareThenTrash.resumed()
        idle(model)

        assertTrue(File(first.path).exists())
    }

    @Test
    fun `a file that changed since its scan stays, and the decision says so`() {
        val shared = photo("a.jpg")
        val model = model()
        openBlurry(model, 1)
        val sender = arm(model, shared)
        File(shared.path).writeText("rewritten by the other app")

        leaveAndReturn(model, sender)
        settle(model) { it.lastDecision != null }

        assertTrue(File(shared.path).exists())
        assertEquals(listOf(shared), model.state.value.lastDecision!!.failed)
    }

    @Test
    fun `a favourite asks first, and only a confirmation trashes it`() {
        val shared = photo("a.jpg")
        favorites += shared.path
        val model = model()
        openBlurry(model, 1)

        leaveAndReturn(model, arm(model, shared))
        settle(model) { it.sharedFavorite == shared }
        model.cancelSharedFavorite()
        settle(model) { it.sharedFavorite == null }
        assertTrue(File(shared.path).exists())

        leaveAndReturn(model, arm(model, shared))
        settle(model) { it.sharedFavorite == shared }
        assertTrue(File(shared.path).exists())
        model.confirmSharedFavorite()
        settle(model) { it.lastDecision != null }

        assertFalse(File(shared.path).exists())
        assertNull(model.state.value.sharedFavorite)
    }

    @Test
    fun `Undo gives a kept file its keep back`() {
        val shared = photo("a.jpg")
        runBlocking { app.index.setReviewState(shared.path, IndexState.KEPT) }
        val kept = runBlocking { app.index.keptSignals(shared.path) }
        val model = model()
        model.selectDestination(Destination.Storage)
        settle(model) { it.screen == Screen.Storage }

        leaveAndReturn(model, arm(model, shared))
        settle(model) { it.lastDecision != null }
        model.undo(model.state.value.lastDecision!!)
        settle(model) { it.lastDecision == null }

        assertEquals(IndexState.KEPT, runBlocking { app.index.reviewState(shared.path) })
        assertEquals(kept, runBlocking { app.index.keptSignals(shared.path) })
    }

    @Test
    fun `a video shared from Storage leaves the list, and Undo brings it back`() {
        val video = clip("a.mp4")
        val model = model()
        fun listed() = model.storagePage.state.value.listed.size
        model.openStorage(StorageTab.VIDEOS)
        settle(model) { listed() == 1 }

        leaveAndReturn(model, arm(model, video))
        settle(model) { it.lastDecision != null }
        assertFalse(File(video.path).exists())
        assertEquals(0, listed())

        model.undo(model.state.value.lastDecision!!)
        settle(model) { listed() == 1 }
        assertTrue(File(video.path).exists())
    }

    @Test
    fun `sharing the best copy of a group leaves nothing marked there, and Undo preselects the copies again`() {
        val best = photo("best.jpg")
        val copies = listOf(photo("copy1.jpg"), photo("copy2.jpg"))
        runBlocking {
            for (image in copies + best) {
                val role = if (image == best) Role.BEST else Role.INFERIOR
                app.index.setSignals(image.path, "near", 1, listOf(Signal("near", 1, Category.NEAR_DUPLICATE, 0.9f, evidence = mapOf(GROUP_KEY to "g", ROLE_KEY to role.value))))
            }
        }
        val model = model()
        model.open(Category.NEAR_DUPLICATE)
        settle(model) { paths(it).size == 3 }
        assertEquals(copies.map { it.path }.toSet(), model.state.value.marked)

        leaveAndReturn(model, arm(model, best))
        settle(model) { it.lastDecision != null }
        assertEquals(2, paths(model.state.value).size)
        assertEquals(emptySet<String>(), model.state.value.marked)

        model.undo(model.state.value.lastDecision!!)
        settle(model) { it.lastDecision == null }
        assertEquals(copies.map { it.path }.toSet(), model.state.value.marked)
    }

    @Test
    fun `after a share the snackbar never offers to delete for good, whatever the size`() {
        val video = MediaRef("/sdcard/big.mp4", 2_000_000_000, 1L, MediaType.VIDEO)

        assertNull(freeNowBytes(Decision(listOf(video), emptyList(), emptyList(), afterShare = true)))
        assertNotNull(freeNowBytes(Decision(listOf(video), emptyList(), emptyList())))
    }

    private fun await(done: () -> Boolean) = compose.waitUntil(5_000) {
        shadowOf(Looper.getMainLooper()).idle()
        done()
    }

    private fun sharedIntent(): Intent {
        await { shadowOf(compose.activity).peekNextStartedActivity() != null }
        return shadowOf(compose.activity).nextStartedActivity
    }

    /** The callback of the sheet, under either name the platform's createChooser gives it. */
    private fun Intent.onChosen() = getParcelableExtra(Intent.EXTRA_CHOOSER_RESULT_INTENT_SENDER, IntentSender::class.java)
        ?: getParcelableExtra(Intent.EXTRA_CHOSEN_COMPONENT_INTENT_SENDER, IntentSender::class.java)

    private val switch = "Move to trash after sharing"

    @Test
    fun `from the full size view, the switch shares, then trashes on return, closes the view and offers Undo`() {
        val shared = photo("a.jpg")
        photo("b.jpg", 0.8f)
        val model = model()
        compose.setContent { App(model) }
        openBlurry(model, 2)
        await { compose.onAllNodesWithContentDescription("Marked for the trash", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithContentDescription("Marked for the trash", substring = true)[0].performTouchInput { longClick() }

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText(switch).assertIsOff().performClick()
        compose.onNodeWithText(switch).assertIsOn()
        compose.onNodeWithContentDescription("Share").performClick()
        val sender = sharedIntent().onChosen()!!
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        pick(sender)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        await { compose.onAllNodesWithText("Shared file moved to the trash", substring = true).fetchSemanticsNodes().isNotEmpty() }

        assertFalse(File(shared.path).exists())
        compose.onAllNodesWithText(switch).assertCountEquals(0) // the view closed

        compose.onNodeWithText("Undo").performClick()
        settle(model) { it.lastDecision == null }
        assertTrue(File(shared.path).exists())
    }

    @Test
    fun `with the switch off a share asks for nothing back`() {
        val shared = photo("a.jpg")
        val model = model()
        compose.setContent { App(model) }
        openBlurry(model, 1)
        await { compose.onAllNodesWithContentDescription("Marked for the trash", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithContentDescription("Marked for the trash", substring = true)[0].performTouchInput { longClick() }

        compose.onNodeWithContentDescription("Share").performClick()

        assertNull(sharedIntent().onChosen())
        assertTrue(File(shared.path).exists())
    }

    @Test
    fun `a view that is not shareable offers no switch`() {
        val model = model()
        compose.setContent {
            CompositionLocalProvider(LocalShareThenTrash provides model.shareThenTrash) {
                FullSizeViewer(listOf("/a.jpg"), "/a.jpg", onClose = {}, image = {}, shareable = false) { FullSizeBar("/a.jpg", false) {} }
            }
        }

        compose.onAllNodesWithText(switch).assertCountEquals(0)
    }
}
