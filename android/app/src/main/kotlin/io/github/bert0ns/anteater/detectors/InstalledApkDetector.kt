// INSTALLED_APK: APK files whose app is already installed (docs/design.md §5).
// Android only: the lab cannot see the installed packages, so check_parity.py lists it in ANDROID_ONLY.
package io.github.bert0ns.anteater.detectors

import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.Signal
import java.io.File

/**
 * Flags an `.apk` whose app is installed at the same or a newer version, with a score of 1. A newer APK is an update, and an
 * app that is not installed may be one the user means to install. Split bundles (`.apks`, `.xapk`, `.apkm`) are left out.
 */
class InstalledApkDetector : Detector {
    override val id = "installed_apk"
    override val version = 1
    override val category = Category.INSTALLED_APK
    override val mediaTypes = setOf(MediaType.FILE)

    override fun accepts(media: MediaRef): Boolean = File(media.path).extension.equals("apk", ignoreCase = true)

    override suspend fun analyze(image: MediaRef, context: AnalysisContext): List<Signal> {
        if (!accepts(image)) return emptyList()
        val apk = context.packages.archive(File(image.path)) ?: return emptyList()
        val installed = context.packages.installedVersion(apk.name) ?: return emptyList()
        if (installed < apk.versionCode) return emptyList()
        val evidence = mapOf("package" to apk.name, VERSION_KEY to apk.versionCode.toString(), INSTALLED_VERSION_KEY to installed.toString())
        return listOf(Signal(id, version, Category.INSTALLED_APK, 1f, evidence))
    }

    companion object {
        const val VERSION_KEY = "version_code"
        const val INSTALLED_VERSION_KEY = "installed_version_code"
    }
}
