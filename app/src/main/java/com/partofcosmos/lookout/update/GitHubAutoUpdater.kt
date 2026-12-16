package com.partofcosmos.lookout.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

data class ReleaseUpdate(
    val versionTag: String,
    val releaseName: String,
    val notes: String,
    val apkDownloadUrl: String,
    val htmlUrl: String
)

class GitHubAutoUpdater(
    private val repoSlug: String = DEFAULT_REPO,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()
) {
    suspend fun checkForUpdate(currentVersion: String): ReleaseUpdate? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$repoSlug/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Lookout-Android/$currentVersion")
            .get()
            .build()

        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext null
            val body = resp.body?.string().orEmpty()
            if (body.isBlank()) return@withContext null
            val json = JSONObject(body)
            val tag = json.optString("tag_name").trim()
            if (tag.isBlank() || !isNewerVersion(currentVersion, tag)) return@withContext null

            val assets = json.optJSONArray("assets")
            var apkUrl: String? = null
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val name = asset.optString("name")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = asset.optString("browser_download_url")
                        break
                    }
                }
            }
            if (apkUrl.isNullOrBlank()) return@withContext null

            ReleaseUpdate(
                versionTag = tag,
                releaseName = json.optString("name").ifBlank { tag },
                notes = json.optString("body").take(500),
                apkDownloadUrl = apkUrl,
                htmlUrl = json.optString("html_url")
            )
        }
    }

    suspend fun downloadAndTriggerInstall(context: Context, update: ReleaseUpdate): File =
        withContext(Dispatchers.IO) {
            val uri = Uri.parse(update.apkDownloadUrl)
            val host = uri.host?.lowercase().orEmpty()
            val allowedHost = host == "github.com" ||
                host == "objects.githubusercontent.com" ||
                host == "release-assets.githubusercontent.com"
            if (!uri.scheme.equals("https", ignoreCase = true) || !allowedHost) {
                throw IOException("Blocked untrusted APK download host: $host")
            }
            val safeTag = update.versionTag.removePrefix("v").replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "latest" }
            val outDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val apkFile = File(outDir, "lookout-android-$safeTag.apk")
            val tmpFile = File(outDir, "lookout-android-$safeTag.apk.tmp")

            pruneOldApks(outDir, keepFileName = apkFile.name)

            val req = Request.Builder()
                .url(update.apkDownloadUrl)
                .header("User-Agent", "Lookout-Android-Updater")
                .get()
                .build()

            try {
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("APK download failed: HTTP ${resp.code}")
                    val stream = resp.body?.byteStream() ?: throw IOException("Empty APK response")
                    tmpFile.outputStream().use { out ->
                        stream.copyTo(out)
                        out.flush()
                    }
                }
                if (!tmpFile.renameTo(apkFile)) {
                    if (apkFile.exists() && !apkFile.delete()) {
                        throw IOException("Failed to replace existing APK")
                    }
                    if (!tmpFile.renameTo(apkFile)) {
                        throw IOException("Failed to finalize APK download")
                    }
                }
            } catch (t: Throwable) {
                runCatching { tmpFile.delete() }
                throw t
            }

            pruneOldApks(outDir, keepFileName = apkFile.name)

            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            withContext(Dispatchers.Main.immediate) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                    val permIntent = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(permIntent) }
                } else {
                    val installIntent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(contentUri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(installIntent) }
                }
            }
            apkFile
        }

    private fun pruneOldApks(outDir: File, keepFileName: String) {
        outDir.listFiles()?.forEach { f ->
            val name = f.name
            val isStaleApk = name.startsWith("lookout-android-") &&
                (name.endsWith(".apk") || name.endsWith(".apk.tmp")) &&
                name != keepFileName
            if (isStaleApk) {
                runCatching { f.delete() }
            }
        }
    }

    companion object {
        const val DEFAULT_REPO = "partofcosmos-site/lookout-android"

        fun isNewerVersion(current: String, candidate: String): Boolean {
            val curParts = parseCoreSemver(current)
            val candParts = parseCoreSemver(candidate)
            for (i in 0..2) {
                if (candParts[i] != curParts[i]) return candParts[i] > curParts[i]
            }
            // Release (no hyphen) beats pre-release (-alpha/-beta) of same core version
            val curPre = current.contains('-')
            val candPre = candidate.contains('-')
            return curPre && !candPre
        }

        private fun parseCoreSemver(v: String): IntArray {
            val clean = v.trim().removePrefix("v").substringBefore('-')
            val parts = clean.split('.')
            return IntArray(3) { idx -> parts.getOrNull(idx)?.toIntOrNull() ?: 0 }
        }
    }
}
