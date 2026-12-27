// The images and videos the gallery marks as favourites (docs/design.md §6.2), and putting the mark back (§9). Android only: the lab has no counterpart.
package io.github.bert0ns.anteater.sources

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.IntentSender
import android.database.ContentObserver
import android.media.MediaScannerConnection
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

private val IMAGES: Uri get() = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
private val VIDEOS: Uri get() = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)

/** The tables a favourite can be in: the Images table holds no video, so each is asked in turn. */
private val TABLES: List<Uri> get() = listOf(IMAGES, VIDEOS)

/**
 * The paths of the images and videos MediaStore flags with `IS_FAVORITE`, which Samsung Gallery and Google Photos write.
 * One query for each table, returning the favourites only, so it is cheap to ask again whenever it must be fresh.
 * Blocks: call it off the main thread.
 */
fun queryFavoritePaths(resolver: ContentResolver): Set<String> {
    val paths = HashSet<String>()
    @Suppress("DEPRECATION") // DATA is the only way to the path, and All files access allows reading it
    for (table in TABLES) {
        resolver.query(table, arrayOf(MediaStore.MediaColumns.DATA), "${MediaStore.MediaColumns.IS_FAVORITE} = 1", null, null)?.use { cursor ->
            while (cursor.moveToNext()) cursor.getString(0)?.let(paths::add)
        }
    }
    return paths
}

/** Which of [paths] MediaStore flags as favourites: one query for each 500 paths and table, not one for the whole library. Blocks. */
fun queryFavoritesAmong(resolver: ContentResolver, paths: Collection<String>): Set<String> {
    val flagged = HashSet<String>()
    for (chunk in paths.chunked(500)) { // SQLite allows 999 arguments in one query
        @Suppress("DEPRECATION") // DATA, as above
        val selection = "${MediaStore.MediaColumns.DATA} IN (${chunk.joinToString { "?" }}) AND ${MediaStore.MediaColumns.IS_FAVORITE} = 1"
        for (table in TABLES) {
            resolver.query(table, arrayOf(MediaStore.MediaColumns.DATA), selection, chunk.toTypedArray(), null)?.use { cursor ->
                while (cursor.moveToNext()) cursor.getString(0)?.let(flagged::add)
            }
        }
    }
    return flagged
}

suspend fun favoritePaths(resolver: ContentResolver): Set<String> = withContext(Dispatchers.IO) { queryFavoritePaths(resolver) }

/**
 * Process-local cache of MediaStore favourite paths backed by a ContentObserver on external image and video tables,
 * a short TTL, a generation counter against stale in-flight writes, and [live] for destructive trash checks.
 */
class FavoritePathsCache(
    private val resolver: ContentResolver,
    private val ttlNanos: Long = TimeUnit.SECONDS.toNanos(30),
    private val clockNanos: () -> Long = System::nanoTime,
    private val query: suspend () -> Set<String> = { favoritePaths(resolver) },
) : AutoCloseable {
    private class Entry(val paths: Set<String>, val expiresAtNanos: Long)

    private val lock = Any()
    private var generation = 0L
    private var cached: Entry? = null

    private val observer = object : ContentObserver(null) {
        override fun onChange(selfChange: Boolean) = invalidate()
    }

    private val observed: Boolean = run {
        var registeredAny = false
        try {
            for (table in TABLES) {
                resolver.registerContentObserver(table, true, observer)
                registeredAny = true
            }
            true
        } catch (_: Exception) {
            if (registeredAny) {
                try {
                    resolver.unregisterContentObserver(observer)
                } catch (_: Exception) {
                }
            }
            false
        }
    }

    suspend fun get(): Set<String> {
        if (!observed) return query()
        val gen = synchronized(lock) {
            val current = cached
            if (current != null && clockNanos() < current.expiresAtNanos) return current.paths
            generation
        }
        val fresh = query()
        synchronized(lock) {
            if (generation == gen) {
                cached = Entry(fresh, clockNanos() + ttlNanos)
            }
        }
        return fresh
    }

    /** Always queries MediaStore live and drops any cached snapshot; used before destructive trash confirmation. */
    suspend fun live(): Set<String> {
        invalidate()
        return query()
    }

    fun invalidate() {
        synchronized(lock) {
            generation++
            cached = null
        }
    }

    override fun close() {
        if (observed) {
            try {
                resolver.unregisterContentObserver(observer)
            } catch (_: Exception) {
            }
        }
        invalidate()
    }
}

