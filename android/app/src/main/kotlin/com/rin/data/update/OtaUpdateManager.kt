package com.rin.data.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.rin.data.RinLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

const val RIN_REPO_URL = "https://github.com/pavelc4/Rin"
const val KOFI_SUPPORT_URL = "https://ko-fi.com/P6I12C1POZ"
const val GITHUB_SPONSORS_URL = "https://github.com/sponsors/Pavelc4"

private const val RELEASES_LATEST_API = "https://api.github.com/repos/pavelc4/Rin/releases/latest"
private const val FALLBACK_UPDATE_JSON = "https://raw.githubusercontent.com/pavelc4/Rin/main/update.json"
private const val USER_AGENT = "Rin-OTA"

data class ReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
)

data class RinRelease(
    val tagName: String,
    val version: String,
    val title: String,
    val notes: String,
    val htmlUrl: String,
    val apk: ReleaseAsset?,
    val sha256: ReleaseAsset?,
)

sealed interface OtaState {
    data object Checking : OtaState
    data class UpToDate(val installedVersion: String) : OtaState
    data class CheckFailed(val message: String) : OtaState
    data class Available(val release: RinRelease, val installedVersion: String) : OtaState
    data class Downloading(val progress: Float, val downloaded: Long, val total: Long) : OtaState
    data class DownloadFailed(val message: String) : OtaState
    data object InstallerOpened : OtaState
}

private data class SemVer(val major: Int, val minor: Int, val patch: Int) : Comparable<SemVer> {
    override fun compareTo(other: SemVer): Int =
        compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch })

    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        private val REGEX = Regex("""(\d+)\.(\d+)(?:\.(\d+))?""")
        fun parse(raw: String): SemVer? {
            val m = REGEX.find(raw.trim()) ?: return null
            return SemVer(
                major = m.groupValues[1].toIntOrNull() ?: return null,
                minor = m.groupValues[2].toIntOrNull() ?: return null,
                patch = m.groupValues.getOrNull(3)?.takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0,
            )
        }
    }
}

class OtaUpdateManager(private val context: Context) {

    fun installedVersion(): String =
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "0.0.0"

    suspend fun checkForUpdates(): OtaState = withContext(Dispatchers.IO) {
        val installed = installedVersion()
        val release = fetchLatestRelease().getOrElse { err ->
            RinLog.e("OTA", "Update check failed", err)
            return@withContext OtaState.CheckFailed(err.message ?: "Unable to check GitHub Releases")
        }
        val local = SemVer.parse(installed)
        val remote = SemVer.parse(release.version)
        if (local != null && remote != null && remote > local) {
            RinLog.i("OTA", "Update available: v${release.version} (installed v$installed)")
            OtaState.Available(release, installed)
        } else {
            RinLog.i("OTA", "Up to date: v$installed")
            OtaState.UpToDate(installed)
        }
    }

    suspend fun downloadApk(
        asset: ReleaseAsset,
        sha256Asset: ReleaseAsset?,
        onProgress: (Float, Long, Long) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        RinLog.i("OTA", "Downloading ${asset.name}")
        runCatching {
            if (!isSafeGithubUrl(asset.downloadUrl)) error("Blocked untrusted download host")
            val otaDir = File(context.cacheDir, "ota").apply { mkdirs() }
            val part = File(otaDir, "rin-update.apk.part")
            val target = File(otaDir, "rin-update.apk")
            part.delete()
            target.delete()

            val conn = (URL(asset.downloadUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", USER_AGENT)
                connectTimeout = 12_000
                readTimeout = 30_000
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) error("HTTP $code")
                val total = conn.contentLengthLong.takeIf { it > 0L } ?: asset.sizeBytes
                var downloaded = 0L
                var lastEmit = 0L
                conn.inputStream.use { input ->
                    FileOutputStream(part).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastEmit >= 100L || (total > 0L && downloaded >= total)) {
                                lastEmit = now
                                val fraction = if (total > 0L) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f
                                onProgress(fraction, downloaded, total)
                            }
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }

            if (sha256Asset != null) {
                val expected = fetchText(sha256Asset.downloadUrl).getOrNull()
                    ?.let { Regex("""[a-fA-F0-9]{64}""").find(it)?.value }
                if (expected != null) {
                    val actual = FileInputStream(target).use { input ->
                        val digest = MessageDigest.getInstance("SHA-256")
                        val buffer = ByteArray(8 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            digest.update(buffer, 0, read)
                        }
                        digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
                    }
                    if (!actual.equals(expected, ignoreCase = true)) {
                        target.delete()
                        error("SHA-256 verification failed")
                    }
                }
            }
            target
        }
    }

