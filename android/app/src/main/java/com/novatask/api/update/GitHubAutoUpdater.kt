package com.novatask.api.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks GitHub Releases for newer NovaTask APKs and handles in-app download + install.
 */
object GitHubAutoUpdater {

    private const val API_LATEST_URL =
        "https://api.github.com/repos/shiva4040/NovaTask/releases/latest"
    private const val WEB_LATEST_URL =
        "https://github.com/shiva4040/NovaTask/releases/latest"
    const val DEFAULT_APK_URL =
        "https://github.com/shiva4040/NovaTask/releases/latest/download/NovaTask.apk"

    data class ReleaseInfo(
        val tagName: String,
        val versionName: String,
        val apkUrl: String,
        val notes: String,
        val isNewer: Boolean
    )

    fun getInstalledVersionName(context: Context): String {
        return try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.0"
        } catch (_: Exception) {
            "1.0.0"
        }
    }

    fun getApkVersionName(context: Context, apkFile: File): String? {
        return try {
            context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)?.versionName
        } catch (_: Exception) {
            null
        }
    }

    suspend fun fetchReleaseNotesForVersion(versionName: String): String = withContext(Dispatchers.IO) {
        val tag = if (versionName.startsWith("v", ignoreCase = true)) versionName else "v$versionName"
        runCatching {
            val conn = (URL("https://api.github.com/repos/shiva4040/NovaTask/releases/tags/$tag").openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            JSONObject(body).optString("body", "").trim()
        }.getOrDefault("")
    }

    fun isNewerVersion(remoteTag: String, installedVersion: String): Boolean {
        val remoteParts = normalizeParts(remoteTag)
        val localParts = normalizeParts(installedVersion)
        if (remoteParts.isEmpty() || localParts.isEmpty()) return false
        val maxLen = maxOf(remoteParts.size, localParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val l = localParts.getOrElse(i) { 0 }
            if (r > l) return true
            if (r < l) return false
        }
        return false
    }

    private fun normalizeParts(raw: String): List<Int> {
        return raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .split(".", "-", "_")
            .mapNotNull { it.takeWhile { ch -> ch.isDigit() }.toIntOrNull() }
    }

    suspend fun checkLatestRelease(installedVersion: String): Result<ReleaseInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                try {
                    val conn = (URL(API_LATEST_URL).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 5000
                        readTimeout = 5000
                        setRequestProperty("Accept", "application/vnd.github+json")
                    }
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    conn.disconnect()
                    val json = JSONObject(body)
                    val tag = json.optString("tag_name", "").ifBlank { "latest" }
                    val notes = json.optString("body", "").trim()
                    var apkUrl = DEFAULT_APK_URL
                    val assets = json.optJSONArray("assets")
                    if (assets != null) {
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            if (asset.optString("name").endsWith(".apk", ignoreCase = true)) {
                                apkUrl = asset.optString("browser_download_url", DEFAULT_APK_URL)
                                break
                            }
                        }
                    }
                    val cleanVer = tag.removePrefix("v").removePrefix("V")
                    ReleaseInfo(
                        tagName = tag,
                        versionName = cleanVer,
                        apkUrl = apkUrl,
                        notes = notes,
                        isNewer = isNewerVersion(tag, installedVersion)
                    )
                } catch (_: Exception) {
                    val webConn = (URL(WEB_LATEST_URL).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        connectTimeout = 5000
                        readTimeout = 5000
                    }
                    val loc = webConn.getHeaderField("Location").orEmpty()
                    webConn.disconnect()
                    val tag = loc.substringAfterLast("/tag/", "").ifBlank { "latest" }
                    val cleanVer = tag.removePrefix("v").removePrefix("V")
                    ReleaseInfo(
                        tagName = tag,
                        versionName = cleanVer,
                        apkUrl = DEFAULT_APK_URL,
                        notes = "",
                        isNewer = tag != "latest" && isNewerVersion(tag, installedVersion)
                    )
                }
            }
        }

    suspend fun downloadApk(
        context: Context,
        apkUrl: String,
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val tmpFile = File(updatesDir, "NovaTask.apk.tmp")
            val outFile = File(updatesDir, "NovaTask.apk")
            if (tmpFile.exists()) tmpFile.delete()

            var currentUrl = apkUrl
            var activeConn: HttpURLConnection? = null
            for (hop in 0..8) {
                val c = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 10000
                    readTimeout = 45000
                    setRequestProperty("User-Agent", "NovaTask-Android")
                }
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location")
                    c.disconnect()
                    if (loc.isNullOrBlank()) error("Empty redirect location")
                    currentUrl = URL(URL(currentUrl), loc).toString()
                } else if (code in 200..299) {
                    activeConn = c
                    break
                } else {
                    c.disconnect()
                    error("Download failed (HTTP $code)")
                }
            }
            val conn = activeConn ?: error("Too many redirects")
            val total = conn.contentLengthLong.coerceAtLeast(1L)
            var downloaded = 0L
            conn.inputStream.use { input ->
                tmpFile.outputStream().use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        downloaded += read
                        onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0.02f, 0.99f))
                    }
                }
            }
            conn.disconnect()

            val header = ByteArray(2)
            tmpFile.inputStream().use { it.read(header) }
            val validApk = tmpFile.length() > 500_000L &&
                header[0] == 'P'.code.toByte() &&
                header[1] == 'K'.code.toByte()
            if (!validApk) {
                tmpFile.delete()
                error("Downloaded file is not a valid APK")
            }

            if (outFile.exists()) outFile.delete()
            if (!tmpFile.renameTo(outFile)) {
                tmpFile.copyTo(outFile, overwrite = true)
                tmpFile.delete()
            }
            onProgress(1f)
            outFile
        }
    }

    fun installApk(context: Context, apkFile: File): Result<Unit> {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !context.packageManager.canRequestPackageInstalls()
            ) {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK }
                context.startActivity(permIntent)
                error("Allow 'Install unknown apps' for NovaTask, then tap Install Update again.")
            }
            val apkUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(installIntent)
        }
    }
}

