package com.monsterrom.updater.utils

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Environment
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.io.BufferedReader
import java.io.InputStreamReader
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object SystemUtils {
    fun getSystemProperty(key: String): String {
        return try {
            val proc = Runtime.getRuntime().exec(arrayOf("getprop", key))
            val out = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readLine().orEmpty().trim() }
            proc.destroy()
            out
        } catch (_: Exception) {
            ""
        }
    }

    fun getDeviceCodename(): String {
        return getSystemProperty("ro.unica.device")
            .ifEmpty { getSystemProperty("ro.product.device") }
            .ifEmpty { Build.DEVICE ?: "unknown" }
    }

    fun getInstalledVersion(): String {
        return getSystemProperty("ro.unica.version")
            .ifEmpty { getSystemProperty("ro.build.display.id") }
            .ifEmpty { Build.DISPLAY ?: Build.VERSION.INCREMENTAL ?: "1.0" }
    }

    fun getBuildDateYyyymmdd(): Long {
        val ts = getSystemProperty("ro.unica.timestamp")
            .ifEmpty { getSystemProperty("ro.build.date.utc") }
            .toLongOrNull() ?: (Build.TIME / 1000L)
        val millis = if (ts > 10_000_000_000L) ts else ts * 1000L
        val fmt = SimpleDateFormat("yyyyMMdd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return fmt.format(Date(millis)).toLongOrNull() ?: 0L
    }

    fun getFormattedBuildDate(): String {
        val ts = getSystemProperty("ro.unica.timestamp")
            .ifEmpty { getSystemProperty("ro.build.date.utc") }
            .toLongOrNull() ?: (Build.TIME / 1000L)
        val millis = if (ts > 10_000_000_000L) ts else ts * 1000L
        return DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT, Locale.getDefault()).format(Date(millis))
    }

    fun isWifiConnected(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    fun getDownloadDir(context: Context): File {
        val canUsePublic = Build.VERSION.SDK_INT < Build.VERSION_CODES.R ||
            Environment.isExternalStorageManager()
        if (canUsePublic) {
            val pubDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "MonsterUpdater"
            )
            if ((pubDir.exists() || pubDir.mkdirs()) && pubDir.canWrite()) {
                return pubDir
            }
        }
        val appDir = File(
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir,
            "MonsterUpdater"
        )
        if (!appDir.exists()) appDir.mkdirs()
        return appDir
    }


    private fun normalizeDownloadUrl(rawUrl: String): String {
        val m = Regex(
            "^https?://(?:www\\.)?sourceforge\\.net/projects/([^/]+)/files/(.+?)/download(?:\\?.*)?$",
            RegexOption.IGNORE_CASE,
        ).matchEntire(rawUrl)
        if (m != null) {
            val project = m.groupValues[1]
            val path = m.groupValues[2].trimStart('/')
            return "https://downloads.sourceforge.net/project/$project/$path"
        }
        return rawUrl
    }

    fun openHttpConnectionWithRedirects(
        urlStr: String,
        connectTimeoutMs: Int = 15_000,
        readTimeoutMs: Int = 15_000,
        maxRedirects: Int = 8,
        extraHeaders: Map<String, String> = emptyMap(),
    ): HttpURLConnection {
        var currentUrl = normalizeDownloadUrl(urlStr.trim())
        repeat(maxRedirects + 1) {
            val host = runCatching { URL(currentUrl).host.lowercase(Locale.US) }.getOrDefault("")
            val ua = if ("sourceforge.net" in host) {
                "Wget/1.21.4"
            } else {
                "MonsterUpdater/1.0"
            }
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("User-Agent", ua)
                extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            conn.connect()
            val code = conn.responseCode
            if (code in listOf(
                    HttpURLConnection.HTTP_MOVED_PERM,
                    HttpURLConnection.HTTP_MOVED_TEMP,
                    HttpURLConnection.HTTP_SEE_OTHER,
                    307,
                    308,
                )
            ) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("HTTP $code redirect without Location")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("Too many redirects")
    }
}
