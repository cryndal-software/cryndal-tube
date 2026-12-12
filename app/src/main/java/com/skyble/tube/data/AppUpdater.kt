package com.skyble.tube.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.regex.Pattern

data class UpdateCheckResult(
    val latestVersion: String?,
    val apkUrl: String?,
    val failed: Boolean
)

/**
 * Checks GitHub releases for newer Skyble Tube versions without using rate-limited APIs.
 */
object AppUpdater {

    const val REPO = "https://github.com/skyble-software/skyble-tube"
    const val RELEASES = "$REPO/releases/latest"
    const val SITE = "https://skyble.pages.dev"
    const val MAIL = "skyblesoftware@gmail.com"
    const val ORG = "https://github.com/skyble-software"

    private const val ATOM = "$REPO/releases.atom"
    private const val UA = "Mozilla/5.0 (Linux; Android 13) SkybleTube"

    private val TAG = Pattern.compile("releases/tag/([A-Za-z0-9._-]+)")
    private val APK_LINK = Pattern.compile("href=\"([^\"]+\\.apk)\"", Pattern.CASE_INSENSITIVE)

    fun currentVersion(c: Context): String {
        return try {
            c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "0"
        } catch (_: Exception) {
            "0"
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
        var cn: HttpURLConnection? = null
        try {
            var url = RELEASES
            for (i in 0 until 6) {
                cn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10000
                    readTimeout = 10000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", UA)
                }
                val code = cn.responseCode
                if (code in 300..399) {
                    val loc = cn.getHeaderField("Location")
                    cn.disconnect()
                    cn = null
                    if (loc == null) return null
                    url = URL(URL(url), loc).toString()
                    continue
                }
                return if (code == 200) firstTag(url) else null
            }
            return null
        } catch (_: Exception) {
            return null
        } finally {
            cn?.disconnect()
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
            if (!href.lowercase(Locale.US).contains("tube")) continue
            if (href.startsWith("/")) href = "https://github.com$href"
            return href
        }
        return null
    }

    private fun get(url: String): String? {
        var cn: HttpURLConnection? = null
        try {
            var u = url
            for (i in 0 until 6) {
                cn = (URL(u).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10000
                    readTimeout = 15000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", UA)
                }
                val code = cn.responseCode
                if (code in 300..399) {
                    val loc = cn.getHeaderField("Location")
                    cn.disconnect()
                    cn = null
                    if (loc == null) return null
                    u = URL(URL(u), loc).toString()
                    continue
                }
                if (code != 200) return null
                cn.inputStream.use { input ->
                    val bos = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        bos.write(buf, 0, n)
                    }
                    return bos.toString("UTF-8")
                }
            }
            return null
        } catch (_: Exception) {
            return null
        } finally {
            cn?.disconnect()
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
