package io.github.bert0ns.anteater.widget

import androidx.annotation.DrawableRes
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaType

/**
 * The drawing of [category], 3 wide by 2 high, for the background [WidgetColors.bg] and from 48 dp high up. Its colors have a
 * night version, which the launcher picks as it inflates the vector: Glance can tint a whole image, not the parts of one.
 */
@DrawableRes
internal fun categoryDrawing(category: Category, mediaType: MediaType): Int = when (category) {
    Category.EXACT_DUPLICATE -> when (mediaType) {
        MediaType.IMAGE, MediaType.VIDEO -> R.drawable.widget_exact_copies
        MediaType.AUDIO -> R.drawable.widget_exact_copies_audio
        MediaType.FILE -> R.drawable.widget_exact_copies_files
    }
    Category.NEAR_DUPLICATE -> R.drawable.widget_similar_copies
    Category.BURST -> R.drawable.widget_bursts
    Category.BLURRY -> R.drawable.widget_blurry
    Category.BAD_EXPOSURE -> R.drawable.widget_bad_exposure
    Category.SCREENSHOT -> R.drawable.widget_screenshots
    Category.DOCUMENT -> R.drawable.widget_documents
    Category.FORWARDED -> R.drawable.widget_forwarded
    Category.STICKER -> R.drawable.widget_stickers
    Category.TAKES -> R.drawable.widget_takes
    Category.SHORT_CLIPS -> R.drawable.widget_short_clips
    Category.EMPTY_TEMPORARY -> R.drawable.widget_empty_temporary
    Category.SHORT_AUDIO -> R.drawable.widget_short_audio
    Category.INSTALLED_APK -> R.drawable.widget_installed_apks
}
