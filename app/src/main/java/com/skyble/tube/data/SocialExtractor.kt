package com.skyble.tube.data

import com.skyble.tube.model.MediaSource
import com.skyble.tube.model.ResolutionResult
import com.skyble.tube.model.StreamOption
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.regex.Pattern

/**
 * Extracts downloadable video & audio streams from Facebook, Instagram, TikTok, X/Twitter,
 * and general HTML5/OpenGraph web pages.
 */
object SocialExtractor {

    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    fun detectSource(url: String): MediaSource {
        val u = url.lowercase(Locale.US)
        return when {
            TubeResolver.isYouTube(u) -> MediaSource.YOUTUBE
            u.contains("facebook.com") || u.contains("fb.watch") || u.contains("fb.com") -> MediaSource.FACEBOOK
            u.contains("instagram.com") || u.contains("instagr.am") -> MediaSource.INSTAGRAM
            u.contains("tiktok.com") -> MediaSource.TIKTOK
            u.contains("twitter.com") || u.contains("x.com") || u.contains("t.co/") -> MediaSource.TWITTER
            else -> MediaSource.WEB
        }
    }

    fun resolve(rawUrl: String): ResolutionResult {
        val source = detectSource(rawUrl)
        return when (source) {
            MediaSource.YOUTUBE -> {
                val id = TubeResolver.videoId(rawUrl)
                val vr = TubeResolver.resolve(id)
                val npe = NpeResolver.resolve(id)
                when {
                    vr.options.isNotEmpty() && npe.options.isNotEmpty() -> {
                        val merged = ArrayList<StreamOption>(vr.options.size + npe.options.size)
                        val seen = HashSet<String>()
                        for (opt in vr.options) {
                            if (seen.add("${opt.isAudioOnly}:${opt.quality}")) merged.add(opt)
                        }
                        for (opt in npe.options) {
                            if (seen.add("${opt.isAudioOnly}:${opt.quality}")) merged.add(opt)
                        }
                        npe.copy(
                            title = npe.title.ifBlank { vr.title },
                            options = merged
                        )
                    }
                    vr.options.isNotEmpty() -> vr
                    else -> npe
                }
            }
            MediaSource.FACEBOOK -> resolveFacebook(rawUrl)
            MediaSource.INSTAGRAM -> resolveInstagram(rawUrl)
            MediaSource.TIKTOK -> resolveTikTok(rawUrl)
            MediaSource.TWITTER -> resolveTwitter(rawUrl)
            else -> resolveGenericWeb(rawUrl, source)
        }
    }

    // ------------------------------------------------------------ Facebook

    private fun resolveFacebook(rawUrl: String): ResolutionResult {
        val finalUrl = followRedirects(rawUrl)
        val options = ArrayList<StreamOption>()
        var title = "Facebook Video"
        var thumb = ""

        val htmlPages = listOfNotNull(
            fetchText(finalUrl, DESKTOP_UA),
            fetchText(toMobileFacebook(finalUrl), MOBILE_UA)
        )

        for (html in htmlPages) {
            val doc = try { Jsoup.parse(html) } catch (_: Exception) { null }
            if (doc != null) {
                val ogTitle = doc.selectFirst("meta[property=og:title]")?.attr("content")
                if (!ogTitle.isNullOrBlank()) title = ogTitle.trim()
                val ogImage = doc.selectFirst("meta[property=og:image]")?.attr("content")
                if (!ogImage.isNullOrBlank() && thumb.isEmpty()) thumb = ogImage.trim()
                val ogVideo = doc.selectFirst("meta[property=og:video], meta[property=og:video:secure_url]")?.attr("content")
                if (!ogVideo.isNullOrBlank()) addUniqueVideo(options, unescapeUrl(ogVideo), "HD / Original")
            }

            val hdPatterns = listOf(
                "\"browser_native_hd_url\"\\s*:\\s*\"([^\"]+)\"",
                "\"playable_url_quality_hd\"\\s*:\\s*\"([^\"]+)\"",
                "\"hd_src_no_ratelimit\"\\s*:\\s*\"([^\"]+)\"",
                "\"hd_src\"\\s*:\\s*\"([^\"]+)\""
            )
            val sdPatterns = listOf(
                "\"browser_native_sd_url\"\\s*:\\s*\"([^\"]+)\"",
                "\"playable_url\"\\s*:\\s*\"([^\"]+)\"",
                "\"sd_src_no_ratelimit\"\\s*:\\s*\"([^\"]+)\"",
                "\"sd_src\"\\s*:\\s*\"([^\"]+)\""
            )

            for (pat in hdPatterns) {
                extractRegex(html, pat)?.let { addUniqueVideo(options, unescapeUrl(it), "1080p (HD)") }
            }
            for (pat in sdPatterns) {
                extractRegex(html, pat)?.let { addUniqueVideo(options, unescapeUrl(it), "480p (SD)") }
            }
            extractRegex(html, "video_redirect/\\?src=([^\"&]+)")?.let { encoded ->
                val decoded = try { URLDecoder.decode(encoded, "UTF-8") } catch (_: Exception) { encoded }
                addUniqueVideo(options, unescapeUrl(decoded), "MP4 Video")
            }
        }

        appendAudioExtractOption(options)
        return ResolutionResult(
            title = title,
            options = options,
            thumbnailUrl = thumb,
            source = MediaSource.FACEBOOK,
            pageUrl = finalUrl
        )
    }

