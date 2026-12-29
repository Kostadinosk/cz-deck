package dev.czcompanion

import dev.czcompanion.core.*
import dev.czcompanion.ssh.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.toList
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.Random

/** Cut-off package downloads, against the throwaway device from tests/test-device.sh. */
class InstallResumeTest {
    private val address = System.getenv("CZ_TEST_SSH")
    private val creds = Credentials("cztest", "cz-test-pass", null)
    private val work = File("/tmp/czsshd/aptresume")

    @Before fun setUp() {
        assumeTrue(address != null)
        work.deleteRecursively()
        work.mkdirs()
        work.setReadable(true, false)
        work.setExecutable(true, false)
    }

    private suspend fun connect(): JschSession {
        val (host, port) = address!!.split(':')
        val key = try {
            JschSession.connect(host, port.toInt(), creds, null).close()
            error("unknown key accepted")
        } catch (e: HostKeyException) {
            e.fingerprint
        }
        return JschSession.connect(host, port.toInt(), creds, key)
    }

    // Package downloads on the device itself

    private fun flakyRepo(cuts: Int): Triple<Process, File, String> {
        val repo = File(work, "repo").apply { mkdirs() }
        val root = File(work, "pkg")
        File(root, "DEBIAN").mkdirs()
        File(root, "usr/share/zz-czbig").mkdirs()
        File(root, "usr/share/zz-czbig/data").writeBytes(ByteArray(400_000).also { Random(3).nextBytes(it) })
        File(root, "DEBIAN/control").writeText("Package: zz-czbig\nVersion: 1.0\nArchitecture: all\nMaintainer: t\nInstalled-Size: 400\nDescription: test\n")
        sh("dpkg -r zz-czbig >/dev/null 2>&1; apt-get clean; rm -f /var/cache/apt/archives/partial/zz-czbig*")
        sh("dpkg-deb -b ${root.path} ${repo.path}/zz-czbig.deb >/dev/null")
        val deb = File(repo, "zz-czbig.deb")
        val sha = sh("sha256sum ${deb.path}").substringBefore(' ')
        File(repo, "Packages").writeText(File(root, "DEBIAN/control").readText() + "Filename: ./zz-czbig.deb\nSize: ${deb.length()}\nSHA256: $sha\n\n")
        val log = File(work, "requests.log")
        val server = ProcessBuilder("python3", "-I", File("../tests/flaky-repo.py").canonicalPath, repo.path, cuts.toString(), log.path).start()
        val port = server.inputStream.bufferedReader().readLine()
        sh("echo 'deb [trusted=yes] http://127.0.0.1:$port ./' > $LIST")
        sh("apt-get update -o Dir::Etc::sourcelist=$LIST -o Dir::Etc::sourceparts=- -o APT::Get::List-Cleanup=0")
        return Triple(server, log, port)
    }

    private fun sh(command: String): String {
        val p = ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
        val out = p.inputStream.readBytes().decodeToString()
        p.waitFor()
        return out
    }

    private fun withRepo(cuts: Int, block: suspend (JschSession, JobRunner, File) -> Unit) {
        val (server, log, _) = flakyRepo(cuts)
        try {
            runBlocking { connect().use { block(it, JobRunner(it, Sudo(it, "cz-test-pass"), "/tmp/czsshd/job3"), log) } }
        } finally {
            server.destroy()
            sh("dpkg -r zz-czbig; rm -f $LIST /var/cache/apt/archives/zz-czbig* /var/cache/apt/archives/partial/zz-czbig*; apt-get update")
        }
    }

    private suspend fun run(jobs: JobRunner, body: String): Pair<Int?, String> {
        jobs.start(body)
        val all = jobs.follow(200).toList()
        return all.last().exitCode to all.joinToString("") { it.newLog }
    }

    @Test fun installResumesAPackageDownloadThatIsCutOff() = withRepo(cuts = 1) { ssh, jobs, log ->
        val (code, out) = run(jobs, installBody(ssh.plan(Request(install = listOf("zz-czbig")))))
        assertEquals(out, 0, code)
        val starts = log.readLines().map(String::toLong)
        assertEquals("first request is from the beginning", 0L, starts.first())
        assertTrue("retried with a range: $starts", starts.size > 1 && starts[1] > 0)
    }

    @Test fun aFailedInstallContinuesWhereItStoppedNextTime() = withRepo(cuts = 30) { ssh, jobs, log ->
        val body = installBody(ssh.plan(Request(install = listOf("zz-czbig"))))
        val (code, out) = run(jobs, body)
        assertNotEquals(out, 0, code)
        val before = log.readLines().size
        run(jobs, body)
        assertTrue("second run resumed", log.readLines()[before].toLong() > 0)
    }

    private companion object {
        const val LIST = "/etc/apt/sources.list.d/zz-resumetest.list"
    }
}
