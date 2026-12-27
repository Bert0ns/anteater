package io.github.bert0ns.anteater.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.regex.Pattern

/** The app's build for this test: synthetic data, no storage access (app/src/nonMinifiedRelease). */
private const val TARGET = "io.github.bert0ns.anteater.profile"
private const val SEED_CODE = "/anteater/profile/"
private const val WAIT_MS = 15_000L
private const val SWIPE_STEPS = 10
private const val FLING_MS = 1_000L

/** The titles in English and Italian, which are the only things this test taps. A plain and a grouped category. */
private val CATEGORIES = listOf("Screenshots|Screenshot", "Similar copies|Copie simili")
private val BACK = Pattern.compile("Back|Indietro")
private const val CLEAN = "Clean|Pulisci"
private const val STORAGE = "Storage|Spazio"
private const val PHOTOS = "Photos|Foto"
private const val TRASH = "Trash|Cestino"
private const val SETTINGS = "Settings|Opzioni"

/**
 * Starts the app, opens a plain and a grouped category and scrolls them, then visits Storage (scrolling Photos),
 * Trash and Settings. It must only start, navigate and scroll, and never tap trash, keep, skip, undo, exclude or a setting.
 */
class HomeAndCategoriesGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    /** The first start fills the index. The rule clears the profile before it collects, so that code stays out of it. */
    @Before
    fun seed() {
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).executeShellCommand("am start -W -n $TARGET/io.github.bert0ns.anteater.MainActivity")
    }

    @Test
    fun generate() = rule.collect(TARGET, maxIterations = 8, filterPredicate = { SEED_CODE !in it }) {
        pressHome()
        startActivityAndWait()
        CATEGORIES.forEach { open(it) }
        visitStorage()
        visitDestination(TRASH)
        visitDestination(SETTINGS)
        findByLabelOrNull(CLEAN, timeoutMs = 2_000L)?.click() ?: device.pressBack()
        device.waitForIdle()
    }

    private fun MacrobenchmarkScope.open(category: String) {
        findByLabel(category).click()
        // Phone shows a Back button; open Fold shows the category beside the panel with no Back button.
        val hasBack = device.wait(Until.hasObject(By.desc(BACK)), 2_000L)
        device.waitForIdle()
        scrollLargestGrid()
        if (hasBack) {
            device.pressBack()
            device.waitForIdle()
        }
    }

    private fun MacrobenchmarkScope.visitStorage() {
        visitDestination(STORAGE)
        findByLabel(PHOTOS).click()
        device.waitForIdle()
        scrollLargestGrid()
    }

    private fun MacrobenchmarkScope.visitDestination(label: String) {
        findByLabel(label).click()
        device.waitForIdle()
    }

    /** Matches a Fold panel row or icon by content description first, else a phone row/tab/nav item by exact text. */
    private fun MacrobenchmarkScope.findByLabel(pattern: String): UiObject2 = checkNotNull(findByLabelOrNull(pattern, WAIT_MS)) { "no $pattern on screen" }

    private fun MacrobenchmarkScope.findByLabelOrNull(pattern: String, timeoutMs: Long): UiObject2? {
        val exact = Pattern.compile(pattern)
        val descPrefix = Pattern.compile("^($pattern)([,.\\s].*)?$")
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            device.findObject(By.desc(descPrefix))?.let { return it }
            device.findObject(By.text(exact))?.let { return it }
            Thread.sleep(200)
        }
        return null
    }

    private fun MacrobenchmarkScope.scrollLargestGrid() {
        check(device.wait(Until.hasObject(By.scrollable(true)), WAIT_MS)) { "no scrollable grid" }
        val grid = device.findObjects(By.scrollable(true))
            .maxBy { it.visibleBounds.width().toLong() * it.visibleBounds.height() }
        val bounds = grid.visibleBounds
        val (top, bottom) = bounds.top + bounds.height() / 5 to bounds.bottom - bounds.height() / 5
        // Swipes fast enough to fling, not UiObject2.fling, which waits five seconds on each for a scroll event that never comes.
        repeat(3) { swipe(bounds.centerX(), bottom, top) }
        repeat(3) { swipe(bounds.centerX(), top, bottom) }
    }

    private fun MacrobenchmarkScope.swipe(x: Int, from: Int, to: Int) {
        device.swipe(x, from, x, to, SWIPE_STEPS)
        Thread.sleep(FLING_MS)
    }
}
