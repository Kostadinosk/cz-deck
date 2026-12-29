package dev.czcompanion.net

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.jcraft.jsch.SocketFactory
import dev.czcompanion.core.Link
import dev.czcompanion.core.Nearby
import dev.czcompanion.core.isCardputer
import dev.czcompanion.core.BRIDGE_UUID
import dev.czcompanion.data.USB_HOST
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID

private val BRIDGE: UUID = UUID.fromString(BRIDGE_UUID)

private abstract class Factory : SocketFactory {
    override fun getInputStream(socket: Socket): InputStream = socket.getInputStream()
    override fun getOutputStream(socket: Socket): OutputStream = socket.getOutputStream()
}

/** Lets SSH run over an RFCOMM serial link. No local TCP port is opened. */
private class RadioSocket(private val radio: BluetoothSocket) : Socket() {
    override fun getInputStream(): InputStream = radio.inputStream
    override fun getOutputStream(): OutputStream = radio.outputStream
    override fun setTcpNoDelay(on: Boolean) = Unit
    override fun setSoTimeout(timeout: Int) = Unit
    override fun close() = radio.close()
}

@SuppressLint("MissingPermission") // The UI requests BLUETOOTH_CONNECT before calling.
fun pairedCardputers(context: Context): List<BluetoothDevice> =
    context.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices?.filter { it.isCardputer() }?.sortedBy { it.name }.orEmpty()

@SuppressLint("MissingPermission")
private fun BluetoothDevice.isCardputer() = isCardputer(name.orEmpty(), uuids?.map { it.uuid.toString() }.orEmpty())

@SuppressLint("MissingPermission")
fun bluetoothSockets(context: Context, address: String): SocketFactory {
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: error("This phone has no Bluetooth")
    check(adapter.isEnabled) { "Turn Bluetooth on first" }
    return object : Factory() {
        override fun createSocket(host: String, port: Int): Socket {
            val radio = adapter.getRemoteDevice(address).createRfcommSocketToServiceRecord(BRIDGE)
            runCatching { adapter.cancelDiscovery() }
            try {
                radio.connect()
            } catch (e: Exception) {
                radio.close()
                throw java.io.IOException("Bluetooth connection failed. Is the Cardputer paired and nearby?", e)
            }
            return RadioSocket(radio)
        }
    }
}

/** Android keeps using Wi-Fi or mobile data by default, so bind the socket to the USB network. */
fun usbSockets(context: Context): SocketFactory {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    @Suppress("DEPRECATION")
    val wired = manager.allNetworks.filter { manager.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true }
    val prefix = USB_HOST.substringBeforeLast('.') + "."
    val network = wired.firstOrNull { n -> manager.getLinkProperties(n)?.linkAddresses?.any { it.address.hostAddress?.startsWith(prefix) == true } == true }
        ?: error("No USB network found. Check the cable is in the Cardputer's right-hand port and USB mode is set up.")
    return object : Factory() {
        override fun createSocket(host: String, port: Int): Socket =
            network.socketFactory.createSocket().apply { connect(InetSocketAddress(host, port), 10_000) }
    }
}

data class Found(val name: String, val host: String, val port: Int)

/** mDNS search for Cardputers that offer SSH on the local network. */
class Discovery(context: Context, private val onFound: (Found) -> Unit) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private var listener: NsdManager.DiscoveryListener? = null

    private val waiting = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    @Synchronized
    private fun resolveNext() {
        if (resolving) return
        val next = waiting.removeFirstOrNull() ?: return
        resolving = true
        @Suppress("DEPRECATION")
        nsd.resolveService(next, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, code: Int) = done()
            override fun onServiceResolved(info: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                info.host?.hostAddress?.takeIf { isCardputer(info.serviceName) }?.let { onFound(Found(info.serviceName, it, info.port)) }
                done()
            }
        })
    }

    @Synchronized
    private fun done() {
        resolving = false
        resolveNext()
    }

    fun start() {
        stop()
        val l = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) {
                synchronized(this@Discovery) { waiting.addLast(info) }
                resolveNext()
            }
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, code: Int) = Unit
            override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
        }
        listener = l
        runCatching { nsd.discoverServices("_ssh._tcp", NsdManager.PROTOCOL_DNS_SD, l) }
    }

    fun stop() {
        listener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        listener = null
        synchronized(this) { waiting.clear() }
    }
}

/** Paired devices at once, then a scan for ones that are visible but not paired yet. */
@SuppressLint("MissingPermission") // The UI starts this only once the permissions are granted.
class BluetoothSearch(private val context: Context, private val onFound: (Nearby) -> Unit) {
    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    private var receiver: BroadcastReceiver? = null

    private fun report(device: BluetoothDevice) {
        val name = device.name ?: return
        if (device.isCardputer()) {
            onFound(Nearby(name, device.address, Link.BLUETOOTH, paired = device.bondState == BluetoothDevice.BOND_BONDED))
        }
    }

    fun start() {
        stop()
        val radio = adapter?.takeIf { it.isEnabled } ?: return
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)?.let { runCatching { report(it) } }
            }
        }
        val filter = IntentFilter(BluetoothDevice.ACTION_FOUND).apply { addAction(BluetoothDevice.ACTION_NAME_CHANGED) }
        // Sent by the Bluetooth service, which is not the system user, so it must be exported.
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(r, filter, Context.RECEIVER_EXPORTED)
        else context.registerReceiver(r, filter)
        receiver = r
        runCatching {
            radio.bondedDevices.forEach(::report)
            radio.startDiscovery()
        }
    }

    fun stop() {
        receiver?.let {
            runCatching { adapter?.cancelDiscovery() }
            runCatching { context.unregisterReceiver(it) }
        }
        receiver = null
    }
}

@SuppressLint("MissingPermission")
fun pair(context: Context, address: String) {
    runCatching { context.getSystemService(BluetoothManager::class.java)?.adapter?.getRemoteDevice(address)?.createBond() }
}
