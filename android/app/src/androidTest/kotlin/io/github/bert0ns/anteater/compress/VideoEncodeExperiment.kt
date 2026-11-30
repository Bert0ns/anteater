// The phone experiment of #542 for video compression (#381): encodes the maintainer's videos and surveys the camera's.
package io.github.bert0ns.anteater.compress

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.EncoderUtil
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.collect.ImmutableList
import io.github.bert0ns.anteater.model.toMediaRef
import io.github.bert0ns.anteater.trash.AppTrash
import io.github.bert0ns.anteater.trash.Swap
import io.github.bert0ns.anteater.trash.copyFileFor
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

private const val TAG = "anteater-encode"

/** Seconds from 1904-01-01, where MP4 times start, to 1970-01-01. */
private const val MP4_EPOCH_OFFSET = 2_082_844_800L

/**
 * Run by hand on the maintainer's phone, never by CI (it skips without arguments) and never in a release build. Every
 * result is a JSON line in `results.jsonl` or `survey.jsonl` of [out], and the copies stay there to watch.
 *
 *     ./gradlew -PapplicationIdSuffix=.encodecheck assembleDebug assembleDebugAndroidTest
 *     adb install -t app/build/outputs/apk/debug/app-debug.apk
 *     adb install -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
 *     adb shell am instrument -w -e class io.github.bert0ns.anteater.compress.VideoEncodeExperiment#survey \
 *         -e survey /sdcard/DCIM/Camera io.github.bert0ns.anteater.encodecheck.test/androidx.test.runner.AndroidJUnitRunner
 *     adb shell am instrument -w -e class io.github.bert0ns.anteater.compress.VideoEncodeExperiment#encode \
 *         -e samples /sdcard/DCIM/Camera/a.mp4,/sdcard/DCIM/Camera/b.mp4 -e configs 0:0:20,1080:30:8 \
 *         io.github.bert0ns.anteater.encodecheck.test/androidx.test.runner.AndroidJUnitRunner
 *     adb shell am instrument -w -e class io.github.bert0ns.anteater.compress.VideoEncodeExperiment#swap \
 *         -e swap /sdcard/DCIM/Camera/a.mp4 -e configs 1080:30:8 io.github.bert0ns.anteater.encodecheck.test/androidx.test.runner.AndroidJUnitRunner
 *
 * A config is `short side:frame rate:Mbps`, where 0 keeps the source's side or frame rate, and a Mbps of 0 the encoder's
 * default. A video with a SEF slow motion segment is flattened. `swap` duplicates the video next to itself with its
 * mtime and lets MediaStore index the duplicate, then encodes it and swaps the copy in through the app trash, so the
 * maintainer's own file is never touched. The duplicate's original then waits in the app trash, which Anteater shows.
 */
@OptIn(UnstableApi::class)
class VideoEncodeExperiment {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val args = InstrumentationRegistry.getArguments()
    private val out = File(args.getString("out") ?: "${Environment.getExternalStorageDirectory()}/Movies/anteater-encode")

    @Before
    fun grantAllFilesAccess() {
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("appops set --uid ${context.packageName} MANAGE_EXTERNAL_STORAGE allow")
            .close()
        Thread.sleep(500)
        out.mkdirs()
    }

    @Test
    fun survey() {
        val root = args.getString("survey")
        assumeTrue(root != null)
        val files = File(root!!).walk().filter { it.isFile && it.extension.lowercase() in setOf("mp4", "mov", "3gp", "m4v") }.toList()
        val lines = files.map { file -> runCatching { describe(file) }.getOrElse { JSONObject().put("file", file.name).put("error", it.toString()) } }
        File(out, "survey.jsonl").writeText(lines.joinToString("\n", postfix = "\n"))
        Log.i(TAG, "surveyed ${files.size} videos into ${File(out, "survey.jsonl")}")
    }

