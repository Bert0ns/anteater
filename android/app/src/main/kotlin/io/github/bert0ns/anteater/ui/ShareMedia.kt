// The share button of the full size views (docs/design.md §8): the system share sheet, over the item's MediaStore row.
package io.github.bert0ns.anteater.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.sources.mediaUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The share sheet's intent for the MediaStore item at [uri]. The file is not copied: the receiving app reads it through the grant.
 * The sheet calls [onChosen] once the user picks an app.
 */
internal fun shareIntent(uri: Uri, mimeType: String?, onChosen: IntentSender? = null): Intent {
    val send = Intent(Intent.ACTION_SEND)
        .setType(mimeType ?: "*/*")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // The chooser reads the grant and the preview from this clip.
    send.clipData = ClipData.newRawUri(null, uri)
    return Intent.createChooser(send, null, onChosen).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

/** Opens the share sheet for the image or video at [path]. False when MediaStore has no row for it or cannot be read, or the sheet could not open. */
internal suspend fun shareMedia(context: Context, path: String, onChosen: IntentSender? = null): Boolean {
    val resolver = context.contentResolver
    return try {
        val (uri, type) = withContext(Dispatchers.IO) {
            mediaUri(resolver, path)?.let { it to resolver.getType(it) }
        } ?: return false
        context.startActivity(shareIntent(uri, type, onChosen))
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // A SecurityException or a RuntimeException of MediaProvider, as from an unmounted volume, ends in the toast, not a crash.
        Log.w("share", "Could not share $path", e)
        false
    }
}

/**
 * The button that shares the photo or video at [path]. A toast says so when it cannot be shared. A tap while a share is being
 * prepared does nothing. With [thenTrash] the file goes to the trash once the user picked an app and came back ([ShareThenTrash]).
 */
@Composable
internal fun ShareButton(path: String, modifier: Modifier = Modifier, thenTrash: Boolean = false) {
    val label = stringResource(R.string.share)
    IconButton(shareAction(path, thenTrash), modifier.background(Color.Black.copy(alpha = 0.55f), CircleShape)) {
        Icon(ShareIcon, label, tint = Color.White)
    }
}

@Composable
internal fun shareAction(path: String, thenTrash: Boolean): () -> Unit {
    val context = LocalContext.current
    val shareThenTrash = LocalShareThenTrash.current
    val scope = rememberCoroutineScope()
    var sharing by remember { mutableStateOf(false) }
    val failed = stringResource(R.string.share_failed)
    return {
        if (!sharing) {
            sharing = true
            scope.launch {
                try {
                    // Any new share forgets the one that waited, such as one whose sheet the user dismissed.
                    shareThenTrash?.disarm()
                    val onChosen = if (thenTrash) shareThenTrash?.arm(path) else null
                    if (!shareMedia(context, path, onChosen)) {
                        shareThenTrash?.disarm()
                        Toast.makeText(context, failed, Toast.LENGTH_SHORT).show()
                    }
                } finally {
                    sharing = false
                }
            }
        }
    }
}

// Material's Filled.Share, which material-icons-extended holds and the app does not depend on.
internal val ShareIcon: ImageVector by lazy {
    ImageVector.Builder("Filled.Share", 24.dp, 24.dp, 24f, 24f).addPath(
        addPathNodes(
            "M18,16.08c-0.76,0 -1.44,0.3 -1.96,0.77L8.91,12.7c0.05,-0.23 0.09,-0.46 0.09,-0.7s-0.04,-0.47 -0.09,-0.7l7.05,-4.11c0.54,0.5 1.25,0.81 2.04,0.81 1.66,0 3,-1.34 3,-3s-1.34,-3 -3,-3 -3,1.34 -3,3c0,0.24 0.04,0.47 0.09,0.7L8.04,9.81C7.5,9.31 6.79,9 6,9c-1.66,0 -3,1.34 -3,3s1.34,3 3,3c0.79,0 1.5,-0.31 2.04,-0.81l7.12,4.16c-0.05,0.21 -0.08,0.43 -0.08,0.65 0,1.61 1.31,2.92 2.92,2.92 1.61,0 2.92,-1.31 2.92,-2.92s-1.31,-2.92 -2.92,-2.92z",
        ),
        fill = SolidColor(Color.Black),
    ).build()
}
