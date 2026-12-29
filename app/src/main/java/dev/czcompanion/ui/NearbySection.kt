package dev.czcompanion.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.czcompanion.core.Link
import dev.czcompanion.core.Nearby
import dev.czcompanion.core.addNearby
import dev.czcompanion.core.isSameDevice
import dev.czcompanion.data.Profile
import dev.czcompanion.data.Transport
import dev.czcompanion.net.BluetoothSearch
import dev.czcompanion.net.Discovery
import dev.czcompanion.net.pair

private val BLUETOOTH_PERMISSIONS =
    if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

/** Searches on its own whenever this is on screen. [onNew] gets a filled-in profile for a device not saved yet. */
@Composable
fun NearbySection(model: DeckModel, onNew: (Profile) -> Unit) {
    val context = LocalContext.current
    var found by remember { mutableStateOf(emptyList<Nearby>()) }
    var round by remember { mutableIntStateOf(0) }
    var allowed by remember { mutableStateOf(BLUETOOTH_PERMISSIONS.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result -> allowed = result.values.all { it } }

    LifecycleResumeEffect(round, allowed) {
        val wifi = Discovery(context) { f -> found = addNearby(found, Nearby(f.name, f.host, Link.WIFI, f.port)) }
        val bluetooth = BluetoothSearch(context) { found = addNearby(found, it) }
        wifi.start()
        if (allowed) bluetooth.start()
        onPauseOrDispose {
            wifi.stop()
            bluetooth.stop()
        }
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("Nearby", style = MaterialTheme.typography.titleLarge)
        TextButton({ found = emptyList(); round++ }) { Text("Search again") }
    }
    if (found.isEmpty()) Text("Searching. On the Cardputer, open CZ Deck Link to make it findable.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    found.forEach { d ->
        val transport = if (d.link == Link.WIFI) Transport.WIFI else Transport.BLUETOOTH
        Card(Modifier.fillMaxWidth().clickable {
            val saved = model.profiles.firstOrNull { it.transport == transport && isSameDevice(d, it.host, it.bluetoothAddress) }
            if (saved != null) model.connect(saved) else {
                if (d.link == Link.BLUETOOTH && !d.paired) pair(context, d.address)
                onNew(
                    if (d.link == Link.WIFI) Profile(name = d.name, host = d.address, port = d.port)
                    else Profile(name = d.name, transport = Transport.BLUETOOTH, bluetoothAddress = d.address),
                )
            }
        }) {
            ListItem(
                headlineContent = { Text(d.name) },
                supportingContent = { Text(if (d.link == Link.WIFI) "Wi-Fi · ${d.address}" else "Bluetooth · " + if (d.paired) "paired" else "tap to pair") },
                leadingContent = { Icon(transportIcon(transport), null) },
            )
        }
    }
    if (!allowed) {
        OutlinedButton({ ask.launch(BLUETOOTH_PERMISSIONS) }, Modifier.fillMaxWidth()) { Text("Search Bluetooth too") }
        if (Build.VERSION.SDK_INT < 31) Text("Android asks for location to do this. Location must also be switched on.", style = MaterialTheme.typography.bodySmall)
    }
}
