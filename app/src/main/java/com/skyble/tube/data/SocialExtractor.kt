package com.skyble.tube.data

import com.skyble.tube.model.MediaSource
import com.skyble.tube.model.ResolutionResult
import com.skyble.tube.model.StreamOption
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.regex.Pattern

/**
 * Extracts downloadable video & audio streams from YouTube (via NewPipeExtractor v0.26.5 first,
 * with InnerTube fallback), Facebook (Reels, /share/r/, /share/v/, fb.watch, Watch),
 * Instagram, TikTok, X/Twitter, NewPipe-supported platforms, and HTML5/OpenGraph pages.
 */
object SocialExtractor {

    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private const val FB_CRAWLER_UA =
        "facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)"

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
                val npe = NpeResolver.resolve(id)
                val hasGoodVideo = npe.options.any { !it.isAudioOnly && (it.quality.contains("1080") || it.quality.contains("720") || it.quality.contains("1440") || it.quality.contains("2160")) }
                val hasAudio = npe.options.any { it.isAudioOnly }
                if (npe.options.isNotEmpty() && hasGoodVideo && hasAudio) {
                    npe
                } else {
                    val vr = TubeResolver.resolve(id)
                    when {
                        npe.options.isNotEmpty() && vr.options.isNotEmpty() -> {
                            val merged = ArrayList<StreamOption>(npe.options.size + vr.options.size)
                            val seen = HashSet<String>()
                            for (opt in npe.options) {
                                if (seen.add("${opt.isAudioOnly}:${opt.quality}")) merged.add(opt)
                            }
                            for (opt in vr.options) {
                                if (seen.add("${opt.isAudioOnly}:${opt.quality}")) merged.add(opt)
                            }
                            npe.copy(
                                title = npe.title.ifBlank { vr.title },
                                options = merged,
                                subtitles = npe.subtitles.ifEmpty { vr.subtitles }
                            )
                        }
                        npe.options.isNotEmpty() -> npe
                        else -> vr
                    }
                }
            }
            MediaSource.FACEBOOK -> resolveFacebook(rawUrl)
            MediaSource.INSTAGRAM -> resolveInstagram(rawUrl)
            MediaSource.TIKTOK -> resolveTikTok(rawUrl)
            MediaSource.TWITTER -> resolveTwitter(rawUrl)
            else -> NpeResolver.resolveSupportedServiceUrl(rawUrl) ?: resolveGenericWeb(rawUrl, source)
        }
    }

    // ------------------------------------------------------------ Facebook (Reels, /share/r/, Watch, fb.watch)

    private fun resolveFacebook(rawUrl: String): ResolutionResult {
        val cleanedInput = unwrapFacebookRedirect(rawUrl)
        val (redirectedUrl, initialHtml) = fetchWithFinalUrl(cleanedInput, DESKTOP_UA, facebookNav = true)
        var canonUrl = redirectedUrl.ifBlank { cleanedInput }

        val options = ArrayList<StreamOption>()
        var title = "Facebook Video"
        var thumb = ""

        val htmlPages = ArrayList<String>(5)
        if (!initialHtml.isNullOrBlank()) {
            htmlPages.add(initialHtml)
            extractFacebookCanonical(initialHtml)?.let { foundCanon ->
                if (foundCanon.startsWith("http")) canonUrl = foundCanon
            }
        }

        // Normalize to www.facebook.com and detect numeric reel/video ID if present
        val normalizedUrl = normalizeFacebookUrl(canonUrl)
        val reelId = extractRegex(normalizedUrl, "(?:/reel/|/videos/|/watch/?\\?v=|story_fbid=)(\\d+)")

        val targets = LinkedHashSet<String>()
        targets.add(normalizedUrl)
        if (reelId != null) {
            targets.add("https://www.facebook.com/reel/$reelId/")
            targets.add("https://www.facebook.com/watch/?v=$reelId")
            targets.add("https://m.facebook.com/reel/$reelId/")
        } else {
            targets.add(normalizedUrl.replace("://www.facebook.com", "://m.facebook.com"))
        }
        val encodedTarget = try {
            URLEncoder.encode(normalizedUrl, "UTF-8")
        } catch (_: Exception) {
            ""
        }
        if (encodedTarget.isNotEmpty()) {
            targets.add("https://www.facebook.com/plugins/video.php?href=$encodedTarget&show_text=0")
        }

        for (target in targets) {
            val isMobile = target.contains("://m.facebook.com")
            val body = fetchText(
                url = target,
                ua = if (isMobile) MOBILE_UA else DESKTOP_UA,
                facebookNav = true
            )
            if (!body.isNullOrBlank()) {
                htmlPages.add(body)
                if (options.isNotEmpty()) break
                extractFacebookFromHtml(body, options)?.let { meta ->
                    if (meta.first.isNotBlank()) title = meta.first
                    if (meta.second.isNotBlank() && thumb.isEmpty()) thumb = meta.second
                }
                if (options.isNotEmpty()) break
            }
        }

        if (options.isEmpty()) {
            // Crawler UA often receives direct og:video tags on public Reels
            for (target in listOf(normalizedUrl, reelId?.let { "https://www.facebook.com/reel/$it/" })) {
                if (target.isNullOrBlank()) continue
                val botHtml = fetchText(target, FB_CRAWLER_UA, facebookNav = false)
                if (!botHtml.isNullOrBlank()) {
                    htmlPages.add(botHtml)
                    extractFacebookFromHtml(botHtml, options)?.let { meta ->
                        if (meta.first.isNotBlank()) title = meta.first
                        if (meta.second.isNotBlank() && thumb.isEmpty()) thumb = meta.second
                    }
                    if (options.isNotEmpty()) break
                }
            }
        }

        if (options.isEmpty()) {
            for (html in htmlPages) {
                extractFacebookFromHtml(html, options)?.let { meta ->
                    if (meta.first.isNotBlank()) title = meta.first
                    if (meta.second.isNotBlank() && thumb.isEmpty()) thumb = meta.second
                }
                if (options.isNotEmpty()) break
            }
        }

        if (title == "Facebook Video" && normalizedUrl.contains("/reel")) {
            title = "Facebook Reel"
        }
        appendAudioExtractOption(options)
        return ResolutionResult(
            title = title,
            options = options,
            thumbnailUrl = thumb,
            source = MediaSource.FACEBOOK,
            pageUrl = normalizedUrl
        )
    }

    private fun extractFacebookFromHtml(
        html: String,
        options: MutableList<StreamOption>
    ): Pair<String, String>? {
        var title = ""
        var thumb = ""

        val doc = try { Jsoup.parse(html) } catch (_: Exception) { null }
        if (doc != null) {
            val ogTitle = doc.selectFirst("meta[property=og:title]")?.attr("content")
                ?: doc.selectFirst("meta[name=twitter:title]")?.attr("content")
                ?: doc.title()
            if (!ogTitle.isNullOrBlank() &&
                !ogTitle.equals("Facebook", ignoreCase = true) &&
                !ogTitle.contains("Log in", ignoreCase = true)
            ) {
                title = ogTitle.trim()
            }
            val ogImage = doc.selectFirst("meta[property=og:image]")?.attr("content")
            if (!ogImage.isNullOrBlank()) thumb = ogImage.trim()
            val ogVideo = doc.selectFirst("meta[property=og:video], meta[property=og:video:secure_url], meta[property=og:video:url]")
                ?.attr("content")
            if (!ogVideo.isNullOrBlank()) {
                addUniqueVideo(options, unescapeUrl(ogVideo), "HD / Original")
            }
            doc.select("video source[src], video[src]").forEach { el ->
                val src = el.attr("src")
                if (src.isNotBlank()) addUniqueVideo(options, unescapeUrl(src), "MP4 Video")
            }
        }

        val hdPatterns = listOf(
            "\"browser_native_hd_url\"\\s*:\\s*\"([^\"]+)\"",
            "\"playable_url_quality_hd\"\\s*:\\s*\"([^\"]+)\"",
            "\"hd_src_no_ratelimit\"\\s*:\\s*\"([^\"]+)\"",
            "\"hd_src\"\\s*:\\s*\"([^\"]+)\"",
            "\"hd_url\"\\s*:\\s*\"([^\"]+)\""
        )
        val sdPatterns = listOf(
            "\"browser_native_sd_url\"\\s*:\\s*\"([^\"]+)\"",
            "\"playable_url\"\\s*:\\s*\"([^\"]+)\"",
            "\"sd_src_no_ratelimit\"\\s*:\\s*\"([^\"]+)\"",
            "\"sd_src\"\\s*:\\s*\"([^\"]+)\"",
            "\"sd_url\"\\s*:\\s*\"([^\"]+)\""
        )

        for (pat in hdPatterns) {
            extractAllRegex(html, pat).forEach {
                addUniqueVideo(options, unescapeUrl(it), "1080p (HD)")
            }
        }

        // Modern Relay progressive_urls array
        val progressiveMatcher = Pattern.compile(
            "\"progressive_url\"\\s*:\\s*\"([^\"]+)\"[^\\}]{0,180}?\"quality\"\\s*:\\s*\"(HD|SD)\"",
            Pattern.CASE_INSENSITIVE
        ).matcher(html)
        while (progressiveMatcher.find()) {
            val u = unescapeUrl(progressiveMatcher.group(1) ?: "")
            val q = progressiveMatcher.group(2)?.uppercase(Locale.US) ?: "HD"
            addUniqueVideo(options, u, if (q == "HD") "1080p (HD)" else "480p (SD)")
        }
        extractAllRegex(html, "\"progressive_url\"\\s*:\\s*\"([^\"]+)\"").forEach {
            addUniqueVideo(options, unescapeUrl(it), "HD Video")
        }

        for (pat in sdPatterns) {
            extractAllRegex(html, pat).forEach {
                addUniqueVideo(options, unescapeUrl(it), "480p (SD)")
            }
        }

        extractRegex(html, "video_redirect/\\?src=([^\"&]+)")?.let { encoded ->
            val decoded = try { URLDecoder.decode(encoded, "UTF-8") } catch (_: Exception) { encoded }
            addUniqueVideo(options, unescapeUrl(decoded), "MP4 Video")
        }

        // Last-resort scan for progressive fbcdn .mp4 URLs embedded in scripts (excluding audio/dash segments)
        if (options.isEmpty()) {
            val cdnPat = Pattern.compile(
                "(https?:(?:\\\\/|/)+[^\"'\\s<>\\\\]*fbcdn\\.net[^\"'\\s<>\\\\]*\\.mp4[^\"'\\s<>\\\\]*)"
            ).matcher(html)
            while (cdnPat.find()) {
                val cand = unescapeUrl(cdnPat.group(1) ?: "")
                val lower = cand.lowercase(Locale.US)
                if (lower.contains("bytestart=") ||
                    lower.contains("audio") ||
                    lower.contains("dash_aac") ||
                    lower.contains("hev_aac")
                ) {
                    continue
                }
                addUniqueVideo(options, cand, "HD Video")
                if (options.size >= 3) break
            }
        }

        return title to thumb
    }

    private fun extractFacebookCanonical(html: String): String? {
        try {
            val doc = Jsoup.parse(html)
            val ogUrl = doc.selectFirst("meta[property=og:url]")?.attr("content")
            if (!ogUrl.isNullOrBlank() && (ogUrl.contains("/reel/") || ogUrl.contains("/videos/") || ogUrl.contains("watch"))) {
                return ogUrl.trim()
            }
            val canon = doc.selectFirst("link[rel=canonical]")?.attr("href")
            if (!canon.isNullOrBlank() && (canon.contains("/reel/") || canon.contains("/videos/") || canon.contains("watch"))) {
                return canon.trim()
            }
        } catch (_: Exception) {
        }
        val embedded = extractRegex(html, "\"(?:canonical_url|permalink_url|url)\"\\s*:\\s*\"(https?:\\\\/\\\\/[^\"]*facebook\\.com\\\\/(?:reel|videos|watch)[^\"]+)\"")
        return embedded?.let { unescapeUrl(it) }
    }

    private fun unwrapFacebookRedirect(url: String): String {
        if (url.contains("l.facebook.com/l.php") || url.contains("lm.facebook.com/l.php")) {
            val u = extractRegex(url, "[?&]u=([^&]+)")
            if (!u.isNullOrBlank()) {
                return try { URLDecoder.decode(u, "UTF-8") } catch (_: Exception) { url }
            }
        }
        return url
    }

    private fun normalizeFacebookUrl(url: String): String {
        return url
            .replace("://m.facebook.com", "://www.facebook.com")
            .replace("://mbasic.facebook.com", "://www.facebook.com")
            .replace("://web.facebook.com", "://www.facebook.com")
            .replace("://touch.facebook.com", "://www.facebook.com")
    }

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

    private fun extractAllRegex(text: String, regex: String): List<String> {
        val out = ArrayList<String>()
        val m = Pattern.compile(regex).matcher(text)
        while (m.find()) {
            m.group(1)?.let { out.add(it) }
        }
        return out
    }

    private fun unescapeUrl(raw: String): String {
        var s = raw
            .replace("\\u002F", "/")
            .replace("\\u002f", "/")
            .replace("\\/", "/")
            .replace("\\u0026", "&")
            .replace("\\u0025", "%")
            .replace("\\u003d", "=")
            .replace("\\u003D", "=")
            .replace("\\u003F", "?")
            .replace("\\u003f", "?")
            .replace("&#x2F;", "/")
            .replace("&#038;", "&")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
        if (s.startsWith("//")) s = "https:$s"
        return s.trim()
    }

    private fun followRedirects(url: String): String {
        return try {
            val req = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", MOBILE_UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .build()
            NetClient.apiClient.newCall(req).execute().use { resp ->
                resp.request.url.toString()
            }
        } catch (_: Exception) {
            url
        }
    }

    private fun fetchWithFinalUrl(
        url: String,
        ua: String,
        facebookNav: Boolean
    ): Pair<String, String?> {
        return try {
            val b = Request.Builder()
                .url(url)
                .header("User-Agent", ua)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
            if (facebookNav) {
                b.header("Sec-Fetch-Dest", "document")
                b.header("Sec-Fetch-Mode", "navigate")
                b.header("Sec-Fetch-Site", "none")
                b.header("Sec-Fetch-User", "?1")
                b.header("Upgrade-Insecure-Requests", "1")
            }
            NetClient.apiClient.newCall(b.build()).execute().use { resp ->
                val final = resp.request.url.toString()
                val body = if (resp.isSuccessful) resp.body?.string() else null
                final to body
            }
        } catch (_: Exception) {
            url to null
        }
    }

    private fun fetchText(url: String, ua: String, facebookNav: Boolean = false): String? {
        return try {
            val b = Request.Builder()
                .url(url)
                .header("User-Agent", ua)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,application/json;q=0.8,*/*;q=0.7")
                .header("Accept-Language", "en-US,en;q=0.9")
            if (facebookNav) {
                b.header("Sec-Fetch-Dest", "document")
                b.header("Sec-Fetch-Mode", "navigate")
                b.header("Sec-Fetch-Site", "none")
                b.header("Sec-Fetch-User", "?1")
                b.header("Upgrade-Insecure-Requests", "1")
            }
            NetClient.apiClient.newCall(b.build()).execute().use { resp ->
                if (!resp.isSuccessful) return null
                resp.body?.string()
            }
        } catch (_: Exception) {
            null
        }
    }
}
