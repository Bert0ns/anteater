// What the compress screen asks of the background batch job (docs/design.md §9), so a test can stand in for it.
package io.github.bert0ns.anteater.ui

import android.content.Context
import io.github.bert0ns.anteater.compress.BatchKind
import io.github.bert0ns.anteater.compress.BatchResult
import io.github.bert0ns.anteater.compress.BatchState
import io.github.bert0ns.anteater.compress.CompressBatch
import io.github.bert0ns.anteater.compress.CompressionLevel
import io.github.bert0ns.anteater.compress.FrameRateCap
import io.github.bert0ns.anteater.compress.ResolutionCap
import io.github.bert0ns.anteater.model.MediaRef
import kotlinx.coroutines.flow.StateFlow

interface CompressBatches {
    val state: StateFlow<BatchState>

    /** Compresses the photos at [paths], one at a time, at [level]. False, and nothing starts, while a batch waits, runs or is paused. */
    fun start(paths: List<String>, level: CompressionLevel): Boolean

    /** Compresses the videos at [paths], one at a time, under the two caps. False, and nothing starts, while a batch waits, runs or is paused. */
    fun startVideos(paths: List<String>, resolution: ResolutionCap, frameRate: FrameRateCap): Boolean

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

    override fun start(paths: List<String>, level: CompressionLevel) = CompressBatch.start(context, paths, BatchKind.Photos(level))

    override fun startVideos(paths: List<String>, resolution: ResolutionCap, frameRate: FrameRateCap) = CompressBatch.start(context, paths, BatchKind.Videos(resolution, frameRate))

    override fun pause() = CompressBatch.pause(context)

    override fun resume() = CompressBatch.resume(context)

    override fun end() = CompressBatch.end(context)

    override suspend fun undo(result: BatchResult) = CompressBatch.undo(context, result)
}
