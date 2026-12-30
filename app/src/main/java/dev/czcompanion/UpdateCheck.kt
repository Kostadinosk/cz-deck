package dev.czcompanion

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import dev.czcompanion.core.Mirror
import dev.czcompanion.core.parseRegistry
import dev.czcompanion.core.updatesFor
import org.json.JSONObject
import java.io.File
import java.net.URL
import kotlin.concurrent.thread

private const val JOB_ID = 1
private const val CHANNEL = "updates"

/**
 * Once a day, compares the store catalog with what was installed when the app last looked.
 * It does not contact the Cardputer.
 */
class UpdateCheck : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread {
            val ok = runCatching { check(this) }.isSuccess
            jobFinished(params, !ok)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = true

    companion object {
        private fun snapshot(context: Context) = File(context.filesDir, "installed.json")
        private fun prefs(context: Context) = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

        fun remember(context: Context, installed: Map<String, String>) =
            snapshot(context).writeText(JSONObject(installed).toString())

        fun enabled(context: Context) = prefs(context).getBoolean("on", false)

        fun setEnabled(context: Context, on: Boolean) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            prefs(context).edit().putBoolean("on", on).remove("told").apply()
            if (!on) return scheduler.cancel(JOB_ID)
            scheduler.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(context, UpdateCheck::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(24L * 60 * 60 * 1000)
                    .setPersisted(true)
                    .build(),
            )
        }

        private fun check(context: Context) {
            val file = snapshot(context)
            if (!file.exists()) return
            val json = JSONObject(file.readText())
            val installed = json.keys().asSequence().associateWith { json.getString(it) }
            val conn = URL(Mirror.GLOBAL.url).openConnection().apply { connectTimeout = 15_000; readTimeout = 30_000 }
            val apps = parseRegistry(conn.getInputStream().use { it.readBytes() }.decodeToString())
            val updates = updatesFor(apps, installed)
            // Say it once for each new set of updates, not every day.
            val key = updates.joinToString { n -> n + " " + apps.first { it.name == n }.version }
            if (key == prefs(context).getString("told", "")) return
            val manager = context.getSystemService(NotificationManager::class.java)
            if (updates.isNotEmpty()) {
                manager.createNotificationChannel(NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_DEFAULT))
                val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
                manager.notify(
                    JOB_ID,
                    android.app.Notification.Builder(context, CHANNEL)
                        .setSmallIcon(android.R.drawable.stat_sys_download_done)
                        .setContentTitle(if (updates.size == 1) "1 Cardputer app has an update" else "${updates.size} Cardputer apps have updates")
                        .setContentText(updates.joinToString())
                        .setContentIntent(open)
                        .setAutoCancel(true)
                        .build(),
                )
            } else manager.cancel(JOB_ID)
            prefs(context).edit().putString("told", key).apply()
        }
    }
}
