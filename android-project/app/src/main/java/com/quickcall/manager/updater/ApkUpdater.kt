package com.quickcall.manager.updater

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

data class RemoteApkInfo(
    val sourceKind: SourceKind,
    val versionName: String,
    val versionCode: Int,
    val filename: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val sha256: String,
    val changelogSummary: String,
    val isUpdateAvailable: Boolean,
    val isPrebuiltOutdated: Boolean = false
) {
    enum class SourceKind {
        SERVER_API,
        GITHUB_RELEASE
    }
}

sealed class UpdateCheckResult {
    data class Success(val info: RemoteApkInfo) : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

sealed class UpdateDownloadResult {
    data class ReadyToInstall(val apkFile: File, val info: RemoteApkInfo) : UpdateDownloadResult()
    data class Error(val message: String) : UpdateDownloadResult()
}

object ApkUpdater {

    const val PREF_KEY_SOURCE_URL = "apk_updater_source_url"
    const val DEFAULT_SERVER_URL =
        "https://ais-pre-2jzq23qbqlvlwuwxnccwrj-35838166773.asia-southeast1.run.app"
    private const val UPDATE_CACHE_DIR = "apk_updates"
    private const val MAX_REDIRECTS = 5
    private const val CONNECT_TIMEOUT_MS = 12_000
    private const val READ_TIMEOUT_MS = 25_000

    fun getInstalledVersionInfo(context: Context): Pair<String, Int> {
        return try {
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            val versionName = pkgInfo.versionName ?: "0.0.0"
            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode
            }
            versionName to versionCode
        } catch (_: Exception) {
            "0.0.0" to 0
        }
    }

    /**
     * Accepts either:
     * - Full HTTPS server URL (e.g. https://your-app.run.app)
     * - GitHub repo shorthand (e.g. owner/repo) or https://github.com/owner/repo
     */
    fun parseSourceInput(rawInput: String): ParsedSource? {
        val trimmed = rawInput.trim().trimEnd('/')
        if (trimmed.isEmpty()) return null

        val githubRepoRegex = Regex("^([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)$")
        githubRepoRegex.matchEntire(trimmed)?.let { match ->
            return ParsedSource.GitHubRepo(match.groupValues[1], match.groupValues[2])
        }

        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return null
        }

        if (uri.scheme?.lowercase(Locale.US) != "https" || uri.host.isNullOrBlank()) {
            return null
        }

        val host = uri.host.lowercase(Locale.US)
        if (host == "github.com") {
            val segments = (uri.path ?: "").split('/').filter { it.isNotBlank() }
            if (segments.size >= 2) {
                return ParsedSource.GitHubRepo(segments[0], segments[1].removeSuffix(".git"))
            }
            return null
        }

        if (host == "api.github.com") {
            val segments = (uri.path ?: "").split('/').filter { it.isNotBlank() }
            if (segments.size >= 3 && segments[0] == "repos") {
                return ParsedSource.GitHubRepo(segments[1], segments[2])
            }
            return null
        }

