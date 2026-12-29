package dev.czcompanion.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.czcompanion.core.formatBytes
import dev.czcompanion.data.Profile
import dev.czcompanion.data.Transport
import dev.czcompanion.net.Discovery
import dev.czcompanion.net.Found
import dev.czcompanion.net.pairedCardputers

@Composable
fun DeviceScreen(model: DeckModel) {
    var editing by remember { mutableStateOf<Profile?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val connection = model.connection
        DeviceArt(connection != null)
        if (connection == null) {
            Text("My Cardputers", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            model.profiles.forEach { p ->
                Card(Modifier.fillMaxWidth().clickable { model.connect(p) }) {
                    ListItem(
                        headlineContent = { Text(p.name) },
                        supportingContent = { Text("${p.transport.label} · ${p.user}" + if (p.transport == Transport.WIFI) "@${p.host}" else "") },
                        leadingContent = { Icon(transportIcon(p.transport), null) },
                        trailingContent = { IconButton({ editing = p }) { Icon(Icons.Default.Edit, "Edit") } },
                    )
                }
            }
            Button({ editing = Profile(host = "cardputerzero.local") }, Modifier.fillMaxWidth()) { Text("Add a device") }
            NearbySection(model) { editing = it }
        } else {
            val s = model.stats
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(transportIcon(connection.profile.transport), null, tint = Teal)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(connection.profile.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("Connected over ${connection.profile.transport.label}", color = Teal)
                }
                IconButton({ model.refreshDevice() }) { Icon(Icons.Default.Refresh, "Refresh") }
            }
            Button({ model.remoteOpen = true }, Modifier.fillMaxWidth()) {
                Icon(Icons.Default.ScreenShare, null)
                Spacer(Modifier.width(8.dp))
                Text("Remote control")
            }
            SectionCard("Device info") {
                Meter("Battery", s.battery?.let { "$it%" + (s.charge?.let { c -> " · $c" } ?: "") } ?: "unknown", s.battery?.let { it / 100f })
                Meter("SD card", "${formatBytes(s.diskFree)} free of ${formatBytes(s.diskTotal)}", used(s.diskFree, s.diskTotal))
                Meter("Memory", "${formatBytes(s.memFree)} free of ${formatBytes(s.memTotal)}", used(s.memFree, s.memTotal))
                Info("Model", s.model)
                Info("System", s.os)
                Info("Kernel", s.kernel)
                Info("Host name", s.host)
                Info("IP address", s.ip)
                Info("Uptime", "${s.uptimeSeconds / 3600} h ${s.uptimeSeconds / 60 % 60} min")
                Info("CPU temperature", s.temperatureC?.let { "%.0f °C".format(it) } ?: "")
            }
            var power by remember { mutableStateOf<Boolean?>(null) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ power = true }, Modifier.weight(1f)) { Text("Reboot") }
                OutlinedButton({ power = false }, Modifier.weight(1f)) { Text("Shut down") }
            }
            TextButton({ model.disconnect() }, Modifier.fillMaxWidth()) { Text("Disconnect") }
            power?.let { reboot ->
                val verb = if (reboot) "Reboot" else "Shut down"
                Confirm("$verb the Cardputer?", "Unsaved work on the device will be lost.", verb, { power = null }) { model.power(reboot) }
            }
        }
    }
    editing?.let { ProfileDialog(model, it) { editing = null } }
}

private fun used(free: Long, total: Long) = if (total > 0) 1f - free.toFloat() / total else null

fun transportIcon(t: Transport) = when (t) {
    Transport.WIFI -> Icons.Default.Wifi
    Transport.USB -> Icons.Default.Usb
    Transport.BLUETOOTH -> Icons.Default.Bluetooth
}

@Composable
private fun Meter(label: String, value: String, fraction: Float?) {
    Column {
        Info(label, value)
        fraction?.let { f -> LinearProgressIndicator({ f.coerceIn(0f, 1f) }, Modifier.fillMaxWidth()) }
    }
}

@Composable
private fun Info(label: String, value: String) {
    if (value.isBlank()) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Text(value)
    }
}

