// What a file's folder says about where the image came from. Mirrors lab/src/anteater_lab/folders.py.
package io.github.bert0ns.anteater.folders

import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.PHOTOS_AND_VIDEOS
import java.io.File

/** Folder names used by messaging apps, lowercase, in their old and Android 11+ locations. */
internal val MESSAGING_FOLDERS = setOf(
    "whatsapp", "com.whatsapp", "whatsapp business", "com.whatsapp.w4b", "telegram",
    "org.telegram.messenger", "com.instagram.android", "messenger", "com.facebook.orca", "signal",
    "org.thoughtcrime.securesms",
)

private fun folders(path: String): List<String> = generateSequence(File(path).parentFile) { it.parentFile }
    .map { it.name.lowercase() }.toList()

fun isCameraFolder(path: String): Boolean = "dcim" in folders(path)

fun isMessagingFolder(path: String): Boolean = folders(path).any { it in MESSAGING_FOLDERS }

/**
 * A messaging app's sticker folder, such as WhatsApp's "WhatsApp Stickers" and "WhatsApp Backup
 * Excluded Stickers".
 */
fun isStickerFolder(path: String): Boolean = isMessagingFolder(path) && folders(path).any { it.endsWith("stickers") }

/** Whether [path] is in a folder the user excluded, or in one of its subfolders (docs/design.md §6.3). [excluded] holds folder paths. */
fun isExcluded(path: String, excluded: Collection<String>): Boolean = excluded.any { path.startsWith("$it/") }

/**
 * The preset rules that hide a file from the file lists and counts, by id (docs/design.md §4). Settings has a switch for each.
 * Mirrors lab/src/anteater_lab/folders.py.
 */
internal val HIDDEN_RULES = listOf("whatsapp_databases", "whatsapp_backups", "whatsapp_sticker_backups", "dot_folders")

/** WhatsApp's and WhatsApp Business's folders, lowercase, relative to a volume's root: the Android 11+ location and the legacy one. */
internal val WHATSAPP_FOLDERS = listOf(
    "android/media/com.whatsapp/whatsapp",
    "android/media/com.whatsapp.w4b/whatsapp business",
    "whatsapp",
    "whatsapp business",
)

/** The folders a WhatsApp rule hides, lowercase, relative to one of the WhatsApp folders. */
internal val WHATSAPP_RULE_FOLDERS = mapOf(
    "whatsapp_databases" to listOf("databases"),
    "whatsapp_backups" to listOf("backups"),
    "whatsapp_sticker_backups" to listOf("media/whatsapp backup excluded stickers", "media/whatsapp business backup excluded stickers"),
)

/**
 * The ids of the preset rules that match [path], in the order of [HIDDEN_RULES]. [roots] are the volumes' root folders. A rule matches
 * the path relative to the root of its volume, on whole folder names, ignoring case, and covers the subfolders. No rule matches by
 * package name (docs/design.md §4).
 */
fun hiddenRules(path: String, roots: Collection<String>): List<String> {
    val root = roots.filter { path.startsWith("${it.trimEnd('/')}/") }.maxByOrNull { it.trimEnd('/').length } ?: return emptyList()
    val folders = path.substring(root.trimEnd('/').length + 1).lowercase().split('/').dropLast(1)
    return HIDDEN_RULES.filter { rule ->
        if (rule == "dot_folders") {
            folders.any { it.startsWith(".") }
        } else {
            WHATSAPP_FOLDERS.any { base ->
                WHATSAPP_RULE_FOLDERS.getValue(rule).any { wanted ->
                    val parts = "$base/$wanted".split('/')
                    folders.take(parts.size) == parts
                }
            }
        }
    }
}

/**
 * A preset rule hides [path] and the user has not turned it off. [shown] holds the ids of the rules the user turned off; an id that is
 * no rule is ignored.
 */
fun isHidden(path: String, roots: Collection<String>, shown: Set<String>): Boolean = hiddenRules(path, roots).any { it !in shown }

/** One preset hidden-folder rule that matches files on the phone, with their count and total size (docs/design.md §4, §8). */
data class HiddenFolderSummary(val id: String, val count: Int, val bytes: Long)

/**
 * Count and size of [files] matching each rule in [HIDDEN_RULES], leaving out rules that match nothing.
 * Photos and videos are ignored, and a file matching two rules counts under both.
 */
fun hiddenFolderSummaries(files: Collection<MediaRef>, roots: Collection<String>): List<HiddenFolderSummary> {
    val counts = mutableMapOf<String, Int>()
    val bytes = mutableMapOf<String, Long>()
    for (file in files) {
        if (file.mediaType in PHOTOS_AND_VIDEOS) continue
        for (rule in hiddenRules(file.path, roots)) {
            counts[rule] = (counts[rule] ?: 0) + 1
            bytes[rule] = (bytes[rule] ?: 0L) + file.size
        }
    }
    return HIDDEN_RULES.mapNotNull { rule ->
        val count = counts[rule] ?: return@mapNotNull null
        HiddenFolderSummary(rule, count, bytes.getValue(rule))
    }
}
