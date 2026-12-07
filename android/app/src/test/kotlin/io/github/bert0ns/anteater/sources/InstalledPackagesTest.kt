package io.github.bert0ns.anteater.sources

import android.content.Context
import android.content.pm.PackageInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File

@RunWith(RobolectricTestRunner::class)
class InstalledPackagesTest {
    private val manager = ApplicationProvider.getApplicationContext<Context>().packageManager
    private val packages = AndroidPackages(manager)

    private fun info(name: String, version: Long) = PackageInfo().apply {
        packageName = name
        longVersionCode = version
    }

    @Test
    fun `an installed app gives its version code, and one that is not installed none`() {
        shadowOf(manager).installPackage(info("app.chat", 1L shl 33))

        assertEquals(1L shl 33, packages.installedVersion("app.chat"))
        assertNull(packages.installedVersion("app.gone"))
    }

    @Test
    fun `an APK whose manifest names no package gives none`() {
        shadowOf(manager).setPackageArchiveInfo("/sdcard/Download/nameless.apk", PackageInfo())

        assertNull(packages.archive(File("/sdcard/Download/nameless.apk")))
    }

    @Test
    fun `an APK file gives its package and version code, and one the phone cannot read none`() {
        shadowOf(manager).setPackageArchiveInfo("/sdcard/Download/chat.apk", info("app.chat", 7))

        assertEquals(PackageVersion("app.chat", 7), packages.archive(File("/sdcard/Download/chat.apk")))
        assertNull(packages.archive(File("/sdcard/Download/broken.apk")))
    }
}
