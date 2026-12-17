package com.example.domain.update

import android.net.Uri
import com.example.BuildConfig
import com.example.data.preferences.AppPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL

sealed interface AppUpdateStatus {
    data object Idle : AppUpdateStatus
    data object Checking : AppUpdateStatus
    data class UpToDate(val currentVersion: String) : AppUpdateStatus
    data class UpdateAvailable(
        val latestTag: String,
        val releaseName: String,
        val releaseNotes: String,
        val apkDownloadUrl: String?,
        val releasePageUrl: String,
    ) : AppUpdateStatus
    data class Error(val message: String) : AppUpdateStatus
}

object AppUpdateChecker {

    private val allowedDownloadHosts = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com",
    )

    fun isSafeGithubUrl(urlString: String?): Boolean {
        if (urlString.isNullOrBlank()) return false
        val uri = runCatching { Uri.parse(urlString) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
        return allowedDownloadHosts.any { host == it || host.endsWith(".$it") }
    }

    suspend fun checkLatestRelease(rawRepoSlug: String): AppUpdateStatus = withContext(Dispatchers.IO) {
        val repo = AppPreferences.normalizeRepoSlug(rawRepoSlug)
        if (repo.isEmpty()) {
            return@withContext AppUpdateStatus.Error(
                "Enter your GitHub repository in owner/repo format first."
            )
        }

        val apiUrl = "https://api.github.com/repos/$repo/releases/latest"
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 15_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "RecordVault-Android/${BuildConfig.VERSION_NAME}")
            }

            val code = conn.responseCode
            if (code == 404) {
                return@withContext AppUpdateStatus.Error(
                    "No published GitHub Releases found for $repo yet. Push a tag like v1.1 to publish an APK release."
                )
            }
            if (code !in 200..299) {
                return@withContext AppUpdateStatus.Error("GitHub returned HTTP $code")
            }

            val body = conn.inputStream.bufferedReader().use(BufferedReader::readText)
            val json = JSONObject(body)
            val tagName = json.optString("tag_name", "").trim()
            val releaseName = json.optString("name", tagName).trim().ifBlank { tagName }
            val releaseNotes = json.optString("body", "").trim().take(400)
            val htmlUrl = json.optString("html_url", "https://github.com/$repo/releases/latest")
                .takeIf { isSafeGithubUrl(it) }
                ?: "https://github.com/$repo/releases/latest"

            var apkUrl: String? = null
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "")
                    val dlUrl = asset.optString("browser_download_url", "")
                    if (name.endsWith(".apk", ignoreCase = true) && isSafeGithubUrl(dlUrl)) {
                        // Prefer release APK if both debug & release exist
                        if (apkUrl == null || name.contains("release", ignoreCase = true)) {
                            apkUrl = dlUrl
                        }
                    }
                }
            }

            if (tagName.isNotBlank() && isRemoteVersionNewer(tagName, BuildConfig.VERSION_NAME)) {
                AppUpdateStatus.UpdateAvailable(
                    latestTag = tagName,
                    releaseName = releaseName,
                    releaseNotes = releaseNotes,
                    apkDownloadUrl = apkUrl,
                    releasePageUrl = htmlUrl,
                )
            } else {
                AppUpdateStatus.UpToDate(
                    currentVersion = "${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})"
                )
            }
        } catch (e: Exception) {
            AppUpdateStatus.Error("Update check failed: ${e.message ?: "Network error"}")
        } finally {
            conn?.disconnect()
        }
    }

    internal fun isRemoteVersionNewer(remoteTag: String, localVersion: String): Boolean {
        val remoteParts = parseNumericParts(remoteTag)
        val localParts = parseNumericParts(localVersion)
        if (remoteParts.isEmpty() || localParts.isEmpty()) {
            return remoteTag.trim().removePrefix("v") != localVersion.trim().removePrefix("v")
        }
        val maxLen = maxOf(remoteParts.size, localParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val l = localParts.getOrElse(i) { 0 }
            if (r > l) return true
            if (r < l) return false
        }
        return false
    }

    private fun parseNumericParts(version: String): List<Int> {
        return Regex("\\d+").findAll(version).mapNotNull { it.value.toIntOrNull() }.toList()
    }
}
