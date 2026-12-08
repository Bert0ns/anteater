// Media sources: where the scan's files come from. Mirrors lab/src/anteater_lab/sources.py and docs/design.md §4.
package io.github.bert0ns.anteater.sources

import android.content.ContentResolver
import android.net.Uri
import android.provider.MediaStore
import androidx.tracing.trace
import io.github.bert0ns.anteater.files.audioOrFile
import io.github.bert0ns.anteater.files.isAudioExtension
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.PHOTOS_AND_VIDEOS
import io.github.bert0ns.anteater.model.toMediaRef
import io.github.bert0ns.anteater.trash.TRASH_FOLDER
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes

/**
 * Bump on every change that lets [mediaType] accept more, such as a new format or HEIF brand: the next walk reads the head of
 * every file and audio row again, and a file that is now a photo or a video changes its media type (docs/design.md §4).
 * Version 3 (#622) let an audio extension win over a video brand, and version 4 (#596) took raw photos and TIFF.
 */
const val HEAD_RULES_VERSION = 4

interface MediaSource {
    fun scan(): Flow<MediaRef>

    /**
     * [scan], free to leave out a path in [known] before any work on it. [MergedMediaSource] passes what the earlier sources
     * yielded, whose refs it keeps over a later one's, except a file's or an audio file's, which a photo or a video at the same
     * path replaces.
     */
    fun scan(known: Map<String, MediaRef>): Flow<MediaRef> = scan()

    /**
     * The roots the last [scan] listed in full. A file under one of them that [scan] did not
     * yield is gone; under any other root the scan could not look, so it says nothing.
     */
    val walkedRoots: List<File>

    /**
     * What the last [scan] counted, for the scan-time log: folders listed, entries listed, files whose head was sniffed,
     * the ftyp and EBML files turned away by an unknown brand, in all and by brand, MediaStore rows, and files a later
     * source found that an earlier one already had. A source counts what it does.
     */
    val counts: Map<String, Int> get() = emptyMap()
}

/**
 * Walks a folder tree and yields every file: the deep scan.
 *
 * Hidden folders and folders with a `.nomedia` file are included: that is where messaging apps
 * keep media the gallery never shows. Photos and videos are recognized by their content, not their extension, and every
 * other file is yielded as [MediaType.AUDIO] or [MediaType.FILE] ([audioOrFile]). A file that [indexed] has with the same path, size and mtime keeps the media
 * type the index has: the index took it, from this walk or from MediaStore, so its head is not read again.
 * Symlinks are skipped so no file is yielded twice, and so are FIFOs and other special files,
 * which would block or fail on read. Left out on purpose: the app trash, files in the system
 * trash or still being written (`.trashed-*`, `.pending-*`), `.nomedia` files, which free nothing and whose deletion lets
 * MediaStore index the folder, `Android/.Trash`, which is Samsung Gallery's recycle bin, and `Android/data` and
 * `Android/obb`, which Android 11 and newer keep from every app.
 */
