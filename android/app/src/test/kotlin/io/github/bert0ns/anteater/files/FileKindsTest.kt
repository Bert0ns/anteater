package io.github.bert0ns.anteater.files

import io.github.bert0ns.anteater.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test
    fun `audio is a media type and no longer a file kind`() {
        assertFalse(FileKind.entries.any { it.value == "audio" })
        assertEquals(MediaType.AUDIO, MediaType.of("audio"))
    }

    @Test
    fun `a file with an audio extension is audio`() {
        for (extension in "mp3 m4a m4b aac ogg oga opus wav flac amr awb 3ga wma mid midi weba".split(" ")) {
            assertEquals(extension, MediaType.AUDIO, audioOrFile("/storage/emulated/0/Music/song.${extension.uppercase()}", 1))
        }
    }

    @Test
    fun `an empty audio file stays a file for the empty and temporary category`() {
        assertEquals(MediaType.FILE, audioOrFile("/storage/emulated/0/PTT-20240101-WA0001.opus", 0))
    }

    @Test
    fun `an audio extension is one whatever the file holds, an empty file too`() {
        assertTrue(isAudioExtension("/storage/emulated/0/Recordings/empty.M4A"))
        assertFalse(isAudioExtension("/storage/emulated/0/Movies/clip.mp4"))
    }

    @Test
    fun `any other file is a file`() {
        for (name in listOf("report.pdf", "clip.mp4", "README", ".opus")) assertEquals(name, MediaType.FILE, audioOrFile("/storage/emulated/0/$name", 10))
    }
}