    @Test
    fun encode() {
        val samples = args.getString("samples")
        assumeTrue(samples != null)
        val configs = parseConfigs(args.getString("configs") ?: "0:0:0")
        val results = File(out, "results.jsonl")
        for (path in samples!!.split(',')) {
            val source = File(path)
            val original = runCatching { describe(source) }.getOrElse {
                results.appendText(JSONObject().put("file", source.name).put("error", it.toString()).toString() + "\n")
                continue
            }
            for (config in configs) {
                val line = runCatching { measure(source, original, config) }
                    .getOrElse { JSONObject().put("file", source.name).put("config", config.toString()).put("error", it.toString()) }
                results.appendText(line.toString() + "\n")
                // The line holds paths and the location, so logcat only gets whether it worked.
                Log.i(TAG, "${source.name} $config: ${if (line.has("error")) "failed" else "done"}")
            }
        }
    }

    @Test
    fun swap() {
        val path = args.getString("swap")
        assumeTrue(path != null)
        val source = File(path!!)
        val duplicate = File(source.parentFile, "anteater-swap-test-${source.name}")
        source.copyTo(duplicate, overwrite = false)
        Files.setLastModifiedTime(duplicate.toPath(), FileTime.fromMillis(source.lastModified()))
        scan(duplicate)
        val before = mediaStoreRow(duplicate)

        val config = parseConfigs(args.getString("configs") ?: "1080:30:8").first()
        val trash = AppTrash.forDevice(context)
        val copy = copyFileFor(duplicate)
        val original = describe(duplicate)
        val encoded = try {
            runBlocking { encodeTo(duplicate, copy, config, original) }
        } catch (e: Exception) {
            trash.discardCopy(copy) // the duplicate stays, for the next run to refuse until it is removed
            throw e
        }
        Files.setLastModifiedTime(copy.toPath(), FileTime.fromMillis(duplicate.lastModified()))
        val swap = runBlocking { trash.replaceWithCopy(duplicate.toMediaRef(), copy) }
        Thread.sleep(3_000) // AppTrash asks MediaStore to rescan the path, which it does in the background
        scan(duplicate)
        val line = JSONObject()
            .put("file", duplicate.path)
            .put("config", config.toString())
            .put("swap", swap.toString())
            .put("swapped", swap is Swap.Swapped)
            .put("mtimeKept", duplicate.lastModified() == source.lastModified())
            .put("before", before)
            .put("after", mediaStoreRow(duplicate))
            .put("exportBitrate", encoded.averageVideoBitrate)
            .put("copy", describe(duplicate))
        File(out, "swap.jsonl").appendText(line.toString() + "\n")
        Log.i(TAG, "${duplicate.name}: $swap")
    }

    private fun measure(source: File, original: JSONObject, config: Config): JSONObject {
        val copy = File(out, "${source.nameWithoutExtension}-${config.label}.mp4")
        // Nothing is deleted outside the app trash (AGENTS.md): an earlier copy has to be moved away by hand.
        check(!copy.exists()) { "${copy.name} already exists" }
        val thermal = ThermalSampler(context).apply { start() }
        val started = System.nanoTime()
        val result = try {
            runBlocking { encodeTo(source, copy, config, original) }
        } finally {
            thermal.stop()
        }
        val encodeMs = (System.nanoTime() - started) / 1_000_000
        val read = describe(copy)
        val video = read.getJSONObject("video")
        val sourceVideo = original.getJSONObject("video")
        val sourceFps = sourceVideo.optDouble("frameRate")
        val capFps = if (dropsFrames(config, sourceFps)) config.fps.toDouble() else sourceFps
        val durationS = original.optLong("durationMs") / 1000.0
        val expectedMs = original.optLong("expectedFlatDurationMs", original.optLong("durationMs"))
        val expectedFrames = when {
            original.has("slowMotion") -> (expectedMs * minOf(capFps, sourceFps) / 1000).toInt()
            capFps == sourceFps -> sourceVideo.optInt("frames")
            else -> (durationS * capFps).toInt()
        }
        val actualBitrate = video.optLong("bytes") * 8_000 / maxOf(1, video.optLong("durationUs") / 1000)
        val full = decode(copy, toEnd = true)
        val ends = decode(copy, toEnd = false)
        return JSONObject()
            .put("file", source.name)
            .put("config", config.toString())
            .put("copy", copy.path)
            .put("sourceBytes", source.length())
            .put("copyBytes", copy.length())
            .put("ratio", copy.length().toDouble() / source.length())
            .put("encodeMs", encodeMs)
            .put("realtime", durationS * 1000 / encodeMs)
            .put("thermal", thermal.summary())
            .put("export", exportJson(result))
            .put("targetBitrate", config.bitrate)
            .put("videoBitrate", actualBitrate)
            .put("overshoot", if (config.bitrate > 0) actualBitrate.toDouble() / config.bitrate else JSONObject.NULL)
            .put("expectedDurationMs", expectedMs)
            .put("expectedFrames", expectedFrames)
            .put("fullDecode", full)
            .put("firstAndLastDecode", ends)
            .put("original", original)
            .put("result", read)
    }

