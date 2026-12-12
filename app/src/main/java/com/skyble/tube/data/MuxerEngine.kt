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
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Multi-threaded (4x parallel range chunks) downloader with video+audio MediaMuxer joining
 * (up to 4K MP4/WebM) and audio extraction / 320 kbps AAC M4A encoding.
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

    private const val PARALLEL_THREADS = 4
    private const val BLOCK_SIZE = 2L * 1024 * 1024
    private const val MIN_PARALLEL_BYTES = 1024L * 1024L
    private const val UA =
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
                post(listener, 0, total, stageName, "", PARALLEL_THREADS)
                val doneBytes = fetchAdaptive(
                    task = task,
                    videoId = videoId,
                    quality = quality,
                    isVideoTrack = false,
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
                post(listener, doneBytes, doneBytes, encodeStage, "", 1)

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
            vf = File.createTempFile("tube-v", if (isWebM) ".webm" else ".mp4", dir)
            post(listener, 0, total, "ভিডিও নামছে", "", PARALLEL_THREADS)
            val doneVideo = fetchAdaptive(
                task = task,
                videoId = videoId,
                quality = quality,
                isVideoTrack = true,
                initialUrl = videoUrl,
                out = vf,
                listener = listener,
                already = 0L,
                expectedTotal = total,
                stage = "ভিডিও নামছে"
            )

            var doneAudio = 0L
            if (audioUrl.isNotEmpty()) {
                af = File.createTempFile("tube-a", if (isWebM) ".webm" else ".m4a", dir)
                post(listener, doneVideo, total.coerceAtLeast(doneVideo), "অডিও নামছে", "", PARALLEL_THREADS)
                doneAudio = fetchAdaptive(
                    task = task,
                    videoId = videoId,
                    quality = quality,
                    isVideoTrack = false,
                    initialUrl = audioUrl,
                    out = af,
                    listener = listener,
                    already = doneVideo,
                    expectedTotal = total,
                    stage = "অডিও নামছে"
                )
            }
            if (task.cancelled) throw Exception("বাতিল করা হয়েছে")

            if (af != null) {
                post(listener, doneVideo + doneAudio, (doneVideo + doneAudio), "জোড়া লাগছে", "", 1)
                mf = File.createTempFile("tube-m", if (isWebM) ".webm" else ".mp4", dir)
                join(vf, af, mf, isWebM)
            } else {
                mf = vf
                vf = null
            }
            if (task.cancelled) throw Exception("বাতিল করা হয়েছে")

            val bytes = mf.length()
            val mime = if (isWebM) "video/webm" else "video/mp4"
            val saved = publish(ctx, mf, name, mime)
            if (task.cancelled) throw Exception("বাতিল করা হয়েছে")
            finished(listener, saved, name, bytes)
        } catch (e: Throwable) {
            failed(listener, shortMessage(e))
        } finally {
            delete(vf)
            delete(af)
            delete(mf)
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

    private data class ProbeInfo(
        val totalBytes: Long,
        val supportsRange: Boolean,
        val resolvedUrl: String
    )

    private fun probe(url: String): ProbeInfo {
        var cn: HttpURLConnection? = null
        try {
            cn = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 10000
                readTimeout = 12000
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Range", "bytes=0-0")
            }
            val code = cn.responseCode
            val resolved = cn.url?.toString() ?: url
            if (code == 206) {
                val total = totalOf(cn.getHeaderField("Content-Range"))
                return ProbeInfo(totalBytes = total, supportsRange = total > 0L, resolvedUrl = resolved)
            }
            if (code in 200..299) {
                val len = cn.contentLengthLong
                return ProbeInfo(totalBytes = len.coerceAtLeast(0L), supportsRange = false, resolvedUrl = resolved)
            }
        } catch (_: Exception) {
        } finally {
            cn?.disconnect()
        }
        return ProbeInfo(0L, false, url)
    }

    @Throws(Exception::class)
    private fun fetchAdaptive(
        task: Task,
        videoId: String,
        quality: String,
        isVideoTrack: Boolean,
        initialUrl: String,
        out: File,
        listener: Listener,
        already: Long,
        expectedTotal: Long,
        stage: String
    ): Long {
        val probeInfo = probe(initialUrl)
        val totalBytes = probeInfo.totalBytes
        return if (probeInfo.supportsRange && totalBytes >= MIN_PARALLEL_BYTES) {
            fetchMultiThreaded(
                task = task,
                videoId = videoId,
                quality = quality,
                isVideoTrack = isVideoTrack,
                initialUrl = probeInfo.resolvedUrl,
                totalBytes = totalBytes,
                out = out,
                listener = listener,
                already = already,
                expectedTotal = expectedTotal,
                stage = stage
            )
        } else {
            fetchSingleThread(
                task = task,
                videoId = videoId,
                quality = quality,
                isVideoTrack = isVideoTrack,
                initialUrl = probeInfo.resolvedUrl,
                out = out,
                listener = listener,
                already = already,
                expectedTotal = expectedTotal.coerceAtLeast(totalBytes),
                stage = stage
            )
        }
    }

    @Throws(Exception::class)
    private fun fetchMultiThreaded(
        task: Task,
        videoId: String,
        quality: String,
        isVideoTrack: Boolean,
        initialUrl: String,
        totalBytes: Long,
        out: File,
        listener: Listener,
        already: Long,
        expectedTotal: Long,
        stage: String
    ): Long {
        RandomAccessFile(out, "rw").use { raf ->
            raf.setLength(totalBytes)
        }

        val currentUrl = AtomicReference(initialUrl)
        val nextOffset = AtomicLong(0L)
        val downloaded = AtomicLong(0L)
        val failure = AtomicReference<Throwable?>(null)
        val workerCount = PARALLEL_THREADS.coerceAtMost(((totalBytes + BLOCK_SIZE - 1) / BLOCK_SIZE).toInt().coerceAtLeast(1))
        val latch = CountDownLatch(workerCount)
        val knownTotal = if (expectedTotal > already + totalBytes) expectedTotal else already + totalBytes

        // Progress & speed monitor thread
        val monitorDone = AtomicReference(false)
        val monitor = Thread {
            var lastBytes = 0L
            var lastTime = System.currentTimeMillis()
            while (!monitorDone.get() && !task.cancelled && failure.get() == null) {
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
                        while (!task.cancelled && failure.get() == null) {
                            val start = nextOffset.getAndAdd(BLOCK_SIZE)
                            if (start >= totalBytes) break
                            val end = (start + BLOCK_SIZE - 1).coerceAtMost(totalBytes - 1)
                            downloadRangeBlock(
                                task = task,
                                videoId = videoId,
                                quality = quality,
                                isVideoTrack = isVideoTrack,
                                urlRef = currentUrl,
                                raf = raf,
                                start = start,
                                end = end,
                                buf = buf,
                                downloaded = downloaded
                            )
                        }
                    }
                } catch (t: Throwable) {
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
        return downloaded.get()
    }

    @Throws(Exception::class)
    private fun downloadRangeBlock(
        task: Task,
        videoId: String,
        quality: String,
        isVideoTrack: Boolean,
        urlRef: AtomicReference<String>,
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
            var cn: HttpURLConnection? = null
            var got = 0L
            try {
                cn = (URL(urlRef.get()).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 15000
                    readTimeout = 25000
                    setRequestProperty("User-Agent", UA)
                    setRequestProperty("Range", "bytes=$pos-$end")
                }
                val code = cn.responseCode
                if (code == 401 || code == 403 || code == 410 || code >= 500) {
                    if (tries++ >= 3) throw Exception("HTTP $code")
                    val refreshed = freshLink(videoId, quality, isVideoTrack, urlRef.get())
                    urlRef.set(refreshed)
                    Thread.sleep(400L * tries)
                    continue
                }
                if (code !in 200..299) throw Exception("HTTP $code")

                raf.seek(pos)
                cn.inputStream.use { input ->
                    while (pos <= end) {
                        if (task.cancelled) throw Exception("বাতিল করা হয়েছে")
                        val maxRead = ((end - pos + 1).coerceAtMost(buf.size.toLong())).toInt()
                        val read = input.read(buf, 0, maxRead)
                        if (read <= 0) break
                        raf.write(buf, 0, read)
                        pos += read
                        got += read
                        downloaded.addAndGet(read.toLong())
                    }
                }
                if (got <= 0L) {
                    if (tries++ >= 3) throw Exception("no data")
                    Thread.sleep(400L * tries)
                } else {
                    tries = 0
                }
            } catch (e: Exception) {
                if (task.cancelled) throw e
                if (tries++ >= 4) throw e
                Thread.sleep(500L * tries)
            } finally {
                cn?.disconnect()
            }
        }
    }

    @Throws(Exception::class)
    private fun fetchSingleThread(
        task: Task,
        videoId: String,
        quality: String,
        isVideoTrack: Boolean,
        initialUrl: String,
        out: File,
        listener: Listener,
        already: Long,
        expectedTotal: Long,
        stage: String
    ): Long {
        var url = initialUrl
        var pos = 0L
        var tries = 0
        var lastTime = System.currentTimeMillis()
        var lastBytes = 0L

        FileOutputStream(out).use { os ->
            while (true) {
                if (task.cancelled) throw Exception("বাতিল করা হয়েছে")
                var cn: HttpURLConnection? = null
                var got = 0L
                var rangeTotal = 0L
                var code = -1
                try {
                    cn = (URL(url).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = true
                        connectTimeout = 15000
                        readTimeout = 25000
                        setRequestProperty("User-Agent", UA)
                        if (pos > 0) setRequestProperty("Range", "bytes=$pos-")
                    }
                    code = cn.responseCode
                    if (code == 401 || code == 403 || code == 410 || code >= 500) {
                        if (tries++ >= 3) throw Exception("HTTP $code")
                        url = freshLink(videoId, quality, isVideoTrack, url)
                        Thread.sleep(400L * tries)
                        continue
                    }
                    if (code < 200 || code >= 400) throw Exception("HTTP $code")
                    rangeTotal = totalOf(cn.getHeaderField("Content-Range"))
                    val headerLen = cn.contentLengthLong.coerceAtLeast(0L)
                    val trackTotal = when {
                        rangeTotal > 0 -> rangeTotal
                        pos == 0L && headerLen > 0 -> headerLen
                        else -> 0L
                    }
                    val known = if (trackTotal > 0) already + trackTotal else expectedTotal

                    cn.inputStream.use { input ->
                        val buf = ByteArray(65536)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            if (task.cancelled) throw Exception("বাতিল করা হয়েছে")
                            os.write(buf, 0, read)
                            got += read
                            val now = System.currentTimeMillis()
                            if (now - lastTime >= 350L) {
                                val totalNow = pos + got
                                val speed = ((totalNow - lastBytes) * 1000L) / (now - lastTime).coerceAtLeast(1L)
                                lastBytes = totalNow
                                lastTime = now
                                post(
                                    listener,
                                    already + totalNow,
                                    known,
                                    stage,
                                    if (speed > 0) speedText(speed) else "",
                                    1
                                )
                            }
                        }
                    }
                    pos += got
                    break
                } catch (e: Exception) {
                    if (task.cancelled) throw e
                    if (tries++ >= 3 || pos == 0L && got == 0L && tries >= 3) throw e
                    pos += got
                    Thread.sleep(500L * tries)
                } finally {
                    cn?.disconnect()
                }
            }
        }
        return pos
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

    private fun freshLink(id: String, quality: String, video: Boolean, old: String): String {
        if (id.length != 11) return old
        try {
            val res = TubeResolver.resolve(id)
            for (r in res.options) {
                if (quality.isNotEmpty() && quality != r.quality) continue
                val u = if (video) r.url else r.audioUrl
                if (u.isNotEmpty()) return u
            }
        } catch (_: Exception) {
        }
        return old
    }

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
