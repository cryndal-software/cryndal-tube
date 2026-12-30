package com.skyble.tube.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.regex.Pattern

data class UpdateCheckResult(
    val latestVersion: String?,
    val apkUrl: String?,
    val failed: Boolean
)

data class UpdateDownloadProgress(
    val downloadedBytes: Long,
    val totalBytes: Long,
    val percent: Int
)

/**
 * Checks GitHub releases for newer Cryndal Tube versions.
 */
object AppUpdater {

    const val REPO = "https://github.com/cryndal-software/cryndal-tube"
    const val RELEASES = "$REPO/releases/latest"
    const val SITE = "https://cryndal.xyz"
    const val ORG = "https://github.com/cryndal-software"

    private const val ATOM = "$REPO/releases.atom"
    private const val UA = "Mozilla/5.0 (Linux; Android 13) CryndalTube"

    private val TAG = Pattern.compile("releases/tag/([A-Za-z0-9._-]+)")
    private val APK_LINK = Pattern.compile("href=\"([^\"]+\\.apk)\"", Pattern.CASE_INSENSITIVE)

    fun currentVersion(c: Context): String {
        return try {
            c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "2.1"
        } catch (_: Exception) {
            "2.1"
        }
    }

    fun checkBlocking(current: String): UpdateCheckResult {
        val base = baseVersion(current)
        var version: String? = null
        var apk: String? = null
        var failed = true
        try {
            val tag = tagFromRedirect() ?: tagFromAtom()
            if (tag != null) {
                failed = false
                val clean = tag.replace("v", "").trim()
                if (newer(clean, base) || sameAsTestBase(clean, current)) {
                    version = clean
                    apk = apkFor(tag)
                }
            }
        } catch (_: Exception) {
        }
        return UpdateCheckResult(version, apk, failed)
    }

    private fun tagFromRedirect(): String? {
        return try {
            val req = Request.Builder()
                .url(RELEASES)
                .header("User-Agent", UA)
                .build()
            NetClient.apiClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                firstTag(resp.request.url.toString())
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun tagFromAtom(): String? {
        val body = get(ATOM) ?: return null
        return firstTag(body)
    }

    private fun firstTag(text: String): String? {
        val m = TAG.matcher(text)
        return if (m.find()) m.group(1) else null
    }

    fun resolveApkUrlBlocking(version: String): String? {
        val clean = version.trim()
        if (clean.isEmpty()) return null
        return apkFor("v$clean") ?: apkFor(clean)
    }

    private fun apkFor(tag: String): String? {
        val body = get("$REPO/releases/expanded_assets/$tag") ?: return null
        val m = APK_LINK.matcher(body)
        var fallback: String? = null
        while (m.find()) {
            var href = m.group(1) ?: continue
            if (href.startsWith("/")) href = "https://github.com$href"
            val lower = href.lowercase(Locale.US)
            if (lower.contains("tube") || lower.contains("cryndal")) {
                return href
            }
            if (fallback == null && !lower.contains("unsigned")) {
                fallback = href
            }
        }
        return fallback
    }

    private fun get(url: String): String? {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", UA)
                .build()
            NetClient.apiClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                resp.body?.string()
            }
        } catch (_: Exception) {
            null
        }
    }

    fun baseVersion(v: String?): String {
        if (v == null) return "0"
        val t = v.lowercase(Locale.US).indexOf("test")
        val base = (if (t > 0) v.substring(0, t) else v).trim()
        return base.ifEmpty { v }
    }

    fun sameAsTestBase(release: String?, current: String?): Boolean {
        if (current == null || release == null) return false
        if (!current.lowercase(Locale.US).contains("test")) return false
        return baseVersion(current).equals(release.trim(), ignoreCase = true)
    }

    fun newer(a: String, b: String): Boolean {
        val x = parts(a)
        val y = parts(b)
        val n = maxOf(x.size, y.size)
        for (i in 0 until n) {
            val p = if (i < x.size) x[i] else 0
            val q = if (i < y.size) y[i] else 0
            if (p != q) return p > q
        }
        return false
    }

    private fun parts(v: String): IntArray {
        val bits = baseVersion(v).split(Regex("[^0-9]+"))
        return IntArray(bits.size) { i ->
            bits[i].toIntOrNull() ?: 0
        }
    }

    fun downloadApkBlocking(
        ctx: Context,
        apkUrl: String,
        version: String,
        onProgress: (UpdateDownloadProgress) -> Unit,
        isCancelled: () -> Boolean
    ): File? {
        val dir = File(ctx.cacheDir, "updates").apply { if (!exists()) mkdirs() }
        // Clean up older cached APKs to keep storage footprint tiny
        try {
            dir.listFiles()?.forEach { old ->
                if (old.isFile) old.delete()
            }
        } catch (_: Exception) {
        }
        val safeVer = version.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "latest" }
        val target = File(dir, "cryndal-tube-$safeVer.apk")
        val tmp = File(dir, "cryndal-tube-$safeVer.apk.part")

        return try {
            val req = Request.Builder()
                .url(apkUrl)
                .header("User-Agent", UA)
                .header("Accept", "application/vnd.android.package-archive,application/octet-stream,*/*")
                .build()
            NetClient.streamClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body
                val total = body.contentLength().takeIf { it > 0L } ?: -1L
                val buf = ByteArray(32 * 1024)
                var downloaded = 0L
                var lastReportMs = 0L

                onProgress(UpdateDownloadProgress(0L, total, 0))
                body.byteStream().use { input ->
                    FileOutputStream(tmp).use { output ->
                        while (true) {
                            if (isCancelled()) {
                                tmp.delete()
                                return null
                            }
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            downloaded += read

                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 60L) {
                                lastReportMs = now
                                val pct = if (total > 0L) {
                                    ((downloaded * 100L) / total).toInt().coerceIn(0, 99)
                                } else {
                                    0
                                }
                                onProgress(UpdateDownloadProgress(downloaded, total, pct))
                            }
                        }
                        output.flush()
                    }
                }
                if (isCancelled() || downloaded <= 0L) {
                    tmp.delete()
                    return null
                }
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                onProgress(UpdateDownloadProgress(downloaded, if (total > 0L) total else downloaded, 100))
                target
            }
        } catch (_: Exception) {
            try {
                tmp.delete()
            } catch (_: Exception) {
            }
            null
        }
    }

    fun canRequestPackageInstalls(ctx: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                ctx.packageManager.canRequestPackageInstalls()
            } catch (_: Exception) {
                false
            }
        } else {
            true
        }
    }

    fun openUnknownSourcesSettings(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${ctx.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        } catch (_: Exception) {
            try {
                ctx.startActivity(
                    Intent(Settings.ACTION_SECURITY_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            } catch (_: Exception) {
            }
        }
    }

    fun installApk(ctx: Context, apkFile: File): Boolean {
        if (!apkFile.isFile || apkFile.length() <= 0L) return false
        return try {
            val apkUri = FileProvider.getUriForFile(
                ctx,
                "${ctx.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun open(c: Context, url: String) {
        try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            c.startActivity(i)
        } catch (_: Exception) {
        }
    }
}
