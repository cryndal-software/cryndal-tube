package com.skyble.tube.data

import com.skyble.tube.model.MediaSource
import com.skyble.tube.model.ResolutionResult
import com.skyble.tube.model.StreamOption
import com.skyble.tube.model.SubtitleOption
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.util.Locale
import java.util.regex.Pattern

/**
 * Secondary YouTube InnerTube / Piped / Invidious resolver powered by OkHttp 5
 * used as fallback alongside NewPipeExtractor v0.27.2.
 */
object TubeResolver {

    private val CLIENT_KEY = charArrayOf(
        'A', 'I', 'z', 'a', 'S', 'y', 'A', '8', 'e', 'i', 'Z', 'm', 'M', '1',
        'F', 'a', 'D', 'V', 'j', 'R', 'y', '-', 'd', 'f', '2', 'K', 'T', 'y',
        'Q', '_', 'v', 'z', '_', 'y', 'Y', 'M', '3', '9', 'w'
    ).concatToString()

    const val ANDROID_UA =
        "com.google.android.youtube/21.01.38 (Linux; U; Android 15) gzip"
    const val VR_UA =
        "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; en_US; " +
            "Quest 3 Build/SQ3A.220605.009.A1) gzip"
    const val TS_UA =
        "com.google.android.youtube/1.9 (Linux; U; Android 11) gzip"
    const val IOS_UA =
        "com.google.ios.youtube/21.01.0 (iPhone16,2; U; CPU iOS 18_4_0 like Mac OS X)"
    const val VISIONOS_UA =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 " +
            "(KHTML, like Gecko) Version/26.0 Safari/605.1.15"
    private const val YT_CONSENT_COOKIE = "SOCS=CAESEwgDEgk0ODE3Nzk3MjQaAmVuIAEaBgiA_LyaBg"

    private val HOSTS = arrayOf(
        "https://api.piped.private.coffee",
        "https://pipedapi.leptons.xyz",
        "https://pipedapi.adminforge.de",
        "https://pipedapi.kavin.rocks",
        "https://pipedapi.drgns.space"
    )

    private val INV_HOSTS = arrayOf(
        "https://inv.nadeko.net",
        "https://invidious.privacydev.net",
        "https://invidious.flokinet.to",
        "https://invidious.f5.si",
        "https://yewtu.be"
    )

    private const val INV_LIST = "https://api.invidious.io/instances.json?sort_by=health"

    private val LINK_PATTERN = Pattern.compile("https?://\\S+")
    private val V_PARAM = Pattern.compile("[?&]v=([A-Za-z0-9_-]{11})")
    private val SHORTS = Pattern.compile("/(?:shorts|embed|live|v)/([A-Za-z0-9_-]{11})")
    private val BARE = Pattern.compile("^[A-Za-z0-9_-]{11}$")
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    @Volatile
    var lastError: String = ""
        private set

    @Volatile
    var lastTitle: String = ""
        private set

    @Volatile
    var lastSubtitles: List<SubtitleOption> = emptyList()
        private set

    @Volatile
    private var visitorCache: String? = null

    @Volatile
    private var visitorCacheTimeMs: Long = 0L

    fun firstLink(raw: String?): String? {
        if (raw == null) return null
        val s = raw.trim()
        val m = LINK_PATTERN.matcher(s)
        if (!m.find()) return s
        return m.group().trimEnd('.', ',', ';', ')', ']', '"', '\'')
    }

    fun friendlyError(): String {
        val npeErr = NpeResolver.lastError.lowercase(Locale.US)
        val e = lastError.lowercase(Locale.US)
        if (e.contains("bot") || e.contains("sign in") || e.contains("captcha") ||
            npeErr.contains("bot") || npeErr.contains("sign in") || npeErr.contains("captcha") ||
            npeErr.contains("recaptcha")
        ) {
            return "YouTube blocked this request with a bot check (common on VPNs). Turn off VPN or switch networks and try again."
        }
        if (e.isEmpty() && npeErr.isEmpty()) return ""
        return "Could not extract playable streams for this video. Some age-restricted or DRM-protected videos are restricted."
    }