    /** Encodes [source] to [output] as hardware HEVC with HDR kept and no fallback, on a looper thread as `VideoPreviews.kt` does. */
    private suspend fun encodeTo(source: File, output: File, config: Config, original: JSONObject): ExportResult {
        val handler = Handler(encodeThread)
        var transformer: Transformer? = null
        try {
            return suspendCancellableCoroutine { continuation ->
                handler.post {
                    if (!continuation.isActive) return@post
                    try {
                        val settings = VideoEncoderSettings.Builder().apply { if (config.bitrate > 0) setBitrate(config.bitrate) }.build()
                        val encoders = DefaultEncoderFactory.Builder(context)
                            .setVideoEncoderSelector { mime -> EncoderUtil.getSupportedEncoders(mime).filter { EncoderUtil.isHardwareAccelerated(it, mime) }.let { ImmutableList.copyOf(it) } }
                            .setRequestedVideoEncoderSettings(settings)
                            .setEnableFallback(false)
                            .build()
                        transformer = Transformer.Builder(context)
                            .setLooper(encodeThread)
                            .setVideoMimeType(MimeTypes.VIDEO_H265)
                            .setEncoderFactory(encoders)
                            .addListener(object : Transformer.Listener {
                                override fun onCompleted(composition: Composition, exportResult: ExportResult) = continuation.resume(exportResult)

                                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) = continuation.resumeWithException(exportException)
                            })
                            .build()
                            .apply { start(composition(source, config, original), output.path) }
                    } catch (e: Exception) {
                        continuation.resumeWithException(e)
                    }
                }
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                suspendCoroutine { done ->
                    handler.post {
                        runCatching { transformer?.cancel() }
                        done.resume(Unit)
                    }
                }
            }
            throw e
        }
    }

    private fun composition(source: File, config: Config, original: JSONObject): Composition {
        val video = original.getJSONObject("video")
        val effects = buildList {
            if (dropsFrames(config, video.optDouble("frameRate"))) add(FrameDropEffect.createDefaultFrameDropEffect(config.fps.toFloat()))
            val shortSide = minOf(video.optInt("width"), video.optInt("height"))
            if (config.shortSide > 0 && config.shortSide < shortSide) add(Presentation.createForShortSide(config.shortSide))
        }
        val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(source)))
            .setFlattenForSlowMotion(original.has("slowMotion"))
            .setEffects(Effects(emptyList(), effects))
            .build()
        return Composition.Builder(EditedMediaItemSequence.Builder(item).build()).setHdrMode(Composition.HDR_MODE_KEEP_HDR).build()
    }

    /** Whether [config]'s frame rate cap drops frames of a source at [sourceFps]: a variable rate a little over the cap is not cut. */
    private fun dropsFrames(config: Config, sourceFps: Double) = config.fps > 0 && config.fps < sourceFps - 0.5

    private fun exportJson(result: ExportResult) = JSONObject()
        .put("durationMs", result.durationMs)
        .put("fileSizeBytes", result.fileSizeBytes)
        .put("averageVideoBitrate", result.averageVideoBitrate)
        .put("averageAudioBitrate", result.averageAudioBitrate)
        .put("videoFrameCount", result.videoFrameCount)
        .put("width", result.width)
        .put("height", result.height)
        .put("colorInfo", result.colorInfo?.toString())
        .put("videoEncoder", result.videoEncoderName)
        .put("audioEncoder", result.audioEncoderName)
        .put("videoConversion", result.videoConversionProcess)
        .put("audioConversion", result.audioConversionProcess)

    /** Everything the spec checks about a video file, from its boxes, MediaExtractor and MediaMetadataRetriever. */
    private fun describe(file: File): JSONObject {
        val json = JSONObject().put("file", file.name).put("bytes", file.length())
        val sef = RandomAccessFile(file, "r").use { readSef(it) }
        RandomAccessFile(file, "r").use { raf ->
            val end = sef?.start ?: raf.length()
            val top = boxes(raf, 0, end)
            json.put("ftyp", top.firstOrNull { it.type == "ftyp" }?.let { brands(raf, it) })
            json.put("boxes", JSONArray(top.map { it.type }))
            top.firstOrNull { it.type == "moov" }?.let { moov ->
                val children = boxes(raf, moov.body, moov.end)
                json.put("moov", JSONArray(children.map { it.type }))
                children.firstOrNull { it.type == "mvhd" }?.let { json.put("mvhdCreation", mvhdCreation(raf, it)) }
                children.firstOrNull { it.type == "udta" }?.let { udta -> json.put("udta", JSONArray(boxes(raf, udta.body, udta.end).map { it.type })) }
                children.firstOrNull { it.type == "meta" }?.let { json.put("moovMeta", it.size) }
                json.put("handlers", JSONArray(children.filter { it.type == "trak" }.map { handler(raf, it) }))
            }
        }
        if (sef != null) {
            json.put("sef", JSONArray(sef.entries.map { JSONObject().put("name", it.name).put("type", "%04x".format(it.type)).put("bytes", it.length).put("text", it.text) }))
            sef.entries.firstOrNull { it.name == "SlowMotion_Data" }?.text?.let { json.put("slowMotion", it) }
        }
        MediaMetadataRetriever().use { mmr ->
            mmr.setDataSource(file.path)
            json.put("durationMs", mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull())
            json.put("rotation", mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION))
            json.put("location", mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION))
            json.put("date", mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE))
            json.put("mmrFrames", mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT))
            json.put("captureFps", mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE))
            json.put("mmrBitrate", mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE))
        }
        val extractor = MediaExtractor().apply { setDataSource(file.path) }
        try {
            val tracks = JSONArray()
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                val track = JSONObject().put("mime", mime)
                if (format.containsKey(MediaFormat.KEY_DURATION)) track.put("durationUs", format.getLong(MediaFormat.KEY_DURATION))
                if (mime.startsWith("video/")) {
                    track.put("width", format.getInteger(MediaFormat.KEY_WIDTH)).put("height", format.getInteger(MediaFormat.KEY_HEIGHT))
                    if (format.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) track.put("transfer", transferName(format.getInteger(MediaFormat.KEY_COLOR_TRANSFER)))
                    if (format.containsKey(MediaFormat.KEY_COLOR_STANDARD)) track.put("standard", format.getInteger(MediaFormat.KEY_COLOR_STANDARD))
                    if (format.containsKey(MediaFormat.KEY_PROFILE)) track.put("profile", format.getInteger(MediaFormat.KEY_PROFILE))
                    if (format.containsKey(MediaFormat.KEY_HDR10_PLUS_INFO)) track.put("hdr10plus", true)
                }
                walk(extractor, i, track)
                if (mime.startsWith("video/") && !json.has("video")) {
                    val frames = track.getInt("frames")
                    val span = track.getLong("lastUs") - track.getLong("firstUs")
                    track.put("frameRate", if (span > 0) (frames - 1) * 1e6 / span else 0.0)
                    json.put("video", track)
                }
                if (mime.startsWith("audio/") && !json.has("audio")) json.put("audio", track)
                tracks.put(track)
            }
            json.put("tracks", tracks)
        } finally {
            extractor.release()
        }
        json.optString("slowMotion").takeIf { it.isNotEmpty() }?.let { text ->
            // Samsung stores the whole clip slowed down, so flattening speeds the parts outside the segments back up.
            val segments = slowSegments(text)
            val divisor = segments.maxOfOrNull { it.third } ?: 1L
            val slowMs = segments.sumOf { (start, end, _) -> end - start }
            json.put("expectedFlatDurationMs", slowMs + (json.optLong("durationMs") - slowMs) / divisor)
        }
        return json
    }

    /** Counts a track's samples, their bytes, and its first and last timestamps, without reading the data. */
    private fun walk(extractor: MediaExtractor, track: Int, into: JSONObject) {
        extractor.selectTrack(track)
        extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        var frames = 0
        var bytes = 0L
        var first = Long.MAX_VALUE
        var last = Long.MIN_VALUE
        while (true) {
            val time = extractor.sampleTime
            if (extractor.sampleTrackIndex < 0) break // a B-frame stream may start before 0
            frames++
            bytes += extractor.sampleSize
            first = minOf(first, time)
            last = maxOf(last, time)
            extractor.advance()
        }
        extractor.unselectTrack(track)
        into.put("frames", frames).put("bytes", bytes).put("firstUs", first).put("lastUs", last)
    }

    /**
     * Decodes [file]'s video into a surface nobody draws, so no frame is copied: all of it, or only its first frame and the
     * frames from the sync frame before its last one. The time it took and the frames that came out.
     */
    private fun decode(file: File, toEnd: Boolean): JSONObject {
        val extractor = MediaExtractor().apply { setDataSource(file.path) }
        val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
        val format = extractor.getTrackFormat(track)
        extractor.selectTrack(track)
        var lastUs = Long.MIN_VALUE
        while (extractor.sampleTrackIndex >= 0) {
            lastUs = maxOf(lastUs, extractor.sampleTime)
            extractor.advance()
        }
        extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val texture = SurfaceTexture(false)
        val surface = Surface(texture)
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        val started = System.nanoTime()
        var frames = 0
        var lastOut = -1L
        try {
            codec.configure(format, surface, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var seekedToEnd = toEnd
            while (true) {
                if (!inputDone) {
                    val index = codec.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val out = codec.dequeueOutputBuffer(info, 10_000)
                if (out >= 0) {
                    val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (info.size > 0) {
                        frames++
                        lastOut = info.presentationTimeUs
                    }
                    codec.releaseOutputBuffer(out, false)
                    if (end) break
                    if (!seekedToEnd && frames >= 1) {
                        // The first frame is out: jump to the sync frame before the last one.
                        seekedToEnd = true
                        codec.flush()
                        extractor.seekTo(lastUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                        inputDone = false
                    }
                }
            }
        } finally {
            codec.release()
            surface.release()
            texture.release()
            extractor.release()
        }
        return JSONObject()
            .put("ms", (System.nanoTime() - started) / 1_000_000)
            .put("frames", frames)
            .put("lastUs", lastOut)
            .put("reachedLast", lastOut == lastUs)
    }

    private fun scan(file: File) {
        val done = java.util.concurrent.CountDownLatch(1)
        MediaScannerConnection.scanFile(context, arrayOf(file.path), null) { _, _ -> done.countDown() }
        done.await(30, TimeUnit.SECONDS)
    }

    @Suppress("DEPRECATION") // DATA is how a path is matched with All files access. MediaStore holds /storage/emulated/0, not the /sdcard link.
    private fun mediaStoreRow(file: File): JSONObject {
        val columns = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DATE_TAKEN, MediaStore.Video.Media.DATE_MODIFIED, MediaStore.Video.Media.DATE_ADDED, MediaStore.Video.Media.DURATION, MediaStore.Video.Media.ORIENTATION, MediaStore.Video.Media.SIZE, MediaStore.Video.Media.MIME_TYPE)
        context.contentResolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, columns, "${MediaStore.Video.Media.DATA} = ?", arrayOf(file.canonicalPath), null)?.use { cursor ->
            if (!cursor.moveToFirst()) return JSONObject().put("found", false)
            return JSONObject().apply { columns.forEachIndexed { i, name -> put(name, cursor.getString(i)) } }
        }
        return JSONObject().put("found", false)
    }

    private data class Config(val shortSide: Int, val fps: Int, val mbps: Double) {
        val bitrate get() = (mbps * 1_000_000).toInt()
        val label get() = "${if (shortSide == 0) "orig" else "${shortSide}p"}${if (fps == 0) "" else fps}-${if (mbps == 0.0) "default" else "${mbps}M"}"

        override fun toString() = "$shortSide:$fps:$mbps"
    }

    private fun parseConfigs(text: String) = text.split(',').map { item ->
        val (side, fps, mbps) = item.split(':')
        Config(side.toInt(), fps.toInt(), mbps.toDouble())
    }

    /** Samples the thermal status and headroom once a second, so an encode's worst reading is known. */
    private class ThermalSampler(context: Context) {
        private val power = context.getSystemService(PowerManager::class.java)
        private val statuses = mutableListOf<Int>()
        private val headrooms = mutableListOf<Float>()

        @Volatile private var running = true
        private val thread = Thread {
            while (running) {
                synchronized(this) {
                    statuses += power.currentThermalStatus
                    power.getThermalHeadroom(10).takeIf { !it.isNaN() }?.let { headrooms += it }
                }
                Thread.sleep(1_000)
            }
        }

        fun start() = thread.start()

        fun stop() {
            running = false
            thread.join()
        }

        fun summary(): JSONObject = synchronized(this) {
            JSONObject()
                .put("maxStatus", statuses.maxOrNull())
                .put("lastStatus", statuses.lastOrNull())
                .put("maxHeadroom", headrooms.maxOrNull()?.toDouble())
                .put("samples", statuses.size)
        }
    }

    private companion object {
        val encodeThread by lazy { HandlerThread("VideoEncodeExperiment").apply { start() }.looper }
    }
}

