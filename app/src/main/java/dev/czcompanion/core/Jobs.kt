package dev.czcompanion.core

/**
 * Root shell scripts for long-running work. A job is detached from the SSH session, so it finishes
 * even if the phone disconnects; its log and exit code stay in [JOB_DIR] for reattaching.
 */
const val JOB_DIR = "/var/lib/czcompanion"
const val REPO_HOST = "cardputer-zero-repo.oss-cn-shenzhen.aliyuncs.com/packages"
private const val REPO_FILE = "/etc/apt/sources.list.d/cardputerzero.list"
private const val APT = "apt-get -y -o Dpkg::Use-Pty=0 -o DPkg::Lock::Timeout=120 -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold"

fun syncBody(): String = """
grep -qs '$REPO_HOST' $REPO_FILE || printf 'deb [trusted=yes] https://$REPO_HOST stable main\n' > $REPO_FILE
apt-get update -o Dir::Etc::sourcelist=$REPO_FILE -o Dir::Etc::sourceparts=- -o APT::Get::List-Cleanup=0 -o APT::Update::Error-Mode=any
""".trim()

/** Installs exactly [plan]; aborts if apt would now remove anything the user did not approve. */
fun installBody(plan: Plan): String {
    val args = plan.request.aptArgs().joinToString(" ", transform = ::shq)
    val approved = plan.removals.joinToString("") { requirePackageName(it.name) + "\n" }
    val cleanup = plan.request.debPaths.joinToString("") { "rm -f -- ${shq(it)}\n" }
    return """
dpkg --configure -a --force-confdef --force-confold
sim=${'$'}(apt-get -s -o Debug::NoLocking=1 --no-install-recommends install -- $args) || { echo "${'$'}sim"; exit 1; }
printf '%s' ${shq(approved)} > "${'$'}D/approved"
extra=${'$'}(printf '%s\n' "${'$'}sim" | awk '/^Remv /{sub(/:.*/,"",${'$'}2); print ${'$'}2}' | grep -vxF -f "${'$'}D/approved")
if [ -n "${'$'}extra" ]; then echo "E: stopped, this would also remove: "${'$'}extra; exit 4; fi
$APT --no-install-recommends install -- $args
rc=${'$'}?
[ ${'$'}rc -eq 0 ] && apt-get clean
$cleanup(exit ${'$'}rc)
""".trim()
}

/** Wraps [body] in a launcher that refuses to start while another job is alive. */
fun launcherScript(body: String, dir: String = JOB_DIR): String {
    require("CZJOB_END" !in body)
    return """
umask 022
D=${shq(dir)}
mkdir -p "${'$'}D"
if [ -f "${'$'}D/pid" ] && [ ! -f "${'$'}D/exit" ] && kill -0 "${'$'}(cat "${'$'}D/pid")" 2>/dev/null; then echo BUSY; exit 3; fi
rm -f "${'$'}D/pid" "${'$'}D/exit"
: > "${'$'}D/log"
cat > "${'$'}D/job.sh" <<'CZJOB_END'
D=${shq(dir)}
exec >>"${'$'}D/log" 2>&1
echo ${'$'}${'$'} > "${'$'}D/pid"
trap 'echo ${'$'}? > "${'$'}D/exit"' EXIT
export DEBIAN_FRONTEND=noninteractive APT_LISTCHANGES_FRONTEND=none NEEDRESTART_MODE=a LC_ALL=C
$body
CZJOB_END
if [ -d /run/systemd/system ]; then
  systemd-run --quiet --collect sh "${'$'}D/job.sh" || exit 1
else
  setsid sh "${'$'}D/job.sh" </dev/null >/dev/null 2>&1 &
fi
i=0
while [ ! -f "${'$'}D/pid" ] && [ ${'$'}i -lt 50 ]; do sleep 0.1; i=${'$'}((i+1)); done
[ -f "${'$'}D/pid" ] && echo STARTED
""".trim() + "\n"
}

/** Unprivileged status poll: one header line, then the log from [offset]. */
fun statusCommand(offset: Long, dir: String = JOB_DIR): String {
    val d = shq(dir)
    return "D=$d; if [ -f \$D/exit ]; then echo exit=\$(cat \$D/exit); elif [ -f \$D/pid ] && [ -d /proc/\$(cat \$D/pid) ]; then echo running; " +
        "elif [ -f \$D/pid ]; then echo lost; else echo none; fi; [ -f \$D/log ] && tail -c +${offset + 1} \$D/log; true"
}

enum class JobState { NONE, RUNNING, DONE, LOST }

data class JobStatus(val state: JobState, val exitCode: Int?, val newLog: String)

fun parseStatus(output: String): JobStatus {
    val head = output.substringBefore('\n').trim()
    val log = output.substringAfter('\n', "")
    return when {
        head.startsWith("exit=") -> JobStatus(JobState.DONE, head.removePrefix("exit=").toIntOrNull() ?: 1, log)
        head == "running" -> JobStatus(JobState.RUNNING, null, log)
        head == "lost" -> JobStatus(JobState.LOST, null, log)
        else -> JobStatus(JobState.NONE, null, log)
    }
}
