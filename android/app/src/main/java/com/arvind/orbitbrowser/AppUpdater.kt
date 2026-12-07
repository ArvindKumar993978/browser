package com.arvind.orbitbrowser

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class AppReleaseInfo(
    val currentVersion: String,
    val latestVersion: String,
    val updateAvailable: Boolean,
    val apkDownloadUrl: String?,
    val releasePageUrl: String,
    val releaseNotes: String
)

object AppUpdater {
    private const val LATEST_API_URL =
        "https://api.github.com/repos/ArvindKumar993978/browser/releases/latest"
    private const val RELEASES_FALLBACK_URL =
        "https://github.com/ArvindKumar993978/browser/releases/latest"

    private val mainHandler = Handler(Looper.getMainLooper())

    fun getCurrentVersionName(context: Context): String {
        return try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            info.versionName ?: "0.1.0"
        } catch (_: Exception) {
            "0.1.0"
        }
    }

    fun isNewerVersion(latestRaw: String, currentRaw: String): Boolean {
        val latest = parseParts(latestRaw)
        val current = parseParts(currentRaw)
        val len = maxOf(latest.size, current.size)
        for (i in 0 until len) {
            val l = latest.getOrElse(i) { 0 }
            val c = current.getOrElse(i) { 0 }
            if (l > c) return true
            if (l < c) return false
        }
        return false
    }

    private fun parseParts(ver: String): List<Int> {
        return ver.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore("-")
            .split(".")
            .map { it.toIntOrNull() ?: 0 }
    }

    fun checkLatestRelease(context: Context, onResult: (AppReleaseInfo?) -> Unit) {
        val current = getCurrentVersionName(context)
        Thread({
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(LATEST_API_URL).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "OrbitBrowser-Android/$current")
                }
                if (conn.responseCode !in 200..299) {
                    mainHandler.post { onResult(null) }
                    return@Thread
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val tag = json.optString("tag_name", "").removePrefix("v").removePrefix("V")
                val htmlUrl = json.optString("html_url", RELEASES_FALLBACK_URL)
                val notes = json.optString("body", "").take(600)

                var apkUrl: String? = null
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        val name = asset.optString("name", "")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = asset.optString("browser_download_url", "")
                            break
                        }
                    }
                }

                val newer = tag.isNotBlank() && isNewerVersion(tag, current)
                val result = AppReleaseInfo(
                    currentVersion = current,
                    latestVersion = tag.ifBlank { current },
                    updateAvailable = newer,
                    apkDownloadUrl = apkUrl?.takeIf { it.startsWith("https://") },
                    releasePageUrl = htmlUrl,
                    releaseNotes = notes
                )
                mainHandler.post { onResult(result) }
            } catch (_: Exception) {
                mainHandler.post { onResult(null) }
            } finally {
                conn?.disconnect()
            }
        }, "orbit-update-check").start()
    }

    fun downloadAndInstallApk(
        context: Context,
        downloadUrl: String,
        latestVersion: String,
        onProgress: (Int) -> Unit,
        onError: (String) -> Unit,
        onReadyToInstall: () -> Unit
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(permIntent)
            onError("Allow 'Install unknown apps' for Orbit Browser, then tap Update again.")
            return
        }

        val appContext = context.applicationContext
        Thread({
            var conn: HttpURLConnection? = null
            try {
                val updatesDir = File(appContext.cacheDir, "updates").apply { mkdirs() }
                updatesDir.listFiles()?.forEach { it.delete() }
                val targetFile = File(updatesDir, "Orbit-Browser-v$latestVersion.apk")

                var currentUrl = downloadUrl
                var redirects = 0
                while (redirects < 5) {
                    conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        connectTimeout = 12_000
                        readTimeout = 30_000
                        setRequestProperty("User-Agent", "OrbitBrowser-Android")
                    }
                    val code = conn.responseCode
                    if (code in 300..399) {
                        val next = conn.getHeaderField("Location") ?: break
                        conn.disconnect()
                        currentUrl = next
                        redirects++
                    } else {
                        break
                    }
                }

                val activeConn = conn ?: throw IllegalStateException("Connection failed")
                if (activeConn.responseCode !in 200..299) {
                    mainHandler.post { onError("Download failed (HTTP ${activeConn.responseCode})") }
                    return@Thread
                }

                val totalBytes = activeConn.contentLengthLong
                var downloadedBytes = 0L
                val buf = ByteArray(16_384)
                var lastPct = -1

                activeConn.inputStream.use { input ->
                    FileOutputStream(targetFile).use { output ->
                        while (true) {
                            val n = input.read(buf)
                            if (n == -1) break
                            output.write(buf, 0, n)
                            downloadedBytes += n
                            if (totalBytes > 0) {
                                val pct = ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    mainHandler.post { onProgress(pct) }
                                }
                            }
                        }
                    }
                }

                if (targetFile.length() < 500_000L) {
                    targetFile.delete()
                    mainHandler.post { onError("Downloaded APK appears incomplete. Please retry.") }
                    return@Thread
                }

                val apkUri = FileProvider.getUriForFile(
                    appContext,
                    "${appContext.packageName}.fileprovider",
                    targetFile
                )
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                mainHandler.post {
                    onReadyToInstall()
                    context.startActivity(installIntent)
                }
            } catch (e: Exception) {
                mainHandler.post {
                    onError("Update download failed: ${e.message ?: "Network error"}")
                }
            } finally {
                conn?.disconnect()
            }
        }, "orbit-apk-download").start()
    }
}
