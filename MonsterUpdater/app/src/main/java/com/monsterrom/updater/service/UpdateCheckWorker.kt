package com.monsterrom.updater.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.monsterrom.updater.R
import com.monsterrom.updater.data.PrefManager
import com.monsterrom.updater.data.RomUpdateInfo
import com.monsterrom.updater.ui.MainActivity
import com.monsterrom.updater.utils.SystemUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val prefs = PrefManager(applicationContext)
        val device = if (prefs.simEnabled) prefs.simDevice else SystemUtils.getDeviceCodename()
        val currentVersion = if (prefs.simEnabled) prefs.simVersion else SystemUtils.getInstalledVersion()
        fun fetchBody(targetUrl: String): String {
            var conn: HttpURLConnection? = null
            try {
                conn = SystemUtils.openHttpConnectionWithRedirects(targetUrl, 15_000, 15_000)
                if (conn.responseCode !in 200..299) {
                    throw IllegalStateException("HTTP ${conn.responseCode}")
                }
                val rawBody = conn.inputStream.bufferedReader().use { it.readText() }
                return prefs.decodeManifestBody(rawBody)
            } finally {
                conn?.disconnect()
            }
        }

        try {
            val info = if (prefs.isPreReleaseChannel()) {
                val relResult = runCatching { fetchBody(prefs.resolveReleaseJsonUrl(device)) }
                val preResult = runCatching { fetchBody(prefs.resolvePreReleaseJsonUrl(device)) }
                if (relResult.isFailure && preResult.isFailure) return@withContext Result.retry()
                val relMatch = relResult.getOrNull()?.let { RomUpdateInfo.findMatchingUpdate(it, currentVersion) }
                val preMatch = preResult.getOrNull()?.let { RomUpdateInfo.findMatchingUpdate(it, currentVersion) }
                RomUpdateInfo.pickNewerUpdate(relMatch, preMatch)
            } else {
                val body = fetchBody(prefs.resolveJsonUrl(device))
                RomUpdateInfo.findMatchingUpdate(body, currentVersion)
            }
            if (info != null) {
                prefs.savePendingUpdateInfo(info)
                notifyUpdate(info.romVersion)
            }
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    private fun notifyUpdate(version: String) {
        notifyUpdate(applicationContext, version)
    }

    companion object {
        private const val WORK_NAME = "monster_ota_periodic_check"

        fun notifyUpdate(context: Context, version: String) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val channelId = "monster_ota_notify"
            if (nm.getNotificationChannel(channelId) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        channelId,
                        context.getString(R.string.notif_channel_name),
                        NotificationManager.IMPORTANCE_DEFAULT
                    )
                )
            }
            val pi = PendingIntent.getActivity(
                context,
                1,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notif = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(dev.oneuiproject.oneui.R.drawable.ic_oui_creatures)
                .setColor(context.getColor(R.color.monster_accent))
                .setContentTitle(context.getString(R.string.notif_update_title, version))
                .setContentText(context.getString(R.string.notif_update_text))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            nm.notify(1002, notif)
        }

        fun schedule(context: Context, intervalDays: Long) {
            val wm = WorkManager.getInstance(context)
            if (intervalDays <= 0) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }
            val req = PeriodicWorkRequestBuilder<UpdateCheckWorker>(intervalDays, TimeUnit.DAYS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }
}
