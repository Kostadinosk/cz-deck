package dev.czcompanion.net

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.jcraft.jsch.SocketFactory
import dev.czcompanion.data.USB_HOST
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID

/** Must match UUID in assets/bt_bridge.py. */
private val BRIDGE_UUID: UUID = UUID.fromString("7a1c3b52-9f0e-4d6a-8b2e-5c0d1e2f3a4b")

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
fun pairedDevices(context: Context): List<BluetoothDevice> =
    context.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices?.sortedBy { it.name }.orEmpty()

@SuppressLint("MissingPermission")
fun bluetoothSockets(context: Context, address: String): SocketFactory {
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: error("This phone has no Bluetooth")
    check(adapter.isEnabled) { "Turn Bluetooth on first" }
    return object : Factory() {
        override fun createSocket(host: String, port: Int): Socket {
            val radio = adapter.getRemoteDevice(address).createRfcommSocketToServiceRecord(BRIDGE_UUID)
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

/** mDNS search for SSH servers on the local network. */
class Discovery(context: Context, private val onFound: (Found) -> Unit) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private var listener: NsdManager.DiscoveryListener? = null

    fun start() {
        stop()
        val l = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, code: Int) = Unit
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        @Suppress("DEPRECATION")
                        val host = info.host?.hostAddress ?: return
                        onFound(Found(info.serviceName, host, info.port))
                    }
                })
            }
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, code: Int) = Unit
            override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
        }
        listener = l
        nsd.discoverServices("_ssh._tcp", NsdManager.PROTOCOL_DNS_SD, l)
    }

    fun stop() {
        listener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        listener = null
    }
}
