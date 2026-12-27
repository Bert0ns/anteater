package io.github.bert0ns.anteater.ui

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.SuccessResult
import coil3.size.Size
import coil3.video.videoFrameMicros
import coil3.video.videoFrameOption
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.ranker.GROUP_CATEGORIES
import io.github.bert0ns.anteater.review.ReviewGroup
import io.github.bert0ns.anteater.review.ReviewItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
// Compose tests reach InputManager.getInstance, which SDK 37 removed. A phone's screen, so a few groups fit on it.
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class ClipLoopsTest {
    @get:Rule
    val compose = createComposeRule()

    private val players = Players(3_000)
    private val previews = FakeClips()
    private fun clips(count: Int) = (1..count).map { MediaRef("/sdcard/DCIM/Camera/clip$it.mp4", 2_000_000, 0, MediaType.VIDEO) }

    /** Clips of 1080p, which loop their file, but those at the positions in [large], in 4K, and those in [unsized], which the index has not read. */
    private fun page(clips: List<MediaRef>, unreadable: Set<Int> = emptySet(), large: Set<Int> = emptySet(), unsized: Set<Int> = emptySet()) = clips.mapIndexed { i, clip ->
        val pixels = if (i in large) {
            UHD
        } else if (i in unsized) {
            null
        } else {
            FULL_HD
        }
        ReviewGroup(clip.path, listOf(ReviewItem(clip, suggestTrash = true, isCandidate = true, unreadable = i in unreadable, durationMs = 3_000, pixels = pixels)))
    }

    /** Groups of a best copy and a copy, the copy first in grid order so a test sees which of the two moves. */
    private fun copies(count: Int) = (1..count).map {
        val best = ReviewItem(MediaRef("/sdcard/DCIM/Camera/best$it.mp4", 2_000_000, 0, MediaType.VIDEO), suggestTrash = false, isCandidate = false, isBest = true, durationMs = 61_000, pixels = FULL_HD)
        val copy = ReviewItem(MediaRef("/sdcard/Download/copy$it.mp4", 2_000_000, 0, MediaType.VIDEO), suggestTrash = true, isCandidate = true, durationMs = 61_000, pixels = FULL_HD)
        ReviewGroup("g$it", listOf(copy, best))
    }

    /** A frame a slideshow asked Coil for: where, when in the video, and how it decodes. */
    private data class Slide(val path: String, val ms: Long, val size: Size, val option: Int, val cache: CachePolicy)

    /** The frames the tiles asked Coil for at a time: the slideshows'. The still frames ask for no time. */
    private val slides = ConcurrentLinkedQueue<Slide>()
    private val frames get() = slides.map { it.path to it.ms }

    /** Whether a frame decodes to a small bitmap, as on the phone. */
    @Volatile
    private var decode = false

    /** Whether a frame decode waits until it is cancelled, as a slow one would, and the videos whose decode waits so. */
    @Volatile
    private var hang = false
    private val pending: MutableSet<String> = ConcurrentHashMap.newKeySet()

    @OptIn(DelicateCoilApi::class)
    @Before
    fun recordFrames() {
        // Robolectric decodes no video, so a frame with a time fails at once instead of on a thread of Coil's own.
        val record = Interceptor { chain ->
            val micros = chain.request.videoFrameMicros
            if (micros < 0) return@Interceptor chain.proceed()
            val path = (chain.request.data as File).path
            slides += Slide(path, micros / 1000, chain.size, chain.request.videoFrameOption, chain.request.memoryCachePolicy)
            if (decode) return@Interceptor SuccessResult(Bitmap.createBitmap(4, 4, Bitmap.Config.RGB_565).asImage(), chain.request, DataSource.DISK)
            if (hang) {
                pending += path
                try {
                    awaitCancellation()
                } finally {
                    pending -= path
                }
            }
            ErrorResult(null, chain.request, IllegalStateException("no video decoder"))
        }
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(ApplicationProvider.getApplicationContext()).components { add(record) }.build())
    }

    @OptIn(DelicateCoilApi::class)
    @After
    fun resetImageLoader() = SingletonImageLoader.reset()

    private fun show(page: List<ReviewGroup>, owner: LifecycleOwner? = null, category: Category = Category.SHORT_CLIPS, canPlay: Boolean = true, previewSettleMs: Long = 0L) {
        compose.setContent {
            val locals = listOfNotNull(
                LocalPlayerFactory provides players.factory,
                LocalClips provides { previews },
                LocalPreviewSettleMs provides previewSettleMs,
                owner?.let { LocalLifecycleOwner provides it },
            )
            CompositionLocalProvider(*locals.toTypedArray()) {
                CategoryScreen(page, page.size, emptySet(), category in GROUP_CATEGORIES, {}, { _, _ -> }, {}, mediaType = MediaType.VIDEO, category = category, canPlay = canPlay)
            }
        }
        settle()
    }

    /** Runs what the loops' thread holds, and [block] after it, there. */
    private fun onLoops(block: () -> Unit = {}) {
        val done = CountDownLatch(1)
        Handler(clipLoops).post {
            block()
            done.countDown()
        }
        assertTrue(done.await(5, TimeUnit.SECONDS))
    }

    /** Lets the screen and the loops' thread answer each other until both are quiet. */
    private fun settle() {
        repeat(3) {
            compose.waitForIdle()
            onLoops()
        }
        compose.waitForIdle()
    }

    private val running get() = players.made.filterNot { it.released }

    /**
     * Checks that [players] play the files [expected], in any order: the tiles that start in the same frame are lazy items that
     * Compose recomposes in an order of its own, not the grid's, so they post their plays to the loops' thread in that order.
     */
    private fun assertPlays(expected: List<String>, players: List<FakePlayer>) = assertEquals(expected.sorted(), players.flatMap { it.paths }.sorted())

    // The tile's click merges what is inside it, the slideshow too.
    private val slideshows get() = compose.onAllNodesWithTag("slideshow", useUnmergedTree = true).fetchSemanticsNodes().size
    private fun framesOf(path: String) = frames.filter { it.first == path }.map { it.second }

    /** Lets the slideshows show their first frame, which waits one step. */
    private fun firstSlide() {
        compose.mainClock.advanceTimeBy(SLIDE_MS)
        compose.waitForIdle()
    }

    @Test
    fun `the first tiles on screen play their clip muted and in a loop, on players that live on their own thread`() {
        show(page(clips(8)))

        assertEquals(LOOPING_CLIPS, players.made.size)
        assertPlays((1..LOOPING_CLIPS).map { "/sdcard/DCIM/Camera/clip$it.mp4" }, players.made)
        for (player in players.made) {
            assertEquals(clipLoops.thread, player.builtOn)
            assertNotEquals(Looper.getMainLooper().thread, player.builtOn)
            assertTrue(player.playing)
            assertTrue(player.muted)
            assertFalse(player.focus) // the user's music plays on
            assertTrue(player.soundless)
            assertTrue(player.repeating)
            assertEquals(C.TIME_END_OF_SOURCE, player.endMs) // a short clip loops whole
        }
    }

    @Test
    fun `the other clips on screen show the slideshow, which steps through eight frames across the clip, two a second`() {
        show(page(clips(8)))
        val third = "/sdcard/DCIM/Camera/clip3.mp4"
        assertTrue(slideshows > 0)
        assertEquals(compose.onAllNodesWithContentDescription("clip", substring = true).fetchSemanticsNodes().size - LOOPING_CLIPS, slideshows)
        assertTrue(framesOf(third).isEmpty()) // the first frame waits a step, so a tile a fling passes through decodes none

        repeat(SLIDE_FRAMES) {
            compose.mainClock.advanceTimeBy(SLIDE_MS)
            compose.waitForIdle()
        }

        assertEquals(listOf(187L, 562L, 937L, 1_312L, 1_687L, 2_062L, 2_437L, 2_812L), framesOf(third))
        assertTrue(framesOf("/sdcard/DCIM/Camera/clip1.mp4").isEmpty()) // a playing tile shows no slideshow
    }

    @Test
    fun `a slideshow draws the frames it decoded, and decodes each only once across cycles`() {
        decode = true
        show(page(clips(8)))
        val third = "/sdcard/DCIM/Camera/clip3.mp4"

        repeat(3 * SLIDE_FRAMES) {
            compose.mainClock.advanceTimeBy(SLIDE_MS)
            compose.waitForIdle()
        }

        assertEquals(SLIDE_FRAMES, framesOf(third).size)
        assertTrue(compose.onAllNodesWithTag("slide", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun `a slideshow decodes each frame once, small, at the closest sync frame and out of the shared memory cache`() {
        show(page(clips(8)))
        val third = "/sdcard/DCIM/Camera/clip3.mp4"

        repeat(3 * SLIDE_FRAMES) {
            compose.mainClock.advanceTimeBy(SLIDE_MS)
            compose.waitForIdle()
        }

        val asked = slides.filter { it.path == third }
        assertEquals(SLIDE_FRAMES, asked.size) // kept, or known not to decode, after the first round
        assertTrue(asked.all { it.size == Size(SLIDE_FRAME_PX, SLIDE_FRAME_PX) })
        assertTrue(asked.all { it.option == MediaMetadataRetriever.OPTION_CLOSEST_SYNC })
        assertTrue(asked.all { it.cache == CachePolicy.DISABLED }) // the grid's still frames stay in the cache
    }

    @Test
    fun `a tile that leaves the screen releases its player, and the tiles that come in take the free places`() {
        show(page(clips(16)))
        val first = players.made.toList()

        compose.onNode(hasScrollAction()).performScrollToIndex(15)
        settle()

        assertTrue(first.all { it.released })
        assertEquals(LOOPING_CLIPS, running.size)
        assertTrue(running.none { it.paths.single() in first.flatMap { old -> old.paths } })
    }

    @Test
    fun `an unreadable clip keeps its placeholder, with no slideshow, and gives its place to the next one`() {
        show(page(clips(8), unreadable = setOf(0)))

        assertPlays((2..LOOPING_CLIPS + 1).map { "/sdcard/DCIM/Camera/clip$it.mp4" }, players.made)
        assertTrue(framesOf("/sdcard/DCIM/Camera/clip1.mp4").isEmpty())
    }

    @Test
    fun `a clip that fails to play shows the slideshow, releases its player and gives its place to the next one`() {
        show(page(clips(8)))
        val failed = players.made.single { it.paths == listOf(clip(1)) } // not the first made, see assertPlays

        onLoops { failed.fail() }
        settle()

        assertTrue(failed.released)
        assertPlays((2..LOOPING_CLIPS + 1).map { "/sdcard/DCIM/Camera/clip$it.mp4" }, running)
        compose.onAllNodesWithTag("clipLoop").assertCountEquals(LOOPING_CLIPS)
        firstSlide()
        assertEquals(listOf(187L), framesOf("/sdcard/DCIM/Camera/clip1.mp4"))
    }

    @Test
    fun `a playing tile keeps playing while the grid scrolls, and the slideshows keep stepping`() {
        show(page(clips(16)))
        val first = players.made.toList()
        val grid = compose.onNode(hasScrollAction())

        grid.performTouchInput {
            down(center)
            moveBy(Offset(0f, -100f)) // the first row stays on screen
        }
        settle()
        firstSlide()

        assertEquals(first, running)
        assertTrue(slideshows > 0)
        assertTrue(frames.isNotEmpty())
        grid.performTouchInput { up() }
    }

    @Test
    fun `a playing tile that leaves the screen mid scroll lets go of its player, and its place is filled once the grid settles`() {
        show(page(clips(16)))
        val first = players.made.toList()
        val grid = compose.onNode(hasScrollAction())

        grid.performTouchInput {
            down(center)
            moveBy(Offset(0f, -700f)) // the first rows leave the screen
        }
        settle()
        assertTrue(first.all { it.released })
        assertEquals(LOOPING_CLIPS, players.made.size) // no player is built mid scroll
        assertTrue(slideshows > 0)

        grid.performTouchInput { up() }
        settle()
        assertEquals(LOOPING_CLIPS, running.size)
        assertTrue(running.none { it in first })
    }

    @Test
    fun `the tiles that play keep their places when the grid settles, ahead of tiles higher up`() {
        show(page(clips(16)))
        val grid = compose.onNode(hasScrollAction())
        grid.performScrollToIndex(5) // the third row, clips 5 and 6, at the top: the hint is the first item
        settle()
        val lower = running.toList()
        assertPlays(listOf("/sdcard/DCIM/Camera/clip5.mp4", "/sdcard/DCIM/Camera/clip6.mp4"), lower)

        grid.performScrollToIndex(3) // up by a row: clips 3 and 4 come on screen above them
        settle()

        assertEquals(lower, running)
    }

    @Test
    fun `a clip that plays again goes on from where it was`() {
        show(page(clips(16)))
        val clip1 = players.made.single { it.paths == listOf(clip(1)) }
        onLoops { clip1.seekTo(1_200) }

        compose.onNode(hasScrollAction()).performScrollToIndex(15)
        settle()
        assertTrue(clip1.released)
        compose.onNode(hasScrollAction()).performScrollToIndex(0)
        settle()

        val again = running.single { it.paths == clip1.paths }
        assertTrue(again.positionMs in 1_200L until 3_000L) // where it was, and a little after as it played
    }

    @Test
    fun `a clip that leaves and comes back before its release has run still goes on from where it was`() {
        show(page(clips(16)))
        val clip1 = players.made.single { it.paths == listOf(clip(1)) }
        onLoops { clip1.seekTo(1_200) }
        val busy = CountDownLatch(1)
        Handler(clipLoops).post { busy.await(5, TimeUnit.SECONDS) } // a release that takes its time
        val grid = compose.onNode(hasScrollAction())

        grid.performScrollToIndex(15)
        compose.waitForIdle()
        grid.performScrollToIndex(0)
        compose.waitForIdle()
        busy.countDown()
        settle()

        val again = running.single { it.paths == clip1.paths }
        assertTrue(again.positionMs in 1_200L until 3_000L)
    }

    @Test
    fun `a tile that leaves the screen cancels the frame its slideshow waits for`() {
        hang = true
        show(page(clips(16)))
        firstSlide()
        val waiting = pending.toSet()
        assertTrue(waiting.isNotEmpty())

        compose.onNode(hasScrollAction()).performScrollToIndex(15)
        settle()

        assertTrue(waiting.none { it in pending })
    }

    @Test
    fun `the app in the background plays nothing and runs no slideshow, and both start again when it comes back`() {
        val owner = object : LifecycleOwner {
            override val lifecycle: LifecycleRegistry = LifecycleRegistry.createUnsafe(this)
        }
        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        show(page(clips(8)), owner)
        val first = players.made.toList()

        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.CREATED } // ON_PAUSE, then ON_STOP
        settle()
        assertTrue(first.all { it.released })
        assertTrue(running.isEmpty())
        assertEquals(0, slideshows)

        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        settle()
        assertPlays(first.flatMap { it.paths }, running)
        assertTrue(running.all { it.playing })
        assertTrue(slideshows > 0)
    }

    @Test
    fun `remove animations turns the loops and the slideshow off`() {
        Settings.Global.putFloat(ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        show(page(clips(8)))

        assertTrue(players.made.isEmpty())
        assertEquals(0, slideshows)
        assertTrue(frames.isEmpty())
    }

    @Test
    fun `a hot phone or battery saver turns the loops into slideshows`() {
        show(page(clips(8)), canPlay = false)

        assertTrue(players.made.isEmpty())
        assertEquals(compose.onAllNodesWithContentDescription("clip", substring = true).fetchSemanticsNodes().size, slideshows)
        firstSlide()
        assertEquals(listOf(187L), framesOf("/sdcard/DCIM/Camera/clip1.mp4"))
    }

    private fun singleVideosMove(category: Category) {
        show(page(clips(8)), category = category)

        assertPlays((1..LOOPING_CLIPS).map { "/sdcard/DCIM/Camera/clip$it.mp4" }, players.made)
        assertTrue(players.made.all { it.endMs == LONG_LOOP_MS && it.repeating && it.muted })
        assertEquals(compose.onAllNodesWithContentDescription("clip", substring = true).fetchSemanticsNodes().size - LOOPING_CLIPS, slideshows)
    }

    @Test
    fun `blurry videos move as short clips do, and loop their first 10 seconds`() = singleVideosMove(Category.BLURRY)

    @Test
    fun `too dark or too bright videos move as short clips do, and loop their first 10 seconds`() = singleVideosMove(Category.BAD_EXPOSURE)

    @Test
    fun `forwarded videos move as short clips do, and loop their first 10 seconds`() = singleVideosMove(Category.FORWARDED)

    @Test
    fun `the full size view stops the loops and the slideshows, and closing it starts them again`() {
        show(page(clips(8)))

        compose.onNodeWithContentDescription("clip1.mp4", substring = true).performTouchInput { longClick() }
        settle()
        // Only the video of the full size view plays, which starts on its own, on the main thread.
        assertEquals(listOf("/sdcard/DCIM/Camera/clip1.mp4"), running.single().paths)
        assertEquals(Looper.getMainLooper().thread, running.single().builtOn)
        assertEquals(0, slideshows)

        compose.onNodeWithContentDescription("Close").performClick()
        settle()
        assertEquals(LOOPING_CLIPS, running.size)
        assertTrue(slideshows > 0)
    }

    @Test
    fun `the full size view's player starts only once the loops have released theirs`() {
        show(page(clips(8)))
        val loops = running.toList()
        val busy = CountDownLatch(1)
        Handler(clipLoops).post { busy.await(5, TimeUnit.SECONDS) } // releases that take their time

        compose.onNodeWithContentDescription("clip1.mp4", substring = true).performTouchInput { longClick() }
        compose.waitForIdle()
        assertTrue(players.made.none { it.builtOn == Looper.getMainLooper().thread })

        busy.countDown()
        settle()
        assertTrue(loops.all { it.released })
        assertEquals(listOf("/sdcard/DCIM/Camera/clip1.mp4"), players.made.single { it.builtOn == Looper.getMainLooper().thread }.paths)
    }

    private fun bestCopiesMove(category: Category) {
        show(copies(6), category = category)

        assertPlays(listOf("/sdcard/DCIM/Camera/best1.mp4", "/sdcard/DCIM/Camera/best2.mp4"), players.made)
        assertTrue(players.made.all { it.endMs == LONG_LOOP_MS && it.repeating })
        firstSlide()
        assertEquals(listOf(3_812L), framesOf("/sdcard/DCIM/Camera/best3.mp4"))
        assertTrue(frames.none { it.first.contains("copy") })
    }

    @Test
    fun `in exact copies the best copy of each group moves, the first two play their first 10 seconds and the copies keep their frame`() = bestCopiesMove(Category.EXACT_DUPLICATE)

    @Test
    fun `in similar copies the best copy of each group moves, the first two play their first 10 seconds and the copies keep their frame`() = bestCopiesMove(Category.NEAR_DUPLICATE)

    @Test
    @Config(qualifiers = "w320dp-h1200dp") // two copies to a row: the third group is further down
    fun `in takes the longest take of each group moves`() {
        fun take(group: Int, n: Int, length: Long) = ReviewItem(MediaRef("/sdcard/DCIM/Camera/take$group-$n.mp4", 2_000_000, 0, MediaType.VIDEO), suggestTrash = false, isCandidate = true, durationMs = length, pixels = FULL_HD)
        val takes = (1..4).map { ReviewGroup("t$it", listOf(take(it, 1, 2_000), take(it, 2, 9_000), take(it, 3, 5_000))) }

        show(takes, category = Category.TAKES)

        assertPlays(listOf("/sdcard/DCIM/Camera/take1-2.mp4", "/sdcard/DCIM/Camera/take2-2.mp4"), players.made)
        assertTrue(players.made.all { it.endMs == C.TIME_END_OF_SOURCE })
        firstSlide()
        assertEquals(listOf(562L), framesOf("/sdcard/DCIM/Camera/take3-2.mp4"))
        assertTrue(frames.none { it.first.endsWith("-1.mp4") || it.first.endsWith("-3.mp4") })
    }

    @Test
    fun `a moment whose longest take cannot be read moves its longest readable take`() {
        fun take(group: Int, n: Int, length: Long, unreadable: Boolean = false) = ReviewItem(MediaRef("/sdcard/DCIM/Camera/take$group-$n.mp4", 2_000_000, 0, MediaType.VIDEO), suggestTrash = false, isCandidate = true, unreadable = unreadable, durationMs = length, pixels = FULL_HD)
        val takes = listOf(ReviewGroup("t1", listOf(take(1, 1, 2_000), take(1, 2, 9_000, unreadable = true), take(1, 3, 5_000))))

        show(takes, category = Category.TAKES)

        assertEquals(listOf("/sdcard/DCIM/Camera/take1-3.mp4"), players.made.flatMap { it.paths })
    }

    private fun clip(n: Int) = "/sdcard/DCIM/Camera/clip$n.mp4"

    @Test
    fun `a video larger than 1080p never plays its file, shows the slideshow until its preview exists, and gives its place to the next tile`() {
        previews.gate = CompletableDeferred() // its preview is still being made
        show(page(clips(8), large = setOf(0)))

        assertPlays(listOf(clip(2), clip(3)), running)
        assertTrue(players.made.none { clip(1) in it.paths })
        firstSlide()
        assertEquals(listOf(187L), framesOf(clip(1)))
    }

    @Test
    fun `a video larger than 1080p loops its preview once the cache holds it, whole, as the preview holds only what the tile loops`() {
        previews.previews[clip(1)] = previews.preview(clip(1))
        show(page(clips(8), large = setOf(0)), category = Category.BLURRY)

        assertEquals(listOf(previews.preview(clip(1)).path to C.TIME_END_OF_SOURCE, clip(2) to LONG_LOOP_MS).sortedBy { it.first }, running.map { it.paths.single() to it.endMs }.sortedBy { it.first })
        assertTrue(running.all { it.muted && it.repeating && it.soundless })
        assertTrue(previews.made.isEmpty())
    }

    @Test
    fun `a tile on screen gets its preview on first view, one at a time in grid order, and then plays it`() {
        previews.gate = CompletableDeferred()
        show(page(clips(2), large = setOf(0, 1)))

        assertEquals(listOf(clip(1)), previews.made.toList())
        assertTrue(running.isEmpty())

        previews.gate!!.complete(Unit)
        settle()

        assertEquals(listOf(clip(1), clip(2)), previews.made.toList())
        assertPlays(listOf(clip(1), clip(2)).map { previews.preview(it).path }, running)
    }

    @Test
    fun `no preview is made while the grid scrolls, and the tiles that came on screen get theirs once it settles`() {
        for (n in 1..10) previews.previews[clip(n)] = previews.preview(clip(n)) // the first screen, which the job after a scan made
        show(page(clips(16), large = (0 until 16).toSet()))
        assertTrue(previews.made.isEmpty())
        val grid = compose.onNode(hasScrollAction())

        grid.performTouchInput {
            down(center)
            moveBy(Offset(0f, -700f))
        }
        settle()
        assertTrue(previews.made.isEmpty())

        grid.performTouchInput { up() }
        settle()
        assertTrue(previews.made.isNotEmpty())
        assertTrue(previews.made.all { it in (11..16).map(::clip) })
    }

    @Test
    fun `a preview that cannot be made leaves its tile on the slideshow, is not tried again, and does not make the video unreadable`() {
        previews.failing = setOf(clip(1))
        show(page(clips(2), large = setOf(0)))
        settle()

        assertEquals(listOf(clip(1)), previews.made.toList())
        assertEquals(listOf(clip(2)), running.flatMap { it.paths })
        firstSlide()
        assertEquals(listOf(187L), framesOf(clip(1))) // an unreadable video runs no slideshow
    }

    @Test
    fun `the full size view stops the preview being made, and closing it makes it again`() {
        previews.gate = CompletableDeferred()
        show(page(clips(8), large = setOf(0)))
        assertEquals(listOf(clip(1)), previews.made.toList())

        compose.onNodeWithContentDescription("clip2.mp4", substring = true).performTouchInput { longClick() }
        settle()
        assertEquals(listOf(clip(1)), previews.cancelled.toList())

        compose.onNodeWithContentDescription("Close").performClick()
        settle()
        assertEquals(listOf(clip(1), clip(1)), previews.made.toList())
    }

    @Test
    fun `a hot phone or battery saver makes no preview`() {
        show(page(clips(8), large = setOf(0)), canPlay = false)

        assertTrue(previews.made.isEmpty())
    }

    @Test
    fun `videos the index has not sized show the slideshow until their header is read, and then play their file when it is 1080p or less`() {
        previews.headers = (1..8).associate { clip(it) to FULL_HD } + (clip(1) to UHD)
        show(page(clips(8), unsized = (0 until 8).toSet()))

        assertEquals(listOf(clip(1)), previews.made.toList()) // only the 4K one is transcoded
        assertPlays(listOf(previews.preview(clip(1)).path, clip(2)), running)
    }

    @Test
    fun `a change in the list of moving tiles keeps what the unchanged tiles had, and drops what a changed one had`() = runBlocking {
        fun mover(n: Int, pixels: Long?, endMs: Long? = LONG_LOOP_MS, size: Long = 1_000) = Mover(MediaRef(clip(n), size, 0, MediaType.VIDEO), pixels, 60_000, endMs)
        previews.headers = mapOf(clip(1) to FULL_HD)
        previews.failing = setOf(clip(3))
        val motion = TileMotion(previews, LoopPlayers())
        val first = listOf(mover(1, null), mover(2, UHD), mover(3, UHD), mover(4, UHD))
        motion.find(first)
        for (mover in first) motion.make(mover)
        previews.headers = emptyMap() // a header read again would now fail
        previews.previews.clear() // a preview looked for again would now miss

        motion.find(listOf(mover(1, null), mover(2, UHD), mover(3, UHD), mover(4, UHD, endMs = null), mover(5, FULL_HD)))

        assertEquals(mapOf(clip(1) to File(clip(1)), clip(2) to previews.preview(clip(2)), clip(5) to File(clip(5))), motion.sources)
        assertEquals(setOf(clip(3)), motion.unmade) // not tried again
        assertEquals(listOf(clip(2), clip(3), clip(4)), previews.made.toList())

        motion.find(listOf(mover(2, UHD, size = 2_000))) // the video was edited
        assertEquals(emptyMap<Any, File>(), motion.sources)
    }

    private fun columns(): Int {
        val tops = compose.onAllNodesWithContentDescription(".mp4", substring = true).fetchSemanticsNodes().map { it.boundsInRoot.top }
        return tops.count { it == tops.min() }
    }

    @Test
    @Config(qualifiers = "w500dp-h900dp")
    fun `short clips have 2 columns on a compact width`() {
        show(page(clips(8)))

        assertEquals(2, columns())
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp")
    fun `short clips have 4 columns on a medium width`() {
        show(page(clips(8)))

        assertEquals(4, columns())
    }

    @Test
    @Config(qualifiers = "w500dp-h900dp")
    fun `forwarded videos have 2 columns on a compact width, as short clips do`() {
        show(page(clips(8)), category = Category.FORWARDED)

        assertEquals(2, columns())
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp")
    fun `blurry videos have 4 columns on a medium width, as short clips do`() {
        show(page(clips(8)), category = Category.BLURRY)

        assertEquals(4, columns())
    }

    @Test
    fun `preview transcoding waits for the settle delay so quick tab hops start nothing`() {
        show(page(clips(2), large = setOf(0)), previewSettleMs = PREVIEW_SETTLE_MS)
        assertTrue(previews.made.isEmpty())

        compose.mainClock.advanceTimeBy(PREVIEW_SETTLE_MS + 10)
        settle()
        assertEquals(listOf(clip(1)), previews.made.toList())
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp")
    fun `two video copies take half a row each on a wide screen`() {
        show(copies(8), category = Category.EXACT_DUPLICATE)

        // Half of 800 dp less the margins and the space between. The test screen is at 1 px a dp.
        val width = compose.onAllNodesWithContentDescription("Best copy", substring = true)[0].fetchSemanticsNode().boundsInRoot.width
        assertTrue("$width", width in 380f..384f)
    }
}