class FilesystemMediaSource(
    private val root: File,
    /** Read once per scan, before the walk. Last, so a test can pass it as a trailing lambda. */
    private val indexed: suspend () -> Collection<MediaRef> = { emptyList() },
) : MediaSource {
    /** The root once the walk listed every folder; a folder that cannot be listed, or a missing root, leaves it out. */
    @Volatile // written on the IO thread of the flow, read by the collector
    override var walkedRoots: List<File> = emptyList()
        private set

    @Volatile
    override var counts: Map<String, Int> = emptyMap()
        private set

    override fun scan(): Flow<MediaRef> = flow {
        walkedRoots = emptyList()
        counts = emptyMap()
        var folderCount = 0
        var entryCount = 0
        var sniffCount = 0
        // The ftyp and EBML files turned away by a brand the list does not know: a video format it misses shows in the scan log.
        val unknownBrands = sortedMapOf<String, Int>()
        var listedAll = true
        // By path, so a file the index holds is yielded with the media type it was recorded with.
        val known = indexed().associateBy { it.path }
        val folders = ArrayDeque(listOf(root))
        while (folders.isNotEmpty()) {
            val folder = folders.removeFirst()
            val listing = trace("Walk.list") { folder.listFiles() }
            if (listing == null) listedAll = false
            folderCount++
            entryCount += listing?.size ?: 0
            // One stat per entry: it tells a folder from a file and gives the size and mtime. One section for the folder's entries.
            val entries = trace("Walk.stat") {
                listing.orEmpty().sortedBy { it.name }.mapNotNull { entry ->
                    try {
                        entry to Files.readAttributes(entry.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                    } catch (_: IOException) {
                        null // unreadable or vanished during the scan
                    }
                }
            }
            val (dirs, files) = entries.partition { (_, attributes) -> attributes.isDirectory }
            for ((file, attributes) in files) {
                if (isSkippedFile(file)) continue // the folders were decided when they were listed
                if (!attributes.isRegularFile) continue
                var found = file.toMediaRef(attributes)
                val indexedRef = known[found.path]
                if (indexedRef != null && indexedRef.size == found.size && indexedRef.mtimeNs == found.mtimeNs) {
                    found = indexedRef
                } else {
                    sniffCount++
                    val head = try {
                        head(file)
                    } catch (_: IOException) {
                        continue // the head cannot be read
                    }
                    val type = mediaType(head)
                    if (type == null) unknownBrand(head)?.let { brand -> unknownBrands.merge(brand, 1, Int::plus) }
                    found = found.copy(mediaType = walkedType(type, found))
                }
                emit(found)
            }
            // Depth first, in name order, like the lab's Path.walk.
            folders.addAll(0, dirs.map { it.first }.filter { !isSkippedFolder(root, it) })
        }
        if (listedAll) walkedRoots = listOf(root)
        counts = mapOf("folders" to folderCount, "entries" to entryCount, "sniffed" to sniffCount, "unknownContainers" to unknownBrands.values.sum()) +
            unknownBrands.mapKeys { (brand, _) -> "unknownBrand '$brand'" }
    }.flowOn(Dispatchers.IO)
}

/**
 * An audio extension wins over a video brand, so an `.m4a` that names `isom` or a `.weba` is audio and not an unreadable video.
 * A photo stays a photo (docs/design.md §4).
 */
internal fun walkedType(headType: MediaType?, found: MediaRef): MediaType {
    val other = audioOrFile(found.path, found.size)
    return if (headType == MediaType.IMAGE || headType == MediaType.VIDEO && other == MediaType.FILE) headType else other
}

private val SKIPPED_PREFIXES = listOf(".trashed-", ".pending-")
private val SKIPPED_FOLDERS = setOf("Android/data", "Android/obb", "Android/.Trash")

private fun isSkippedFolder(root: File, folder: File) = folder.name == TRASH_FOLDER || folder.relativeTo(root).invariantSeparatorsPath in SKIPPED_FOLDERS

/** A file the system is still writing or has trashed, or a `.nomedia` file, whatever its case. */
private fun isSkippedFile(file: File) = SKIPPED_PREFIXES.any(file.name::startsWith) || file.name.equals(".nomedia", ignoreCase = true)

/** Whether the deep scan leaves [file] out: a file it skips, or one below a skipped folder of its volume [root]. */
internal fun isSkipped(root: File, file: File): Boolean {
    if (isSkippedFile(file)) return true
    return generateSequence(file.parentFile) { it.parentFile }.takeWhile { it != root }.any { isSkippedFolder(root, it) }
}

/**
 * The images and videos MediaStore indexes, on every volume, the SD card included. It misses `.nomedia`
 * folders, which the deep scan covers, and leaves out what the deep scan leaves out. A video is one only in a
 * container the deep scan takes, by the MIME type MediaStore gave it. It walks no folder, so it reports no
 * walked root. [volumes] tell which folder is the root of a path. A video an earlier source found as a file with the same
 * size and mtime, and whose head names an audio brand (`M4A `, `M4B `, `M4P `, `F4A `), is left out: the walk found it is
 * no video, and MediaStore lists it all the same. So is a video at a path with an audio extension, which the walk takes as
 * audio whatever its brand. Nothing else is left out. An image row is yielded, since MediaStore is how a BMP or another
 * format the head does not take reaches the index after the walk found it a file, and so is a video whose brand the walk
 * does not know: each replaces the walk's file at its path.
 */
class MediaStoreSource(private val resolver: ContentResolver, private val volumes: List<File>) : MediaSource {
    override val walkedRoots: List<File> = emptyList()

    @Volatile
    override var counts: Map<String, Int> = emptyMap()
        private set

    override fun scan(): Flow<MediaRef> = scan(emptyMap())

    /**
     * A photo or video in [known] costs no stat: the walk already found it, and that is most of what MediaStore lists. Only
     * those count: a file there is a path whose head the walk did not take.
     */
    override fun scan(known: Map<String, MediaRef>): Flow<MediaRef> = flow {
        counts = emptyMap()
        var rows = 0
        var duplicates = 0
        // The query and the stats are one section; the emits wait for the collector, so they stay out of it. Without an emit
        // per row, each row checks for a stopped scan itself, so a stop does not wait for the stats of every row.
        val media = trace("Walk.mediaStore") {
            val paths = mutableListOf<Pair<String, MediaType>>()

            @Suppress("DEPRECATION") // DATA is the only way to the path, and All files access allows reading it
            suspend fun query(uri: Uri, type: MediaType) = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.MIME_TYPE), null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    currentCoroutineContext().ensureActive()
                    val path = cursor.getString(0) ?: continue
                    rows++
                    if (type == MediaType.IMAGE || cursor.getString(1) in VIDEO_MIME_TYPES) paths += path to type
                }
            }
            query(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), MediaType.IMAGE)
            query(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), MediaType.VIDEO)
            paths.sortedBy { it.first }.mapNotNull { (path, type) ->
                currentCoroutineContext().ensureActive()
                val earlier = known[path]
                if (earlier != null && earlier.mediaType in PHOTOS_AND_VIDEOS) {
                    duplicates++
                    return@mapNotNull null
                }
                // A video at a path with an audio extension is the walk's to type: audio, or a file when it is empty.
                if (type == MediaType.VIDEO && isAudioExtension(path)) return@mapNotNull null
                val file = File(path)
                if (isSkipped(volumes.firstOrNull(file::startsWith) ?: File("/"), file)) return@mapNotNull null
                try {
                    if (!Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) return@mapNotNull null
                    val ref = file.toMediaRef(type)
                    // The head is read again only for a video the walk found a file, which is a few files.
                    ref.takeUnless { type == MediaType.VIDEO && earlier?.let { it.size == ref.size && it.mtimeNs == ref.mtimeNs } == true && isAudioOnly(file) }
                } catch (_: IOException) {
                    null
                }
            }
        }
        counts = mapOf("mediaStoreRows" to rows, "duplicates" to duplicates)
        media.forEach { emit(it) }
    }.flowOn(Dispatchers.IO)
}

