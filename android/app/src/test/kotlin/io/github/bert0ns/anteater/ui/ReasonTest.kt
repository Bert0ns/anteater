package io.github.bert0ns.anteater.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.GROUP_KEY
import io.github.bert0ns.anteater.model.Protection
import io.github.bert0ns.anteater.model.ROLE_KEY
import io.github.bert0ns.anteater.model.Signal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReasonTest {
    private fun line(category: Category, vararg evidence: Pair<String, String>): String? {
        val signal = Signal("d", 1, category, 0.9f, mapOf(*evidence))
        return reasonOf(signal)?.text(ApplicationProvider.getApplicationContext<Context>().resources)
    }

    @Test
    fun `document with text says how much of the image it covers`() {
        assertEquals("Text on 23% of the image", line(Category.DOCUMENT, "probability" to "0.100", "text_coverage" to "0.2300"))
    }

    @Test
    fun `document credits the look when it did more of the work than the text`() {
        assertEquals("Looks like a document, a slide or a note", line(Category.DOCUMENT, "probability" to "0.900", "text_coverage" to "0.0120"))
    }

    @Test
    fun `document with a trace of text does not round it to nothing`() {
        assertEquals("Text on less than 1% of the image", line(Category.DOCUMENT, "probability" to "0.020", "text_coverage" to "0.0040"))
    }

    @Test
    fun `document with next to no text says it looks like one`() {
        assertEquals("Looks like a document, a slide or a note", line(Category.DOCUMENT, "probability" to "0.900", "text_coverage" to "0.0020"))
    }

    @Test
    fun `exposure names the case`() {
        assertEquals("Too dark", line(Category.BAD_EXPOSURE, "case" to "dark"))
        assertEquals("Too bright", line(Category.BAD_EXPOSURE, "case" to "bright"))
        assertEquals("Flat, with almost no contrast", line(Category.BAD_EXPOSURE, "case" to "flat"))
    }

    @Test
    fun `blurry says the subject is out of focus`() {
        assertEquals("Blurry, the subject is out of focus", line(Category.BLURRY, "global_variance" to "12.0", "peak_variance" to "30.0"))
    }

    @Test
    fun `an empty file and a temporary one say which they are`() {
        assertEquals("Empty file", line(Category.EMPTY_TEMPORARY, "empty" to "yes"))
        assertEquals("Temporary or unfinished file", line(Category.EMPTY_TEMPORARY, "extension" to "part"))
    }

    @Test
    fun `sticker names its folder`() {
        assertEquals("In a sticker folder", line(Category.STICKER, "sticker_folder" to "yes"))
    }

    @Test
    fun `screenshot gives the strongest rule that matched`() {
        assertEquals(
            "Its name or folder says screenshot (Screenshot)",
            line(Category.SCREENSHOT, "path_match" to "Screenshot", "screen_size" to "yes", "camera_exif" to "no", "size" to "1080x2400"),
        )
        assertEquals(
            "The size of a screen (1080×2400)",
            line(Category.SCREENSHOT, "path_match" to "", "screen_size" to "yes", "camera_exif" to "no", "size" to "1080x2400"),
        )
        assertEquals(
            "No camera data, like a screenshot",
            line(Category.SCREENSHOT, "path_match" to "", "screen_size" to "no", "camera_exif" to "no", "size" to "1080x2400"),
        )
    }

    @Test
    fun `screenshot without a rule the evidence backs gets the plain line`() {
        assertEquals("Looks like a screenshot", line(Category.SCREENSHOT, "path_match" to "", "screen_size" to "no", "camera_exif" to "yes"))
        assertEquals("Looks like a screenshot", line(Category.SCREENSHOT))
    }

    @Test
    fun `screenshot size without the size leaves out the brackets`() {
        assertEquals("The size of a screen", line(Category.SCREENSHOT, "screen_size" to "yes"))
    }

    @Test
    fun `forwarded gives the rule that added the most`() {
        assertEquals(
            "Looks like a meme or a greeting image",
            line(Category.FORWARDED, "probability" to "0.800", "messaging_folder" to "yes", "camera_exif" to "no"),
        )
        assertEquals(
            "In a messaging app folder",
            line(Category.FORWARDED, "probability" to "0.300", "messaging_folder" to "yes", "camera_exif" to "no"),
        )
        assertEquals(
            "No camera data, like a forwarded image",
            line(Category.FORWARDED, "probability" to "0.050", "messaging_folder" to "no", "camera_exif" to "no"),
        )
    }

    @Test
    fun `forwarded never credits a rule the evidence contradicts or lacks`() {
        assertEquals(
            "Looks forwarded from a messaging app",
            line(Category.FORWARDED, "probability" to "0.000", "messaging_folder" to "no", "camera_exif" to "yes"),
        )
        assertEquals("Looks forwarded from a messaging app", line(Category.FORWARDED))
    }

    @Test
    fun `forwarded with a low look and camera data credits the look, not the missing exif`() {
        assertEquals(
            "Looks like a meme or a greeting image",
            line(Category.FORWARDED, "probability" to "0.400", "messaging_folder" to "no", "camera_exif" to "yes"),
        )
    }

    @Test
    fun `burst tells the best shot from the others`() {
        assertEquals("Best of a burst of 4: the sharpest", line(Category.BURST, ROLE_KEY to "best", "shots" to "4"))
        assertEquals("One of a burst of 4, the sharpest is kept", line(Category.BURST, ROLE_KEY to "inferior", "shots" to "4"))
    }

    @Test
    fun `burst without a shot count gets the plain line`() {
        assertEquals("One of a burst, the sharpest is kept", line(Category.BURST, ROLE_KEY to "inferior"))
        assertEquals("One of a burst, the sharpest is kept", line(Category.BURST, ROLE_KEY to "inferior", "shots" to "many"))
        assertEquals("Best of a burst: the sharpest", line(Category.BURST, ROLE_KEY to "best"))
    }

    @Test
    fun `duplicates tell the best copy from the others`() {
        assertEquals("Identical to the best copy", line(Category.EXACT_DUPLICATE, GROUP_KEY to "g", ROLE_KEY to "inferior"))
        assertEquals("Best copy: the others are identical to it", line(Category.EXACT_DUPLICATE, GROUP_KEY to "g", ROLE_KEY to "best"))
        assertEquals("Looks like a copy of the best one", line(Category.NEAR_DUPLICATE, GROUP_KEY to "g", ROLE_KEY to "inferior", "distance" to "3"))
        assertEquals("Best copy: the others look like it", line(Category.NEAR_DUPLICATE, GROUP_KEY to "g", ROLE_KEY to "best", "distance" to "0"))
    }

    @Test
    fun `missing evidence still gives a plain line`() {
        assertEquals("Blurry, the subject is out of focus", line(Category.BLURRY))
        assertEquals("Looks like a document, a slide or a note", line(Category.DOCUMENT))
        assertEquals("Exposure looks wrong", line(Category.BAD_EXPOSURE))
    }

    @Test
    fun `a protection has no reason line`() {
        assertNull(reasonOf(Signal("faces", 1, Protection.FACES, 0.9f)))
    }

    @Test
    fun `short audio says it is a very short recording`() {
        assertEquals("A very short recording", line(Category.SHORT_AUDIO, "duration_ms" to "1500"))
    }

    @Test
    fun `a short clip says the piece that added the most`() {
        assertEquals("A short clip", line(Category.SHORT_CLIPS, "duration_chance" to "0.400"))
        assertEquals("A short clip taken within a minute of a photo", line(Category.SHORT_CLIPS, "duration_chance" to "0.360", "photo_chance" to "0.500"))
        assertEquals("A short take, then a longer one of the same moment", line(Category.SHORT_CLIPS, "duration_chance" to "0.400", "failed_take_chance" to "0.600"))
        assertEquals("Too dark", line(Category.SHORT_CLIPS, "duration_chance" to "0.280", "mistake" to "dark", "mistake_chance" to "0.800"))
        assertEquals("Blurry, the subject is out of focus", line(Category.SHORT_CLIPS, "duration_chance" to "0.280", "mistake" to "blurry", "mistake_chance" to "0.640"))
        assertEquals("A short clip with no sound and a low resolution, like a GIF", line(Category.SHORT_CLIPS, "duration_chance" to "0.280", "gif_chance" to "0.600"))
    }
}
