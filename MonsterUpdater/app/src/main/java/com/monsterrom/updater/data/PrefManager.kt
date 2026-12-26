package com.monsterrom.updater.data

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager

class PrefManager(context: Context) {
    private val prefs: SharedPreferences =
        PreferenceManager.getDefaultSharedPreferences(context.applicationContext)

    var jsonUrlTemplate: String
        get() {
            val saved = prefs.getString(KEY_JSON_URL, DEFAULT_JSON_URL).orEmpty().ifBlank { DEFAULT_JSON_URL }
            return if (saved == LEGACY_JSON_URL) DEFAULT_JSON_URL else saved
        }
        set(value) { prefs.edit().putString(KEY_JSON_URL, value).apply() }

    val wifiOnly: Boolean
        get() = prefs.getBoolean(KEY_WIFI_ONLY, true)

    val checkIntervalDays: Long
        get() = prefs.getString(KEY_AUTO_CHECK, "1")?.toLongOrNull() ?: 1L

    var debugUnlocked: Boolean
        get() = prefs.getBoolean(KEY_DEBUG_UNLOCKED, false)
        set(value) { prefs.edit().putBoolean(KEY_DEBUG_UNLOCKED, value).apply() }

    val simEnabled: Boolean
        get() = prefs.getBoolean(KEY_SIM_ENABLED, false)

    val simDevice: String
        get() = prefs.getString(KEY_SIM_DEVICE, "o1s").orEmpty().ifBlank { "o1s" }

    val simVersion: String
        get() = prefs.getString(KEY_SIM_LATEST, "9.6.0-b11cfe87").orEmpty().ifBlank { "9.6.0-b11cfe87" }

    var downloadedZipPath: String?
        get() = prefs.getString(KEY_DOWNLOADED_PATH, null)
        set(value) { prefs.edit().putString(KEY_DOWNLOADED_PATH, value).apply() }

    var downloadedVersion: String?
        get() = prefs.getString(KEY_DOWNLOADED_VERSION, null)
        set(value) { prefs.edit().putString(KEY_DOWNLOADED_VERSION, value).apply() }

    var downloadedFromBuild: String?
        get() = prefs.getString(KEY_DOWNLOADED_FROM_BUILD, null)
        set(value) { prefs.edit().putString(KEY_DOWNLOADED_FROM_BUILD, value).apply() }

    var lastInstalledLatest: Long
        get() = prefs.getLong(KEY_LAST_INSTALLED_LATEST, 0L)
        set(value) { prefs.edit().putLong(KEY_LAST_INSTALLED_LATEST, value).apply() }

    var lastInstalledChangelog: String?
        get() = prefs.getString(KEY_LAST_INSTALLED_CHANGELOG, null)
        set(value) { prefs.edit().putString(KEY_LAST_INSTALLED_CHANGELOG, value).apply() }

    var lastInstalledSize: String?
        get() = prefs.getString(KEY_LAST_INSTALLED_SIZE, null)
        set(value) { prefs.edit().putString(KEY_LAST_INSTALLED_SIZE, value).apply() }

    var lastInstalledTimeMs: Long
        get() = prefs.getLong(KEY_LAST_INSTALLED_TIME_MS, 0L)
        set(value) { prefs.edit().putLong(KEY_LAST_INSTALLED_TIME_MS, value).apply() }

    var lastInstalledTimeVersion: String?
        get() = prefs.getString(KEY_LAST_INSTALLED_TIME_VERSION, null)
        set(value) { prefs.edit().putString(KEY_LAST_INSTALLED_TIME_VERSION, value).apply() }

    var lastInstallTriggerTimeMs: Long
        get() = prefs.getLong(KEY_LAST_INSTALL_TRIGGER_TIME_MS, 0L)
        set(value) { prefs.edit().putLong(KEY_LAST_INSTALL_TRIGGER_TIME_MS, value).commit() }

    var lastInstallTriggerFromVersion: String?
        get() = prefs.getString(KEY_LAST_INSTALL_TRIGGER_FROM_VERSION, null)
        set(value) { prefs.edit().putString(KEY_LAST_INSTALL_TRIGGER_FROM_VERSION, value).commit() }

