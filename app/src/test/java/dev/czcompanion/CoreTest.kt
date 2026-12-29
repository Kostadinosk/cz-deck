package dev.czcompanion

import dev.czcompanion.core.*
import org.junit.Assert.*
import org.junit.Test

class CoreTest {
    private val apps = parseRegistry(javaClass.getResource("/registry.json")!!.readText())

    @Test fun parsesRealSchemaAndExcludesUnapprovedAndHostileNames() {
        assertEquals(3, apps.size)
        val doom = apps.single { it.name == "0freedoom" }
        assertEquals("Freedoom Zero", doom.title)
        assertEquals("DOOM", doom.shareCode)
        assertEquals(11132776, doom.downloadBytes)
    }

    @Test(expected = IllegalArgumentException::class) fun emptyCatalogIsAnError() {
        parseRegistry("""{"schema_version":2,"apps":[]}""")
    }

    @Test(expected = IllegalArgumentException::class) fun newSchemaIsAnError() {
        parseRegistry("""{"schema_version":3,"apps":[]}""")
    }

    @Test fun stateFilterAndShareCodeSearch() {
        val installed = mapOf("0freedoom" to InstalledPackage("0.1.0", 10))
        assertEquals(AppState.UPDATE, stateOf(apps.single { it.name == "0freedoom" }, installed))
        assertEquals(listOf("0freedoom"), filterApps(apps, installed, "doom", StateFilter.UPDATE, null).map { it.name })
        assertEquals(2, filterApps(apps, installed, "", StateFilter.AVAILABLE, null).size)
    }

    @Test fun profileRoundTrip() {
        val text = exportProfile(apps, mapOf("0freedoom" to InstalledPackage("1", 1), "bash" to InstalledPackage("5", 1)))
        assertEquals(listOf("0freedoom"), parseProfile(text))
        assertEquals(listOf("a", "b"), parseProfile("# x\na # y\n\n b\na\n"))
    }

    @Test fun versionOrderMatchesDpkg() {
        val v = listOf("1.0", "1.0~rc1", "1.0-1", "1.0-2", "1.0.1", "1:0.9", "2.0", "1.10", "1.9", "1.0+b1", "1.0a", "0001.0", "1.2.3-4ubuntu1", "20260101", "1.0-1~deb13u1")
        assumeDpkg()
        for (a in v) for (b in v) {
            fun dpkg(op: String) = ProcessBuilder("dpkg", "--compare-versions", a, op, b).start().waitFor() == 0
            val expected = if (dpkg("lt")) -1 else if (dpkg("gt")) 1 else 0
            assertEquals("$a vs $b", expected, DebVersion.compare(a, b).coerceIn(-1, 1))
        }
    }

    private fun assumeDpkg() = org.junit.Assume.assumeTrue(java.io.File("/usr/bin/dpkg").exists())

    @Test fun simulationSizesAndExtraRemovals() {
        val sim = parseSimulation(
            "Inst libx (2.0 Debian:13 [arm64])\nInst app [1.0] (1.1 local [arm64])\nRemv old [3.0]\nRemv dep [1]\nConf app (1.1)\n",
        )
        val sizes = parseShow(
            "Package: libx\nVersion: 2.0\nInstalled-Size: 2048\nSize: 1000\n\nPackage: app\nVersion: 1.1\nSize: 1048576\nDescription: a\n Size: 5\n",
        )
        val installed = mapOf("app" to InstalledPackage("1.0", 1024), "old" to InstalledPackage("3.0", 100), "dep" to InstalledPackage("1", 0))
        val plan = buildPlan(Request(install = listOf("app"), remove = listOf("old")), sim, sizes, installed, 600L * 1024 * 1024)
        assertEquals(listOf("dep"), plan.extraRemovals)
        assertEquals(1000L + 1048576L, plan.downloadBytes)
        assertEquals((2048L + (3072 - 1024) - 100) * 1024, plan.netBytes)
        assertFalse(plan.lowSpace)
        assertTrue(plan.copy(freeBytes = 500L * 1024 * 1024).lowSpace)
    }

    @Test fun hostileNamesNeverReachApt() {
        for (bad in listOf("-o=APT::x=1", "a;reboot", "../x", "A", "a b")) {
            assertThrows(IllegalArgumentException::class.java) { simulateCommand(Request(install = listOf(bad))) }
        }
    }

    @Test fun statsParseAndMissingBattery() {
        val s = parseStats("host=cz\ndisk_free=100\ntemp=45123\nip=10.0.0.2 \n")
        assertEquals("cz", s.host)
        assertNull(s.battery)
        assertEquals(45.123, s.temperatureC!!, 0.001)
    }

    @Test fun typing() {
        assertEquals("K 30 1\nK 30 0\nK 42 1\nK 30 1\nK 30 0\nK 42 0\n", Keys.type("aA"))
        assertEquals("K 42 1\nK 2 1\nK 2 0\nK 42 0\n", Keys.type("!"))
        assertThrows(IllegalArgumentException::class.java) { Keys.type("ok é") }
    }
}
