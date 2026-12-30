package dev.czcompanion.ssh

import dev.czcompanion.core.shq
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** A file or folder on the phone. */
sealed interface LocalNode { val name: String }
class LocalFile(override val name: String, val size: Long, val open: () -> InputStream) : LocalNode
class LocalDir(override val name: String, val children: List<LocalNode>) : LocalNode

private const val MAX_DEPTH = 20

/** The size is part of the name, so a part is only continued with a file of the same length. */
fun partName(name: String, size: Long) = ".$name.$size.czpart"

private fun safe(name: String) = name.isNotBlank() && name != "." && name != ".." && '/' !in name

private fun sha256(input: InputStream): String {
    val digest = MessageDigest.getInstance("SHA-256")
    input.use {
        val buffer = ByteArray(65536)
        while (true) {
            val n = it.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/**
 * Puts [source] at [target] by way of a partial file next to it, continuing from whatever arrived
 * before, and keeps it only if the device's checksum matches. Cancelling leaves the part behind.
 */
suspend fun SshSession.resumeUpload(source: LocalFile, target: String, onProgress: (Long) -> Unit) {
    val part = target.substringBeforeLast('/') + "/" + partName(target.substringAfterLast('/'), source.size)
    var have = runCatching { stat(part).size }.getOrDefault(0)
    if (have > source.size) {
        delete(part, false)
        have = 0
    }
    onProgress(have)
    if (have < source.size || source.size == 0L) source.open().use { upload(it, part, resume = have > 0) { sent -> onProgress(have + sent) } }
    val sum = exec("sha256sum -- ${shq(part)}")
    check(sum.exit == 0) { sum.stderr.ifBlank { "Can't checksum ${source.name}" } }
    if (sum.stdout.trimStart('\\').substringBefore(' ') != sha256(source.open())) {
        delete(part, false)
        error("${source.name} did not arrive intact, so it was discarded. Upload it again.")
    }
    val moved = exec("mv -f -- ${shq(part)} ${shq(target)}")
    check(moved.exit == 0) { moved.stderr }
}

/** Copies [node] into the folder [remoteDir]. Existing folders are reused. */
suspend fun SshSession.uploadTree(node: LocalNode, remoteDir: String, depth: Int = 0, onProgress: (String, Long) -> Unit) {
    require(safe(node.name) && depth < MAX_DEPTH) { "Can't upload ${node.name}" }
    val target = remoteDir.trimEnd('/') + "/" + node.name
    when (node) {
        is LocalFile -> resumeUpload(node, target) { onProgress(node.name, it) }
        is LocalDir -> {
            if (runCatching { stat(target).isDir }.getOrDefault(false).not()) makeDir(target)
            node.children.forEach { uploadTree(it, target, depth + 1, onProgress) }
        }
    }
}

/** Copies every file under [remoteDir]; [sink] gets the path relative to it. */
suspend fun SshSession.downloadTree(remoteDir: String, sink: (String) -> OutputStream, onProgress: (String, Long) -> Unit) {
    suspend fun walk(dir: String, prefix: String, depth: Int) {
        require(depth < MAX_DEPTH) { "Folders are nested too deeply (is there a link loop?)" }
        for (f in list(dir)) {
            if (!safe(f.name)) continue
            if (f.isDir) walk("$dir/${f.name}", "$prefix${f.name}/", depth + 1)
            else sink(prefix + f.name).use { out -> download("$dir/${f.name}", out) { onProgress(f.name, it) } }
        }
    }
    walk(remoteDir.trimEnd('/'), "", 0)
}