    fun installApk(file: File): Boolean = runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
        RinLog.i("OTA", "Package installer opened")
        true
    }.getOrDefault(false)

    private fun fetchLatestRelease(): Result<RinRelease> {
        val api = fetchText(RELEASES_LATEST_API, githubAccept = true)
        api.getOrNull()?.let { json ->
            parseGithubRelease(json)?.let { return Result.success(it) }
        }
        val fallback = fetchText(FALLBACK_UPDATE_JSON)
        fallback.getOrNull()?.let { json ->
            parseFallbackUpdateJson(json)?.let { return Result.success(it) }
        }
        val err = api.exceptionOrNull() ?: fallback.exceptionOrNull()
        return Result.failure(err ?: IllegalStateException("GitHub release metadata was unreadable"))
    }

    private fun fetchText(url: String, githubAccept: Boolean = false): Result<String> = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("User-Agent", USER_AGENT)
            if (githubAccept) setRequestProperty("Accept", "application/vnd.github+json")
            connectTimeout = 8_000
            readTimeout = 8_000
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) error("HTTP $code")
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun parseGithubRelease(json: String): RinRelease? = runCatching {
        val root = JSONObject(json)
        val tag = root.optString("tag_name").trim()
        val version = tag.removePrefix("v").removePrefix("V")
        if (version.isEmpty() || SemVer.parse(version) == null) return null

        val assetsJson = root.optJSONArray("assets")
        val assets = buildList {
            if (assetsJson != null) {
                for (i in 0 until assetsJson.length()) {
                    val item = assetsJson.optJSONObject(i) ?: continue
                    val name = item.optString("name").trim()
                    val url = item.optString("browser_download_url").trim()
                    if (name.isNotEmpty() && isSafeGithubUrl(url)) {
                        add(ReleaseAsset(name, url, item.optLong("size", 0L)))
                    }
                }
            }
        }
        val apkAssets = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        val apk = apkAssets.firstOrNull {
            it.name.contains("64bit", ignoreCase = true) || it.name.contains("arm64", ignoreCase = true)
        } ?: apkAssets.firstOrNull()
        val sha = apk?.let { asset ->
            assets.firstOrNull { it.name.equals("${asset.name}.sha256", ignoreCase = true) }
                ?: assets.firstOrNull { it.name.endsWith(".apk.sha256", ignoreCase = true) }
        }
        RinRelease(
            tagName = tag,
            version = version,
            title = root.optString("name").trim().ifEmpty { "Rin $tag" },
            notes = root.optString("body").trim(),
            htmlUrl = root.optString("html_url").trim().takeIf { isSafeGithubUrl(it) }
                ?: "$RIN_REPO_URL/releases/latest",
            apk = apk,
            sha256 = sha,
        )
    }.getOrNull()

    private fun parseFallbackUpdateJson(json: String): RinRelease? = runCatching {
        val root = JSONObject(json)
        val version = root.optString("version").trim().removePrefix("v").removePrefix("V")
        if (version.isEmpty() || SemVer.parse(version) == null) return null
        val apkUrl = root.optString("apkUrl").trim()
        if (!isSafeGithubUrl(apkUrl)) return null
        val apkName = apkUrl.substringAfterLast('/').ifEmpty { "rin-$version.apk" }
        RinRelease(
            tagName = "v$version",
            version = version,
            title = "Rin v$version",
            notes = root.optString("changelog").trim(),
            htmlUrl = root.optString("htmlUrl").trim().takeIf { isSafeGithubUrl(it) }
                ?: "$RIN_REPO_URL/releases/latest",
            apk = ReleaseAsset(apkName, apkUrl, root.optLong("size", 0L)),
            sha256 = null,
        )
    }.getOrNull()

    private fun isSafeGithubUrl(url: String): Boolean {
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        if (uri.scheme != "https") return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        return host == "github.com" || host.endsWith(".githubusercontent.com")
    }
}

fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> "%.1f GB".format(Locale.ROOT, bytes / 1_000_000_000.0)
    bytes >= 1_000_000L -> "%.1f MB".format(Locale.ROOT, bytes / 1_000_000.0)
    bytes >= 1_000L -> "%.0f KB".format(Locale.ROOT, bytes / 1_000.0)
    else -> "$bytes B"
}
