// What a file's folder says about where the image came from. Mirrors lab/src/anteater_lab/folders.py.
package io.github.bert0ns.anteater.folders

import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.PHOTOS_AND_VIDEOS

/** Folder names used by messaging apps, lowercase, in their old and Android 11+ locations. */
internal val MESSAGING_FOLDERS = setOf(
    "whatsapp", "com.whatsapp", "whatsapp business", "com.whatsapp.w4b", "telegram",
    "org.telegram.messenger", "com.instagram.android", "messenger", "com.facebook.orca", "signal",
    "org.thoughtcrime.securesms",
)

private val MESSAGING_FOLDERS_ARRAY = MESSAGING_FOLDERS.toTypedArray()

/** Calls [predicate] with `(start, length)` for every folder segment above the file name in [path]. */
private inline fun anyFolderSegment(path: String, predicate: (start: Int, length: Int) -> Boolean): Boolean {
    val end = path.lastIndexOf('/')
    if (end <= 0) return false
    var pos = 0
    while (pos < end) {
        val slash = path.indexOf('/', pos)
        val segEnd = if (slash < 0 || slash > end) end else slash
        val len = segEnd - pos
        if (len > 0 && predicate(pos, len)) return true
        pos = segEnd + 1
    }
    return false
}

private fun segmentEqualsIgnoreCase(path: String, start: Int, len: Int, target: String): Boolean = len == target.length && path.regionMatches(start, target, 0, len, ignoreCase = true)

private fun isMessagingSegment(path: String, start: Int, len: Int): Boolean {
    for (folder in MESSAGING_FOLDERS_ARRAY) {
        if (segmentEqualsIgnoreCase(path, start, len, folder)) return true
    }
    return false
}

fun isCameraFolder(path: String): Boolean = anyFolderSegment(path) { start, len -> segmentEqualsIgnoreCase(path, start, len, "dcim") }

fun isMessagingFolder(path: String): Boolean = anyFolderSegment(path) { start, len -> isMessagingSegment(path, start, len) }

/**
 * A messaging app's sticker folder, such as WhatsApp's "WhatsApp Stickers" and "WhatsApp Backup
 * Excluded Stickers".
 */
fun isStickerFolder(path: String): Boolean {
    var messaging = false
    var stickers = false
    return anyFolderSegment(path) { start, len ->
        if (!messaging && isMessagingSegment(path, start, len)) messaging = true
        if (!stickers && len >= 8 && path.regionMatches(start + len - 8, "stickers", 0, 8, ignoreCase = true)) stickers = true
        messaging && stickers
    }
}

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

/** Precomputed relative prefixes (ending with `/`) for each WhatsApp rule, in [HIDDEN_RULES] order. */
private val WHATSAPP_RULE_ENTRIES: Array<Pair<String, Array<String>>> = HIDDEN_RULES
    .filter { it != "dot_folders" }
    .map { rule ->
        val prefixes = WHATSAPP_FOLDERS.flatMap { base -> WHATSAPP_RULE_FOLDERS.getValue(rule).map { wanted -> "$base/$wanted/" } }.toTypedArray()
        rule to prefixes
    }.toTypedArray()

/** Walks every matching hidden rule for [path] in [HIDDEN_RULES] order, stopping early when [onMatch] returns true. */
private inline fun anyMatchingHiddenRule(path: String, roots: Collection<String>, onMatch: (String) -> Boolean): Boolean {
    val start = relativeDirStart(path, roots) ?: return false
    val relEnd = path.lastIndexOf('/')
    if (relEnd < start) return false
    val relLen = relEnd - start + 1
    for ((rule, prefixes) in WHATSAPP_RULE_ENTRIES) {
        if (matchesAnyPrefix(path, start, relLen, prefixes) && onMatch(rule)) return true
    }
    return matchesDotFolder(path, start, relLen) && onMatch("dot_folders")
}

/**
 * The ids of the preset rules that match [path], in the order of [HIDDEN_RULES]. [roots] are the volumes' root folders. A rule matches
 * the path relative to the root of its volume, on whole folder names, ignoring case, and covers the subfolders. No rule matches by
 * package name (docs/design.md §4).
 */
fun hiddenRules(path: String, roots: Collection<String>): List<String> {
    var matched: MutableList<String>? = null
    anyMatchingHiddenRule(path, roots) { rule ->
        (matched ?: ArrayList<String>(2).also { matched = it }).add(rule)
        false
    }
    return matched ?: emptyList()
}

/**
 * A preset rule hides [path] and the user has not turned it off. [shown] holds the ids of the rules the user turned off; an id that is
 * no rule is ignored.
 */
fun isHidden(path: String, roots: Collection<String>, shown: Set<String>): Boolean = anyMatchingHiddenRule(path, roots) { it !in shown }

/** Index in [path] immediately after the longest matching root's `/`, or null if no root matches. */
private fun relativeDirStart(path: String, roots: Collection<String>): Int? {
    var bestLen = -1
    for (root in roots) {
        var len = root.length
        while (len > 0 && root[len - 1] == '/') len--
        if (len <= bestLen || path.length <= len || path[len] != '/') continue
        if (path.regionMatches(0, root, 0, len)) bestLen = len
    }
    return if (bestLen >= 0) bestLen + 1 else null
}

private fun matchesDotFolder(path: String, start: Int, relLen: Int): Boolean {
    if (path[start] == '.') return true
    val end = start + relLen - 1
    val i = path.indexOf("/.", start)
    return i in start until end
}

private fun matchesAnyPrefix(path: String, start: Int, relLen: Int, prefixes: Array<String>): Boolean {
    for (prefix in prefixes) {
        if (relLen >= prefix.length && path.regionMatches(start, prefix, 0, prefix.length, ignoreCase = true)) {
            return true
        }
    }
    return false
}

/** Count and total size of indexed files sitting directly in [folder]. */
data class FolderTotal(val folder: String, val count: Int, val bytes: Long)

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

/**
 * Same as [hiddenFolderSummaries] over pre-aggregated folder counts and sizes: [hiddenRules] only inspects folders,
 * so summing by folder avoids loading every file row into memory.
 */
internal fun hiddenFolderSummariesFromTotals(
    folders: Collection<FolderTotal>,
    roots: Collection<String>,
): List<HiddenFolderSummary> {
    val counts = mutableMapOf<String, Int>()
    val bytes = mutableMapOf<String, Long>()
    for ((folder, count, size) in folders) {
        for (rule in hiddenRules("$folder/", roots)) {
            counts[rule] = (counts[rule] ?: 0) + count
            bytes[rule] = (bytes[rule] ?: 0L) + size
        }
    }
    return HIDDEN_RULES.mapNotNull { rule ->
        val count = counts[rule] ?: return@mapNotNull null
        HiddenFolderSummary(rule, count, bytes.getValue(rule))
    }
}
