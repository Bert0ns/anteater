package io.github.bert0ns.anteater.ui

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.trash.TRASH_FOLDER
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OpenWithTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun file(path: String) = File(folder.root, path).apply {
        parentFile!!.mkdirs()
        writeText("x")
    }

    private val volumes get() = listOf(File(folder.root, "volume").path)

    @Test
    fun `a file on a volume can be opened`() {
        val file = file("volume/Download/report.pdf")

        assertEquals(file.canonicalFile, openableFile(file.path, volumes))
    }

    @Test
    fun `a file off the volumes, in the trash or gone cannot`() {
        val private = file("data/databases/index.db")
        val trashed = file("volume/$TRASH_FOLDER/1/report.pdf")
        val link = File(folder.root, "volume/link.db")
        link.parentFile!!.mkdirs()
        Files.createSymbolicLink(link.toPath(), private.toPath())

        assertNull(openableFile(private.path, volumes))
        assertNull(openableFile(trashed.path, volumes))
        assertNull(openableFile(trashed.path.replace(TRASH_FOLDER, TRASH_FOLDER.uppercase()), volumes))
        assertNull(openableFile(link.path, volumes))
        assertNull(openableFile("${folder.root}/volume/../data/databases/index.db", volumes))
        assertNull(openableFile("${folder.root}/volume/gone.pdf", volumes))
    }

    @Test
    fun `a folder, or a file of a folder whose name only starts like a volume's, cannot`() {
        val sibling = file("volume2/report.pdf")
        val directory = file("volume/Download/report.pdf").parentFile!!

        assertNull(openableFile(sibling.path, volumes))
        assertNull(openableFile(directory.path, volumes))
    }

    @Test
    fun `a link is judged by the file it points to`() {
        fun link(name: String, target: File) = File(folder.root, "volume/$name").also { Files.createSymbolicLink(it.toPath(), target.toPath()) }
        val apk = file("volume/payload.apk")
        val upper = file("volume/OTHER.APK")
        val trashed = file("volume/$TRASH_FOLDER/1/report.pdf")

        assertNull(openableFile(apk.path, volumes))
        assertNull(openableFile(link("note.pdf", apk).path, volumes))
        assertNull(openableFile(link("upper.pdf", upper).path, volumes))
        assertNull(openableFile(link("old.pdf", trashed).path, volumes))
    }

    @Test
    fun `the intent views the file with the type of its extension and a grant to read it`() {
        val uri = FileProvider.getUriForFile(context, fileAuthority(context), File("/storage/1234-ABCD/Download/Report.PDF"))

        val chooser = openIntent(uri, "/storage/1234-ABCD/Download/Report.PDF")

        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val view = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_VIEW, view.action)
        assertEquals("content", view.data!!.scheme)
        assertEquals("application/pdf", view.type)
        assertTrue(view.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals("*/*", openIntent(uri, "/storage/emulated/0/notes").getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!.type)
    }
}
