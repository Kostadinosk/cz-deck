package dev.czcompanion.core

import org.json.JSONArray
import org.json.JSONObject

enum class Mirror(val label: String, val url: String) {
    GLOBAL("Global", "https://cardputer.cc/generated/registry.json"),
    CHINA("China", "https://cardputer-zero-repo.oss-cn-shenzhen.aliyuncs.com/packages/cn/registry.json"),
}

data class StoreApp(
    val name: String,
    val title: String,
    val version: String,
    val summary: String,
    val description: String,
    val category: String,
    val shareCode: String,
    val downloadBytes: Long,
    val iconUrl: String,
    val screenshots: List<String>,
    val permissions: List<String>,
    val author: String,
    /** Empty for the official Store. */
    val repo: String = "",
)

enum class AppState { AVAILABLE, INSTALLED, UPDATE }

fun stateOf(app: StoreApp, installed: Map<String, InstalledPackage>): AppState {
    val have = installed[app.name] ?: return AppState.AVAILABLE
    return if (DebVersion.compare(have.version, app.version) < 0) AppState.UPDATE else AppState.INSTALLED
}

private fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it).takeIf(String::isNotBlank) }

private fun String.https(): String = if (startsWith("https://")) this else ""

/** Parses registry schema 2. Only entries whose review status is exactly "approved" are returned. */
fun parseRegistry(json: String): List<StoreApp> {
    val root = JSONObject(json)
    val schema = root.optInt("schema_version")
    require(schema == 2) { "Unsupported store catalog schema: $schema" }
    val apps = root.getJSONArray("apps")
    val byName = LinkedHashMap<String, StoreApp>()
    for (i in 0 until apps.length()) {
        val o = apps.optJSONObject(i) ?: continue
        if (o.optJSONObject("review")?.optString("status") != "approved") continue
        val download = o.optJSONObject("download") ?: continue
        val name = download.optString("package")
        val version = o.optString("version")
        if (!isPackageName(name) || version.isBlank()) continue
        val assets = o.optJSONObject("assets")
        val perms = o.optJSONObject("permissions")
        val app = StoreApp(
            name = name,
            title = o.optString("title").ifBlank { name },
            version = version,
            summary = o.optString("summary"),
            description = o.optString("description"),
            category = o.optJSONArray("categories").strings().firstOrNull() ?: "Other",
            shareCode = o.optString("share_code").uppercase(),
            downloadBytes = download.optLong("size"),
            iconUrl = assets?.optString("icon").orEmpty().https(),
            screenshots = assets?.optJSONArray("screenshots").strings().filter { it.startsWith("https://") },
            permissions = perms?.keys()?.asSequence()?.filter { perms.optBoolean(it) }?.map { it.replace('_', ' ') }?.toList().orEmpty(),
            author = o.optJSONObject("author")?.optString("display_name").orEmpty(),
        )
        val old = byName[name]
        if (old == null || DebVersion.compare(old.version, version) < 0) byName[name] = app
    }
    require(byName.isNotEmpty()) { "The store catalog contains no approved apps" }
    return byName.values.sortedBy { it.title.lowercase() }
}

enum class StateFilter(val label: String) { ALL("All"), AVAILABLE("New"), INSTALLED("Installed"), UPDATE("Updates") }

fun filterApps(
    apps: List<StoreApp>,
    installed: Map<String, InstalledPackage>,
    query: String,
    filter: StateFilter,
    category: String?,
): List<StoreApp> {
    val q = query.trim()
    return apps.filter { app ->
        val state = stateOf(app, installed)
        val stateOk = when (filter) {
            StateFilter.ALL -> true
            StateFilter.AVAILABLE -> state == AppState.AVAILABLE
            StateFilter.INSTALLED -> state != AppState.AVAILABLE
            StateFilter.UPDATE -> state == AppState.UPDATE
        }
        stateOk && (category == null || app.category == category) &&
            (q.isEmpty() || app.shareCode.equals(q, true) || app.title.contains(q, true) ||
                app.name.contains(q, true) || app.summary.contains(q, true))
    }
}

/** [selected] plus the next [size] of [available] that are not in it yet. */
fun nextBatch(available: List<String>, selected: Set<String>, size: Int = 10): Set<String> =
    selected + available.filterNot { it in selected }.take(size)

/** Same plain-text profile format as cz-batch-store: one package per line, "#" comments. */
fun exportProfile(apps: List<StoreApp>, installed: Map<String, InstalledPackage>): String =
    "# Cardputer Zero Store App Profile\n" +
        apps.map { it.name }.filter { it in installed }.sorted().joinToString("") { "$it\n" }

fun parseProfile(text: String): List<String> =
    text.lineSequence().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }.distinct().toList()
