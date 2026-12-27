// The app-managed trash (docs/design.md §9): the only code allowed to delete files.
package io.github.bert0ns.anteater.trash

import android.content.Context
import android.media.MediaScannerConnection
import android.os.storage.StorageManager
import android.util.Log
import io.github.bert0ns.anteater.files.audioOrFile
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.PHOTOS_AND_VIDEOS
import io.github.bert0ns.anteater.model.toMediaRef
import io.github.bert0ns.anteater.sources.FavoriteRequests
import io.github.bert0ns.anteater.sources.queryFavoritesAmong
import io.github.bert0ns.anteater.tracing.traceSuspend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.Properties
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Folder at the root of each storage volume. Hidden, and with a `.nomedia` so galleries skip it. */
const val TRASH_FOLDER = ".anteater-trash"

/**
 * Where to write a compressed copy of [original], a photo (`.jpg`, `.webp`, `.heic`) or, for a video, an MP4: next to
 * it, so moving it into place is a rename on the same volume. The scan skips `.pending-` files (§4).
 */
fun copyFileFor(original: File, mediaType: MediaType = MediaType.IMAGE, extension: String = if (mediaType == MediaType.VIDEO) "mp4" else "jpg"): File = File(original.parentFile, ".pending-anteater-${UUID.randomUUID()}.$extension")

/** The names [copyFileFor] gives. */
private val COPY_NAME = Regex("""^\.pending-anteater-[0-9a-f-]{36}\.(jpg|webp|heic|mp4)$""")

/** What [AppTrash.replaceWithCopy] did. The copy is discarded unless it is [Swapped]. */
sealed interface Swap {
    /** The copy, as it now is at the original's path. The original is in the trash. [favorite]: the gallery had it marked, and the copy is a new MediaStore row without the mark. */
    data class Swapped(val copy: MediaRef, val favorite: Boolean = false) : Swap

    /** Nothing changed: the original is where it was. */
    data object Untouched : Swap

    /** The copy never took the path and the original could not be put back: it waits in the trash. */
    data object LeftInTrash : Swap
}

data class TrashedImage(
    /** Where the image was, with the size and mtime it had: moving keeps both. */
    val original: MediaRef,
    val trashedAt: Instant,
    /** The file inside the trash. */
    val file: File,
    /** When the trash purges it, under the retention the user has chosen now. */
    val purgeAt: Instant,
    val seenAt: Instant = trashedAt,
    /** The compressed copy that took the original's path, as it was when it did. Null for an ordinary item. */
    val compressedCopy: MediaRef? = null,
    /** The gallery had it marked as a favourite when it went to the trash, so a restore asks for the mark again (docs/design.md §9). */
    val favorite: Boolean = false,
)

/**
 * The item's original path is not on the volume whose trash holds it, such as a trash folder copied by hand, so a
 * restore leaves it in the trash rather than copy it there (docs/design.md §9).
 */
val TrashedImage.awayFromItsVolume: Boolean
    get() {
        val volume = file.parentFile?.parentFile?.parentFile ?: return false
        // Canonical, as restore compares it: a path can reach its volume through a symlink.
        return !File(original.path).canonicalPath.startsWith(volume.canonicalPath + File.separator)
    }

/** One item restored from the trash, with what the restore displaced or took back so Undo can put it back cleanly. */
data class RestoredItem(
    val item: TrashedImage,
    /** The compressed copy moved to the trash by this restore, or null if none was displaced. */
    val displacedCopy: TrashedImage? = null,
    /** The day whose freed-space saving this restore took back, or null if none. */
    val takenBackOn: LocalDate? = null,
    /** An already-trashed copy folder that this restore marked `space-counted`, so Undo removes that mark. */
    val markedCopyFolder: File? = null,
)

interface Trash {
    /**
     * Moves images to the trash. Returns the item each moved image became: a file gone or changed since its scan stays
     * put. An item's [TrashedImage.file] is its exact name, since two items can hold equal originals.
     */
    suspend fun moveToTrash(images: List<MediaRef>): List<TrashedImage>

