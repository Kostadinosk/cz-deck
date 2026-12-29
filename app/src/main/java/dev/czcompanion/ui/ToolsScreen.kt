package dev.czcompanion.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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
    val backup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { it?.let(model::backup) }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(model::restore) }

    @Composable
    fun Action(label: String, onClick: () -> Unit) = OutlinedButton(onClick, Modifier.fillMaxWidth()) { Text(label) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionCard("Control") {
            Action("Remote control and keyboard") { model.remoteOpen = true }
        }
        SectionCard("Apps") {
            Action("Install a .deb file from this phone") { deb.launch(arrayOf("*/*")) }
            Action("Sync store index on device") { model.syncStore() }
            Action("Back up installed app list") { backup.launch("installed-apps.txt") }
            Action("Restore apps from a list") { restore.launch(arrayOf("*/*")) }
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
}
