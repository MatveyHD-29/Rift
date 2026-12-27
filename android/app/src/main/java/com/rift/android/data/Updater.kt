package com.rift.android.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.rift.android.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

object Updater {
    val CURRENT_VERSION: String get() = BuildConfig.VERSION_NAME
    const val GITHUB_REPO = "MatveyHD-29/Rift"
    const val GITHUB_URL = "https://github.com/$GITHUB_REPO"
    private const val APK_ASSET_NAME = "Rift-android.apk"
    private const val SUMS_ASSET_NAME = "SHA256SUMS.txt"

    data class UpdateInfo(
        val currentVersion: String = CURRENT_VERSION,
        val latestVersion: String = CURRENT_VERSION,
        val available: Boolean = false,
        val downloadUrl: String = "",
        val sha256Url: String = ""
    )

    data class DownloadProgress(
        val stage: String = "downloading", // downloading | verifying | installing | permission | error
        val downloaded: Long = 0L,
        val total: Long = 0L,
        val percent: Int = 0,
        val error: String = ""
    )

    fun compareSemver(a: String, b: String): Int {
        fun parse(v: String): Pair<List<Int>, String> {
            val cleaned = v.trim().removePrefix("v").removePrefix("V").substringBefore('+')
            val pre = if ('-' in cleaned) cleaned.substringAfter('-') else ""
            val core = cleaned.substringBefore('-').split(".").map { it.toIntOrNull() ?: 0 }
            return core to pre
        }
        val (pa, preA) = parse(a)
        val (pb, preB) = parse(b)
        val n = maxOf(pa.size, pb.size)
        for (i in 0 until n) {
            val va = pa.getOrNull(i) ?: 0
            val vb = pb.getOrNull(i) ?: 0
            if (va != vb) return va.compareTo(vb)
        }
        return when {
            preA.isEmpty() && preB.isEmpty() -> 0
            preA.isEmpty() -> 1   // stable > pre-release
            preB.isEmpty() -> -1  // pre-release < stable
            else -> preA.compareTo(preB, ignoreCase = true)
        }
    }

    private fun isAllowedUrl(url: String): Boolean =
        url.startsWith("https://github.com/$GITHUB_REPO/releases/download/") ||
            url.startsWith("https://objects.githubusercontent.com/") ||
            url.startsWith("https://release-assets.githubusercontent.com/")