    fun isYouTube(url: String?): Boolean {
        if (url == null) return false
        val u = url.lowercase(Locale.US)
        return u.contains("youtube.com") || u.contains("youtu.be") ||
            u.contains("youtube-nocookie.com") || u.startsWith("vnd.youtube")
    }

    fun videoId(url: String?): String? {
        if (url == null) return null
        var u = url.trim()
        if (!isYouTube(u)) return null
        var m = V_PARAM.matcher(u)
        if (m.find()) return m.group(1)
        m = SHORTS.matcher(u)
        if (m.find()) return m.group(1)
        var cut = u.indexOf('?')
        if (cut > 0) u = u.substring(0, cut)
        cut = u.indexOf('#')
        if (cut > 0) u = u.substring(0, cut)
        val tail = u.substring(u.lastIndexOf('/') + 1)
        return if (BARE.matcher(tail).matches()) tail else null
    }

    fun resolve(id: String?): ResolutionResult {
        val out = ArrayList<StreamOption>()
        lastError = ""
        lastTitle = ""
        lastSubtitles = emptyList()
        if (id == null || id.length != 11) {
            return ResolutionResult("", out, source = MediaSource.YOUTUBE)
        }
        val deadline = System.currentTimeMillis() + 20_000L
        val thumb = "https://i.ytimg.com/vi/$id/hqdefault.jpg"
        val pageUrl = "https://www.youtube.com/watch?v=$id"

        try {
            if (innertube(id, out)) {
                return ResolutionResult(
                    title = lastTitle,
                    options = out,
                    thumbnailUrl = thumb,
                    source = MediaSource.YOUTUBE,
                    videoId = id,
                    pageUrl = pageUrl,
                    subtitles = lastSubtitles
                )
            }
        } catch (_: Exception) {
        }

        for (host in HOSTS) {
            if (System.currentTimeMillis() > deadline) break
            if (tryPiped(host, id, out)) {
                return ResolutionResult(
                    title = lastTitle,
                    options = out,
                    thumbnailUrl = thumb,
                    source = MediaSource.YOUTUBE,
                    videoId = id,
                    pageUrl = pageUrl,
                    subtitles = lastSubtitles
                )
            }
        }
        for (host in INV_HOSTS) {
            if (System.currentTimeMillis() > deadline) break
            if (tryInvidious(host, id, out)) {
                return ResolutionResult(
                    title = lastTitle,
                    options = out,
                    thumbnailUrl = thumb,
                    source = MediaSource.YOUTUBE,
                    videoId = id,
                    pageUrl = pageUrl
                )
            }
        }
        for (host in invidiousFromList()) {
            if (System.currentTimeMillis() > deadline) break
            if (tryInvidious(host, id, out)) break
        }
        return ResolutionResult(
            title = lastTitle,
            options = out,
            thumbnailUrl = thumb,
            source = MediaSource.YOUTUBE,
            videoId = id,
            pageUrl = pageUrl
        )
    }

    fun resolveAllCandidateLists(id: String?): List<List<StreamOption>> {
        if (id == null || id.length != 11) return emptyList()
        val lists = ArrayList<List<StreamOption>>(5)
        val vd = visitorData()
        val clients = arrayOf(
            arrayOf(vrClient(vd), "28", "1.65.10", VR_UA),
            arrayOf(visionOsClient(vd), "101", "1.02", VISIONOS_UA),
            arrayOf(iosClient(vd), "5", "21.01.0", IOS_UA),
            arrayOf(androidClient(vd), "3", "21.01.38", ANDROID_UA),
            arrayOf(testsuiteClient(vd), "30", "1.9", TS_UA)
        )
        for (c in clients) {
            try {
                val got = player(id, c[0], c[1], c[2], c[3], vd)
                if (got.isNotEmpty()) lists.add(got)
            } catch (_: Exception) {
            }
        }
        return lists
    }

    fun resolveFrontendFallback(id: String?): List<StreamOption> {
        if (id == null || id.length != 11) return emptyList()
        val out = ArrayList<StreamOption>()
        for (host in HOSTS) {
            if (tryPiped(host, id, out)) return out
        }
        for (host in INV_HOSTS) {
            if (tryInvidious(host, id, out)) return out
        }
        return out
    }

