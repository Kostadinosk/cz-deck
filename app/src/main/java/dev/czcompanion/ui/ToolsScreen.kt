package dev.czcompanion.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import android.Manifest
import android.os.Build
import dev.czcompanion.core.Repo
import dev.czcompanion.core.checkRepo
import androidx.compose.ui.unit.dp

private class Ask(val title: String, val text: String, val run: () -> Unit)

@Composable
fun ToolsScreen(model: DeckModel) {
    if (model.connection == null) {
        NeedsDevice()
        return
    }
    var ask by remember { mutableStateOf<Ask?>(null) }
    val deb = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(model::sideload) }
    val backup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let(model::backup) }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(model::restore) }

    var adding by remember { mutableStateOf(false) }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) model.changeAlerts(true) else model.message = "Android is blocking notifications for this app."
    }

    @Composable
    fun Action(label: String, onClick: () -> Unit) = OutlinedButton(onClick, Modifier.fillMaxWidth()) { Text(label) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionCard("Control") {
            Action("Remote control and keyboard") { model.remoteOpen = true }
        }
        SectionCard("Apps") {
            Action("Install a .deb file from this phone") { deb.launch(arrayOf("*/*")) }
            Action("Sync store index on device") { model.syncStore() }
            Action("Save setup file (apps and repositories)") { backup.launch("setup.json") }
            Action("Restore from a setup file or app list") { restore.launch(arrayOf("*/*")) }
        }
        SectionCard("Repositories") {
            when (model.hasStore) {
                null -> Text("Checking the Cardputer…")
                false -> {
                    Text("Repositories are managed by CZ Batch Store, which isn't installed on this Cardputer.")
                    Action("Install Batch Store") {
                        ask = Ask("Install Batch Store?", "The Cardputer downloads it from github.com/Kostadinosk/cz-batch-store and installs it. It needs internet access.") { model.installBatchStore() }
                    }
                }
                true -> {
                    model.repos.forEach { r ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(r.name + if (r.trusted) " (unsigned)" else "")
                                Text(r.url, style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton({ ask = Ask("Remove ${r.name}?", "Apps installed from it stay installed.") { model.removeRepository(r.name) } }) { Text("Remove") }
                        }
                    }
                    Action("Add a repository") { adding = true }
                }
            }
        }
        SectionCard("Updates") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Tell me once a day when installed apps have updates", Modifier.weight(1f))
                Switch(model.alerts, { on ->
                    if (on && Build.VERSION.SDK_INT >= 33) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else model.changeAlerts(on)
                })
            }
        }
        SectionCard("Bluetooth connection") {
            Text("Installs a small bridge service on the Cardputer. SSH still encrypts and checks your password.")
            Action("Set up Bluetooth") {
                ask = Ask("Set up Bluetooth?", "This installs python3-dbus, python3-gi and a bridge service, then lets phones pair for 3 minutes.") { model.setUpBluetooth() }
            }
            Action("Allow pairing again (3 minutes)") { model.allowPairing() }
            Action("Remove Bluetooth bridge") { ask = Ask("Remove the bridge?", "Bluetooth connections will stop working.") { model.removeBluetooth() } }
        }
        SectionCard("USB cable connection") {
            Text("Makes the right-hand USB-C port behave as a network adapter.")
            Action("Set up USB") {
                ask = Ask(
                    "Set up USB mode?",
                    "This edits the boot config (a backup is kept). While it is on, the right-hand USB-C port can't be used for keyboards, drives or other accessories. Reboot afterwards.",
                ) { model.setUpUsb() }
            }
            Action("Remove USB mode") { ask = Ask("Remove USB mode?", "Restores the port after a reboot.") { model.removeUsb() } }
        }
    }
    ask?.let { a -> Confirm(a.title, a.text, "Continue", { ask = null }, a.run) }
    if (adding) AddRepoDialog({ adding = false }) { model.addRepository(it) }
}

@Composable
private fun AddRepoDialog(onClose: () -> Unit, onAdd: (Repo) -> Unit) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("https://") }
    var key by remember { mutableStateOf("") }
    var unsigned by remember { mutableStateOf(false) }
    var suite by remember { mutableStateOf("stable") }
    var component by remember { mutableStateOf("main") }
    val repo = Repo(name.trim(), url.trim(), suite.trim(), component.trim(), if (unsigned) "" else key.trim(), unsigned)
    val problem = runCatching { checkRepo(repo) }.exceptionOrNull()?.message
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Add a repository") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("A repository can run anything as root on your Cardputer. Add only ones you trust.", color = MaterialTheme.colorScheme.error)
                OutlinedTextField(name, { name = it.lowercase() }, label = { Text("Short name") }, singleLine = true)
                OutlinedTextField(url, { url = it }, label = { Text("Address") }, singleLine = true)
                if (!unsigned) OutlinedTextField(key, { key = it }, label = { Text("Signing key link (https)") }, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(unsigned, { unsigned = it })
                    Text("It has no signing key (less safe)")
                }
                OutlinedTextField(suite, { suite = it }, label = { Text("Suite") }, singleLine = true)
                OutlinedTextField(component, { component = it }, label = { Text("Component") }, singleLine = true)
                if (name.isNotBlank() && problem != null) Text(problem, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton({ onClose(); onAdd(repo) }, enabled = problem == null) { Text("Add") } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}
