package dev.czcompanion.ui

import android.app.Application
import android.content.Intent
import android.provider.DocumentsContract
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.czcompanion.core.*
import dev.czcompanion.data.*
import dev.czcompanion.net.bluetoothSockets
import dev.czcompanion.net.usbSockets
import dev.czcompanion.ssh.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.compose.runtime.derivedStateOf
import dev.czcompanion.UpdateCheck
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URL
import java.util.UUID
import kotlin.concurrent.thread

enum class Tab(val label: String) { DEVICE("Device"), APPS("Apps"), FILES("Files"), TOOLS("Tools") }

data class JobView(val title: String, val log: String, val state: JobState, val exitCode: Int?)

data class Transfer(val id: String, val name: String, val done: Long, val total: Long)

class Connection(val profile: Profile, val ssh: SshSession, val sudo: Sudo, val jobs: JobRunner)

private const val MOVING = "moving"
/** Of the Batch Store package this app installs. */
private const val STORE_SHA256 = "2a44b486b490c266805c679038328b3d35402317bb561c64f7bba0b78be95a31"

/** Pauses before each attempt to get a lost link back: about half a minute in all, plus connect time. */
private val RECONNECT_WAITS = listOf(0L, 2_000L, 4_000L, 8_000L, 15_000L)

class DeckModel(app: Application) : AndroidViewModel(app) {
    private val context = getApplication<Application>()
    private val store = ProfileStore(context)

    var tab by mutableStateOf(Tab.DEVICE)
    var profiles by mutableStateOf(store.load())
        private set
    var connection by mutableStateOf<Connection?>(null)
        private set
    var busy by mutableStateOf<String?>(null)
        private set
    var reconnecting by mutableStateOf(false)
        private set
    /** The device the user wants to stay connected to; cleared only when they leave it. */
    private var wanted: Profile? = null
    private var reconnectJob: Job? = null
    /** A download cut off by a lost link, to carry on once it is back. */
    private var interrupted: Download? = null
    var message by mutableStateOf<String?>(null)
    /** A host key waiting for the user's decision. */
    var hostKeyPrompt by mutableStateOf<Pair<Profile, HostKeyException>?>(null)

    var stats by mutableStateOf(DeviceStats())
        private set
    var installed by mutableStateOf(emptyMap<String, InstalledPackage>())
        private set

    var mirror by mutableStateOf(Mirror.GLOBAL)
        private set
    private var storeApps by mutableStateOf(emptyList<StoreApp>())
    private var repoApps by mutableStateOf(emptyList<StoreApp>())
    val apps by derivedStateOf { mergeApps(storeApps, repoApps) }
    var repos by mutableStateOf(emptyList<Repo>())
        private set
    /** Whether the device has Batch Store, which manages repositories; null until asked. */
    var hasStore by mutableStateOf<Boolean?>(null)
        private set
    /** A setup file that names repositories the device lacks, waiting for the user's approval. */
    var pendingSetup by mutableStateOf<Setup?>(null)
    var alerts by mutableStateOf(UpdateCheck.enabled(app))
        private set
    /** An upload cut off by a lost link: the file and the folder it was going to. */
    private var pendingUpload: Pair<Uri, String>? = null
    var catalogLoading by mutableStateOf(false)
        private set
    var selected by mutableStateOf(emptySet<String>())
    var plan by mutableStateOf<Plan?>(null)

    var job by mutableStateOf<JobView?>(null)
        private set
    var jobVisible by mutableStateOf(false)
    private var jobFollower: Job? = null
    private var poller: Job? = null

    var path by mutableStateOf("")
        private set
    var files by mutableStateOf(emptyList<RemoteFile>())
        private set

    var remoteOpen by mutableStateOf(false)

    private val downloadStore = DownloadStore(File(context.filesDir, "downloads"))
    var downloads by mutableStateOf(downloadStore.all())
        private set
    var transfer by mutableStateOf<Transfer?>(null)
        private set
    private var transferJob: Job? = null

