package io.github.bert0ns.anteater.ui.gallery

import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private val TODAY = LocalDate.of(2026, 11, 2)
private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
private val SCREENSHOT_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
private val MESSAGE_DAY = DateTimeFormatter.ofPattern("yyyyMMdd")

/** When the n-th picture of a set was taken: spread over [days] days, the newest first, at different hours. */
fun taken(index: Int, days: Int = 6): LocalDateTime = TODAY.minusDays((index % days + 1).toLong()).atTime(8 + (index * 5) % 12, (index * 7) % 60, (index * 13) % 60)

fun cameraName(at: LocalDateTime) = "IMG_${STAMP.format(at)}.jpg"

const val CAMERA = "DCIM/Camera"
const val SCREENSHOTS = "Pictures/Screenshots"
const val WHATSAPP = "WhatsApp/Media/WhatsApp Images"
const val STICKERS = "WhatsApp/Media/WhatsApp Stickers"
const val DOWNLOAD = "Download"

/** How many candidates each category lists on the home, as on a library of a few thousand photos. */
val COUNTS = mapOf(
    Category.EXACT_DUPLICATE to 42,
    Category.NEAR_DUPLICATE to 217,
    Category.BURST to 64,
    Category.BLURRY to 128,
    Category.BAD_EXPOSURE to 31,
    Category.SCREENSHOT to 305,
    Category.DOCUMENT to 89,
    Category.FORWARDED to 412,
    Category.STICKER to 340,
)

/**
 * Fills the index with a library: the counts of [COUNTS] as rows, and, for the categories in [pictures], drawn files that
 * the review shows first. [thumbnails] draws the top two files of every photo category so Clean rows show real previews.
 * [others] adds the photos that are no candidates, and some videos, for the map and Settings.
 */
