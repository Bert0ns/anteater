package io.github.bert0ns.anteater.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Full-screen list of bundled ML model and runtime library licenses (docs/design.md §5, §8). */
@Composable
fun LicensesScreen(
    modifier: Modifier = Modifier,
    notices: List<LicenseNotice>? = null,
) {
    val context = LocalContext.current
    val loaded by produceState(notices ?: Licenses.cachedOrNull(), notices, context) {
        if (notices == null && value == null) {
            value = withContext(Dispatchers.IO) { Licenses.load(context) }
        }
    }
    val items = notices ?: loaded ?: emptyList()
    var expanded by rememberSaveable(stateSaver = setSaver) { mutableStateOf(emptySet<String>()) }
    val models = remember(items) { items.filter { it.kind == NoticeKind.MODEL } }
    val libraries = remember(items) { items.filter { it.kind == NoticeKind.LIBRARY } }
    val fonts = remember(items) { items.filter { it.kind == NoticeKind.FONT } }

    LazyColumn(modifier.fillMaxSize()) {
        if (models.isNotEmpty()) {
            item(key = "section-models") { LicenseSectionTitle(R.string.licenses_models) }
            licenseRows(models, expanded) { id ->
                expanded = if (id in expanded) expanded - id else expanded + id
            }
        }
        if (models.isNotEmpty() && fonts.isNotEmpty()) {
            item(key = "divider-fonts") { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        }
        if (fonts.isNotEmpty()) {
            item(key = "section-fonts") { LicenseSectionTitle(R.string.licenses_fonts) }
            licenseRows(fonts, expanded) { id ->
                expanded = if (id in expanded) expanded - id else expanded + id
            }
        }
        if ((models.isNotEmpty() || fonts.isNotEmpty()) && libraries.isNotEmpty()) {
            item(key = "divider-libraries") { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        }
        if (libraries.isNotEmpty()) {
            item(key = "section-libraries") { LicenseSectionTitle(R.string.licenses_libraries) }
            licenseRows(libraries, expanded) { id ->
                expanded = if (id in expanded) expanded - id else expanded + id
            }
        }
    }
}

@Composable
private fun LicenseSectionTitle(title: Int) = Text(
    text = stringResource(title),
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
)

private fun LazyListScope.licenseRows(
    notices: List<LicenseNotice>,
    expanded: Set<String>,
    onToggle: (String) -> Unit,
) {
    for (notice in notices) {
        val isExpanded = notice.id in expanded
        item(key = notice.id) {
            val toggleLabel = stringResource(R.string.licenses_toggle)
            val stateLabel = stringResource(if (isExpanded) R.string.licenses_shown else R.string.licenses_hidden)
            ListItem(
                headlineContent = { Text(notice.name) },
                supportingContent = { Text(stringResource(R.string.scan_joined, notice.detail, notice.licenseName)) },
                trailingContent = {
                    Icon(
                        Icons.Filled.ArrowDropDown,
                        contentDescription = null,
                        modifier = Modifier.rotate(if (isExpanded) 180f else 0f),
                    )
                },
                modifier = Modifier
                    .clickable(role = Role.Button, onClickLabel = toggleLabel) { onToggle(notice.id) }
                    .semantics { stateDescription = stateLabel },
            )
        }
        if (isExpanded) {
            val chunks = chunkLicenseText(notice.licenseText)
            chunks.forEachIndexed { idx, chunk ->
                item(key = "${notice.id}:text:$idx") {
                    Text(
                        text = chunk,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(
                            start = 16.dp,
                            end = 16.dp,
                            bottom = if (idx == chunks.lastIndex) 16.dp else 8.dp,
                        ),
                    )
                }
            }
        }
    }
}

private val setSaver = listSaver<Set<String>, String>(
    save = { it.toList() },
    restore = { it.toSet() },
)

/** Splits long notice files (such as ONNX Runtime's ThirdPartyNotices.txt) into lazy chunks for smooth scrolling. */
private fun chunkLicenseText(text: String, maxChars: Int = 2000): List<String> {
    if (text.length <= maxChars) return listOf(text)
    val chunks = mutableListOf<String>()
    val current = StringBuilder()
    for (paragraph in text.split("\n\n")) {
        if (current.isNotEmpty() && current.length + paragraph.length + 2 > maxChars) {
            chunks += current.toString()
            current.clear()
        }
        if (current.isNotEmpty()) current.append("\n\n")
        current.append(paragraph)
    }
    if (current.isNotEmpty()) chunks += current.toString()
    return chunks
}
