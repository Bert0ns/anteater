// "Move to trash after sharing" (docs/design.md §8, #399): waits for the user to pick an app in the share sheet and come back.
package io.github.bert0ns.anteater.ui

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.IntentSender
import android.os.Build
import android.service.chooser.ChooserResult
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

private const val ACTION_CHOSEN = "io.github.bert0ns.anteater.SHARE_TARGET_CHOSEN"

/**
 * One share with the switch on. The share sheet never says whether the other app finished, so the file is [due] for the
 * trash once the user picked an app in the sheet, which a dismissed sheet never reports, and is back in Anteater. It is
 * kept in memory only: after the process dies nothing is trashed. Main thread only.
 */
class ShareThenTrash(
    private val context: Context,
    /** The file [lookup] gives for a path is the one the trash will check again before it moves it. */
    private val lookup: suspend (String) -> MediaRef?,
    private val due: (MediaRef) -> Unit,
) {
    private var pending: MediaRef? = null
    private var chosen = false
    private var left = false
    private var resumed = true
    private var sender: PendingIntent? = null
    private val closing = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Tells the full size view to close, so the snackbar with Undo shows. */
    val closeViewer: SharedFlow<Unit> = closing

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!picksAnApp(intent)) return
            chosen = true
            fire()
        }
    }

    init {
        ContextCompat.registerReceiver(context, receiver, IntentFilter(ACTION_CHOSEN), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /** What the share sheet calls once the user picks an app, for a share of the file at [path]. Null for a file the index does not hold. */
    suspend fun arm(path: String): IntentSender? {
        disarm()
        pending = lookup(path) ?: return null
        val chosenIntent = Intent(ACTION_CHOSEN).setPackage(context.packageName)
        // Mutable, so the sheet can say what the user chose ([picksAnApp]). The intent names this package, and the receiver is not exported.
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, 0, chosenIntent, mutable or PendingIntent.FLAG_CANCEL_CURRENT)
            .also { sender = it }.intentSender
    }

    /** Forgets the share that waits: another share starts, or the sheet did not open. */
    fun disarm() {
        sender?.cancel()
        sender = null
        pending = null
        chosen = false
        left = false
    }

    fun paused() {
        resumed = false
        if (pending != null) left = true
    }

    fun resumed() {
        resumed = true
        fire()
    }

    fun close() {
        closing.tryEmit(Unit)
    }

    fun release() {
        disarm()
        context.unregisterReceiver(receiver)
    }

    private fun fire() {
        val image = pending ?: return
        if (!chosen || !left || !resumed) return
        disarm()
        due(image)
    }
}

/**
 * Whether the sheet's callback is for an app the user picked. From Android 15 the sheet also calls back for its own Copy
 * and Edit actions, which need the file where it is. Before, it only calls back for an app.
 */
private fun picksAnApp(intent: Intent): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return true
    val result = intent.getParcelableExtra(Intent.EXTRA_CHOOSER_RESULT, ChooserResult::class.java) ?: return true
    return result.type == ChooserResult.CHOOSER_RESULT_SELECTED_COMPONENT
}

/** Null where the app provides none, as in a screen on its own, so the full size view offers no switch. */
internal val LocalShareThenTrash = staticCompositionLocalOf<ShareThenTrash?> { null }

/** A favourite never goes to the trash without being asked about (D6, §6.2), after a share too. */
@Composable
internal fun SharedFavoriteDialog(image: MediaRef, retentionDays: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val video = image.mediaType == MediaType.VIDEO
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.Favorite, contentDescription = null) },
        title = { Text(stringResource(if (video) R.string.shared_favorite_title_video else R.string.shared_favorite_title)) },
        text = { Text(pluralStringResource(R.plurals.shared_favorite_body, retentionDays, retentionDays)) },
        confirmButton = { TextButton(onConfirm, colors = destructive()) { Text(stringResource(R.string.summary_confirm_favorites)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
