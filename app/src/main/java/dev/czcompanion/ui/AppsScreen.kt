package dev.czcompanion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.czcompanion.core.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppsScreen(model: DeckModel) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(StateFilter.ALL) }
    var category by remember { mutableStateOf<String?>(null) }
    var detail by remember { mutableStateOf<StoreApp?>(null) }
    val categories = remember(model.apps) { model.apps.map { it.category }.distinct().sorted() }
    val shown = filterApps(model.apps, model.installed, query, filter, category)
    val updates = model.apps.filter { stateOf(it, model.installed) == AppState.UPDATE }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(query, { query = it }, Modifier.weight(1f), placeholder = { Text("Search or share code") }, singleLine = true, leadingIcon = { Icon(Icons.Default.Search, null) })
            IconButton({ model.loadCatalog(refresh = true) }) { Icon(Icons.Default.Refresh, "Reload catalog") }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Mirror.entries.forEach { FilterChip(model.mirror == it, { model.selectMirror(it) }, { Text(it.label) }, leadingIcon = { Icon(Icons.Default.Public, null, Modifier.size(16.dp)) }) }
            StateFilter.entries.forEach { FilterChip(filter == it, { filter = it }, { Text(it.label) }) }
        }
        LazyRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(categories) { c -> FilterChip(category == c, { category = if (category == c) null else c }, { Text(c) }) }
        }
        if (model.catalogLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
        // Works on what the search and filters currently show, in that order.
        val fresh = shown.filter { stateOf(it, model.installed) == AppState.AVAILABLE }.map { it.name }
        val left = fresh.count { it !in model.selected }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (left > 0) TextButton({ model.selected = nextBatch(fresh, model.selected) }) { Text("Select ${minOf(left, 10)} more") }
            if (updates.isNotEmpty()) TextButton({ model.review(updates.map { it.name }, emptyList()) }) { Text("Update all (${updates.size})") }
        }
        LazyColumn(Modifier.weight(1f)) {
            items(shown, key = { it.name }) { app ->
                val state = stateOf(app, model.installed)
                ListItem(
                    modifier = Modifier.clickable { detail = app },
                    leadingContent = { AsyncImage(app.iconUrl, null, Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) },
                    headlineContent = { Text(app.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = {
                        Column {
                            Text(app.summary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${app.category} · ${formatBytes(app.downloadBytes)}" + when (state) {
                                    AppState.INSTALLED -> " · Installed"
                                    AppState.UPDATE -> " · Update available"
                                    else -> ""
                                },
                                color = if (state == AppState.UPDATE) Amber else Teal,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    },
                    trailingContent = {
                        Checkbox(app.name in model.selected, { on -> model.selected = if (on) model.selected + app.name else model.selected - app.name })
                    },
                )
            }
        }
        if (model.selected.isNotEmpty()) Surface(tonalElevation = 4.dp) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton({ model.selected = emptySet() }) { Text("Clear") }
                Spacer(Modifier.weight(1f))
                Text("${model.selected.size} selected")
                Spacer(Modifier.width(12.dp))
                var confirmRemove by remember { mutableStateOf(false) }
                val removable = model.selected.filter { it in model.installed }
                if (removable.isNotEmpty()) OutlinedButton({ confirmRemove = true }) { Text("Remove") }
                Spacer(Modifier.width(8.dp))
                val installable = model.selected.filter { n -> model.apps.any { it.name == n && stateOf(it, model.installed) != AppState.INSTALLED } }
                Button({ model.review(installable, emptyList()) }, enabled = installable.isNotEmpty()) { Text("Install") }
                if (confirmRemove) Confirm("Remove ${removable.size} app(s)?", removable.joinToString(), "Review", { confirmRemove = false }) { model.review(emptyList(), removable) }
            }
        }
    }

    detail?.let { app ->
        ModalBottomSheet({ detail = null }) {
            val state = stateOf(app, model.installed)
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AsyncImage(app.iconUrl, null, Modifier.size(72.dp).clip(RoundedCornerShape(14.dp)))
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(app.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text("${app.author} · v${app.version}")
                        if (app.shareCode.isNotEmpty()) Text("Share code ${app.shareCode}", color = Cyan)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state != AppState.INSTALLED) Button({ detail = null; model.review(listOf(app.name), emptyList()) }, enabled = model.connection != null) {
                        Text(if (state == AppState.UPDATE) "Update" else "Install")
                    }
                    if (state != AppState.AVAILABLE) OutlinedButton({ detail = null; model.review(emptyList(), listOf(app.name)) }) { Text("Remove") }
                }
                if (model.connection == null) Text("Connect a device to install.", color = Amber)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(app.screenshots) { AsyncImage(it, null, Modifier.size(240.dp, 128.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Fit) }
                }
                if (app.permissions.isNotEmpty()) Text("Uses: ${app.permissions.joinToString()}", color = Amber)
                Text(app.description.ifBlank { app.summary })
            }
        }
    }
}
