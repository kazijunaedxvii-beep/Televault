package com.example.core.update

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import com.example.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class InstalledAppVersion(
    val versionName: String,
    val versionCode: Long
)

data class RemoteReleaseInfo(
    val versionName: String,
    val versionCode: Long?,
    val releaseNotes: String,
    val releaseUrl: String?,
    val apkDownloadUrl: String?,
    val sha256: String?,
    val publishedAt: String?
)

sealed interface AppUpdateCheckState {
    data object Idle : AppUpdateCheckState
    data object Checking : AppUpdateCheckState
    data class UpToDate(val currentVersion: InstalledAppVersion) : AppUpdateCheckState
    data class UpdateAvailable(
        val currentVersion: InstalledAppVersion,
        val remoteRelease: RemoteReleaseInfo
    ) : AppUpdateCheckState
    data class NotConfigured(val message: String) : AppUpdateCheckState
    data class Error(val message: String) : AppUpdateCheckState
}

object UpdateVersionComparator {

    fun parseSemVerParts(rawVersion: String): List<Int> {
        val cleaned = rawVersion.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
        if (cleaned.isBlank()) return emptyList()
        return cleaned.split('.')
            .mapNotNull { part -> part.filter { it.isDigit() }.toIntOrNull() }
    }

    fun compareVersionNames(remote: String, local: String): Int {
        val remoteParts = parseSemVerParts(remote)
        val localParts = parseSemVerParts(local)
        if (remoteParts.isEmpty() || localParts.isEmpty()) {
            return remote.trim().compareTo(local.trim(), ignoreCase = true)
        }
        val maxLen = maxOf(remoteParts.size, localParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val l = localParts.getOrElse(i) { 0 }
            if (r != l) return r.compareTo(l)
        }
        return 0
    }

    fun isRemoteNewer(
        installed: InstalledAppVersion,
        remote: RemoteReleaseInfo
    ): Boolean {
        if (remote.versionCode != null && remote.versionCode > 0L) {
            if (remote.versionCode != installed.versionCode) {
                return remote.versionCode > installed.versionCode
            }
        }
        return compareVersionNames(remote.versionName, installed.versionName) > 0
    }
}

object AppUpdateManifestParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseRemoteRelease(body: String): RemoteReleaseInfo {
        val element = json.parseToJsonElement(body).jsonObject
        return if (element.containsKey("tag_name") || element.containsKey("assets")) {
            parseGitHubRelease(element)
        } else {
            parseCustomManifest(element)
        }
    }

    private fun parseGitHubRelease(obj: JsonObject): RemoteReleaseInfo {
        val tagName = obj["tag_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val rawName = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val versionName = tagName.ifBlank { rawName }.removePrefix("v").removePrefix("V")
        require(versionName.isNotBlank()) { "Release metadata did not specify a version tag" }

        val htmlUrl = sanitizeHttpsUrl(obj["html_url"]?.jsonPrimitive?.contentOrNull)
        val bodyText = obj["body"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val publishedAt = obj["published_at"]?.jsonPrimitive?.contentOrNull?.trim()

        val assets = (obj["assets"] as? JsonArray).orEmpty()
        val apkAssetUrl = assets.firstNotNullOfOrNull { item ->
            val assetObj = runCatching { item.jsonObject }.getOrNull() ?: return@firstNotNullOfOrNull null
            val assetName = assetObj["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val url = sanitizeHttpsUrl(assetObj["browser_download_url"]?.jsonPrimitive?.contentOrNull)
            if (url != null && assetName.endsWith(".apk", ignoreCase = true)) url else null
        }

        val versionCode = obj["versionCode"]?.jsonPrimitive?.longOrNull
        val sha256 = obj["sha256"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.length == 64 }

        return RemoteReleaseInfo(
            versionName = versionName,
            versionCode = versionCode,
            releaseNotes = bodyText,
            releaseUrl = htmlUrl,
            apkDownloadUrl = apkAssetUrl,
            sha256 = sha256,
            publishedAt = publishedAt
        )
    }

    private fun parseCustomManifest(obj: JsonObject): RemoteReleaseInfo {
        val versionName = (obj["versionName"] ?: obj["version"] ?: obj["latestVersion"])
            ?.jsonPrimitive?.contentOrNull?.trim()?.removePrefix("v")?.removePrefix("V").orEmpty()
        require(versionName.isNotBlank()) { "Update manifest missing versionName" }
        val versionCode = (obj["versionCode"] ?: obj["buildNumber"])?.jsonPrimitive?.longOrNull
        val releaseNotes = (obj["releaseNotes"] ?: obj["notes"] ?: obj["changelog"])
            ?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val releaseUrl = sanitizeHttpsUrl((obj["releaseUrl"] ?: obj["pageUrl"])?.jsonPrimitive?.contentOrNull)
        val apkUrl = sanitizeHttpsUrl((obj["apkUrl"] ?: obj["downloadUrl"])?.jsonPrimitive?.contentOrNull)
        val sha256 = obj["sha256"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.length == 64 }
        val publishedAt = obj["publishedAt"]?.jsonPrimitive?.contentOrNull?.trim()
        return RemoteReleaseInfo(
            versionName = versionName,
            versionCode = versionCode,
            releaseNotes = releaseNotes,
            releaseUrl = releaseUrl,
            apkDownloadUrl = apkUrl,
            sha256 = sha256,
            publishedAt = publishedAt
        )
    }

    fun sanitizeHttpsUrl(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return if (trimmed.startsWith("https://", ignoreCase = true)) trimmed else null
    }
}

@Singleton
class AppUpdateChecker @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun getInstalledVersion(): InstalledAppVersion {
        return runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, 0)
            }
            InstalledAppVersion(
                versionName = info.versionName?.takeIf { it.isNotBlank() } ?: BuildConfig.VERSION_NAME,
                versionCode = PackageInfoCompat.getLongVersionCode(info)
            )
        }.getOrElse {
            InstalledAppVersion(
                versionName = BuildConfig.VERSION_NAME,
                versionCode = BuildConfig.VERSION_CODE.toLong()
            )
        }
    }

    suspend fun checkForUpdates(
        feedUrlOverride: String? = null
    ): AppUpdateCheckState = withContext(Dispatchers.IO) {
        val configuredUrl = (feedUrlOverride ?: BuildConfig.APP_UPDATE_URL).trim()
        if (configuredUrl.isBlank()) {
            return@withContext AppUpdateCheckState.NotConfigured(
                "No update endpoint configured. Set APP_UPDATE_URL in .env to a GitHub Releases API or HTTPS JSON manifest URL."
            )
        }
        if (!configuredUrl.startsWith("https://", ignoreCase = true)) {
            return@withContext AppUpdateCheckState.Error(
                "Update endpoint must use HTTPS."
            )
        }
        if (!hasNetworkConnectivity()) {
            return@withContext AppUpdateCheckState.Error(
                "No active internet connection. Connect to Wi-Fi or mobile data and retry."
            )
        }

        val currentVersion = getInstalledVersion()
        return@withContext try {
            val request = Request.Builder()
                .url(configuredUrl)
                .header("Accept", "application/vnd.github+json, application/json")
                .header("User-Agent", "TeleVault-Android/${currentVersion.versionName}")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext AppUpdateCheckState.Error(
                        "Update server returned HTTP ${response.code}."
                    )
                }
                val body = response.body?.string()?.trim().orEmpty()
                if (body.isBlank()) {
                    return@withContext AppUpdateCheckState.Error(
                        "Update server returned an empty response."
                    )
                }
                val remote = AppUpdateManifestParser.parseRemoteRelease(body)
                if (remote.apkDownloadUrl == null && remote.releaseUrl == null) {
                    return@withContext AppUpdateCheckState.Error(
                        "Latest release ${remote.versionName} does not include an HTTPS download or release link."
                    )
                }
                if (UpdateVersionComparator.isRemoteNewer(currentVersion, remote)) {
                    AppUpdateCheckState.UpdateAvailable(currentVersion, remote)
                } else {
                    AppUpdateCheckState.UpToDate(currentVersion)
                }
            }
        } catch (ioe: IOException) {
            AppUpdateCheckState.Error(
                ioe.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Could not reach the update server."
            )
        } catch (t: Throwable) {
            AppUpdateCheckState.Error(
                t.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Invalid update manifest received."
            )
        }
    }

    private fun hasNetworkConnectivity(): Boolean {
        return runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)
    }
}
