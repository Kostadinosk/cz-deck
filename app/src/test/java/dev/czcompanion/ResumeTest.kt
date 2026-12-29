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

/** Interrupted transfers, against the throwaway device from tests/test-device.sh. */
class ResumeTest {
    private val address = System.getenv("CZ_TEST_SSH")
    private val creds = Credentials("cztest", "cz-test-pass", null)
    private val work = File("/tmp/czsshd/resume")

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

    private fun source(bytes: Int = 4_000_000, seed: Long = 1): File = File(work, "big.bin").apply {
        writeBytes(ByteArray(bytes).also { Random(seed).nextBytes(it) })
        setReadable(true, false)
    }

    private fun store() = DownloadStore(File(work, "phone"))

    private fun download(f: File) = Download("one", "dev", f.path, f.name, f.length(), f.lastModified() / 1000, "content://x")

    /** Downloads until [stopAt] bytes have arrived, then cuts the transfer. */
    private suspend fun interrupt(ssh: SshSession, store: DownloadStore, d: Download, stopAt: Long) = coroutineScope {
        val job = launch(Dispatchers.IO) {
            val self = coroutineContext[Job]!!
            ssh.resumeDownload(store, d) { done, _ -> if (done >= stopAt) self.cancel() }
        }
        job.join()
        assertTrue("the transfer was not cancelled", job.isCancelled)
    }

    @Test fun cancelledDownloadKeepsItsBytesAndResumes() = runBlocking {
        val src = source()
        val store = store()
        connect().use { ssh ->
            interrupt(ssh, store, download(src).also(store::put), 1_000_000)
            val kept = store.part("one").length()
            assertTrue("kept $kept", kept in 1_000_000 until src.length())
            var first = -1L
            val done = ssh.resumeDownload(store, store.all().single()) { n, _ -> if (first < 0) first = n }
            assertTrue("restarted from $first", first >= kept)
            assertArrayEquals(src.readBytes(), done.readBytes())
        }
    }

    @Test fun droppedConnectionResumesOnANewOne() = runBlocking {
        val src = source()
        val store = store()
        store.put(download(src))
        val first = connect()
        val failed = runCatching { first.resumeDownload(store, store.all().single()) { n, _ -> if (n >= 1_000_000) first.close() } }
        assertTrue(failed.isFailure)
        assertTrue(store.part("one").length() in 1 until src.length())
        // A fresh store object stands in for the app having been restarted.
        connect().use { assertArrayEquals(src.readBytes(), it.resumeDownload(store(), store().all().single()) { _, _ -> }.readBytes()) }
    }

    @Test fun changedSourceFileStartsAgain() = runBlocking {
        val store = store()
        connect().use { ssh ->
            interrupt(ssh, store, download(source()).also(store::put), 1_000_000)
            val changed = source(bytes = 3_000_000, seed = 2)
            val done = ssh.resumeDownload(store, store.all().single()) { _, _ -> }
            assertArrayEquals(changed.readBytes(), done.readBytes())
            assertEquals(3_000_000L, store.all().single().size)
        }
    }

    @Test fun damagedPartIsDetectedAndDiscarded() = runBlocking {
        val src = source()
        val store = store()
        connect().use { ssh ->
            interrupt(ssh, store, download(src).also(store::put), 1_000_000)
            val part = store.part("one")
            part.writeBytes(part.readBytes().also { it[10] = (it[10] + 1).toByte() })
            val result = runCatching { ssh.resumeDownload(store, store.all().single()) { _, _ -> } }
            assertTrue(result.exceptionOrNull()?.message.orEmpty(), result.isFailure)
            assertFalse(part.exists())
        }
    }

    @Test fun removingADownloadDeletesItsPart() {
        val store = store()
        store.put(Download("one", "dev", "/a", "a", 1, 1, "content://x"))
        store.part("one").writeText("x")
        store.remove("one")
        assertTrue(store.all().isEmpty())
        assertFalse(store.part("one").exists())
    }
}
