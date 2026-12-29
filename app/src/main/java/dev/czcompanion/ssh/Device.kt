package dev.czcompanion.ssh

import dev.czcompanion.core.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

class SudoException(message: String) : Exception(message)

/** Runs shell scripts as root. The password travels only on stdin, never in a command line. */
class Sudo(private val ssh: SshSession, private val password: String?) {
    private var passwordless: Boolean? = null

    private suspend fun isPasswordless(): Boolean =
        passwordless ?: (ssh.exec("sudo -n true 2>/dev/null").exit == 0).also { passwordless = it }

    /** Returns the stdin prefix and command prefix, after checking the password exactly once. */
    private suspend fun prefix(): Pair<String, String> {
        if (isPasswordless()) return "" to "sudo -n"
        val pw = password?.takeIf { it.isNotEmpty() } ?: throw SudoException("This device needs a sudo password. Add it to the device profile.")
        require('\n' !in pw)
        if (ssh.exec("sudo -S -p '' -k -v", "$pw\n".toByteArray()).exit != 0) throw SudoException("sudo rejected the password")
        return "$pw\n" to "sudo -S -p '' -k"
    }

    suspend fun script(script: String): ExecResult {
        val (pw, sudo) = prefix()
        return ssh.exec("$sudo -- sh -s", (pw + script).toByteArray())
    }

    /** Starts a long-lived root process; its stdin stays open for the caller. */
    suspend fun start(command: String): RemoteProcess {
        val (pw, sudo) = prefix()
        val process = ssh.start("$sudo -- $command")
        process.output.write(pw.toByteArray())
        process.output.flush()
        return process
    }
}

class JobBusyException : Exception("Another install is already running on the device")

class JobRunner(private val ssh: SshSession, private val sudo: Sudo, private val dir: String = JOB_DIR) {
    suspend fun start(body: String) {
        val result = sudo.script(launcherScript(body, dir))
        if (result.exit == 3 && "BUSY" in result.stdout) throw JobBusyException()
        check("STARTED" in result.stdout) { "Could not start the job: ${result.stderr.ifBlank { result.stdout }.trim()}" }
    }

    suspend fun status(offset: Long = 0): JobStatus = parseStatus(ssh.exec(statusCommand(offset, dir)).stdout)

    /** Emits log chunks until the job ends. Collecting again replays from the start. */
    fun follow(pollMillis: Long = 1000): Flow<JobStatus> = flow {
        var offset = 0L
        while (true) {
            val status = status(offset)
            offset += status.newLog.toByteArray().size
            emit(status)
            if (status.state != JobState.RUNNING) return@flow
            delay(pollMillis)
        }
    }
}

class StoreException(message: String) : Exception(message)

suspend fun SshSession.installedPackages(): Map<String, InstalledPackage> = parseInstalled(exec(INSTALLED_COMMAND).stdout)

suspend fun SshSession.stats(): DeviceStats = parseStats(exec("sh -s", STATS_SCRIPT.toByteArray()).stdout)

/** Asks the device's own apt what [request] would do. Changes nothing and needs no root. */
suspend fun SshSession.plan(request: Request): Plan {
    val sim = exec(simulateCommand(request))
    if (sim.exit != 0) {
        val errors = (sim.stdout + "\n" + sim.stderr).lines().filter { it.startsWith("E:") || it.startsWith(" ") }
        throw StoreException(errors.joinToString("\n").ifBlank { "apt could not plan this change" })
    }
    val simulation = parseSimulation(sim.stdout)
    val wanted = simulation.installs.map { shq("${it.name}=${it.newVersion}") }
    val sizes = if (wanted.isEmpty()) emptyMap() else parseShow(exec("LC_ALL=C apt-cache show -- " + wanted.joinToString(" ")).stdout)
    return buildPlan(request, simulation, sizes, installedPackages(), stats().diskFree)
}