@Composable
fun AutoUpdatePromptDialog() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val installedVersion = remember { GitHubAutoUpdater.getInstalledVersionName(context) }

    var availableRelease by remember { mutableStateOf<GitHubAutoUpdater.ReleaseInfo?>(null) }
    var dismissed by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableStateOf<Float?>(null) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var downloadedApk by remember { mutableStateOf<File?>(null) }

    LaunchedEffect(Unit) {
        val res = GitHubAutoUpdater.checkLatestRelease(installedVersion).getOrNull()
        if (res != null && res.isNewer) {
            availableRelease = res
        }
    }

    val release = availableRelease
    if (release == null || dismissed) return

    AlertDialog(
        onDismissRequest = { if (downloadProgress == null) dismissed = true },
        title = {
            Text(
                text = "NovaTask Update Available (${release.tagName})",
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Installed: v$installedVersion  •  Latest: ${release.tagName}",
                    fontSize = 13.sp
                )
                if (release.notes.isNotBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = release.notes.take(280),
                        fontSize = 12.sp
                    )
                }
                if (statusText != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(text = statusText!!, fontSize = 12.sp)
                }
                if (downloadProgress != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { downloadProgress ?: 0f },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            if (downloadedApk?.exists() == true && downloadProgress == null) {
                Button(onClick = {
                    GitHubAutoUpdater.installApk(context, downloadedApk!!)
                        .onFailure { statusText = it.message }
                }) {
                    Text("Install Update")
                }
            } else {
                Button(
                    enabled = downloadProgress == null,
                    onClick = {
                        scope.launch {
                            downloadProgress = 0.01f
                            statusText = "Downloading ${release.tagName}..."
                            val dl = GitHubAutoUpdater.downloadApk(context, release.apkUrl) { p ->
                                downloadProgress = p
                            }
                            downloadProgress = null
                            dl.fold(
                                onSuccess = { file ->
                                    downloadedApk = file
                                    statusText = "Downloaded! Launching installer..."
                                    GitHubAutoUpdater.installApk(context, file)
                                        .onFailure { statusText = it.message }
                                },
                                onFailure = { err ->
                                    statusText = "Download failed: ${err.message}"
                                }
                            )
                        }
                    }
                ) {
                    Text(if (downloadProgress != null) "Downloading..." else "Update Now")
                }
            }
        },
        dismissButton = {
            if (downloadProgress == null) {
                TextButton(onClick = { dismissed = true }) {
                    Text("Later")
                }
            }
        }
    )
}
