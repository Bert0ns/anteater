// "Open with" of a file's full size view (docs/design.md §8): another app reads the file through the app's FileProvider.
package io.github.bert0ns.anteater.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.files.fileKind
import io.github.bert0ns.anteater.storageRoots
import io.github.bert0ns.anteater.trash.TRASH_FOLDER
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The file at [path], resolved, if "Open with" may hand it out: a file on one of the storage [volumes], outside the trash and
 * not an APK, so the provider never gives away the app's own data or a package to install, even through a link. Null otherwise.
 */
internal fun openableFile(path: String, volumes: List<String>): File? {
    val file = File(path).canonicalFile
    val onVolume = volumes.any { file.path.startsWith(File(it).canonicalPath + File.separator) }
    // Shared storage ignores case.
    val trashed = generateSequence(file.parentFile) { it.parentFile }.any { it.name.equals(TRASH_FOLDER, ignoreCase = true) }
    return file.takeIf { it.isFile && onVolume && !trashed && fileKind(it.path) != FileKind.APK }
}

/** The authority of the app's FileProvider, as the manifest declares it. */
internal fun fileAuthority(context: Context) = "${context.packageName}.files"

/** The chooser over `ACTION_VIEW` of [uri], with the MIME type of the extension of [path] and a grant to read it. */
internal fun openIntent(uri: Uri, path: String): Intent {
    val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(File(path).extension.lowercase())
    val view = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, type ?: "*/*")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // The chooser reads the grant from this clip.
    view.clipData = ClipData.newRawUri(null, uri)
    return Intent.createChooser(view, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

/** Asks which app opens the file at [path]. False when the file cannot be handed out or the chooser could not open. */
internal suspend fun openWith(context: Context, path: String): Boolean = try {
    // The type comes from the file the URI names, which a link at the path can make another.
    val intent = withContext(Dispatchers.IO) {
        openableFile(path, storageRoots(context))?.let { openIntent(FileProvider.getUriForFile(context, fileAuthority(context), it), it.path) }
    }
    if (intent != null) context.startActivity(intent)
    intent != null
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    // A volume that is gone or a path the provider does not cover ends in the toast, not a crash.
    Log.w("open", "Could not open $path", e)
    false
}
