// The sheet of a file's details in the full size views (docs/design.md §8): what the file system, the index and MediaStore already know.
package io.github.bert0ns.anteater.ui

import android.content.ContentResolver
import android.content.Context
import android.provider.MediaStore
import android.text.format.DateUtils
import android.text.format.Formatter
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.index.ImageIndex
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.toMediaRef
import io.github.bert0ns.anteater.sources.mediaUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.ZoneId

/** What is known of a file without opening it. A field nothing knows is null, and the sheet leaves its line out. */
internal data class FileDetails(
    val size: Long? = null,
    val modifiedMillis: Long? = null,
    val mime: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val durationMs: Long? = null,
    /** When the photo or the video was taken, as epoch milliseconds. */
    val takenMillis: Long? = null,
)

/**
 * The details of the file at [path], which the index knows as [original] (the two differ in the trash). The size, the date and
 * the type come from the file itself, and the rest from the [index], while its row is still of this file: a compressed copy can
 * hold the path of an original in the trash. MediaStore fills what the index lacks, as for a file no scan has read yet. Nothing
 * here opens the file's content.
 */
internal suspend fun readFileDetails(path: String, original: String, index: ImageIndex?, resolver: ContentResolver?): FileDetails = withContext(Dispatchers.IO) {
    val file = try {
        File(path).toMediaRef()
    } catch (_: IOException) {
        null
    }
    val row = index?.media(original)?.takeIf { it.size == file?.size && it.mtimeNs == file.mtimeNs }
    val image = row?.takeIf { it.mediaType == MediaType.IMAGE }?.let { index.metadata(original) }
    val video = row?.takeIf { it.mediaType == MediaType.VIDEO }?.let { index.videoMetadata(original) }
    val store = resolver?.let { mediaStoreDetails(it, path) } ?: FileDetails()
    // A video's instant stays put when the phone changes zone; a local time is read in the zone the phone is in now.
    val taken = video?.capturedInstant ?: (image?.capturedAt ?: video?.capturedAt)?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()
    val sides = (image?.let { it.width to it.height } ?: video?.let { it.width to it.height })?.takeIf { (width, height) -> width > 0 && height > 0 }
    FileDetails(
        size = file?.size,
        modifiedMillis = file?.let { it.mtimeNs / 1_000_000 },
        mime = image?.mime.orNullIfBlank() ?: store.mime.orNullIfBlank() ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(File(original).extension.lowercase()),
        width = sides?.first ?: store.width,
        height = sides?.second ?: store.height,
        durationMs = video?.durationMs ?: store.durationMs,
        takenMillis = taken ?: store.takenMillis,
    )
}

private fun String?.orNullIfBlank() = this?.ifBlank { null }

/** What the MediaStore row of the file at [path] says, with the sides as the file is shown. Null with no row, or a provider that fails. */
private fun mediaStoreDetails(resolver: ContentResolver, path: String): FileDetails? = try {
    val columns = arrayOf(
        MediaStore.MediaColumns.MIME_TYPE,
        MediaStore.MediaColumns.WIDTH,
        MediaStore.MediaColumns.HEIGHT,
        MediaStore.MediaColumns.ORIENTATION,
        MediaStore.MediaColumns.DURATION,
        MediaStore.MediaColumns.DATE_TAKEN,
    )
    mediaUri(resolver, path)?.let { uri ->
        resolver.query(uri, columns, null, null, null)?.use { row ->
            if (!row.moveToFirst()) return@use null
            fun positive(column: String) = row.getColumnIndex(column).takeIf { it >= 0 && !row.isNull(it) }?.let(row::getLong)?.takeIf { it > 0 }
            val turned = positive(MediaStore.MediaColumns.ORIENTATION).let { it == 90L || it == 270L }
            val width = positive(MediaStore.MediaColumns.WIDTH)?.toInt()
            val height = positive(MediaStore.MediaColumns.HEIGHT)?.toInt()
            FileDetails(
                mime = row.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE).takeIf { it >= 0 }?.let(row::getString),
                width = if (turned) height else width,
                height = if (turned) width else height,
                durationMs = positive(MediaStore.MediaColumns.DURATION),
                takenMillis = positive(MediaStore.MediaColumns.DATE_TAKEN),
            )
        }
    }
} catch (e: CancellationException) {
    throw e
} catch (e: RuntimeException) { // a SecurityException too, or a volume that is gone
    Log.w("details", "Could not look up $path", e)
    null
}

/**
 * Reads the [FileDetails] of a file's path and its original one. The app provides the lookup with the index and MediaStore;
 * the default reads the file alone.
 */
internal val LocalFileDetails = staticCompositionLocalOf<suspend (String, String) -> FileDetails> { { path, original -> readFileDetails(path, original, null, null) } }

/** The day and time of [millis] as the full size views write them. */
internal fun formatDate(context: Context, millis: Long): String = DateUtils.formatDateTime(context, millis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)

/** The bottom sheet with the details of the file at [path], under the name and the folder of [original]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FileDetailsSheet(path: String, original: String, onClose: () -> Unit) = key(path) {
    val read = LocalFileDetails.current
    val details by produceState(FileDetails(), path, original) { value = read(path, original) }
    val context = LocalContext.current
    fun date(millis: Long) = formatDate(context, millis)
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.file_details), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Detail(R.string.details_name, File(original).name)
            Detail(R.string.details_folder, File(original).parent)
            Detail(R.string.details_size, details.size?.let { Formatter.formatShortFileSize(context, it) })
            Detail(R.string.details_type, details.mime)
            val width = details.width
            val height = details.height
            Detail(R.string.details_resolution, if (width != null && height != null) "$width × $height" else null)
            Detail(R.string.details_length, details.durationMs?.let(::formatLength))
            Detail(R.string.details_taken, details.takenMillis?.let(::date))
            Detail(R.string.details_modified, details.modifiedMillis?.let(::date))
            TextButton(onClose, Modifier.align(Alignment.End)) { Text(stringResource(R.string.close)) }
        }
    }
}

/** One line of the sheet, which a screen reader reads as one, or nothing without a [value]. */
@Composable
private fun Detail(label: Int, value: String?) {
    if (value == null) return
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}
