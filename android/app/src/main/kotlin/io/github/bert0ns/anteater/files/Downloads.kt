// "Organize Downloads" (docs/design.md §8): moves the photos, videos, audio and documents that sit directly in Download/
// to the standard folder of their type on the same volume. Android only: the lab has no counterpart.
package io.github.bert0ns.anteater.files

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Environment
import android.util.Log
import io.github.bert0ns.anteater.detectors.EmptyTemporaryDetector
import io.github.bert0ns.anteater.index.ImageIndex
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.toMediaRef
import io.github.bert0ns.anteater.pipeline.IndexWorker
import io.github.bert0ns.anteater.sources.FavoriteRequests
import io.github.bert0ns.anteater.sources.head
import io.github.bert0ns.anteater.sources.isSkipped
import io.github.bert0ns.anteater.sources.mediaType
import io.github.bert0ns.anteater.sources.queryFavoritesAmong
import io.github.bert0ns.anteater.sources.walkedType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.TimeUnit

/** A file modified more recently than this may still be downloading. */
private val RECENT_MS = TimeUnit.MINUTES.toMillis(5)

private val temporary = EmptyTemporaryDetector()

/** The standard folder, on the same volume, that a file of [type] moves to. Every [MediaType.FILE] listed is a document. */
fun destinationFolder(type: MediaType): String = when (type) {
    MediaType.IMAGE -> Environment.DIRECTORY_PICTURES
    MediaType.VIDEO -> Environment.DIRECTORY_MOVIES
    MediaType.AUDIO -> Environment.DIRECTORY_MUSIC
    MediaType.FILE -> Environment.DIRECTORY_DOCUMENTS
}

/** Where [file], which sits in `<volume>/Download/`, moves to. */
internal fun destinationOf(file: MediaRef): File = File(File(file.path).parentFile!!.parentFile, "${destinationFolder(file.mediaType)}/${File(file.path).name}")

/**
 * The files directly in `Download/` of each of [volumes] that can move, typed as the scan types them, by name. Left out:
 * folders, links, empty and temporary files, files modified in the last 5 minutes, and files that are no photo, video, audio
 * or document. Reads the disk: call it off the main thread.
 */
fun movableDownloads(volumes: List<String>, now: Long = System.currentTimeMillis()): List<MediaRef> = volumes.flatMap { volume ->
    val root = File(volume)
    File(root, Environment.DIRECTORY_DOWNLOADS).listFiles().orEmpty().sortedBy { it.name.lowercase() }.mapNotNull { file ->
        try {
            val attributes = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            val found = file.toMediaRef(attributes, MediaType.FILE)
            if (!attributes.isRegularFile || isSkipped(root, file) || temporary.accepts(found)) return@mapNotNull null
            if (attributes.lastModifiedTime().toMillis() > now - RECENT_MS) return@mapNotNull null
            val type = walkedType(mediaType(head(file)), found)
            found.copy(mediaType = type).takeIf { type != MediaType.FILE || fileKind(file.path) == FileKind.DOCUMENT }
        } catch (_: IOException) {
            null // vanished or unreadable
        }
    }
}

/** What [moveDownloads] did: the files it moved with their new paths, and how many stayed because their name was taken. */
data class Moved(val moved: List<Pair<MediaRef, String>>, val collisions: Int)

/**
 * Renames each of [files] into its [destinationOf], creating the folder when one moves there. A file whose name is taken
 * there stays in `Download/`: nothing is ever overwritten. Blocks.
 */
internal fun moveDownloads(files: List<MediaRef>): Moved {
    val moved = mutableListOf<Pair<MediaRef, String>>()
    var collisions = 0
    for (file in files) {
        val to = destinationOf(file)
        // Gone since the list was read: no folder is made for it.
        if (!File(file.path).isFile) continue
        try {
            to.parentFile!!.mkdirs()
            Files.move(File(file.path).toPath(), to.toPath())
            moved += file to to.path
        } catch (_: FileAlreadyExistsException) {
            collisions++
        } catch (e: IOException) {
            // Gone just now, or the folder cannot be made: the file stays where it was.
            Log.w("organize", "Could not move ${file.path}", e)
        }
    }
    return Moved(moved, collisions)
}

/**
 * Moves [files] out of `Download/` while no scan or compression batch runs, then tells MediaStore about both paths,
 * keeps the gallery's favourites and records the new path of each file the index holds.
 */
suspend fun organizeDownloads(
    context: Context,
    index: ImageIndex,
    files: List<MediaRef>,
    favoritesAmong: (Collection<String>) -> Set<String> = { queryFavoritesAmong(context.contentResolver, it) },
    askFavorites: (Collection<String>) -> Unit = { FavoriteRequests.askAsync(context, it) },
): Moved = IndexWorker.running.withLock {
    // Once files move, the index and MediaStore must hear of it even if the screen goes away.
    withContext(NonCancellable + Dispatchers.IO) {
        val favorites = favoritesAmong(files.filter { it.mediaType == MediaType.IMAGE || it.mediaType == MediaType.VIDEO }.map { it.path })
        val result = moveDownloads(files)
        val paths = result.moved.flatMap { (from, to) -> listOf(from.path, to) }
        if (paths.isNotEmpty()) MediaScannerConnection.scanFile(context, paths.toTypedArray(), null, null)
        for ((from, to) in result.moved) index.replaceCompressedPath(from.path, from.copy(path = to), onlyIfPresent = true)
        // A rename can give the file a new MediaStore row without the mark.
        val keep = result.moved.filter { (from, _) -> from.path in favorites }.map { it.second }
        if (keep.isNotEmpty()) askFavorites(keep)
        result
    }
}