/**
 * Asks the user, with one system dialog, to mark photos as favourites again after a copy or a restore gave them
 * a MediaStore row without the mark (docs/design.md §9), or to mark or unmark one the user chose in the review
 * (§8). `createFavoriteRequest` needs an Activity to launch it, so the data layer queues an [Ask] and the
 * activity's host launches it when it is in front.
 */
object FavoriteRequests {
    /**
     * [uris] are MediaStore rows to put the mark on, or to take it off when [favorite] is false.
     * [onAnswer] gets how many photos stay as they were: 0 once granted.
     */
    class Ask(val uris: List<Uri>, val onAnswer: (lost: Int) -> Unit, val stillWanted: () -> Boolean = { true }, val favorite: Boolean = true) {
        /** The system dialog that changes the mark of all of [uris] at once. */
        fun intentSender(resolver: ContentResolver): IntentSender = MediaStore.createFavoriteRequest(resolver, uris, favorite).intentSender
    }

    // A receive that is cancelled just as it returns can lose its element: put that one back.
    private val queue: Channel<Ask> = Channel(Channel.UNLIMITED) { undelivered -> queue.trySend(undelivered) }

    private val inFlight = MutableStateFlow<Ask?>(null)

    /**
     * The next request for the activity to launch, once none is on screen. It waits for the screen to be free
     * before it takes one off the queue, so a cancelled wait (a rotation, Home) leaves every request queued.
     */
    suspend fun next(): Ask {
        inFlight.first { it == null }
        return queue.receive()
    }

    /** The activity is gone for good (not rotating) and no answer will come: later requests must not wait for it. */
    fun abandon() {
        inFlight.value = null
    }

    /**
     * Queues a request to mark the photos at [paths] that do not have the mark yet, after MediaStore caught up with
     * the files. Nothing is asked, and [onAnswer] gets 0, when every photo has the mark or has no MediaStore row.
     * The mark only exists on a row, so a photo MediaStore does not index (a `.nomedia` folder) has none to lose.
     */
    suspend fun ask(
        context: Context,
        paths: Collection<String>,
        onAnswer: (lost: Int) -> Unit = {},
        scan: suspend (Context, Collection<String>) -> Unit = ::scanned,
        stillWanted: () -> Boolean = { true },
    ) {
        scan(context, paths)
        val uris = unflaggedUris(context.contentResolver, paths)
        // Not wanted any more, such as the copies of a batch the user undid meanwhile: they are in the trash now.
        if (!stillWanted()) return
        if (uris.isEmpty()) onAnswer(0) else queue.send(Ask(uris, onAnswer, stillWanted))
    }

