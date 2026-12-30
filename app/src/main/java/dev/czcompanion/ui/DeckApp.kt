package dev.czcompanion.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.czcompanion.core.*

@Composable
fun DeckApp(model: DeckModel) {
    if (model.remoteOpen) RemoteScreen(model)
    else Scaffold(
        bottomBar = {
            NavigationBar {
                val icons = mapOf(Tab.DEVICE to Icons.Default.DeveloperBoard, Tab.APPS to Icons.Default.Apps, Tab.FILES to Icons.Default.Folder, Tab.TOOLS to Icons.Default.Build)
                Tab.entries.forEach { tab ->
                    NavigationBarItem(model.tab == tab, { model.tab = tab }, { Icon(icons.getValue(tab), null) }, label = { Text(tab.label) })
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            model.busy?.let {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(it, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
            }
            if (model.reconnecting) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("Connection dropped. Reconnecting…", Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
            }
            model.job?.takeIf { !model.jobVisible }?.let { job ->
                TextButton({ model.jobVisible = true }, Modifier.fillMaxWidth()) {
                    Text("${job.title}: ${jobSummary(job)} · show log")
                }
            }
            Box(Modifier.weight(1f)) {
                when (model.tab) {
                    Tab.DEVICE -> DeviceScreen(model)
                    Tab.APPS -> AppsScreen(model)
                    Tab.FILES -> FilesScreen(model)
                    Tab.TOOLS -> ToolsScreen(model)
                }
            }
        }
    }

    model.hostKeyPrompt?.let { (profile, e) ->
        Confirm(
            if (e.changed) "Host key changed!" else "Trust this device?",
            (if (e.changed) "This can mean the SD card was reflashed, or that something is impersonating your Cardputer. Only continue if you expected it.\n\n" else "First connection. Its key fingerprint is:\n\n") + e.fingerprint,
            if (e.changed) "Trust new key" else "Trust",
            { model.hostKeyPrompt = null },
            { model.trustHostKey(profile, e) },
        )
    }
    model.pendingSetup?.let { setup ->
        AlertDialog(
            onDismissRequest = { model.pendingSetup = null },
            title = { Text("Add repositories too?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("The file names these repositories. Each can run anything as root on your Cardputer.")
                    setup.repos.filter { r -> model.repos.none { it.name == r.name } }.forEach {
                        Text("${it.name}: ${it.url}" + if (it.trusted) " (UNSIGNED)" else "", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = { TextButton({ model.restoreWithRepos(setup) }) { Text("Add and continue") } },
            dismissButton = { TextButton({ model.install(setup) }) { Text("Skip them") } },
        )
    }
    model.plan?.let { PlanDialog(model, it) }
    if (model.jobVisible) model.job?.let { JobDialog(model, it) }
    model.message?.let {
        AlertDialog(
            onDismissRequest = { model.message = null },
            confirmButton = { TextButton({ model.message = null }) { Text("OK") } },
            dismissButton = {
                if ("locate package" in it) TextButton({ model.message = null; model.syncStore() }) { Text("Sync store index") }
            },
            text = { Text(it) },
        )
    }
}

fun jobSummary(job: JobView) = when (job.state) {
    JobState.RUNNING -> "running"
    JobState.DONE -> if (job.exitCode == 0) "finished" else "failed (code ${job.exitCode})"
    JobState.LOST -> "interrupted (device restarted or the job was killed)"
    JobState.NONE -> "no job"
}

@Composable
private fun PlanDialog(model: DeckModel, plan: Plan) {
    var accepted by remember(plan) { mutableStateOf(false) }
    val risky = plan.lowSpace || plan.extraRemovals.isNotEmpty()
    AlertDialog(
        onDismissRequest = { model.cancelPlan() },
        title = { Text("Review changes") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                plan.installs.forEach { Text(if (it.oldVersion == null) "+ ${it.name} ${it.newVersion}" else "↑ ${it.name} ${it.oldVersion} → ${it.newVersion}") }
                plan.removals.forEach { Text("− ${it.name}", color = MaterialTheme.colorScheme.error) }
                if (plan.installs.isEmpty() && plan.removals.isEmpty()) {
                    Text("Nothing would change. If you expected an update, the device's store index is out of date.")
                    TextButton({ model.cancelPlan(); model.syncStore() }) { Text("Sync store index") }
                }
                Spacer(Modifier.height(12.dp))
                Text("Download ${formatBytes(plan.downloadBytes)} · disk change ${formatBytes(plan.netBytes)}")
                Text("Free space: ${formatBytes(plan.freeBytes)} → about ${formatBytes(plan.freeAfterBytes)}")
                if (plan.unknownSizes.isNotEmpty()) Text("Size unknown for ${plan.unknownSizes.joinToString()}", color = Amber)
                if (plan.lowSpace) Text("This leaves less than 512 MB free on the SD card.", color = MaterialTheme.colorScheme.error)
                if (plan.extraRemovals.isNotEmpty()) Text("You didn't ask to remove: ${plan.extraRemovals.joinToString()}", color = MaterialTheme.colorScheme.error)
                if (risky) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(accepted, { accepted = it })
                    Text("Do it anyway")
                }
            }
        },
        confirmButton = {
            TextButton({ model.confirmPlan() }, enabled = (!risky || accepted) && (plan.installs.isNotEmpty() || plan.removals.isNotEmpty())) { Text("Apply") }
        },
        dismissButton = { TextButton({ model.cancelPlan() }) { Text("Cancel") } },
    )
}

@Composable
private fun JobDialog(model: DeckModel, job: JobView) {
    val scroll = rememberScrollState()
    LaunchedEffect(job.log) { scroll.scrollTo(scroll.maxValue) }
    AlertDialog(
        onDismissRequest = { model.jobVisible = false },
        title = { Text(job.title) },
        text = {
            Column {
                if (job.state == JobState.RUNNING) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(jobSummary(job), color = if (job.exitCode != null && job.exitCode != 0) MaterialTheme.colorScheme.error else Teal)
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(scroll)) {
                    Text(job.log, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp)
                }
                if (job.state == JobState.RUNNING) Text("It keeps running on the device if you close this or lose the connection.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton({ model.jobVisible = false }) { Text(if (job.state == JobState.RUNNING) "Hide" else "Close") } },
    )
}
