package io.github.bert0ns.anteater.files

import org.junit.Assert.assertEquals
import org.junit.Test

class FileKindsTest {
    @Test
    fun `the kind comes from the extension ignoring case`() {
        val expected = mapOf(
            "report.pdf" to FileKind.DOCUMENT,
            "Notes.TXT" to FileKind.DOCUMENT,
            "book.azw3" to FileKind.DOCUMENT,
            "backup.tar.gz" to FileKind.ARCHIVE,
            "disk.iso" to FileKind.ARCHIVE,
            "app.apk" to FileKind.APK,
            "bundle.xapk" to FileKind.APK,
            "PTT-20240101-WA0001.opus" to FileKind.AUDIO,
            "ring.MID" to FileKind.AUDIO,
            "msgstore.db.crypt14" to FileKind.OTHER,
            "config.json" to FileKind.OTHER,
            "sticker.webp" to FileKind.OTHER,
            "IMG_0001.ARW" to FileKind.OTHER,
            "README" to FileKind.OTHER,
            "trailing." to FileKind.OTHER,
        )

        assertEquals(expected, expected.keys.associateWith { fileKind("/storage/emulated/0/Download/$it") })
    }

    @Test
    fun `a name that starts with a dot and has no other has no extension`() {
        assertEquals(FileKind.OTHER, fileKind("/storage/emulated/0/.pdf"))
        assertEquals(FileKind.DOCUMENT, fileKind("/storage/emulated/0/.notes.pdf"))
    }

    @Test
    fun `the folder plays no part`() {
        assertEquals(FileKind.OTHER, fileKind("/storage/emulated/0/archive.zip/notes"))
    }
}
