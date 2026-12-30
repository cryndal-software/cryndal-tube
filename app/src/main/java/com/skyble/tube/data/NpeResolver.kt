package com.skyble.tube.data

import com.skyble.tube.model.MediaSource
import com.skyble.tube.model.ResolutionResult
import com.skyble.tube.model.SearchVideoItem
import com.skyble.tube.model.StreamOption
import com.skyble.tube.model.SubtitleOption
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamExtractor
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.IOException
import java.util.Locale

/**
 * Resolves streams (up to 4K video + 320 kbps audio) and performs in-app YouTube search
 * using NewPipeExtractor v0.27.2 backed by OkHttp 5 (HTTP/2 + CookieJar).
 */
object NpeResolver {

    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; rv:140.0) Gecko/20100101 Firefox/140.0"
    private const val YT_CONSENT_COOKIE = "SOCS=CAESEwgDEgk0ODE3Nzk3MjQaAmVuIAEaBgiA_LyaBg"

    @Volatile
    var lastTitle: String = ""
        private set

    @Volatile
    var lastError: String = ""
        private set

    @Volatile
    private var ready: Boolean = false

    private class OkHttpDownloader : Downloader() {
        @Throws(IOException::class, ReCaptchaException::class)
        override fun execute(request: Request): Response {
            val method = request.httpMethod()
            val dataToSend = request.dataToSend()
            val body = if (method == "POST" || method == "PUT") {
                val contentType = request.headers()["Content-Type"]?.firstOrNull()
                    ?: "application/json; charset=utf-8"
                (dataToSend ?: ByteArray(0)).toRequestBody(contentType.toMediaTypeOrNull())
            } else {
                null
            }

            val builder = okhttp3.Request.Builder()
                .url(request.url())
                .method(method, body)
                .header("Accept-Language", "en-US,en;q=0.9")

            val reqHeaders = request.headers()
            val hasCustomUa = reqHeaders.entries.any { (k, v) ->
                k.equals("User-Agent", ignoreCase = true) && v.isNotEmpty()
            }
            if (!hasCustomUa) {
                builder.header("User-Agent", USER_AGENT)
            }
            val hasCookie = reqHeaders.keys.any { it.equals("Cookie", ignoreCase = true) }
            if (!hasCookie && request.url().contains("youtube.com", ignoreCase = true)) {
                builder.header("Cookie", YT_CONSENT_COOKIE)
            }

            for ((headerName, headerValues) in reqHeaders) {
                if (headerName.equals("User-Agent", ignoreCase = true) && headerValues.isEmpty()) {
                    continue
                }
                if (headerValues.size > 1) {
                    builder.removeHeader(headerName)
                    for (v in headerValues) {
                        builder.addHeader(headerName, v)
                    }
                } else if (headerValues.size == 1) {
                    builder.header(headerName, headerValues[0])
                }
            }

            NetClient.apiClient.newCall(builder.build()).execute().use { resp ->
                if (resp.code == 429) {
                    throw ReCaptchaException("reCaptcha Challenge requested", request.url())
                }
                val responseBody = resp.body?.string() ?: ""
                val latestUrl = resp.request.url.toString()
                return Response(
                    resp.code,
                    resp.message,
                    resp.headers.toMultimap(),
                    responseBody,
                    latestUrl
                )
            }
        }
    }

    @Synchronized
    private fun ensureReady(): Boolean {
        if (ready) return true
        return try {
            NewPipe.init(OkHttpDownloader(), Localization.DEFAULT)
            ready = true
            lastError = ""
            true
        } catch (t: Throwable) {
            lastError = describe(t)
            false
        }
    }

    fun fetchRecommendedVideos(category: String = "Trending"): List<SearchVideoItem> {
        if (!ensureReady()) return emptyList()
        if (category == "Trending") {
            try {
                val kioskList = ServiceList.YouTube.kioskList
                val extractor = kioskList.defaultKioskExtractor
                extractor.fetchPage()
                val items = extractor.initialPage?.items
                if (!items.isNullOrEmpty()) {
                    val mapped = mapStreamItems(items)
                    if (mapped.isNotEmpty()) return mapped
                }
            } catch (t: Throwable) {
                lastError = describe(t)
            }
        }
        val query = when (category) {
            "Music" -> "top trending music videos official"
            "Gaming" -> "trending gaming videos"
            "Tech" -> "latest tech gadgets review"
            "Movies" -> "new official movie trailers"
            "News" -> "world breaking news today"
            else -> "popular trending videos"
        }
        return searchYouTube(query)
    }

    fun searchYouTube(query: String): List<SearchVideoItem> {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || !ensureReady()) return emptyList()
        return try {
            val extractor = ServiceList.YouTube.getSearchExtractor(trimmed)
            extractor.fetchPage()
            val items = extractor.initialPage?.items ?: return emptyList()
            mapStreamItems(items)
        } catch (t: Throwable) {
            lastError = describe(t)
            emptyList()
        }
    }

    private fun mapStreamItems(items: List<*>): List<SearchVideoItem> {
        val results = ArrayList<SearchVideoItem>(24)
        val seen = HashSet<String>()
        for (item in items) {
            if (item is StreamInfoItem) {
                val url = item.url ?: continue
                val id = TubeResolver.videoId(url) ?: continue
                if (!seen.add(id)) continue
                val thumb = item.thumbnails.maxByOrNull { it.width }?.url
                    ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"
                results.add(
                    SearchVideoItem(
                        videoId = id,
                        url = url,
                        title = item.name ?: "",
                        channelName = item.uploaderName ?: "",
                        thumbnailUrl = thumb,
                        durationSeconds = item.duration.coerceAtLeast(0L),
                        viewCount = item.viewCount.coerceAtLeast(0L)
                    )
                )
            }
        }
        return results
    }

    fun resolve(videoId: String?): ResolutionResult {
        lastTitle = ""
        lastError = ""
        if (videoId == null || videoId.length != 11) {
            return ResolutionResult("", emptyList(), source = MediaSource.YOUTUBE)
        }
        if (!ensureReady()) {
            return ResolutionResult("", emptyList(), source = MediaSource.YOUTUBE)
        }

        val rows = ArrayList<StreamOption>()
        var author = ""
        var thumb = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        var duration = 0L

        return try {
            val pageUrl = "https://www.youtube.com/watch?v=$videoId"
            val extractor = ServiceList.YouTube.getStreamExtractor(pageUrl) as YoutubeStreamExtractor
            extractor.fetchPage()
            val name = extractor.name
            if (!name.isNullOrEmpty()) lastTitle = name
            author = extractor.uploaderName ?: ""
            thumb = extractor.thumbnails.maxByOrNull { it.width }?.url ?: thumb
            duration = extractor.length.coerceAtLeast(0L)
            fillRows(extractor, rows)
            val subs = extractSubtitles(extractor)
            ResolutionResult(
                title = lastTitle,
                options = sortAndTrim(rows),
                author = author,
                thumbnailUrl = thumb,
                durationSeconds = duration,
                source = MediaSource.YOUTUBE,
                videoId = videoId,
                pageUrl = pageUrl,
                subtitles = subs
            )
        } catch (t: Throwable) {
            lastError = describe(t)
            ResolutionResult(
                title = lastTitle,
                options = emptyList(),
                author = author,
                thumbnailUrl = thumb,
                durationSeconds = duration,
                source = MediaSource.YOUTUBE,
                videoId = videoId,
                pageUrl = "https://www.youtube.com/watch?v=$videoId"
            )
        }
    }

    /**
     * Resolves any non-YouTube service supported by NewPipeExtractor (SoundCloud, Bandcamp,
     * PeerTube, MediaCCC) when pasted into Cryndal Tube.
     */
    fun resolveSupportedServiceUrl(url: String): ResolutionResult? {
        if (!ensureReady()) return null
        return try {
            val service = NewPipe.getServiceByUrl(url) ?: return null
            if (service.serviceId == ServiceList.YouTube.serviceId) return null
            val extractor: StreamExtractor = service.getStreamExtractor(url)
            extractor.fetchPage()
            val rows = ArrayList<StreamOption>()
            fillGenericRows(extractor, rows)
            if (rows.isEmpty()) return null
            val subs = extractSubtitles(extractor)
            ResolutionResult(
                title = extractor.name ?: "Media",
                options = sortAndTrim(rows),
                author = extractor.uploaderName ?: "",
                thumbnailUrl = extractor.thumbnails.maxByOrNull { it.width }?.url ?: "",
                durationSeconds = extractor.length.coerceAtLeast(0L),
                source = MediaSource.WEB,
                pageUrl = url,
                subtitles = subs
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun fillRows(extractor: YoutubeStreamExtractor, out: MutableList<StreamOption>) {
        fillGenericRows(extractor, out)
    }

    private fun extractSubtitles(extractor: StreamExtractor): List<SubtitleOption> {
        val out = ArrayList<SubtitleOption>()
        val seen = HashSet<String>()
        try {
            val streams = try {
                extractor.getSubtitles(MediaFormat.SRT)
            } catch (_: Throwable) {
                emptyList()
            }.ifEmpty {
                try {
                    extractor.subtitlesDefault
                } catch (_: Throwable) {
                    emptyList()
                }
            }
            for (s in streams) {
                val url = s.content.orEmpty()
                if (url.isBlank()) continue
                val lang = s.languageTag?.takeIf { it.isNotBlank() } ?: "en"
                val key = "${lang.lowercase(Locale.US)}:${s.isAutoGenerated}"
                if (!seen.add(key)) continue
                val rawDisplay = try {
                    s.displayLanguageName?.takeIf { it.isNotBlank() }
                } catch (_: Throwable) {
                    null
                } ?: try {
                    Locale.forLanguageTag(lang).displayLanguage.takeIf { it.isNotBlank() }
                } catch (_: Exception) {
                    null
                } ?: lang.uppercase(Locale.US)
                val label = if (s.isAutoGenerated && !rawDisplay.contains("auto", ignoreCase = true)) {
                    "$rawDisplay (Auto)"
                } else {
                    rawDisplay
                }
                val finalUrl = SubtitleHelper.normalizeYouTubeCaptionUrlToSrt(url)
                out.add(
                    SubtitleOption(
                        url = finalUrl,
                        languageCode = lang,
                        label = label,
                        format = "srt",
                        isAutoGenerated = s.isAutoGenerated
                    )
                )
            }
        } catch (_: Throwable) {
        }
        return out.sortedWith(
            compareBy<SubtitleOption>(
                { !it.languageCode.lowercase(Locale.US).startsWith("en") },
                { it.isAutoGenerated },
                { it.label }
            )
        ).take(24)
    }

    private fun fillGenericRows(extractor: StreamExtractor, out: MutableList<StreamOption>) {
        // 1. Progressive video + audio in a single MP4 (typically 360p)
        for (s in safeVideoStreams(extractor, onlyVideoOnly = false)) {
            val url = content(s)
            if (url.isEmpty()) continue
            if (s.deliveryMethod != DeliveryMethod.PROGRESSIVE_HTTP) continue
            if (s.format != MediaFormat.MPEG_4 && s.format != MediaFormat.WEBM) continue
            val isWebm = s.format == MediaFormat.WEBM
            out.add(
                StreamOption(
                    url = url,
                    quality = formatLabel(height(s), qualityOf(s)),
                    sizeText = sizeText(size(s)),
                    audioUrl = "",
                    isAudioOnly = false,
                    isWebM = isWebm,
                    extension = if (isWebm) "webm" else "mp4"
                )
            )
        }

        // 2. Best M4A and WebM/Opus audio tracks
        val m4a = bestAudio(extractor, MediaFormat.M4A)
        val opus = bestAudio(extractor, MediaFormat.WEBMA_OPUS) ?: bestAudio(extractor, MediaFormat.WEBMA)
        val mp3 = bestAudio(extractor, MediaFormat.MP3)

        // 3. Video-only streams from 480p up to 2160p (4K)
        val pickedVideos = bestVideoOnlyUpTo4K(extractor)
        for (v in pickedVideos) {
            val url = content(v)
            if (url.isEmpty()) continue
            val isWebmVideo = v.format == MediaFormat.WEBM
            val pairedAudio = if (isWebmVideo) opus else m4a
            if (pairedAudio == null) continue
            val audioUrl = content(pairedAudio)
            if (audioUrl.isEmpty()) continue
            val vSize = size(v)
            val aSize = size(pairedAudio)
            val total = if (vSize > 0 && aSize > 0) vSize + aSize else 0L
            val h = height(v)
            out.add(
                StreamOption(
                    url = url,
                    quality = formatLabel(h, qualityOf(v)),
                    sizeText = sizeText(total),
                    audioUrl = audioUrl,
                    isAudioOnly = false,
                    isWebM = isWebmVideo,
                    extension = if (isWebmVideo) "webm" else "mp4"
                )
            )
        }

        // 4. Audio-only download options (320 kbps AAC M4A + Original + 128 kbps)
        val bestAudioSource = m4a ?: opus ?: mp3
        if (bestAudioSource != null) {
            val bestUrl = content(bestAudioSource)
            if (bestUrl.isNotEmpty()) {
                val baseSize = size(bestAudioSource)
                out.add(
                    StreamOption(
                        url = bestUrl,
                        quality = "320 kbps",
                        sizeText = if (baseSize > 0) sizeText((baseSize * 1.4).toLong()) else "High M4A",
                        isAudioOnly = true,
                        targetAudioBitrate = 320_000,
                        extension = "m4a"
                    )
                )
                if (m4a != null && content(m4a).isNotEmpty()) {
                    val m4aKbps = audioBitrate(m4a).coerceAtLeast(128)
                    out.add(
                        StreamOption(
                            url = content(m4a),
                            quality = "$m4aKbps kbps (M4A)",
                            sizeText = sizeText(size(m4a)),
                            isAudioOnly = true,
                            targetAudioBitrate = 0,
                            extension = "m4a"
                        )
                    )
                }
                out.add(
                    StreamOption(
                        url = bestUrl,
                        quality = "128 kbps",
                        sizeText = if (baseSize > 0) sizeText((baseSize * 0.8).toLong()) else "M4A",
                        isAudioOnly = true,
                        targetAudioBitrate = 128_000,
                        extension = "m4a"
                    )
                )
            }
        }
    }

    private fun bestVideoOnlyUpTo4K(extractor: StreamExtractor): List<Stream> {
        val targetHeights = setOf(2160, 1440, 1080, 720, 480)
        val perHeight = LinkedHashMap<Int, Stream>()
        for (s in safeVideoStreams(extractor, onlyVideoOnly = true)) {
            if (s.deliveryMethod != DeliveryMethod.PROGRESSIVE_HTTP) continue
            if (s.format != MediaFormat.MPEG_4 && s.format != MediaFormat.WEBM) continue
            if (content(s).isEmpty()) continue
            val h = normalizeHeight(height(s))
            if (h !in targetHeights) continue
            val current = perHeight[h]
            if (current == null || videoPreferenceScore(s) > videoPreferenceScore(current)) {
                perHeight[h] = s
            }
        }
        return perHeight.keys.sortedDescending().mapNotNull { perHeight[it] }
    }

    private fun videoPreferenceScore(s: Stream): Int {
        val codec = codecOf(s)?.lowercase(Locale.US) ?: ""
        return when {
            s.format == MediaFormat.MPEG_4 && codec.startsWith("avc1") -> 30
            s.format == MediaFormat.WEBM && codec.startsWith("vp9") -> 20
            s.format == MediaFormat.WEBM -> 12
            codec.startsWith("av01") -> 5
            s.format == MediaFormat.MPEG_4 -> 10
            else -> 1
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

    private fun formatLabel(h: Int, raw: String): String = when {
        h >= 2000 -> "2160p (4K)"
        h in 1350..1600 -> "1440p (2K)"
        h in 1000..1200 -> "1080p (FHD)"
        h in 680..800 -> "720p (HD)"
        h in 440..540 -> "480p"
        h in 320..400 -> "360p"
        else -> raw
    }

    private fun codecOf(s: Stream): String? {
        if (s is VideoStream) {
            return s.codec ?: s.itagItem?.codec
        }
        return null
    }

    private fun bestAudio(extractor: StreamExtractor, format: MediaFormat): AudioStream? {
        var best: AudioStream? = null
        var bestBitrate = -1L
        try {
            val audio: List<AudioStream> = extractor.audioStreams ?: return null
            for (a in audio) {
                if (a.deliveryMethod != DeliveryMethod.PROGRESSIVE_HTTP) continue
                if (a.format != format) continue
                if (content(a).isEmpty()) continue
                val bitrate = audioBitrate(a).toLong()
                if (best == null || bitrate > bestBitrate) {
                    best = a
                    bestBitrate = bitrate
                }
            }
        } catch (t: Throwable) {
            lastError = describe(t)
        }
        return best
    }

    private fun audioBitrate(a: AudioStream): Int {
        val avg = a.averageBitrate
        val raw = a.bitrate
        val value = if (avg > 0) avg else raw
        return if (value > 1000) value / 1000 else value
    }

    private fun safeVideoStreams(extractor: StreamExtractor, onlyVideoOnly: Boolean): List<Stream> {
        val list = ArrayList<Stream>()
        try {
            val found = if (onlyVideoOnly) extractor.videoOnlyStreams else extractor.videoStreams
            if (found != null) list.addAll(found)
        } catch (t: Throwable) {
            lastError = describe(t)
        }
        return list
    }

    private fun content(s: Stream): String = s.content ?: ""

    private fun size(s: Stream): Long = (s.itagItem?.contentLength ?: 0L).coerceAtLeast(0L)

    private fun height(s: Stream): Int {
        if (s is VideoStream && s.height > 0) return s.height
        return rank(qualityOf(s))
    }

    private fun qualityOf(s: Stream): String {
        var q = if (s is VideoStream) s.getResolution() else ""
        if (q.isNullOrBlank()) {
            val h = if (s is VideoStream) s.height else 0
            q = if (h > 0) "${h}p" else "Video"
        }
        return q.trim()
    }

    private fun sortAndTrim(rows: List<StreamOption>): List<StreamOption> {
        val videos = rows.filter { !it.isAudioOnly }.sortedByDescending { rank(it.quality) }
        val audios = rows.filter { it.isAudioOnly }.sortedByDescending { rank(it.quality) }
        val kept = ArrayList<StreamOption>(10)
        for (row in videos) {
            if (kept.any { !it.isAudioOnly && it.quality == row.quality }) continue
            kept.add(row)
        }
        for (row in audios) {
            if (kept.any { it.isAudioOnly && it.quality == row.quality }) continue
            kept.add(row)
        }
        return kept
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

    private fun sizeText(bytes: Long): String {
        if (bytes <= 0) return ""
        if (bytes < 1024) return "$bytes B"
        if (bytes < 1024L * 1024L) return String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        if (bytes < 1024L * 1024L * 1024L) return String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
        return String.format(Locale.US, "%.2f GB", bytes / 1073741824.0)
    }

    private fun describe(t: Throwable?): String {
        if (t == null) return ""
        val m = t.message
        val name = t.javaClass.simpleName
        val text = if (m.isNullOrEmpty()) name else "$name: $m"
        return if (text.length > 200) text.substring(0, 200) else text
    }
}