/**
 * Every file any source finds, once, except a file or audio file a later source finds to be a photo or a video, which comes again with
 * that media type: the index records the last ref it gets for a path. Each source builds its refs with [toMediaRef], so
 * the same file has the same path, size and mtime whichever source finds it.
 */
class MergedMediaSource(private val sources: List<MediaSource>) : MediaSource {
    override val walkedRoots: List<File> get() = sources.flatMap { it.walkedRoots }

    @Volatile
    private var duplicates = 0

    /** Its own duplicates are added to those a source left out itself. */
    override val counts: Map<String, Int>
        get() = (sources.flatMap { it.counts.toList() } + ("duplicates" to duplicates)).groupingBy { it.first }.fold(0) { sum, entry -> sum + entry.second }

    override fun scan(): Flow<MediaRef> = flow {
        duplicates = 0
        val seen = HashMap<String, MediaRef>()
        for (source in sources) {
            // A copy: the source may still read it while this adds the paths it yields.
            source.scan(HashMap(seen)).collect {
                val earlier = seen[it.path]
                if (earlier == null || earlier.mediaType !in PHOTOS_AND_VIDEOS && it.mediaType in PHOTOS_AND_VIDEOS) {
                    seen[it.path] = it
                    emit(it)
                } else {
                    duplicates++
                }
            }
        }
    }
}

/** The MIME types MediaStore gives the videos the deep scan takes by their head: MP4, MOV, 3GP, M4V, Matroska and WebM. */
private val VIDEO_MIME_TYPES = setOf("video/mp4", "video/quicktime", "video/3gpp", "video/3gpp2", "video/x-m4v", "video/x-matroska", "video/webm")

/** ISO base media brands of HEIF and AVIF images, which win wherever the ftyp box names them. */
private val HEIF_BRANDS = setOf(
    "heic", "heix", "heim", "heis", "hevc", "hevx", "mif1", "mif2", "msf1", "miaf", "avif", "avis",
)

/**
 * Major brands of MP4, MOV, 3GP and M4V. Audio-only files (M4A, M4B) and Canon's CR3 raw photos name isom among
 * their compatible brands too, so only the major brand counts.
 */
private val VIDEO_BRANDS = setOf(
    "isom", "iso2", "iso3", "iso4", "iso5", "iso6", "mp41", "mp42", "avc1", "mmp4",
    "XAVC", "qt  ", "3gp4", "3gp5", "3gp6", "3gp7", "3g2a", "M4V ", "M4VH", "M4VP",
    "iso7", "iso8", "iso9", "mp4v", "av01", "hev1", "hvc1", "dash", "msnv", "f4v ",
    "3gp8", "3gp9", "3g2b", "3g2c", "3gr6", "3gs6", "3ge6", "3gg6",
)

/** Enough for the magic bytes of every format and the brand list of a typical ftyp box. */
private const val HEAD_SIZE = 64

/** The first [HEAD_SIZE] bytes of [file], fewer for a shorter file. */
internal fun head(file: File): ByteArray = file.inputStream().use { input ->
    val buffer = ByteArray(HEAD_SIZE)
    var read = 0
    while (read < HEAD_SIZE) read += input.read(buffer, read, HEAD_SIZE - read).takeIf { it > 0 } ?: break
    buffer.copyOf(read)
}

