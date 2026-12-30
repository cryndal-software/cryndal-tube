package com.skyble.tube.data

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import com.skyble.tube.model.StreamOption
import com.skyble.tube.model.SubtitleOption
import okhttp3.Call
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * OkHttp-powered downloader & muxer engine compatible with Android 5 (API 21)+:
 * - Uses multi-thread HTTP Range blocks (up to 8x from SettingsStore) for BOTH non-YouTube CDNs
 *   and YouTube (`googlevideo.com` `&range=` / `Range:` chunks) over HTTP/1.1 sockets so sequential
 *   and parallel downloads sustain full line speed without single-stream pacing caps.
 * - Reports real-time weighted percentage progress across download, audio encoding/extraction,
 *   and video+audio muxing phases.
 */
object MuxerEngine {

    interface Listener {
        fun progress(
            done: Long,
            total: Long,
            stage: String,
            speedText: String,
            threads: Int,
            progressPercent: Int
        )

        fun done(uri: String, name: String, bytes: Long)
        fun fail(message: String)
        fun onSubtitleSaved(uri: String, name: String, languageCode: String) {}
    }

    class Task {
        @Volatile
        var cancelled: Boolean = false
        private val activeCalls = CopyOnWriteArrayList<Call>()

        fun trackCall(call: Call) {
            if (cancelled) {
                try {
                    call.cancel()
                } catch (_: Exception) {
                }
                return
            }
            activeCalls.add(call)
        }

        fun untrackCall(call: Call) {
            activeCalls.remove(call)
        }

        fun cancel() {
            cancelled = true
            for (call in activeCalls) {
                try {
                    call.cancel()
                } catch (_: Exception) {
                }
            }
            activeCalls.clear()
        }
    }

    private class MultiThreadFallbackException(message: String) : Exception(message)

    private enum class YtStreamMode {
        CONTINUOUS_GET,
        QUERY_RANGE_CHUNKS,
        HEADER_RANGE_CHUNKS
    }

    private data class CandidateStream(
        val url: String,
        val pairedAudioUrl: String = "",
        val isWebM: Boolean = false
    )

    private data class TrackFetchResult(
        val bytes: Long,
        val actualIsWebM: Boolean,
        val pairedAudioUrl: String? = null
    )

    private data class ProbeInfo(
        val statusCode: Int,
        val totalBytes: Long,
        val supportsRange: Boolean
    )

    private const val YT_PARALLEL_BLOCK_SIZE = 1536L * 1024L // 1.5 MB per range chunk
    private const val GENERIC_BLOCK_SIZE = 1536L * 1024L
    private const val CHUNK_SIZE = 4L * 1024L * 1024L
    private const val MIN_PARALLEL_BYTES = 1536L * 1024L

    private const val CHROME_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private val mainHandler = Handler(Looper.getMainLooper())

    fun start(
        ctx: Context,
        videoId: String,
        quality: String,
        videoUrl: String,
        audioUrl: String,
        name: String,
        total: Long,
        isAudioOnly: Boolean,
        needsAudioExtraction: Boolean,
        targetAudioBitrate: Int,
        isWebM: Boolean,
        subtitles: List<SubtitleOption> = emptyList(),
        listener: Listener
    ): Task {
        val task = Task()
        val appCtx = ctx.applicationContext
        val threadSetting = SettingsStore.init(appCtx).effectiveThreadCount
        Thread {
            run(
                task = task,
                ctx = appCtx,
                videoId = videoId,
                quality = quality,
                videoUrl = videoUrl,
                audioUrl = audioUrl,
                name = name,
                total = total,
                isAudioOnly = isAudioOnly,
                needsAudioExtraction = needsAudioExtraction,
                targetAudioBitrate = targetAudioBitrate,
                isWebM = isWebM,
                subtitles = subtitles,
                configuredThreads = threadSetting,
                listener = listener
            )
        }.start()
        return task
    }

