// The detectors of files run in the last phase of the normal scan (docs/design.md §5).
package io.github.bert0ns.anteater.pipeline

import io.github.bert0ns.anteater.index.memoryIndex
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.Kind
import io.github.bert0ns.anteater.model.ReviewState
import io.github.bert0ns.anteater.sources.FilesystemMediaSource
import io.github.bert0ns.anteater.sources.InstalledPackages
import io.github.bert0ns.anteater.sources.PackageVersion
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class FileDetectorsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val index = memoryIndex()
    private val root by lazy { File(folder.root, "device") }
    private val installed = mutableMapOf<String, Long>()
    private val read = mutableListOf<String>()

    /** Each APK holds version 5 of the app its name says. */
    private val packages = object : InstalledPackages {
        override fun archive(file: File): PackageVersion {
            read += file.name
            return PackageVersion(file.nameWithoutExtension, 5)
        }

        override fun installedVersion(name: String) = installed[name]
    }

    @After
    fun close() = index.close()

    private fun file(path: String): File = File(root, path).apply {
        parentFile!!.mkdirs()
        writeText("not a photo")
    }

    private fun scan(images: Boolean = true, videos: Boolean = false) = runBlocking {
        Pipeline(index, detectors = emptyList(), groupDetectors = emptyList(), packages = packages).run(FilesystemMediaSource(root), images, videos)
    }

    private fun kinds(file: File): List<Kind> = runBlocking { index.signals(file.path) }.map { it.kind }

    @Test
    fun `the normal scan flags the APK of an installed app and reads no other file`() {
        installed["chat"] = 5
        val apk = file("Download/chat.apk")
        val other = file("Download/other.apk")
        file("Download/bundle.xapk")
        file("Download/notes.pdf")

        val stats = scan()

        assertEquals(listOf(Category.INSTALLED_APK), kinds(apk))
        assertEquals(emptyList<Kind>(), kinds(other))
        assertEquals(setOf("chat.apk", "other.apk"), read.toSet())
        assertEquals("fileDetectors", stats.phaseMs.keys.last())
    }

    @Test
    fun `an app installed or removed since the last scan changes the signals of an unchanged file`() {
        val apk = file("Download/chat.apk")
        scan()
        assertEquals(emptyList<Kind>(), kinds(apk))

        installed["chat"] = 5
        assertEquals(1, scan().detectorRuns)
        assertEquals(listOf(Category.INSTALLED_APK), kinds(apk))
        assertEquals(0, scan().detectorRuns)

        installed.clear()
        scan()
        assertEquals(emptyList<Kind>(), kinds(apk))
    }

    @Test
    fun `an APK kept before its app was installed comes back as new`() {
        val apk = file("Download/chat.apk")
        scan()
        runBlocking { index.setReviewState(apk.path, ReviewState.KEPT) }

        installed["chat"] = 5
        scan()

        assertEquals(emptySet<Any>(), runBlocking { index.keptSignals(apk.path) })
    }

    @Test
    fun `the normal scan flags empty and temporary files and stores nothing for the others`() {
        val part = file("Download/movie.part")
        val empty = file("Download/empty.txt").apply { writeText("") }
        val notes = file("Download/notes.txt")
        val nomedia = file("Download/.nomedia").apply { writeText("") }

        assertEquals(2, scan().detectorRuns)

        assertEquals(listOf(Category.EMPTY_TEMPORARY), kinds(part))
        assertEquals(listOf(Category.EMPTY_TEMPORARY), kinds(empty))
        assertEquals(emptyList<Kind>(), kinds(notes))
        assertEquals(emptyList<Kind>(), kinds(nomedia))
        assertEquals(0, scan().detectorRuns)
    }

    @Test
    fun `Scan videos never runs the file detectors`() {
        installed["chat"] = 5
        val apk = file("Download/chat.apk")

        val stats = scan(images = false, videos = true)

        assertEquals(emptyList<Kind>(), kinds(apk))
        assertEquals(emptyList<String>(), read)
        assertFalse("fileDetectors" in stats.phaseMs)
    }

    @Test
    fun `an APK that fails to read is a failure and the scan goes on`() {
        installed["chat"] = 5
        val broken = file("Download/broken.apk")
        val apk = file("Download/chat.apk")
        val failing = object : InstalledPackages by packages {
            override fun archive(file: File) = if (file == broken) error("damaged") else packages.archive(file)
        }

        val stats = runBlocking { Pipeline(index, detectors = emptyList(), groupDetectors = emptyList(), packages = failing).run(FilesystemMediaSource(root)) }

        assertEquals(listOf(broken.path to "installed_apk"), stats.failures.map { it.path to it.step })
        assertEquals(listOf(Category.INSTALLED_APK), kinds(apk))
    }
}
