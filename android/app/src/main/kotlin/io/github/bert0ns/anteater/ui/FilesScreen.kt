// "Open with" for a file at full size (docs/design.md §8).
package io.github.bert0ns.anteater.ui

import android.widget.Toast
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.bert0ns.anteater.R
import kotlinx.coroutines.launch

/** A toast says so when the file cannot be opened. A tap while the file is being prepared does nothing. */
@Composable
internal fun OpenWithButton(path: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var opening by remember { mutableStateOf(false) }
    val failed = stringResource(R.string.open_with_failed)
    Button({
        if (!opening) {
            opening = true
            scope.launch {
                try {
                    if (!openWith(context, path)) Toast.makeText(context, failed, Toast.LENGTH_SHORT).show()
                } finally {
                    opening = false
                }
            }
        }
    }) { Text(stringResource(R.string.open_with)) }
}
