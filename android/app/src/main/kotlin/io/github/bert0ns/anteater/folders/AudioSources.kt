// Where an audio file came from, by its folder and name (docs/design.md §6.8). Written as SQL, so the index can count without
// storing a signal, and in Kotlin for Storage, which reads every file: SQLite takes several times longer over these string
// functions. Android only.
package io.github.bert0ns.anteater.folders

import java.time.LocalDate

/** The sources the audio of Storage can be filtered by. */
enum class AudioSource { VOICE_NOTES, CHAT, OTHER }

/** The folders WhatsApp and WhatsApp Business record voice notes in, lowercase. */
private val VOICE_NOTE_FOLDERS = listOf("whatsapp voice notes", "whatsapp business voice notes")

/** SQL for the name of the file at `path`: what follows the last slash. */
private const val FILE_NAME_SQL = "replace(path, rtrim(path, replace(path, '/', '')), '')"

/** SQL that holds for a name that starts `PTT-YYYYMMDD-`, in any case, as WhatsApp names a voice note. */
internal const val VOICE_NOTE_NAME_SQL = "upper($FILE_NAME_SQL) GLOB 'PTT-[0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9]-*'"

/** A name [VOICE_NOTE_NAME_SQL] matches, with its year, month and day. */
private val VOICE_NOTE_NAME = Regex("ptt-([0-9]{4})([0-9]{2})([0-9]{2})-.*", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

private fun voiceNoteName(path: String): MatchResult? = VOICE_NOTE_NAME.matchEntire(path.substringAfterLast('/'))

/** The date in a voice note's name, or null for any other name and for a date that does not exist. */
fun voiceNoteDate(path: String): LocalDate? = voiceNoteName(path)?.destructured?.let { (year, month, day) ->
    runCatching { LocalDate.of(year.toInt(), month.toInt(), day.toInt()) }.getOrNull()
}

/** [AUDIO_SOURCE_SQL] for one path. */
fun audioSource(path: String): AudioSource {
    val lower = path.lowercase()
    return when {
        voiceNoteName(path) != null || VOICE_NOTE_FOLDERS.any { "/$it/" in lower } -> AudioSource.VOICE_NOTES
        MESSAGING_FOLDERS.any { "/$it/" in lower } -> AudioSource.CHAT
        else -> AudioSource.OTHER
    }
}

private fun inFolderSql(folders: Collection<String>) = folders.joinToString(" OR ") { "instr(lower(path), '/$it/') > 0" }

/**
 * SQL for the [AudioSource] name of the file at `path`: a voice note by its folder or its name, wherever it was copied to, then
 * any other audio of a messaging app, then the rest.
 */
internal val AUDIO_SOURCE_SQL =
    "CASE WHEN $VOICE_NOTE_NAME_SQL OR ${inFolderSql(VOICE_NOTE_FOLDERS)} THEN '${AudioSource.VOICE_NOTES.name}' " +
        "WHEN ${inFolderSql(MESSAGING_FOLDERS)} THEN '${AudioSource.CHAT.name}' ELSE '${AudioSource.OTHER.name}' END"
