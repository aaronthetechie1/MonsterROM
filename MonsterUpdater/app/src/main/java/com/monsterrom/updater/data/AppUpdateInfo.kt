package com.monsterrom.updater.data

import org.json.JSONObject

data class AppUpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val downloadUrl: String,
    val sha256: String = "",
    val changelog: String = ""
) {
    companion object {
        fun fromJson(raw: String): AppUpdateInfo {
            val json = JSONObject(raw)
            return AppUpdateInfo(
                versionCode = json.optInt("versionCode", 0),
                versionName = json.optString("versionName", ""),
                downloadUrl = json.optString("downloadUrl", ""),
                sha256 = json.optString("sha256", "").trim().lowercase(),
                changelog = json.optString("changelog", "").trim()
            )
        }
    }
}
