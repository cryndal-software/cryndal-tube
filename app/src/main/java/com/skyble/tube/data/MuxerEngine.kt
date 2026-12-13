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
import com.skyble.tube.model.StreamOption
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Downloader & muxer engine:
 * - Non-YouTube CDNs (Facebook, Instagram, TikTok, X, direct MP4): 4x parallel HTTP Range with
 *   automatic single-thread fallback.
 * - YouTube (`googlevideo.com`): ExoPlayer-style sequential 4 MB `&range=` chunking with automatic
 *   fallback to HTTP `Range:` header, plain GET, and mid-stream re-resolution across ANDROID_VR,
 *   IOS, NpeResolver, and ANDROID_TESTSUITE.
 */
object MuxerEngine {

    interface Listener {
        fun progress(done: Long, total: Long, stage: String, speedText: String, threads: Int)
        fun done(uri: String, name: String, bytes: Long)
        fun fail(message: String)
    }

    class Task {
        @Volatile
        var cancelled: Boolean = false
    }

    private class MultiThreadFallbackException(message: String) : Exception(message)

    private enum class YtRangeMode {
        QUERY_RANGE,
        HEADER_RANGE,
        PLAIN_GET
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

    private const val GENERIC_PARALLEL_THREADS = 4
    private const val GENERIC_BLOCK_SIZE = 2L * 1024L * 1024L
    private const val SEQUENTIAL_YT_CHUNK_SIZE = 4L * 1024L * 1024L
    private const val MIN_PARALLEL_BYTES = 2L * 1024L * 1024L