    /**
     * Moves files back to the trash while keeping their original [TrashedImage.trashedAt] and [TrashedImage.seenAt],
     * so undoing a restore does not restart the retention clock (docs/design.md §9).
     */
    suspend fun moveToTrashKeepingDates(items: List<TrashedImage>): List<TrashedImage>

    /** Moves images back to their original path. Returns the ones restored: an occupied path is never overwritten. */
    suspend fun restore(images: List<MediaRef>): List<MediaRef>

    /**
     * Restores exact trash [items] (by their file in the trash so twins sharing an original never collide) and records
     * any compressed copy displaced or saving taken back, for Undo.
     */
    suspend fun restoreItems(items: List<TrashedImage>): List<RestoredItem> {
        val restored = restore(items.map { it.original }).groupingBy { it }.eachCount().toMutableMap()
        return items.mapNotNull { item ->
            val left = restored[item.original] ?: 0
            if (left > 0) {
                restored[item.original] = left - 1
                RestoredItem(item)
            } else {
                null
            }
        }
    }

    /** Undoes a restore: moves [restored] back to the trash keeping their dates and puts back only copies that restore displaced. */
    suspend fun undoRestoreItems(restored: List<RestoredItem>): List<TrashedImage> = moveToTrashKeepingDates(restored.map { it.item })

    suspend fun trashed(): List<TrashedImage>

    /**
     * Deletes images from the trash for good, one item for each entry of [images], so two items that are the same image
     * go only when it is listed twice. Returns the ones deleted: a file the system would not delete is still in the trash.
     */
    suspend fun purge(images: List<MediaRef>): List<MediaRef>

    /**
     * Deletes for good the items whose files in the trash are [files], and no other, even one with an equal original.
     * Returns the originals it deleted: an item already gone, or a file that is no trash item, deletes nothing.
     */
    suspend fun purgeItems(files: Collection<File>): List<MediaRef>

    /** Deletes what has been in the trash for longer than the retention the user chose. Returns what it deleted. */
    suspend fun purgeExpired(): ExpiredPurge
}

/** What [Trash.purgeExpired] deleted, and the original paths of the items it read and left in the trash. */
data class ExpiredPurge(val purged: List<MediaRef>, val held: Set<String>) {
    /** [unheldPaths] without listing the trash again: what the purge read, minus what it deleted, is what is left. */
    val unheldPaths: List<String> get() = unheld(purged, held)

    companion object {
        val NONE = ExpiredPurge(emptyList(), emptySet())
    }
}

/**
 * The paths of [purged] that no item left in the trash holds, for the index to forget. A compressed original and
 * its copy share a path, so purging one must not drop the row the other still needs (docs/design.md §9).
 */
suspend fun Trash.unheldPaths(purged: List<MediaRef>): List<String> = unheld(purged, trashed().mapTo(HashSet()) { it.original.path })

private fun unheld(purged: List<MediaRef>, held: Set<String>): List<String> = purged.map { it.path }.filterNot { it in held }

/**
 * Each trashed file gets its own folder in the trash of its volume, holding the file under its
 * own name and an `origin.properties` with where it came from. The trash survives an uninstall
 * and needs no database to be restored. Moving is a rename, so it is instant and keeps the
 * file's mtime: a restored file is the same [MediaRef] as before.
 */
