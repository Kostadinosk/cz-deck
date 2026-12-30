package dev.czcompanion

import dev.czcompanion.ssh.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

/** Runs against the throwaway device from tests/test-device.sh. */
class TransferTest {
    private fun <T> onDevice(block: suspend (JschSession, String) -> T) = runBlocking {
        val at = System.getenv("CZ_TEST_SSH")
        assumeTrue(at != null)
        val (host, port) = at!!.split(':')
        val key = File(System.getenv("CZ_TEST_KEY")!!).readText()
        val creds = Credentials("cztest", null, key)
        val print = try {
            JschSession.connect(host, port.toInt(), creds, null).close(); ""
        } catch (e: HostKeyException) { e.fingerprint }
        val ssh = JschSession.connect(host, port.toInt(), creds, print)
        val dir = ssh.exec("mktemp -d").stdout.trim()
        try { block(ssh, dir) } finally { ssh.exec("rm -rf -- '$dir'"); ssh.close() }
    }

    private val data = ByteArray(300_000) { (it * 31 % 251).toByte() }
    private fun source(bytes: ByteArray = data) = LocalFile("blob", bytes.size.toLong()) { bytes.inputStream() }
    private suspend fun JschSession.read(path: String) = ByteArrayOutputStream().also { download(path, it) }.toByteArray()

    @Test fun anUploadContinuesFromWhatArrivedBefore() = onDevice { ssh, dir ->
        val part = "$dir/" + partName("blob", data.size.toLong())
        ssh.upload(data.copyOf(100_000).inputStream(), part)
        val seen = mutableListOf<Long>()
        ssh.resumeUpload(source(), "$dir/blob") { seen += it }
        assertEquals(100_000L, seen.first())
        assertEquals(data.size.toLong(), seen.last())
        assertArrayEquals(data, ssh.read("$dir/blob"))
        assertEquals(listOf("blob"), ssh.list(dir).map { it.name })
    }

    @Test fun aPartThatDoesNotMatchIsThrownAway() = onDevice { ssh, dir ->
        val part = "$dir/" + partName("blob", data.size.toLong())
        ssh.upload(ByteArray(1000).inputStream(), part)
        assertThrows(IllegalStateException::class.java) { runBlocking { ssh.resumeUpload(source(), "$dir/blob") {} } }
        assertEquals(emptyList<String>(), ssh.list(dir).map { it.name })
    }

    @Test fun foldersGoUpAndComeDownWhole() = onDevice { ssh, dir ->
        val tree = LocalDir("top", listOf(source(), LocalDir("sub", listOf(LocalFile("a b.txt", 2) { "hi".byteInputStream() }))))
        ssh.uploadTree(tree, dir) { _, _ -> }
        assertArrayEquals(data, ssh.read("$dir/top/blob"))
        val got = mutableMapOf<String, ByteArrayOutputStream>()
        ssh.downloadTree("$dir/top", { path -> ByteArrayOutputStream().also { got[path] = it } }) { _, _ -> }
        assertEquals(setOf("blob", "sub/a b.txt"), got.keys)
        assertEquals("hi", got["sub/a b.txt"].toString())
    }
}
