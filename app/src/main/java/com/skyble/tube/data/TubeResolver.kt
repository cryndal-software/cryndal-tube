package com.skyble.tube.data

import com.skyble.tube.model.MediaSource
import com.skyble.tube.model.ResolutionResult
import com.skyble.tube.model.StreamOption
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.regex.Pattern

/**
 * Fallback YouTube resolver via InnerTube player API, Piped, and Invidious front-ends
 * supporting up to 4K (2160p) video and 320 kbps audio options.
 */
object TubeResolver {

    private val CLIENT_KEY = charArrayOf(
        'A', 'I', 'z', 'a', 'S', 'y', 'A', '8', 'e', 'i', 'Z', 'm', 'M', '1',
        'F', 'a', 'D', 'V', 'j', 'R', 'y', '-', 'd', 'f', '2', 'K', 'T', 'y',
        'Q', '_', 'v', 'z', '_', 'y', 'Y', 'M', '3', '9', 'w'
    ).concatToString()

    const val ANDROID_UA =
        "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip"
    const val VR_UA =
        "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 12; en_US; " +
            "Quest 3 Build/SQ3A.220605.009.A1) gzip"
    const val TS_UA =
        "com.google.android.youtube/1.9 (Linux; U; Android 11) gzip"
    const val IOS_UA =
        "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X)"

    private val HOSTS = arrayOf(
        "https://api.piped.private.coffee",
        "https://pipedapi.adminforge.de",
        "https://pipedapi.kavin.rocks",
        "https://pipedapi.reallyaweso.me",
        "https://pipedapi.drgns.space"
    )

    private val INV_HOSTS = arrayOf(
        "https://inv.nadeko.net",
        "https://invidious.f5.si",
        "https://yewtu.be"
    )

    private const val INV_LIST = "https://api.invidious.io/instances.json?sort_by=health"

    private val LINK_PATTERN = Pattern.compile("https?://\\S+")
    private val V_PARAM = Pattern.compile("[?&]v=([A-Za-z0-9_-]{11})")
    private val SHORTS = Pattern.compile("/(?:shorts|embed|live|v)/([A-Za-z0-9_-]{11})")
    private val BARE = Pattern.compile("^[A-Za-z0-9_-]{11}$")

    @Volatile
    var lastError: String = ""
        private set

    @Volatile
    var lastTitle: String = ""
        private set

    @Volatile
    private var visitorCache: String? = null

    fun firstLink(raw: String?): String? {
        if (raw == null) return null
        val s = raw.trim()
        val m = LINK_PATTERN.matcher(s)
        return if (m.find()) m.group() else s
    }