class AppTrash(
    /** The storage volume roots: each file goes to the trash on its own volume. */
    private val volumes: () -> List<File>,
    private val clock: Clock = Clock.systemUTC(),
    /** Read on every call, so a change applies to the images already in the trash. */
    private val retention: () -> Duration = { TrashRetention.DEFAULT },
    /** Which of the paths MediaStore flags as favourites now, read on the IO dispatcher. A throw counts as none. */
    private val favorites: (Collection<String>) -> Set<String> = { emptySet() },
    /** Told the paths of the restored images that were favourites, so the mark can be asked for again. Must return at once: a restore waits for it. */
    private val restoredFavorites: (List<String>) -> Unit = {},
    /** Told what a purge or a swap freed, and what a restore took back, for the history (docs/design.md §9). A throw is logged. */
    private val freed: (List<Freed>) -> Unit = {},
    /** The zone whose days the history counts in. */
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    /** Told about every path that appeared or disappeared, so MediaStore can catch up. */
    private val changed: (List<String>) -> Unit = {},
) : Trash {
    /** Held while an item is deleted, restored, or marked counted, so concurrent purges and restores count each item once. */
    private val deleting = Any()

    /** Parsed `origin.properties` per item folder path, avoiding repeated file opens and Properties parsing when listing the trash. */
    private val originCache = ConcurrentHashMap<String, CachedOrigin>()

    private class CachedOrigin(
        val originMtimeNs: Long,
        val originSize: Long,
        val original: MediaRef,
        val rawTrashedAt: Instant,
        val rawSeenAt: Instant?,
        val file: File,
        val compressedCopy: MediaRef?,
        val favorite: Boolean,
    ) {
        fun toTrashedImage(now: Instant, retention: Duration): TrashedImage {
            val trashedAt = if (rawTrashedAt > now) now else rawTrashedAt
            val seenAt = rawSeenAt?.takeIf { it <= now } ?: now
            return TrashedImage(original, trashedAt, file, maxOf(trashedAt, seenAt) + retention, seenAt, compressedCopy, favorite)
        }
    }

    internal var recordWriter: (File, MediaRef, Instant, Instant, MediaRef?, Boolean) -> Unit = ::writeOrigin

    /** Moves a file without replacing one already there. Tests swap it to fail a step. */
    internal var mover: (File, File) -> Unit = { from, to -> Files.move(from.toPath(), to.toPath()) }

    override suspend fun moveToTrash(images: List<MediaRef>): List<TrashedImage> = io {
        // A file or audio file is never a gallery favourite, so MediaStore is not asked about it.
        val flagged = flagged(images.filter { it.mediaType in PHOTOS_AND_VIDEOS }.map { it.path })
        val moved = images.mapNotNull { image ->
            val favorite = image.path in flagged
            val now = clock.instant()
            move(image, favorite = favorite, now = now)?.let { TrashedImage(image, now, File(it, File(image.path).name), now + retention(), now, favorite = favorite) }
        }
        changed(moved.map { it.original.path })
        moved
    }

    override suspend fun moveToTrashKeepingDates(items: List<TrashedImage>): List<TrashedImage> = undoRestoreItems(items.map { RestoredItem(it) })

    override suspend fun undoRestoreItems(restored: List<RestoredItem>): List<TrashedImage> = io {
        val flagged = flagged(restored.map { it.item.original }.filter { it.mediaType in PHOTOS_AND_VIDEOS }.map { it.path })
        val touched = mutableListOf<String>()
        val recounted = mutableListOf<Freed>()
        val moved = restored.mapNotNull { entry ->
            val item = entry.item
            val image = item.original
            val favorite = item.favorite || image.path in flagged
            val folder = move(image, compressedCopy = item.compressedCopy, favorite = favorite, now = item.trashedAt, seenAt = item.seenAt)
                ?: return@mapNotNull null
            touched += image.path
            val displaced = entry.displacedCopy
            if (displaced != null) {
                // Only put back the copy that this restore itself displaced, never a copy already in the trash before it.
                val copyTarget = File(displaced.original.path)
                if (!copyTarget.exists() && rootOf(copyTarget)?.canonicalFile == displaced.file.parentFile?.parentFile?.canonicalFile) {
                    synchronized(deleting) {
                        if (displaced.file.isFile) {
                            copyTarget.parentFile?.mkdirs()
                            if (runCatching { mover(displaced.file, copyTarget) }.isSuccess) {
                                deleteItem(displaced.file.parentFile!!)
                                touched += displaced.original.path
                            }
                        }
                    }
                }
            }
            val takenBackOn = entry.takenBackOn
            val copy = item.compressedCopy
            if (takenBackOn != null && copy != null) {
                synchronized(deleting) {
                    if (folder.isDirectory) {
                        markCounted(folder, takenBackOn)
                        recounted += Freed(takenBackOn, FreedKind.compressed(image.mediaType), saving(image, copy))
                    }
                }
            }
            val markedCopyFolder = entry.markedCopyFolder
            if (markedCopyFolder != null) {
                synchronized(deleting) {
                    if (markedCopyFolder.isDirectory && markedCopyFolder.canonicalFile.parentFile?.name == TRASH_FOLDER) {
                        runCatching { File(markedCopyFolder, COUNTED).delete() }
                    }
                }
            }
            TrashedImage(
                image,
                item.trashedAt,
                File(folder, File(image.path).name),
                maxOf(item.trashedAt, item.seenAt) + retention(),
                item.seenAt,
                copy,
                favorite,
            )
        }
        changed(touched.distinct())
        tell(recounted)
        moved
    }

    /**
     * Restoring an original whose path holds its compressed copy moves the copy to the trash first, so nothing is
     * deleted. A file at the path that is not that copy is never moved or overwritten, and the original stays.
     */
    override suspend fun restore(images: List<MediaRef>): List<MediaRef> {
        val (restored, favorites) = io {
            val all = items()
            val byOriginal = all.associateBy { it.original }
            restoreEntries(images.mapNotNull { byOriginal[it] }, all)
        }
        if (favorites.isNotEmpty()) restoredFavorites(favorites)
        return restored.map { it.item.original }
    }

    override suspend fun restoreItems(items: List<TrashedImage>): List<RestoredItem> {
        val (restored, favorites) = io {
            val all = items()
            val byFile = all.associateBy { it.file.path }
            restoreEntries(items.mapNotNull { byFile[it.file.path] }, all)
        }
        if (favorites.isNotEmpty()) restoredFavorites(favorites)
        return restored
    }

    /** Restores exact trash [entries], returning each [RestoredItem] and the paths among them that were favourites. */
    private fun restoreEntries(entries: List<TrashedImage>, allItems: List<TrashedImage>): Pair<List<RestoredItem>, List<String>> {
        val byOriginal = allItems.associateBy { it.original }
        val takenBack = mutableListOf<Freed>()
        // Restore compression originals before their trashed copies so a day's Restore keeps the original and leaves a same-path copy in the trash.
        val restored = entries.sortedByDescending { it.compressedCopy != null }.mapNotNull { item ->
            val image = item.original
            val target = File(image.path)
            // Files.move copies across volumes, and a 900 MB video must come back by rename or not at all.
            if (rootOf(target)?.canonicalFile != item.file.parentFile?.parentFile?.canonicalFile) return@mapNotNull null
            val copy = item.compressedCopy
            val copyTarget = copy?.let { File(it.path) }
            val copyFavorite = copy != null && copyTarget!!.exists() && flagged(listOf(copy.path)).isNotEmpty()
            synchronized(deleting) {
                if (!item.file.isFile) return@synchronized null
                val now = clock.instant()
                val copyFolder = if (copy != null && copyTarget!!.exists()) move(copy, favorite = copyFavorite, now = now) ?: return@synchronized null else null
                target.parentFile?.mkdirs()
                val moved = runCatching { mover(item.file, target) }.isSuccess
                if (moved) {
                    val countedOn = countedOn(item)
                    var takenBackOn: LocalDate? = null
                    var markedCopyFolder: File? = null
                    if (copy != null) {
                        if (countedOn != null) {
                            takenBack += Freed(countedOn, FreedKind.compressed(image.mediaType), -saving(image, copy))
                            takenBackOn = countedOn
                        }
                        // The copy in the trash, sent there now or before, frees nothing: the user has the original again.
                        if (copyFolder != null && copyFolder.isDirectory) {
                            markCounted(copyFolder, day(clock.instant()))
                        } else {
                            byOriginal[copy]?.file?.parentFile?.takeIf { it.isDirectory && !File(it, COUNTED).isFile }?.let {
                                markCounted(it, day(clock.instant()))
                                markedCopyFolder = it
                            }
                        }
                    }
                    deleteItem(item.file.parentFile!!)
                    val displacedCopy = if (copy != null && copyFolder != null) {
                        TrashedImage(copy, now, File(copyFolder, copyTarget!!.name), now + retention(), now, favorite = copyFavorite)
                    } else {
                        null
                    }
                    RestoredItem(item, displacedCopy, takenBackOn, markedCopyFolder)
                } else {
                    if (copyFolder != null && runCatching { mover(File(copyFolder, copyTarget!!.name), copyTarget) }.isSuccess) {
                        deleteItem(copyFolder)
                    }
                    null
                }
            }
        }
        changed(restored.flatMap { entry -> listOfNotNull(entry.item.original.path, entry.item.compressedCopy?.path) }.distinct())
        tell(takenBack)
        return restored to restored.filter { it.item.favorite }.map { it.item.original.path }
    }

    /**
     * Moves [original] to the trash and renames [copy], its compressed copy written by [copyFileFor], to [target]
     * (the original's path by default, or a new extension such as `.webp` for a compressed PNG).
     * The item records the copy, so restoring the original puts the copy in the trash in its place. The copy has the
     * original's media type, so a compressed video stays a video.
     */
    suspend fun replaceWithCopy(original: MediaRef, copy: File, target: File = File(original.path)): Swap = io {
        val originalFile = File(original.path)
        val copyRef = runCatching { copy.toMediaRef(original.mediaType) }.getOrNull()?.let { MediaRef(target.path, it.size, it.mtimeNs, original.mediaType) }
        val favorite = flagged(listOf(original.path)).isNotEmpty()
        val now = clock.instant()
        val folder = copyRef?.let { runCatching { move(original, it, favorite, now) }.getOrNull() }
        if (folder == null || runCatching { mover(copy, target) }.isFailure) {
            discardCopy(copy)
            if (folder == null) return@io Swap.Untouched
            if (runCatching { mover(File(folder, originalFile.name), originalFile) }.isFailure) {
                // The copy never took the path, so purging this item frees all of it, not what the copy would have saved.
                runCatching { File(folder, SWAP_FAILED).createNewFile() }
                return@io Swap.LeftInTrash
            }
            deleteItem(folder)
            return@io Swap.Untouched
        }
        changed(listOf(original.path, target.path).distinct())
        val counted = synchronized(deleting) {
            if (folder.isDirectory) {
                markCounted(folder, day(now))
                true
            } else {
                false
            }
        }
        if (counted) tell(listOf(Freed(day(now), FreedKind.compressed(original.mediaType), saving(original, copyRef))))
        Swap.Swapped(runCatching { target.toMediaRef(original.mediaType) }.getOrDefault(copyRef), favorite)
    }

    /**
     * Deletes a compressed copy that never took its original's place, and does nothing when it was never written.
     * Refuses anything but a file named by [copyFileFor] outside the trash.
     */
    internal fun discardCopy(copy: File) {
        check(COPY_NAME.matches(copy.name)) { "not a compressed copy: $copy" }
        if (!copy.exists()) return
        check(copy.isFile) { "not a file: $copy" }
        check(generateSequence(copy.canonicalFile.parentFile) { it.parentFile }.none { it.name == TRASH_FOLDER }) { "inside the trash: $copy" }
        copy.delete()
    }

    /** Discards the copies [copyFileFor] named in [folders], which a compression killed before its swap leaves behind. */
    internal fun discardCopiesIn(folders: Collection<File>) {
        for (folder in folders) {
            folder.listFiles { file -> COPY_NAME.matches(file.name) }.orEmpty().forEach { runCatching { discardCopy(it) } }
        }
    }

    override suspend fun trashed(): List<TrashedImage> = io { items() }

    override suspend fun purge(images: List<MediaRef>): List<MediaRef> = io {
        val wanted = images.groupingBy { it }.eachCount().toMutableMap()
        val items = items()
        counting { count ->
            items.filter { item ->
                val left = wanted[item.original] ?: 0
                left > 0 && purgeItem(item, count).also { if (it) wanted[item.original] = left - 1 }
            }.map { it.original }
        }
    }

    override suspend fun purgeItems(files: Collection<File>): List<MediaRef> = io {
        // Compared canonically, as restore does: only an item folder directly inside a volume's own trash goes. A bad entry is skipped.
        val roots = volumes().map { File(it, TRASH_FOLDER).canonicalFile }
        counting { count ->
            files.mapNotNull { file ->
                runCatching {
                    val folder = file.parentFile?.takeIf { it.canonicalFile.parentFile in roots } ?: return@runCatching null
                    val item = readItem(folder)?.takeIf { it.file == file } ?: return@runCatching null
                    item.original.takeIf { purgeItem(item, count) }
                }.getOrNull()
            }
        }
    }

    override suspend fun purgeExpired(): ExpiredPurge = io {
        val now = clock.instant()
        val expired = mutableListOf<MediaRef>()
        val held = HashSet<String>()
        counting { count ->
            for (volume in volumes()) {
                val trashFolder = File(volume, TRASH_FOLDER)
                for (folder in trashFolder.listFiles().orEmpty()) {
                    val item = readItem(folder, syncSeenAt = true) ?: continue
                    if (item.purgeAt <= now && purgeItem(item, count)) expired += item.original else held += item.original.path
                }
            }
        }
        ExpiredPurge(expired, held)
    }

    /** Runs [purge], then tells the history in one go what it counted, also when it throws halfway. */
    private inline fun <T> counting(purge: (count: (Freed) -> Unit) -> T): T {
        val counted = mutableListOf<Freed>()
        try {
            return purge { counted += it }
        } finally {
            tell(counted)
        }
    }

    /**
     * Deletes [item] for good and counts what that freed: the file's size, or nothing for one the history holds already.
     * A compressed original swapped before the history existed frees what its copy saved. Returns what [deleteItem] does.
     */
    private fun purgeItem(item: TrashedImage, count: (Freed) -> Unit): Boolean = synchronized(deleting) {
        // Gone already when another purge deleted it after this one read it.
        val there = item.file.isFile
        val bytes = item.file.length()
        val counted = countedOn(item) != null
        val swapFailed = File(item.file.parentFile, SWAP_FAILED).isFile
        deleteItem(item.file.parentFile!!).also { deleted ->
            if (!deleted || !there || counted) return@also
            val copy = item.compressedCopy?.takeUnless { swapFailed }
            val type = item.original.mediaType
            count(
                if (copy == null) {
                    Freed(day(clock.instant()), FreedKind.deleted(type), bytes)
                } else {
                    Freed(day(item.trashedAt), FreedKind.compressed(type), saving(item.original, copy))
                },
            )
        }
    }

    private fun day(instant: Instant): LocalDate = instant.atZone(zone()).toLocalDate()

    /**
     * Marks the item in [folder] as one the history holds already, with the [day] it counted it on. A file of its own, so a
     * write that fails cannot damage where the item came from.
     */
    private fun markCounted(folder: File, day: LocalDate) {
        runCatching { File(folder, COUNTED).writeText(day.toString()) }.onFailure { Log.w(TAG, "Could not mark a trash item as counted", it) }
    }

    /** The day [markCounted] gave [item], or null for an item the history does not hold. */
    private fun countedOn(item: TrashedImage): LocalDate? {
        val mark = File(item.file.parentFile, COUNTED)
        if (!mark.isFile) return null
        return runCatching { LocalDate.parse(mark.readText()) }.getOrDefault(day(item.trashedAt))
    }

    private fun tell(changes: List<Freed>) {
        if (changes.isEmpty()) return
        runCatching { freed(changes) }.onFailure { Log.w(TAG, "Could not keep the history of freed space", it) }
    }

    /** Returns the item folder the file went to, or null if it stayed where it was. */
    private fun move(
        image: MediaRef,
        compressedCopy: MediaRef? = null,
        favorite: Boolean = false,
        now: Instant = clock.instant(),
        seenAt: Instant = now,
    ): File? {
        val file = File(image.path)
        if (isOwnName(file.name)) return null
        if (!file.isFile || runCatching { file.toMediaRef(image.mediaType) }.getOrNull() != image) return null
        val root = rootOf(file) ?: return null
        val folder = File(root, UUID.randomUUID().toString())
        try {
            if (!folder.mkdirs()) return null
            File(root, ".nomedia").createNewFile()
            recordWriter(folder, image, now, seenAt, compressedCopy, favorite)
            if (file.renameTo(File(folder, file.name))) return folder
        } catch (_: IOException) {
        }
        deleteItem(folder)
        return null
    }

    /**
     * Reads the item folders [READS] at a time: each read waits on the file system, shared storage most of all.
     * The reads write nothing, and the items come in listing order before the sort, as one after another did.
     */
    private suspend fun items(): List<TrashedImage> = traceSuspend("Trash.items") {
        val folders = volumes().flatMap { volume -> File(volume, TRASH_FOLDER).listFiles().orEmpty().asList() }
        val live = folders.mapTo(HashSet(folders.size)) { it.path }
        originCache.keys.removeIf { it !in live }
        coroutineScope {
            folders.map { async(reads) { readItem(it) } }.awaitAll()
        }.filterNotNull().sortedByDescending { it.trashedAt }
    }

    private fun rootOf(file: File): File? {
        val path = file.canonicalPath
        val volume = volumes().firstOrNull { path.startsWith(it.canonicalPath + File.separator) } ?: return null
        return File(volume, TRASH_FOLDER)
    }

    private fun flagged(paths: Collection<String>): Set<String> = if (paths.isEmpty()) emptySet() else runCatching { favorites(paths) }.getOrDefault(emptySet())

    private fun writeOrigin(folder: File, image: MediaRef, trashedAt: Instant, seenAt: Instant, compressedCopy: MediaRef?, favorite: Boolean) {
        val origin = Properties()
        origin["path"] = image.path
        origin["size"] = image.size.toString()
        origin["mtime_ns"] = image.mtimeNs.toString()
        origin["media_type"] = image.mediaType.value
        origin["trashed_at"] = trashedAt.toString()
        origin["seen_at"] = seenAt.toString()
        if (compressedCopy != null) {
            origin["compressed_size"] = compressedCopy.size.toString()
            origin["compressed_mtime_ns"] = compressedCopy.mtimeNs.toString()
            if (compressedCopy.path != image.path) origin["compressed_path"] = compressedCopy.path
        }
        if (favorite) origin["favorite"] = "true"
        File(folder, ORIGIN).outputStream().use { origin.store(it, "Anteater trash: where this file came from") }
    }

    /** Null for anything the trash did not write, or that lost its file. */
    internal fun readItem(folder: File, syncSeenAt: Boolean = false): TrashedImage? = runCatching {
        val originFile = File(folder, ORIGIN)
        val attrs = Files.readAttributes(originFile.toPath(), BasicFileAttributes::class.java)
        val originMtimeNs = attrs.lastModifiedTime().to(TimeUnit.NANOSECONDS)
        val originSize = attrs.size()
        if (!syncSeenAt) {
            val cached = originCache[folder.path]
            if (cached != null && cached.originMtimeNs == originMtimeNs && cached.originSize == originSize && cached.file.isFile) {
                return cached.toTrashedImage(clock.instant(), retention())
            }
        }
        // No isFile first: opening a missing file or a folder throws, and the throw means null.
        val origin = Properties().apply { originFile.inputStream().use(::load) }
        val path = origin.getProperty("path") ?: return null
        val fileName = File(path).name
        if (isOwnName(fileName)) return null
        val file = File(folder, fileName).takeIf { it.isFile } ?: return null
        val now = clock.instant()
        val rawTrashedAt = origin.getProperty("trashed_at")?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return null
        val rawSeenAt = origin.parsedSeenAt()
        val effectiveRawSeenAt = if (syncSeenAt && (rawSeenAt == null || rawSeenAt > now)) {
            origin["seen_at"] = now.toString()
            runCatching {
                originFile.outputStream().use { origin.store(it, "Anteater trash: where this file came from") }
            }
            originCache.remove(folder.path)
            now
        } else {
            rawSeenAt
        }
        val size = origin.getProperty("size")?.toLongOrNull() ?: return null
        val mtimeNs = origin.getProperty("mtime_ns")?.toLongOrNull() ?: return null
        // An item written before the trash recorded media types holds an image. An unknown type, from a later build, reads as one
        // too: skipping the item would hide its file from the screen and from the retention for good.
        val recorded = MediaType.entries.firstOrNull { it.value == origin.getProperty("media_type") } ?: MediaType.IMAGE
        val compressedSize = origin.getProperty("compressed_size")?.toLongOrNull()
        // Audio trashed before audio had a media type of its own (#622) was a file, or a video when its head named a video
        // brand: it restores as the audio the scan now records. A compressed video stays one: its copy is a video.
        val remaps = recorded == MediaType.FILE || recorded == MediaType.VIDEO && compressedSize == null
        val mediaType = if (remaps && audioOrFile(path, size) == MediaType.AUDIO) MediaType.AUDIO else recorded
        val compressedMtimeNs = origin.getProperty("compressed_mtime_ns")?.toLongOrNull()
        val compressedPath = origin.getProperty("compressed_path") ?: path
        val compressedCopy = if (compressedSize != null && compressedMtimeNs != null) MediaRef(compressedPath, compressedSize, compressedMtimeNs, mediaType) else null
        val favorite = origin.getProperty("favorite") == "true"
        val entry = CachedOrigin(
            originMtimeNs = originMtimeNs,
            originSize = originSize,
            original = MediaRef(path, size, mtimeNs, mediaType),
            rawTrashedAt = rawTrashedAt,
            rawSeenAt = effectiveRawSeenAt,
            file = file,
            compressedCopy = compressedCopy,
            favorite = favorite,
        )
        if (!syncSeenAt) originCache[folder.path] = entry
        entry.toTrashedImage(now, retention())
    }.getOrNull()

    /** Deletes one item folder of the trash, never anything outside it. Returns false if it could not delete all of it. */
    internal fun deleteItem(folder: File): Boolean {
        val trash = folder.canonicalFile.parentFile
        check(trash?.name == TRASH_FOLDER) { "not a trash item: $folder" }
        originCache.remove(folder.path)
        return folder.deleteRecursively()
    }

    companion object {
        private const val TAG = "trash"
        private const val ORIGIN = "origin.properties"

        /** The marks of an item folder. */
        private const val COUNTED = "space-counted"
        private const val SWAP_FAILED = "swap-failed"

        /** The names of the trash's own files in an item folder. A file with no extension can be trashed, so these are refused. */
        private val OWN_NAMES = setOf(ORIGIN, COUNTED, SWAP_FAILED)

        /** Ignoring case: shared storage is case-insensitive, so `SPACE-COUNTED` would take the place of the mark. */
        private fun isOwnName(name: String) = name.lowercase(Locale.ROOT) in OWN_NAMES

        /** Item reads at once: enough for the file system to serve several, few enough to leave IO threads to the tiles. */
        private const val READS = 6
        private val reads = Dispatchers.IO.limitedParallelism(READS)

        fun forDevice(
            context: Context,
            clock: Clock = Clock.systemUTC(),
            retention: () -> Duration = { TrashRetention.DEFAULT },
        ): AppTrash {
            val storage = context.getSystemService(StorageManager::class.java)
            return AppTrash(
                volumes = { storage.storageVolumes.mapNotNull { it.directory } },
                clock = clock,
                retention = retention,
                favorites = { queryFavoritesAmong(context.contentResolver, it) },
                restoredFavorites = { paths -> FavoriteRequests.askAsync(context, paths) },
                changed = { paths ->
                    if (paths.isNotEmpty()) MediaScannerConnection.scanFile(context, paths.toTypedArray(), null, null)
                },
                freed = SpaceFreed.forDevice(context)::add,
            )
        }
    }
}

/** What a compressed copy takes less than its original. */
private fun saving(original: MediaRef, copy: MediaRef): Long = (original.size - copy.size).coerceAtLeast(0)

private fun Properties.parsedSeenAt(): Instant? = getProperty("seen_at")?.let { runCatching { Instant.parse(it) }.getOrNull() }

private fun Properties.seenAt(now: Instant): Instant = parsedSeenAt()?.takeIf { it <= now } ?: now

private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }
