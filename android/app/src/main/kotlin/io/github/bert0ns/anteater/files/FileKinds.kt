// The kind of a file that is neither a photo nor a video. Mirrors lab/src/anteater_lab/files.py and docs/design.md §4.
package io.github.bert0ns.anteater.files

import io.github.bert0ns.anteater.model.MediaType
import java.io.File

/** A file's kind, as the index's `file_kind` column stores it. */
enum class FileKind(val value: String) {
    DOCUMENT("document"),
    ARCHIVE("archive"),
    APK("apk"),
    OTHER("other"),
    ;

    companion object {
        fun of(value: String): FileKind = entries.first { it.value == value }
    }
}

/**
 * Bump on every change to [EXTENSIONS] or [AUDIO_EXTENSIONS]: the next scan recomputes the kind of every file row, and moves a
 * row between [MediaType.FILE] and [MediaType.AUDIO] when its extension says so.
 */
const val FILE_KINDS_VERSION = 2

/** Lowercase extensions by kind. Every other extension, and no extension, is [FileKind.OTHER]. */
private val EXTENSIONS = mapOf(
    FileKind.DOCUMENT to "pdf doc docx odt rtf txt md xls xlsx ods csv ppt pptx odp epub mobi azw3 djvu",
    FileKind.ARCHIVE to "zip rar 7z tar gz tgz bz2 xz zst iso",
    FileKind.APK to "apk apks xapk apkm",
)

private val KINDS = EXTENSIONS.flatMap { (kind, extensions) -> extensions.split(" ").map { it to kind } }.toMap()

/** Lowercase extensions of audio files, which are [MediaType.AUDIO] and have no kind. */
private const val AUDIO_EXTENSIONS = "mp3 m4a m4b aac ogg oga opus wav flac amr awb 3ga wma mid midi weba"

private val AUDIO = AUDIO_EXTENSIONS.split(" ").toSet()

/**
 * The media type of a file that is neither a photo nor a video: [MediaType.AUDIO] for a non-empty file with an audio extension,
 * [MediaType.FILE] for any other, so an empty one stays in the empty files category.
 */
fun audioOrFile(path: String, size: Long): MediaType = if (size > 0 && isAudioExtension(path)) MediaType.AUDIO else MediaType.FILE

/** Whether the file at [path] has an audio extension, ignoring case and whatever the file holds. */
fun isAudioExtension(path: String): Boolean = extension(File(path).name) in AUDIO

/** The kind of the file at [path], from its extension alone, ignoring case. */
fun fileKind(path: String): FileKind = KINDS[extension(File(path).name)] ?: FileKind.OTHER

/** What follows the last dot, lowercase. A name that starts with its only dot, such as `.nomedia`, has none. */
internal fun extension(name: String): String {
    val dot = name.lastIndexOf('.')
    return if (dot > 0) name.substring(dot + 1).lowercase() else ""
}
