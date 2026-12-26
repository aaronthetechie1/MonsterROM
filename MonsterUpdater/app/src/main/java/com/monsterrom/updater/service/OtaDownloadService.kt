package com.monsterrom.updater.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.monsterrom.updater.R
import com.monsterrom.updater.data.PrefManager
import com.monsterrom.updater.ui.MainActivity
import com.monsterrom.updater.utils.RootUtils
import com.monsterrom.updater.utils.SystemUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.BufferedOutputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

sealed class DownloadState {
    data object Idle : DownloadState()
    data class Downloading(val progress: Int, val downloadedBytes: Long, val totalBytes: Long) : DownloadState()
    data object Verifying : DownloadState()
    data class Completed(val filePath: String, val version: String) : DownloadState()
    data class Error(val message: String) : DownloadState()
}

class OtaDownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null
    @Volatile
    private var cancelled = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val url = intent.getStringExtra(EXTRA_URL) ?: return START_NOT_STICKY
                val version = intent.getStringExtra(EXTRA_VERSION) ?: "update"
                val expectedSha = intent.getStringExtra(EXTRA_SHA256).orEmpty()
                startForeground(NOTIF_ID, buildNotification(0, getString(R.string.status_downloading)))
                startDownload(url, version, expectedSha)
            }
            ACTION_START_SIMULATED -> {
                val version = intent.getStringExtra(EXTRA_VERSION) ?: "9.5.3"
                startForeground(NOTIF_ID, buildNotification(0, getString(R.string.status_downloading)))
                startSimulatedDownload(version)
            }
            ACTION_CANCEL -> {
                cancelled = true
                downloadJob?.cancel()
                _state.value = DownloadState.Idle
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startSimulatedDownload(version: String) {
        cancelled = false
        downloadJob?.cancel()
        downloadJob = serviceScope.launch {
            val totalBytes = 6_400L * 1024L * 1024L
            try {
                for (pct in 0..100 step 2) {
                    if (cancelled) return@launch
                    val downloaded = (totalBytes * pct) / 100L
                    _state.value = DownloadState.Downloading(pct, downloaded, totalBytes)
                    updateNotification(pct, "$pct%")
                    kotlinx.coroutines.delay(150L)
                }
                if (cancelled) return@launch
                stopForeground(STOP_FOREGROUND_REMOVE)
                _state.value = DownloadState.Completed("/storage/emulated/0/Download/MonsterUpdater/MonsterROM_${version}.zip", version)
            } catch (_: kotlinx.coroutines.CancellationException) {
                // Cancelled by user
            } finally {
                if (cancelled) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                }
                stopSelf()
            }
        }
    }

    private fun startDownload(urlStr: String, version: String, expectedSha: String) {
        cancelled = false
        downloadJob?.cancel()
        downloadJob = serviceScope.launch {
            val outDir = SystemUtils.getDownloadDir(applicationContext)
            val outFile = File(outDir, "MonsterROM_${version}.zip")
            val tempFile = File(outDir, "MonsterROM_${version}.zip.part")

            val powerManager = getSystemService(PowerManager::class.java)
            val wakeLock = powerManager?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MonsterUpdater::OtaDownload")?.apply {
                setReferenceCounted(false)
                acquire(60L * 60L * 1000L)
            }
            val wifiManager = applicationContext.getSystemService(WifiManager::class.java)
            @Suppress("DEPRECATION")
            val wifiLock = wifiManager?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "MonsterUpdater::OtaWifi")?.apply {
                setReferenceCounted(false)
                acquire()
            }

            var conn: HttpURLConnection? = null
            try {
                if (urlStr.isBlank()) {
                    throw IllegalStateException("Empty download URL")
                }

                val maxRetries = 5
                var attempt = 0
                var lastError: Exception? = null
                while (!cancelled) {
                    try {
                        val existingBytes = if (tempFile.exists()) tempFile.length() else 0L
                        val headers = buildMap {
                            put("Accept-Encoding", "identity")
                            if (existingBytes > 0L) {
                                put("Range", "bytes=$existingBytes-")
                            }
                        }
                        conn?.disconnect()
                        conn = SystemUtils.openHttpConnectionWithRedirects(
                            urlStr = urlStr,
                            connectTimeoutMs = 20_000,
                            readTimeoutMs = 60_000,
                            extraHeaders = headers,
                        )
                        val code = conn.responseCode
                        if (code == 416 && existingBytes > 0L) {
                            break
                        }
                        if (code !in 200..299) {
                            throw IllegalStateException("HTTP $code")
                        }
                        val contentType = conn.contentType.orEmpty()
                        if (contentType.startsWith("text/html", ignoreCase = true)) {
                            throw IllegalStateException("URL returned HTML instead of ZIP")
                        }

                        val isResume = code == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0L
                        val remaining = conn.contentLengthLong
                        val total = if (remaining > 0L) {
                            if (isResume) existingBytes + remaining else remaining
                        } else {
                            -1L
                        }
                        var downloaded = if (isResume) existingBytes else 0L
                        var lastNotifPct = -1
                        var lastUiPct = -1
                        var lastEmitMs = 0L

                        conn.inputStream.use { input ->
                            BufferedOutputStream(FileOutputStream(tempFile, isResume), 512 * 1024).use { output ->
                                val buf = ByteArray(262_144)
                                while (!cancelled) {
                                    val n = input.read(buf)
                                    if (n <= 0) break
                                    output.write(buf, 0, n)
                                    downloaded += n
                                    val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
                                    val now = SystemClock.elapsedRealtime()
                                    if (pct != lastUiPct || now - lastEmitMs >= 200L) {
                                        lastUiPct = pct
                                        lastEmitMs = now
                                        _state.value = DownloadState.Downloading(pct, downloaded, total)
                                    }
                                    if (pct != lastNotifPct && pct % 2 == 0) {
                                        lastNotifPct = pct
                                        updateNotification(pct, "$pct%")
                                    }
                                }
                                output.flush()
                            }
                        }
                        lastError = null
                        break
                    } catch (e: Exception) {
                        if (cancelled || e is kotlinx.coroutines.CancellationException) throw e
                        lastError = e
                        attempt++
                        if (attempt > maxRetries) throw e
                        val backoffMs = minOf(15_000L, 1_500L shl (attempt - 1))
                        kotlinx.coroutines.delay(backoffMs)
                    }
                }
                if (lastError != null && !cancelled) throw lastError

                if (cancelled) {
                    tempFile.delete()
                    _state.value = DownloadState.Idle
                    return@launch
                }

                if (outFile.exists()) outFile.delete()
                if (!tempFile.renameTo(outFile)) {
                    throw IllegalStateException("Failed to finalize file")
                }

                if (expectedSha.isNotBlank()) {
                    _state.value = DownloadState.Verifying
                    updateNotification(100, getString(R.string.status_verifying))
                    val actual = RootUtils.sha256(outFile)
                    if (!actual.equals(expectedSha, ignoreCase = true)) {
                        outFile.delete()
                        _state.value = DownloadState.Error(getString(R.string.sha_mismatch))
                        return@launch
                    }
                }

                val prefs = PrefManager(applicationContext)
                prefs.downloadedZipPath = outFile.absolutePath
                prefs.downloadedVersion = version
                prefs.downloadedFromBuild = "${SystemUtils.getInstalledVersion()}|${Build.FINGERPRINT}"
                _state.value = DownloadState.Completed(outFile.absolutePath, version)
            } catch (e: Exception) {
                tempFile.delete()
                if (!cancelled) {
                    _state.value = DownloadState.Error(e.message ?: "Download error")
                }
            } finally {
                conn?.disconnect()
                runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
                runCatching { if (wifiLock?.isHeld == true) wifiLock.release() }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.notif_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
    }

    private fun buildNotification(progress: Int, text: String): Notification {
        ensureChannel()
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val nm = getSystemService(NotificationManager::class.java)
        return runCatching {
            val builder = Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(dev.oneuiproject.oneui.R.drawable.ic_oui_creatures)
                .setColor(getColor(R.color.monster_accent))
                .setContentTitle(getString(R.string.app_name))
                .setContentText(text)
                .setContentIntent(pi)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setProgress(100, progress, progress == 0)
            if (Build.VERSION.SDK_INT >= 36 && nm != null) {
                requestPromotedOngoingIfAvailable(builder, nm)
            }
            builder.build()
        }.getOrElse {
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(dev.oneuiproject.oneui.R.drawable.ic_oui_creatures)
                .setColor(getColor(R.color.monster_accent))
                .setContentTitle(getString(R.string.app_name))
                .setContentText(text)
                .setContentIntent(pi)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setProgress(100, progress, progress == 0)
                .build()
        }
    }

    private fun requestPromotedOngoingIfAvailable(
        builder: Notification.Builder,
        manager: NotificationManager,
    ) {
        val canPromote = runCatching {
            manager.javaClass
                .getMethod("canPostPromotedNotifications")
                .invoke(manager) as? Boolean
        }.getOrNull() == true
        if (!canPromote) return
        runCatching {
            builder.javaClass
                .getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType!!)
                .invoke(builder, true)
        }
    }

    private fun updateNotification(progress: Int, text: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIF_ID, buildNotification(progress, text))
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "monster_ota_download"
        private const val NOTIF_ID = 1001
        const val ACTION_START = "com.monsterrom.updater.START_DOWNLOAD"
        const val ACTION_START_SIMULATED = "com.monsterrom.updater.START_SIMULATED_DOWNLOAD"
        const val ACTION_CANCEL = "com.monsterrom.updater.CANCEL_DOWNLOAD"
        const val EXTRA_URL = "url"
        const val EXTRA_VERSION = "version"
        const val EXTRA_SHA256 = "sha256"

        private val _state = MutableStateFlow<DownloadState>(DownloadState.Idle)
        val state: StateFlow<DownloadState> = _state

        fun resetState() {
            _state.value = DownloadState.Idle
        }

        fun start(context: Context, url: String, version: String, sha256: String) {
            val intent = Intent(context, OtaDownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_VERSION, version)
                putExtra(EXTRA_SHA256, sha256)
            }
            context.startForegroundService(intent)
        }

        fun startSimulated(context: Context, version: String) {
            val intent = Intent(context, OtaDownloadService::class.java).apply {
                action = ACTION_START_SIMULATED
                putExtra(EXTRA_VERSION, version)
            }
            context.startForegroundService(intent)
        }

        fun cancel(context: Context) {
            val intent = Intent(context, OtaDownloadService::class.java).apply {
                action = ACTION_CANCEL
            }
            context.startService(intent)
        }
    }
}
