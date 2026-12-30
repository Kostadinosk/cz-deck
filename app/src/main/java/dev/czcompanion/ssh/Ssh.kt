package dev.czcompanion.ssh

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpProgressMonitor
import com.jcraft.jsch.SocketFactory
import com.jcraft.jsch.UserInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.runInterruptible
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Base64

data class ExecResult(val exit: Int, val stdout: String, val stderr: String)

data class RemoteFile(val name: String, val isDir: Boolean, val size: Long, val modifiedSeconds: Long)

/** A running remote command with live pipes. */
interface RemoteProcess : Closeable {
    val input: InputStream
    val output: OutputStream
}

interface SshSession : Closeable {
    val isAlive: Boolean
    suspend fun exec(command: String, stdin: ByteArray? = null): ExecResult
    /** [stdin] is written before returning; the pipe stays open afterwards. */
    suspend fun start(command: String, stdin: ByteArray? = null): RemoteProcess
    suspend fun list(path: String): List<RemoteFile>
    suspend fun stat(path: String): RemoteFile
    /** Appends [path] from byte [offset] to [sink]. [onProgress] gets the total bytes held so far. */
    suspend fun download(path: String, sink: OutputStream, offset: Long = 0, onProgress: (Long) -> Unit = {})
    /** With [resume], the bytes [path] already holds are skipped in [source]. */
    suspend fun upload(source: InputStream, path: String, resume: Boolean = false, onProgress: (Long) -> Unit = {})
    suspend fun makeDir(path: String)
    suspend fun delete(path: String, isDir: Boolean)
    suspend fun home(): String
}

class Credentials(val user: String, val password: String?, val privateKey: String?, val passphrase: String? = null)

/** The server's key is unknown ([changed] false) or differs from the pinned one ([changed] true). */
class HostKeyException(val fingerprint: String, val changed: Boolean) :
    Exception(if (changed) "The device's host key has changed" else "Unknown device host key")

fun fingerprint(key: ByteArray): String =
    "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(key))

private class PinnedKey(private val pinned: String?) : HostKeyRepository {
    var seen: String? = null
    override fun check(host: String, key: ByteArray): Int {
        val fp = fingerprint(key)
        seen = fp
        return when (pinned) {
            null -> HostKeyRepository.NOT_INCLUDED
            fp -> HostKeyRepository.OK
            else -> HostKeyRepository.CHANGED
        }
    }
    override fun add(hostkey: HostKey?, ui: UserInfo?) = Unit
    override fun remove(host: String?, type: String?) = Unit
    override fun remove(host: String?, type: String?, key: ByteArray?) = Unit
    override fun getKnownHostsRepositoryID() = "pinned"
    override fun getHostKey(): Array<HostKey> = emptyArray()
    override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
}

class JschSession private constructor(private val session: Session) : SshSession {
    companion object {
        /** Android lacks the newer JDK curve classes, so use the Bouncy Castle implementations. */
        fun useBouncyCastle() {
            JSch.setConfig("xdh", "com.jcraft.jsch.bc.XDH")
            JSch.setConfig("ssh-ed25519", "com.jcraft.jsch.bc.SignatureEd25519")
            JSch.setConfig("ssh-ed448", "com.jcraft.jsch.bc.SignatureEd448")
            JSch.setConfig("keypairgen.eddsa", "com.jcraft.jsch.bc.KeyPairGenEdDSA")
        }

        suspend fun connect(
            host: String,
            port: Int,
            credentials: Credentials,
            pinnedFingerprint: String?,
            socketFactory: SocketFactory? = null,
            timeoutMillis: Int = 15_000,
        ): JschSession = runInterruptible(Dispatchers.IO) {
            val jsch = JSch()
            val repo = PinnedKey(pinnedFingerprint)
            jsch.hostKeyRepository = repo
            credentials.privateKey?.takeIf { it.isNotBlank() }?.let {
                jsch.addIdentity("device", it.trim().plus("\n").toByteArray(), null, credentials.passphrase?.toByteArray())
            }
            val session = jsch.getSession(credentials.user, host, port)
            credentials.password?.takeIf { it.isNotEmpty() }?.let { session.setPassword(it) }
            session.setConfig("StrictHostKeyChecking", "yes")
            session.setConfig("PreferredAuthentications", "publickey,password")
            session.setConfig("MaxAuthTries", "2")
            session.serverAliveInterval = 15_000
            // The default of one missed reply drops slow Bluetooth links during large transfers.
            session.serverAliveCountMax = 8
            socketFactory?.let { session.setSocketFactory(it) }
            try {
                session.connect(timeoutMillis)
            } catch (e: JSchException) {
                session.disconnect()
                val seen = repo.seen
                if (seen != null && seen != pinnedFingerprint) throw HostKeyException(seen, pinnedFingerprint != null)
                throw e
            }
            JschSession(session)
        }
    }

