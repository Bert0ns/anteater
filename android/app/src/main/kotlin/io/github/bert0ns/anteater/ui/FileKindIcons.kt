// The icon of each kind of file (docs/design.md §8).
package io.github.bert0ns.anteater.ui

import androidx.annotation.DrawableRes
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.files.FileKind

@get:DrawableRes
val FileKind.icon: Int
    get() = when (this) {
        FileKind.DOCUMENT -> R.drawable.ic_file_document
        FileKind.ARCHIVE -> R.drawable.ic_file_archive
        FileKind.APK -> R.drawable.ic_file_apk
        FileKind.AUDIO -> R.drawable.ic_file_audio
        FileKind.OTHER -> R.drawable.ic_file_other
    }