fun GalleryWorld.library(pictures: Set<Category> = emptySet(), others: Boolean = false, thumbnails: Boolean = false) {
    fun drawn(category: Category) = category in pictures

    // Blurry photos: soft copies of scenes. With pictures, the first 100 are files, every fourth one in an Instagram folder.
    val blurry = COUNTS.getValue(Category.BLURRY)
    for (index in 0 until blurry) {
        val at = taken(index)
        val draw = (drawn(Category.BLURRY) && index < 100) || (thumbnails && index < 2)
        val signal = signal(Category.BLURRY, if (draw) 0.99f - index * 0.004f else 0.5f - (index % 20) * 0.002f)
        if (draw) {
            val folder = if (index % 4 == 0) "Pictures/Instagram" else CAMERA
            picture(folder, cameraName(at), GalleryPictures.blurred(GalleryPictures.scene(1_000 + index)), 3_200_000L + index * 41_000L, at, signal)
        } else {
            row(CAMERA, cameraName(at.minusMinutes(index.toLong() + 60)), 3_000_000L + index * 17_000L, at, signal)
        }
    }

    // Near duplicates: 16 groups of three fill the first page, then pairs.
    val near = COUNTS.getValue(Category.NEAR_DUPLICATE)
    var candidates = 0
    var group = 0
    while (candidates < near) {
        val big = drawn(Category.NEAR_DUPLICATE) && group < 16
        val thumb = !big && thumbnails && group < 2
        val copies = if (big) 2 else 1
        val at = taken(group)
        val best: MediaRef
        val inferior: List<Pair<MediaRef, Float>>
        if (big || thumb) {
            val scene = 2_000 + group
            best = picture(CAMERA, cameraName(at), GalleryPictures.scene(scene), 4_600_000L, at)
            inferior = (1..copies).map { copy ->
                picture(CAMERA, cameraName(at.plusSeconds(copy * 2L)), GalleryPictures.scene(scene, shift = copy * 6f), 4_300_000L - copy * 90_000L, at.plusSeconds(copy * 2L)) to 0.97f - group * 0.01f - copy * 0.003f
            }
            // The second copy of each group is one a chat scaled down.
            resolutions[inferior.last().first.path] = 1600 to 1200
        } else {
            best = row(CAMERA, cameraName(at.plusMinutes(group + 400L)), 4_500_000L, at)
            inferior = listOf(row(CAMERA, cameraName(at.plusMinutes(group + 400L).plusSeconds(3)), 4_400_000L, at) to 0.7f - (group % 20) * 0.01f)
        }
        group("near-$group", Category.NEAR_DUPLICATE, best, inferior)
        candidates += copies
        group++
    }

    // Exact copies and bursts: rows only, except top two when [thumbnails] is requested for Clean rows.
    for (index in 0 until COUNTS.getValue(Category.EXACT_DUPLICATE)) {
        val at = taken(index + 10)
        if (thumbnails && index < 2) {
            val pic = GalleryPictures.scene(2_500 + index)
            val best = picture(CAMERA, cameraName(at.plusHours(3)), pic, 3_900_000L, at)
            val dup = picture(DOWNLOAD, "IMG_${STAMP.format(at.plusHours(3))}(1).jpg", pic, 3_900_000L, at)
            group("exact-$index", Category.EXACT_DUPLICATE, best, listOf(dup to 1f))
        } else {
            val best = row(CAMERA, cameraName(at.plusHours(3)), 3_900_000L, at)
            group("exact-$index", Category.EXACT_DUPLICATE, best, listOf(row(DOWNLOAD, "IMG_${STAMP.format(at.plusHours(3))}(1).jpg", 3_900_000L, at) to if (thumbnails) 0.9f else 1f))
        }
    }
    val shots = 5
    for (index in 0 until COUNTS.getValue(Category.BURST) / (shots - 1)) {
        val at = taken(index + 3)
        if (thumbnails && index == 0) {
            val best = picture("$CAMERA/Burst", "BURST_${STAMP.format(at)}_COVER.jpg", GalleryPictures.scene(2_600), 3_100_000L, at)
            val copies = (1 until shots).map { shot ->
                picture("$CAMERA/Burst", "BURST_${STAMP.format(at)}_$shot.jpg", GalleryPictures.scene(2_600, shift = shot * 4f), 3_000_000L, at) to 0.95f - shot * 0.01f
            }
            group("burst-$index", Category.BURST, best, copies, "shots" to shots.toString())
        } else {
            val best = row("$CAMERA/Burst", "BURST_${STAMP.format(at)}_COVER.jpg", 3_100_000L, at)
            group("burst-$index", Category.BURST, best, (1 until shots).map { shot -> row("$CAMERA/Burst", "BURST_${STAMP.format(at)}_$shot.jpg", 3_000_000L, at) to 0.8f }, "shots" to shots.toString())
        }
    }

    // The rest of the categories: screenshots (some drawn), exposure, documents, forwarded pictures and stickers.
    for (index in 0 until COUNTS.getValue(Category.SCREENSHOT)) {
        val at = taken(index, 9)
        val name = "Screenshot_${SCREENSHOT_STAMP.format(at)}.png"
        val signal = signal(Category.SCREENSHOT, 0.97f - index * 0.002f, "path_match" to "Screenshot", "size" to "1080x2340", "screen_size" to "yes")
        if ((drawn(Category.SCREENSHOT) && index < 48) || (thumbnails && index < 2)) {
            picture(SCREENSHOTS, name, GalleryPictures.screenshot(3_000 + index), 1_900_000L + index * 23_000L, at, signal)
        } else {
            row(SCREENSHOTS, name, 1_700_000L + index * 3_000L, at, signal)
        }
    }
    for (index in 0 until COUNTS.getValue(Category.BAD_EXPOSURE)) {
        val at = taken(index, 8)
        val dark = index % 3 != 0
        val signal = signal(Category.BAD_EXPOSURE, 0.95f - index * 0.01f, "case" to if (dark) "dark" else "bright")
        if (drawn(Category.BAD_EXPOSURE) || (thumbnails && index < 2)) {
            val ref = picture(CAMERA, cameraName(at.plusHours(2)), GalleryPictures.exposure(4_000 + index, dark), 2_400_000L, at, signal)
            if (drawn(Category.BAD_EXPOSURE) && (index == 4 || index == 13)) favorites += ref.path
        } else {
            row(CAMERA, cameraName(at.plusHours(2)), 2_400_000L, at, signal)
        }
    }
    for (index in 0 until COUNTS.getValue(Category.DOCUMENT)) {
        val at = taken(index, 20)
        val name = "scan_${STAMP.format(at)}.jpg"
        val signal = signal(Category.DOCUMENT, 0.9f - index * 0.005f, "text_coverage" to "0.${20 + index % 40}", "probability" to "0.4")
        if ((drawn(Category.DOCUMENT) && index < 48) || (thumbnails && index < 2)) {
            picture(DOWNLOAD, name, GalleryPictures.document(6_000 + index), 3_000_000L, at, signal)
        } else {
            row(DOWNLOAD, name, 3_000_000L, at, signal)
        }
    }
    for (index in 0 until COUNTS.getValue(Category.FORWARDED)) {
        val at = taken(index, 30)
        val name = "IMG-${MESSAGE_DAY.format(at)}-WA${(1000 + index).toString().padStart(4, '0')}.jpg"
        val draw = (drawn(Category.FORWARDED) && index < 48) || (thumbnails && index < 2)
        val signal = signal(Category.FORWARDED, if (draw && thumbnails && !drawn(Category.FORWARDED)) 0.95f - index * 0.004f else 0.8f - (index % 30) * 0.004f, "messaging_folder" to "yes", "probability" to "0.6")
        if (draw) {
            picture(WHATSAPP, name, GalleryPictures.forwarded(6_100 + index), 850_000L, at, signal)
        } else {
            row(WHATSAPP, name, 850_000L, at, signal)
        }
    }
    for (index in 0 until COUNTS.getValue(Category.STICKER)) {
        val at = taken(index, 60)
        val name = "${(500_000 + index * 37)}-$index.webp"
        val draw = (drawn(Category.STICKER) && index < 48) || (thumbnails && index < 2)
        val signal = signal(Category.STICKER, if (draw || !thumbnails) 1f else 0.9f)
        if (draw) {
            picture(STICKERS, name, GalleryPictures.sticker(6_200 + index), 120_000L, at, signal)
        } else {
            row(STICKERS, name, 120_000L, at, signal)
        }
    }

    if (others) {
        repeat(520) { index -> row(CAMERA, cameraName(taken(index, 90).minusHours(5)), 4_400_000L + index * 1_000L, taken(index, 90)) }
        repeat(70) { index -> row("Pictures/Family/Holidays 2026", "IMG_${index}_holiday.jpg", 3_800_000L, taken(index, 20)) }
        repeat(40) { index -> row("Pictures/Family/Birthday", "IMG_${index}_party.jpg", 3_500_000L, taken(index, 20)) }
        repeat(90) { index -> row("Pictures/Instagram", "IMG_$index.jpg", 900_000L, taken(index, 40)) }
        repeat(60) { index -> row("Telegram/Telegram Images", "photo_$index.jpg", 700_000L, taken(index, 40)) }
        // Videos take most of the space, as on a phone: the map and Settings count them with the photos.
        repeat(7) { index -> video(CAMERA, "VID_${STAMP.format(taken(index, 60))}.mp4", 640_000_000L + index * 97_000_000L, taken(index, 60)) }
        repeat(9) { index -> video("WhatsApp/Media/WhatsApp Video", "VID-${STAMP.format(taken(index, 50))}-WA$index.mp4", 38_000_000L + index * 11_000_000L, taken(index, 50)) }
    }
}
