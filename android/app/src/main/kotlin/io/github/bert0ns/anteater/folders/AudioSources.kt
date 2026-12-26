// Where an audio file came from, by its folder and name (docs/design.md §6.8). Written as SQL, so the index can filter and count
// in the index without storing a signal. Android only.
package io.github.bert0ns.anteater.folders

/** The sources the audio of Storage can be filtered by. */
enum class AudioSource { VOICE_NOTES, CHAT, OTHER }

/** The folders WhatsApp and WhatsApp Business record voice notes in, lowercase. */
private val VOICE_NOTE_FOLDERS = listOf("whatsapp voice notes", "whatsapp business voice notes")

/** SQL for the name of the file at `path`: what follows the last slash. */
private const val FILE_NAME_SQL = "replace(path, rtrim(path, replace(path, '/', '')), '')"

/** SQL that holds for a name that starts `PTT-YYYYMMDD-`, in any case, as WhatsApp names a voice note. */
internal const val VOICE_NOTE_NAME_SQL = "upper($FILE_NAME_SQL) GLOB 'PTT-[0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9]-*'"

/** SQL for the date in such a name, as `YYYY-MM-DD`, and null for any other name. */
internal const val VOICE_NOTE_DATE_SQL =
    "CASE WHEN $VOICE_NOTE_NAME_SQL THEN substr($FILE_NAME_SQL, 5, 4) || '-' || substr($FILE_NAME_SQL, 9, 2) || '-' || substr($FILE_NAME_SQL, 11, 2) END"

private fun inFolderSql(folders: Collection<String>) = folders.joinToString(" OR ") { "instr(lower(path), '/$it/') > 0" }

/**
 * SQL for the [AudioSource] name of the file at `path`: a voice note by its folder or its name, wherever it was copied to, then
 * any other audio of a messaging app, then the rest.
 */
internal val AUDIO_SOURCE_SQL =
    "CASE WHEN $VOICE_NOTE_NAME_SQL OR ${inFolderSql(VOICE_NOTE_FOLDERS)} THEN '${AudioSource.VOICE_NOTES.name}' " +
        "WHEN ${inFolderSql(MESSAGING_FOLDERS)} THEN '${AudioSource.CHAT.name}' ELSE '${AudioSource.OTHER.name}' END"