    /**
     * Asks the user to mark the image or video at [path] as a favourite, or to take the mark off, and says what came of it.
     * A decline and a dialog that could not open answer [FavoriteResult.DECLINED], a file MediaStore does not index
     * (a `.nomedia` folder, #524) answers [FavoriteResult.NOT_IN_GALLERY], and both change nothing.
     * A caller that is cancelled while the dialog waits for the screen withdraws the request.
     */
    suspend fun set(resolver: ContentResolver, path: String, favorite: Boolean): FavoriteResult {
        val uri = withContext(Dispatchers.IO) { mediaUri(resolver, path) } ?: return FavoriteResult.NOT_IN_GALLERY
        return suspendCancellableCoroutine { continuation ->
            val ask = Ask(
                listOf(uri),
                { lost -> if (continuation.isActive) continuation.resume(if (lost == 0) FavoriteResult.GRANTED else FavoriteResult.DECLINED) },
                { continuation.isActive },
                favorite,
            )
            queue.trySend(ask)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * [ask] from the app's own scope, so the caller does not wait for MediaStore's scan: a restore returns at once and
     * the request is queued when the rows are there. The wait for the scan is bounded on its own (10 s), and a failure
     * only costs the request, which is logged.
     */
    fun askAsync(
        context: Context,
        paths: Collection<String>,
        onAnswer: (lost: Int) -> Unit = {},
        scan: suspend (Context, Collection<String>) -> Unit = ::scanned,
        stillWanted: () -> Boolean = { true },
    ) {
        val app = context.applicationContext
        scope.launch {
            try {
                ask(app, paths, onAnswer, scan, stillWanted)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("favorites", "Could not ask for the favourites", e)
                onAnswer(paths.size)
            }
        }
    }

    /** The activity launched [ask]; its answer comes to [answered]. */
    fun launched(ask: Ask) {
        inFlight.value = ask
    }

    /** The user answered the system dialog. A refusal, or a dialog that could not open, leaves every photo of the request without the mark. */
    fun answered(granted: Boolean) {
        val ask = inFlight.getAndUpdate { null } ?: return
        ask.onAnswer(if (granted) 0 else ask.uris.size)
    }
}

/** What came of [FavoriteRequests.set]. */
enum class FavoriteResult { GRANTED, DECLINED, NOT_IN_GALLERY }

/**
 * Whether MediaStore indexes the image or video at [path], which a favourite needs: the mark lives on its row (docs/design.md §6.2).
 * A file in a `.nomedia` or hidden folder, like `WhatsApp Images/Sent` or `.thumbnails`, has no row (#524).
 * A provider that fails, as for an unmounted volume, answers false and does not crash.
 */
suspend fun isInGallery(resolver: ContentResolver, path: String): Boolean = withContext(Dispatchers.IO) {
    try {
        mediaUri(resolver, path) != null
    } catch (e: CancellationException) {
        throw e
    } catch (e: RuntimeException) { // a SecurityException too
        Log.w("favorites", "Could not look up $path", e)
        false
    }
}

/** The MediaStore row of the image or video at [path], or null when MediaStore does not index it. Blocks. */
internal fun mediaUri(resolver: ContentResolver, path: String): Uri? {
    @Suppress("DEPRECATION") // DATA, as for the favourites
    val selection = "${MediaStore.MediaColumns.DATA} = ?"
    for (table in TABLES) {
        val uri = resolver.query(table, arrayOf(MediaStore.MediaColumns._ID), selection, arrayOf(path), null)?.use { cursor ->
            if (cursor.moveToFirst()) ContentUris.withAppendedId(table, cursor.getLong(0)) else null
        }
        if (uri != null) return uri
    }
    return null
}

/** The MediaStore rows of the images and videos at [paths] that are not favourites. A path with no row is left out. */
internal suspend fun unflaggedUris(resolver: ContentResolver, paths: Collection<String>): List<Uri> = withContext(Dispatchers.IO) {
    paths.chunked(500).flatMap { chunk ->
        // SQLite allows 999 arguments in one query
        val uris = mutableListOf<Uri>()

        @Suppress("DEPRECATION") // DATA, as for the favourites
        val selection = "${MediaStore.MediaColumns.DATA} IN (${chunk.joinToString { "?" }})"
        for (table in TABLES) {
            resolver.query(table, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.IS_FAVORITE), selection, chunk.toTypedArray(), null)?.use { cursor ->
                while (cursor.moveToNext()) if (cursor.getInt(1) == 0) uris += ContentUris.withAppendedId(table, cursor.getLong(0))
            }
        }
        uris
    }
}

/** Waits until MediaStore has read the files at [paths], so their rows are there with their current mark. Gives up after 10 s. */
private suspend fun scanned(context: Context, paths: Collection<String>) {
    if (paths.isEmpty()) return
    withTimeoutOrNull(10_000) {
        suspendCancellableCoroutine { continuation ->
            val left = AtomicInteger(paths.size)
            MediaScannerConnection.scanFile(context, paths.toTypedArray(), null) { _, _ ->
                if (left.decrementAndGet() == 0 && continuation.isActive) continuation.resume(Unit)
            }
        }
    }
}