    private fun deviceCountry(): String {
        val c = Locale.getDefault().country
        return if (c.length == 2) c.uppercase(Locale.US) else "US"
    }

    private fun androidClient(visitor: String?): String =
        "{\"clientName\":\"ANDROID\",\"clientVersion\":\"21.01.38\"," +
            "\"androidSdkVersion\":35,\"osName\":\"Android\",\"osVersion\":\"15\"," +
            "\"hl\":\"en\",\"gl\":\"${deviceCountry()}\",\"utcOffsetMinutes\":0" +
            (if (visitor == null) "" else ",\"visitorData\":\"$visitor\"") + "}"

    private fun vrClient(visitor: String?): String =
        "{\"clientName\":\"ANDROID_VR\",\"clientVersion\":\"1.65.10\"," +
            "\"deviceMake\":\"Oculus\",\"deviceModel\":\"Quest 3\"," +
            "\"osName\":\"Android\",\"osVersion\":\"12L\",\"androidSdkVersion\":32," +
            "\"hl\":\"en\",\"gl\":\"${deviceCountry()}\",\"utcOffsetMinutes\":0" +
            (if (visitor == null) "" else ",\"visitorData\":\"$visitor\"") + "}"

    private fun visionOsClient(visitor: String?): String =
        "{\"clientName\":\"VISIONOS\",\"clientVersion\":\"1.02\"," +
            "\"deviceMake\":\"Apple\",\"deviceModel\":\"RealityDevice17,1\"," +
            "\"osName\":\"visionOS\",\"osVersion\":\"2.3\"," +
            "\"hl\":\"en\",\"gl\":\"${deviceCountry()}\",\"utcOffsetMinutes\":0" +
            (if (visitor == null) "" else ",\"visitorData\":\"$visitor\"") + "}"

    private fun iosClient(visitor: String?): String =
        "{\"clientName\":\"IOS\",\"clientVersion\":\"21.01.0\"," +
            "\"deviceMake\":\"Apple\",\"deviceModel\":\"iPhone16,2\"," +
            "\"osName\":\"iPhone\",\"osVersion\":\"18.4.0.22E240\"," +
            "\"hl\":\"en\",\"gl\":\"${deviceCountry()}\",\"utcOffsetMinutes\":0" +
            (if (visitor == null) "" else ",\"visitorData\":\"$visitor\"") + "}"

    private fun testsuiteClient(visitor: String?): String =
        "{\"clientName\":\"ANDROID_TESTSUITE\",\"clientVersion\":\"1.9\"," +
            "\"androidSdkVersion\":30,\"osName\":\"Android\",\"osVersion\":\"11\"," +
            "\"hl\":\"en\",\"gl\":\"${deviceCountry()}\"" +
            (if (visitor == null) "" else ",\"visitorData\":\"$visitor\"") + "}"

    private fun innertube(id: String, out: MutableList<StreamOption>): Boolean {
        val vd = visitorData()
        val clients = arrayOf(
            arrayOf(vrClient(vd), "28", "1.65.10", VR_UA),
            arrayOf(visionOsClient(vd), "101", "1.02", VISIONOS_UA),
            arrayOf(iosClient(vd), "5", "21.01.0", IOS_UA),
            arrayOf(androidClient(vd), "3", "21.01.38", ANDROID_UA),
            arrayOf(testsuiteClient(vd), "30", "1.9", TS_UA)
        )
        for (c in clients) {
            val got = player(id, c[0], c[1], c[2], c[3], vd)
            if (got.isEmpty()) continue
            out.addAll(got)
            return true
        }
        return false
    }

    private fun visitorData(): String? {
        val now = System.currentTimeMillis()
        val cached = visitorCache
        if (cached != null) {
            val ttl = if (cached.isEmpty()) 60_000L else 10 * 60_000L
            if (now - visitorCacheTimeMs < ttl) {
                return cached.ifEmpty { null }
            }
        }
        visitorCacheTimeMs = now
        val resp = post(
            "https://www.youtube.com/youtubei/v1/visitor_id?key=$CLIENT_KEY",
            "{\"context\":{\"client\":${vrClient(null)}}}",
            VR_UA,
            "28",
            "1.65.10",
            null
        )
        if (resp == null) {
            visitorCache = ""
            return null
        }
        var found = ""
        try {
            val o = JSONObject(resp)
            val ctx = o.optJSONObject("responseContext")
            found = ctx?.optString("visitorData", "") ?: ""
            if (found.isEmpty()) found = o.optString("visitorData", "")
        } catch (_: Exception) {
        }
        visitorCache = found
        return found.ifEmpty { null }
    }