    private const val CHROME_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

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
        listener: Listener
    ): Task {
        val task = Task()
        val appCtx = ctx.applicationContext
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
        listener: Listener
    ) {
        var vf: File? = null
        var af: File? = null
        var mf: File? = null
        try {
            val dir = tempDir(ctx)

            if (isAudioOnly) {
                vf = File.createTempFile("tube-src", ".tmp", dir)
                val stageName = if (needsAudioExtraction) "অডিওর জন্য নামছে" else "অডিও নামছে"
                val initThreads = if (isGoogleVideo(videoUrl)) 1 else GENERIC_PARALLEL_THREADS
                post(listener, 0, total, stageName, "", initThreads)
                val res = fetchAdaptive(
                    task = task,
                    videoId = videoId,
                    quality = quality,
                    isVideoTrack = false,
                    standaloneAudio = true,
                    isWebM = false,
                    initialUrl = videoUrl,
                    out = vf,
                    listener = listener,
                    already = 0L,
                    expectedTotal = total,
                    stage = stageName
                )
                if (task.cancelled) throw Exception("বাতিল করা হয়েছে")

                mf = File.createTempFile("tube-aud", ".m4a", dir)
                val encodeStage = if (targetAudioBitrate > 0) {
                    "${targetAudioBitrate / 1000} kbps তৈরি হচ্ছে"
                } else {
                    "অডিও প্রস্তুত হচ্ছে"
                }
                post(listener, res.bytes, res.bytes, encodeStage, "", 1)

                val prepared = if (targetAudioBitrate > 0) {
                    transcodeAudioToAac(vf, mf, targetAudioBitrate) || remuxAudioOnly(vf, mf)
                } else {
                    remuxAudioOnly(vf, mf)
                }
                val finalFile = if (prepared && mf.length() > 0L) mf else vf
                val saved = publish(ctx, finalFile, name, "audio/mp4")
                if (task.cancelled) throw Exception("বাতিল করা হয়েছে")
                finished(listener, saved, name, finalFile.length())
                return
            }

            // Video (single file or dual-track muxed up to 4K)
            vf = File.createTempFile("tube-v", ".tmp", dir)
            val initThreads = if (isGoogleVideo(videoUrl)) 1 else GENERIC_PARALLEL_THREADS
            post(listener, 0, total, "ভিডিও নামছে", "", initThreads)
            val videoRes = fetchAdaptive(
                task = task,
                videoId = videoId,
                quality = quality,
                isVideoTrack = true,
                standaloneAudio = false,
                isWebM = isWebM,
                initialUrl = videoUrl,
                out = vf,
                listener = listener,
                already = 0L,
                expectedTotal = total,
                stage = "ভিডিও নামছে"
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
                post(
                    listener,
                    videoRes.bytes,
                    total.coerceAtLeast(videoRes.bytes),
                    "অডিও নামছে",
                    "",
                    1
                )
                val audioRes = fetchAdaptive(
                    task = task,
                    videoId = videoId,
                    quality = quality,
                    isVideoTrack = false,
                    standaloneAudio = false,
                    isWebM = finalIsWebM,
                    initialUrl = effectiveAudioUrl,
                    out = af,
                    listener = listener,
                    already = videoRes.bytes,
                    expectedTotal = total.coerceAtLeast(videoRes.bytes),
                    stage = "অডিও নামছে"
                )
                doneAudio = audioRes.bytes
            }
            if (task.cancelled) throw Exception("বাতিল করা হয়েছে")

            val finalName = adjustExtension(name, finalIsWebM)
            if (af != null) {
                post(
                    listener,
                    videoRes.bytes + doneAudio,
                    videoRes.bytes + doneAudio,
                    "জোড়া লাগছে",
                    "",
                    1
                )
                mf = File.createTempFile("tube-m", if (finalIsWebM) ".webm" else ".mp4", dir)
                join(vf, af, mf, finalIsWebM)
            } else {
                mf = vf
                vf = null
            }
            if (task.cancelled) throw Exception("বাতিল করা হয়েছে")

            val bytes = mf.length()
            val mime = if (finalIsWebM) "video/webm" else "video/mp4"
            val saved = publish(ctx, mf, finalName, mime)
            if (task.cancelled) throw Exception("বাতিল করা হয়েছে")
            finished(listener, saved, finalName, bytes)
        } catch (e: Throwable) {
            failed(listener, shortMessage(e))
        } finally {
            delete(vf)
            delete(af)
            delete(mf)
        }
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
        if (m.contains("ENOSPC")) m = "স্টোরেজে জায়গা নেই"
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
        threads: Int
    ) {
        if (l == null) return
        mainHandler.post { l.progress(done, total, stage, speedText, threads) }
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

    private fun userAgentFor(url: String): String {
        if (isGoogleVideo(url)) {
            val client = queryParam(url, "c")?.uppercase(Locale.US) ?: ""
            return when (client) {
                "ANDROID_VR" -> TubeResolver.VR_UA
                "ANDROID_TESTSUITE" -> TubeResolver.TS_UA
                "ANDROID", "ANDROID_MUSIC" -> TubeResolver.ANDROID_UA
                "IOS", "IOS_MUSIC" -> TubeResolver.IOS_UA
                else -> CHROME_UA
            }
        }
        return CHROME_UA
    }

    private fun applyHeaders(cn: HttpURLConnection, url: String) {
        cn.setRequestProperty("User-Agent", userAgentFor(url))
        cn.setRequestProperty("Accept", "*/*")
        cn.setRequestProperty("Accept-Encoding", "identity")
        cn.setRequestProperty("Connection", "keep-alive")
        val lower = url.lowercase(Locale.US)
        when {
            lower.contains("cdninstagram.com") || lower.contains("instagram.com") ->
                cn.setRequestProperty("Referer", "https://www.instagram.com/")
            lower.contains("fbcdn.net") || lower.contains("facebook.com") ->
                cn.setRequestProperty("Referer", "https://www.facebook.com/")
            lower.contains("tiktokcdn") || lower.contains("tiktok.com") ->
                cn.setRequestProperty("Referer", "https://www.tiktok.com/")
        }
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

    private fun probe(url: String): ProbeInfo {
        val isYt = isGoogleVideo(url)
        if (isYt) {
            val clen = queryParam(url, "clen")?.toLongOrNull() ?: 0L
            // Test &range=0-0 first, then HTTP Range: bytes=0-0 if needed
            val qCode = probeOnce(withRangeQuery(url, 0L, 0L), url, useRangeHeader = false)
            if (qCode in 200..299) {
                return ProbeInfo(qCode, clen, clen > 0L)
            }
            val hCode = probeOnce(url, url, useRangeHeader = true)
            if (hCode in 200..299) {
                return ProbeInfo(hCode, clen, clen > 0L)
            }
            return ProbeInfo(if (hCode > 0) hCode else qCode, clen, false)
        }

        var cn: HttpURLConnection? = null
        try {
            cn = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 10000
                readTimeout = 12000
                applyHeaders(this, url)
                setRequestProperty("Range", "bytes=0-0")
            }
            val code = cn.responseCode
            try { cn.inputStream?.use { it.read() } } catch (_: Exception) {}
            if (code == 206) {
                val total = totalOf(cn.getHeaderField("Content-Range"))
                return ProbeInfo(code, total, total > 0L)
            }
            if (code in 200..299) {
                val len = cn.contentLengthLong.coerceAtLeast(0L)
                return ProbeInfo(code, len, false)
            }
            return ProbeInfo(code, 0L, false)
        } catch (_: Exception) {
        } finally {
            cn?.disconnect()
        }
        return ProbeInfo(-1, 0L, false)
    }

    private fun probeOnce(targetUrl: String, baseUrl: String, useRangeHeader: Boolean): Int {
        var cn: HttpURLConnection? = null
        return try {
            cn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 8000
                readTimeout = 10000
                applyHeaders(this, baseUrl)
                if (useRangeHeader) setRequestProperty("Range", "bytes=0-0")
            }
            val code = cn.responseCode
            try {
                if (code in 200..299) cn.inputStream?.use { it.read() }
            } catch (_: Exception) {
            }
            code
        } catch (_: Exception) {
            -1
        } finally {
            cn?.disconnect()
        }
    }