    suspend fun check(): UpdateInfo = withContext(Dispatchers.IO) {
        val conn = (URL("https://api.github.com/repos/$GITHUB_REPO/releases/latest").openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("User-Agent", "Rift-Android/$CURRENT_VERSION")
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        val body = try {
            val code = conn.responseCode
            if (code == 404) return@withContext UpdateInfo()
            if (code !in 200..299) error("GitHub вернул HTTP $code")
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText().take(1024 * 1024) }
        } finally {
            conn.disconnect()
        }
        val obj = JSONObject(body)
        val latest = obj.optString("tag_name").trim().removePrefix("v")
        if (latest.isEmpty()) return@withContext UpdateInfo()
        var dlUrl = ""
        var sumsUrl = ""
        val assets = obj.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name")
                when {
                    name.equals(APK_ASSET_NAME, ignoreCase = true) -> dlUrl = a.optString("browser_download_url")
                    name.equals(SUMS_ASSET_NAME, ignoreCase = true) -> sumsUrl = a.optString("browser_download_url")
                }
            }
        }
        UpdateInfo(
            currentVersion = CURRENT_VERSION,
            latestVersion = latest,
            available = compareSemver(CURRENT_VERSION, latest) < 0 && dlUrl.isNotEmpty(),
            downloadUrl = dlUrl,
            sha256Url = sumsUrl
        )
    }

    private fun openFollowingRedirects(startUrl: String, timeoutMs: Int): HttpURLConnection {
        var current = startUrl
        for (i in 0..5) {
            require(isAllowedUrl(current)) { "Недопустимый источник обновления" }
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = timeoutMs
                setRequestProperty("User-Agent", "Rift-Android/$CURRENT_VERSION")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                require(!loc.isNullOrBlank()) { "Пустой редирект" }
                current = URL(URL(current), loc).toString()
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                error("Сервер вернул HTTP $code")
            }
            return conn
        }
        error("Слишком много перенаправлений")
    }

    private fun parseSha256(content: String, filename: String): String {
        for (raw in content.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val parts = line.split(Regex("\\s+"))
            if (parts.size < 2) continue
            val digest = parts[0].lowercase()
            if (digest.length != 64 || !digest.all { it in '0'..'9' || it in 'a'..'f' }) continue
            val name = parts[1].removePrefix("*")
            if (name.substringAfterLast('/').equals(filename, ignoreCase = true)) {
                return digest
            }
        }
        return ""
    }

    suspend fun downloadAndVerify(
        context: Context,
        info: UpdateInfo,
        onProgress: (DownloadProgress) -> Unit
    ): File = withContext(Dispatchers.IO) {
        require(info.downloadUrl.isNotEmpty()) { "Ссылка на APK не найдена" }
        require(info.sha256Url.isNotEmpty()) { "В релизе отсутствует SHA256SUMS.txt — обновление отменено" }

        onProgress(DownloadProgress(stage = "downloading", percent = 2))

        val sumsConn = openFollowingRedirects(info.sha256Url, 15_000)
        val sumsText = try {
            sumsConn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText().take(64 * 1024) }
        } finally {
            sumsConn.disconnect()
        }
        val expectedSha = parseSha256(sumsText, APK_ASSET_NAME)
        require(expectedSha.isNotEmpty()) { "В SHA256SUMS.txt не найдена сумма для $APK_ASSET_NAME" }

        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val tmpFile = File(dir, "Rift-update.apk.tmp")
        val finalFile = File(dir, "Rift-update.apk")
        tmpFile.delete()

        val apkConn = openFollowingRedirects(info.downloadUrl, 90_000)
        val totalBytes = apkConn.contentLengthLong
        var readBytes = 0L
        val md = MessageDigest.getInstance("SHA-256")
        try {
            apkConn.inputStream.use { input ->
                FileOutputStream(tmpFile).use { out ->
                    val buf = ByteArray(32 * 1024)
                    var lastTick = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        md.update(buf, 0, n)
                        readBytes += n
                        if (readBytes > 120L * 1024L * 1024L) {
                            error("Файл обновления превышает допустимый размер")
                        }
                        val now = System.currentTimeMillis()
                        if (now - lastTick >= 120L) {
                            lastTick = now
                            val pct = if (totalBytes > 0L) (5 + ((readBytes * 85L) / totalBytes).toInt()).coerceIn(5, 90) else 50
                            onProgress(DownloadProgress("downloading", readBytes, totalBytes, pct))
                        }
                    }
                    out.fd.sync()
                }
            }
        } catch (t: Throwable) {
            tmpFile.delete()
            throw t
        } finally {
            apkConn.disconnect()
        }

        if (totalBytes > 0L && readBytes != totalBytes) {
            tmpFile.delete()
            error("Файл обновления скачан не полностью")
        }
        onProgress(DownloadProgress("verifying", readBytes, totalBytes, 95))
        val actualSha = md.digest().joinToString("") { "%02x".format(it) }
        if (!actualSha.equals(expectedSha, ignoreCase = true)) {
            tmpFile.delete()
            error("Контрольная сумма SHA-256 не совпадает")
        }

        finalFile.delete()
        if (!tmpFile.renameTo(finalFile)) {
            tmpFile.copyTo(finalFile, overwrite = true)
            tmpFile.delete()
        }
        onProgress(DownloadProgress("installing", readBytes, totalBytes, 100))
        finalFile
    }

    fun installApk(context: Context, apkFile: File): Boolean {
        if (!context.packageManager.canRequestPackageInstalls()) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(settingsIntent)
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return true
    }

    fun cleanupOldUpdates(context: Context) {
        runCatching {
            val dir = File(context.cacheDir, "updates")
            if (!dir.exists()) return
            val cutoffMs = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
            dir.listFiles()?.forEach { f ->
                if (f.lastModified() < cutoffMs) f.deleteRecursively()
            }
            if (dir.listFiles().isNullOrEmpty()) dir.delete()
        }
    }

    fun openGithub(context: Context) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_URL)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