private class Mp4Box(val type: String, val offset: Long, val size: Long, val header: Int) {
    val body get() = offset + header
    val end get() = offset + size
}

/** The boxes between [start] and [end], in order; bytes that are not a box end the list as `?<offset>+<bytes>`. */
private fun boxes(raf: RandomAccessFile, start: Long, end: Long): List<Mp4Box> {
    val list = mutableListOf<Mp4Box>()
    var at = start
    val head = ByteArray(16)
    while (at + 8 <= end) {
        raf.seek(at)
        raf.readFully(head, 0, 8)
        var size = ByteBuffer.wrap(head, 0, 4).int.toUInt().toLong()
        val type = String(head, 4, 4, Charsets.ISO_8859_1)
        var header = 8
        if (size == 1L && at + 16 <= end) {
            raf.readFully(head, 8, 8)
            size = ByteBuffer.wrap(head, 8, 8).long
            header = 16
        } else if (size == 0L) {
            size = end - at
        }
        if (size < header || at + size > end || !type.all { it.code in 0x20..0x7e || it == '©' }) {
            list += Mp4Box("?$at+${end - at}", at, end - at, 0)
            return list
        }
        list += Mp4Box(type, at, size, header)
        at += size
    }
    if (at < end) list += Mp4Box("?$at+${end - at}", at, end - at, 0)
    return list
}

