package io.github.bert0ns.anteater.detectors

import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.Signal
import io.github.bert0ns.anteater.sources.InstalledPackages
import io.github.bert0ns.anteater.sources.PackageVersion
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class InstalledApkDetectorTest {
    private val detector = InstalledApkDetector()

    private fun packages(archive: PackageVersion?, installed: Long?) = object : InstalledPackages {
        override fun archive(file: File) = archive

        override fun installedVersion(name: String) = installed.takeIf { name == "app.chat" }
    }

    private fun analyze(path: String, archive: PackageVersion? = PackageVersion("app.chat", 5), installed: Long? = 5): List<Signal> = runBlocking {
        detector.analyze(MediaRef(path, 10, 0, MediaType.FILE), AnalysisContext(packages = packages(archive, installed)))
    }

    private fun signal(installed: Long) = Signal("installed_apk", 1, Category.INSTALLED_APK, 1f, mapOf("package" to "app.chat", "version_code" to "5", "installed_version_code" to "$installed"))

    @Test
    fun `an APK of the installed version is flagged`() {
        assertEquals(listOf(signal(5)), analyze("/sdcard/Download/chat.apk"))
    }

    @Test
    fun `an APK older than the installed app is flagged`() {
        assertEquals(listOf(signal(9)), analyze("/sdcard/Download/chat.APK", installed = 9))
    }

    @Test
    fun `an APK newer than the installed app is an update, not flagged`() {
        assertEquals(emptyList<Signal>(), analyze("/sdcard/Download/chat.apk", installed = 4))
    }

    @Test
    fun `an APK of an app that is not installed, or that the phone cannot read, is not flagged`() {
        assertEquals(emptyList<Signal>(), analyze("/sdcard/Download/chat.apk", installed = null))
        assertEquals(emptyList<Signal>(), analyze("/sdcard/Download/chat.apk", archive = null))
        assertEquals(emptyList<Signal>(), analyze("/sdcard/Download/other.apk", archive = PackageVersion("app.other", 1)))
    }

    @Test
    fun `only apk files are read, not split bundles or other files`() {
        for (name in listOf("chat.apks", "chat.xapk", "chat.apkm", "chat.zip", "apk", "chat.apk.part")) {
            assertEquals(name, false, detector.accepts(MediaRef("/sdcard/Download/$name", 10, 0, MediaType.FILE)))
            assertEquals(name, emptyList<Signal>(), analyze("/sdcard/Download/$name"))
        }
        assertEquals(setOf(MediaType.FILE), detector.mediaTypes)
    }
}
