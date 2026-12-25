package com.barokey.keyboard.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val notes: String
)

sealed class UpdateCheckResult {
    data class Available(val info: AppUpdateInfo) : UpdateCheckResult()
    data class UpToDate(val latestVersionName: String) : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

/**
 * Checks GitHub Releases for newer BaroKey builds published by GitHub Actions
 * and handles downloading + launching the Android system package installer.
 */
object UpdateChecker {

    private const val REPO = "Supermanpunch7/barokey-keyboard"
    private const val VERSION_JSON_URL =
        "https://github.com/$REPO/releases/latest/download/version.json"
    private const val LATEST_APK_FALLBACK_URL =
        "https://github.com/$REPO/releases/latest/download/BaroKey-latest.apk"
    private const val GITHUB_API_LATEST_URL =
        "https://api.github.com/repos/$REPO/releases/latest"

    suspend fun checkForUpdate(currentVersionCode: Int): UpdateCheckResult =
        withContext(Dispatchers.IO) {
            try {
                // Primary: fast version.json attached to latest GitHub Release
                val (code, body) = httpGetFollowingRedirects(VERSION_JSON_URL)
                if (code in 200..299 && body.isNotBlank()) {
                    val info = parseVersionJson(body)
                    if (info != null) {
                        return@withContext if (info.versionCode > currentVersionCode) {
                            UpdateCheckResult.Available(info)
                        } else {
                            UpdateCheckResult.UpToDate(info.versionName)
                        }
                    }
                }

                // Fallback: GitHub Releases REST API
                val (apiCode, apiBody) = httpGetFollowingRedirects(GITHUB_API_LATEST_URL)
                if (apiCode in 200..299 && apiBody.isNotBlank()) {
                    val info = parseGitHubReleaseApi(apiBody)
                    if (info != null) {
                        return@withContext if (info.versionCode > currentVersionCode) {
                            UpdateCheckResult.Available(info)
                        } else {
                            UpdateCheckResult.UpToDate(info.versionName)
                        }
                    }
                }

                UpdateCheckResult.Error("업데이트 정보를 불러오지 못했습니다 (HTTP $code)")
            } catch (e: Exception) {
                UpdateCheckResult.Error(e.message ?: "네트워크 오류")
            }
        }

    internal fun parseVersionJson(jsonText: String): AppUpdateInfo? {
        return try {
            val obj = JSONObject(jsonText)
            val versionCode = obj.optInt("versionCode", -1)
            val versionName = obj.optString("versionName", "").trim()
            val apkUrl = obj.optString("apkUrl", "").trim().ifEmpty { LATEST_APK_FALLBACK_URL }
            val notes = obj.optString("notes", "").trim()
            if (versionCode <= 0 || versionName.isEmpty()) return null
            AppUpdateInfo(
                versionCode = versionCode,
                versionName = versionName,
                apkUrl = apkUrl,
                notes = notes
            )
        } catch (_: Exception) {
            null
        }
    }

    internal fun parseGitHubReleaseApi(jsonText: String): AppUpdateInfo? {
        return try {
            val obj = JSONObject(jsonText)
            val tag = obj.optString("tag_name", "").removePrefix("v").trim()
            if (tag.isEmpty()) return null
            val body = obj.optString("body", "").trim()

            // Try to extract versionCode from body comment or tag build number
            val vcMatch = Regex("""versionCode[:=\s]+(\d+)""").find(body)
            val versionCode = vcMatch?.groupValues?.get(1)?.toIntOrNull()
                ?: estimateVersionCodeFromTag(tag)
                ?: return null

            var apkUrl = LATEST_APK_FALLBACK_URL
            val assets = obj.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        val url = asset.optString("browser_download_url", "")
                        if (url.isNotBlank()) {
                            apkUrl = url
                            break
                        }
                    }
                }
            }

            AppUpdateInfo(
                versionCode = versionCode,
                versionName = tag,
                apkUrl = apkUrl,
                notes = body.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun estimateVersionCodeFromTag(tag: String): Int? {
        val parts = tag.split(".").mapNotNull { it.toIntOrNull() }
        if (parts.size < 3) return null
        // Matches CI scheme where v1.4.<runNumber> has versionCode = 10 + runNumber
        return if (parts[0] == 1 && parts[1] >= 4) 10 + parts[2] else parts[1] + 1
    }

    suspend fun downloadApk(
        context: Context,
        apkUrl: String,
        onProgress: (Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            conn = openFollowingRedirects(apkUrl)
            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext Result.failure(IllegalStateException("다운로드 실패 (HTTP $code)"))
            }

            val totalBytes = conn.contentLengthLong
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val targetFile = File(updatesDir, "BaroKey-update.apk")
            if (targetFile.exists()) targetFile.delete()

            BufferedInputStream(conn.inputStream).use { input ->
                FileOutputStream(targetFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    var downloaded = 0L
                    var lastReportedPct = -1
                    while (true) {
                        val read = input.read(buf)
                        if (read == -1) break
                        output.write(buf, 0, read)
                        downloaded += read
                        if (totalBytes > 0) {
                            val pct = ((downloaded * 100) / totalBytes).toInt().coerceIn(0, 100)
                            if (pct != lastReportedPct) {
                                lastReportedPct = pct
                                withContext(Dispatchers.Main) { onProgress(pct) }
                            }
                        }
                    }
                    output.flush()
                }
            }

            if (targetFile.length() < 500_000L) {
                targetFile.delete()
                return@withContext Result.failure(IllegalStateException("APK 파일이 손상되었습니다"))
            }

            withContext(Dispatchers.Main) { onProgress(100) }
            Result.success(targetFile)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Launches Android's native package installer for [apkFile].
     * Returns false if the user first needs to grant "Install unknown apps" permission.
     */
    fun launchInstaller(activity: Activity, apkFile: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            Toast.makeText(
                activity,
                "바로키의 '출처를 알 수 없는 앱 설치' 권한을 허용한 뒤 다시 눌러주세요.",
                Toast.LENGTH_LONG
            ).show()
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${activity.packageName}")
            )
            activity.startActivity(permIntent)
            return false
        }

        val uri = FileProvider.getUriForFile(
            activity,
            "${activity.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activity.startActivity(installIntent)
        return true
    }

    private fun httpGetFollowingRedirects(urlStr: String): Pair<Int, String> {
        val conn = openFollowingRedirects(urlStr)
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText()
            }.orEmpty()
            Pair(code, body)
        } finally {
            conn.disconnect()
        }
    }

    private fun openFollowingRedirects(startUrl: String, maxHops: Int = 6): HttpURLConnection {
        var currentUrl = startUrl
        repeat(maxHops) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 8000
                readTimeout = 20000
                setRequestProperty("Accept", "application/json, application/vnd.github+json, */*")
                setRequestProperty("User-Agent", "BaroKey-Android-Updater")
            }
            val code = conn.responseCode
            if (code in 301..303 || code == 307 || code == 308) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("리다이렉트 주소가 비어 있습니다")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("리다이렉트 횟수 초과")
    }
}
