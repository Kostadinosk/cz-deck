package dev.czcompanion

import dev.czcompanion.core.*
import org.junit.Assert.*
import org.junit.Test

class NearbyTest {
    private fun wifi(name: String, host: String) = Nearby(name, host, Link.WIFI)
    private fun bt(name: String, mac: String, paired: Boolean = false) = Nearby(name, mac, Link.BLUETOOTH, paired = paired)

    @Test fun repeatsAreMerged() {
        var list = emptyList<Nearby>()
        list = addNearby(list, wifi("Cardputer Zero (cz)", "192.168.1.5"))
        list = addNearby(list, wifi("Cardputer Zero (cz)", "192.168.1.5"))
        list = addNearby(list, bt("cardputerzero", "AA:BB", paired = false))
        list = addNearby(list, bt("cardputerzero", "AA:BB", paired = true))
        assertEquals(listOf("192.168.1.5", "AA:BB"), list.map { it.address })
        assertTrue(list[1].paired)
    }

    @Test fun onlyCardputersAreOffered() {
        assertTrue(isCardputer("Cardputer Zero (workbench)"))
        assertTrue(isCardputer("cardputerzero"))
        assertTrue(isCardputer("workbench", listOf("7A1C3B52-9F0E-4D6A-8B2E-5C0D1E2F3A4B")))
        assertFalse(isCardputer("raspberrypi"))
        assertFalse(isCardputer("nas"))
        assertFalse(isCardputer("WH-1000XM5", listOf("0000110b-0000-1000-8000-00805f9b34fb")))
    }

    @Test fun aSavedDeviceIsRecognisedByAddressOrHostName() {
        val found = wifi("Cardputer Zero (cz)", "192.168.1.5")
        assertTrue(isSameDevice(found, "192.168.1.5", ""))
        assertTrue(isSameDevice(found, "CZ.local", ""))
        assertFalse(isSameDevice(found, "other.local", ""))
        assertTrue(isSameDevice(bt("x", "AA:BB"), "", "aa:bb"))
        assertFalse(isSameDevice(bt("x", "AA:BB"), "AA:BB", ""))
    }
}
