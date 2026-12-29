package dev.czcompanion.core

const val MIN_FREE_BYTES = 512L * 1024 * 1024

data class InstalledPackage(val version: String, val installedKb: Long)

/** Output fields: package, status abbreviation, version, installed size in KiB. */
const val INSTALLED_COMMAND = "dpkg-query -W -f='\${Package}\\t\${db:Status-Abbrev}\\t\${Version}\\t\${Installed-Size}\\n'"

fun parseInstalled(output: String): Map<String, InstalledPackage> = output.lineSequence().mapNotNull { line ->
    val f = line.split('\t')
    if (f.size < 4 || !f[1].startsWith("ii")) null else f[0] to InstalledPackage(f[2], f[3].trim().toLongOrNull() ?: 0)
}.toMap()

/** What the user asked for. [debPaths] are .deb files already uploaded to the device. */
data class Request(
    val install: List<String> = emptyList(),
    val remove: List<String> = emptyList(),
    val debPaths: List<String> = emptyList(),
) {
    val isEmpty get() = install.isEmpty() && remove.isEmpty() && debPaths.isEmpty()

    /** Arguments for one `apt-get install` transaction; a trailing "-" means remove. */
    fun aptArgs(): List<String> {
        debPaths.forEach { require(it.startsWith("/") && it.endsWith(".deb")) { "Not an absolute .deb path: $it" } }
        return install.map(::requirePackageName) + remove.map { requirePackageName(it) + "-" } + debPaths
    }
}

fun simulateCommand(request: Request): String =
    "LC_ALL=C apt-get -s -o Debug::NoLocking=1 --no-install-recommends install -- " + request.aptArgs().joinToString(" ", transform = ::shq)

data class Change(val name: String, val oldVersion: String?, val newVersion: String?)

data class Simulation(val installs: List<Change>, val removals: List<Change>)

private val INST = Regex("""^Inst (\S+)(?: \[([^\]]*)])? \((\S+)""")
private val REMV = Regex("""^Remv (\S+)(?: \[([^\]]*)])?""")

fun parseSimulation(output: String): Simulation {
    val installs = mutableListOf<Change>()
    val removals = mutableListOf<Change>()
    for (line in output.lineSequence()) {
        INST.find(line)?.let { installs += Change(it.groupValues[1].substringBefore(':'), it.groupValues[2].ifEmpty { null }, it.groupValues[3]) }
        REMV.find(line)?.let { removals += Change(it.groupValues[1].substringBefore(':'), it.groupValues[2].ifEmpty { null }, null) }
    }
    return Simulation(installs, removals)
}

data class PackageSize(val installedKb: Long, val downloadBytes: Long)

/** Parses `apt-cache show name=version` stanzas, keyed "name=version". */
fun parseShow(output: String): Map<String, PackageSize> = output.split("\n\n").mapNotNull { stanza ->
    val f = stanza.lineSequence().filter { !it.startsWith(" ") && ": " in it }
        .associate { it.substringBefore(": ") to it.substringAfter(": ").trim() }
    val name = f["Package"] ?: return@mapNotNull null
    val size = f["Size"]?.toLongOrNull() ?: 0
    // Many store packages omit Installed-Size; assume the unpacked files are three times the download.
    val kb = f["Installed-Size"]?.toLongOrNull() ?: (size * 3 / 1024)
    "$name=${f["Version"]}" to PackageSize(kb, size)
}.toMap()

data class Plan(
    val request: Request,
    val installs: List<Change>,
    val removals: List<Change>,
    /** Removals the user did not ask for. */
    val extraRemovals: List<String>,
    val downloadBytes: Long,
    val netBytes: Long,
    val freeBytes: Long,
    /** Packages whose size apt could not report (for example a sideloaded .deb). */
    val unknownSizes: List<String>,
) {
    val freeAfterBytes get() = freeBytes - netBytes - downloadBytes
    val lowSpace get() = installs.isNotEmpty() && freeAfterBytes < MIN_FREE_BYTES
}

fun buildPlan(
    request: Request,
    simulation: Simulation,
    sizes: Map<String, PackageSize>,
    installed: Map<String, InstalledPackage>,
    freeBytes: Long,
): Plan {
    var download = 0L
    var net = 0L
    val unknown = mutableListOf<String>()
    for (c in simulation.installs) {
        val size = sizes["${c.name}=${c.newVersion}"]
        if (size == null) {
            unknown += c.name
            continue
        }
        download += size.downloadBytes
        net += (size.installedKb - (installed[c.name]?.installedKb ?: 0)) * 1024
    }
    for (c in simulation.removals) net -= (installed[c.name]?.installedKb ?: 0) * 1024
    val extra = simulation.removals.map { it.name }.filter { it !in request.remove }
    return Plan(request, simulation.installs, simulation.removals, extra, download, net, freeBytes, unknown)
}