    fun savePendingUpdateInfo(info: RomUpdateInfo) {
        prefs.edit()
            .putString(KEY_PENDING_NAME, info.romName)
            .putString(KEY_PENDING_DEVICE, info.romDevice)
            .putString(KEY_PENDING_VERSION, info.romVersion)
            .putLong(KEY_PENDING_LATEST, info.romLatest)
            .putString(KEY_PENDING_CHANGELOG, info.changelogMd)
            .putString(KEY_PENDING_URL, info.downloadUrl)
            .putString(KEY_PENDING_SIZE, info.fileSize)
            .putString(KEY_PENDING_SHA256, info.sha256)
            .putString(KEY_PENDING_DATE, info.romDate)
            .putString(KEY_PENDING_ZIP_NAME, info.zipName)
            .apply()
    }

    fun getPendingUpdateInfo(): RomUpdateInfo? {
        val version = prefs.getString(KEY_PENDING_VERSION, null).orEmpty()
        if (version.isBlank()) return null
        return RomUpdateInfo(
            romName = prefs.getString(KEY_PENDING_NAME, "MonsterROM").orEmpty().ifBlank { "MonsterROM" },
            romDevice = prefs.getString(KEY_PENDING_DEVICE, "").orEmpty(),
            romVersion = version,
            romLatest = prefs.getLong(KEY_PENDING_LATEST, 0L),
            bannerImg = "",
            changelogMd = prefs.getString(KEY_PENDING_CHANGELOG, "").orEmpty(),
            downloadUrl = prefs.getString(KEY_PENDING_URL, "").orEmpty(),
            fileSize = prefs.getString(KEY_PENDING_SIZE, "").orEmpty(),
            sha256 = prefs.getString(KEY_PENDING_SHA256, "").orEmpty(),
            romDate = prefs.getString(KEY_PENDING_DATE, "").orEmpty(),
            zipName = prefs.getString(KEY_PENDING_ZIP_NAME, "").orEmpty(),
        )
    }

    var updateChannel: String
        get() = prefs.getString(KEY_UPDATE_CHANNEL, CHANNEL_RELEASE).orEmpty().ifBlank { CHANNEL_RELEASE }
        set(value) { prefs.edit().putString(KEY_UPDATE_CHANNEL, value).apply() }

    var internalTestKeyBase64: String?
        get() = prefs.getString(KEY_INTERNAL_TEST_KEY, null)
        set(value) { prefs.edit().putString(KEY_INTERNAL_TEST_KEY, value).apply() }

    var internalTestPwEncBase64: String?
        get() = prefs.getString(KEY_INTERNAL_TEST_PW_ENC, null)
        set(value) { prefs.edit().putString(KEY_INTERNAL_TEST_PW_ENC, value).apply() }

    fun isPreReleaseChannel(): Boolean = updateChannel == CHANNEL_PRE_RELEASE

    fun isInternalTestChannel(): Boolean = updateChannel == CHANNEL_INTERNAL_TEST

    fun clearInternalTestAuth() {
        prefs.edit()
            .remove(KEY_INTERNAL_TEST_KEY)
            .remove(KEY_INTERNAL_TEST_PW_ENC)
            .apply()
    }

    fun resolveReleaseJsonUrl(deviceCodename: String): String {
        val raw = jsonUrlTemplate.trim()
        val resolved = if (raw.contains("{device}")) {
            raw.replace("{device}", deviceCodename)
        } else {
            raw
        }
        return appendCacheBuster(resolved)
    }

    fun resolvePreReleaseJsonUrl(deviceCodename: String): String {
        return appendCacheBuster(DEFAULT_PRE_RELEASE_JSON_URL.replace("{device}", deviceCodename))
    }

    fun resolveJsonUrl(deviceCodename: String): String {
        return when {
            isInternalTestChannel() -> resolveInternalTestJsonUrl(deviceCodename)
            isPreReleaseChannel() -> resolvePreReleaseJsonUrl(deviceCodename)
            else -> resolveReleaseJsonUrl(deviceCodename)
        }
    }

    fun resolveInternalTestJsonUrl(deviceCodename: String): String {
        return appendCacheBuster(DEFAULT_INTERNAL_TEST_JSON_URL.replace("{device}", deviceCodename))
    }

    private fun appendCacheBuster(url: String): String {
        val sep = if (url.contains("?")) "&" else "?"
        return "${url}${sep}t=${System.currentTimeMillis()}"
    }