private fun brands(raf: RandomAccessFile, ftyp: Mp4Box): String {
    val bytes = ByteArray(minOf(64, ftyp.size - ftyp.header).toInt())
    raf.seek(ftyp.body)
    raf.readFully(bytes)
    return (bytes.indices step 4).filter { it != 4 && it + 4 <= bytes.size }.joinToString(",") { String(bytes, it, 4, Charsets.ISO_8859_1) }
}

/** The `mvhd` creation time, as UTC seconds since 1970. */
private fun mvhdCreation(raf: RandomAccessFile, mvhd: Mp4Box): Long {
    raf.seek(mvhd.body)
    val version = raf.read()
    raf.skipBytes(3)
    val seconds = if (version == 1) raf.readLong() else raf.readInt().toUInt().toLong()
    return seconds - MP4_EPOCH_OFFSET
}

/** A track's handler and its sample entry, as `vide:hvc1`. */
private fun handler(raf: RandomAccessFile, trak: Mp4Box): String {
    val mdia = boxes(raf, trak.body, trak.end).firstOrNull { it.type == "mdia" } ?: return "?"
    val children = boxes(raf, mdia.body, mdia.end)
    val hdlr = children.firstOrNull { it.type == "hdlr" }?.let {
        raf.seek(it.body + 8)
        ByteArray(4).also(raf::readFully).toString(Charsets.ISO_8859_1)
    } ?: "?"
    val stsd = children.firstOrNull { it.type == "minf" }
        ?.let { minf -> boxes(raf, minf.body, minf.end).firstOrNull { it.type == "stbl" } }
        ?.let { stbl -> boxes(raf, stbl.body, stbl.end).firstOrNull { it.type == "stsd" } }
    val entry = stsd?.let {
        raf.seek(it.body + 12)
        ByteArray(4).also(raf::readFully).toString(Charsets.ISO_8859_1)
    } ?: "?"
    return "$hdlr:$entry"
}

