package dev.czcompanion.core

enum class Link { WIFI, BLUETOOTH }

/** Something the automatic search turned up. [address] is an IP address or a Bluetooth MAC. */
data class Nearby(val name: String, val address: String, val link: Link, val port: Int = 22, val paired: Boolean = false)

private fun named(name: String) = name.contains("cardputer", ignoreCase = true)

fun addNearby(list: List<Nearby>, item: Nearby): List<Nearby> {
    val old = list.firstOrNull { it.link == item.link && it.address == item.address }
    val merged = item.copy(paired = item.paired || old?.paired == true)
    val next = if (old == null) list + merged else list.map { if (it === old) merged else it }
    return next.sortedBy { !named(it.name) }
}

/** Bluetooth major device classes: miscellaneous, computer and uncategorised. */
private val PLAUSIBLE_CLASSES = setOf(0x0000, 0x0100, 0x1F00)

fun mightBeCardputer(name: String, majorClass: Int) = named(name) || majorClass in PLAUSIBLE_CLASSES

fun isSameDevice(found: Nearby, host: String, bluetoothAddress: String): Boolean = when (found.link) {
    Link.BLUETOOTH -> bluetoothAddress.equals(found.address, ignoreCase = true)
    Link.WIFI -> host.equals(found.address, ignoreCase = true) ||
        Regex("\\(([^)]+)\\)").find(found.name)?.let { host.equals("${it.groupValues[1]}.local", ignoreCase = true) } == true
}
