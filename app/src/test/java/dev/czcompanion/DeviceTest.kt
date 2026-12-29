package dev.czcompanion

import dev.czcompanion.core.*
import dev.czcompanion.ssh.*
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/** Runs against the throwaway device started by tests/test-device.sh. Skipped without it. */
class DeviceTest {
    private val address = System.getenv("CZ_TEST_SSH")
    private val creds = Credentials("cztest", "cz-test-pass", null)

    @Before fun requireDevice() = assumeTrue(address != null)

    private fun host() = address!!.substringBefore(':')
    private fun port() = address!!.substringAfter(':').toInt()

    private suspend fun pin(): String = try {
        JschSession.connect(host(), port(), creds, null).close()
        error("an unknown host key was accepted")
    } catch (e: HostKeyException) {
        assertFalse(e.changed)
        e.fingerprint
    }

    private fun device(block: suspend (JschSession) -> Unit) = runBlocking {
        JschSession.connect(host(), port(), creds, pin()).use { block(it) }
    }

    private fun local(vararg cmd: String, dir: File? = null): String {
        val p = ProcessBuilder(*cmd).directory(dir).redirectErrorStream(true).start()
        val out = p.inputStream.readBytes().decodeToString()
        check(p.waitFor() == 0) { "${cmd.joinToString(" ")}: $out" }
        return out
    }

    @Test fun changedHostKeyIsRefused() = runBlocking {
        try {
            JschSession.connect(host(), port(), creds, "SHA256:nope")
            fail()
        } catch (e: HostKeyException) {
            assertTrue(e.changed)
        }
    }

    @Test fun ed25519KeyLogin() = runBlocking {
        JschSession.useBouncyCastle()
        val key = File(System.getenv("CZ_TEST_KEY")).readText()
        JschSession.connect(host(), port(), Credentials("cztest", null, key), pin()).use {
            assertEquals("cztest", it.exec("whoami").stdout.trim())
        }
    }

    @Test fun statsAndFiles() = device { ssh ->
        val stats = ssh.stats()
        assertTrue(stats.diskTotal > 0 && stats.memTotal > 0 && stats.kernel.isNotEmpty())
        val dir = ssh.home() + "/t ' [1]*"
        ssh.exec("rm -rf ${shq(dir)}")
        ssh.makeDir(dir)
        ssh.upload(ByteArrayInputStream("hi".toByteArray()), "$dir/a ?.txt")
        assertEquals(listOf("a ?.txt"), ssh.list(dir).map { it.name })
        val out = ByteArrayOutputStream()
        ssh.download("$dir/a ?.txt", out)
        assertEquals("hi", out.toString())
        ssh.delete("$dir/a ?.txt", false)
        ssh.delete(dir, true)
    }

    @Test fun sudoRunsScriptsAndRejectsWrongPassword() = device { ssh ->
        assertEquals("root", Sudo(ssh, "cz-test-pass").script("whoami\n").stdout.trim())
        assertThrows(SudoException::class.java) { runBlocking { Sudo(ssh, "wrong").script("touch /tmp/czsshd/should-not-exist\n") } }
        assertFalse(File("/tmp/czsshd/should-not-exist").exists())
    }

    @Test fun jobSurvivesDisconnectAndBlocksSecondJob() = runBlocking {
        val key = pin()
        val dir = "/tmp/czsshd/job"
        File(dir).deleteRecursively()
        JschSession.connect(host(), port(), creds, key).use { ssh ->
            val jobs = JobRunner(ssh, Sudo(ssh, "cz-test-pass"), dir)
            jobs.start("echo begin; sleep 3; echo \"done 'quoted'\"")
            assertThrows(JobBusyException::class.java) { runBlocking { jobs.start("echo second") } }
        }
        JschSession.connect(host(), port(), creds, key).use { ssh ->
            val updates = JobRunner(ssh, Sudo(ssh, "cz-test-pass"), dir).follow(200).toList()
            assertEquals(JobState.DONE, updates.last().state)
            assertEquals(0, updates.last().exitCode)
            assertEquals("begin\ndone 'quoted'\n", updates.joinToString("") { it.newLog })
        }
    }

