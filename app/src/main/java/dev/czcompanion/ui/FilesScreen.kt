package dev.czcompanion.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.czcompanion.core.formatBytes
import dev.czcompanion.ssh.RemoteFile

@Composable
fun FilesScreen(model: DeckModel) {
    if (model.connection == null) {
        NeedsDevice()
        return
    }
    var saving by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<RemoteFile?>(null) }
    var folder by remember { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val name = saving
        saving = null
        if (uri != null && name != null) model.download(name, uri)
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(model::upload) }
    var savingFolder by remember { mutableStateOf<String?>(null) }
    val saveFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val name = savingFolder
        savingFolder = null
        if (uri != null && name != null) model.downloadFolder(name, uri)
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(model::uploadFolder) }
    val parent = model.path.substringBeforeLast('/').ifEmpty { "/" }
    BackHandler(model.path != "/") { model.open(parent) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ model.open(parent) }, enabled = model.path != "/") { Icon(Icons.Default.ArrowUpward, "Up") }
            Text(model.path, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.StartEllipsis)
            IconButton({ model.open(model.path) }) { Icon(Icons.Default.Refresh, "Refresh") }
            IconButton({ folder = "" }) { Icon(Icons.Default.CreateNewFolder, "New folder") }
            IconButton({ pick.launch(arrayOf("*/*")) }) { Icon(Icons.Default.UploadFile, "Upload a file") }
            IconButton({ pickFolder.launch(null) }) { Icon(Icons.Default.DriveFolderUpload, "Upload a folder") }
        }
        model.transfer?.let { t ->
            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val progress = if (t.total > 0) "${formatBytes(t.done)} of ${formatBytes(t.total)}" else formatBytes(t.done)
                    Text("${t.name} · $progress", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton({ model.pause() }) { Text("Pause") }
                }
                if (t.total > 0) LinearProgressIndicator({ t.done.toFloat() / t.total }, Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        val unfinished = model.downloads.filter { it.deviceId == model.connection?.profile?.id && it.id != model.transfer?.id }
        if (unfinished.isNotEmpty()) SectionCard("Unfinished downloads", Modifier.padding(horizontal = 8.dp)) {
            unfinished.forEach { d ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(d.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton({ model.resume(d) }, enabled = model.transfer == null) { Text("Resume") }
                    TextButton({ model.discard(d) }) { Text("Discard") }
                }
            }
        }
        LazyColumn {
            items(model.files, key = { it.name }) { f ->
                ListItem(
                    modifier = Modifier.clickable {
                        if (f.isDir) model.open(model.child(f.name)) else {
                            saving = f.name
                            save.launch(f.name)
                        }
                    },
                    leadingContent = { Icon(if (f.isDir) Icons.Default.Folder else Icons.AutoMirrored.Filled.InsertDriveFile, null, tint = if (f.isDir) Teal else Cyan) },
                    headlineContent = { Text(f.name) },
                    supportingContent = { if (!f.isDir) Text("${formatBytes(f.size)} · tap to save to phone") },
                    trailingContent = {
                        Row {
                            if (f.isDir) IconButton({ savingFolder = f.name; saveFolder.launch(null) }) { Icon(Icons.Default.Download, "Save folder to phone") }
                            IconButton({ deleting = f }) { Icon(Icons.Default.Delete, "Delete") }
                        }
                    },
                )
            }
        }
    }
    deleting?.let { f ->
        Confirm("Delete ${f.name}?", if (f.isDir) "Only empty folders can be deleted." else "This can't be undone.", "Delete", { deleting = null }) { model.delete(f) }
    }
    folder?.let { name ->
        AlertDialog(
            onDismissRequest = { folder = null },
            title = { Text("New folder") },
            text = { OutlinedTextField(name, { folder = it }, singleLine = true) },
            confirmButton = { TextButton({ folder = null; model.newFolder(name) }) { Text("Create") } },
            dismissButton = { TextButton({ folder = null }) { Text("Cancel") } },
        )
    }
}

@Composable
fun NeedsDevice() = Box(Modifier.fillMaxSize().padding(32.dp), Alignment.Center) { Text("Connect to your Cardputer on the Device tab first.") }
