package io.github.bert0ns.anteater.ui

import android.graphics.BitmapFactory
import io.github.bert0ns.anteater.imaging.Argb
import io.github.bert0ns.anteater.imaging.Gray
import io.github.bert0ns.anteater.imaging.orientation
import io.github.bert0ns.anteater.imaging.thumbnail
import io.github.bert0ns.anteater.imaging.turnedLuminance
import java.io.File
import kotlin.math.ceil
import kotlin.math.sqrt
internal data class PhotoPosition(val centerU: Float = .5f, val centerV: Float = .5f, val scale: Float = 1f) {
    fun visible(imageAspect: Float, viewportAspect: Float): PhotoPosition {
        val zoom = scale.coerceIn(1f, 8f)
        val u = minOf(.5f, maxOf(1f, viewportAspect / imageAspect) / (2 * zoom))
        val v = minOf(.5f, maxOf(1f, imageAspect / viewportAspect) / (2 * zoom))
        return PhotoPosition(centerU.coerceIn(u, 1 - u), centerV.coerceIn(v, 1 - v), zoom)
    }
}

internal fun needsAlignment(a: Float, b: Float) = maxOf(a, b) > minOf(a, b) * 1.03f

/** Where the copy lies in the best photo, in fractions of the best photo's dimensions. */
internal data class CropBox(val left: Float = 0f, val top: Float = 0f, val width: Float = 1f, val height: Float = 1f) {
    fun inverse() = CropBox(-left / width, -top / height, 1 / width, 1 / height)

    fun map(position: PhotoPosition, fittedWidthRatio: Float): PhotoPosition {
        if (this == CropBox()) return position
        return PhotoPosition(left + width * position.centerU, top + height * position.centerV, position.scale * fittedWidthRatio / width)
    }
}

internal fun matchCopies(copy: Gray, best: Gray): CropBox {
    val forward = locate(copy, best)
    val reverse = locate(best, copy)
    return when {
        maxOf(forward.score, reverse.score) < .80 -> CropBox()
        forward.score >= reverse.score -> forward.box
        else -> reverse.box.inverse()
    }
}

private data class Match(val box: CropBox, val score: Double)

private fun locate(inner: Gray, outer: Gray): Match {
    val ratio = inner.width.toFloat() / inner.height * outer.height / outer.width
    val maxWidth = minOf(1f, ratio)
    val maxHeight = minOf(1f, 1 / ratio)
    var best = Match(CropBox(), -1.0)

    fun tryBox(x: Float, y: Float, scale: Float) {
        val w = maxWidth * scale
        val h = maxHeight * scale
        val box = CropBox(x.coerceIn(0f, 1 - w), y.coerceIn(0f, 1 - h), w, h)
        val score = correlation(inner, outer, box)
        if (score > best.score) best = Match(box, score)
    }

    // Include both edges and the centre at every scale. Refine within one coarse step of the strongest match.
    for (s in 10..20) {
        val scale = s / 20f
        val dx = 1 - maxWidth * scale
        val dy = 1 - maxHeight * scale
        val nx = maxOf(1, ceil(dx * 10).toInt()) * 2
        val ny = maxOf(1, ceil(dy * 10).toInt()) * 2
        for (i in 0..nx) for (j in 0..ny) tryBox(dx * i / nx, dy * j / ny, scale)
    }
    for (step in listOf(.015f, .005f)) {
        val box = best.box
        for (s in -3..3) {
            for (i in -3..3) {
                for (j in -3..3) {
                    tryBox(box.left + i * step, box.top + j * step, minOf(1f, box.width / maxWidth + s * step))
                }
            }
        }
    }
    return best
}

// Normalized cross-correlation on a fixed grid keeps the cost independent of the original resolution.
private fun correlation(a: Gray, b: Gray, box: CropBox): Double {
    var x = 0.0
    var y = 0.0
    var xx = 0.0
    var yy = 0.0
    var xy = 0.0
    val side = 20
    for (j in 0 until side) {
        val v = (j + .5f) / side
        val rowA = (v * a.height).toInt()
        val rowB = ((box.top + box.height * v) * b.height).toInt()
        for (i in 0 until side) {
            val u = (i + .5f) / side
            val l = a[(u * a.width).toInt(), rowA].toDouble()
            val r = b[((box.left + box.width * u) * b.width).toInt(), rowB].toDouble()
            x += l
            y += r
            xx += l * l
            yy += r * r
            xy += l * r
        }
    }
    val count = side * side
    val variance = (xx - x * x / count) * (yy - y * y / count)
    return if (variance <= 0) -1.0 else (xy - x * y / count) / sqrt(variance)
}

internal data class PhotoGeometry(val aspect: Float = 1f, val copyAspect: Float = aspect, val box: CropBox = CropBox()) {
    fun widthRatio(viewport: Float) = minOf(viewport, copyAspect) / minOf(viewport, aspect)

    fun settle(position: PhotoPosition, viewport: Float, zoomed: Boolean): PhotoPosition {
        if (!zoomed && box != CropBox()) return position
        val ratio = widthRatio(viewport)
        val view = box.map(position, ratio).visible(aspect, viewport)
        if (view.scale >= FIT_SNAP) return position
        return box.inverse().map(PhotoPosition(), 1 / ratio)
    }
}

private const val THUMB_SIDE = 96

private class PhotoSource(val file: File) {
    private val bounds = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
        BitmapFactory.decodeFile(file.path, this)
    }
    private val rotation = orientation(file)
    val aspect: Float? = if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
        null
    } else if (rotation in 5..8) {
        bounds.outHeight.toFloat() / bounds.outWidth
    } else {
        bounds.outWidth.toFloat() / bounds.outHeight
    }

    // The scan's JPEG draft stops at 1/8, still over three million pixels for a 200 MP photo.
    fun gray(): Gray? {
        val options = BitmapFactory.Options().apply {
            inSampleSize = Integer.highestOneBit(maxOf(bounds.outWidth, bounds.outHeight) / THUMB_SIDE).coerceAtLeast(1)
        }
        val bitmap = BitmapFactory.decodeFile(file.path, options) ?: return null
        try {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            return thumbnail(turnedLuminance(Argb(bitmap.width, bitmap.height, pixels), rotation), THUMB_SIDE)
        } finally {
            bitmap.recycle()
        }
    }
}

internal fun photoGeometry(copy: File, best: File?): Pair<PhotoGeometry, PhotoGeometry> {
    val source = PhotoSource(copy)
    val target = best?.let(::PhotoSource)
    val a = source.aspect
    val b = target?.aspect
    var box = CropBox()
    if (a != null && b != null && needsAlignment(a, b)) {
        val left = source.gray()
        val right = target.gray()
        if (left != null && right != null) box = matchCopies(left, right)
    }
    return PhotoGeometry(a ?: 1f) to PhotoGeometry(b ?: 1f, a ?: 1f, box)
}