/**
 * Major brands of audio-only files in an MP4 container: AAC audio, an audiobook, protected audio and Flash audio. The walk
 * turns them away without counting them as an unknown brand.
 */
private val AUDIO_BRANDS = setOf("M4A ", "M4B ", "M4P ", "F4A ")

/** Whether the head of [file] names an audio-only major brand. A file whose head cannot be read is not one. */
private fun isAudioOnly(file: File): Boolean = try {
    val head = head(file)
    head.size >= 12 && String(head, Charsets.ISO_8859_1).startsWith("ftyp", 4) && String(head, 8, 4, Charsets.ISO_8859_1) in AUDIO_BRANDS
} catch (_: IOException) {
    false
}

/** Raw photos and TIFF, by their first bytes. */
private val RAW_HEADS = listOf(
    "II*\u0000", // TIFF, little-endian: DNG, Sony ARW, Canon CR2, Nikon NEF, Pentax PEF, TIFF
    "MM\u0000*", // TIFF, big-endian
    "IIRO\u0008\u0000", // Olympus ORF, then the first IFD's offset, so text such as MMORPG is not one
    "IIRS\u0008\u0000",
    "MMOR\u0000\u0000",
    "IIU\u0000", // Panasonic RW2
    "FUJIFILMCCD-RAW", // Fujifilm RAF
)

/** Major brands of raw photos in an ftyp box: Canon's CR3. */
private val RAW_BRANDS = setOf("crx ")

/**
 * For a head [mediaType] turned away, the brand of its ftyp or EBML container when it is not one known to be something
 * other than a video: an ftyp major brand, or `ebml/` and the DocType. Null for a file that is no such container.
 */
internal fun unknownBrand(head: ByteArray): String? {
    val text = String(head, Charsets.ISO_8859_1)
    fun printable(value: String) = value.map { if (it.isISOControl() || it.code > 0x7e) '?' else it }.joinToString("")
    if (text.startsWith("ftyp", 4) && head.size >= 12) return text.substring(8, 12).takeIf { it !in AUDIO_BRANDS }?.let(::printable)
    if (!text.startsWith("\u001a\u0045\u00df\u00a3")) return null
    // The DocType element: its ID 0x4282, a one-byte size, then the text.
    val at = text.indexOf("\u0042\u0082")
    val size = head.getOrNull(at + 2)?.toInt()?.and(0xff) ?: 0
    val docType = if (at < 0 || size and 0x80 == 0) "?" else text.substring(at + 3, minOf(head.size, at + 3 + (size and 0x7f)))
    return "ebml/" + printable(docType)
}

/**
 * What the head of a file says it is, or null for neither an image nor a video.
 *
 * The index keeps what this refused as a file, by size and mtime (docs/design.md §4). A change that lets the head accept
 * more, such as a new format or HEIF brand, must bump [HEAD_RULES_VERSION] in the same change. Otherwise those files are
 * never sniffed again.
 */
internal fun mediaType(head: ByteArray): MediaType? {
    fun at(offset: Int, vararg bytes: Int) = head.size >= offset + bytes.size && bytes.indices.all { head[offset + it] == bytes[it].toByte() }
    fun text(offset: Int, value: String) = at(offset, *value.map { it.code }.toIntArray())
    val ftyp = text(4, "ftyp")
    val image = at(0, 0xff, 0xd8, 0xff) ||
        // JPEG
        at(0, 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a) ||
        // PNG
        text(0, "GIF87a") ||
        text(0, "GIF89a") ||
        (text(0, "RIFF") && text(8, "WEBP")) ||
        (ftyp && ftypBrands(head).any { it in HEIF_BRANDS }) ||
        RAW_HEADS.any { text(0, it) } ||
        (ftyp && ftypBrands(head).firstOrNull() in RAW_BRANDS)
    // Matroska and WebM: the EBML header, with the DocType a few bytes after it.
    val ebml = at(0, 0x1a, 0x45, 0xdf, 0xa3) && String(head, Charsets.ISO_8859_1).let { "matroska" in it || "webm" in it }
    return when {
        image -> MediaType.IMAGE
        ebml || ftyp && ftypBrands(head).firstOrNull() in VIDEO_BRANDS -> MediaType.VIDEO
        else -> null
    }
}

/** Major brand plus compatible brands: HEIF files may declare their brand in either. */
private fun ftypBrands(head: ByteArray): List<String> {
    if (head.size < 12) return emptyList()
    val boxSize = head.take(4).fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xff) }
    val boxEnd = minOf(boxSize, head.size.toLong()).toInt()
    fun brand(offset: Int) = String(head, offset, 4, Charsets.ISO_8859_1)
    return listOf(brand(8)) + (16..boxEnd - 4 step 4).map(::brand)
}
