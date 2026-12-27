package io.github.bert0ns.anteater.ui

import io.github.bert0ns.anteater.imaging.Gray
import org.junit.Assert.assertEquals
import org.junit.Test

class CopyAlignmentTest {
    @Test
    fun findsOffCenterCropAndLetterbox() {
        val photo = Gray(80, 80, kotlin.random.Random(3).let { random -> FloatArray(6400) { random.nextFloat() * 255 } })
        val crop = Gray(64, 80, FloatArray(5120) { photo[it % 64 + 16, it / 64] })
        val box = matchCopies(crop, photo)
        assertEquals(.2f, box.left, .02f)
        assertEquals(.8f, box.width, .02f)
        val screenshot = Gray(80, 120, FloatArray(9600) { photo.pixels.getOrNull(it - 1600) ?: 0f })
        val inverse = matchCopies(screenshot, photo)
        assertEquals(-.25f, inverse.top, .02f)
        assertEquals(1.5f, inverse.height, .02f)
    }

    @Test
    fun leftCropMapsTheSameDetailInBothDirections() {
        val crop = CropBox(.2f, 0f, .8f, 1f)
        val copy = PhotoPosition(.25f, .6f, 2f)
        // Both photos fit by width. The cropped photo shows 40% of the original width.
        val best = crop.map(copy, 1f)
        assertEquals(.4f, best.centerU, .001f)
        assertEquals(.6f, best.centerV, .001f)
        assertEquals(2.5f, best.scale, .001f)
        assertEquals(copy, crop.inverse().map(best, 1f))
    }

    @Test
    fun matchingAspectRatiosAndUnrelatedOrFlatThumbnailsUseIdentity() {
        assertEquals(false, needsAlignment(1f, 1.03f))
        assertEquals(true, needsAlignment(.8f, 1f))
        val random = kotlin.random.Random(7)
        val a = Gray(80, 60, FloatArray(4800) { random.nextFloat() * 255 })
        assertEquals(CropBox(), matchCopies(a, Gray(60, 80, FloatArray(4800) { random.nextFloat() * 255 })))
        assertEquals(CropBox(), matchCopies(a, Gray(60, 80, FloatArray(4800))))
    }

    @Test
    fun rotationClampsOnlyTheDisplayedCenterAndClosingRestoresTheDetail() {
        val detail = PhotoPosition(.25f, .7f, 2f)
        assertEquals(PhotoPosition(.25f, .5f, 2f), detail.visible(2f, 1f))
        assertEquals(PhotoPosition(.5f, .7f, 2f), detail.visible(1f, 2f))
        assertEquals(detail, detail.visible(1f, 1f))
    }

    @Test
    fun settleUsesActivePaneScaleAndPreservesPanOnAlignedPairs() {
        val cropped = PhotoGeometry(aspect = 1f, copyAspect = .8f, box = CropBox(.2f, 0f, .8f, 1f))
        val panned = PhotoPosition(.6f, .5f, 1f)
        assertEquals(panned, cropped.settle(panned, viewport = 1f, zoomed = false))

        val zoomedOutCrop = cropped.settle(PhotoPosition(.5f, .5f, .804f), viewport = 1f, zoomed = true)
        assertEquals(1f, cropped.box.map(zoomedOutCrop, cropped.widthRatio(1f)).visible(1f, 1f).scale, .001f)

        val letterboxed = PhotoGeometry(aspect = 1f, copyAspect = 1f, box = CropBox(-.25f, -.25f, 1.5f, 1.5f))
        val zoomedOutLetterbox = letterboxed.settle(PhotoPosition(.5f, .5f, 1.505f), viewport = 1f, zoomed = true)
        assertEquals(1f, letterboxed.box.map(zoomedOutLetterbox, letterboxed.widthRatio(1f)).visible(1f, 1f).scale, .001f)
    }
}
