package io.github.bert0ns.anteater.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class FileContentTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `a file shows as what its extension says, in any case`() {
        assertEquals(FileContent.PDF, contentOf("/sdcard/Documents/Report.PDF"))
        assertEquals(FileContent.TEXT, contentOf("/sdcard/Documents/notes.txt"))
        assertEquals(FileContent.TEXT, contentOf("/sdcard/Documents/README.md"))
        assertEquals(FileContent.NONE, contentOf("/sdcard/Documents/book.epub"))
        assertEquals(FileContent.NONE, contentOf("/sdcard/Documents/noextension"))
    }

    @Test
    fun `a short text file is read whole`() {
        val file = folder.newFile("a.txt").apply { writeText("héllo\nworld") }

        assertEquals(TextPreview("héllo\nworld", cut = false), readText(file))
    }

    @Test
    fun `a long text file is cut at the limit, and says so`() {
        val file = folder.newFile("a.txt").apply { writeText("abcdef") }

        assertEquals(TextPreview("abc", cut = true), readText(file, limit = 3))
    }

    @Test
    fun `an empty file has no text, and one that is gone cannot be read`() {
        assertEquals(TextPreview("", cut = false), readText(folder.newFile("empty.txt")))
        assertThrows(IOException::class.java) { readText(folder.root.resolve("gone.txt")) }
    }

    @Test
    fun `a page without a size is as tall as an A4 page`() {
        assertEquals(0.5f, pageAspect(100, 200), 0f)
        assertEquals(0.707f, pageAspect(0, 200), 0.001f)
        assertEquals(0.707f, pageAspect(100, 0), 0.001f)
    }
}