    override val isAlive get() = session.isConnected

    override suspend fun exec(command: String, stdin: ByteArray?): ExecResult = runInterruptible(Dispatchers.IO) {
        val channel = session.openChannel("exec") as ChannelExec
        try {
            channel.setCommand(command)
            val err = ByteArrayOutputStream()
            channel.setErrStream(err)
            val out = channel.inputStream
            val input = channel.outputStream
            channel.connect(15_000)
            stdin?.let { input.write(it) }
            input.close()
            val stdout = out.readBytes()
            while (!channel.isClosed) Thread.sleep(10)
            ExecResult(channel.exitStatus, stdout.decodeToString(), err.toByteArray().decodeToString())
        } finally {
            channel.disconnect()
        }
    }

    override suspend fun start(command: String, stdin: ByteArray?): RemoteProcess = runInterruptible(Dispatchers.IO) {
        val channel = session.openChannel("exec") as ChannelExec
        channel.setCommand(command)
        val out = channel.inputStream
        val input = channel.outputStream
        channel.connect(15_000)
        stdin?.let {
            input.write(it)
            input.flush()
        }
        object : RemoteProcess {
            override val input = out
            override val output = input
            override fun close() = channel.disconnect()
        }
    }

    private suspend fun <T> sftp(block: (ChannelSftp) -> T): T = runInterruptible(Dispatchers.IO) {
        val channel = session.openChannel("sftp") as ChannelSftp
        try {
            channel.connect(15_000)
            block(channel)
        } finally {
            channel.disconnect()
        }
    }

    override suspend fun list(path: String): List<RemoteFile> = sftp { c ->
        c.cd(path)
        c.ls(".").filter { it.filename != "." && it.filename != ".." }.map {
            val dir = it.attrs.isDir || (it.attrs.isLink && runCatching { c.stat(it.filename).isDir }.getOrDefault(false))
            RemoteFile(it.filename, dir, it.attrs.size, it.attrs.mTime.toLong())
        }.sortedWith(compareByDescending<RemoteFile> { it.isDir }.thenBy { it.name.lowercase() })
    }

    // Names are passed through SFTP's glob matcher, so escape its metacharacters.
    private fun literal(path: String) = path.replace("\\", "\\\\").replace("*", "\\*").replace("?", "\\?")

    override suspend fun stat(path: String): RemoteFile = sftp {
        val a = it.stat(literal(path))
        RemoteFile(path.substringAfterLast('/'), a.isDir, a.size, a.mTime.toLong())
    }

    override suspend fun download(path: String, sink: OutputStream, offset: Long, onProgress: (Long) -> Unit) {
        val job = currentCoroutineContext().job
        try {
            sftp { channel ->
                var done = offset
                val monitor = object : SftpProgressMonitor {
                    override fun init(op: Int, src: String?, dest: String?, max: Long) = Unit
                    override fun count(count: Long): Boolean {
                        done += count
                        onProgress(done)
                        return job.isActive // false stops the transfer
                    }
                    override fun end() = Unit
                }
                channel.get(literal(path), sink, monitor, ChannelSftp.RESUME, offset)
            }
        } catch (e: Exception) {
            job.ensureActive() // Interrupting a cancelled transfer surfaces as an I/O error.
            throw e
        }
        job.ensureActive()
    }
    override suspend fun upload(source: InputStream, path: String, resume: Boolean, onProgress: (Long) -> Unit) {
        val job = currentCoroutineContext().job
        try {
            sftp { channel ->
                var done = 0L
                val monitor = object : SftpProgressMonitor {
                    override fun init(op: Int, src: String?, dest: String?, max: Long) = Unit
                    override fun count(count: Long): Boolean {
                        done += count
                        onProgress(done)
                        return job.isActive
                    }
                    override fun end() = Unit
                }
                channel.put(source, literal(path), monitor, if (resume) ChannelSftp.RESUME else ChannelSftp.OVERWRITE)
            }
        } catch (e: Exception) {
            job.ensureActive()
            throw e
        }
        job.ensureActive()
    }
    override suspend fun makeDir(path: String) = sftp { it.mkdir(path) }
    override suspend fun delete(path: String, isDir: Boolean) = sftp { if (isDir) it.rmdir(literal(path)) else it.rm(literal(path)) }
    override suspend fun home(): String = sftp { it.home }
    override fun close() = session.disconnect()
}