        return ParsedSource.ServerBase(trimmed)
    }

    sealed class ParsedSource {
        data class ServerBase(val baseUrl: String) : ParsedSource()
        data class GitHubRepo(val owner: String, val repo: String) : ParsedSource()
    }

    fun isRemoteNewer(
        installedVersionName: String,
        installedVersionCode: Int,
        remoteVersionName: String,
        remoteVersionCode: Int
    ): Boolean {
        if (remoteVersionCode > 0 && installedVersionCode > 0) {
            if (remoteVersionCode > installedVersionCode) return true
            if (remoteVersionCode < installedVersionCode) return false
        }
        return compareSemVer(remoteVersionName, installedVersionName) > 0
    }

    fun compareSemVer(left: String, right: String): Int {
        val leftParts = left.trim().removePrefix("v").removePrefix("V")
            .split('.', '-', '+').mapNotNull { it.toIntOrNull() }
        val rightParts = right.trim().removePrefix("v").removePrefix("V")
            .split('.', '-', '+').mapNotNull { it.toIntOrNull() }
        val maxLen = maxOf(leftParts.size, rightParts.size, 3)
        for (i in 0 until maxLen) {
            val a = leftParts.getOrElse(i) { 0 }
            val b = rightParts.getOrElse(i) { 0 }
            if (a != b) return a.compareTo(b)
        }
        return 0
    }

    fun checkLatest(
        sourceInput: String,
        installedVersionName: String,
        installedVersionCode: Int
    ): UpdateCheckResult {
        val parsed = parseSourceInput(sourceInput)
            ?: return UpdateCheckResult.Error("HTTPS 서버 주소 또는 GitHub 저장소(owner/repo) 형식을 입력해 주세요.")

        return try {
            when (parsed) {
                is ParsedSource.ServerBase -> checkServerApi(
                    baseUrl = parsed.baseUrl,
                    installedVersionName = installedVersionName,
                    installedVersionCode = installedVersionCode
                )

                is ParsedSource.GitHubRepo -> checkGitHubRelease(
                    owner = parsed.owner,
                    repo = parsed.repo,
                    installedVersionName = installedVersionName,
                    installedVersionCode = installedVersionCode
                )
            }
        } catch (e: Exception) {
            UpdateCheckResult.Error("최신 APK 확인 실패: ${e.message ?: "네트워크 오류"}")
        }
    }

    private fun checkServerApi(
        baseUrl: String,
        installedVersionName: String,
        installedVersionCode: Int
    ): UpdateCheckResult {
        val metaUrl = "$baseUrl/api/apk-meta"
        val body = fetchText(metaUrl)
        val json = JSONObject(body)
        if (!json.optBoolean("available", true)) {
            return UpdateCheckResult.Error(json.optString("message", "서버에 APK 파일이 준비되어 있지 않습니다."))
        }
        val versionName = json.optString("prebuiltBinaryVersion")
            .ifBlank { json.optString("versionName", "0.0.0") }
        val versionCode = json.optInt("versionCode", 0)
        val sourceVersion = json.optString("sourceVersion", versionName)
        val filename = json.optString("filename", "QuickCallManager-v$versionName-debug.apk")
        val sizeBytes = json.optLong("sizeBytes", 0L)
        val sha256 = json.optString("sha256", "").lowercase(Locale.US)
        val changelog = json.optString("changelogSummary", "")
        val isNewer = isRemoteNewer(installedVersionName, installedVersionCode, versionName, versionCode)
        val isPrebuiltOutdated = sourceVersion.isNotBlank() && compareSemVer(sourceVersion, versionName) > 0

        return UpdateCheckResult.Success(
            RemoteApkInfo(
                sourceKind = RemoteApkInfo.SourceKind.SERVER_API,
                versionName = versionName,
                versionCode = versionCode,
                filename = sanitizeFilename(filename),
                downloadUrl = "$baseUrl/api/download-apk",
                sizeBytes = sizeBytes,
                sha256 = sha256,
                changelogSummary = changelog,
                isUpdateAvailable = isNewer,
                isPrebuiltOutdated = isPrebuiltOutdated
            )
        )
    }

    private fun checkGitHubRelease(
        owner: String,
        repo: String,
        installedVersionName: String,
        installedVersionCode: Int
    ): UpdateCheckResult {
        val apiUrl = "https://api.github.com/repos/$owner/$repo/releases/latest"
        val body = fetchText(apiUrl, accept = "application/vnd.github+json")
        val release = JSONObject(body)
        val assets = release.optJSONArray("assets")
            ?: return UpdateCheckResult.Error("GitHub 릴리스에 첨부된 APK 파일이 없습니다.")

        var apkUrl: String? = null
        var apkName = "QuickCallManager-latest.apk"
        var apkSize = 0L
        var latestJsonUrl: String? = null

        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name", "")
            val url = asset.optString("browser_download_url", "")
            if (name.equals("latest.json", ignoreCase = true) && isHttpsUrl(url)) {
                latestJsonUrl = url
            } else if (name.endsWith(".apk", ignoreCase = true) && isHttpsUrl(url)) {
                apkUrl = url
                apkName = name
                apkSize = asset.optLong("size", 0L)
            }
        }

        if (latestJsonUrl != null) {
            try {
                val metaJson = JSONObject(fetchText(latestJsonUrl))
                val verName = metaJson.optString("versionName", "0.0.0")
                val verCode = metaJson.optInt("versionCode", 0)
                val dlUrl = metaJson.optString("downloadUrl", apkUrl.orEmpty())
                if (isHttpsUrl(dlUrl)) {
                    val fileName = sanitizeFilename(metaJson.optString("filename", apkName))
                    val size = metaJson.optLong("sizeBytes", apkSize)
                    val sha = metaJson.optString("sha256", "").lowercase(Locale.US)
                    val notes = metaJson.optString("changelogSummary", release.optString("body", ""))
                    val isNewer = isRemoteNewer(installedVersionName, installedVersionCode, verName, verCode)
                    return UpdateCheckResult.Success(
                        RemoteApkInfo(
                            sourceKind = RemoteApkInfo.SourceKind.GITHUB_RELEASE,
                            versionName = verName,
                            versionCode = verCode,
                            filename = fileName,
                            downloadUrl = dlUrl,
                            sizeBytes = size,
                            sha256 = sha,
                            changelogSummary = notes,
                            isUpdateAvailable = isNewer
                        )
                    )
                }
            } catch (_: Exception) {
                // Fall back to GitHub release metadata below
            }
        }

        val resolvedApkUrl = apkUrl
            ?: return UpdateCheckResult.Error("GitHub 릴리스에서 .apk 파일을 찾지 못했습니다.")
        val tagName = release.optString("tag_name", "0.0.0").removePrefix("v").removePrefix("V")
        val notes = release.optString("name", "").ifBlank { "GitHub 릴리스 $tagName" }
        val isNewer = isRemoteNewer(installedVersionName, installedVersionCode, tagName, 0)

        return UpdateCheckResult.Success(
            RemoteApkInfo(
                sourceKind = RemoteApkInfo.SourceKind.GITHUB_RELEASE,
                versionName = tagName,
                versionCode = 0,
                filename = sanitizeFilename(apkName),
                downloadUrl = resolvedApkUrl,
                sizeBytes = apkSize,
                sha256 = "",
                changelogSummary = notes,
                isUpdateAvailable = isNewer
            )
        )
    }

    fun downloadApk(
        context: Context,
        info: RemoteApkInfo,
        onProgress: (percent: Int, loadedBytes: Long, totalBytes: Long) -> Unit
    ): UpdateDownloadResult {
        if (!isHttpsUrl(info.downloadUrl)) {
            return UpdateDownloadResult.Error("보안상 HTTPS APK 주소만 다운로드할 수 있습니다.")
        }

        val updateDir = File(context.cacheDir, UPDATE_CACHE_DIR).apply {
            if (!exists()) mkdirs()
        }
        // Clean up older cached APKs before downloading
        updateDir.listFiles()?.forEach { oldFile ->
            if (oldFile.isFile && oldFile.name.endsWith(".apk", ignoreCase = true)) {
                oldFile.delete()
            }
        }

        val targetFile = File(updateDir, sanitizeFilename(info.filename))
        val tempFile = File(updateDir, "${sanitizeFilename(info.filename)}.part")
        if (tempFile.exists()) tempFile.delete()

        return try {
            val conn = openHttpsWithRedirects(info.downloadUrl, accept = "*/*")
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    return UpdateDownloadResult.Error("APK 다운로드 응답 오류 (HTTP $code)")
                }
                val contentLength = conn.contentLengthLong.takeIf { it > 0 } ?: info.sizeBytes
                val digest = MessageDigest.getInstance("SHA-256")
                var totalRead = 0L
                var lastReportedPct = -1

                BufferedInputStream(conn.inputStream).use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            totalRead += read
                            if (contentLength > 0) {
                                val pct = ((totalRead * 100L) / contentLength).toInt().coerceIn(0, 100)
                                if (pct != lastReportedPct) {
                                    lastReportedPct = pct
                                    onProgress(pct, totalRead, contentLength)
                                }
                            }
                        }
                        output.flush()
                    }
                }

                if (info.sizeBytes > 0 && totalRead != info.sizeBytes) {
                    tempFile.delete()
                    return UpdateDownloadResult.Error("APK 파일 크기 검증 실패 ($totalRead / ${info.sizeBytes} bytes)")
                }

                val actualSha = bytesToHex(digest.digest())
                if (info.sha256.isNotBlank() && !actualSha.equals(info.sha256, ignoreCase = true)) {
                    tempFile.delete()
                    return UpdateDownloadResult.Error("APK SHA-256 무결성 검증에 실패했습니다.")
                }

                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                onProgress(100, totalRead, if (contentLength > 0) contentLength else totalRead)
                UpdateDownloadResult.ReadyToInstall(targetFile, info)
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            if (tempFile.exists()) tempFile.delete()
            UpdateDownloadResult.Error("APK 다운로드 실패: ${e.message ?: "네트워크 오류"}")
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun createInstallPermissionIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            )
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS)
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File): Boolean {
        return try {
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun bytesToHex(bytes: ByteArray): String {
        val hex = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            hex.append(Character.forDigit(v ushr 4, 16))
            hex.append(Character.forDigit(v and 0x0F, 16))
        }
        return hex.toString()
    }

    fun sanitizeFilename(name: String): String {
        val clean = name.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        return if (clean.endsWith(".apk", ignoreCase = true)) clean else "$clean.apk"
    }

    private fun isHttpsUrl(raw: String): Boolean {
        return try {
            val uri = URI(raw.trim())
            uri.scheme?.lowercase(Locale.US) == "https" && !uri.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    private fun fetchText(urlString: String, accept: String = "application/json"): String {
        val conn = openHttpsWithRedirects(urlString, accept)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun openHttpsWithRedirects(initialUrl: String, accept: String): HttpURLConnection {
        var currentUrl = initialUrl
        for (i in 0..MAX_REDIRECTS) {
            if (!isHttpsUrl(currentUrl)) {
                throw SecurityException("허용되지 않은 비보안 주소입니다.")
            }
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("Accept", accept)
                setRequestProperty("User-Agent", "QuickCallManager-Android-Updater/1.8.3")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("리다이렉트 주소가 비어 있습니다.")
                }
                currentUrl = URI(currentUrl).resolve(location).toString()
                continue
            }
            return conn
        }
        throw IllegalStateException("리다이렉트 횟수가 초과되었습니다.")
    }
}
