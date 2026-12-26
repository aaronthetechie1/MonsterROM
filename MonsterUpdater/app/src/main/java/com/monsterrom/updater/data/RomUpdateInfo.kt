package com.monsterrom.updater.data

import android.net.Uri
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import org.json.JSONObject

data class RomUpdateInfo(
    val romName: String,
    val romDevice: String,
    val romVersion: String,
    val romLatest: Long,
    val bannerImg: String,
    val changelogMd: String,
    val downloadUrl: String,
    val fileSize: String,
    val sha256: String,
    val romDate: String,
    val zipName: String = "",
    val sourceVersion: String = "",
    val targetVersion: String = "",
) {
    companion object {
        private fun extractZipName(obj: JSONObject, downloadUrl: String): String {
            val explicit = obj.optString("zip_name", "").trim()
            if (explicit.isNotBlank()) return explicit
            if (downloadUrl.isBlank()) return ""
            val segs = runCatching { Uri.parse(downloadUrl).pathSegments }.getOrNull().orEmpty()
            return segs.lastOrNull { it.endsWith(".zip", ignoreCase = true) }.orEmpty()
        }

        private fun parseItem(obj: JSONObject, root: JSONObject): RomUpdateInfo {
            val downloadUrl = obj.optString("download_url", "")
            val zipName = extractZipName(obj, downloadUrl)
            val explicitSource = obj.optString("source_version", "").trim()
            val explicitTarget = obj.optString("target_version", "").trim()
            val romVersion = obj.optString("rom_version", "").ifBlank { explicitTarget }
            return RomUpdateInfo(
                romName = obj.optString("rom_name", root.optString("rom_name", "MonsterROM")),
                romDevice = obj.optString("rom_device", root.optString("rom_device", "")),
                romVersion = romVersion,
                romLatest = obj.optLong("rom_latest", root.optLong("rom_latest", 0L)),
                bannerImg = obj.optString("banner_img", root.optString("banner_img", "")),
                changelogMd = obj.optString("changelog_md", ""),
                downloadUrl = downloadUrl,
                fileSize = obj.optString("file_size", ""),
                sha256 = obj.optString("sha256", "").trim(),
                romDate = obj.optString("rom_date", ""),
                zipName = zipName,
                sourceVersion = explicitSource,
                targetVersion = explicitTarget,
            )
        }

        fun parseAll(raw: String): List<RomUpdateInfo> {
            val root = JSONObject(raw)
            val arr = root.optJSONArray("updates")
            if (arr != null) {
                val list = ArrayList<RomUpdateInfo>(arr.length())
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    list.add(parseItem(item, root))
                }
                return list
            }
            return listOf(parseItem(root, root))
        }

        fun findMatchingUpdate(raw: String, currentVersion: String): RomUpdateInfo? {
            val cur = currentVersion.trim()
            if (cur.isBlank()) return null
            val expectedPrefix = "MonsterROM_${cur}-"
            for (info in parseAll(raw)) {
                val z = info.zipName.trim()
                if (z.startsWith(expectedPrefix, ignoreCase = true) && z.endsWith(".zip", ignoreCase = true)) {
                    val rest = z.substring(expectedPrefix.length)
                        .removeSuffix(".zip")
                        .removeSuffix("-sign")
                        .trim()
                    val target = rest.ifBlank { info.targetVersion.ifBlank { info.romVersion } }
                    if (target.isNotBlank() && !target.equals(cur, ignoreCase = true)) {
                        return info.copy(
                            sourceVersion = cur,
                            targetVersion = target,
                            romVersion = target,
                        )
                    }
                }
            }
            return null
        }


        private fun parseNumericVersion(version: String): List<Int> {
            val base = version.trim().substringBefore("-").trim()
            if (base.isBlank()) return emptyList()
            return base.split(".").map { it.trim().toIntOrNull() ?: 0 }
        }

        private fun compareVersionLists(a: List<Int>, b: List<Int>): Int {
            val maxLen = maxOf(a.size, b.size)
            for (i in 0 until maxLen) {
                val va = a.getOrElse(i) { 0 }
                val vb = b.getOrElse(i) { 0 }
                if (va != vb) return va.compareTo(vb)
            }
            return 0
        }

        private fun parseRomDateMillis(dateStr: String): Long {
            val trimmed = dateStr.trim()
            if (trimmed.isBlank()) return 0L
            return runCatching {
                val fmt = SimpleDateFormat("MMMM d, yyyy", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                fmt.parse(trimmed)?.time ?: 0L
            }.getOrDefault(0L)
        }

        fun formatRomDateLocalized(dateStr: String): String {
            val trimmed = dateStr.trim()
            if (trimmed.isBlank()) return ""
            val millis = parseRomDateMillis(trimmed)
            if (millis <= 0L) return trimmed
            val out = java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG, Locale.getDefault()).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            return out.format(java.util.Date(millis))
        }

        fun pickNewerUpdate(release: RomUpdateInfo?, preRelease: RomUpdateInfo?): RomUpdateInfo? {
            if (release == null) return preRelease
            if (preRelease == null) return release

            val verCmp = compareVersionLists(
                parseNumericVersion(preRelease.targetVersion.ifBlank { preRelease.romVersion }),
                parseNumericVersion(release.targetVersion.ifBlank { release.romVersion }),
            )
            if (verCmp != 0) return if (verCmp > 0) preRelease else release

            if (preRelease.romLatest > 0L && release.romLatest > 0L && preRelease.romLatest != release.romLatest) {
                return if (preRelease.romLatest > release.romLatest) preRelease else release
            }

            val preDate = parseRomDateMillis(preRelease.romDate)
            val relDate = parseRomDateMillis(release.romDate)
            if (preDate != relDate) {
                return if (preDate > relDate) preRelease else release
            }

            return preRelease
        }

        fun findInstalledEntry(raw: String, installedVersion: String): RomUpdateInfo? {
            val cur = installedVersion.trim()
            if (cur.isBlank()) return null
            return parseAll(raw).firstOrNull { info ->
                val z = info.zipName.trim()
                val target = info.targetVersion.ifBlank { info.romVersion }
                target.equals(cur, ignoreCase = true) ||
                    z.endsWith("-${cur}-sign.zip", ignoreCase = true) ||
                    z.endsWith("-${cur}.zip", ignoreCase = true)
            }
        }
    }
}