    init {
        JschSession.useBouncyCastle()
        loadCatalog(refresh = true)
    }

    /** Runs [block] with a spinner and turns any failure into a message. */
    private fun task(label: String, block: suspend () -> Unit) {
        if (busy != null) return
        busy = label
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val c = connection
                if (c != null && !c.ssh.isAlive) {
                    message = "The connection dropped. Reconnecting; try that again in a moment."
                    lost(c)
                } else message = e.message ?: e.javaClass.simpleName
            } finally {
                busy = null
            }
        }
    }

    private fun connected(): Connection = connection ?: error("Connect to your Cardputer first")

    // Devices

    fun saveProfile(p: Profile) {
        profiles = profiles.filter { it.id != p.id } + p
        store.save(profiles)
    }

    fun deleteProfile(p: Profile) {
        downloads.filter { it.deviceId == p.id }.forEach(::discard)
        profiles = profiles.filter { it.id != p.id }
        store.save(profiles)
    }

    /** Opens an SSH session to [p]. Throws [HostKeyException] if its key is new or has changed. */
    private suspend fun open(p: Profile): Connection {
        val factory = when (p.transport) {
            Transport.WIFI -> null
            Transport.USB -> usbSockets(context)
            Transport.BLUETOOTH -> bluetoothSockets(context, p.bluetoothAddress)
        }
        val host = when (p.transport) {
            Transport.WIFI -> p.host.trim()
            Transport.USB -> USB_HOST
            Transport.BLUETOOTH -> "cardputer"
        }
        val ssh = JschSession.connect(
            host, if (p.transport == Transport.WIFI) p.port else 22,
            Credentials(p.user, p.password, p.privateKey, p.passphrase.ifEmpty { null }),
            p.hostKey.ifEmpty { null }, factory,
            timeoutMillis = if (p.transport == Transport.BLUETOOTH) 40_000 else 15_000,
        )
        val sudo = Sudo(ssh, p.sudoPassword.ifEmpty { p.password })
        return Connection(p, ssh, sudo, JobRunner(ssh, sudo))
    }

    fun connect(p: Profile) = task("Connecting over ${p.transport.label}…") {
        disconnect()
        val c = try {
            open(p)
        } catch (e: HostKeyException) {
            hostKeyPrompt = p to e
            return@task
        }
        connection = c
        wanted = p
        refresh(c)
        path = c.ssh.home()
        files = c.ssh.list(path)
        // Reattach to work that kept running while the phone was away.
        if (c.jobs.status().state == JobState.RUNNING) follow(c, "Running job")
        watch(c)
    }

    private fun watch(c: Connection) {
        poller?.cancel()
        poller = viewModelScope.launch {
            while (isActive) {
                delay(if (c.profile.transport == Transport.BLUETOOTH) 30_000 else 10_000)
                runCatching { stats = c.ssh.stats() }
                if (!c.ssh.isAlive) lost(c)
            }
        }
    }

    /** The link to [dead] is gone. Reconnect quietly and leave the screens as they are. */
    private fun lost(dead: Connection) {
        if (connection !== dead || reconnectJob?.isActive == true) return
        val p = profiles.firstOrNull { it.id == dead.profile.id } ?: dead.profile
        val title = job?.takeIf { it.state == JobState.RUNNING }?.title
        reconnecting = true
        closeInBackground(dead.ssh)
        reconnectJob = viewModelScope.launch {
            val c = retrying(RECONNECT_WAITS, hopeless = { it is HostKeyException }) { open(p) }
            reconnecting = false
            if (c == null) {
                drop()
                message = "Connection lost. Come back to the app, or tap the device, to try again."
                return@launch
            }
            poller?.cancel()
            jobFollower?.cancel()
            connection = c
            watch(c)
            runCatching {
                refresh(c)
                files = c.ssh.list(path)
                if (title != null || c.jobs.status().state == JobState.RUNNING) follow(c, title ?: "Running job")
            }
            interrupted?.let { interrupted = null; resume(it) }
            pendingUpload?.let { (uri, dir) -> pendingUpload = null; upload(uri, dir) }
        }
    }

    /** Called when the app returns to the screen: a link can die unnoticed while the phone sleeps. */
    fun checkConnection() {
        val c = connection
        if (c == null) {
            val p = wanted ?: return
            if (busy == null) connect(profiles.firstOrNull { it.id == p.id } ?: return)
        } else viewModelScope.launch {
            val answered = withTimeoutOrNull(15_000) { runCatching { c.ssh.exec("true").exit == 0 }.getOrDefault(false) }
            if (answered != true) lost(c)
        }
    }

    fun trustHostKey(p: Profile, e: HostKeyException) {
        hostKeyPrompt = null
        val pinned = p.copy(hostKey = e.fingerprint)
        saveProfile(pinned)
        connect(pinned)
    }

    /** The user is leaving this device. */
    fun disconnect() {
        wanted = null
        interrupted = null
        pendingUpload = null
        drop()
    }

    private fun drop() {
        reconnectJob?.cancel()
        reconnecting = false
        poller?.cancel()
        jobFollower?.cancel()
        transferJob?.cancel() // Keeps the partial file for later.
        connection?.ssh?.let(::closeInBackground)
        connection = null
        stats = DeviceStats()
        installed = emptyMap()
        repos = emptyList()
        repoApps = emptyList()
        hasStore = null
        pendingSetup = null
        files = emptyList()
        job = null
        jobVisible = false
        remoteOpen = false
    }

    private suspend fun refresh(c: Connection) {
        stats = c.ssh.stats()
        installed = c.ssh.installedPackages()
        UpdateCheck.remember(context, installed.mapValues { it.value.version })
        refreshRepos(c)
    }

    private suspend fun refreshRepos(c: Connection) {
        val has = c.ssh.hasBatchStore()
        val list = if (has) c.ssh.readRepos() else emptyList()
        repoApps = c.ssh.repoApps(list)
        repos = list
        hasStore = has
    }

    fun refreshDevice() = task("Refreshing…") { refresh(connected()) }

    fun power(reboot: Boolean) = task(if (reboot) "Rebooting…" else "Shutting down…") {
        val c = connected()
        val verb = if (reboot) "reboot" else "poweroff"
        val r = c.sudo.script("nohup sh -c 'sleep 1; systemctl $verb' >/dev/null 2>&1 &\n")
        check(r.exit == 0) { r.stderr.ifBlank { "The device refused to $verb" } }
        disconnect()
    }

    // Catalog

    private fun cacheFile(m: Mirror) = File(context.filesDir, "registry-${m.name}.json")

    fun selectMirror(m: Mirror) {
        mirror = m
        storeApps = emptyList()
        loadCatalog(refresh = true)
    }

    fun loadCatalog(refresh: Boolean) {
        val m = mirror
        catalogLoading = true
        viewModelScope.launch {
            try {
                val cached = withContext(Dispatchers.IO) { runCatching { parseRegistry(cacheFile(m).readText()) }.getOrNull() }
                if (cached != null && mirror == m) storeApps = cached
                if (refresh || cached == null) {
                    val fresh = withContext(Dispatchers.IO) {
                        val conn = URL(m.url).openConnection().apply { connectTimeout = 15_000; readTimeout = 30_000 }
                        val text = conn.getInputStream().use { it.readBytes() }.decodeToString()
                        // Parse before saving, so a bad download never replaces a good cache.
                        parseRegistry(text).also { cacheFile(m).writeText(text) }
                    }
                    if (mirror == m) storeApps = fresh
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "Couldn't update the ${m.label} catalog: ${e.message}"
            } finally {
                catalogLoading = false
            }
        }
    }

    // Installing and removing

    fun review(install: List<String>, remove: List<String>) = task("Asking the device what will change…") {
        val request = Request(install, remove)
        check(!request.isEmpty) { "Nothing to do" }
        plan = connected().ssh.plan(request)
    }

    fun reviewSelection() {
        val install = selected.filter { n -> apps.any { it.name == n && stateOf(it, installed) != AppState.INSTALLED } }
        val remove = selected.filter { it !in install && it in installed }
        review(install, remove)
    }

    /** Closes the review dialog and removes any package uploaded for it. */
    fun cancelPlan() {
        val uploaded = plan?.request?.debPaths.orEmpty()
        plan = null
        val ssh = connection?.ssh ?: return
        if (uploaded.isNotEmpty()) viewModelScope.launch {
            runCatching { uploaded.forEach { ssh.exec("rm -rf -- ${shq(it.substringBeforeLast('/'))}") } }
        }
    }

    fun confirmPlan() {
        val p = plan ?: return
        plan = null
        startJob("Installing changes", installBody(p))
        selected = emptySet()
    }

    fun syncStore() = startJob("Syncing store index", syncBody())

    private fun startJob(title: String, body: String) = task("Starting…") {
        val c = connected()
        c.jobs.start(body)
        follow(c, title)
    }

    private fun follow(c: Connection, title: String) {
        jobFollower?.cancel()
        job = JobView(title, "", JobState.RUNNING, null)
        jobVisible = true
        jobFollower = viewModelScope.launch {
            try {
                c.jobs.follow().collect { s ->
                    job = JobView(title, ((job?.log.orEmpty()) + s.newLog.replace(Regex("(?m)^\\(Reading database.*\\r?\n?"), "").replace("\r", "")).takeLast(20_000), s.state, s.exitCode)
                }
                refresh(c)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!c.ssh.isAlive) lost(c)
                else message = "Lost contact with the job. It keeps running on the device. (${e.message})"
            }
        }
    }

    // Files

    fun open(dir: String) = task("Opening…") {
        files = connected().ssh.list(dir)
        path = dir
    }

    fun child(name: String) = path.trimEnd('/') + "/" + name

    fun download(name: String, target: Uri) = task("Starting download…") {
        val c = connected()
        val remote = child(name)
        val info = c.ssh.stat(remote)
        // Keeps permission to write the chosen file if the app restarts before we finish.
        runCatching { context.contentResolver.takePersistableUriPermission(target, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        val download = Download(UUID.randomUUID().toString(), c.profile.id, remote, name, info.size, info.modifiedSeconds, target.toString())
        downloadStore.put(download)
        downloads = downloadStore.all()
        resume(download)
    }

    fun resume(download: Download) {
        val c = connection ?: return
        if (transferJob?.isCompleted == false) {
            message = "Another download is running. ${download.name} is saved under Unfinished downloads."
            return
        }
        transfer = Transfer(download.id, download.name, downloadStore.part(download.id).length(), download.size)
        transferJob = viewModelScope.launch {
            try {
                val file = c.ssh.resumeDownload(downloadStore, download) { done, total -> transfer = Transfer(download.id, download.name, done, total) }
                withContext(Dispatchers.IO) {
                    val out = context.contentResolver.openOutputStream(Uri.parse(download.target), "wt") ?: error("Can't write the chosen file")
                    out.use { sink -> file.inputStream().use { it.copyTo(sink) } }
                }
                downloadStore.remove(download.id)
                message = "Saved ${download.name}"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!c.ssh.isAlive) {
                    interrupted = download
                    lost(c)
                } else message = "${download.name} stopped: ${e.message}\nWhat arrived is kept. Resume it from the Files tab."
            } finally {
                transfer = null
                downloads = downloadStore.all()
            }
        }
    }

    fun pause() {
        transferJob?.cancel()
    }

    fun discard(download: Download) {
        if (transfer?.id == download.id) pause()
        downloadStore.remove(download.id)
        // Remove the placeholder made when the download started, but never a file with content:
        // the user may have picked an existing one to overwrite.
        runCatching {
            val target = Uri.parse(download.target)
            val empty = context.contentResolver.openFileDescriptor(target, "r")?.use { it.statSize == 0L }
            if (empty == true) DocumentsContract.deleteDocument(context.contentResolver, target)
        }
        downloads = downloadStore.all()
    }

    private fun displayName(uri: Uri): String {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: uri.lastPathSegment ?: "upload"
        return name.substringAfterLast('/').takeUnless { it.isBlank() || it == "." || it == ".." } ?: "upload"
    }

    private fun sizeOf(uri: Uri): Long =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else -1
        } ?: -1

    /** One transfer at a time, shown with progress. [onDrop] notes what to redo after a reconnect. */
    private fun move(label: String, total: Long, onDrop: () -> Unit = {}, block: suspend (Connection, (String, Long) -> Unit) -> Unit) {
        val c = connection ?: return
        if (transferJob?.isCompleted == false) {
            message = "Another transfer is running."
            return
        }
        transfer = Transfer(MOVING, label, 0, total)
        transferJob = viewModelScope.launch {
            try {
                block(c) { name, done -> transfer = Transfer(MOVING, name, done, total) }
                files = c.ssh.list(path)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!c.ssh.isAlive) {
                    onDrop()
                    lost(c)
                } else message = "$label stopped: ${e.message}"
            } finally {
                transfer = null
            }
        }
    }

    fun upload(uri: Uri, dir: String = path) {
        val name = displayName(uri)
        val size = sizeOf(uri)
        move(name, size, { pendingUpload = uri to dir }) { c, progress ->
            check(c.ssh.list(dir).none { it.name == name }) { "$name already exists here" }
            val open = { context.contentResolver.openInputStream(uri) ?: error("Can't read that file") }
            val target = dir.trimEnd('/') + "/" + name
            // Without a size there is no telling whether a part belongs to this file.
            if (size < 0) open().use { input -> c.ssh.upload(input, target) { progress(name, it) } }
            else c.ssh.resumeUpload(LocalFile(name, size, open), target) { progress(name, it) }
            message = "Uploaded $name"
        }
    }

    fun uploadFolder(tree: Uri) {
        val dir = path
        move("Folder", 0) { c, progress ->
            val root = withContext(Dispatchers.IO) { readTree(context, tree) }
            c.ssh.uploadTree(root, dir, onProgress = progress)
            message = "Uploaded ${root.name}"
        }
    }

    fun downloadFolder(name: String, tree: Uri) {
        val remote = child(name)
        move(name, 0) { c, progress ->
            val writer = withContext(Dispatchers.IO) { treeWriter(context, tree, name) }
            c.ssh.downloadTree(remote, writer, progress)
            message = "Saved the folder $name"
        }
    }

    // Repositories

    fun installBatchStore() = startJob("Installing Batch Store", installBatchStoreBody(STORE_SHA256))

    fun addRepository(repo: Repo) = task("Adding ${repo.name}…") {
        val c = connected()
        c.sudo.addRepo(c.ssh, repo)
        refreshRepos(c)
        message = "Added ${repo.name}. Its apps are in the Apps tab."
    }

    fun removeRepository(name: String) = task("Removing $name…") {
        val c = connected()
        c.sudo.removeRepo(c.ssh, name)
        refreshRepos(c)
    }

    fun changeAlerts(on: Boolean) {
        UpdateCheck.setEnabled(context, on)
        alerts = on
    }

    fun newFolder(name: String) = task("Creating folder…") {
        require('/' !in name && name.isNotBlank()) { "Folder names can't contain /" }
        connected().ssh.makeDir(child(name))
        files = connected().ssh.list(path)
    }

    fun delete(file: RemoteFile) = task("Deleting…") {
        connected().ssh.delete(child(file.name), file.isDir)
        files = connected().ssh.list(path)
    }

    // Tools

    fun sideload(uri: Uri) = task("Uploading package…") {
        val c = connected()
        check(displayName(uri).endsWith(".deb")) { "Choose a .deb file" }
        // A private, randomly named folder that only this user (and apt as root) can reach.
        val made = c.ssh.exec("umask 022; mktemp -d /tmp/czdeck.XXXXXXXX && true")
        check(made.exit == 0) { made.stderr }
        val dir = made.stdout.trim()
        c.ssh.exec("chmod 755 ${shq(dir)}")
        val target = "$dir/package.deb"
        val input = context.contentResolver.openInputStream(uri) ?: error("Can't read that file")
        input.use { c.ssh.upload(it, target) }
        plan = c.ssh.plan(Request(debPaths = listOf(target)))
    }

    fun backup(target: Uri) = task("Saving setup…") {
        connected()
        check(apps.isNotEmpty()) { "Load the catalog first" }
        val out = context.contentResolver.openOutputStream(target) ?: error("Can't write that file")
        out.use { it.write(exportSetup(apps, installed, repos).toByteArray()) }
        message = "Setup saved"
    }

    fun restore(source: Uri) {
        val setup = runCatching {
            context.contentResolver.openInputStream(source)!!.use { parseSetup(it.readBytes().decodeToString()) }
        }.getOrElse { message = "Can't read that file"; return }
        val new = setup.repos.filter { r -> repos.none { it.name == r.name } }
        if (new.isNotEmpty() && hasStore == true) pendingSetup = setup else install(setup)
    }

    /** Adds the file's repositories, which the user has approved, then offers its apps. */
    fun restoreWithRepos(setup: Setup) {
        pendingSetup = null
        task("Adding repositories…") {
            val c = connected()
            setup.repos.filter { r -> repos.none { it.name == r.name } }.forEach { c.sudo.addRepo(c.ssh, it) }
            refreshRepos(c)
            planSetup(setup)
        }
    }

    fun install(setup: Setup) {
        pendingSetup = null
        task("Asking the device what will change…") { planSetup(setup) }
    }

    private suspend fun planSetup(setup: Setup) {
        val (found, missing) = matchSetup(setup, apps)
        val known = apps.associateBy { it.name }
        val wanted = found.filter { n -> stateOf(known.getValue(n), installed) != AppState.INSTALLED }
        if (wanted.isEmpty()) message = "Nothing to restore" + if (missing.isEmpty()) "" else "; ${missing.size} not available"
        else {
            if (missing.isNotEmpty()) message = "Not available from their source: ${missing.joinToString()}"
            plan = connected().ssh.plan(Request(wanted, emptyList()))
        }
    }

    private fun asset(name: String) = context.assets.open(name).use { it.readBytes().decodeToString() }

    fun setUpBluetooth() = startJob("Setting up Bluetooth", asset("setup_bt.sh").replace("@BRIDGE@", asset("bt_bridge.py")))
    fun removeBluetooth() = startJob("Removing Bluetooth bridge", asset("remove_bt.sh"))
    fun allowPairing() = startJob(
        "Allowing Bluetooth pairing",
        ": > /run/czdeck-bt-pair && systemctl restart czdeck-bt.service && echo 'Pair your phone within 3 minutes.'",
    )
    fun setUpUsb() = startJob("Setting up USB", asset("setup_usb.sh"))
    fun removeUsb() = startJob("Removing USB mode", asset("remove_usb.sh"))

    /** Starts the screen mirror helper on the device. The caller closes it. */
    suspend fun startScreen(): RemoteProcess = connected().sudo.start("python3 -u -c ${shq(asset("screen.py"))}")

    // Closing sends a packet, which Android forbids on the main thread.
    private fun closeInBackground(ssh: SshSession) = thread { ssh.close() }

    override fun onCleared() {
        connection?.ssh?.let(::closeInBackground)
    }
}
