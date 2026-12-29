package dev.czcompanion.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A file being copied from a device. [size] and [modified] describe the source when its bytes were read. */
data class Download(
    val id: String,
    val deviceId: String,
    val remotePath: String,
    val name: String,
    val size: Long,
    val modified: Long,
    /** Where the finished file goes on the phone. */
    val target: String,
)

/** Unfinished downloads and their partial files, kept across app restarts. */
class DownloadStore(private val dir: File) {
    private val index = File(dir, "downloads.json")

    fun part(id: String): File = File(dir, "$id.part")

    @Synchronized
    fun all(): List<Download> = runCatching {
        val array = JSONArray(index.readText())
        (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            Download(o.getString("id"), o.getString("device"), o.getString("path"), o.getString("name"), o.getLong("size"), o.getLong("modified"), o.getString("target"))
        }
    }.getOrDefault(emptyList())

    @Synchronized
    fun put(download: Download) = write(all().filter { it.id != download.id } + download)

    @Synchronized
    fun remove(id: String) {
        part(id).delete()
        write(all().filter { it.id != id })
    }

    private fun write(downloads: List<Download>) {
        dir.mkdirs()
        val array = JSONArray()
        downloads.forEach {
            array.put(
                JSONObject().put("id", it.id).put("device", it.deviceId).put("path", it.remotePath).put("name", it.name)
                    .put("size", it.size).put("modified", it.modified).put("target", it.target),
            )
        }
        // Replace in one step so a crash cannot leave half a list.
        val temp = File(dir, "downloads.json.tmp")
        temp.writeText(array.toString())
        check(temp.renameTo(index)) { "Can't save the download list" }
    }
}
