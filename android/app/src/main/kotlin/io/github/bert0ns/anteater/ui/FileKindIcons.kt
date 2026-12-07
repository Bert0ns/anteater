// The icon of each kind of file, and of audio (docs/design.md §8).
package io.github.bert0ns.anteater.ui

import androidx.annotation.DrawableRes
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.files.fileKind
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType

@get:DrawableRes
val FileKind.icon: Int
    get() = when (this) {
        FileKind.DOCUMENT -> R.drawable.ic_file_document
        FileKind.ARCHIVE -> R.drawable.ic_file_archive
        FileKind.APK -> R.drawable.ic_file_apk
        FileKind.OTHER -> R.drawable.ic_file_other
    }

/** The icon of a file or audio file: audio has no kind. */
@DrawableRes
fun iconOf(file: MediaRef): Int = if (file.mediaType == MediaType.AUDIO) R.drawable.ic_file_audio else fileKind(file.path).icon
