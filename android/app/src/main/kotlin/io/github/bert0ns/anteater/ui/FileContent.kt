// What the full size view of a file shows besides its icon (docs/design.md §8): the pages of a PDF and the start of a text file.
package io.github.bert0ns.anteater.ui

import android.graphics.Bitmap
import android.graphics.Color.WHITE
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.files.extension
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.min

internal enum class FileContent { PDF, TEXT, NONE }

private val TEXT_EXTENSIONS = setOf("txt", "md", "csv", "log", "json", "xml")

/** What the viewer can show of the file at [path], by its extension. */
internal fun contentOf(path: String): FileContent = when (extension(File(path).name)) {
    "pdf" -> FileContent.PDF
    in TEXT_EXTENSIONS -> FileContent.TEXT
    else -> FileContent.NONE
}

/** How much of a text file is read: a larger file is not worth holding in memory to be scrolled through. */
private const val TEXT_LIMIT = 256 * 1024

/** The start of a text file, and whether the rest was left out. */
internal data class TextPreview(val text: String, val cut: Boolean)

/** The first [limit] bytes of [file] as UTF-8. A character cut at the limit shows as one replacement mark. Throws when the file cannot be read. */
internal fun readText(file: File, limit: Int = TEXT_LIMIT): TextPreview {
    // One byte past the limit tells whether the file goes on.
    val bytes = RandomAccessFile(file, "r").use { ByteArray(min(it.length(), limit + 1L).toInt()).also(it::readFully) }
    return TextPreview(String(bytes, 0, min(bytes.size, limit), Charsets.UTF_8), cut = bytes.size > limit)
}

/** The content of [file] over the black of the viewer, or [fallback] when it has none or cannot be read. */
@Composable
internal fun FileContentPage(file: FileView, fallback: @Composable () -> Unit) {
    when (contentOf(file.original.path)) {
        FileContent.PDF -> PdfPages(File(file.path), fallback)
        FileContent.TEXT -> TextPage(File(file.path), fallback)
        FileContent.NONE -> fallback()
    }
}

@Composable
private fun TextPage(file: File, fallback: @Composable () -> Unit) {
    val read by produceState<Result<TextPreview>?>(null, file) { value = withContext(Dispatchers.IO) { runCatching { readText(file) } } }
    val shown = read?.getOrNull()
    if (shown == null) {
        if (read != null) fallback()
        return
    }
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 64.dp, bottom = BAR_ROOM),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(shown.text, color = Color.White, style = MaterialTheme.typography.bodyMedium)
        if (shown.cut) Text(stringResource(R.string.file_text_cut), color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
    }
}

/** The room a page leaves at the bottom for the bar of the viewer. */
private val BAR_ROOM = 200.dp

/** A PDF opened for reading. A [PdfRenderer] draws one page at a time, so [render] and [close] take turns. */
private class PdfDocument(file: File) {
    private val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = try {
        PdfRenderer(descriptor)
    } catch (e: Exception) {
        descriptor.close()
        throw e
    }
    private var closed = false
    val pageCount = renderer.pageCount

    /** Page [index] as a bitmap [width] pixels wide, or null when it cannot be drawn. */
    @Synchronized
    fun render(index: Int, width: Int): Bitmap? = if (closed) {
        null
    } else {
        runCatching {
            renderer.openPage(index).use { page ->
                // Capped, so a page of a poster does not ask for a bitmap that cannot exist.
                val scale = min(width.toFloat() / page.width, MAX_PAGE_PX.toFloat() / page.height)
                createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1)).also {
                    it.eraseColor(WHITE)
                    page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }.getOrNull()
    }

    @Synchronized
    fun close() {
        closed = true
        renderer.close()
        descriptor.close()
    }
}

private const val MAX_PAGE_PX = 4096

@Composable
private fun PdfPages(file: File, fallback: @Composable () -> Unit) {
    // A PDF the renderer refuses, such as one with a password, is a failed result: the icon stays.
    val opened by produceState<Result<PdfDocument>?>(null, file) {
        value = withContext(Dispatchers.IO) { runCatching { PdfDocument(file) } }
        awaitDispose { value?.getOrNull()?.close() }
    }
    val document = opened?.getOrNull()
    if (document == null) {
        if (opened != null) fallback()
        return
    }
    val width = LocalResources.current.displayMetrics.widthPixels
    LazyColumn(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
        contentPadding = PaddingValues(top = 64.dp, bottom = BAR_ROOM),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items((0 until document.pageCount).toList()) { index ->
            val page by produceState<Bitmap?>(null, index) { value = withContext(Dispatchers.IO) { document.render(index, width) } }
            page?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth) }
        }
    }
}
