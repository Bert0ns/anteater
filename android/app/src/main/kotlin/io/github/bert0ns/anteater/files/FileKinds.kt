// The kind of a file that is neither a photo nor a video. Mirrors lab/src/anteater_lab/files.py and docs/design.md §4.
package io.github.bert0ns.anteater.files

import java.io.File

/** A file's kind, as the index's `file_kind` column stores it. */
enum class FileKind(val value: String) {
    DOCUMENT("document"),
    ARCHIVE("archive"),
    APK("apk"),
    AUDIO("audio"),
    OTHER("other"),
    ;

    companion object {
        fun of(value: String): FileKind = entries.first { it.value == value }
    }
}

/** Bump on every change to [EXTENSIONS]: the next scan recomputes the kind of every file row. */
const val FILE_KINDS_VERSION = 1

/** Lowercase extensions by kind. Every other extension, and no extension, is [FileKind.OTHER]. */
private val EXTENSIONS = mapOf(
    FileKind.DOCUMENT to "pdf doc docx odt rtf txt md xls xlsx ods csv ppt pptx odp epub mobi azw3 djvu",
    FileKind.ARCHIVE to "zip rar 7z tar gz tgz bz2 xz zst iso",
    FileKind.APK to "apk apks xapk apkm",
    FileKind.AUDIO to "mp3 m4a m4b aac ogg oga opus wav flac amr awb 3ga wma mid midi weba",
)

private val KINDS = EXTENSIONS.flatMap { (kind, extensions) -> extensions.split(" ").map { it to kind } }.toMap()

/** The kind of the file at [path], from its extension alone, ignoring case. */
fun fileKind(path: String): FileKind = KINDS[extension(File(path).name)] ?: FileKind.OTHER

/** What follows the last dot, lowercase. A name that starts with its only dot, such as `.nomedia`, has none. */
internal fun extension(name: String): String {
    val dot = name.lastIndexOf('.')
    return if (dot > 0) name.substring(dot + 1).lowercase() else ""
}
