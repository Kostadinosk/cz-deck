package dev.czcompanion.ssh

import dev.czcompanion.core.*
import java.util.Base64

/** Repositories are managed by Batch Store on the device, so both share one list and one set of rules. */
suspend fun SshSession.hasBatchStore(): Boolean = exec("command -v cz-batch-store").exit == 0

private const val CONFIG = "\"\$HOME/.config/cz-batch-store\""

suspend fun SshSession.readRepos(): List<Repo> = parseRepos(exec("cat -- $CONFIG/repos.json 2>/dev/null").stdout)

suspend fun SshSession.repoApps(repos: List<Repo>): List<StoreApp> = repos.flatMap { r ->
    val r2 = exec(
        "for f in /var/lib/apt/lists/${shq(listsPrefix(r))}*_Packages*; do case \$f in *.FAILED) continue;; esac; " +
            "[ -f \"\$f\" ] && /usr/lib/apt/apt-helper cat-file \"\$f\" && echo; done",
    )
    parsePackages(r2.stdout, r.name)
}

/** Runs Batch Store as root against the signed-in user's repository list. */
private suspend fun Sudo.batchStore(ssh: SshSession, args: String) {
    val home = ssh.home()
    // Made by the user first, so root never creates folders in their home.
    ssh.exec("mkdir -p $CONFIG")
    val user = ssh.exec("id -un").stdout.trim()
    val result = script(
        """
        export XDG_CONFIG_HOME=${shq("$home/.config")} XDG_STATE_HOME=${shq("/var/lib/czcompanion/state")} XDG_CACHE_HOME=/var/cache/czcompanion
        cz-batch-store $args
        rc=${'$'}?
        chown -R ${shq(user)}: ${shq("$home/.config/cz-batch-store")}
        exit ${'$'}rc
        """.trimIndent() + "\n",
    )
    check(result.exit == 0) {
        (result.stdout + result.stderr).lines().filter { it.isNotBlank() }.takeLast(4).joinToString("\n").ifBlank { "Batch Store failed" }
    }
}

/** A key held as text (from a setup file) is put on the device for Batch Store to read. */
suspend fun Sudo.addRepo(ssh: SshSession, repo: Repo) {
    checkRepo(repo)
    if (repo.key.isBlank() || repo.key.startsWith("https://")) return batchStore(ssh, addRepoArgs(repo))
    val bytes = when {
        repo.key.startsWith("base64:") -> Base64.getDecoder().decode(repo.key.removePrefix("base64:"))
        else -> repo.key.toByteArray()
    }
    val path = ssh.exec("mktemp").also { check(it.exit == 0) { it.stderr } }.stdout.trim()
    try {
        ssh.upload(bytes.inputStream(), path)
        batchStore(ssh, addRepoArgs(repo, path))
    } finally {
        ssh.exec("rm -f -- ${shq(path)}")
    }
}

suspend fun Sudo.removeRepo(ssh: SshSession, name: String) = batchStore(ssh, "--remove-repo ${shq(name)}")

private const val STORE_DEB = "cz-batch-store_2.4.0_arm64.deb"
private const val STORE_URL = "https://raw.githubusercontent.com/Kostadinosk/cz-batch-store/main/dist/$STORE_DEB"

/** Downloads the published package and installs it only if it is the exact file this app expects. */
fun installBatchStoreBody(sha256: String): String = """
dir=${'$'}(mktemp -d) && chmod 755 "${'$'}dir" || exit 1
f="${'$'}dir/$STORE_DEB"
if command -v wget >/dev/null; then wget -qO "${'$'}f" $STORE_URL; else curl -fsSL -o "${'$'}f" $STORE_URL; fi || { echo "E: download failed"; exit 1; }
echo "$sha256  ${'$'}f" | sha256sum -c - || { echo "E: the download is not the expected file"; exit 1; }
apt-get -y -o DPkg::Lock::Timeout=120 install --no-install-recommends "${'$'}f"
rc=${'$'}?
rm -rf "${'$'}dir"
(exit ${'$'}rc)
""".trim()
