// What the compress screen asks of the background batch job (docs/design.md §9), so a test can stand in for it.
package io.github.bert0ns.anteater.ui

import android.content.Context
import io.github.bert0ns.anteater.compress.BatchKind
import io.github.bert0ns.anteater.compress.BatchResult
import io.github.bert0ns.anteater.compress.BatchSchedule
import io.github.bert0ns.anteater.compress.BatchState
import io.github.bert0ns.anteater.compress.CompressBatch
import io.github.bert0ns.anteater.compress.CompressionLevel
import io.github.bert0ns.anteater.compress.FrameRateCap
import io.github.bert0ns.anteater.compress.ResolutionCap
import io.github.bert0ns.anteater.model.MediaRef
import kotlinx.coroutines.flow.StateFlow

interface CompressBatches {
    val state: StateFlow<BatchState>

    /** Compresses the photos at [paths], one at a time, at [level], now or as [schedule] says. False, and nothing starts, while a batch waits, runs, is paused or is scheduled. */
    fun start(paths: List<String>, level: CompressionLevel, schedule: BatchSchedule? = null): Boolean

    /** Compresses the videos at [paths], one at a time, under the two caps, now or as [schedule] says. False, and nothing starts, while a batch waits, runs, is paused or is scheduled. */
    fun startVideos(paths: List<String>, resolution: ResolutionCap, frameRate: FrameRateCap, schedule: BatchSchedule? = null): Boolean

    /** Resumes the paused batch as [schedule] says, instead of now. */
    fun schedule(schedule: BatchSchedule)

    /** Runs the scheduled batch at once. */
    fun startNow()

    /** Drops the scheduled batch: back to idle, or the result of the files done with Undo. */
    fun cancelSchedule()

    /** Pauses after the photo in progress, or in the middle of the video in progress. What is done stays compressed. */
    fun pause()

    /** Goes on with the files the paused batch has left. */
    fun resume()

    /** Ends the paused batch, and shows the result of the files done. */
    fun end()

    /** Puts the originals of [result] back from the trash, and returns those that stayed there. */
    suspend fun undo(result: BatchResult): List<MediaRef>
}

/** The app's one batch job. */
class DeviceBatches(context: Context) : CompressBatches {
    private val context = context.applicationContext
    override val state: StateFlow<BatchState> get() = CompressBatch.state

    override fun start(paths: List<String>, level: CompressionLevel, schedule: BatchSchedule?) = CompressBatch.start(context, paths, BatchKind.Photos(level), schedule)

    override fun startVideos(paths: List<String>, resolution: ResolutionCap, frameRate: FrameRateCap, schedule: BatchSchedule?) = CompressBatch.start(context, paths, BatchKind.Videos(resolution, frameRate), schedule)

    override fun schedule(schedule: BatchSchedule) = CompressBatch.schedule(context, schedule)

    override fun startNow() = CompressBatch.startNow(context)

    override fun cancelSchedule() = CompressBatch.cancelSchedule(context)

    override fun pause() = CompressBatch.pause(context)

    override fun resume() = CompressBatch.resume(context)

    override fun end() = CompressBatch.end(context)

    override suspend fun undo(result: BatchResult) = CompressBatch.undo(context, result)
}
