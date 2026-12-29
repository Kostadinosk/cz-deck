package dev.czcompanion.core

enum class Link { WIFI, BLUETOOTH }

/** Something the automatic search turned up. [address] is an IP address or a Bluetooth MAC. */
data class Nearby(val name: String, val address: String, val link: Link, val port: Int = 22, val paired: Boolean = false)

/** Service UUID of the Bluetooth bridge. Must match UUID in assets/bt_bridge.py. */
const val BRIDGE_UUID = "7a1c3b52-9f0e-4d6a-8b2e-5c0d1e2f3a4b"

/** A Cardputer says so in its name, or offers the CZ Deck Bluetooth bridge. Nothing else is listed. */
fun isCardputer(name: String, uuids: List<String> = emptyList()) =
    name.contains("cardputer", ignoreCase = true) || uuids.any { it.equals(BRIDGE_UUID, ignoreCase = true) }

fun addNearby(list: List<Nearby>, item: Nearby): List<Nearby> {
    val old = list.firstOrNull { it.link == item.link && it.address == item.address }
    val merged = item.copy(paired = item.paired || old?.paired == true)
    return if (old == null) list + merged else list.map { if (it === old) merged else it }
}

fun isSameDevice(found: Nearby, host: String, bluetoothAddress: String): Boolean = when (found.link) {
    Link.BLUETOOTH -> bluetoothAddress.equals(found.address, ignoreCase = true)
    Link.WIFI -> host.equals(found.address, ignoreCase = true) ||
        Regex("\\(([^)]+)\\)").find(found.name)?.let { host.equals("${it.groupValues[1]}.local", ignoreCase = true) } == true
}
