package io.github.bert0ns.anteater.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.tracing.traced
import java.io.File

/**
 * [AsyncImage] of [file], with each load a trace section called [section] (android/README.md). It is the request that
 * AsyncImage builds from a file, plus a listener, so it draws and caches the same. The request is remembered: a new one on
 * every recomposition would not be equal to the last and would load again. A [tile] (a grid's cell) decodes with the grid
 * tiles' decoder ([TileDecoder]) and is stored in the memory cache under [tileMemoryKey]. A [fullSize] view loads with Coil's
 * default decoders in the [FullSizeLoader], and shows the file's tile, if the cache still holds it, until its own image arrives.
 */
@Composable
internal fun TracedAsyncImage(
    file: File,
    section: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    tile: Boolean = false,
    fullSize: Boolean = false,
    meta: MediaRef? = null,
    onError: () -> Unit = {},
) {
    val context = LocalContext.current
    val request = remember(file, section, tile, context, meta) { fileRequest(context, file, section, tile, meta) }
    if (fullSize) {
        AsyncImage(request, contentDescription, FullSizeLoader.get(context), modifier, placeholder = rememberTilePlaceholder(file), onError = { onError() }, alignment = Alignment.Center, contentScale = contentScale)
    } else {
        AsyncImage(request, contentDescription, modifier, alignment = Alignment.Center, contentScale = contentScale)
    }
}

/**
 * The request [TracedAsyncImage] builds for [file]: a [tile]'s is stored in the memory cache under [tileMemoryKey].
 * When [meta] is supplied from the index, avoids blocking FUSE `stat()` calls on the main thread during composition.
 */
internal fun fileRequest(
    context: Context,
    file: File,
    section: String,
    tile: Boolean,
    meta: MediaRef? = null,
): ImageRequest {
    val builder = ImageRequest.Builder(context).data(file)
    if (!tile) return builder.traced(section).build()
    val key = if (meta != null) {
        tileMemoryKey(file.path, meta.size, meta.mtimeNs / 1_000_000L).key
    } else {
        tileMemoryKey(file).key
    }
    return builder.tile(section).memoryCacheKey(key).build()
}