@Composable
private fun Field(label: String, value: String, secret: Boolean = false, lines: Int = 1, onChange: (String) -> Unit) = OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = lines == 1, maxLines = lines,
    visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
)

@Composable
private fun ProfileDialog(model: DeckModel, initial: Profile, onClose: () -> Unit) {
    val context = LocalContext.current
    var p by remember { mutableStateOf(initial) }
    var port by remember { mutableStateOf(initial.port.toString()) }
    var found by remember { mutableStateOf(emptyList<Found>()) }
    var bluetoothAllowed by remember {
        mutableStateOf(Build.VERSION.SDK_INT < 31 || context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED)
    }
    val askBluetooth = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { bluetoothAllowed = it }
    val pickKey = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            val text = context.contentResolver.openInputStream(it)?.use { s -> s.reader().readText().take(20_000) }.orEmpty()
            if ("PRIVATE KEY" in text) p = p.copy(privateKey = text) else model.message = "That isn't a private key file"
        }
    }
    DisposableEffect(p.transport) {
        val discovery = Discovery(context) { f -> found = (found.filter { it.host != f.host } + f) }
        if (p.transport == Transport.WIFI) runCatching { discovery.start() }
        onDispose { discovery.stop() }
    }
    val valid = p.name.isNotBlank() && p.user.isNotBlank() && when (p.transport) {
        Transport.WIFI -> p.host.isNotBlank() && port.toIntOrNull() in 1..65535
        Transport.USB -> true
        Transport.BLUETOOTH -> p.bluetoothAddress.isNotBlank()
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Device") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    Transport.entries.forEachIndexed { i, t ->
                        SegmentedButton(p.transport == t, { p = p.copy(transport = t, hostKey = p.hostKey) }, SegmentedButtonDefaults.itemShape(i, 3), icon = {}) {
                            Text(if (t == Transport.BLUETOOTH) "BT" else t.label)
                        }
                    }
                }
                Field("Name", p.name) { p = p.copy(name = it) }
                when (p.transport) {
                    Transport.WIFI -> {
                        found.forEach { f ->
                            AssistChip({ p = p.copy(host = f.host); port = f.port.toString() }, { Text("${f.name} · ${f.host}") })
                        }
                        Field("Host name or IP", p.host) { p = p.copy(host = it) }
                        Field("Port", port) { port = it.filter(Char::isDigit) }
                    }
                    Transport.USB -> Text("First connect over Wi-Fi once and run Tools → Set up USB. Then plug a USB-C cable into the Cardputer's right-hand port.")
                    Transport.BLUETOOTH -> {
                        Text("First connect over Wi-Fi once and run Tools → Set up Bluetooth, then pair in your phone's Bluetooth settings.")
                        if (!bluetoothAllowed) Button({ askBluetooth.launch(Manifest.permission.BLUETOOTH_CONNECT) }) { Text("Allow Bluetooth") }
                        else pairedCardputers(context).forEach { d ->
                            @Suppress("MissingPermission")
                            val label = d.name ?: d.address
                            FilterChip(p.bluetoothAddress == d.address, { p = p.copy(bluetoothAddress = d.address) }, { Text(label) })
                        }
                    }
                }
                Field("User name", p.user) { p = p.copy(user = it) }
                Field("Password", p.password, secret = true) { p = p.copy(password = it) }
                TextButton({ pickKey.launch(arrayOf("*/*")) }) { Text(if (p.privateKey.isEmpty()) "Use a private key file" else "Key loaded · replace") }
                if (p.privateKey.isNotEmpty()) {
                    Field("Key passphrase (if any)", p.passphrase, secret = true) { p = p.copy(passphrase = it) }
                    TextButton({ p = p.copy(privateKey = "", passphrase = "") }) { Text("Remove key") }
                }
                Field("sudo password (if different)", p.sudoPassword, secret = true) { p = p.copy(sudoPassword = it) }
                if (model.profiles.any { it.id == initial.id }) TextButton({ model.deleteProfile(initial); onClose() }) {
                    Text("Delete this device", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton({
                val saved = p.copy(port = port.toIntOrNull() ?: 22)
                model.saveProfile(saved)
                onClose()
                model.connect(saved)
            }, enabled = valid) { Text("Save and connect") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}