    private fun player(
        id: String,
        clientJson: String,
        clientName: String,
        clientVersion: String,
        ua: String,
        visitorId: String?
    ): List<StreamOption> {
        val found = ArrayList<StreamOption>()
        val body = "{\"context\":{\"client\":$clientJson" +
            ",\"user\":{\"lockedSafetyMode\":false},\"request\":{\"useSsl\":true}}," +
            "\"videoId\":\"$id\",\"contentCheckOk\":true,\"racyCheckOk\":true}"
        val resp = post(
            "https://www.youtube.com/youtubei/v1/player?key=$CLIENT_KEY",
            body,
            ua,
            clientName,
            clientVersion,
            visitorId
        ) ?: return found

        return try {
            val o = JSONObject(resp)
            val details = o.optJSONObject("videoDetails")
            if (details != null) {
                val title = details.optString("title", "")
                if (title.isNotEmpty()) lastTitle = title
            }
            if (lastSubtitles.isEmpty()) {
                val parsedSubs = parseCaptionTracks(o)
                if (parsedSubs.isNotEmpty()) lastSubtitles = parsedSubs
            }
            val status = o.optJSONObject("playabilityStatus")
            if (status != null && status.optString("status") != "OK") {
                val reason = status.optString("reason", "")
                if (reason.isNotEmpty()) lastError = reason
                return found
            }
            val sd = o.optJSONObject("streamingData") ?: return found

            var m4aAudio: String? = null
            var m4aAudioLen = 0L
            var opusAudio: String? = null
            var opusAudioLen = 0L
            val adaptive = sd.optJSONArray("adaptiveFormats")
            if (adaptive != null) {
                for (i in 0 until adaptive.length()) {
                    val f = adaptive.optJSONObject(i) ?: continue
                    val mime = f.optString("mimeType", "")
                    val u = f.optString("url", "")
                    if (u.isEmpty()) continue
                    val len = f.optLong("contentLength", 0L)
                    if (mime.startsWith("audio/mp4")) {
                        if (m4aAudio == null || f.optInt("itag", 0) == 140) {
                            m4aAudio = u
                            m4aAudioLen = len
                        }
                    } else if (mime.startsWith("audio/webm")) {
                        val br = f.optInt("bitrate", 0)
                        if (opusAudio == null || br > 100_000) {
                            opusAudio = u
                            opusAudioLen = len
                        }
                    }
                }
            }

            val fm = sd.optJSONArray("formats")
            if (fm != null) {
                for (i in 0 until fm.length()) {
                    val f = fm.optJSONObject(i) ?: continue
                    val u = f.optString("url", "")
                    if (u.isEmpty()) continue
                    if (!f.optString("mimeType", "").startsWith("video/mp4")) continue
                    val q = f.optString("qualityLabel", "360p")
                    found.add(
                        StreamOption(
                            url = u,
                            quality = cleanQuality(q),
                            sizeText = sizeText(f.optLong("contentLength", 0L)),
                            audioUrl = "",
                            extension = "mp4"
                        )
                    )
                }
            }

            if (adaptive != null && (m4aAudio != null || opusAudio != null)) {
                val perHeight = LinkedHashMap<Int, Pair<Int, StreamOption>>()
                for (i in 0 until adaptive.length()) {
                    val f = adaptive.optJSONObject(i) ?: continue
                    val mime = f.optString("mimeType", "")
                    val isMp4 = mime.startsWith("video/mp4")
                    val isWebm = mime.startsWith("video/webm")
                    if (!isMp4 && !isWebm) continue
                    val h = f.optInt("height", 0)
                    val label = f.optString("qualityLabel", "")
                    val parsedHeight = if (h > 0) h else rank(label)
                    if (parsedHeight < 360) continue
                    val u = f.optString("url", "")
                    if (u.isEmpty()) continue
                    val len = f.optLong("contentLength", 0L)
                    val pairedAudio = if (isWebm) opusAudio else m4aAudio
                    if (pairedAudio == null) continue
                    val audioLen = if (isWebm) opusAudioLen else m4aAudioLen
                    val score = when {
                        isMp4 && mime.contains("avc1") -> 30
                        isWebm && mime.contains("vp9") -> 20
                        isWebm -> 12
                        mime.contains("av01") -> 5
                        else -> 10
                    }
                    val normH = normalizeHeight(parsedHeight)
                    val existing = perHeight[normH]
                    if (existing == null || score > existing.first) {
                        val niceLabel = formatQualityLabel(
                            normH,
                            if (label.isEmpty()) "${normH}p" else cleanQuality(label)
                        )
                        perHeight[normH] = score to StreamOption(
                            url = u,
                            quality = niceLabel,
                            sizeText = sizeText(if (len > 0 && audioLen > 0) len + audioLen else 0L),
                            audioUrl = pairedAudio,
                            isWebM = isWebm,
                            extension = if (isWebm) "webm" else "mp4"
                        )
                    }
                }
                perHeight.keys.sortedDescending().forEach { key ->
                    perHeight[key]?.second?.let { found.add(it) }
                }
            }

            val bestAudio = m4aAudio ?: opusAudio
            val bestAudioLen = if (m4aAudio != null) m4aAudioLen else opusAudioLen
            if (bestAudio != null) {
                found.add(
                    StreamOption(
                        url = bestAudio,
                        quality = "320 kbps",
                        sizeText = if (bestAudioLen > 0) sizeText((bestAudioLen * 1.4).toLong()) else "High M4A",
                        isAudioOnly = true,
                        targetAudioBitrate = 320_000,
                        extension = "m4a"
                    )
                )
                if (m4aAudio != null) {
                    found.add(
                        StreamOption(
                            url = m4aAudio,
                            quality = "128 kbps (M4A)",
                            sizeText = sizeText(m4aAudioLen),
                            isAudioOnly = true,
                            targetAudioBitrate = 0,
                            extension = "m4a"
                        )
                    )
                }
            }

            if (found.isEmpty()) return found
            val videos = found.filter { !it.isAudioOnly }.sortedByDescending { rank(it.quality) }
            val audios = found.filter { it.isAudioOnly }.sortedByDescending { rank(it.quality) }
            val trimmed = ArrayList<StreamOption>(10)
            val seen = HashSet<String>()
            for (v in videos) {
                if (seen.add("V:" + v.quality)) trimmed.add(v)
            }
            for (a in audios) {
                if (seen.add("A:" + a.quality)) trimmed.add(a)
            }
            trimmed
        } catch (_: Exception) {
            found
        }
    }

