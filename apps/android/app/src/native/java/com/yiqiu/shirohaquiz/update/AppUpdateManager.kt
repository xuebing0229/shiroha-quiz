package com.yiqiu.shirohaquiz.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class AppRelease(
    val tagName: String,
    val title: String,
    val notes: String,
    val apkUrl: String
)

sealed interface UpdateCheckResult {
    data class Available(val release: AppRelease) : UpdateCheckResult
    data object Current : UpdateCheckResult
    data class Failure(val message: String) : UpdateCheckResult
}

sealed interface InstallRequestResult {
    data object Started : InstallRequestResult
    data object PermissionRequired : InstallRequestResult
    data class Failure(val message: String) : InstallRequestResult
}

object AppUpdateManager {
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/xuebing0229/shiroha-quiz/releases/latest"
    private const val USER_AGENT = "Shiroha-Quiz-Android-Updater"

    suspend fun checkForUpdate(currentVersion: String): UpdateCheckResult = withContext(Dispatchers.IO) {
        runCatching {
            val root = requestJson(LATEST_RELEASE_API)
            val tagName = root.optString("tag_name").trim()
            val assets = root.optJSONArray("assets")
            val apkAsset = (0 until (assets?.length() ?: 0))
                .mapNotNull { index -> assets?.optJSONObject(index) }
                .filter { asset -> asset.optString("name").endsWith(".apk", ignoreCase = true) }
                .sortedByDescending { asset ->
                    val name = asset.optString("name")
                    when {
                        name.contains("native", ignoreCase = true) -> 2
                        name.contains("release", ignoreCase = true) -> 1
                        else -> 0
                    }
                }
                .firstOrNull()
                ?: return@runCatching UpdateCheckResult.Failure("最新 Release 中没有可安装的 APK。")
            val apkUrl = apkAsset.optString("browser_download_url").trim()
            if (tagName.isBlank() || apkUrl.isBlank()) {
                return@runCatching UpdateCheckResult.Failure("最新 Release 信息不完整。")
            }
            if (!isVersionNewer(tagName, currentVersion)) {
                UpdateCheckResult.Current
            } else {
                UpdateCheckResult.Available(
                    AppRelease(
                        tagName = tagName,
                        title = root.optString("name").ifBlank { tagName },
                        notes = root.optString("body").trim(),
                        apkUrl = apkUrl
                    )
                )
            }
        }.getOrElse { error ->
            UpdateCheckResult.Failure(error.message ?: "检查更新失败，请稍后重试。")
        }
    }

    suspend fun downloadApk(
        context: Context,
        release: AppRelease,
        onProgress: (Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val updateDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val partialFile = File(updateDir, "shiroha-update.apk.part")
        val apkFile = File(updateDir, "shiroha-update.apk")
        partialFile.delete()
        apkFile.delete()

        val connection = openConnection(release.apkUrl)
        try {
            val status = connection.responseCode
            if (status !in 200..299) throw IllegalStateException("下载更新失败（HTTP $status）。")
            val totalBytes = connection.contentLengthLong
            connection.inputStream.use { input ->
                partialFile.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var copied = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        copied += count
                        if (totalBytes > 0) {
                            onProgress(((copied * 100) / totalBytes).toInt().coerceIn(0, 100))
                        }
                    }
                }
            }
            if (!partialFile.renameTo(apkFile)) throw IllegalStateException("无法保存下载的 APK。")
            onProgress(100)
            apkFile
        } finally {
            connection.disconnect()
        }
    }

    fun requestInstall(context: Context, apkFile: File): InstallRequestResult {
        if (!apkFile.isFile) return InstallRequestResult.Failure("安装文件不存在，请重新下载。")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            return InstallRequestResult.PermissionRequired
        }
        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
            InstallRequestResult.Started
        }.getOrElse { error ->
            InstallRequestResult.Failure(error.message ?: "无法打开系统安装器。")
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    internal fun isVersionNewer(latestVersion: String, currentVersion: String): Boolean {
        val latestParts = versionNumbers(latestVersion)
        val currentParts = versionNumbers(currentVersion)
        val length = maxOf(latestParts.size, currentParts.size)
        for (index in 0 until length) {
            val latest = latestParts.getOrElse(index) { 0 }
            val current = currentParts.getOrElse(index) { 0 }
            if (latest != current) return latest > current
        }
        return false
    }

    private fun versionNumbers(value: String): List<Int> =
        Regex("\\d+").findAll(value).map { match -> match.value.toIntOrNull() ?: 0 }.toList()

    private fun requestJson(url: String): JSONObject {
        val connection = openConnection(url)
        return try {
            val status = connection.responseCode
            if (status !in 200..299) {
                val message = if (status == HttpURLConnection.HTTP_NOT_FOUND) {
                    "仓库还没有发布可用版本。"
                } else {
                    "检查更新失败（HTTP $status）。"
                }
                throw IllegalStateException(message)
            }
            connection.inputStream.bufferedReader().use { reader -> JSONObject(reader.readText()) }
        } finally {
            connection.disconnect()
        }
    }

    private fun openConnection(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }
}
