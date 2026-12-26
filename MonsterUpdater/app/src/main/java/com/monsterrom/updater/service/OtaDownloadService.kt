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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.BufferedOutputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicLong

sealed class DownloadState {
    data object Idle : DownloadState()
    data class Downloading(
        val progress: Int,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val speedBytesPerSec: Long = 0L,
    ) : DownloadState()
    data class Paused(val progress: Int, val downloadedBytes: Long, val totalBytes: Long) : DownloadState()
    data object Verifying : DownloadState()
    data class Completed(val filePath: String, val version: String) : DownloadState()
    data class Error(val message: String) : DownloadState()
}

class OtaDownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null
    @Volatile
    private var cancelled = false
    @Volatile
    private var paused = false
    @Volatile
    private var downloadGeneration = 0L

    private data class ParallelState(
        val totalBytes: Long,
        val connections: Int,
        val offsets: LongArray,
    )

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
                startForeground(NOTIF_ID, buildNotification(simulatedPct, getString(R.string.status_downloading)))
                startSimulatedDownload(version)
            }
            ACTION_PAUSE -> {
                pauseCurrentDownload()
            }
            ACTION_CANCEL -> {
                cancelled = true
                paused = false
                downloadGeneration++
                downloadJob?.cancel()
                disconnectAllActiveConnections()
                activeTempFile?.delete()
                activeStateFile?.delete()
                clearActiveTracking()
                simulatedPct = 0
                _state.value = DownloadState.Idle
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun pauseCurrentDownload() {
        paused = true
        cancelled = false
        downloadGeneration++
        downloadJob?.cancel()
        disconnectAllActiveConnections()

        if (isSimulatedRun) {
            val totalBytes = 6_400L * 1024L * 1024L
            val downloaded = (totalBytes * simulatedPct) / 100L
            _state.value = DownloadState.Paused(simulatedPct, downloaded, totalBytes)
        } else {
            val stateFile = activeStateFile
            val offsets = activeSegmentOffsets
            val total = activeTotalBytes
            val conns = activeConnections
            if (stateFile != null && offsets != null && total > 0L && conns > 0) {
                saveParallelState(stateFile, ParallelState(total, conns, offsets.copyOf()))
            }
            val downloaded = activeDownloadedBytes.get().let { if (total > 0L) it.coerceAtMost(total) else it }
            val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
            _state.value = DownloadState.Paused(pct, downloaded, total)
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun disconnectAllActiveConnections() {
        val snapshot = activeHttpConnections.toList()
        activeHttpConnections.clear()
        if (snapshot.isEmpty()) return
        Thread {
            snapshot.forEach { conn ->
                runCatching { conn.disconnect() }
            }
        }.start()
    }

    private fun clearActiveTracking() {
        activeTempFile = null
        activeStateFile = null
        activeTotalBytes = -1L
        activeConnections = 0
        activeSegmentOffsets = null
        activeDownloadedBytes.set(0L)
        isSimulatedRun = false
    }

    private fun saveParallelState(stateFile: File, state: ParallelState) {
        runCatching {
            val content = buildString {
                appendLine("totalBytes=${state.totalBytes}")
                appendLine("connections=${state.connections}")
                appendLine("offsets=${state.offsets.joinToString(",")}")
            }
            stateFile.writeText(content)
        }
    }

    private fun loadParallelState(stateFile: File): ParallelState? {
        if (!stateFile.exists()) return null
        return runCatching {
            val map = mutableMapOf<String, String>()
            stateFile.forEachLine { line ->
                val idx = line.indexOf('=')
                if (idx > 0) {
                    map[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
                }
            }
            val total = map["totalBytes"]?.toLongOrNull() ?: return null
            val conns = map["connections"]?.toIntOrNull() ?: return null
            val offsets = map["offsets"]?.split(',')?.mapNotNull { it.toLongOrNull() }?.toLongArray() ?: return null
            if (total <= 0L || conns <= 0 || offsets.size != conns) return null
            ParallelState(total, conns, offsets)
        }.getOrNull()
    }

    private fun startSimulatedDownload(version: String) {
        cancelled = false
        paused = false
        isSimulatedRun = true
        val gen = ++downloadGeneration
        val startPct = if (simulatedVersion == version && simulatedPct in 1..99) simulatedPct else 0
        simulatedVersion = version
        simulatedPct = startPct
        downloadJob?.cancel()
        downloadJob = serviceScope.launch {
            val totalBytes = 6_400L * 1024L * 1024L
            try {
                var pct = startPct
                var prevBytes = (totalBytes * pct) / 100L
                var prevTimeMs = SystemClock.elapsedRealtime()
                while (pct <= 100) {
                    if (cancelled || paused || gen != downloadGeneration) return@launch
                    simulatedPct = pct
                    val downloaded = (totalBytes * pct) / 100L
                    val nowMs = SystemClock.elapsedRealtime()
                    val dtMs = (nowMs - prevTimeMs).coerceAtLeast(1L)
                    val speedBps = if (downloaded > prevBytes) ((downloaded - prevBytes) * 1000L) / dtMs else 0L
                    prevBytes = downloaded
                    prevTimeMs = nowMs
                    _state.value = DownloadState.Downloading(pct, downloaded, totalBytes, speedBps)
                    updateNotification(pct, "$pct%")
                    if (pct == 100) break
                    kotlinx.coroutines.delay(150L)
                    pct = (pct + 2).coerceAtMost(100)
                }
                if (cancelled || paused || gen != downloadGeneration) return@launch
                simulatedPct = 0
                isSimulatedRun = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                _state.value = DownloadState.Completed("/storage/emulated/0/Download/MonsterUpdater/MonsterROM_${version}.zip", version)
            } catch (_: kotlinx.coroutines.CancellationException) {
                // Cancelled or paused by user
            } finally {
                if (!paused && gen == downloadGeneration) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private fun startDownload(urlStr: String, version: String, expectedSha: String) {
        cancelled = false
        paused = false
        isSimulatedRun = false
        val gen = ++downloadGeneration
        downloadJob?.cancel()
        downloadJob = serviceScope.launch {
            val outDir = SystemUtils.getDownloadDir(applicationContext)
            val outFile = File(outDir, "MonsterROM_${version}.zip")
            val tempFile = File(outDir, "MonsterROM_${version}.zip.part")
            val stateFile = File(outDir, "MonsterROM_${version}.zip.part.state")
            activeTempFile = tempFile
            activeStateFile = stateFile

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

            try {
                if (urlStr.isBlank()) {
                    throw IllegalStateException("Empty download URL")
                }

                val savedParallel = if (tempFile.exists() && tempFile.length() > 0L) {
                    loadParallelState(stateFile)
                } else {
                    null
                }

                // If resuming a parallel download, immediately reflect saved progress in UI
                if (savedParallel != null) {
                    val partSize = savedParallel.totalBytes / savedParallel.connections
                    val savedDownloaded = (0 until savedParallel.connections).sumOf { idx ->
                        val segStart = idx * partSize
                        (savedParallel.offsets[idx] - segStart).coerceAtLeast(0L)
                    }.coerceAtMost(savedParallel.totalBytes)
                    val savedPct = ((savedDownloaded * 100L) / savedParallel.totalBytes).toInt().coerceIn(0, 100)
                    activeTotalBytes = savedParallel.totalBytes
                    activeConnections = savedParallel.connections
                    activeSegmentOffsets = savedParallel.offsets
                    activeDownloadedBytes.set(savedDownloaded)
                    _state.value = DownloadState.Downloading(savedPct, savedDownloaded, savedParallel.totalBytes)
                }

                // Probe to resolve final redirect URL, Range support, and exact total size.
                var probe: ProbeResult? = null
                val probeAttempts = if (savedParallel != null) 3 else 1
                for (attempt in 1..probeAttempts) {
                    if (cancelled || paused || gen != downloadGeneration) return@launch
                    probe = runCatching { probeDownload(urlStr) }.getOrNull()
                    if (probe != null) break
                    if (attempt < probeAttempts) {
                        kotlinx.coroutines.delay(2_000L * attempt)
                    }
                }

                val canResumeParallel = savedParallel != null &&
                    probe != null &&
                    probe.supportsRanges &&
                    probe.totalBytes == savedParallel.totalBytes

                val canStartFreshParallel = savedParallel == null &&
                    probe != null &&
                    probe.supportsRanges &&
                    probe.totalBytes >= 4L * 1024L * 1024L &&
                    (!tempFile.exists() || tempFile.length() == 0L)

                if (canResumeParallel || canStartFreshParallel) {
                    val resumeState = if (canResumeParallel) savedParallel else null
                    val targetConns = resumeState?.connections ?: 4
                    val result = runCatching {
                        downloadParallel(
                            resolvedUrl = probe!!.finalUrl,
                            totalBytes = probe.totalBytes,
                            tempFile = tempFile,
                            stateFile = stateFile,
                            gen = gen,
                            connections = targetConns,
                            initialOffsets = resumeState?.offsets,
                        )
                    }
                    if (paused || gen != downloadGeneration) {
                        return@launch
                    } else if (cancelled) {
                        tempFile.delete()
                        stateFile.delete()
                        clearActiveTracking()
                        _state.value = DownloadState.Idle
                        return@launch
                    } else if (result.isFailure) {
                        // Preserve partial download when resuming so the user can retry later
                        if (resumeState != null) {
                            throw result.exceptionOrNull() ?: IllegalStateException("Download failed")
                        }
                        // Fresh parallel attempt failed unexpectedly: clean up and fall back to single stream
                        tempFile.delete()
                        stateFile.delete()
                        clearActiveTracking()
                        downloadSingleStream(urlStr, tempFile, gen)
                    }
                } else if (savedParallel != null) {
                    // Keep saved partial file instead of wiping progress on transient 503/timeout
                    throw IllegalStateException("Server temporarily unavailable (could not resume). Please try again.")
                } else {
                    downloadSingleStream(urlStr, tempFile, gen)
                }

                if (gen != downloadGeneration || paused) return@launch
                if (cancelled) {
                    tempFile.delete()
                    stateFile.delete()
                    clearActiveTracking()
                    _state.value = DownloadState.Idle
                    return@launch
                }

                stateFile.delete()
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
                        clearActiveTracking()
                        _state.value = DownloadState.Error(getString(R.string.sha_mismatch))
                        return@launch
                    }
                }

                clearActiveTracking()
                val prefs = PrefManager(applicationContext)
                prefs.downloadedZipPath = outFile.absolutePath
                prefs.downloadedVersion = version
                prefs.downloadedFromBuild = "${SystemUtils.getInstalledVersion()}|${Build.FINGERPRINT}"
                _state.value = DownloadState.Completed(outFile.absolutePath, version)
            } catch (e: Exception) {
                if (!cancelled && !paused && gen == downloadGeneration) {
                    // Only delete partial data if we don't have saved parallel progress to resume
                    if (!stateFile.exists()) {
                        tempFile.delete()
                        clearActiveTracking()
                    }
                    _state.value = DownloadState.Error(e.message ?: "Download error")
                }
            } finally {
                runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
                runCatching { if (wifiLock?.isHeld == true) wifiLock.release() }
                if (!paused && gen == downloadGeneration) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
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

    private data class ProbeResult(
        val finalUrl: String,
        val totalBytes: Long,
        val supportsRanges: Boolean,
    )

    private fun probeDownload(urlStr: String): ProbeResult? {
        var conn: HttpURLConnection? = null
        return try {
            conn = SystemUtils.openHttpConnectionWithRedirects(
                urlStr = urlStr,
                connectTimeoutMs = 15_000,
                readTimeoutMs = 20_000,
                extraHeaders = mapOf(
                    "Accept-Encoding" to "identity",
                    "Range" to "bytes=0-0",
                ),
            )
            val code = conn.responseCode
            val contentType = conn.contentType.orEmpty()
            if (contentType.startsWith("text/html", ignoreCase = true)) {
                return null
            }
            val finalUrl = conn.url?.toString().orEmpty().ifBlank { urlStr }
            val contentRange = conn.getHeaderField("Content-Range").orEmpty()
            val totalFromRange = contentRange.substringAfter('/', "").trim().toLongOrNull() ?: -1L
            val acceptRanges = conn.getHeaderField("Accept-Ranges").orEmpty()
            val supportsRanges = (code == HttpURLConnection.HTTP_PARTIAL && totalFromRange > 0L) ||
                acceptRanges.equals("bytes", ignoreCase = true)
            val total = if (totalFromRange > 0L) totalFromRange else conn.contentLengthLong
            ProbeResult(finalUrl = finalUrl, totalBytes = total, supportsRanges = supportsRanges && total > 0L)
        } finally {
            conn?.disconnect()
        }
    }

    private suspend fun downloadParallel(
        resolvedUrl: String,
        totalBytes: Long,
        tempFile: File,
        stateFile: File,
        gen: Long,
        connections: Int,
        initialOffsets: LongArray? = null,
    ) = coroutineScope {
        if (initialOffsets == null) {
            RandomAccessFile(tempFile, "rw").use { raf ->
                raf.setLength(totalBytes)
            }
        }

        val partSize = totalBytes / connections
        val offsets = LongArray(connections) { idx ->
            val segStart = idx * partSize
            val segEnd = if (idx == connections - 1) totalBytes - 1L else ((idx + 1) * partSize) - 1L
            (initialOffsets?.getOrNull(idx) ?: segStart).coerceIn(segStart, segEnd + 1L)
        }
        val initialDownloaded = (0 until connections).sumOf { idx ->
            val segStart = idx * partSize
            (offsets[idx] - segStart).coerceAtLeast(0L)
        }

        activeTotalBytes = totalBytes
        activeConnections = connections
        activeSegmentOffsets = offsets
        activeDownloadedBytes.set(initialDownloaded)
        saveParallelState(stateFile, ParallelState(totalBytes, connections, offsets.copyOf()))

        val lastUiPct = AtomicLong(-1L)
        val lastNotifPct = AtomicLong(-1L)
        val lastEmitMs = AtomicLong(0L)
        val lastPersistMs = AtomicLong(SystemClock.elapsedRealtime())
        var speedSampleBytes = initialDownloaded
        var speedSampleMs = SystemClock.elapsedRealtime()
        var smoothedSpeedBps = 0L
        val emitLock = Any()

        fun emitProgress(force: Boolean = false) {
            if (cancelled || paused || gen != downloadGeneration) return
            val downloaded = activeDownloadedBytes.get().coerceAtMost(totalBytes)
            val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
            val now = SystemClock.elapsedRealtime()
            synchronized(emitLock) {
                val dt = now - speedSampleMs
                if (dt >= 500L) {
                    val deltaBytes = (downloaded - speedSampleBytes).coerceAtLeast(0L)
                    val instSpeed = (deltaBytes * 1000L) / dt
                    smoothedSpeedBps = if (smoothedSpeedBps <= 0L) instSpeed else ((smoothedSpeedBps * 7L + instSpeed * 3L) / 10L)
                    speedSampleBytes = downloaded
                    speedSampleMs = now
                }
                if (force || pct.toLong() != lastUiPct.get() || now - lastEmitMs.get() >= 250L) {
                    lastUiPct.set(pct.toLong())
                    lastEmitMs.set(now)
                    _state.value = DownloadState.Downloading(pct, downloaded, totalBytes, smoothedSpeedBps)
                }
                if (pct.toLong() != lastNotifPct.get() && pct % 2 == 0) {
                    lastNotifPct.set(pct.toLong())
                    updateNotification(pct, "$pct%")
                }
                if (now - lastPersistMs.get() >= 2_000L) {
                    lastPersistMs.set(now)
                    saveParallelState(stateFile, ParallelState(totalBytes, connections, offsets.copyOf()))
                }
            }
        }

        emitProgress(force = true)

        val jobs = (0 until connections).map { idx ->
            val segStart = idx * partSize
            val segEnd = if (idx == connections - 1) totalBytes - 1L else ((idx + 1) * partSize) - 1L
            async(Dispatchers.IO) {
                var offset = offsets[idx]
                val maxRetries = 5
                var attempt = 0
                while (offset <= segEnd && !cancelled && !paused && gen == downloadGeneration) {
                    var segConn: HttpURLConnection? = null
                    try {
                        segConn = SystemUtils.openHttpConnectionWithRedirects(
                            urlStr = resolvedUrl,
                            connectTimeoutMs = 20_000,
                            readTimeoutMs = 60_000,
                            extraHeaders = mapOf(
                                "Accept-Encoding" to "identity",
                                "Range" to "bytes=$offset-$segEnd",
                            ),
                        )
                        activeHttpConnections.add(segConn)
                        val code = segConn.responseCode
                        if (code != HttpURLConnection.HTTP_PARTIAL) {
                            throw IllegalStateException("Expected 206 for segment $idx, got HTTP $code")
                        }
                        segConn.inputStream.use { input ->
                            RandomAccessFile(tempFile, "rw").use { raf ->
                                raf.seek(offset)
                                val buf = ByteArray(262_144)
                                while (offset <= segEnd && !cancelled && !paused && gen == downloadGeneration) {
                                    val toRead = minOf(buf.size.toLong(), segEnd - offset + 1L).toInt()
                                    val n = input.read(buf, 0, toRead)
                                    if (n <= 0 || cancelled || paused || gen != downloadGeneration) break
                                    raf.write(buf, 0, n)
                                    offset += n
                                    offsets[idx] = offset
                                    activeDownloadedBytes.addAndGet(n.toLong())
                                    emitProgress()
                                }
                            }
                        }
                        attempt = 0
                    } catch (e: Exception) {
                        if (cancelled || paused || gen != downloadGeneration || e is kotlinx.coroutines.CancellationException) throw e
                        attempt++
                        if (attempt > maxRetries) throw e
                        val backoffMs = minOf(15_000L, 1_500L shl (attempt - 1))
                        kotlinx.coroutines.delay(backoffMs)
                    } finally {
                        segConn?.let {
                            activeHttpConnections.remove(it)
                            it.disconnect()
                        }
                    }
                }
            }
        }
        jobs.awaitAll()
    }

    private suspend fun downloadSingleStream(urlStr: String, tempFile: File, gen: Long) {
        val maxRetries = 5
        var attempt = 0
        var lastError: Exception? = null
        var conn: HttpURLConnection? = null
        try {
            while (!cancelled && !paused && gen == downloadGeneration) {
                try {
                    val existingBytes = if (tempFile.exists()) tempFile.length() else 0L
                    val headers = buildMap {
                        put("Accept-Encoding", "identity")
                        if (existingBytes > 0L) {
                            put("Range", "bytes=$existingBytes-")
                        }
                    }
                    conn?.let {
                        activeHttpConnections.remove(it)
                        it.disconnect()
                    }
                    conn = SystemUtils.openHttpConnectionWithRedirects(
                        urlStr = urlStr,
                        connectTimeoutMs = 20_000,
                        readTimeoutMs = 60_000,
                        extraHeaders = headers,
                    )
                    activeHttpConnections.add(conn)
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
                    activeTotalBytes = total
                    activeDownloadedBytes.set(downloaded)
                    var lastNotifPct = -1
                    var lastUiPct = -1
                    var lastEmitMs = 0L
                    var speedSampleBytes = downloaded
                    var speedSampleMs = SystemClock.elapsedRealtime()
                    var smoothedSpeedBps = 0L

                    conn.inputStream.use { input ->
                        BufferedOutputStream(FileOutputStream(tempFile, isResume), 512 * 1024).use { output ->
                            val buf = ByteArray(262_144)
                            while (!cancelled && !paused && gen == downloadGeneration) {
                                val n = input.read(buf)
                                if (n <= 0 || cancelled || paused || gen != downloadGeneration) break
                                output.write(buf, 0, n)
                                downloaded += n
                                activeDownloadedBytes.set(downloaded)
                                val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
                                val now = SystemClock.elapsedRealtime()
                                val dt = now - speedSampleMs
                                if (dt >= 500L) {
                                    val deltaBytes = (downloaded - speedSampleBytes).coerceAtLeast(0L)
                                    val instSpeed = (deltaBytes * 1000L) / dt
                                    smoothedSpeedBps = if (smoothedSpeedBps <= 0L) instSpeed else ((smoothedSpeedBps * 7L + instSpeed * 3L) / 10L)
                                    speedSampleBytes = downloaded
                                    speedSampleMs = now
                                }
                                if (pct != lastUiPct || now - lastEmitMs >= 250L) {
                                    lastUiPct = pct
                                    lastEmitMs = now
                                    _state.value = DownloadState.Downloading(pct, downloaded, total, smoothedSpeedBps)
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
                    if (cancelled || paused || gen != downloadGeneration || e is kotlinx.coroutines.CancellationException) throw e
                    lastError = e
                    attempt++
                    if (attempt > maxRetries) throw e
                    val backoffMs = minOf(15_000L, 1_500L shl (attempt - 1))
                    kotlinx.coroutines.delay(backoffMs)
                }
            }
            if (lastError != null && !cancelled && !paused && gen == downloadGeneration) throw lastError
        } finally {
            conn?.disconnect()
        }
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
        const val ACTION_PAUSE = "com.monsterrom.updater.PAUSE_DOWNLOAD"
        const val ACTION_CANCEL = "com.monsterrom.updater.CANCEL_DOWNLOAD"
        const val EXTRA_URL = "url"
        const val EXTRA_VERSION = "version"
        const val EXTRA_SHA256 = "sha256"

        @Volatile
        private var activeTempFile: File? = null
        @Volatile
        private var activeStateFile: File? = null
        @Volatile
        private var activeTotalBytes: Long = -1L
        @Volatile
        private var activeConnections: Int = 0
        @Volatile
        private var activeSegmentOffsets: LongArray? = null
        private val activeDownloadedBytes = AtomicLong(0L)
        private val activeHttpConnections = CopyOnWriteArraySet<HttpURLConnection>()
        @Volatile
        private var isSimulatedRun: Boolean = false
        @Volatile
        private var simulatedPct: Int = 0
        @Volatile
        private var simulatedVersion: String = ""

        private val _state = MutableStateFlow<DownloadState>(DownloadState.Idle)
        val state: StateFlow<DownloadState> = _state

        fun resetState() {
            simulatedPct = 0
            isSimulatedRun = false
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

        fun pause(context: Context) {
            val intent = Intent(context, OtaDownloadService::class.java).apply {
                action = ACTION_PAUSE
            }
            context.startService(intent)
        }

        fun cancel(context: Context) {
            val intent = Intent(context, OtaDownloadService::class.java).apply {
                action = ACTION_CANCEL
            }
            context.startService(intent)
        }
    }
}