    fun decodeManifestBody(rawBody: String): String {
        if (isInternalTestChannel() && ChannelCrypto.isEncryptedPayload(rawBody)) {
            val storedKey = internalTestKeyBase64
            if (!storedKey.isNullOrBlank()) {
                try {
                    return ChannelCrypto.decryptPayloadWithStoredKey(rawBody, storedKey)
                } catch (_: Exception) {
                    // Salt or key changed on server; fall back to Keystore-protected password below.
                }
            }
            val encPw = internalTestPwEncBase64
            val password = encPw?.let { ChannelCrypto.decryptPasswordFromStorage(it) }
            if (!password.isNullOrEmpty()) {
                try {
                    val (plain, newKeyB64) = ChannelCrypto.decryptPayloadWithPassword(rawBody, password)
                    internalTestKeyBase64 = newKeyB64
                    return plain
                } catch (_: Exception) {
                    // Password changed on server.
                }
            }
            clearInternalTestAuth()
            updateChannel = CHANNEL_RELEASE
            throw ChannelAuthException("Internal Test authentication expired or password changed")
        }
        return rawBody
    }

    companion object {
        const val KEY_JSON_URL = "json_url"
        const val KEY_WIFI_ONLY = "download_over_wifi"
        const val KEY_AUTO_CHECK = "update_check_interval"
        const val KEY_DEBUG_UNLOCKED = "debug_unlocked"
        const val KEY_CAT_DEBUG = "cat_debug_settings"
        const val KEY_SIM_ENABLED = "sim_enabled"
        const val KEY_SIM_DEVICE = "sim_device"
        const val KEY_SIM_LATEST = "sim_latest"
        private const val KEY_DOWNLOADED_PATH = "downloaded_zip_path"
        private const val KEY_DOWNLOADED_VERSION = "downloaded_rom_version"
        private const val KEY_DOWNLOADED_FROM_BUILD = "downloaded_from_build"
        private const val KEY_LAST_INSTALLED_LATEST = "last_installed_latest"
        private const val KEY_LAST_INSTALLED_CHANGELOG = "last_installed_changelog"
        private const val KEY_LAST_INSTALLED_SIZE = "last_installed_size"
        private const val KEY_PENDING_NAME = "pending_update_name"
        private const val KEY_PENDING_DEVICE = "pending_update_device"
        private const val KEY_PENDING_VERSION = "pending_update_version"
        private const val KEY_PENDING_LATEST = "pending_update_latest"
        private const val KEY_PENDING_CHANGELOG = "pending_update_changelog"
        private const val KEY_PENDING_URL = "pending_update_url"
        private const val KEY_PENDING_SIZE = "pending_update_size"
        private const val KEY_PENDING_SHA256 = "pending_update_sha256"
        private const val KEY_PENDING_DATE = "pending_update_date"
        private const val KEY_PENDING_ZIP_NAME = "pending_update_zip_name"

        private const val LEGACY_JSON_URL =
            "https://raw.githubusercontent.com/aaronthetechie1/MonsterROM/seventeenQPR2/ota/update_{device}.json"

        const val CHANNEL_RELEASE = "release"
        const val CHANNEL_PRE_RELEASE = "pre_release"
        const val CHANNEL_INTERNAL_TEST = "internal_test"
        private const val KEY_UPDATE_CHANNEL = "update_channel"
        private const val KEY_INTERNAL_TEST_KEY = "internal_test_key_b64"
        private const val KEY_INTERNAL_TEST_PW_ENC = "internal_test_pw_enc_b64"
        private const val KEY_LAST_INSTALLED_TIME_MS = "last_installed_time_ms"
        private const val KEY_LAST_INSTALLED_TIME_VERSION = "last_installed_time_version"
        private const val KEY_LAST_INSTALL_TRIGGER_TIME_MS = "last_install_trigger_time_ms"
        private const val KEY_LAST_INSTALL_TRIGGER_FROM_VERSION = "last_install_trigger_from_version"

        const val DEFAULT_JSON_URL =
            "https://raw.githubusercontent.com/aaronthetechie1/MonsterROM/updater/ota/update_{device}.json"

        const val DEFAULT_PRE_RELEASE_JSON_URL =
            "https://raw.githubusercontent.com/aaronthetechie1/MonsterROM/updater/ota/prerelease/update_{device}.json"

        const val DEFAULT_INTERNAL_TEST_JSON_URL =
            "https://raw.githubusercontent.com/aaronthetechie1/MonsterROM/updater/ota/internal/update_{device}.json"

        const val DEFAULT_APP_UPDATE_URL =
            "https://raw.githubusercontent.com/aaronthetechie1/MonsterROM/updater/updater.json"
    }
}