    // ------------------------------------------------------------ Adaptive + Recovery Fetch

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
        listener: Listener,
        already: Long,
        expectedTotal: Long,
        stage: String
    ): TrackFetchResult {
        // Non-YouTube CDNs: 4x parallel HTTP Range with clean single-thread fallback
        if (!isGoogleVideo(initialUrl)) {
            val probeInfo = probe(initialUrl)
            val totalBytes = probeInfo.totalBytes
            var resumeOffset = 0L
            if (probeInfo.supportsRange && totalBytes >= MIN_PARALLEL_BYTES) {
                val blockCount = ((totalBytes + GENERIC_BLOCK_SIZE - 1) / GENERIC_BLOCK_SIZE).toInt().coerceAtLeast(1)
                val completedBlocks = BooleanArray(blockCount)
                try {
                    val done = fetchMultiThreadedGeneric(
                        task = task,
                        url = initialUrl,
                        totalBytes = totalBytes,
                        workerCount = GENERIC_PARALLEL_THREADS.coerceAtMost(blockCount),
                        blockSize = GENERIC_BLOCK_SIZE,
                        completedBlocks = completedBlocks,
                        out = out,
                        listener = listener,
                        already = already,
                        expectedTotal = expectedTotal,
                        stage = stage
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
                expectedTotal = expectedTotal.coerceAtLeast(totalBytes),
                stage = stage
            )
            return TrackFetchResult(done, isWebM, null)
        }

        // YouTube (googlevideo.com):
        // Use single sequential ExoPlayer-style 4 MB `&range=` stream (never parallel Range connections
        // which trigger mid-download 403/404 blocks on GFE).
        var activeCandidate = CandidateStream(url = initialUrl, isWebM = isWebM)
        var lastError: Throwable? = null
        var progressBytes = 0L

        // Attempt 1: try the selected stream directly
        try {
            val done = fetchYouTubeChunkedSequential(
                task = task,
                url = activeCandidate.url,
                out = out,
                startOffset = 0L,
                listener = listener,
                already = already,
                expectedTotal = expectedTotal,
                stage = stage,
                onProgressBytes = { progressBytes = it }
            )
            return TrackFetchResult(done, activeCandidate.isWebM, null)
        } catch (t: Throwable) {
            if (task.cancelled) throw t
            lastError = t
        }

        // Attempt 2: Re-resolve fresh YouTube InnerTube/NPE candidates (ANDROID_VR, IOS, NPE, ANDROID)
        val activeIdentity = streamIdentity(activeCandidate.url)
        val candidates = gatherYouTubeCandidates(
            id = videoId,
            quality = quality,
            isVideoTrack = isVideoTrack,
            standaloneAudio = standaloneAudio,
            preferWebM = isWebM,
            excludeUrl = activeCandidate.url
        )

        for (cand in candidates) {
            if (task.cancelled) throw Exception("বাতিল করা হয়েছে")
            val sameStream = activeIdentity.isNotEmpty() && streamIdentity(cand.url) == activeIdentity
            val startAt = if (sameStream && progressBytes > 0L) progressBytes else 0L
            try {
                val done = fetchYouTubeChunkedSequential(
                    task = task,
                    url = cand.url,
                    out = out,
                    startOffset = startAt,
                    listener = listener,
                    already = already,
                    expectedTotal = expectedTotal,
                    stage = if (startAt > 0L) "রিজিউম হচ্ছে" else "অল্টারনেট সার্ভার",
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

        // Attempt 3: Last-resort Piped / Invidious frontends (only if probe confirms HTTP 200..299,
        // and never overwrite the primary YouTube error with a dead frontend 404).
        if (videoId.length == 11 && isVideoTrack && !standaloneAudio) {
            val fallbackOpts = try { TubeResolver.resolveFrontendFallback(videoId) } catch (_: Throwable) { emptyList() }
            val picked = fallbackOpts.firstOrNull { !it.isAudioOnly }
            if (picked != null && picked.url.isNotEmpty()) {
                val p = probe(picked.url)
                if (p.statusCode in 200..299) {
                    try {
                        val done = if (isGoogleVideo(picked.url)) {
                            fetchYouTubeChunkedSequential(
                                task = task,
                                url = picked.url,
                                out = out,
                                startOffset = 0L,
                                listener = listener,
                                already = already,
                                expectedTotal = expectedTotal,
                                stage = "মিরর সার্ভার",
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
                                stage = "মিরর সার্ভার"
                            )
                        }
                        return TrackFetchResult(
                            bytes = done,
                            actualIsWebM = picked.isWebM,
                            pairedAudioUrl = picked.audioUrl.ifEmpty { null }
                        )
                    } catch (_: Throwable) {
                        // Keep lastError from primary YouTube resolvers
                    }
                }
            }
        }

        throw (lastError ?: Exception("ডাউনলোড করা যায়নি"))
    }

    @Throws(Exception::class)
    private fun fetchMultiThreadedGeneric(
        task: Task,
        url: String,
        totalBytes: Long,
        workerCount: Int,
        blockSize: Long,
        completedBlocks: BooleanArray,
        out: File,
        listener: Listener,
        already: Long,
        expectedTotal: Long,
        stage: String
    ): Long {
        RandomAccessFile(out, "rw").use { raf ->
            raf.setLength(totalBytes)
        }

        val nextBlockIndex = AtomicLong(0L)
        val downloaded = AtomicLong(0L)
        val aborted = AtomicBoolean(false)
        val failure = AtomicReference<Throwable?>(null)
        val latch = CountDownLatch(workerCount)
        val knownTotal = if (expectedTotal > already + totalBytes) expectedTotal else already + totalBytes

        val monitorDone = AtomicBoolean(false)
        val monitor = Thread {
            var lastBytes = 0L
            var lastTime = System.currentTimeMillis()
            while (!monitorDone.get() && !task.cancelled && !aborted.get()) {
                try {
                    Thread.sleep(350L)
                } catch (_: InterruptedException) {
                    break
                }
                val now = System.currentTimeMillis()
                val curBytes = downloaded.get()
                val dt = (now - lastTime).coerceAtLeast(1L)
                val speed = ((curBytes - lastBytes) * 1000L) / dt
                lastBytes = curBytes
                lastTime = now
                post(
                    listener,
                    already + curBytes,
                    knownTotal,
                    stage,
                    if (speed > 0) speedText(speed) else "",
                    workerCount
                )
            }
        }
        monitor.start()

        for (workerId in 0 until workerCount) {
            Thread {
                try {
                    RandomAccessFile(out, "rw").use { raf ->
                        val buf = ByteArray(65536)
                        while (!task.cancelled && !aborted.get()) {
                            val blockIdx = nextBlockIndex.getAndIncrement().toInt()
                            if (blockIdx >= completedBlocks.size) break
                            val start = blockIdx.toLong() * blockSize
                            val end = (start + blockSize - 1L).coerceAtMost(totalBytes - 1L)
                            downloadGenericBlock(
                                task = task,
                                aborted = aborted,
                                url = url,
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

        if (task.cancelled) throw Exception("বাতিল করা হয়েছে")
        failure.get()?.let { throw it }
        return totalBytes
    }

    @Throws(Exception::class)
    private fun downloadGenericBlock(
        task: Task,
        aborted: AtomicBoolean,
        url: String,
        raf: RandomAccessFile,
        start: Long,
        end: Long,
        buf: ByteArray,
        downloaded: AtomicLong
    ) {
        var pos = start
        var tries = 0
        while (pos <= end) {
            if (task.cancelled) throw Exception("বাতিল করা হয়েছে")
            if (aborted.get()) throw MultiThreadFallbackException("worker aborted")
            var cn: HttpURLConnection? = null
            var got = 0L
            try {
                cn = (URL(url).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 15000
                    readTimeout = 25000
                    applyHeaders(this, url)
                    setRequestProperty("Range", "bytes=$pos-$end")
                }
                val code = cn.responseCode
                if (code == 401 || code == 403 || code == 404 || code == 410 || code == 429) {
                    throw MultiThreadFallbackException("HTTP $code")
                }
                if (code >= 500) {
                    if (tries++ >= 2) throw MultiThreadFallbackException("HTTP $code")
                    Thread.sleep(500L * tries)
                    continue
                }
                if (pos > 0L && code == 200) {
                    throw MultiThreadFallbackException("server ignored Range")
                }
                if (code !in 200..299) throw MultiThreadFallbackException("HTTP $code")

                raf.seek(pos)
                cn.inputStream.use { input ->
                    while (pos <= end) {
                        if (task.cancelled) throw Exception("বাতিল করা হয়েছে")
                        if (aborted.get()) throw MultiThreadFallbackException("worker aborted")
                        val maxRead = ((end - pos + 1L).coerceAtMost(buf.size.toLong())).toInt()
                        val read = input.read(buf, 0, maxRead)
                        if (read <= 0) break
                        raf.write(buf, 0, read)
                        pos += read
                        got += read
                        downloaded.addAndGet(read.toLong())
                    }
                }
                if (got <= 0L) {
                    if (tries++ >= 2) throw MultiThreadFallbackException("no data")
                    Thread.sleep(400L * tries)
                } else {
                    tries = 0
                }
            } catch (e: MultiThreadFallbackException) {
                throw e
            } catch (e: Exception) {
                if (task.cancelled) throw e
                if (tries++ >= 2) throw MultiThreadFallbackException(e.message ?: "network error")
                Thread.sleep(450L * tries)
            } finally {
                cn?.disconnect()
            }
        }
    }

    /**
     * Downloads YouTube `googlevideo.com` sequentially with automatic mode downgrade:
     * 1. QUERY_RANGE (`&range=start-end`)
     * 2. HEADER_RANGE (`Range: bytes=start-end`)
     * 3. PLAIN_GET (direct GET from 0)
     */
    @Throws(Exception::class)
    private fun fetchYouTubeChunkedSequential(
        task: Task,
        url: String,
        out: File,
        startOffset: Long,
        listener: Listener,
        already: Long,
        expectedTotal: Long,
        stage: String,
        onProgressBytes: (Long) -> Unit
    ): Long {
        var pos = startOffset
        // Only trust exact `clen` from URL; never use approximate formatted size as EOF boundary!
        var exactClen = queryParam(url, "clen")?.toLongOrNull() ?: 0L
        var totalDisplay = if (exactClen > 0L) already + exactClen else expectedTotal
        var mode = YtRangeMode.QUERY_RANGE
        var lastTime = System.currentTimeMillis()
        var lastBytes = pos
        val buf = ByteArray(65536)

        RandomAccessFile(out, "rw").use { raf ->
            if (pos == 0L) {
                raf.setLength(0L)
            }
            raf.seek(pos)

            var tries = 0
            while (exactClen == 0L || pos < exactClen) {
                if (task.cancelled) throw Exception("বাতিল করা হয়েছে")

                val chunkEnd = if (exactClen > 0L) {
                    (pos + SEQUENTIAL_YT_CHUNK_SIZE - 1L).coerceAtMost(exactClen - 1L)
                } else {
                    pos + SEQUENTIAL_YT_CHUNK_SIZE - 1L
                }

                val targetUrl = when (mode) {
                    YtRangeMode.QUERY_RANGE -> withRangeQuery(url, pos, chunkEnd)
                    YtRangeMode.HEADER_RANGE, YtRangeMode.PLAIN_GET -> url
                }

                var cn: HttpURLConnection? = null
                var got = 0L
                try {
                    cn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = true
                        connectTimeout = 15000
                        readTimeout = 25000
                        applyHeaders(this, url)
                        if (mode == YtRangeMode.HEADER_RANGE) {
                            setRequestProperty("Range", "bytes=$pos-$chunkEnd")
                        }
                    }
                    val code = cn.responseCode

                    // Reached exact EOF when clen was initially unknown
                    if (code == 416 && pos > 0L && exactClen == 0L) {
                        break
                    }

                    // Downgrade range mode before giving up on this stream URL
                    if (code == 400 || code == 401 || code == 403 || code == 404 || code == 410 || code == 416) {
                        when (mode) {
                            YtRangeMode.QUERY_RANGE -> {
                                mode = YtRangeMode.HEADER_RANGE
                                continue
                            }
                            YtRangeMode.HEADER_RANGE -> {
                                if (pos == 0L) {
                                    mode = YtRangeMode.PLAIN_GET
                                    continue
                                }
                                throw Exception("HTTP $code")
                            }
                            YtRangeMode.PLAIN_GET -> throw Exception("HTTP $code")
                        }
                    }

                    if (code == 429 || code >= 500) {
                        if (tries++ >= 3) throw Exception("HTTP $code")
                        Thread.sleep(600L * tries)
                        continue
                    }
                    if (code !in 200..299) throw Exception("HTTP $code")

                    // Learn exact total size from response if unknown
                    if (exactClen == 0L) {
                        val crTotal = totalOf(cn.getHeaderField("Content-Range"))
                        val hdrLen = if (mode == YtRangeMode.PLAIN_GET) cn.contentLengthLong.coerceAtLeast(0L) else 0L
                        if (crTotal > 0L) {
                            exactClen = crTotal
                            totalDisplay = already + crTotal
                        } else if (hdrLen > 0L) {
                            exactClen = hdrLen
                            totalDisplay = already + hdrLen
                        }
                    }

                    // If we asked for offset > 0 with Range header and server sent 200 (full file), reset to 0
                    if (mode == YtRangeMode.HEADER_RANGE && pos > 0L && code == 200) {
                        pos = 0L
                        lastBytes = 0L
                        raf.setLength(0L)
                        raf.seek(0L)
                    }

                    cn.inputStream.use { input ->
                        while (true) {
                            if (task.cancelled) throw Exception("বাতিল করা হয়েছে")
                            val read = input.read(buf)
                            if (read <= 0) break
                            raf.write(buf, 0, read)
                            pos += read
                            got += read
                            onProgressBytes(pos)
                            val now = System.currentTimeMillis()
                            if (now - lastTime >= 350L) {
                                val dt = (now - lastTime).coerceAtLeast(1L)
                                val speed = ((pos - lastBytes) * 1000L) / dt
                                lastBytes = pos
                                lastTime = now
                                post(
                                    listener,
                                    already + pos,
                                    totalDisplay.coerceAtLeast(already + pos),
                                    stage,
                                    if (speed > 0) speedText(speed) else "",
                                    1
                                )
                            }
                        }
                    }

                    if (mode == YtRangeMode.PLAIN_GET) {
                        // Single GET downloaded until stream EOF
                        break
                    }

                    if (got <= 0L) {
                        if (exactClen == 0L && pos > 0L) break
                        if (tries++ >= 3) throw Exception("no data")
                        Thread.sleep(500L * tries)
                    } else {
                        tries = 0
                        val expectedChunk = chunkEnd - (pos - got) + 1L
                        if (exactClen == 0L && got < expectedChunk) {
                            break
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
                    Thread.sleep(600L * tries)
                    raf.seek(pos)
                } finally {
                    cn?.disconnect()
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
        stage: String
    ): Long {
        var pos = startOffset
        var tries = 0
        var lastTime = System.currentTimeMillis()
        var lastBytes = pos
        val buf = ByteArray(65536)

        RandomAccessFile(out, "rw").use { raf ->
            if (pos == 0L) raf.setLength(0L)
            raf.seek(pos)

            while (true) {
                if (task.cancelled) throw Exception("বাতিল করা হয়েছে")
                var cn: HttpURLConnection? = null
                var got = 0L
                try {
                    cn = (URL(url).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = true
                        connectTimeout = 15000
                        readTimeout = 25000
                        applyHeaders(this, url)
                        if (pos > 0L) setRequestProperty("Range", "bytes=$pos-")
                    }
                    val code = cn.responseCode
                    if (code == 401 || code == 403 || code == 404 || code == 410) {
                        throw Exception("HTTP $code")
                    }
                    if (code == 429 || code >= 500) {
                        if (tries++ >= 3) throw Exception("HTTP $code")
                        Thread.sleep(600L * tries)
                        continue
                    }
                    if (code < 200 || code >= 400) throw Exception("HTTP $code")

                    if (pos > 0L && code == 200) {
                        pos = 0L
                        lastBytes = 0L
                        raf.setLength(0L)
                        raf.seek(0L)
                    }

                    val rangeTotal = totalOf(cn.getHeaderField("Content-Range"))
                    val headerLen = cn.contentLengthLong.coerceAtLeast(0L)
                    val trackTotal = when {
                        rangeTotal > 0 -> rangeTotal
                        pos == 0L && headerLen > 0 -> headerLen
                        else -> knownTrackTotal
                    }
                    val known = if (trackTotal > 0L) already + trackTotal else expectedTotal

                    cn.inputStream.use { input ->
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            if (task.cancelled) throw Exception("বাতিল করা হয়েছে")
                            raf.write(buf, 0, read)
                            pos += read
                            got += read
                            val now = System.currentTimeMillis()
                            if (now - lastTime >= 350L) {
                                val dt = (now - lastTime).coerceAtLeast(1L)
                                val speed = ((pos - lastBytes) * 1000L) / dt
                                lastBytes = pos
                                lastTime = now
                                post(
                                    listener,
                                    already + pos,
                                    known.coerceAtLeast(already + pos),
                                    stage,
                                    if (speed > 0) speedText(speed) else "",
                                    1
                                )
                            }
                        }
                    }
                    raf.setLength(pos)
                    break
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
                    Thread.sleep(600L * tries)
                    raf.seek(pos)
                } finally {
                    cn?.disconnect()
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
            lists.addAll(TubeResolver.resolveAllCandidateLists(id))
        } catch (_: Throwable) {
        }
        try {
            val npe = NpeResolver.resolve(id)
            if (npe.options.isNotEmpty()) lists.add(npe.options)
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

    // ------------------------------------------------------------ Muxing & Audio Transcode

    @Throws(Exception::class)
    private fun join(video: File, audio: File, out: File, isWebM: Boolean) {
        val ve = MediaExtractor()
        val ae = MediaExtractor()
        var mux: MediaMuxer? = null
        try {
            ve.setDataSource(video.absolutePath)
            ae.setDataSource(audio.absolutePath)
            val vTrack = track(ve, "video/")
            val aTrack = track(ae, "audio/")
            if (vTrack < 0) throw Exception("video track")
            val format = if (isWebM) {
                MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
            } else {
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            }
            mux = MediaMuxer(out.absolutePath, format)
            val vOut = mux.addTrack(ve.getTrackFormat(vTrack))
            val aOut = if (aTrack >= 0) mux.addTrack(ae.getTrackFormat(aTrack)) else -1
            mux.start()
            copy(ve, vTrack, mux, vOut)
            if (aOut >= 0) copy(ae, aTrack, mux, aOut)
            mux.stop()
        } finally {
            try { mux?.release() } catch (_: Exception) {}
            try { ve.release() } catch (_: Exception) {}
            try { ae.release() } catch (_: Exception) {}
        }
    }

    private fun remuxAudioOnly(src: File, out: File): Boolean {
        val ex = MediaExtractor()
        var mux: MediaMuxer? = null
        return try {
            ex.setDataSource(src.absolutePath)
            val aTrack = track(ex, "audio/")
            if (aTrack < 0) return false
            val fmt = ex.getTrackFormat(aTrack)
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
            if (!mime.contains("mp4a") && !mime.contains("aac")) return false
            mux = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outTrack = mux.addTrack(fmt)
            mux.start()
            copy(ex, aTrack, mux, outTrack)
            mux.stop()
            true
        } catch (_: Throwable) {
            false
        } finally {
            try { mux?.release() } catch (_: Exception) {}
            try { ex.release() } catch (_: Exception) {}
        }
    }

    private fun transcodeAudioToAac(src: File, out: File, targetBitrate: Int): Boolean {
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

            while (!sawEncoderEos) {
                if (!sawInputEos) {
                    val inIdx = decoder.dequeueInputBuffer(5000)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)
                        val sampleSize = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            sawInputEos = true
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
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

    private fun track(ex: MediaExtractor, prefix: String): Int {
        for (i in 0 until ex.trackCount) {
            val mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
            if (mime != null && mime.startsWith(prefix)) return i
        }
        return -1
    }

    private fun copy(ex: MediaExtractor, track: Int, mux: MediaMuxer, outTrack: Int) {
        ex.selectTrack(track)
        val buf = ByteBuffer.allocateDirect(4 * 1024 * 1024)
        val info = MediaCodec.BufferInfo()
        while (true) {
            val size = ex.readSampleData(buf, 0)
            if (size < 0) break
            info.offset = 0
            info.size = size
            info.presentationTimeUs = ex.sampleTime
            info.flags = ex.sampleFlags
            mux.writeSampleData(outTrack, buf, info)
            ex.advance()
        }
    }

    @Throws(Exception::class)
    fun publish(ctx: Context, src: File, name: String, mimeType: String): Uri {
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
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
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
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
