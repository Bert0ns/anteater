// Where an audio file came from, by its folder and name (docs/design.md §6.8). Written as SQL, so the index can count without
// storing a signal, and in Kotlin for Storage, which reads every file: SQLite takes several times longer over these string
// functions. Android only.
package io.github.bert0ns.anteater.folders

import java.time.LocalDate

/** The sources the audio of Storage can be filtered by. */
enum class AudioSource { VOICE_NOTES, CHAT, OTHER }

/** The folders WhatsApp and WhatsApp Business record voice notes in, lowercase, surrounded by slashes for fast lookup. */
private val VOICE_NOTE_FOLDERS = listOf("whatsapp voice notes", "whatsapp business voice notes")
private val VOICE_NOTE_SEGMENTS = VOICE_NOTE_FOLDERS.map { "/$it/" }
private val MESSAGING_SEGMENTS = MESSAGING_FOLDERS.map { "/$it/" }

/** SQL for the name of the file at `path`: what follows the last slash. */
private const val FILE_NAME_SQL = "replace(path, rtrim(path, replace(path, '/', '')), '')"

/** SQL that holds for a name that starts `PTT-YYYYMMDD-`, in any case, as WhatsApp names a voice note. */
internal const val VOICE_NOTE_NAME_SQL = "upper($FILE_NAME_SQL) GLOB 'PTT-[0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9]-*'"

/**
 * Checks whether the filename at [path] starts with `PTT-YYYYMMDD-` (ignoring case) and returns the parsed
 * [LocalDate] (null if not a voice-note name or if the date is invalid). Avoids regex allocation on 24k+ files.
 */
private fun voiceNoteNameStart(path: String): Int {
    val start = path.lastIndexOf('/') + 1
    if (path.length < start + 13) return -1
    if (!path.regionMatches(start, "ptt-", 0, 4, ignoreCase = true) || path[start + 12] != '-') return -1
    for (i in start + 4 until start + 12) {
        if (path[i] !in '0'..'9') return -1
    }
    return start
}

/** The date in a voice note's name, or null for any other name and for a date that does not exist. */
fun voiceNoteDate(path: String): LocalDate? {
    val start = voiceNoteNameStart(path)
    if (start < 0) return null
    return parseVoiceNoteDate(path, start)
}

private fun parseVoiceNoteDate(path: String, start: Int): LocalDate? {
    val year = digits4(path, start + 4)
    val month = digits2(path, start + 8)
    val day = digits2(path, start + 10)
    return runCatching { LocalDate.of(year, month, day) }.getOrNull()
}

private fun digits4(s: String, i: Int): Int = (s[i] - '0') * 1000 + (s[i + 1] - '0') * 100 + (s[i + 2] - '0') * 10 + (s[i + 3] - '0')

private fun digits2(s: String, i: Int): Int = (s[i] - '0') * 10 + (s[i + 1] - '0')

/** [AUDIO_SOURCE_SQL] for one path. */
fun audioSource(path: String): AudioSource = audioSource(path, voiceNoteNameStart(path) >= 0)

/** Returns both [audioSource] and [voiceNoteDate] in one pass over [path]. */
internal fun audioSourceAndDate(path: String): Pair<AudioSource, LocalDate?> {
    val start = voiceNoteNameStart(path)
    if (start >= 0) return AudioSource.VOICE_NOTES to parseVoiceNoteDate(path, start)
    return audioSource(path, voiceNoteName = false) to null
}

private fun audioSource(path: String, voiceNoteName: Boolean): AudioSource = when {
    voiceNoteName || VOICE_NOTE_SEGMENTS.any { path.contains(it, ignoreCase = true) } -> AudioSource.VOICE_NOTES
    MESSAGING_SEGMENTS.any { path.contains(it, ignoreCase = true) } -> AudioSource.CHAT
    else -> AudioSource.OTHER
}

private fun inFolderSql(folders: Collection<String>) = folders.joinToString(" OR ") { "instr(lower(path), '/$it/') > 0" }

/**
 * SQL for the [AudioSource] name of the file at `path`: a voice note by its folder or its name, wherever it was copied to, then
 * any other audio of a messaging app, then the rest.
 */
internal val AUDIO_SOURCE_SQL =
    "CASE WHEN $VOICE_NOTE_NAME_SQL OR ${inFolderSql(VOICE_NOTE_FOLDERS)} THEN '${AudioSource.VOICE_NOTES.name}' " +
        "WHEN ${inFolderSql(MESSAGING_FOLDERS)} THEN '${AudioSource.CHAT.name}' ELSE '${AudioSource.OTHER.name}' END"
