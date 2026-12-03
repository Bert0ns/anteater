// What the compress screen asks of the background batch job (docs/design.md §9), so a test can stand in for it.
package io.github.bert0ns.anteater.ui

import android.content.Context
import io.github.bert0ns.anteater.compress.Batch
import io.github.bert0ns.anteater.compress.BatchKind
import io.github.bert0ns.anteater.compress.BatchResult
import io.github.bert0ns.anteater.compress.BatchSchedule
import io.github.bert0ns.anteater.compress.CompressBatch
import io.github.bert0ns.anteater.compress.CompressionLevel
import io.github.bert0ns.anteater.compress.FrameRateCap
import io.github.bert0ns.anteater.compress.ResolutionCap
import io.github.bert0ns.anteater.model.MediaRef
import kotlinx.coroutines.flow.StateFlow

interface CompressBatches {
    /** Every batch of the queue, in the order they were asked for (#580). */
    val state: StateFlow<List<Batch>>

    /** Adds a batch of the photos at [paths] at [level] to the queue, now or as [schedule] says. False, and nothing added, when another batch holds every path. */
    fun start(paths: List<String>, level: CompressionLevel, schedule: BatchSchedule? = null): Boolean

    /** Adds a batch of the videos at [paths] under the two caps to the queue, now or as [schedule] says. False, and nothing added, when another batch holds every path. */
    fun startVideos(paths: List<String>, resolution: ResolutionCap, frameRate: FrameRateCap, schedule: BatchSchedule? = null): Boolean

    /** Resumes the paused batch [id] as [schedule] says, instead of now. */
    fun schedule(id: Long, schedule: BatchSchedule)

    /** Adds the scheduled batch [id] to the queue at once. */
    fun startNow(id: Long)

    /** Drops the scheduled batch [id]: gone, or the result of the files done with Undo. */
    fun cancelSchedule(id: Long)

    /** Pauses the batch [id] after the photo in progress, or in the middle of the video in progress. What is done stays compressed. */
    fun pause(id: Long)

    /** Goes on with the files the paused batch [id] has left. */
    fun resume(id: Long)

    /** Ends the paused batch [id], and shows the result of the files done. */
    fun end(id: Long)

    /** Closes the result of the batch [id]. */
    fun dismiss(id: Long)

    /** Puts the originals of [result] back from the trash, and returns those that stayed there. */
    suspend fun undo(result: BatchResult): List<MediaRef>

    /** The paths the batches that have not ended still have to do, which the page does not list again. */
    fun held(): Set<String>
}

/** The app's queue of batches. */
class DeviceBatches(context: Context) : CompressBatches {
    private val context = context.applicationContext
    override val state: StateFlow<List<Batch>> get() = CompressBatch.state

    override fun start(paths: List<String>, level: CompressionLevel, schedule: BatchSchedule?) = CompressBatch.start(context, paths, BatchKind.Photos(level), schedule)

    override fun startVideos(paths: List<String>, resolution: ResolutionCap, frameRate: FrameRateCap, schedule: BatchSchedule?) = CompressBatch.start(context, paths, BatchKind.Videos(resolution, frameRate), schedule)

    override fun schedule(id: Long, schedule: BatchSchedule) = CompressBatch.schedule(context, id, schedule)

    override fun startNow(id: Long) = CompressBatch.startNow(context, id)

    override fun cancelSchedule(id: Long) = CompressBatch.cancelSchedule(context, id)

    override fun pause(id: Long) = CompressBatch.pause(context, id)

    override fun resume(id: Long) = CompressBatch.resume(context, id)

    override fun end(id: Long) = CompressBatch.end(context, id)

    override fun dismiss(id: Long) = CompressBatch.dismiss(id)

    override suspend fun undo(result: BatchResult) = CompressBatch.undo(context, result)

    override fun held() = CompressBatch.held(context)
}
