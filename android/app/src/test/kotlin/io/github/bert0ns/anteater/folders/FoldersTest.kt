package io.github.bert0ns.anteater.folders

import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FoldersTest {
    @Test
    fun `any folder of the path counts, the file name does not`() {
        assertTrue(isCameraFolder("/storage/emulated/0/DCIM/Camera/a.jpg"))
        assertTrue(isMessagingFolder("/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/a.jpg"))
        assertTrue(isMessagingFolder("/storage/emulated/0/Pictures/Telegram/a.jpg"))
        assertFalse(isCameraFolder("/storage/emulated/0/Download/DCIM"))
        assertFalse(isMessagingFolder("/storage/emulated/0/Download/whatsapp.jpg"))
    }

    @Test
    fun `an excluded folder covers its subfolders but not a sibling that shares its name`() {
        val excluded = listOf("/storage/emulated/0/Pictures/Family")

        assertTrue(isExcluded("/storage/emulated/0/Pictures/Family/a.jpg", excluded))
        assertTrue(isExcluded("/storage/emulated/0/Pictures/Family/2020/a.jpg", excluded))
        assertFalse(isExcluded("/storage/emulated/0/Pictures/Family2/a.jpg", excluded))
        assertFalse(isExcluded("/storage/emulated/0/Pictures/a.jpg", excluded))
        assertFalse(isExcluded("/storage/emulated/0/Pictures/Family/a.jpg", emptyList()))
    }

    @Test
    fun `messaging folders are the lab's`() {
        val lab = File("../../lab/src/anteater_lab/folders.py").readText()
        val block = lab.substringAfter("_MESSAGING_FOLDERS = {").substringBefore("}")

        assertEquals(Regex("\"([^\"]+)\"").findAll(block).map { it.groupValues[1] }.toSet(), MESSAGING_FOLDERS)
    }

    private val roots = listOf("/storage/emulated/0", "/storage/1234-ABCD")

    private fun rules(path: String) = hiddenRules(path, roots)

    @Test
    fun `the hidden app folder rules are the four of the design`() {
        assertEquals(listOf("whatsapp_databases", "whatsapp_backups", "whatsapp_sticker_backups", "dot_folders"), HIDDEN_RULES)
    }

    @Test
    fun `WhatsApp sticker backups match under Android media and in the legacy folders`() {
        listOf(
            "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Backup Excluded Stickers",
            "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Backup Excluded Stickers",
            "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Backup Excluded Stickers",
            "WhatsApp/Media/WhatsApp Backup Excluded Stickers",
            "WhatsApp Business/Media/WhatsApp Business Backup Excluded Stickers",
        ).forEach { assertEquals(it, listOf("whatsapp_sticker_backups"), rules("/storage/emulated/0/$it/STK-1.webp")) }
        assertEquals(emptyList<String>(), rules("/storage/emulated/0/WhatsApp/Media/WhatsApp Stickers/a.webp"))
        assertEquals(emptyList<String>(), rules("/storage/emulated/0/WhatsApp/WhatsApp Backup Excluded Stickers/a.webp"))
    }

    @Test
    fun `WhatsApp databases and backups match under Android media and in the legacy folders`() {
        val base = "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp"
        assertEquals(listOf("whatsapp_databases"), rules("$base/Databases/msgstore.db.crypt14"))
        assertEquals(listOf("whatsapp_backups"), rules("$base/Backups/Statuses/a.bin"))
        val business = "/storage/emulated/0/Android/media/com.whatsapp.w4b/WhatsApp Business"
        assertEquals(listOf("whatsapp_databases"), rules("$business/Databases/msgstore.db.crypt14"))
        assertEquals(listOf("whatsapp_backups"), rules("$business/Backups/a.bin"))
        assertEquals(listOf("whatsapp_databases"), rules("/storage/emulated/0/WhatsApp/Databases/a.crypt14"))
        assertEquals(listOf("whatsapp_backups"), rules("/storage/emulated/0/WhatsApp Business/Backups/a.bin"))
    }

    @Test
    fun `every volume counts and only what follows its root is matched`() {
        assertEquals(listOf("whatsapp_databases"), rules("/storage/1234-ABCD/WhatsApp/Databases/a.crypt14"))
        assertEquals(listOf("whatsapp_backups"), rules("/storage/1234-ABCD/Android/media/com.whatsapp/WhatsApp/Backups/a"))
        assertEquals(emptyList<String>(), rules("/elsewhere/WhatsApp/Databases/a.crypt14"))
        assertEquals(emptyList<String>(), rules("/elsewhere/.thumbnails/a.jpg"))
    }

    @Test
    fun `the deepest root that holds the path is used`() {
        val nested = listOf("/storage", "/storage/emulated/0")
        assertEquals(listOf("whatsapp_databases"), hiddenRules("/storage/emulated/0/WhatsApp/Databases/a.crypt14", nested))
        assertEquals(emptyList<String>(), hiddenRules("/storage/emulated/0/Pictures/a.jpg", nested))
    }

    @Test
    fun `case is ignored and only whole folder names match`() {
        assertEquals(listOf("whatsapp_databases"), rules("/storage/emulated/0/whatsapp/DATABASES/a.crypt14"))
        assertEquals(listOf("whatsapp_backups"), rules("/storage/emulated/0/ANDROID/MEDIA/COM.WHATSAPP/WHATSAPP/backups/a"))
        assertEquals(emptyList<String>(), rules("/storage/emulated/0/WhatsApp/Backups2/a"))
        assertEquals(emptyList<String>(), rules("/storage/emulated/0/WhatsApp/MyDatabases/a"))
        assertEquals(emptyList<String>(), rules("/storage/emulated/0/WhatsApp2/Databases/a"))
        assertEquals(emptyList<String>(), rules("/storage/emulated/0/Android/media/com.whatsapp/WhatsApp2/Databases/a"))
    }

    @Test
    fun `subfolders are covered but the folder must follow the WhatsApp folder directly`() {
        assertEquals(listOf("whatsapp_databases"), rules("/storage/emulated/0/WhatsApp/Databases/old/2020/a.crypt14"))
        assertEquals(emptyList<String>(), rules("/storage/emulated/0/Download/WhatsApp/Databases/a"))
        assertEquals(emptyList<String>(), rules("/storage/emulated/0/WhatsApp/Media/Databases/a"))
        assertEquals(emptyList<String>(), rules("/storage/emulated/0/Databases/a"))
    }

    @Test
    fun `other Android media folders stay visible`() {
        assertEquals(emptyList<String>(), rules("/storage/emulated/0/Android/media/com.example.app/Databases/a"))
        assertEquals(emptyList<String>(), rules("/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/Docs/a.apk"))
        assertEquals(emptyList<String>(), rules("/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Voice Notes/a.opus"))
    }

    @Test
    fun `a file named like a rule's folder is not hidden`() {
        assertEquals(emptyList<String>(), rules("/storage/emulated/0/WhatsApp/Databases"))
        assertEquals(emptyList<String>(), rules("/storage/emulated/0/WhatsApp/a.bin"))
    }

    @Test
    fun `a folder whose name starts with a dot matches at any depth`() {
        assertEquals(listOf("dot_folders"), rules("/storage/emulated/0/Music/.thumbnails/a.jpg"))
        assertEquals(listOf("dot_folders"), rules("/storage/emulated/0/Pictures/x/.gs/deep/a.jpg"))
        assertEquals(listOf("dot_folders"), rules("/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/.Shared/a.tmp"))
        assertEquals(listOf("dot_folders"), rules("/storage/1234-ABCD/.hidden/a"))
    }

    @Test
    fun `a dot file, a dot inside a name and a dot above the root are not a dot folder`() {
        assertEquals(emptyList<String>(), rules("/storage/emulated/0/Pictures/.nomedia"))
        assertEquals(emptyList<String>(), rules("/storage/emulated/0/Pictures/.hidden.jpg"))
        assertEquals(emptyList<String>(), rules("/storage/emulated/0/Pictures/my.folder/a.jpg"))
        assertEquals(emptyList<String>(), hiddenRules("/mnt/.hidden/sd/Pictures/a.jpg", listOf("/mnt/.hidden/sd")))
    }

    @Test
    fun `a file can match two rules`() {
        assertEquals(listOf("whatsapp_databases", "dot_folders"), rules("/storage/emulated/0/WhatsApp/Databases/.old/a.crypt14"))
    }

    @Test
    fun `a file is hidden unless every rule that matches it is shown`() {
        val path = "/storage/emulated/0/WhatsApp/Databases/.old/a.crypt14"
        assertTrue(isHidden(path, roots, emptySet()))
        assertTrue(isHidden(path, roots, setOf("whatsapp_databases")))
        assertTrue(isHidden(path, roots, setOf("dot_folders")))
        assertFalse(isHidden(path, roots, setOf("whatsapp_databases", "dot_folders")))
        assertFalse(isHidden("/storage/emulated/0/Pictures/a.pdf", roots, emptySet()))
        assertTrue(isHidden("/storage/emulated/0/Music/.thumbnails/a.jpg", roots, setOf("a_rule_from_a_later_version")))
    }

    @Test
    fun `hiddenFolderSummaries counts only files and audio, omits empty rules and counts doubly-matched files under both`() {
        val files = listOf(
            MediaRef("/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Databases/msgstore.db.crypt14", 600, 0, MediaType.FILE),
            MediaRef("/storage/emulated/0/WhatsApp/Databases/.old/older.crypt14", 400, 0, MediaType.FILE),
            MediaRef("/storage/emulated/0/Music/.thumbnails/thumb.bin", 50, 0, MediaType.FILE),
            MediaRef("/storage/emulated/0/Music/.cache/voice.opus", 25, 0, MediaType.AUDIO),
            MediaRef("/storage/emulated/0/Download/report.pdf", 999, 0, MediaType.FILE),
            // Photos and videos in hidden folders never count.
            MediaRef("/storage/emulated/0/Pictures/.thumbnails/pic.jpg", 700, 0, MediaType.IMAGE),
            MediaRef("/storage/emulated/0/WhatsApp/Backups/clip.mp4", 800, 0, MediaType.VIDEO),
        )

        val summaries = hiddenFolderSummaries(files, roots)

        assertEquals(
            listOf(
                HiddenFolderSummary("whatsapp_databases", count = 2, bytes = 1000),
                HiddenFolderSummary("dot_folders", count = 3, bytes = 475),
            ),
            summaries,
        )
    }
}