    private fun parseCaptionTracks(playerJson: JSONObject): List<SubtitleOption> {
        val out = ArrayList<SubtitleOption>()
        try {
            val renderer = playerJson
                .optJSONObject("captions")
                ?.optJSONObject("playerCaptionsTracklistRenderer")
                ?: return out
            val tracks = renderer.optJSONArray("captionTracks") ?: return out
            val seen = HashSet<String>()
            for (i in 0 until tracks.length()) {
                val t = tracks.optJSONObject(i) ?: continue
                val baseUrl = t.optString("baseUrl", "")
                if (baseUrl.isBlank()) continue
                val lang = t.optString("languageCode", "en").ifBlank { "en" }
                val isAuto = t.optString("kind", "") == "asr"
                val key = "${lang.lowercase(Locale.US)}:$isAuto"
                if (!seen.add(key)) continue
                val nameObj = t.optJSONObject("name")
                val rawLabel = nameObj?.optString("simpleText", "")?.ifBlank { null }
                    ?: nameObj?.optJSONArray("runs")?.optJSONObject(0)?.optString("text", "")?.ifBlank { null }
                    ?: try {
                        Locale.forLanguageTag(lang).displayLanguage.takeIf { it.isNotBlank() }
                    } catch (_: Exception) {
                        null
                    }
                    ?: lang.uppercase(Locale.US)
                val label = if (isAuto && !rawLabel.contains("auto", ignoreCase = true)) {
                    "$rawLabel (Auto)"
                } else {
                    rawLabel
                }
                out.add(
                    SubtitleOption(
                        url = SubtitleHelper.normalizeYouTubeCaptionUrlToSrt(baseUrl),
                        languageCode = lang,
                        label = label,
                        format = "srt",
                        isAutoGenerated = isAuto
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out.sortedWith(
            compareBy<SubtitleOption>(
                { !it.languageCode.lowercase(Locale.US).startsWith("en") },
                { it.isAutoGenerated },
                { it.label }
            )
        ).take(24)
    }

    private fun normalizeHeight(h: Int): Int = when {
        h >= 2000 -> 2160
        h in 1350..1600 -> 1440
        h in 1000..1200 -> 1080
        h in 680..800 -> 720
        h in 440..540 -> 480
        else -> h
    }

    private fun formatQualityLabel(h: Int, fallback: String): String = when {
        h >= 2000 -> "2160p (4K)"
        h in 1350..1600 -> "1440p (2K)"
        h in 1000..1200 -> "1080p (FHD)"
        h in 680..800 -> "720p (HD)"
        h in 440..540 -> "480p"
        h in 320..400 -> "360p"
        else -> fallback
    }

    private fun post(
        url: String,
        body: String,
        ua: String,
        clientName: String,
        clientVersion: String,
        visitorId: String?
    ): String? {
        return try {
            val reqBuilder = Request.Builder()
                .url(url)
                .post(body.toRequestBody(JSON_MEDIA))
                .header("Content-Type", "application/json")
                .header("User-Agent", ua)
                .header("X-YouTube-Client-Name", clientName)
                .header("X-YouTube-Client-Version", clientVersion)
                .header("Origin", "https://www.youtube.com")
                .header("Referer", "https://www.youtube.com/")
                .header("Cookie", YT_CONSENT_COOKIE)
            if (!visitorId.isNullOrEmpty()) {
                reqBuilder.header("X-Goog-Visitor-Id", visitorId)
            }
            NetClient.apiClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val str = resp.body?.string()
                if (str.isNullOrEmpty()) null else str
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun tryPiped(host: String, id: String, out: MutableList<StreamOption>): Boolean {
        val body = get("$host/streams/${URLEncoder.encode(id, "UTF-8")}")
        return body != null && addPiped(body, out)
    }

    private fun tryInvidious(host: String, id: String, out: MutableList<StreamOption>): Boolean {
        val body = get("$host/api/v1/videos/${URLEncoder.encode(id, "UTF-8")}?fields=title,formatStreams")
        return body != null && addInvidious(body, out)
    }

    private fun invidiousFromList(): List<String> {
        val hosts = ArrayList<String>()
        try {
            val body = get(INV_LIST) ?: return hosts
            val arr = JSONArray(body)
            var i = 0
            while (i < arr.length() && hosts.size < 4) {
                val pair = arr.optJSONArray(i)
                val info = if (pair != null && pair.length() >= 2) pair.optJSONObject(1) else null
                if (info != null && info.optBoolean("api", false)) {
                    val uri = info.optString("uri", "")
                    if (uri.length > 8) hosts.add(uri.trimEnd('/'))
                }
                i++
            }
        } catch (_: Exception) {
        }
        return hosts
    }

    private fun addPiped(body: String, out: MutableList<StreamOption>): Boolean {
        return try {
            val o = JSONObject(body)
            if (o.has("error") && !o.isNull("error")) return false
            val pt = o.optString("title", "")
            if (pt.isNotEmpty()) lastTitle = pt
            val arr = o.optJSONArray("videoStreams") ?: return false
            val found = ArrayList<StreamOption>()
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                if (s.optBoolean("videoOnly", true)) continue
                val url = s.optString("url", "")
                val mime = s.optString("mimeType", "")
                if (url.isEmpty() || !mime.startsWith("video/mp4")) continue
                if (!downloadable(url)) continue
                var q = s.optString("quality", "")
                if (q.isEmpty()) q = s.optString("qualityLabel", "")
                val len = try {
                    s.optLong("contentLength", 0L)
                } catch (_: Exception) {
                    0L
                }
                found.add(
                    StreamOption(
                        url = url,
                        quality = cleanQuality(q),
                        sizeText = if (len > 0) sizeText(len) else "",
                        audioUrl = ""
                    )
                )
            }
            val audioArr = o.optJSONArray("audioStreams")
            if (audioArr != null && audioArr.length() > 0) {
                val firstAudio = audioArr.optJSONObject(0)
                val aUrl = firstAudio?.optString("url", "") ?: ""
                if (aUrl.isNotEmpty() && downloadable(aUrl)) {
                    found.add(
                        StreamOption(
                            url = aUrl,
                            quality = "320 kbps",
                            sizeText = "High M4A",
                            isAudioOnly = true,
                            targetAudioBitrate = 320_000,
                            extension = "m4a"
                        )
                    )
                }
            }
            finish(found, out)
        } catch (_: Exception) {
            false
        }
    }

    private fun addInvidious(body: String, out: MutableList<StreamOption>): Boolean {
        return try {
            val o = JSONObject(body)
            val pt = o.optString("title", "")
            if (pt.isNotEmpty()) lastTitle = pt
            val arr = o.optJSONArray("formatStreams") ?: return false
            val found = ArrayList<StreamOption>()
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                val url = s.optString("url", "")
                val type = s.optString("container", s.optString("type", ""))
                if (url.isEmpty() || !downloadable(url)) continue
                if (type.lowercase(Locale.US).contains("webm")) continue
                val q = s.optString("qualityLabel", s.optString("resolution", ""))
                found.add(
                    StreamOption(
                        url = url,
                        quality = cleanQuality(q),
                        sizeText = "",
                        audioUrl = ""
                    )
                )
            }
            if (found.isNotEmpty()) {
                found.add(
                    StreamOption(
                        url = found.first().url,
                        quality = "320 kbps",
                        sizeText = "M4A Audio",
                        isAudioOnly = true,
                        needsAudioExtraction = true,
                        targetAudioBitrate = 320_000,
                        extension = "m4a"
                    )
                )
            }
            finish(found, out)
        } catch (_: Exception) {
            false
        }
    }

    private fun finish(found: List<StreamOption>, out: MutableList<StreamOption>): Boolean {
        if (found.isEmpty()) return false
        val videos = found.filter { !it.isAudioOnly }.sortedByDescending { rank(it.quality) }
        val audios = found.filter { it.isAudioOnly }
        val seen = HashSet<String>()
        for (f in videos) {
            if (!seen.add(f.quality)) continue
            out.add(f)
            if (out.size >= 6) break
        }
        out.addAll(audios)
        return out.isNotEmpty()
    }

    private fun downloadable(url: String): Boolean {
        return try {
            val host = URI.create(url).host?.lowercase(Locale.US) ?: return false
            host.endsWith("googlevideo.com") ||
                host.contains("piped") ||
                host.contains("invidious") ||
                host.endsWith("youtube.com")
        } catch (_: Exception) {
            false
        }
    }

    private fun rank(q: String?): Int {
        if (q == null) return 0
        val digits = q.replace(Regex("[^0-9]"), "")
        if (digits.isEmpty()) return 0
        return try {
            (if (digits.length > 4) digits.substring(0, 4) else digits).toInt()
        } catch (_: Exception) {
            0
        }
    }

    private fun cleanQuality(q: String?): String {
        if (q.isNullOrEmpty()) return "Video"
        val s = q.replace("p60", "p").replace("p30", "p").replace("p25", "p").trim()
        return if (s.length > 14) s.substring(0, 14) else s
    }

    fun sizeText(bytes: Long): String {
        if (bytes <= 0) return ""
        if (bytes < 1024) return "$bytes B"
        if (bytes < 1024L * 1024L) return String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        if (bytes < 1024L * 1024L * 1024L) return String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
        return String.format(Locale.US, "%.2f GB", bytes / 1073741824.0)
    }

    private fun get(url: String): String? {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", "CryndalTube/2.1")
                .build()
            NetClient.apiClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val str = resp.body?.string()
                if (str.isNullOrEmpty()) null else str
            }
        } catch (_: Exception) {
            null
        }
    }
}