    private fun deb(dir: File, name: String, depends: String = "") {
        val root = File(dir, name)
        File(root, "DEBIAN").mkdirs()
        File(root, "DEBIAN/control").writeText(
            "Package: $name\nVersion: 1.0\nArchitecture: all\nMaintainer: t\nInstalled-Size: 64\n" +
                (if (depends.isEmpty()) "" else "Depends: $depends\n") + "Description: test\n",
        )
        local("dpkg-deb", "-b", root.path, "${dir.path}/$name.deb")
    }

    private suspend fun runJob(jobs: JobRunner, body: String): Pair<Int?, String> {
        jobs.start(body)
        val all = jobs.follow(200).toList()
        return all.last().exitCode to all.joinToString("") { it.newLog }
    }

    @Test fun installsASideloadedDebAndRefusesUnapprovedRemovals() = device { ssh ->
        val dir = File("/tmp/czsshd/debs").apply { deleteRecursively(); mkdirs() }
        dir.setReadable(true, false); dir.setExecutable(true, false)
        deb(dir, "zz-czlib")
        deb(dir, "zz-czapp", "zz-czlib")
        local("sh", "-c", "dpkg -r zz-czapp zz-czlib >/dev/null 2>&1; true")
        val jobs = JobRunner(ssh, Sudo(ssh, "cz-test-pass"), "/tmp/czsshd/job2")

        val install = ssh.plan(Request(debPaths = listOf("$dir/zz-czlib.deb", "$dir/zz-czapp.deb")))
        assertEquals(setOf("zz-czlib", "zz-czapp"), install.installs.map { it.name }.toSet())
        val (code, log) = runJob(jobs, installBody(install))
        assertEquals(log, 0, code)
        assertTrue("zz-czapp" in ssh.installedPackages())
        assertFalse("sideloaded files are cleaned up", File("$dir/zz-czapp.deb").exists())

        val remove = ssh.plan(Request(remove = listOf("zz-czlib")))
        assertEquals(listOf("zz-czapp"), remove.extraRemovals)
        // A plan the user did not fully approve must not remove the extra package.
        val (refused, refusedLog) = runJob(jobs, installBody(remove.copy(removals = remove.removals.filter { it.name == "zz-czlib" })))
        assertEquals(refusedLog, 4, refused)
        assertTrue("zz-czapp" in ssh.installedPackages())
        val (ok, okLog) = runJob(jobs, installBody(remove))
        assertEquals(okLog, 0, ok)
        assertFalse("zz-czapp" in ssh.installedPackages())
    }

    @Test fun screenHelperStreamsFramesAndTypes() = device { ssh ->
        val script = File("src/main/assets/screen.py").readText()
        val fb = File("/tmp/czsshd/fb")
        val kbd = File("/tmp/czsshd/kbd")
        // 4x2 RGB565 with a 10-byte stride: red, green, blue, white, then black.
        val px = byteArrayOf(0, 0xF8.toByte(), 0xE0.toByte(), 0x07, 0x1F, 0, -1, -1, 9, 9)
        fb.writeBytes(px + ByteArray(10))
        kbd.writeBytes(ByteArray(0))
        fb.setReadable(true, false); kbd.setWritable(true, false)
        val process = Sudo(ssh, "cz-test-pass").start("python3 -u -c ${shq(script)} --fb $fb --keyboard $kbd --geometry 4x2x16x10")
        process.use {
            val screen = ScreenStream(it.input)
            assertEquals(ScreenInfo(4, 2, 16, false), screen.info)
            val frame = screen.nextFrame()
            assertArrayEquals(intArrayOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt(), -1), frame.copyOfRange(0, 4))
            it.output.write(Keys.type("a").toByteArray())
            it.output.flush()
            Thread.sleep(500)
        }
        assertEquals("two key events, each followed by a sync", 96L, kbd.length())
    }
}