    private fun run(
        task: Task,
        ctx: Context,
        videoId: String,
        quality: String,
        videoUrl: String,
        audioUrl: String,
        name: String,
        total: Long,
        isAudioOnly: Boolean,
        needsAudioExtraction: Boolean,
        targetAudioBitrate: Int,
        isWebM: Boolean,
        subtitles: List<SubtitleOption>,
        configuredThreads: Int,
        listener: Listener
    ) {
        var vf: File? = null
        var af: File? = null
        var mf: File? = null
        var sf: File? = null
        try {
            val dir = tempDir(ctx)

            if (isAudioOnly) {
                vf = File.createTempFile("tube-src", ".tmp", dir)
                val stageName = if (needsAudioExtraction) "Downloading for audio" else "Downloading audio"
                val willTranscode = targetAudioBitrate > 0
                val dlMinPct = 0
                val dlMaxPct = if (willTranscode) 65 else 88

                post(listener, 0, total, stageName, "", configuredThreads, 0)
                val res = fetchAdaptive(
                    task = task,
                    videoId = videoId,
                    quality = quality,
                    isVideoTrack = false,
                    standaloneAudio = true,
                    isWebM = false,
                    initialUrl = videoUrl,
                    out = vf,
                    configuredThreads = configuredThreads,
                    listener = listener,
                    already = 0L,
                    expectedTotal = total,
                    stage = stageName,
                    pctStart = dlMinPct,
                    pctEnd = dlMaxPct
                )
                if (task.cancelled) throw Exception("Cancelled")

                mf = File.createTempFile("tube-aud", ".m4a", dir)
                val encodeStage = if (targetAudioBitrate > 0) {
                    "Encoding ${targetAudioBitrate / 1000} kbps"
                } else {
                    "Preparing audio"
                }
                post(listener, res.bytes, res.bytes, encodeStage, "", 1, dlMaxPct)

                val prepared = if (willTranscode) {
                    transcodeAudioToAac(
                        task = task,
                        src = vf,
                        out = mf,
                        targetBitrate = targetAudioBitrate,
                        onPercent = { frac ->
                            val pct = mapPct(frac, dlMaxPct, 99)
                            post(listener, res.bytes, res.bytes, encodeStage, "", 1, pct)
                        }
                    ) || remuxAudioOnly(
                        task = task,
                        src = vf,
                        out = mf,
                        onPercent = { frac ->
                            val pct = mapPct(frac, dlMaxPct, 99)
                            post(listener, res.bytes, res.bytes, "Preparing audio", "", 1, pct)
                        }
                    )
                } else {
                    remuxAudioOnly(
                        task = task,
                        src = vf,
                        out = mf,
                        onPercent = { frac ->
                            val pct = mapPct(frac, dlMaxPct, 99)
                            post(listener, res.bytes, res.bytes, encodeStage, "", 1, pct)
                        }
                    )
                }
                if (task.cancelled) throw Exception("Cancelled")
                val finalFile = if (prepared && mf.length() > 0L) mf else vf
                post(listener, finalFile.length(), finalFile.length(), "Saving audio", "", 1, 99)
                val saved = publish(ctx, finalFile, name, "audio/mp4")
                if (task.cancelled) throw Exception("Cancelled")
                finished(listener, saved, name, finalFile.length())
                return
            }

            // Video (single stream or dual-track muxed up to 4K)
            vf = File.createTempFile("tube-v", ".tmp", dir)
            val hasPairedAudioHint = audioUrl.isNotEmpty()
            val vPctEnd = if (hasPairedAudioHint) 76 else 99
            post(listener, 0, total, "Downloading video", "", configuredThreads, 0)
            val videoRes = fetchAdaptive(
                task = task,
                videoId = videoId,
                quality = quality,
                isVideoTrack = true,
                standaloneAudio = false,
                isWebM = isWebM,
                initialUrl = videoUrl,
                out = vf,
                configuredThreads = configuredThreads,
                listener = listener,
                already = 0L,
                expectedTotal = total,
                stage = "Downloading video",
                pctStart = 0,
                pctEnd = vPctEnd
            )
            val finalIsWebM = videoRes.actualIsWebM
            val effectiveAudioUrl = if (!videoRes.pairedAudioUrl.isNullOrEmpty()) {
                videoRes.pairedAudioUrl
            } else {
                audioUrl
            }

            var doneAudio = 0L
            if (effectiveAudioUrl.isNotEmpty()) {
                af = File.createTempFile("tube-a", ".tmp", dir)
                val knownBase = total.coerceAtLeast(videoRes.bytes)
                post(listener, videoRes.bytes, knownBase, "Downloading audio", "", configuredThreads, 76)
                val audioRes = fetchAdaptive(
                    task = task,
                    videoId = videoId,
                    quality = quality,
                    isVideoTrack = false,
                    standaloneAudio = false,
                    isWebM = finalIsWebM,
                    initialUrl = effectiveAudioUrl,
                    out = af,
                    configuredThreads = configuredThreads,
                    listener = listener,
                    already = videoRes.bytes,
                    expectedTotal = knownBase,
                    stage = "Downloading audio",
                    pctStart = 76,
                    pctEnd = 88
                )
                doneAudio = audioRes.bytes
            }
            if (task.cancelled) throw Exception("Cancelled")

            val finalName = adjustExtension(name, finalIsWebM)
            if (af != null) {
                val combined = videoRes.bytes + doneAudio
                post(listener, combined, combined, "Muxing video & audio", "", 1, 88)
                mf = File.createTempFile("tube-m", if (finalIsWebM) ".webm" else ".mp4", dir)
                join(
                    task = task,
                    video = vf,
                    audio = af,
                    out = mf,
                    isWebM = finalIsWebM,
                    onPercent = { frac ->
                        val pct = mapPct(frac, 88, 99)
                        post(listener, combined, combined, "Muxing video & audio", "", 1, pct)
                    }
                )
            } else {
                mf = vf
                vf = null
            }
            if (task.cancelled) throw Exception("Cancelled")

            var embeddedSub: SubtitleOption? = null
            if (!finalIsWebM && SettingsStore.init(ctx).autoDownloadSubtitles && subtitles.isNotEmpty()) {
                try {
                    val bestSub = SubtitleHelper.pickBestSubtitle(subtitles)
                    if (bestSub != null) {
                        val baseBytes = mf.length()
                        post(listener, baseBytes, baseBytes, "Embedding subtitle (${bestSub.label})", "", 1, 98)
                        val srtText = SubtitleHelper.fetchAsSrt(bestSub.url, task)
                        if (!srtText.isNullOrBlank() && !task.cancelled) {
                            sf = File.createTempFile("tube-sub", ".mp4", dir)
                            val ok = Mp4SubtitleMuxer.embedSrtIntoMp4(
                                srcMp4 = mf,
                                srtText = srtText,
                                languageCode = bestSub.languageCode,
                                outMp4 = sf
                            )
                            if (ok && sf.length() > mf.length()) {
                                val oldMf = mf
                                mf = sf
                                sf = null
                                delete(oldMf)
                                embeddedSub = bestSub
                            } else {
                                delete(sf)
                                sf = null
                            }
                        }
                    }
                } catch (_: Throwable) {
                    delete(sf)
                    sf = null
                }
            }
            if (task.cancelled) throw Exception("Cancelled")

            val bytes = mf.length()
            post(listener, bytes, bytes, "Saving file", "", 1, 99)
            val mime = if (finalIsWebM) "video/webm" else "video/mp4"
            val saved = publish(ctx, mf, finalName, mime)
            if (task.cancelled) throw Exception("Cancelled")
            if (embeddedSub != null) {
                val sub = embeddedSub
                mainHandler.post {
                    listener.onSubtitleSaved(
                        "",
                        "Embedded (${sub.label})",
                        sub.languageCode
                    )
                }
            }
            finished(listener, saved, finalName, bytes)
        } catch (e: Throwable) {
            failed(listener, shortMessage(e))
        } finally {
            delete(vf)
            delete(af)
            delete(mf)
            delete(sf)
        }
    }

    private fun mapPct(frac: Float, startPct: Int, endPct: Int): Int {
        val clamped = frac.coerceIn(0f, 1f)
        return (startPct + ((endPct - startPct) * clamped)).toInt().coerceIn(startPct, endPct)
    }

