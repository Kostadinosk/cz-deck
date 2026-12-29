package dev.czcompanion

import dev.czcompanion.core.*
import org.junit.Assert.*
import org.junit.Test

class NearbyTest {
    private fun wifi(name: String, host: String) = Nearby(name, host, Link.WIFI)
    private fun bt(name: String, mac: String, paired: Boolean = false) = Nearby(name, mac, Link.BLUETOOTH, paired = paired)

    @Test fun cardputersComeFirstAndRepeatsAreMerged() {
        var list = emptyList<Nearby>()
        list = addNearby(list, wifi("nas", "192.168.1.9"))
        list = addNearby(list, wifi("Cardputer Zero (cz)", "192.168.1.5"))
        list = addNearby(list, wifi("Cardputer Zero (cz)", "192.168.1.5"))
        list = addNearby(list, bt("cardputerzero", "AA:BB", paired = false))
        list = addNearby(list, bt("cardputerzero", "AA:BB", paired = true))
        assertEquals(listOf("192.168.1.5", "AA:BB", "192.168.1.9"), list.map { it.address })
        assertTrue(list[1].paired)
    }

    @Test fun headphonesAndPhonesAreNotOffered() {
        val computer = 0x0100; val phone = 0x0200; val audio = 0x0400; val uncategorized = 0x1F00
        assertTrue(mightBeCardputer("raspberrypi", computer))
        assertTrue(mightBeCardputer("unknown box", uncategorized))
        assertTrue(mightBeCardputer("My Cardputer", audio))
        assertFalse(mightBeCardputer("WH-1000XM5", audio))
        assertFalse(mightBeCardputer("Pixel 9", phone))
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
