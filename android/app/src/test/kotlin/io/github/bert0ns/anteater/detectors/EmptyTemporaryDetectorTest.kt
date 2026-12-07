// Mirrors lab/tests/test_empty_temporary.py.
package io.github.bert0ns.anteater.detectors

import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.Signal
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class EmptyTemporaryDetectorTest {
    private val detector = EmptyTemporaryDetector()

    private fun ref(name: String, size: Long = 10) = MediaRef("/sdcard/Download/$name", size, 0, MediaType.FILE)

    private fun analyze(media: MediaRef) = runBlocking { detector.analyze(media, AnalysisContext()) }

    private fun signal(vararg evidence: Pair<String, String>) = listOf(Signal("empty_temporary", 1, Category.EMPTY_TEMPORARY, 1f, mapOf(*evidence)))

    @Test
    fun `a temporary extension is flagged whatever its case`() {
        for (extension in "tmp temp part crdownload partial download swp swo aria2 !ut !qb".split(" ")) {
            for (name in listOf("movie.$extension", "movie.${extension.uppercase()}")) {
                assertEquals(name, true, detector.accepts(ref(name)))
                assertEquals(name, signal("extension" to extension), analyze(ref(name)))
            }
        }
    }

    @Test
    fun `a file of 0 bytes is flagged whatever its name`() {
        for (name in listOf("notes.pdf", "notes", "app.log")) {
            assertEquals(name, signal("empty" to "yes"), analyze(ref(name, size = 0)))
        }
    }

    @Test
    fun `other files are left alone`() {
        for (name in listOf("a.cache", "a.bak", "a.old", "a.log", "a.pdf", "tmp", ".tmp", "a.tmp.pdf")) {
            assertEquals(name, false, detector.accepts(ref(name)))
            assertEquals(name, emptyList<Signal>(), analyze(ref(name)))
        }
    }

    @Test
    fun `nomedia is never flagged`() {
        for (name in listOf(".nomedia", ".NoMedia")) {
            assertEquals(name, false, detector.accepts(ref(name, size = 0)))
            assertEquals(name, emptyList<Signal>(), analyze(ref(name, size = 0)))
        }
    }
}
