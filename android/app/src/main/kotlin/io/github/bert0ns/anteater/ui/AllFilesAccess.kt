// The first opening: why the app needs All files access, and what follows (docs/design.md §4 D7 and §8, issue #725).
package io.github.bert0ns.anteater.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bert0ns.anteater.R

/** The system screen where the user grants this app All files access (docs/design.md §4, D7). */
fun allFilesAccessSettings(context: Context) = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.fromParts("package", context.packageName, null))

/**
 * What the app shows without All files access, on a new install and after the access was taken back. [firstScanAhead]
 * says whether granting it starts a scan, which it does only the first time.
 */
@Composable
fun AllFilesAccess(onGrant: () -> Unit, retentionDays: Int, firstScanAhead: Boolean, modifier: Modifier = Modifier) {
    @Composable
    fun Why() {
        Reason(LockIcon, stringResource(R.string.access_private_title), stringResource(R.string.access_private_body))
        Reason(Icons.Filled.Delete, stringResource(R.string.access_decide_title), pluralStringResource(R.plurals.access_decide_body, retentionDays, retentionDays))
        if (firstScanAhead) Reason(ClockIcon, stringResource(R.string.access_scan_title), stringResource(R.string.access_scan_body))
    }

    @Composable
    fun Grant() = Button(onClick = onGrant, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 56.dp)) {
        Text(stringResource(R.string.access_grant))
    }

    if (isOpenFold()) {
        Row(modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.Center) { Intro() }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.Center) { Why() }
                Grant()
            }
        }
    } else {
        Column(modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 40.dp, bottom = 16.dp)) {
                Intro()
                Why()
            }
            Grant()
        }
    }
}

/** The icon with its tongue out to the edge of the column, the title and what the access is for. */
@Composable
private fun ColumnScope.Intro() {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        AppIcon(104.dp)
        // Out of the icon, so it starts behind its edge.
        ScanTongueLine(0.16f, Modifier.weight(1f).offset(x = (-3).dp), large = true)
    }
    Text(
        stringResource(R.string.access_title),
        Modifier.padding(top = 30.dp, bottom = 10.dp).semantics { heading() },
        style = MaterialTheme.typography.headlineSmall.copy(fontSize = 30.sp, lineHeight = 35.sp),
    )
    Text(stringResource(R.string.access_body), Modifier.padding(bottom = 16.dp), style = MaterialTheme.typography.bodyLarge, color = LocalPalette.current.muted)
}

/** One thing to know before granting the access, read as one. */
@Composable
private fun Reason(icon: ImageVector, title: String, body: String) {
    val muted = LocalPalette.current.muted
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(icon, null, Modifier.padding(top = 2.dp).size(24.dp), tint = muted)
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = muted)
        }
    }
}

private val LockIcon: ImageVector = ImageVector.Builder("Lock", 24.dp, 24.dp, 24f, 24f).addPath(
    addPathNodes(
        "M18,8h-1V6c0,-2.76 -2.24,-5 -5,-5S7,3.24 7,6v2H6c-1.1,0 -2,0.9 -2,2v10c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V10c0,-1.1 -0.9,-2 -2,-2z" +
            "M9,6c0,-1.66 1.34,-3 3,-3s3,1.34 3,3v2H9V6zM18,20H6V10h12v10z",
    ),
    fill = SolidColor(Color.Black),
).build()

@Preview
@Composable
private fun AllFilesAccessPreview() {
    AnteaterTheme { AllFilesAccess(onGrant = {}, retentionDays = 30, firstScanAhead = true) }
}
