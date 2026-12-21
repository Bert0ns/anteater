// What the full size view of a file shows besides its icon (docs/design.md §8): the pages of a PDF and the start of a text file.
package io.github.bert0ns.anteater.ui

import android.graphics.Bitmap
import android.graphics.Color.WHITE
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.files.extension
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
private const val TEXT_LIMIT = 64 * 1024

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
    val lines = remember(shown) { shown.text.lines() }
    LazyColumn(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 64.dp, bottom = BAR_ROOM),
    ) {
        // A line to an item, so a screen reader reads a line at a time and the list lays out what is on screen. The semantics
        // keep a line from becoming part of the tap that hides the bar, whose label would be "Close".
        items(lines) { line ->
            Text(line.ifEmpty { " " }, Modifier.semantics(mergeDescendants = true) {}, color = Color.White, style = MaterialTheme.typography.bodyMedium)
        }
        if (shown.cut) {
            item { Text(stringResource(R.string.file_text_cut), Modifier.padding(top = 16.dp).semantics(mergeDescendants = true) {}, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall) }
        }
    }
}

/** The room a page leaves at the bottom for the bar of the viewer. */
private val BAR_ROOM = 200.dp

/**
 * A PDF opened for reading. A [PdfRenderer] draws one page at a time, so [render] and [close] take turns on a lock a cancelled
 * caller leaves at once, which frees a page that scrolled away before it was drawn.
 */
private class OpenPdf(file: File) {
    private val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = try {
        PdfRenderer(descriptor)
    } catch (e: Exception) {
        descriptor.close()
        throw e
    }
    private val lock = Mutex()
    private var closed = false

    /** The width over the height of each page, read once so a page that is not drawn yet already has its room. */
    val aspects: List<Float> = try {
        List(renderer.pageCount) { index -> renderer.openPage(index).use { pageAspect(it.width, it.height) } }
    } catch (e: Exception) {
        renderer.close()
        descriptor.close()
        throw e
    }

    /** Page [index] as a bitmap [width] pixels wide, or null when it cannot be drawn or the PDF is closed. */
    suspend fun render(index: Int, width: Int): Bitmap? = lock.withLock {
        if (closed) return null
        withContext(Dispatchers.IO) {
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
    }

    /** Closes the PDF once the page being drawn is done. Never on the caller's thread: it is the last of the screen's work. */
    fun close() {
        CLOSING.launch {
            lock.withLock {
                closed = true
                // Nothing is left to do about a PDF that will not close, and an exception here would end the app.
                runCatching { renderer.close() }
                runCatching { descriptor.close() }
            }
        }
    }
}

private val CLOSING = CoroutineScope(SupervisorJob() + Dispatchers.IO)

private const val MAX_PAGE_PX = 4096

/** The width over the height of a page, or that of an A4 page for a PDF that gives a page no size. */
internal fun pageAspect(width: Int, height: Int): Float = if (width > 0 && height > 0) width.toFloat() / height else 210f / 297f

/** Page [index] of [count] as a white sheet of the shape [aspect], with its [bitmap] once drawn. Its own node for a screen reader, whatever holds it. */
@Composable
internal fun PdfPage(index: Int, count: Int, aspect: Float, bitmap: Bitmap?) {
    Box(Modifier.fillMaxWidth().aspectRatio(aspect).background(Color.White).semantics(mergeDescendants = true) {}) {
        bitmap?.let {
            Image(it.asImageBitmap(), stringResource(R.string.file_pdf_page, index + 1, count), Modifier.fillMaxSize(), contentScale = ContentScale.FillWidth)
        }
    }
}

@Composable
private fun PdfPages(file: File, fallback: @Composable () -> Unit) {
    // A PDF the renderer refuses, such as one with a password, is a failed result: the icon stays.
    val opened by produceState<Result<OpenPdf>?>(null, file) {
        var pdf: OpenPdf? = null
        try {
            // Set inside the block, so a screen that leaves while the PDF opens still closes it.
            value = withContext(Dispatchers.IO) { runCatching { OpenPdf(file) }.onSuccess { pdf = it } }
            awaitCancellation()
        } finally {
            pdf?.close()
        }
    }
    val pdf = opened?.getOrNull()
    if (pdf == null) {
        if (opened != null) fallback()
        return
    }
    val width = LocalResources.current.displayMetrics.widthPixels
    LazyColumn(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
        contentPadding = PaddingValues(top = 64.dp, bottom = BAR_ROOM),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(pdf.aspects.size) { index ->
            val page by produceState<Bitmap?>(null, index, width) { value = pdf.render(index, width) }
            // The white page keeps its room before it is drawn, so only the pages on screen are asked for.
            PdfPage(index, pdf.aspects.size, pdf.aspects[index], page)
        }
    }
}