// Not SefEntry: a class of that name here would shadow the app's own in the test APK.
private class ExperimentSefEntry(val name: String, val type: Int, val length: Long, val text: String?)

private class SefTrailer(val start: Long, val entries: List<ExperimentSefEntry>)

/** The Samsung SEF trailer, as `Jpeg.kt` reads it, with each entry's type and, when it is short text, its payload. */
private fun readSef(raf: RandomAccessFile): SefTrailer? {
    val size = raf.length()
    if (size < 8) return null
    val tail = ByteArray(8).also {
        raf.seek(size - 8)
        raf.readFully(it)
    }
    if (String(tail, 4, 4, Charsets.ISO_8859_1) != "SEFT") return null
    val directory = size - 8 - le32(tail, 0)
    if (directory < 0) return null
    val header = ByteArray(12).also {
        raf.seek(directory)
        raf.readFully(it)
    }
    if (String(header, 0, 4, Charsets.ISO_8859_1) != "SEFH") return null
    val count = le32(header, 8)
    if (count > 1024 || directory + 12 + count * 12 > size - 8) return null
    val table = ByteArray((count * 12).toInt()).also { raf.readFully(it) }
    var start = directory
    val entries = (0 until count.toInt()).map { i ->
        val type = (le32(table, i * 12) ushr 16).toInt()
        val data = directory - le32(table, i * 12 + 4)
        val length = le32(table, i * 12 + 8)
        if (data < 0 || data + 8 > directory) return null
        start = minOf(start, data)
        val head = ByteArray(8).also {
            raf.seek(data)
            raf.readFully(it)
        }
        val nameLength = le32(head, 4).toInt().coerceIn(0, 256)
        val name = ByteArray(nameLength).also { raf.readFully(it) }.toString(Charsets.ISO_8859_1)
        val payload = length - 8 - nameLength
        val text = if (payload in 1..512) {
            ByteArray(payload.toInt()).also { raf.readFully(it) }.toString(Charsets.ISO_8859_1).takeIf { s -> s.all { it.code in 0x20..0x7e } }
        } else {
            null
        }
        ExperimentSefEntry(name, type, length, text)
    }
    return SefTrailer(start, entries)
}

