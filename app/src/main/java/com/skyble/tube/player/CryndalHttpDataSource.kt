package com.skyble.tube.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.skyble.tube.data.MuxerEngine
import com.skyble.tube.data.NetClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import java.util.Locale

/**
 * Custom Media3 OkHttp DataSource backed by NetClient.streamClient.
 * Sends exact client-matched User-Agent and Referer headers (YouTube, Facebook, Instagram, TikTok)
 * and supports byte-range seeking so streamed videos play reliably without 403 errors.
 */
@UnstableApi
class CryndalHttpDataSource : BaseDataSource(true) {

    class Factory : DataSource.Factory {
        override fun createDataSource(): DataSource = CryndalHttpDataSource()
    }

    private var dataSpec: DataSpec? = null
    private var response: Response? = null
    private var responseStream: InputStream? = null
    private var opened = false
    private var bytesToRead: Long = C.LENGTH_UNSET.toLong()
    private var bytesRead: Long = 0L

    @Throws(HttpDataSource.HttpDataSourceException::class)
    override fun open(dataSpec: DataSpec): Long {
        this.dataSpec = dataSpec
        this.bytesRead = 0L
        transferInitializing(dataSpec)

        val url = dataSpec.uri.toString()
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", MuxerEngine.userAgentFor(url))
            .header("Accept", "*/*")
            .header("Connection", "keep-alive")

        val lower = url.lowercase(Locale.US)
        when {
            lower.contains("googlevideo.com") -> {
                reqBuilder.header("Origin", "https://www.youtube.com")
                reqBuilder.header("Referer", "https://www.youtube.com/")
            }
            lower.contains("cdninstagram.com") || lower.contains("instagram.com") -> {
                reqBuilder.header("Referer", "https://www.instagram.com/")
            }
            lower.contains("fbcdn.net") || lower.contains("facebook.com") -> {
                reqBuilder.header("Referer", "https://www.facebook.com/")
            }
            lower.contains("tiktokcdn") || lower.contains("tiktok.com") -> {
                reqBuilder.header("Referer", "https://www.tiktok.com/")
            }
        }

        dataSpec.httpRequestHeaders.forEach { (k, v) ->
            if (!k.equals("User-Agent", ignoreCase = true)) {
                reqBuilder.header(k, v)
            }
        }

        val start = dataSpec.position
        val len = dataSpec.length
        if (start > 0L || len != C.LENGTH_UNSET.toLong()) {
            val rangeValue = if (len != C.LENGTH_UNSET.toLong()) {
                "bytes=$start-${start + len - 1L}"
            } else {
                "bytes=$start-"
            }
            reqBuilder.header("Range", rangeValue)
        }

        val resp = try {
            NetClient.streamClient.newCall(reqBuilder.build()).execute()
        } catch (e: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                e,
                dataSpec,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN
            )
        }
        response = resp

        val code = resp.code
        if (!resp.isSuccessful && code != 206) {
            val headers = resp.headers.toMultimap()
            closeQuietly()
            throw HttpDataSource.InvalidResponseCodeException(
                code,
                resp.message,
                null,
                headers,
                dataSpec,
                ByteArray(0)
            )
        }

        val body = resp.body
        if (body == null) {
            closeQuietly()
            throw HttpDataSource.HttpDataSourceException(
                "Empty response body",
                dataSpec,
                2000,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN
            )
        }

        responseStream = body.byteStream()
        val contentLength = body.contentLength()
        bytesToRead = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            dataSpec.length
        } else if (contentLength >= 0L) {
            contentLength
        } else {
            C.LENGTH_UNSET.toLong()
        }

        opened = true
        transferStarted(dataSpec)
        return bytesToRead
    }

    @Throws(HttpDataSource.HttpDataSourceException::class)
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesToRead != C.LENGTH_UNSET.toLong()) {
            val remaining = bytesToRead - bytesRead
            if (remaining <= 0L) return C.RESULT_END_OF_INPUT
        }
        val toRead = if (bytesToRead != C.LENGTH_UNSET.toLong()) {
            minOf(length.toLong(), bytesToRead - bytesRead).toInt()
        } else {
            length
        }
        val stream = responseStream ?: return C.RESULT_END_OF_INPUT
        val read = try {
            stream.read(buffer, offset, toRead)
        } catch (e: IOException) {
            val spec = dataSpec ?: DataSpec(Uri.EMPTY)
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                e,
                spec,
                HttpDataSource.HttpDataSourceException.TYPE_READ
            )
        }
        if (read < 0) return C.RESULT_END_OF_INPUT
        bytesRead += read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = response?.request?.url?.toString()?.let { Uri.parse(it) } ?: dataSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        response?.headers?.toMultimap() ?: emptyMap()

    override fun close() {
        dataSpec = null
        closeQuietly()
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    private fun closeQuietly() {
        try { responseStream?.close() } catch (_: Exception) {}
        try { response?.close() } catch (_: Exception) {}
        responseStream = null
        response = null
    }
}
