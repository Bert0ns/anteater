package io.github.bert0ns.anteater.widget

import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Test

/** The first state of the table in docs/design.md §8 (Home screen widgets) that applies. */
class WidgetStateTest {
    private val all = MediaType.entries.toSet()
    private val photos = setOf(MediaType.IMAGE)
    private val blurry = WidgetCategoryFigures(Category.BLURRY, 2, 100)

    private fun media(vararg categories: WidgetCategoryFigures, finished: Boolean = true, unfinished: Boolean = false) = WidgetMediaFigures(categories.sumOf { it.bytes }, categories.toList(), finished, unfinished)

    private fun reading(images: WidgetMediaFigures = media(), videos: WidgetMediaFigures = media(), access: Boolean = true) = WidgetReading(
        access,
        WidgetFigures(
            MediaType.entries.associateWith {
                if (it == MediaType.IMAGE) {
                    images
                } else if (it == MediaType.VIDEO) {
                    videos
                } else {
                    media()
                }
            },
        ),
    )

    @Test
    fun `without access nothing else counts`() {
        assertEquals(WidgetState.NoAccess, reading(media(blurry), access = false).state(all))
        assertEquals(WidgetState.NoAccess, WidgetReading(false, null).state(all))
    }

    @Test
    fun `no record is not a phone never scanned`() = assertEquals(WidgetState.Computing, WidgetReading(true, null).state(all))

    @Test
    fun `something to free shows, whatever the scans did`() {
        val images = media(blurry, unfinished = true)
        val reading = reading(images, videos = media(finished = false))
        assertEquals(WidgetState.Normal(mapOf(MediaType.IMAGE to images)), reading.state(photos))
        assertEquals(all, (reading.state(all) as WidgetState.Normal).figures.keys)
        // Empty files free no space, and Clean lists them.
        val empty = media(WidgetCategoryFigures(Category.EMPTY_TEMPORARY, 3, 0))
        assertEquals(WidgetState.Normal(mapOf(MediaType.IMAGE to empty)), reading(empty).state(photos))
    }

    @Test
    fun `a type never scanned is named, before a scan that did not finish`() {
        val reading = reading(media(unfinished = true), videos = media(finished = false))
        assertEquals(WidgetState.NeverScanned(setOf(MediaType.VIDEO)), reading.state(all))
        assertEquals(WidgetState.ScanNotFinished(photos), reading.state(photos))
        // The widget opens the tab whose scan did not finish.
        assertEquals(WidgetState.ScanNotFinished(setOf(MediaType.VIDEO)), reading(videos = media(unfinished = true)).state(all))
    }

    @Test
    fun `nothing left needs every scan of the types on show`() {
        assertEquals(WidgetState.NothingLeft, reading().state(all))
        assertEquals(WidgetState.NothingLeft, reading(videos = media(finished = false)).state(photos))
    }

    @Test
    fun `an empty category does not take the state of its type`() {
        assertEquals(WidgetState.NothingLeft, reading(media(blurry)).state(photos, Category.BURST))
        assertEquals(WidgetState.ScanNotFinished(photos), reading(media(blurry, unfinished = true)).state(photos, Category.BURST))
        assertEquals(WidgetState.Normal(mapOf(MediaType.IMAGE to media(blurry))), reading(media(blurry)).state(photos, Category.BLURRY))
    }
}
