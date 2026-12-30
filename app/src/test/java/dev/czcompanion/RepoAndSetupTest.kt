package dev.czcompanion

import dev.czcompanion.core.*
import org.junit.Assert.*
import org.junit.Test

class RepoAndSetupTest {
    private val lab = Repo("mylab", "https://apt.example.org/cz", key = "https://apt.example.org/key.asc")

    @Test fun readsTheRepositoryListBatchStoreSaves() {
        val saved = """[{"name":"mylab","url":"https://apt.example.org/cz","suite":"stable","component":"main","key":"-----BEGIN PGP PUBLIC KEY BLOCK-----\nx","trusted":false}]"""
        assertEquals(listOf("mylab"), parseRepos(saved).map { it.name })
        assertFalse(parseRepos(saved)[0].trusted)
        assertEquals(emptyList<Repo>(), parseRepos(""))
        assertEquals(emptyList<Repo>(), parseRepos("not json"))
    }

    @Test fun namesAptIndexFilesLikeAptDoes() {
        assertEquals("apt.example.org_cz_dists_stable_main_", listsPrefix(lab))
        assertEquals("127.0.0.1:8000_a%5fb_dists_stable_main_", listsPrefix(lab.copy(url = "http://127.0.0.1:8000/a_b/")))
    }

    @Test fun buildsAQuotedAddCommand() {
        assertEquals("--add-repo 'mylab' 'https://apt.example.org/cz' --suite 'stable' --component 'main' --key 'https://apt.example.org/key.asc'", addRepoArgs(lab))
        assertTrue(addRepoArgs(lab.copy(key = "", trusted = true)).endsWith("--unsigned"))
        assertThrows(IllegalArgumentException::class.java) { addRepoArgs(lab.copy(key = "")) }
        assertThrows(IllegalArgumentException::class.java) { addRepoArgs(lab.copy(name = "My Lab")) }
        assertThrows(IllegalArgumentException::class.java) { addRepoArgs(lab.copy(url = "http://apt.example.org")) }
    }

    @Test fun turnsAPackageIndexIntoApps() {
        val index = """
            Package: cz-tool
            Version: 1.0
            Size: 1200
            Description: A small tool
             More words.

            Package: cz-tool
            Version: 1.2
            Size: 1300
            Description: A small tool

            Package: Bad Name
            Version: 1
        """.trimIndent()
        val apps = parsePackages(index, "mylab")
        assertEquals(listOf("cz-tool"), apps.map { it.name })
        assertEquals("1.2", apps[0].version)
        assertEquals("mylab", apps[0].repo)
        assertEquals(1300, apps[0].downloadBytes)
        assertEquals("A small tool", apps[0].summary)
    }

    @Test fun theStoreWinsOverARepositoryWithTheSameName() {
        val store = parsePackages("Package: aa\nVersion: 1\n", "")
        val extra = parsePackages("Package: aa\nVersion: 9\n\nPackage: bb\nVersion: 1\n", "mylab")
        assertEquals(listOf("aa" to "", "bb" to "mylab"), mergeApps(store, extra).map { it.name to it.repo })
    }

    @Test fun setupFileRoundTripsAndNeverSubstitutesTheSource() {
        val apps = mergeApps(parsePackages("Package: aa\nVersion: 1\n", ""), parsePackages("Package: bb\nVersion: 1\n", "mylab"))
        val text = exportSetup(apps, mapOf("aa" to InstalledPackage("1", 0), "bb" to InstalledPackage("1", 0), "libc" to InstalledPackage("2", 0)), listOf(lab))
        val setup = parseSetup(text)
        assertEquals(listOf("aa" to "official", "bb" to "mylab"), setup.apps)
        assertEquals(listOf(lab), setup.repos)
        val (found, missing) = matchSetup(setup, parsePackages("Package: aa\nVersion: 1\n\nPackage: bb\nVersion: 1\n", "other"))
        assertEquals(emptyList<String>(), found)
        assertEquals(listOf("aa", "bb"), missing)
        assertEquals(listOf("aa", "bb"), matchSetup(setup, apps).first)
    }

    @Test fun plainAppListsStillWork() {
        assertEquals(listOf("aa" to "", "bb" to ""), parseSetup("# list\naa\nbb\n").apps)
    }

    @Test fun updatesAreAppsWithANewerStoreVersion() {
        val apps = parsePackages("Package: aa\nVersion: 2\n\nPackage: bb\nVersion: 1\n\nPackage: cc\nVersion: 1\n", "")
        assertEquals(listOf("aa"), updatesFor(apps, mapOf("aa" to "1", "bb" to "1")))
    }
}
