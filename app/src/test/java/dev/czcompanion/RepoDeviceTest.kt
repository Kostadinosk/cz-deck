package dev.czcompanion

import dev.czcompanion.core.*
import dev.czcompanion.ssh.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Against the throwaway device with cz-batch-store installed. CZ_TEST_REPO is the URL of a
 * local unsigned repository holding the package "czdeck-demo".
 */
class RepoDeviceTest {
    @Test fun addListAndRemoveARepository() = runBlocking {
        val at = System.getenv("CZ_TEST_SSH")
        val url = System.getenv("CZ_TEST_REPO")
        assumeTrue(at != null && url != null)
        val (host, port) = at!!.split(':')
        val creds = Credentials("cztest", "cz-test-pass", null)
        val print = try {
            JschSession.connect(host, port.toInt(), creds, null).close(); ""
        } catch (e: HostKeyException) { e.fingerprint }
        JschSession.connect(host, port.toInt(), creds, print).use { ssh ->
            val sudo = Sudo(ssh, "cz-test-pass")
            assertTrue(ssh.hasBatchStore())
            sudo.addRepo(ssh, Repo("lab", url, trusted = true))
            try {
                val repos = ssh.readRepos()
                assertEquals(listOf("lab"), repos.map { it.name })
                assertEquals(listOf("czdeck-demo" to "lab"), ssh.repoApps(repos).map { it.name to it.repo })
                // The user still owns their settings after root has written them.
                assertEquals("cztest", ssh.exec("stat -c %U \"\$HOME/.config/cz-batch-store/repos.json\"").stdout.trim())
            } finally {
                sudo.removeRepo(ssh, "lab")
            }
            assertEquals(emptyList<Repo>(), ssh.readRepos())
        }
    }
}