    private fun computePct(done: Long, total: Long, startPct: Int, endPct: Int): Int {
        if (total <= 0L) return startPct
        val frac = (done.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
        return mapPct(frac, startPct, endPct)
    }

    private fun adjustExtension(name: String, isWebM: Boolean): String {
        val targetExt = if (isWebM) ".webm" else ".mp4"
        return when {
            name.endsWith(".mp4", ignoreCase = true) -> name.dropLast(4) + targetExt
            name.endsWith(".webm", ignoreCase = true) -> name.dropLast(5) + targetExt
            else -> name
        }
    }

    private fun tempDir(ctx: Context): File {
        try {
            val d = ctx.getExternalFilesDir(null)
            if (d != null) {
                if (!d.exists()) d.mkdirs()
                if (d.isDirectory) return d
            }
        } catch (_: Throwable) {
        }
        return ctx.cacheDir
    }

    private fun shortMessage(e: Throwable): String {
        var m = e.message
        if (m.isNullOrEmpty()) m = e.javaClass.simpleName
        if (m.contains("ENOSPC")) m = "Insufficient storage space"
        return if (m.length > 100) m.substring(0, 100) else m
    }

    private fun delete(f: File?) {
        try {
            f?.delete()
        } catch (_: Exception) {
        }
    }

    private fun post(
        l: Listener?,
        done: Long,
        total: Long,
        stage: String,
        speedText: String,
        threads: Int,
        progressPercent: Int
    ) {
        if (l == null) return
        mainHandler.post { l.progress(done, total, stage, speedText, threads, progressPercent) }
    }

    private fun finished(l: Listener?, uri: Uri?, name: String, bytes: Long) {
        if (l == null) return
        mainHandler.post { l.done(uri?.toString() ?: "", name, bytes) }
    }

    private fun failed(l: Listener?, why: String) {
        if (l == null) return
        mainHandler.post { l.fail(why) }
    }

    // ------------------------------------------------------------ Headers & URL Helpers

    private fun isGoogleVideo(url: String): Boolean =
        url.contains("googlevideo.com", ignoreCase = true)

    internal fun userAgentFor(url: String): String {
        if (isGoogleVideo(url)) {
            val client = queryParam(url, "c")?.uppercase(Locale.US) ?: ""
            return when (client) {
                "ANDROID_VR" -> TubeResolver.VR_UA
                "VISIONOS" -> TubeResolver.VISIONOS_UA
                "ANDROID_TESTSUITE" -> TubeResolver.TS_UA
                "ANDROID", "ANDROID_MUSIC" -> TubeResolver.ANDROID_UA
                "IOS", "IOS_MUSIC" -> TubeResolver.IOS_UA
                else -> CHROME_UA
            }
        }
        return CHROME_UA
    }

    private fun buildRequest(targetUrl: String, baseUrl: String, rangeHeader: String? = null): Request {
        val builder = Request.Builder()
            .url(targetUrl)
            .header("User-Agent", userAgentFor(baseUrl))
            .header("Accept", "*/*")
            .header("Accept-Encoding", "identity")
            .header("Connection", "keep-alive")

        val lower = baseUrl.lowercase(Locale.US)
        when {
            lower.contains("cdninstagram.com") || lower.contains("instagram.com") ->
                builder.header("Referer", "https://www.instagram.com/")
            lower.contains("fbcdn.net") || lower.contains("facebook.com") ->
                builder.header("Referer", "https://www.facebook.com/")
            lower.contains("tiktokcdn") || lower.contains("tiktok.com") ->
                builder.header("Referer", "https://www.tiktok.com/")
        }
        if (!rangeHeader.isNullOrEmpty()) {
            builder.header("Range", rangeHeader)
        }
        return builder.build()
    }

    private fun queryParam(url: String, key: String): String? {
        val qIdx = url.indexOf('?')
        if (qIdx < 0) return null
        val query = url.substring(qIdx + 1)
        for (part in query.split('&')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            if (part.substring(0, eq) == key) {
                return part.substring(eq + 1)
            }
        }
        return null
    }

    private fun withRangeQuery(url: String, start: Long, end: Long): String {
        val rangeVal = "$start-$end"
        val regex = Regex("([?&])range=[^&]*")
        return if (regex.containsMatchIn(url)) {
            url.replace(regex, "$1range=$rangeVal")
        } else {
            val sep = if (url.contains('?')) "&" else "?"
            "$url${sep}range=$rangeVal"
        }
    }

    private fun streamIdentity(url: String): String {
        if (!isGoogleVideo(url)) return ""
        val itag = queryParam(url, "itag") ?: return ""
        val clen = queryParam(url, "clen") ?: return ""
        return "$itag:$clen"
    }

    private fun probe(task: Task, url: String): ProbeInfo {
        if (isGoogleVideo(url)) {
            val clen = queryParam(url, "clen")?.toLongOrNull() ?: 0L
            if (clen > 0L) return ProbeInfo(200, clen, true)
        }
        return try {
            val req = buildRequest(url, url, rangeHeader = "bytes=0-0")
            val call = NetClient.streamClient.newCall(req)
            task.trackCall(call)
            try {
                call.execute().use { resp ->
                    val code = resp.code
                    if (code == 206) {
                        val total = totalOf(resp.header("Content-Range"))
                        return ProbeInfo(code, total, total > 0L)
                    }
                    if (code in 200..299) {
                        val len = (resp.body?.contentLength() ?: -1L).coerceAtLeast(0L)
                        return ProbeInfo(code, len, false)
                    }
                    ProbeInfo(code, 0L, false)
                }
            } finally {
                task.untrackCall(call)
            }
        } catch (_: Exception) {
            ProbeInfo(-1, 0L, false)
        }
    }

    // ------------------------------------------------------------ Adaptive + Multi-Thread Fetch

    @Throws(Exception::class)
    private fun fetchAdaptive(
        task: Task,
        videoId: String,
        quality: String,
        isVideoTrack: Boolean,
        standaloneAudio: Boolean,
        isWebM: Boolean,
        initialUrl: String,
        out: File,
        configuredThreads: Int,
        listener: Listener,
        already: Long,
        expectedTotal: Long,
        stage: String,
        pctStart: Int,
        pctEnd: Int
    ): TrackFetchResult {
        // Non-YouTube CDNs: multi-thread HTTP Range (per Settings) with clean single-thread fallback
        if (!isGoogleVideo(initialUrl)) {
            val probeInfo = probe(task, initialUrl)
            val totalBytes = probeInfo.totalBytes
            var resumeOffset = 0L
            if (configuredThreads > 1 && probeInfo.supportsRange && totalBytes >= MIN_PARALLEL_BYTES) {
                val blockCount = ((totalBytes + GENERIC_BLOCK_SIZE - 1) / GENERIC_BLOCK_SIZE).toInt().coerceAtLeast(1)
                val completedBlocks = BooleanArray(blockCount)
                try {
                    val done = fetchMultiThreadedRange(
                        task = task,
                        url = initialUrl,
                        totalBytes = totalBytes,
                        workerCount = configuredThreads.coerceAtMost(blockCount),
                        blockSize = GENERIC_BLOCK_SIZE,
                        useQueryRange = false,
                        completedBlocks = completedBlocks,
                        out = out,
                        listener = listener,
                        already = already,
                        expectedTotal = expectedTotal,
                        stage = stage,
                        pctStart = pctStart,
                        pctEnd = pctEnd
                    )
                    return TrackFetchResult(done, isWebM, null)
                } catch (e: Throwable) {
                    if (task.cancelled) throw e
                    var contiguous = 0
                    while (contiguous < completedBlocks.size && completedBlocks[contiguous]) contiguous++
                    resumeOffset = (contiguous.toLong() * GENERIC_BLOCK_SIZE).coerceAtMost(totalBytes)
                }
            }
            val done = fetchGenericSingleThread(
                task = task,
                url = initialUrl,
                out = out,
                startOffset = resumeOffset,
                knownTrackTotal = totalBytes,
                listener = listener,
                already = already,
                expectedTotal = expectedTotal.coerceAtLeast(already + totalBytes),
                stage = stage,
                pctStart = pctStart,
                pctEnd = pctEnd
            )
            return TrackFetchResult(done, isWebM, null)
        }

        // YouTube (`googlevideo.com`):
        // Try multi-threaded 1.5 MB range chunks first (`&range=` for YouTube CDN speed bypass,
        // avoiding single-socket ~50 KB/s pacing), then fall back cleanly to continuous GET +
        // Range resume + re-resolved NPE/InnerTube candidates if any stream drops or rejects range.
        var lastError: Throwable? = null
        var progressBytes = 0L

        try {
            val done = fetchYouTubeFastOrResilient(
                task = task,
                url = initialUrl,
                out = out,
                startOffset = 0L,
                configuredThreads = configuredThreads,
                listener = listener,
                already = already,
                expectedTotal = expectedTotal,
                stage = stage,
                pctStart = pctStart,
                pctEnd = pctEnd,
                onProgressBytes = { progressBytes = it }
            )
            return TrackFetchResult(done, isWebM, null)
        } catch (t: Throwable) {
            if (task.cancelled) throw t
            lastError = t
        }

        val activeIdentity = streamIdentity(initialUrl)
        val candidates = gatherYouTubeCandidates(
            id = videoId,
            quality = quality,
            isVideoTrack = isVideoTrack,
            standaloneAudio = standaloneAudio,
            preferWebM = isWebM,
            excludeUrl = initialUrl
        )

        for (cand in candidates) {
            if (task.cancelled) throw Exception("Cancelled")
            val sameStream = activeIdentity.isNotEmpty() && streamIdentity(cand.url) == activeIdentity
            val startAt = if (sameStream && progressBytes > 0L) progressBytes else 0L
            try {
                val done = fetchYouTubeFastOrResilient(
                    task = task,
                    url = cand.url,
                    out = out,
                    startOffset = startAt,
                    configuredThreads = configuredThreads,
                    listener = listener,
                    already = already,
                    expectedTotal = expectedTotal,
                    stage = if (startAt > 0L) "Resuming download" else "Switching stream server",
                    pctStart = pctStart,
                    pctEnd = pctEnd,
                    onProgressBytes = { if (sameStream) progressBytes = it }
                )
                return TrackFetchResult(
                    bytes = done,
                    actualIsWebM = cand.isWebM,
                    pairedAudioUrl = cand.pairedAudioUrl.ifEmpty { null }
                )
            } catch (t: Throwable) {
                if (task.cancelled) throw t
                lastError = t
            }
        }

        if (videoId.length == 11 && isVideoTrack && !standaloneAudio) {
            val fallbackOpts = try {
                TubeResolver.resolveFrontendFallback(videoId)
            } catch (_: Throwable) {
                emptyList()
            }
            val picked = fallbackOpts.firstOrNull { !it.isAudioOnly }
            if (picked != null && picked.url.isNotEmpty()) {
                val p = probe(task, picked.url)
                if (p.statusCode in 200..299) {
                    try {
                        val done = if (isGoogleVideo(picked.url)) {
                            fetchYouTubeFastOrResilient(
                                task = task,
                                url = picked.url,
                                out = out,
                                startOffset = 0L,
                                configuredThreads = configuredThreads,
                                listener = listener,
                                already = already,
                                expectedTotal = expectedTotal,
                                stage = "Mirror server",
                                pctStart = pctStart,
                                pctEnd = pctEnd,
                                onProgressBytes = {}
                            )
                        } else {
                            fetchGenericSingleThread(
                                task = task,
                                url = picked.url,
                                out = out,
                                startOffset = 0L,
                                knownTrackTotal = p.totalBytes,
                                listener = listener,
                                already = already,
                                expectedTotal = expectedTotal,
                                stage = "Mirror server",
                                pctStart = pctStart,
                                pctEnd = pctEnd
                            )
                        }
                        return TrackFetchResult(
                            bytes = done,
                            actualIsWebM = picked.isWebM,
                            pairedAudioUrl = picked.audioUrl.ifEmpty { null }
                        )
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        throw (lastError ?: Exception("Download failed"))
    }

    @Throws(Exception::class)
    private fun fetchYouTubeFastOrResilient(
        task: Task,
        url: String,
        out: File,
        startOffset: Long,
        configuredThreads: Int,
        listener: Listener,
        already: Long,
        expectedTotal: Long,
        stage: String,
        pctStart: Int,
        pctEnd: Int,
        onProgressBytes: (Long) -> Unit
    ): Long {
        val exactClen = queryParam(url, "clen")?.toLongOrNull() ?: 0L
        var resumeFrom = startOffset

        if (startOffset == 0L && configuredThreads > 1 && exactClen >= MIN_PARALLEL_BYTES) {
            val blockCount = ((exactClen + YT_PARALLEL_BLOCK_SIZE - 1) / YT_PARALLEL_BLOCK_SIZE)
                .toInt()
                .coerceAtLeast(1)
            val completedBlocks = BooleanArray(blockCount)
            // 1. Try parallel `&range=start-end` first (native YouTube DASH chunking for full speed)
            try {
                val done = fetchMultiThreadedRange(
                    task = task,
                    url = url,
                    totalBytes = exactClen,
                    workerCount = configuredThreads.coerceAtMost(blockCount),
                    blockSize = YT_PARALLEL_BLOCK_SIZE,
                    useQueryRange = true,
                    completedBlocks = completedBlocks,
                    out = out,
                    listener = listener,
                    already = already,
                    expectedTotal = expectedTotal,
                    stage = stage,
                    pctStart = pctStart,
                    pctEnd = pctEnd
                )
                onProgressBytes(done)
                return done
            } catch (e: Throwable) {
                if (task.cancelled) throw e
                var contiguous = 0
                while (contiguous < completedBlocks.size && completedBlocks[contiguous]) contiguous++
                resumeFrom = (contiguous.toLong() * YT_PARALLEL_BLOCK_SIZE).coerceAtMost(exactClen)
                onProgressBytes(resumeFrom)
            }
        }

        return fetchYouTubeResilient(
            task = task,
            url = url,
            out = out,
            startOffset = resumeFrom,
            listener = listener,
            already = already,
            expectedTotal = expectedTotal,
            stage = stage,
            pctStart = pctStart,
            pctEnd = pctEnd,
            onProgressBytes = onProgressBytes
        )
    }

    @Throws(Exception::class)
    private fun fetchMultiThreadedRange(
        task: Task,
        url: String,
        totalBytes: Long,
        workerCount: Int,
        blockSize: Long,
        useQueryRange: Boolean,
        completedBlocks: BooleanArray,
        out: File,
        listener: Listener,
        already: Long,
        expectedTotal: Long,
        stage: String,
        pctStart: Int,
        pctEnd: Int
    ): Long {
        RandomAccessFile(out, "rw").use { raf ->
            raf.setLength(totalBytes)
        }

        val nextBlockIndex = AtomicLong(0L)
        val downloaded = AtomicLong(0L)
        val aborted = AtomicBoolean(false)
        val failure = AtomicReference<Throwable?>(null)
        val latch = CountDownLatch(workerCount)
        val trackAndAlready = already + totalBytes
        val knownTotal = if (expectedTotal > trackAndAlready) expectedTotal else trackAndAlready

        val monitorDone = AtomicBoolean(false)
        val monitor = Thread {
            var lastBytes = 0L
            var lastTime = System.currentTimeMillis()
            var smoothedSpeed = 0L
            while (!monitorDone.get() && !task.cancelled && !aborted.get()) {
                try {
                    Thread.sleep(350L)
                } catch (_: InterruptedException) {
                    break
                }
                val now = System.currentTimeMillis()
                val curBytes = downloaded.get()
                val dt = (now - lastTime).coerceAtLeast(1L)
                val instSpeed = ((curBytes - lastBytes) * 1000L) / dt
                smoothedSpeed = if (smoothedSpeed == 0L) instSpeed else ((smoothedSpeed * 2 + instSpeed) / 3)
                lastBytes = curBytes
                lastTime = now
                val pct = computePct(curBytes, totalBytes, pctStart, pctEnd)
                post(
                    l = listener,
                    done = already + curBytes,
                    total = knownTotal,
                    stage = stage,
                    speedText = if (smoothedSpeed > 0) speedText(smoothedSpeed) else "",
                    threads = workerCount,
                    progressPercent = pct
                )
            }
        }
        monitor.start()

        for (workerId in 0 until workerCount) {
            Thread {
                try {
                    RandomAccessFile(out, "rw").use { raf ->
                        val buf = ByteArray(131072)
                        while (!task.cancelled && !aborted.get()) {
                            val blockIdx = nextBlockIndex.getAndIncrement().toInt()
                            if (blockIdx >= completedBlocks.size) break
                            val start = blockIdx.toLong() * blockSize
                            val end = (start + blockSize - 1L).coerceAtMost(totalBytes - 1L)
                            downloadRangeBlock(
                                task = task,
                                aborted = aborted,
                                url = url,
                                useQueryRange = useQueryRange,
                                raf = raf,
                                start = start,
                                end = end,
                                buf = buf,
                                downloaded = downloaded
                            )
                            completedBlocks[blockIdx] = true
                        }
                    }
                } catch (t: Throwable) {
                    aborted.set(true)
                    failure.compareAndSet(null, t)
                } finally {
                    latch.countDown()
                }
            }.start()
        }

        latch.await()
        monitorDone.set(true)
        monitor.interrupt()

        if (task.cancelled) throw Exception("Cancelled")
        failure.get()?.let { throw it }
        return totalBytes
    }

    @Throws(Exception::class)
    private fun downloadRangeBlock(
        task: Task,
        aborted: AtomicBoolean,
        url: String,
        useQueryRange: Boolean,
        raf: RandomAccessFile,
        start: Long,
        end: Long,
        buf: ByteArray,
        downloaded: AtomicLong
    ) {
        var pos = start
        var tries = 0
        var queryMode = useQueryRange
        while (pos <= end) {
            if (task.cancelled) throw Exception("Cancelled")
            if (aborted.get()) throw MultiThreadFallbackException("Worker aborted")
            var got = 0L
            try {
                val targetUrl = if (queryMode) withRangeQuery(url, pos, end) else url
                val rangeHdr = if (queryMode) null else "bytes=$pos-$end"
                val req = buildRequest(targetUrl, url, rangeHeader = rangeHdr)
                val call = NetClient.streamClient.newCall(req)
                task.trackCall(call)
                try {
                    call.execute().use { resp ->
                        val code = resp.code
                        if ((code == 400 || code == 403 || code == 404) && queryMode) {
                            // Switch block mode to Range header once before failing
                            queryMode = false
                            return@use
                        }
                        if (code == 401 || code == 403 || code == 404 || code == 410 || code == 429) {
                            throw MultiThreadFallbackException("HTTP $code")
                        }
                        if (code >= 500) {
                            if (tries++ >= 2) throw MultiThreadFallbackException("HTTP $code")
                            Thread.sleep(450L * tries)
                            return@use
                        }
                        if (!queryMode && pos > 0L && code == 200) {
                            throw MultiThreadFallbackException("Server ignored Range")
                        }
                        if (code !in 200..299) throw MultiThreadFallbackException("HTTP $code")

                        val body = resp.body ?: throw MultiThreadFallbackException("Empty body")
                        raf.seek(pos)
                        body.byteStream().use { input ->
                            while (pos <= end) {
                                if (task.cancelled) throw Exception("Cancelled")
                                if (aborted.get()) throw MultiThreadFallbackException("Worker aborted")
                                val maxRead = ((end - pos + 1L).coerceAtMost(buf.size.toLong())).toInt()
                                val read = input.read(buf, 0, maxRead)
                                if (read <= 0) break
                                raf.write(buf, 0, read)
                                pos += read
                                got += read
                                downloaded.addAndGet(read.toLong())
                            }
                        }
                    }
                } finally {
                    task.untrackCall(call)
                }
                if (got <= 0L && pos <= end) {
                    if (tries++ >= 2) throw MultiThreadFallbackException("No data")
                    Thread.sleep(350L * tries)
                } else {
                    tries = 0
                }
            } catch (e: MultiThreadFallbackException) {
                throw e
            } catch (e: Exception) {
                if (task.cancelled) throw e
                if (tries++ >= 2) throw MultiThreadFallbackException(e.message ?: "Network error")
                Thread.sleep(400L * tries)
            }
        }
    }

    /**
     * Resilient single-connection YouTube downloader via OkHttp:
     * 1. Continuous GET (or `Range: bytes=pos-` when resuming).
     * 2. Falls back to `&range=` query chunks or `Range:` header chunks if continuous returns 403/404.
     */
    @Throws(Exception::class)
    private fun fetchYouTubeResilient(
        task: Task,
        url: String,
        out: File,
        startOffset: Long,
        listener: Listener,
        already: Long,
        expectedTotal: Long,
        stage: String,
        pctStart: Int,
        pctEnd: Int,
        onProgressBytes: (Long) -> Unit
    ): Long {
        var pos = startOffset
        var exactClen = queryParam(url, "clen")?.toLongOrNull() ?: 0L
        var totalDisplay = if (exactClen > 0L) already + exactClen else expectedTotal
        var mode = if (pos == 0L) YtStreamMode.CONTINUOUS_GET else YtStreamMode.HEADER_RANGE_CHUNKS
        var lastTime = System.currentTimeMillis()
        var lastBytes = pos
        var smoothedSpeed = 0L
        val buf = ByteArray(131072)

        RandomAccessFile(out, "rw").use { raf ->
            if (pos == 0L) {
                raf.setLength(0L)
            }
            raf.seek(pos)

            var tries = 0
            while (exactClen == 0L || pos < exactClen) {
                if (task.cancelled) throw Exception("Cancelled")

                val chunkEnd = if (exactClen > 0L) {
                    (pos + CHUNK_SIZE - 1L).coerceAtMost(exactClen - 1L)
                } else {
                    pos + CHUNK_SIZE - 1L
                }

                val targetUrl = when (mode) {
                    YtStreamMode.CONTINUOUS_GET, YtStreamMode.HEADER_RANGE_CHUNKS -> url
                    YtStreamMode.QUERY_RANGE_CHUNKS -> withRangeQuery(url, pos, chunkEnd)
                }
                val rangeHeader = when {
                    mode == YtStreamMode.CONTINUOUS_GET && pos > 0L -> "bytes=$pos-"
                    mode == YtStreamMode.HEADER_RANGE_CHUNKS -> "bytes=$pos-$chunkEnd"
                    else -> null
                }

                var got = 0L
                var reachedEof = false
                try {
                    val req = buildRequest(targetUrl, url, rangeHeader = rangeHeader)
                    val call = NetClient.streamClient.newCall(req)
                    task.trackCall(call)
                    try {
                        call.execute().use { resp ->
                            val code = resp.code

                            if (code == 416 && pos > 0L && exactClen == 0L) {
                                reachedEof = true
                                return@use
                            }

                            if (code == 400 || code == 401 || code == 403 || code == 404 || code == 410 || code == 416) {
                                when (mode) {
                                    YtStreamMode.CONTINUOUS_GET -> {
                                        mode = YtStreamMode.QUERY_RANGE_CHUNKS
                                        return@use
                                    }
                                    YtStreamMode.QUERY_RANGE_CHUNKS -> {
                                        mode = YtStreamMode.HEADER_RANGE_CHUNKS
                                        return@use
                                    }
                                    YtStreamMode.HEADER_RANGE_CHUNKS -> throw Exception("HTTP $code")
                                }
                            }

                            if (code == 429 || code >= 500) {
                                if (tries++ >= 3) throw Exception("HTTP $code")
                                Thread.sleep(500L * tries)
                                return@use
                            }
                            if (code !in 200..299) throw Exception("HTTP $code")

                            if (exactClen == 0L) {
                                val crTotal = totalOf(resp.header("Content-Range"))
                                val hdrLen = if (mode == YtStreamMode.CONTINUOUS_GET && pos == 0L) {
                                    (resp.body?.contentLength() ?: -1L).coerceAtLeast(0L)
                                } else {
                                    0L
                                }
                                if (crTotal > 0L) {
                                    exactClen = crTotal
                                    totalDisplay = already + crTotal
                                } else if (hdrLen > 0L) {
                                    exactClen = hdrLen
                                    totalDisplay = already + hdrLen
                                }
                            }

                            if (pos > 0L && code == 200 && mode != YtStreamMode.QUERY_RANGE_CHUNKS) {
                                pos = 0L
                                lastBytes = 0L
                                raf.setLength(0L)
                                raf.seek(0L)
                            }

                            val body = resp.body ?: throw Exception("Empty response")
                            body.byteStream().use { input ->
                                while (true) {
                                    if (task.cancelled) throw Exception("Cancelled")
                                    val read = input.read(buf)
                                    if (read <= 0) break
                                    raf.write(buf, 0, read)
                                    pos += read
                                    got += read
                                    onProgressBytes(pos)
                                    val now = System.currentTimeMillis()
                                    if (now - lastTime >= 350L) {
                                        val dt = (now - lastTime).coerceAtLeast(1L)
                                        val inst = ((pos - lastBytes) * 1000L) / dt
                                        smoothedSpeed = if (smoothedSpeed == 0L) inst else ((smoothedSpeed * 2 + inst) / 3)
                                        lastBytes = pos
                                        lastTime = now
                                        val denom = if (exactClen > 0L) exactClen else (totalDisplay - already).coerceAtLeast(pos)
                                        val pct = computePct(pos, denom, pctStart, pctEnd)
                                        post(
                                            l = listener,
                                            done = already + pos,
                                            total = totalDisplay.coerceAtLeast(already + pos),
                                            stage = stage,
                                            speedText = if (smoothedSpeed > 0) speedText(smoothedSpeed) else "",
                                            threads = 1,
                                            progressPercent = pct
                                        )
                                    }
                                }
                            }
                            if (mode == YtStreamMode.CONTINUOUS_GET && (exactClen == 0L || pos >= exactClen)) {
                                reachedEof = true
                            }
                        }
                    } finally {
                        task.untrackCall(call)
                    }

                    if (reachedEof) break

                    if (got == 0L) {
                        if (exactClen == 0L && pos > 0L && tries > 0) break
                    } else {
                        tries = 0
                        if (mode == YtStreamMode.CONTINUOUS_GET && exactClen > 0L && pos < exactClen) {
                            tries++
                            if (tries > 4) throw Exception("Stream ended early at ${sizeText(pos)}")
                        } else if (mode != YtStreamMode.CONTINUOUS_GET && exactClen == 0L) {
                            val expectedChunk = chunkEnd - (pos - got) + 1L
                            if (got < expectedChunk) break
                        }
                    }
                } catch (e: Exception) {
                    if (task.cancelled) throw e
                    val msg = e.message ?: ""
                    if (msg.startsWith("HTTP 400") ||
                        msg.startsWith("HTTP 401") ||
                        msg.startsWith("HTTP 403") ||
                        msg.startsWith("HTTP 404") ||
                        msg.startsWith("HTTP 410")
                    ) {
                        throw e
                    }
                    if (tries++ >= 3) throw e
                    Thread.sleep(500L * tries)
                    raf.seek(pos)
                }
            }
            raf.setLength(pos)
        }
        return pos
    }

    @Throws(Exception::class)
    private fun fetchGenericSingleThread(
        task: Task,
        url: String,
        out: File,
        startOffset: Long,
        knownTrackTotal: Long,
        listener: Listener,
        already: Long,
        expectedTotal: Long,
        stage: String,
        pctStart: Int,
        pctEnd: Int
    ): Long {
        var pos = startOffset
        var tries = 0
        var lastTime = System.currentTimeMillis()
        var lastBytes = pos
        var smoothedSpeed = 0L
        val buf = ByteArray(131072)

        RandomAccessFile(out, "rw").use { raf ->
            if (pos == 0L) raf.setLength(0L)
            raf.seek(pos)

            while (true) {
                if (task.cancelled) throw Exception("Cancelled")
                var finished = false
                try {
                    val req = buildRequest(url, url, rangeHeader = if (pos > 0L) "bytes=$pos-" else null)
                    val call = NetClient.streamClient.newCall(req)
                    task.trackCall(call)
                    try {
                        call.execute().use { resp ->
                            val code = resp.code
                            if (code == 401 || code == 403 || code == 404 || code == 410) {
                                throw Exception("HTTP $code")
                            }
                            if (code == 429 || code >= 500) {
                                if (tries++ >= 3) throw Exception("HTTP $code")
                                Thread.sleep(500L * tries)
                                return@use
                            }
                            if (code !in 200..299) throw Exception("HTTP $code")

                            if (pos > 0L && code == 200) {
                                pos = 0L
                                lastBytes = 0L
                                raf.setLength(0L)
                                raf.seek(0L)
                            }

                            val rangeTotal = totalOf(resp.header("Content-Range"))
                            val headerLen = (resp.body?.contentLength() ?: -1L).coerceAtLeast(0L)
                            val trackTotal = when {
                                rangeTotal > 0 -> rangeTotal
                                pos == 0L && headerLen > 0 -> headerLen
                                else -> knownTrackTotal
                            }
                            val known = if (trackTotal > 0L) already + trackTotal else expectedTotal

                            val body = resp.body ?: throw Exception("Empty response")
                            body.byteStream().use { input ->
                                while (true) {
                                    val read = input.read(buf)
                                    if (read <= 0) break
                                    if (task.cancelled) throw Exception("Cancelled")
                                    raf.write(buf, 0, read)
                                    pos += read
                                    val now = System.currentTimeMillis()
                                    if (now - lastTime >= 350L) {
                                        val dt = (now - lastTime).coerceAtLeast(1L)
                                        val inst = ((pos - lastBytes) * 1000L) / dt
                                        smoothedSpeed = if (smoothedSpeed == 0L) inst else ((smoothedSpeed * 2 + inst) / 3)
                                        lastBytes = pos
                                        lastTime = now
                                        val denom = if (trackTotal > 0L) trackTotal else (known - already).coerceAtLeast(pos)
                                        val pct = computePct(pos, denom, pctStart, pctEnd)
                                        post(
                                            l = listener,
                                            done = already + pos,
                                            total = known.coerceAtLeast(already + pos),
                                            stage = stage,
                                            speedText = if (smoothedSpeed > 0) speedText(smoothedSpeed) else "",
                                            threads = 1,
                                            progressPercent = pct
                                        )
                                    }
                                }
                            }
                            raf.setLength(pos)
                            finished = true
                        }
                    } finally {
                        task.untrackCall(call)
                    }
                    if (finished) break
                } catch (e: Exception) {
                    if (task.cancelled) throw e
                    val msg = e.message ?: ""
                    if (msg.startsWith("HTTP 401") ||
                        msg.startsWith("HTTP 403") ||
                        msg.startsWith("HTTP 404") ||
                        msg.startsWith("HTTP 410")
                    ) {
                        throw e
                    }
                    if (tries++ >= 3) throw e
                    Thread.sleep(500L * tries)
                    raf.seek(pos)
                }
            }
        }
        return pos
    }

    // ------------------------------------------------------------ Candidate Resolution

    private fun gatherYouTubeCandidates(
        id: String,
        quality: String,
        isVideoTrack: Boolean,
        standaloneAudio: Boolean,
        preferWebM: Boolean,
        excludeUrl: String
    ): List<CandidateStream> {
        if (id.length != 11) return emptyList()
        val lists = ArrayList<List<StreamOption>>(5)
        try {
            val npe = NpeResolver.resolve(id)
            if (npe.options.isNotEmpty()) lists.add(npe.options)
        } catch (_: Throwable) {
        }
        try {
            lists.addAll(TubeResolver.resolveAllCandidateLists(id))
        } catch (_: Throwable) {
        }

        val targetHeight = parseHeightRank(quality)
        val out = ArrayList<CandidateStream>()
        val seenUrls = HashSet<String>()
        seenUrls.add(excludeUrl)

        fun addFromOption(opt: StreamOption) {
            val u = if (isVideoTrack) opt.url else opt.audioUrl.ifEmpty { opt.url }
            if (u.isEmpty() || !seenUrls.add(u)) return
            out.add(
                CandidateStream(
                    url = u,
                    pairedAudioUrl = if (isVideoTrack) opt.audioUrl else "",
                    isWebM = if (isVideoTrack) opt.isWebM else preferWebM
                )
            )
        }

        val allOptions = lists.flatten()
        when {
            isVideoTrack -> {
                for (opt in allOptions) {
                    if (opt.isAudioOnly) continue
                    if (parseHeightRank(opt.quality) == targetHeight && opt.isWebM == preferWebM) {
                        addFromOption(opt)
                    }
                }
                for (opt in allOptions) {
                    if (opt.isAudioOnly) continue
                    if (parseHeightRank(opt.quality) == targetHeight) {
                        addFromOption(opt)
                    }
                }
                val byClosest = allOptions
                    .filter { !it.isAudioOnly }
                    .sortedBy { kotlin.math.abs(parseHeightRank(it.quality) - targetHeight) }
                for (opt in byClosest) {
                    addFromOption(opt)
                }
            }
            standaloneAudio -> {
                for (opt in allOptions) {
                    if (opt.isAudioOnly) addFromOption(opt)
                }
                for (opt in allOptions) {
                    if (!opt.isAudioOnly && opt.audioUrl.isNotEmpty()) addFromOption(opt)
                }
            }
            else -> {
                for (opt in allOptions) {
                    if (!opt.isAudioOnly && opt.audioUrl.isNotEmpty() && opt.isWebM == preferWebM) {
                        addFromOption(opt)
                    }
                }
                if (!preferWebM) {
                    for (opt in allOptions) {
                        if (opt.isAudioOnly && opt.targetAudioBitrate == 0) {
                            addFromOption(opt)
                        }
                    }
                }
            }
        }
        return out
    }

    private fun parseHeightRank(q: String?): Int {
        if (q.isNullOrBlank()) return 0
        val digits = q.replace(Regex("[^0-9]"), "")
        if (digits.isEmpty()) return 0
        return try {
            (if (digits.length > 4) digits.substring(0, 4) else digits).toInt()
        } catch (_: Exception) {
            0
        }
    }

    private fun totalOf(contentRange: String?): Long {
        if (contentRange == null) return 0
        val slash = contentRange.indexOf('/')
        if (slash < 0) return 0
        return try {
            contentRange.substring(slash + 1).trim().toLong()
        } catch (_: Exception) {
            0
        }
    }

    // ------------------------------------------------------------ Muxing & Audio Transcode (With Live Progress)

    @Throws(Exception::class)
    private fun join(
        task: Task,
        video: File,
        audio: File,
        out: File,
        isWebM: Boolean,
        onPercent: (Float) -> Unit
    ) {
        val ve = MediaExtractor()
        val ae = MediaExtractor()
        var mux: MediaMuxer? = null
        try {
            ve.setDataSource(video.absolutePath)
            ae.setDataSource(audio.absolutePath)
            val vTrack = track(ve, "video/")
            val aTrack = track(ae, "audio/")
            if (vTrack < 0) throw Exception("Missing video track")
            val vFormat = ve.getTrackFormat(vTrack)
            val vDur = durationUsOf(vFormat)
            val aFormat = if (aTrack >= 0) ae.getTrackFormat(aTrack) else null
            val aDur = if (aFormat != null) durationUsOf(aFormat) else 0L

            val format = if (isWebM) {
                MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
            } else {
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            }
            mux = MediaMuxer(out.absolutePath, format)
            val vOut = mux.addTrack(vFormat)
            val aOut = if (aFormat != null) mux.addTrack(aFormat) else -1
            mux.start()

            val videoWeight = if (aOut >= 0) 0.85f else 1.0f
            copyWithProgress(task, ve, vTrack, mux, vOut, vDur) { f ->
                onPercent(f * videoWeight)
            }
            if (aOut >= 0) {
                copyWithProgress(task, ae, aTrack, mux, aOut, aDur) { f ->
                    onPercent(videoWeight + f * (1f - videoWeight))
                }
            }
            onPercent(1f)
            mux.stop()
        } finally {
            try { mux?.release() } catch (_: Exception) {}
            try { ve.release() } catch (_: Exception) {}
            try { ae.release() } catch (_: Exception) {}
        }
    }

    private fun remuxAudioOnly(
        task: Task,
        src: File,
        out: File,
        onPercent: (Float) -> Unit
    ): Boolean {
        val ex = MediaExtractor()
        var mux: MediaMuxer? = null
        return try {
            ex.setDataSource(src.absolutePath)
            val aTrack = track(ex, "audio/")
            if (aTrack < 0) return false
            val fmt = ex.getTrackFormat(aTrack)
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
            if (!mime.contains("mp4a") && !mime.contains("aac")) return false
            val durUs = durationUsOf(fmt)
            mux = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outTrack = mux.addTrack(fmt)
            mux.start()
            copyWithProgress(task, ex, aTrack, mux, outTrack, durUs, onPercent)
            onPercent(1f)
            mux.stop()
            true
        } catch (_: Throwable) {
            false
        } finally {
            try { mux?.release() } catch (_: Exception) {}
            try { ex.release() } catch (_: Exception) {}
        }
    }

    private fun transcodeAudioToAac(
        task: Task,
        src: File,
        out: File,
        targetBitrate: Int,
        onPercent: (Float) -> Unit
    ): Boolean {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        return try {
            extractor.setDataSource(src.absolutePath)
            val aTrack = track(extractor, "audio/")
            if (aTrack < 0) return false
            extractor.selectTrack(aTrack)
            val inputFormat = extractor.getTrackFormat(aTrack)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: return false
            val totalDurUs = durationUsOf(inputFormat)

            val sampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                44100
            }
            val channelCount = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else {
                2
            }

            decoder = MediaCodec.createDecoderByType(mime).apply {
                configure(inputFormat, null, null, 0)
                start()
            }

            val encodeFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                sampleRate,
                channelCount
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, targetBitrate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 65536)
            }

            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(encodeFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }

            muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var muxerTrack = -1
            var muxerStarted = false

            val decInfo = MediaCodec.BufferInfo()
            val encInfo = MediaCodec.BufferInfo()
            var sawInputEos = false
            var sawDecoderEos = false
            var sawEncoderEos = false
            var lastNotifyMs = 0L

            while (!sawEncoderEos) {
                if (task.cancelled) throw Exception("Cancelled")

                if (!sawInputEos) {
                    val inIdx = decoder.dequeueInputBuffer(5000)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)
                        val sampleSize = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            sawInputEos = true
                        } else {
                            val st = extractor.sampleTime
                            decoder.queueInputBuffer(inIdx, 0, sampleSize, st, 0)
                            extractor.advance()
                            if (totalDurUs > 0L) {
                                val now = System.currentTimeMillis()
                                if (now - lastNotifyMs >= 250L) {
                                    lastNotifyMs = now
                                    onPercent((st.toFloat() / totalDurUs.toFloat()).coerceIn(0f, 0.98f))
                                }
                            }
                        }
                    }
                }

                if (!sawDecoderEos) {
                    val outIdx = decoder.dequeueOutputBuffer(decInfo, 5000)
                    if (outIdx >= 0) {
                        val decBuf = decoder.getOutputBuffer(outIdx)
                        val isEos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        if (decBuf != null && decInfo.size > 0) {
                            decBuf.position(decInfo.offset)
                            decBuf.limit(decInfo.offset + decInfo.size)
                            val encInIdx = encoder.dequeueInputBuffer(10000)
                            if (encInIdx >= 0) {
                                val encInBuf = encoder.getInputBuffer(encInIdx)
                                encInBuf?.clear()
                                encInBuf?.put(decBuf)
                                encoder.queueInputBuffer(
                                    encInIdx,
                                    0,
                                    decInfo.size,
                                    decInfo.presentationTimeUs,
                                    if (isEos) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
                                )
                                if (isEos) sawDecoderEos = true
                            }
                        } else if (isEos) {
                            val encInIdx = encoder.dequeueInputBuffer(10000)
                            if (encInIdx >= 0) {
                                encoder.queueInputBuffer(
                                    encInIdx,
                                    0,
                                    0,
                                    decInfo.presentationTimeUs,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                sawDecoderEos = true
                            }
                        }
                        decoder.releaseOutputBuffer(outIdx, false)
                    }
                }

                val encOutIdx = encoder.dequeueOutputBuffer(encInfo, 5000)
                when {
                    encOutIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            muxerTrack = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    }
                    encOutIdx >= 0 -> {
                        val encBuf = encoder.getOutputBuffer(encOutIdx)
                        if ((encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                            encBuf != null && encInfo.size > 0 && muxerStarted
                        ) {
                            encBuf.position(encInfo.offset)
                            encBuf.limit(encInfo.offset + encInfo.size)
                            muxer.writeSampleData(muxerTrack, encBuf, encInfo)
                        }
                        if ((encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawEncoderEos = true
                        }
                        encoder.releaseOutputBuffer(encOutIdx, false)
                    }
                }
            }
            onPercent(1f)
            if (muxerStarted) muxer.stop()
            muxerStarted
        } catch (_: Throwable) {
            false
        } finally {
            try { decoder?.stop() } catch (_: Exception) {}
            try { decoder?.release() } catch (_: Exception) {}
            try { encoder?.stop() } catch (_: Exception) {}
            try { encoder?.release() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    private fun durationUsOf(format: MediaFormat): Long {
        return try {
            if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(0L)
            } else {
                0L
            }
        } catch (_: Exception) {
            0L
        }
    }

    private fun track(ex: MediaExtractor, prefix: String): Int {
        for (i in 0 until ex.trackCount) {
            val mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
            if (mime != null && mime.startsWith(prefix)) return i
        }
        return -1
    }

    private fun copyWithProgress(
        task: Task,
        ex: MediaExtractor,
        track: Int,
        mux: MediaMuxer,
        outTrack: Int,
        durationUs: Long,
        onPercent: (Float) -> Unit
    ) {
        ex.selectTrack(track)
        val buf = ByteBuffer.allocateDirect(4 * 1024 * 1024)
        val info = MediaCodec.BufferInfo()
        var lastNotify = 0L
        while (true) {
            if (task.cancelled) throw Exception("Cancelled")
            val size = ex.readSampleData(buf, 0)
            if (size < 0) break
            val st = ex.sampleTime
            info.offset = 0
            info.size = size
            info.presentationTimeUs = st
            info.flags = ex.sampleFlags
            mux.writeSampleData(outTrack, buf, info)
            ex.advance()
            if (durationUs > 0L) {
                val now = System.currentTimeMillis()
                if (now - lastNotify >= 250L) {
                    lastNotify = now
                    onPercent((st.toFloat() / durationUs.toFloat()).coerceIn(0f, 1f))
                }
            }
        }
    }

    @Throws(Exception::class)
    fun publish(
        ctx: Context,
        src: File,
        name: String,
        mimeType: String,
        isAudio: Boolean = mimeType.startsWith("audio/")
    ): Uri {
        val customFolderRaw = SettingsStore.init(ctx).downloadFolderUri
        if (customFolderRaw.isNotEmpty()) {
            try {
                val treeUri = Uri.parse(customFolderRaw)
                val rootFolder = DocumentFile.fromTreeUri(ctx, treeUri)
                if (rootFolder != null && rootFolder.canWrite()) {
                    val baseFolder = if (rootFolder.name.equals("Cryndal Tube", ignoreCase = true)) {
                        rootFolder
                    } else {
                        findOrCreateSubfolder(rootFolder, "Cryndal Tube") ?: rootFolder
                    }
                    val targetFolder = if (isAudio) {
                        findOrCreateSubfolder(baseFolder, "Audio") ?: baseFolder
                    } else {
                        baseFolder
                    }
                    val created = targetFolder.createFile(mimeType, name)
                    if (created != null) {
                        ctx.contentResolver.openOutputStream(created.uri)?.use { os ->
                            copyFile(src, os)
                        }
                        return created.uri
                    }
                }
            } catch (_: Exception) {
            }
        }

        val relativeSubPath = if (isAudio) {
            "${Environment.DIRECTORY_DOWNLOADS}/Cryndal Tube/Audio"
        } else {
            "${Environment.DIRECTORY_DOWNLOADS}/Cryndal Tube"
        }

        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, relativeSubPath)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val cr = ctx.contentResolver
            val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
            if (uri != null) {
                cr.openOutputStream(uri)?.use { os -> copyFile(src, os) }
                val done = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                cr.update(uri, done, null, null)
                return uri
            }
        }

        @Suppress("DEPRECATION")
        val baseDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "Cryndal Tube"
        )
        val dir = if (isAudio) File(baseDir, "Audio") else baseDir
        if (!dir.exists()) dir.mkdirs()
        var dest = File(dir, name)
        var n = 2
        while (dest.exists()) {
            val dot = name.lastIndexOf('.')
            val next = if (dot > 0) "${name.substring(0, dot)} ($n)${name.substring(dot)}" else "$name ($n)"
            dest = File(dir, next)
            n++
        }
        FileOutputStream(dest).use { os -> copyFile(src, os) }
        return Uri.fromFile(dest)
    }

    private fun findOrCreateSubfolder(parent: DocumentFile, name: String): DocumentFile? {
        return try {
            val existing = parent.findFile(name)
            if (existing != null && existing.isDirectory && existing.canWrite()) {
                existing
            } else {
                parent.createDirectory(name)
            }
        } catch (_: Exception) {
            null
        }
    }

    @Throws(Exception::class)
    private fun copyFile(src: File, out: OutputStream) {
        FileInputStream(src).use { input ->
            val buf = ByteArray(65536)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                out.write(buf, 0, read)
            }
        }
    }

    fun speedText(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return ""
        return "${sizeText(bytesPerSec)}/s"
    }

    fun sizeText(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) {
            return (if (kb < 10) String.format(Locale.US, "%.1f", kb) else Math.round(kb).toString()) + " KB"
        }
        val mb = kb / 1024.0
        if (mb < 1024) {
            return (if (mb < 10) String.format(Locale.US, "%.1f", mb) else Math.round(mb).toString()) + " MB"
        }
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }
}
