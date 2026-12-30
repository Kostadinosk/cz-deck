package dev.czcompanion.core

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/** An extra APT repository, in the shape Batch Store saves. [key] is a URL, a path or the key itself. */
data class Repo(
    val name: String,
    val url: String,
    val suite: String = "stable",
    val component: String = "main",
    val key: String = "",
    val trusted: Boolean = false,
)

private val REPO_NAME = Regex("[a-z0-9][a-z0-9-]{0,31}")
private val REPO_URL = Regex("https?://[A-Za-z0-9._~:/%+-]+")
private val WORD = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")

private fun repoOf(o: JSONObject) = Repo(
    o.optString("name"), o.optString("url"), o.optString("suite", "stable"), o.optString("component", "main"),
    o.optString("key"), o.optBoolean("trusted"),
)

private fun Repo.toJson() = JSONObject()
    .put("name", name).put("url", url).put("suite", suite).put("component", component).put("key", key).put("trusted", trusted)

/** Throws [IllegalArgumentException] for settings Batch Store would refuse. */
fun checkRepo(r: Repo) {
    require(REPO_NAME.matches(r.name) && r.name != "official") { "Name: up to 32 of a-z, 0-9 and '-'" }
    require(REPO_URL.matches(r.url)) { "That is not a usable address" }
    val uri = runCatching { URI(r.url) }.getOrNull()
    require(uri?.host != null && (uri.scheme == "https" || uri.host == "127.0.0.1" || uri.host == "localhost")) { "The address must start with https://" }
    require(WORD.matches(r.suite) && WORD.matches(r.component)) { "Suite and component must be single words" }
    require(r.key.isNotBlank() || r.trusted) { "Give the repository's signing key, or mark it unsigned on purpose" }
}

private fun JSONArray?.repos(): List<Repo> =
    if (this == null) emptyList()
    else (0 until length()).mapNotNull { optJSONObject(it) }.map(::repoOf).filter { runCatching { checkRepo(it) }.isSuccess }

fun parseRepos(json: String): List<Repo> = runCatching { JSONArray(json).repos() }.getOrDefault(emptyList())

/** The start of the names apt gives this repository's index files in /var/lib/apt/lists. */
fun listsPrefix(r: Repo): String {
    val uri = URI(r.url)
    val bare = uri.rawAuthority + uri.rawPath.trimEnd('/')
    val quoted = bare.map { if (it in "\\|{}[]<>\"^~_=!@#\$%^&*") "%%%02x".format(it.code) else it.toString() }.joinToString("")
    return "${quoted}_dists_${r.suite}_${r.component}_".replace('/', '_')
}

/** Arguments for `cz-batch-store`. [keyPath] is where the device finds the key. */
fun addRepoArgs(r: Repo, keyPath: String = r.key): String {
    checkRepo(r)
    return "--add-repo ${shq(r.name)} ${shq(r.url)} --suite ${shq(r.suite)} --component ${shq(r.component)} " +
        if (r.key.isNotBlank()) "--key ${shq(keyPath)}" else "--unsigned"
}

/** Apps in an APT Packages index, newest version of each. [repo] is empty for the official Store. */
fun parsePackages(index: String, repo: String): List<StoreApp> {
    val byName = LinkedHashMap<String, StoreApp>()
    for (stanza in index.split(Regex("\\r?\\n\\s*\\r?\\n"))) {
        val fields = stanza.lines().filter { it.isNotBlank() && !it.first().isWhitespace() && ':' in it }
            .associate { it.substringBefore(':') to it.substringAfter(':').trim() }
        val name = fields["Package"].orEmpty()
        val version = fields["Version"].orEmpty()
        if (!isPackageName(name) || version.isEmpty()) continue
        val summary = fields["Description"].orEmpty()
        val app = StoreApp(
            name = name, title = name, version = version, summary = summary, description = summary,
            category = if (repo.isEmpty()) "Other" else "From $repo", shareCode = "",
            downloadBytes = fields["Size"]?.toLongOrNull() ?: 0, iconUrl = "", screenshots = emptyList(),
            permissions = emptyList(), author = repo, repo = repo,
        )
        val old = byName[name]
        if (old == null || DebVersion.compare(old.version, version) < 0) byName[name] = app
    }
    return byName.values.toList()
}

/** A name the Store has always means the Store's app. */
fun mergeApps(store: List<StoreApp>, extra: List<StoreApp>): List<StoreApp> {
    val names = store.mapTo(HashSet()) { it.name }
    return store + extra.filter { names.add(it.name) }
}

/** Apps to restore as (package, source); the source is empty in a plain list. */
data class Setup(val apps: List<Pair<String, String>>, val repos: List<Repo> = emptyList())

fun exportSetup(apps: List<StoreApp>, installed: Map<String, InstalledPackage>, repos: List<Repo>): String {
    val mine = apps.filter { it.name in installed }.sortedBy { it.name }
    return JSONObject().put("version", 1)
        .put("repos", JSONArray(repos.map { it.toJson() }))
        .put("apps", JSONArray(mine.map { JSONObject().put("name", it.name).put("repo", it.repo.ifEmpty { "official" }) }))
        .toString(2) + "\n"
}

fun parseSetup(text: String): Setup {
    if (!text.trimStart().startsWith("{")) return Setup(parseProfile(text).filter(::isPackageName).map { it to "" })
    val root = JSONObject(text)
    val apps = root.optJSONArray("apps") ?: JSONArray()
    return Setup(
        (0 until apps.length()).mapNotNull { apps.optJSONObject(it) }
            .map { it.optString("name") to it.optString("repo", "official") }
            .filter { isPackageName(it.first) }.distinctBy { it.first },
        root.optJSONArray("repos").repos(),
    )
}

/** Names that can be installed from the source the file asked for, and names that can't. */
fun matchSetup(setup: Setup, apps: List<StoreApp>): Pair<List<String>, List<String>> {
    val known = apps.associateBy { it.name }
    val (found, missing) = setup.apps.partition { (name, source) ->
        val app = known[name]
        // An added repository never stands in for the source the file asked for.
        app != null && (source.isEmpty() || app.repo.isEmpty() || app.repo == source)
    }
    return found.map { it.first } to missing.map { it.first }
}

/** Installed apps for which [apps] has something newer. [installed] maps names to versions. */
fun updatesFor(apps: List<StoreApp>, installed: Map<String, String>): List<String> =
    apps.filter { app -> installed[app.name]?.let { DebVersion.compare(it, app.version) < 0 } == true }.map { it.name }.sorted()
