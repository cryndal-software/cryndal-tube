package com.skyble.tube.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import okhttp3.Request
import java.util.Locale
import java.util.regex.Pattern

data class UpdateCheckResult(
    val latestVersion: String?,
    val apkUrl: String?,
    val failed: Boolean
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

    private fun apkFor(tag: String): String? {
        val body = get("$REPO/releases/expanded_assets/$tag") ?: return null
        val m = APK_LINK.matcher(body)
        while (m.find()) {
            var href = m.group(1) ?: continue
            if (!href.lowercase(Locale.US).contains("tube") &&
                !href.lowercase(Locale.US).contains("cryndal")
            ) continue
            if (href.startsWith("/")) href = "https://github.com$href"
            return href
        }
        return null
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