    private fun toMobileFacebook(url: String): String =
        url.replace("://www.facebook.com", "://mbasic.facebook.com")
            .replace("://m.facebook.com", "://mbasic.facebook.com")
            .replace("://facebook.com", "://mbasic.facebook.com")

    // ------------------------------------------------------------ Instagram

    private fun resolveInstagram(rawUrl: String): ResolutionResult {
        val finalUrl = followRedirects(rawUrl)
        val options = ArrayList<StreamOption>()
        var title = "Instagram Reel / Video"
        var thumb = ""

        val candidates = ArrayList<String>()
        val shortcode = extractRegex(finalUrl, "instagram\\.com/(?:reel|p|tv)/([A-Za-z0-9_-]+)")
        if (shortcode != null) {
            candidates.add("https://www.instagram.com/p/$shortcode/embed/captioned/")
            candidates.add("https://www.instagram.com/reel/$shortcode/")
        }
        candidates.add(finalUrl)

        for (target in candidates) {
            val html = fetchText(target, MOBILE_UA) ?: fetchText(target, DESKTOP_UA) ?: continue
            val doc = try { Jsoup.parse(html) } catch (_: Exception) { null }
            if (doc != null) {
                val ogTitle = doc.selectFirst("meta[property=og:title]")?.attr("content")
                if (!ogTitle.isNullOrBlank()) title = ogTitle.trim()
                val ogImage = doc.selectFirst("meta[property=og:image]")?.attr("content")
                if (!ogImage.isNullOrBlank() && thumb.isEmpty()) thumb = ogImage.trim()
                val ogVideo = doc.selectFirst("meta[property=og:video], meta[property=og:video:secure_url]")?.attr("content")
                if (!ogVideo.isNullOrBlank()) addUniqueVideo(options, unescapeUrl(ogVideo), "1080p (HD)")
                doc.select("video source[src], video[src]").forEach { el ->
                    val src = el.attr("src")
                    if (src.isNotBlank()) addUniqueVideo(options, unescapeUrl(src), "MP4 Video")
                }
            }
            val patterns = listOf(
                "\"video_url\"\\s*:\\s*\"([^\"]+)\"",
                "\"contentUrl\"\\s*:\\s*\"([^\"]+\\.mp4[^\"]*)\"",
                "\"url\"\\s*:\\s*\"(https:[^\"\\\\]*\\.mp4[^\"]*)\""
            )
            for (pat in patterns) {
                extractRegex(html, pat)?.let { addUniqueVideo(options, unescapeUrl(it), "HD Video") }
            }
            if (options.isNotEmpty()) break
        }

        appendAudioExtractOption(options)
        return ResolutionResult(
            title = title,
            options = options,
            thumbnailUrl = thumb,
            source = MediaSource.INSTAGRAM,
            pageUrl = finalUrl
        )
    }

    // ------------------------------------------------------------ TikTok

    private fun resolveTikTok(rawUrl: String): ResolutionResult {
        val finalUrl = followRedirects(rawUrl)
        val options = ArrayList<StreamOption>()
        var title = "TikTok Video"
        var author = ""
        var thumb = ""

        val apiBody = fetchText(
            "https://www.tikwm.com/api/?url=${URLEncoder.encode(finalUrl, "UTF-8")}&hd=1",
            MOBILE_UA
        )
        if (apiBody != null) {
            try {
                val root = JSONObject(apiBody)
                val data = root.optJSONObject("data")
                if (data != null) {
                    val t = data.optString("title", "")
                    if (t.isNotBlank()) title = t
                    author = data.optJSONObject("author")?.optString("nickname", "") ?: ""
                    thumb = data.optString("cover", "")
                    val hdPlay = data.optString("hdplay", "")
                    val play = data.optString("play", "")
                    val music = data.optString("music", "")
                    if (hdPlay.isNotBlank()) {
                        addUniqueVideo(options, hdPlay, "1080p (No Watermark)")
                    }
                    if (play.isNotBlank()) {
                        addUniqueVideo(options, play, "720p (MP4)")
                    }
                    if (music.isNotBlank()) {
                        options.add(
                            StreamOption(
                                url = music,
                                quality = "320 kbps",
                                sizeText = "M4A Audio",
                                isAudioOnly = true,
                                targetAudioBitrate = 320_000,
                                extension = "m4a"
                            )
                        )
                    }
                }
            } catch (_: Exception) {
            }
        }

        if (options.isEmpty()) {
            val generic = resolveGenericWeb(finalUrl, MediaSource.TIKTOK)
            if (generic.options.isNotEmpty()) return generic
        }
        if (options.none { it.isAudioOnly }) appendAudioExtractOption(options)

        return ResolutionResult(
            title = title,
            options = options,
            author = author,
            thumbnailUrl = thumb,
            source = MediaSource.TIKTOK,
            pageUrl = finalUrl
        )
    }