private fun le32(bytes: ByteArray, at: Int): Long = ByteBuffer.wrap(bytes, at, 4).order(ByteOrder.LITTLE_ENDIAN).int.toUInt().toLong()

/** `start:end:mode` segments split by `*`, as Media3's SefReader reads them: the file is slowed 2^(mode-1) times, and the segment stays slow. */
private fun slowSegments(text: String): List<Triple<Long, Long, Long>> = text.split('*').mapNotNull { segment ->
    val parts = segment.split(':')
    if (parts.size != 3) return@mapNotNull null
    val mode = parts[2].trim().toIntOrNull()?.takeIf { it in 1..10 } ?: return@mapNotNull null
    Triple(parts[0].trim().toLongOrNull() ?: return@mapNotNull null, parts[1].trim().toLongOrNull() ?: return@mapNotNull null, 1L shl (mode - 1))
}

private fun transferName(transfer: Int) = when (transfer) {
    MediaFormat.COLOR_TRANSFER_HLG -> "HLG"
    MediaFormat.COLOR_TRANSFER_ST2084 -> "PQ"
    MediaFormat.COLOR_TRANSFER_SDR_VIDEO -> "SDR"
    MediaFormat.COLOR_TRANSFER_LINEAR -> "linear"
    else -> "other($transfer)"
}