    fun friendlyError(): String {
        val e = lastError.lowercase(Locale.US)
        if (e.contains("bot") || e.contains("sign in")) {
            return "YouTube asked for a robot check. Try again later or on another network."
        }
        if (e.isEmpty()) return ""
        return "YouTube will not hand this video to another app. That happens with some music and licensed videos."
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
        if (id == null || id.length != 11) {
            return ResolutionResult("", out, source = MediaSource.YOUTUBE)
        }
        val deadline = System.currentTimeMillis() + 14000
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
                    pageUrl = pageUrl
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
                    pageUrl = pageUrl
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

    /**
     * Collects stream lists from independent YouTube InnerTube clients (ANDROID_VR, IOS,
     * ANDROID_TESTSUITE, ANDROID) so download recovery can switch clients cleanly on HTTP 403/404.
     */
    fun resolveAllCandidateLists(id: String?): List<List<StreamOption>> {
        if (id == null || id.length != 11) return emptyList()
        val lists = ArrayList<List<StreamOption>>(4)
        val vd = visitorData()
        val clients = arrayOf(
            arrayOf(vrClient(vd), "28", "1.61.48", VR_UA),
            arrayOf(iosClient(vd), "5", "20.10.4", IOS_UA),
            arrayOf(testsuiteClient(vd), "30", "1.9", TS_UA),
            arrayOf(androidClient(vd), "3", "20.10.38", ANDROID_UA)
        )
        for (c in clients) {
            try {
                val got = player(id, c[0], c[1], c[2], c[3])
                if (got.isNotEmpty()) lists.add(got)
            } catch (_: Exception) {
            }
        }
        return lists
    }

    fun resolveFrontendFallback(id: String?): List<StreamOption> {
        if (id == null || id.length != 11) return emptyList()
        val out = ArrayList<StreamOption>()
        for (host in HOSTS.take(2)) {
            if (tryPiped(host, id, out)) return out
        }
        for (host in INV_HOSTS.take(2)) {
            if (tryInvidious(host, id, out)) return out
        }
        return out
    }

    private fun deviceCountry(): String {
        val c = Locale.getDefault().country
        return if (c.length == 2) c.uppercase(Locale.US) else "US"
    }

    private fun androidClient(visitor: String?): String =
        "{\"clientName\":\"ANDROID\",\"clientVersion\":\"20.10.38\"," +
            "\"androidSdkVersion\":34,\"osName\":\"Android\",\"osVersion\":\"14\"," +
            "\"hl\":\"en\",\"gl\":\"${deviceCountry()}\",\"utcOffsetMinutes\":0" +
            (if (visitor == null) "" else ",\"visitorData\":\"$visitor\"") + "}"

    private fun vrClient(visitor: String?): String =
        "{\"clientName\":\"ANDROID_VR\",\"clientVersion\":\"1.61.48\"," +
            "\"deviceMake\":\"Oculus\",\"deviceModel\":\"Quest 3\"," +
            "\"osName\":\"Android\",\"osVersion\":\"12\",\"androidSdkVersion\":32," +
            "\"hl\":\"en\",\"gl\":\"${deviceCountry()}\",\"utcOffsetMinutes\":0" +
            (if (visitor == null) "" else ",\"visitorData\":\"$visitor\"") + "}"

    private fun iosClient(visitor: String?): String =
        "{\"clientName\":\"IOS\",\"clientVersion\":\"20.10.4\"," +
            "\"deviceMake\":\"Apple\",\"deviceModel\":\"iPhone16,2\"," +
            "\"osName\":\"iPhone\",\"osVersion\":\"18.3.2.22D82\"," +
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
            arrayOf(vrClient(vd), "28", "1.61.48", VR_UA),
            arrayOf(iosClient(vd), "5", "20.10.4", IOS_UA),
            arrayOf(testsuiteClient(vd), "30", "1.9", TS_UA),
            arrayOf(androidClient(vd), "3", "20.10.38", ANDROID_UA)
        )
        for (c in clients) {
            val got = player(id, c[0], c[1], c[2], c[3])
            if (got.isEmpty()) continue
            out.addAll(got)
            return true
        }
        return false
    }

    private fun visitorData(): String? {
        visitorCache?.let { return if (it.isEmpty()) null else it }
        visitorCache = ""
        val resp = post(
            "https://www.youtube.com/youtubei/v1/visitor_id?key=$CLIENT_KEY",
            "{\"context\":{\"client\":${vrClient(null)}}}",
            VR_UA,
            "28",
            "1.61.48"
        ) ?: return null
        try {
            val o = JSONObject(resp)
            val ctx = o.optJSONObject("responseContext")
            var vd = ctx?.optString("visitorData", "") ?: ""
            if (vd.isEmpty()) vd = o.optString("visitorData", "")
            if (vd.isNotEmpty()) visitorCache = vd
        } catch (_: Exception) {
        }
        val cached = visitorCache
        return if (cached.isNullOrEmpty()) null else cached
    }

    private fun player(
        id: String,
        clientJson: String,
        clientName: String,
        clientVersion: String,
        ua: String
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
            clientVersion
        ) ?: return found

        return try {
            val o = JSONObject(resp)
            val details = o.optJSONObject("videoDetails")
            if (details != null) {
                val title = details.optString("title", "")
                if (title.isNotEmpty()) lastTitle = title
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
                    val useWebmContainer = isWebm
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
                        val niceLabel = formatQualityLabel(normH, if (label.isEmpty()) "${normH}p" else cleanQuality(label))
                        perHeight[normH] = score to StreamOption(
                            url = u,
                            quality = niceLabel,
                            sizeText = sizeText(if (len > 0 && audioLen > 0) len + audioLen else 0L),
                            audioUrl = pairedAudio,
                            isWebM = useWebmContainer,
                            extension = if (useWebmContainer) "webm" else "mp4"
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
        clientVersion: String
    ): String? {
        var cn: HttpURLConnection? = null
        return try {
            cn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 8000
                requestMethod = "POST"
                doOutput = true
                instanceFollowRedirects = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", ua)
                setRequestProperty("X-YouTube-Client-Name", clientName)
                setRequestProperty("X-YouTube-Client-Version", clientVersion)
            }
            cn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = cn.responseCode
            if (code !in 200..299) return null
            val sb = StringBuilder()
            BufferedReader(InputStreamReader(cn.inputStream, Charsets.UTF_8)).use { r ->
                val buf = CharArray(16384)
                while (true) {
                    val n = r.read(buf)
                    if (n <= 0) break
                    sb.append(buf, 0, n)
                    if (sb.length > 8_000_000) break
                }
            }
            if (sb.isEmpty()) null else sb.toString()
        } catch (_: Exception) {
            null
        } finally {
            cn?.disconnect()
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
        var cn: HttpURLConnection? = null
        return try {
            cn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 3000
                readTimeout = 4000
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Skyble/2.0")
            }
            val code = cn.responseCode
            if (code !in 200..299) return null
            val sb = StringBuilder()
            BufferedReader(InputStreamReader(cn.inputStream, Charsets.UTF_8)).use { r ->
                var guard = 0
                while (guard++ < 4000) {
                    val line = r.readLine() ?: break
                    sb.append(line)
                }
            }
            if (sb.isEmpty()) null else sb.toString()
        } catch (_: Exception) {
            null
        } finally {
            cn?.disconnect()
        }
    }
}