    // ------------------------------------------------------------ X / Twitter

    private fun resolveTwitter(rawUrl: String): ResolutionResult {
        val finalUrl = followRedirects(rawUrl)
        val options = ArrayList<StreamOption>()
        var title = "X Video"
        var author = ""
        var thumb = ""

        val tweetId = extractRegex(finalUrl, "(?:twitter\\.com|x\\.com)/[^/]+/status/(\\d+)")
        if (tweetId != null) {
            val fxBody = fetchText("https://api.fxtwitter.com/status/$tweetId", MOBILE_UA)
            if (fxBody != null) {
                try {
                    val root = JSONObject(fxBody)
                    val tweet = root.optJSONObject("tweet")
                    if (tweet != null) {
                        val txt = tweet.optString("text", "")
                        if (txt.isNotBlank()) title = txt.take(90)
                        author = tweet.optJSONObject("author")?.optString("name", "") ?: ""
                        val media = tweet.optJSONObject("media")
                        val videos = media?.optJSONArray("videos")
                        if (videos != null && videos.length() > 0) {
                            val first = videos.optJSONObject(0)
                            if (first != null) {
                                thumb = first.optString("thumbnail_url", "")
                                val variants = first.optJSONArray("variants")
                                if (variants != null) {
                                    val list = ArrayList<Pair<Int, String>>()
                                    for (i in 0 until variants.length()) {
                                        val v = variants.optJSONObject(i) ?: continue
                                        if (v.optString("content_type") == "video/mp4") {
                                            val url = v.optString("url", "")
                                            val br = v.optInt("bitrate", 0)
                                            if (url.isNotBlank()) list.add(br to url)
                                        }
                                    }
                                    list.sortedByDescending { it.first }.forEachIndexed { idx, (_, u) ->
                                        val label = when (idx) {
                                            0 -> "1080p (HD)"
                                            1 -> "720p"
                                            else -> "480p"
                                        }
                                        addUniqueVideo(options, u, label)
                                    }
                                }
                                val mainUrl = first.optString("url", "")
                                if (mainUrl.isNotBlank()) addUniqueVideo(options, mainUrl, "HD Video")
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
        }

        if (options.isEmpty()) {
            return resolveGenericWeb(finalUrl, MediaSource.TWITTER)
        }
        appendAudioExtractOption(options)
        return ResolutionResult(
            title = title,
            options = options,
            author = author,
            thumbnailUrl = thumb,
            source = MediaSource.TWITTER,
            pageUrl = finalUrl
        )
    }

    // ------------------------------------------------------------ Generic Web / Direct Video

    private fun resolveGenericWeb(rawUrl: String, source: MediaSource): ResolutionResult {
        val options = ArrayList<StreamOption>()
        var title = "Web Video"
        var thumb = ""

        val lower = rawUrl.lowercase(Locale.US)
        if (lower.endsWith(".mp4") || lower.contains(".mp4?") ||
            lower.endsWith(".webm") || lower.contains(".webm?")
        ) {
            options.add(StreamOption(url = rawUrl, quality = "Original Video", extension = "mp4"))
            appendAudioExtractOption(options)
            return ResolutionResult(title = "Direct Video", options = options, source = source, pageUrl = rawUrl)
        }
        if (lower.endsWith(".m4a") || lower.endsWith(".mp3") || lower.contains(".m4a?") || lower.contains(".mp3?")) {
            options.add(
                StreamOption(
                    url = rawUrl,
                    quality = "320 kbps",
                    isAudioOnly = true,
                    targetAudioBitrate = 320_000,
                    extension = "m4a"
                )
            )
            return ResolutionResult(title = "Direct Audio", options = options, source = source, pageUrl = rawUrl)
        }

        val html = fetchText(rawUrl, MOBILE_UA) ?: fetchText(rawUrl, DESKTOP_UA)
        if (html != null) {
            try {
                val doc = Jsoup.parse(html, rawUrl)
                title = doc.selectFirst("meta[property=og:title]")?.attr("content")
                    ?.takeIf { it.isNotBlank() }
                    ?: doc.title().takeIf { it.isNotBlank() }
                    ?: title
                thumb = doc.selectFirst("meta[property=og:image]")?.attr("content") ?: ""

                val metaUrls = listOf(
                    "meta[property=og:video:secure_url]",
                    "meta[property=og:video:url]",
                    "meta[property=og:video]",
                    "meta[name=twitter:player:stream]"
                )
                for (sel in metaUrls) {
                    val v = doc.selectFirst(sel)?.attr("content")
                    if (!v.isNullOrBlank() && (v.contains(".mp4") || v.contains("video"))) {
                        addUniqueVideo(options, unescapeUrl(v), "HD Video")
                    }
                }

                doc.select("video source[src], video[src]").forEach { el ->
                    val src = el.absUrl("src").ifBlank { el.attr("src") }
                    if (src.startsWith("http")) {
                        addUniqueVideo(options, src, "MP4 Video")
                    }
                }
            } catch (_: Exception) {
            }

            extractRegex(html, "(https?://[^\"'\\s<>]+\\.mp4(?:\\?[^\"'\\s<>]*)?)")?.let {
                addUniqueVideo(options, unescapeUrl(it), "MP4 Video")
            }
        }

        appendAudioExtractOption(options)
        return ResolutionResult(
            title = title,
            options = options,
            thumbnailUrl = thumb,
            source = source,
            pageUrl = rawUrl
        )
    }

    private fun appendAudioExtractOption(options: MutableList<StreamOption>) {
        val firstVideo = options.firstOrNull { !it.isAudioOnly } ?: return
        if (options.any { it.isAudioOnly }) return
        options.add(
            StreamOption(
                url = firstVideo.url,
                quality = "320 kbps",
                sizeText = "M4A Audio",
                isAudioOnly = true,
                needsAudioExtraction = true,
                targetAudioBitrate = 320_000,
                extension = "m4a"
            )
        )
        options.add(
            StreamOption(
                url = firstVideo.url,
                quality = "128 kbps",
                sizeText = "M4A Audio",
                isAudioOnly = true,
                needsAudioExtraction = true,
                targetAudioBitrate = 128_000,
                extension = "m4a"
            )
        )
    }

    private fun addUniqueVideo(options: MutableList<StreamOption>, url: String, quality: String) {
        if (!url.startsWith("http")) return
        if (options.any { it.url == url }) return
        options.add(StreamOption(url = url, quality = quality, extension = "mp4"))
    }

    private fun extractRegex(text: String, regex: String): String? {
        val m = Pattern.compile(regex).matcher(text)
        return if (m.find()) m.group(1) else null
    }

    private fun unescapeUrl(raw: String): String {
        var s = raw
            .replace("\\/", "/")
            .replace("\\u0026", "&")
            .replace("\\u0025", "%")
            .replace("\\u003d", "=")
            .replace("\\u003F", "?")
            .replace("&amp;", "&")
        if (s.startsWith("//")) s = "https:$s"
        return s.trim()
    }

    private fun followRedirects(url: String): String {
        var current = url
        for (i in 0 until 5) {
            var cn: HttpURLConnection? = null
            try {
                cn = (URL(current).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000
                    readTimeout = 6000
                    instanceFollowRedirects = false
                    requestMethod = "HEAD"
                    setRequestProperty("User-Agent", MOBILE_UA)
                }
                val code = cn.responseCode
                if (code in 300..399) {
                    val loc = cn.getHeaderField("Location") ?: break
                    current = URL(URL(current), loc).toString()
                } else {
                    break
                }
            } catch (_: Exception) {
                break
            } finally {
                cn?.disconnect()
            }
        }
        return current
    }

    private fun fetchText(url: String, ua: String): String? {
        var cn: HttpURLConnection? = null
        return try {
            cn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 10000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", ua)
                setRequestProperty("Accept", "text/html,application/json;q=0.9,*/*;q=0.8")
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            }
            val code = cn.responseCode
            if (code !in 200..299) return null
            val sb = StringBuilder()
            BufferedReader(InputStreamReader(cn.inputStream, Charsets.UTF_8)).use { r ->
                val buf = CharArray(16384)
                while (true) {
                    val n = r.read(buf)
                    if (n <= 0) break
                    sb.append(buf, 0, n)
                    if (sb.length > 4_000_000) break
                }
            }
            sb.toString()
        } catch (_: Exception) {
            null
        } finally {
            cn?.disconnect()
        }
    }
}
