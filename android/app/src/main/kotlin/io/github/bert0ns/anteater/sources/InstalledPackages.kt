// The apps installed on the phone and the ones APK files hold, for the installed APKs detector (docs/design.md §5).
// Android only: the lab cannot see the installed packages.
package io.github.bert0ns.anteater.sources

import android.content.pm.PackageManager
import java.io.File

/** The app an APK file holds, and its version code. */
data class PackageVersion(val name: String, val versionCode: Long)

interface InstalledPackages {
    /** The app the APK at [file] holds, null when the phone cannot read it. */
    fun archive(file: File): PackageVersion?

    /** The version code of the installed app [name], null when it is not installed. */
    fun installedVersion(name: String): Long?

    companion object {
        /** Reads no APK, for a run with no phone to ask. */
        val NONE = object : InstalledPackages {
            override fun archive(file: File): PackageVersion? = null

            override fun installedVersion(name: String): Long? = null
        }
    }
}

/** Sees every installed app, which needs `QUERY_ALL_PACKAGES` in the manifest. */
class AndroidPackages(private val manager: PackageManager) : InstalledPackages {
    @Suppress("DEPRECATION") // The flags overload needs Android 13, and no flag is asked for.
    override fun archive(file: File): PackageVersion? {
        val info = manager.getPackageArchiveInfo(file.path, 0) ?: return null
        // A damaged manifest can name no package, whatever the platform type says.
        val name: String? = info.packageName
        return name?.let { PackageVersion(it, info.longVersionCode) }
    }

    @Suppress("DEPRECATION") // As above.
    override fun installedVersion(name: String): Long? = try {
        manager.getPackageInfo(name, 0).longVersionCode
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }
}
