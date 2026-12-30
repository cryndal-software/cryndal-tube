package com.skyble.tube.data

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.regex.Pattern

/**
 * Pure-Kotlin, zero-reencode ISO BMFF (`tx3g` / `mov_text`) subtitle muxer.
 *
 * Embeds SRT captions directly INSIDE an `.mp4` container as a standard `sbtl`/`tx3g` soft-subtitle
 * track compatible with Media3/ExoPlayer, VLC, MX Player, QuickTime, and Android Gallery — without
 * creating any separate sidecar `.srt` file and without bundling a heavy native FFmpeg binary.
 *
 * Supports both `moov`-after-`mdat` (Android MediaMuxer output) and `moov`-before-`mdat`
 * (fast-start progressive MP4s) with 64-bit `co64` offsets for files larger than 4 GB.
 */
object Mp4SubtitleMuxer {

    private const val MAX_MOOV_BYTES = 64 * 1024 * 1024 // 64 MB safety guard
    private const val SUB_TIMESCALE = 1000L // 1 unit = 1 ms

    private val SRT_RANGE_PATTERN = Pattern.compile(
        "(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{1,3})\\s*-->\\s*(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{1,3})"
    )

    private data class SubtitleCue(
        val startMs: Long,
        val endMs: Long,
        val text: String
    )

    private data class Tx3gSample(
        val durationMs: Long,
        val bytes: ByteArray
    )

    private data class TopBox(
        val type: String,
        val offset: Long,
        val size: Long,
        val headerSize: Int
    )

    private data class MoovInfo(
        val timescale: Long,
        val duration: Long,
        val movieDurationMs: Long,
        val nextTrackId: Long,
        val videoWidthPx: Int,
        val videoHeightPx: Int
    )

    private val ISO_639_2_MAP = mapOf(
        "en" to "eng", "bn" to "ben", "hi" to "hin", "es" to "spa",
        "fr" to "fra", "de" to "deu", "ar" to "ara", "pt" to "por",
        "ru" to "rus", "ja" to "jpn", "ko" to "kor", "zh" to "zho",
        "id" to "ind", "tr" to "tur", "ur" to "urd", "it" to "ita",
        "nl" to "nld", "pl" to "pol", "vi" to "vie", "th" to "tha",
        "ta" to "tam", "te" to "tel", "mr" to "mar", "gu" to "guj",
        "pa" to "pan", "ml" to "mal", "kn" to "kan", "ms" to "msa",
        "fa" to "fas", "uk" to "ukr", "sv" to "swe", "ro" to "ron",
        "el" to "ell", "he" to "heb", "cs" to "ces", "hu" to "hun"
    )

    /**
     * Embeds [srtText] into [srcMp4] as an internal `tx3g` soft-subtitle track and writes to [outMp4].
     * Returns `true` if a valid embedded MP4 was written, or `false` if skipped (unsupported layout,
     * fragmented MP4, empty cues, or I/O failure).
     */
    fun embedSrtIntoMp4(
        srcMp4: File,
        srtText: String,
        languageCode: String,
        outMp4: File
    ): Boolean {
        if (!srcMp4.isFile || srcMp4.length() < 32L) return false
        val cues = parseSrtCues(srtText)
        if (cues.isEmpty()) return false

        return try {
            val topBoxes = readTopLevelBoxes(srcMp4)
            if (topBoxes.any { it.type == "moof" }) return false // fragmented MP4 not supported
            val moovBox = topBoxes.firstOrNull { it.type == "moov" } ?: return false
            if (topBoxes.none { it.type == "mdat" }) return false
            val moovPayloadSize = moovBox.size - moovBox.headerSize
            if (moovPayloadSize <= 8L || moovPayloadSize > MAX_MOOV_BYTES) return false

            val oldMoovPayload = ByteArray(moovPayloadSize.toInt())
            RandomAccessFile(srcMp4, "r").use { raf ->
                raf.seek(moovBox.offset + moovBox.headerSize)
                raf.readFully(oldMoovPayload)
            }

            val info = inspectMoov(oldMoovPayload) ?: return false
            val lastCueEnd = cues.last().endMs
            val effectiveMovieDurationMs = maxOf(info.movieDurationMs, lastCueEnd)
            val samples = buildTx3gSamples(cues, effectiveMovieDurationMs)
            if (samples.isEmpty()) return false

            val subPayload = concatSamples(samples)
            val subMdatHeader = ByteBuffer.allocate(8)
                .putInt(8 + subPayload.size)
                .put("mdat".toByteArray(StandardCharsets.ISO_8859_1))
                .array()
            val isoLang = toIso6392(languageCode)
            val oldMoovEnd = moovBox.offset + moovBox.size
            val fileLength = srcMp4.length()
            val moovIsAfterMdat = topBoxes.lastOrNull { it.type == "mdat" }?.let { it.offset < moovBox.offset } == true

            if (moovIsAfterMdat) {
                // Common Android MediaMuxer layout: [ftyp][mdat]...[moov]
                // Video/audio chunk offsets stay 100% untouched!
                val subMdatOffset = moovBox.offset
                val subMdatDataOffset = subMdatOffset + 8L
                val subTrack = buildTx3gTrack(
                    trackId = info.nextTrackId,
                    movieTimescale = info.timescale,
                    movieDuration = info.duration.coerceAtLeast(
                        (effectiveMovieDurationMs * info.timescale) / 1000L
                    ),
                    videoWidthPx = info.videoWidthPx,
                    videoHeightPx = info.videoHeightPx,
                    isoLang = isoLang,
                    samples = samples,
                    chunkOffset64 = subMdatDataOffset
                )
                val newMoov = rebuildMoov(
                    oldMoovPayload = oldMoovPayload,
                    newTrackId = info.nextTrackId,
                    newTrackBox = subTrack,
                    chunkShiftBytes = 0L
                ) ?: return false

                RandomAccessFile(srcMp4, "r").use { src ->
                    FileOutputStream(outMp4).use { dst ->
                        // Copy [0 .. moovOffset)
                        copyRange(src, 0L, moovBox.offset, dst)
                        // Append subtitle mdat
                        dst.write(subMdatHeader)
                        dst.write(subPayload)
                        // Write updated moov
                        dst.write(newMoov)
                        // Preserve any trailing boxes after old moov (rare)
                        if (oldMoovEnd < fileLength) {
                            copyRange(src, oldMoovEnd, fileLength - oldMoovEnd, dst)
                        }
                    }
                }
                outMp4.length() > srcMp4.length()
            } else {
                // Fast-start layout: [ftyp][moov][mdat]...
                // Shift existing chunk offsets inside moov by (newMoov.size - oldMoovBox.size).
                val tailLen = fileLength - oldMoovEnd
                var shift = 0L
                var finalNewMoov: ByteArray? = null
                for (attempt in 0..2) {
                    val estimatedNewMoovSize = moovBox.size + shift
                    val subMdatDataOffset = moovBox.offset + estimatedNewMoovSize + tailLen + 8L
                    val subTrack = buildTx3gTrack(
                        trackId = info.nextTrackId,
                        movieTimescale = info.timescale,
                        movieDuration = info.duration.coerceAtLeast(
                            (effectiveMovieDurationMs * info.timescale) / 1000L
                        ),
                        videoWidthPx = info.videoWidthPx,
                        videoHeightPx = info.videoHeightPx,
                        isoLang = isoLang,
                        samples = samples,
                        chunkOffset64 = subMdatDataOffset
                    )
                    val candidate = rebuildMoov(
                        oldMoovPayload = oldMoovPayload,
                        newTrackId = info.nextTrackId,
                        newTrackBox = subTrack,
                        chunkShiftBytes = shift
                    ) ?: return false
                    val actualShift = candidate.size.toLong() - moovBox.size
                    if (actualShift == shift && attempt > 0) {
                        finalNewMoov = candidate
                        break
                    }
                    shift = actualShift
                    finalNewMoov = candidate
                }
                val newMoov = finalNewMoov ?: return false
                // Re-verify shift converged cleanly
                if (newMoov.size.toLong() - moovBox.size != shift) return false

                RandomAccessFile(srcMp4, "r").use { src ->
                    FileOutputStream(outMp4).use { dst ->
                        // Copy [0 .. moovOffset) (e.g. ftyp)
                        copyRange(src, 0L, moovBox.offset, dst)
                        // Write expanded moov with shifted chunk offsets
                        dst.write(newMoov)
                        // Copy original mdat + tail verbatim
                        copyRange(src, oldMoovEnd, tailLen, dst)
                        // Append subtitle mdat at EOF
                        dst.write(subMdatHeader)
                        dst.write(subPayload)
                    }
                }
                outMp4.length() > srcMp4.length()
            }
        } catch (_: Throwable) {
            try {
                outMp4.delete()
            } catch (_: Exception) {
            }
            false
        }
    }

    // ------------------------------------------------------------ SRT -> tx3g Samples

    private fun parseSrtCues(rawSrt: String): List<SubtitleCue> {
        val cleaned = rawSrt.removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .trim()
        if (cleaned.isEmpty()) return emptyList()

        val blocks = cleaned.split(Regex("\n{2,}"))
        val parsed = ArrayList<SubtitleCue>()
        for (block in blocks) {
            val lines = block.trim().lines()
            val timeIdx = lines.indexOfFirst { it.contains("-->") }
            if (timeIdx < 0) continue
            val m = SRT_RANGE_PATTERN.matcher(lines[timeIdx])
            if (!m.find()) continue
            val startMs = toMs(m.group(1), m.group(2), m.group(3), m.group(4))
            val endMs = toMs(m.group(5), m.group(6), m.group(7), m.group(8))
            if (endMs <= startMs) continue
            val rawText = lines.drop(timeIdx + 1)
                .joinToString("\n") { it.trim() }
                .replace(Regex("<[^>]+>"), "")
                .replace(Regex("\\{\\\\[^}]+\\}"), "")
                .trim()
            if (rawText.isEmpty()) continue
            parsed.add(SubtitleCue(startMs, endMs, rawText))
        }
        if (parsed.isEmpty()) return emptyList()

        val sorted = parsed.sortedWith(compareBy<SubtitleCue> { it.startMs }.thenBy { it.endMs })
        val normalized = ArrayList<SubtitleCue>(sorted.size)
        for (cue in sorted) {
            if (normalized.isNotEmpty()) {
                val prev = normalized.last()
                if (cue.startMs < prev.endMs) {
                    if (cue.startMs > prev.startMs) {
                        normalized[normalized.lastIndex] = prev.copy(endMs = cue.startMs)
                    } else {
                        continue // overlapping identical start timestamp
                    }
                }
            }
            if (cue.endMs > cue.startMs) {
                normalized.add(cue)
            }
        }
        return normalized
    }

    private fun toMs(h: String?, m: String?, s: String?, ms: String?): Long {
        val hh = h?.toLongOrNull() ?: 0L
        val mm = m?.toLongOrNull() ?: 0L
        val ss = s?.toLongOrNull() ?: 0L
        val rawMs = (ms ?: "0").padEnd(3, '0').take(3).toLongOrNull() ?: 0L
        return ((hh * 3600L) + (mm * 60L) + ss) * 1000L + rawMs
    }

    private fun buildTx3gSamples(cues: List<SubtitleCue>, movieDurationMs: Long): List<Tx3gSample> {
        val out = ArrayList<Tx3gSample>(cues.size * 2 + 1)
        val empty = byteArrayOf(0, 0)
        var cursor = 0L

        for (cue in cues) {
            if (cue.startMs > cursor) {
                out.add(Tx3gSample((cue.startMs - cursor).coerceAtLeast(1L), empty))
                cursor = cue.startMs
            }
            val start = maxOf(cue.startMs, cursor)
            val dur = (cue.endMs - start).coerceAtLeast(1L)
            out.add(Tx3gSample(dur, encodeTx3gText(cue.text)))
            cursor = start + dur
        }
        if (movieDurationMs > cursor) {
            out.add(Tx3gSample(movieDurationMs - cursor, empty))
        }
        return out
    }

    private fun encodeTx3gText(text: String): ByteArray {
        var bytes = text.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size > 65535) {
            bytes = bytes.copyOf(65535)
        }
        val out = ByteArray(2 + bytes.size)
        out[0] = ((bytes.size ushr 8) and 0xFF).toByte()
        out[1] = (bytes.size and 0xFF).toByte()
        System.arraycopy(bytes, 0, out, 2, bytes.size)
        return out
    }

    private fun concatSamples(samples: List<Tx3gSample>): ByteArray {
        val total = samples.sumOf { it.bytes.size }
        val baos = ByteArrayOutputStream(total)
        for (s in samples) {
            baos.write(s.bytes)
        }
        return baos.toByteArray()
    }

    // ------------------------------------------------------------ MP4 Box Reading / Patching

    private fun readTopLevelBoxes(file: File): List<TopBox> {
        val boxes = ArrayList<TopBox>()
        val len = file.length()
        RandomAccessFile(file, "r").use { raf ->
            var offset = 0L
            val hdr = ByteArray(16)
            while (offset + 8L <= len) {
                raf.seek(offset)
                raf.readFully(hdr, 0, 8)
                val size32 = readUInt32(hdr, 0)
                val type = String(hdr, 4, 4, StandardCharsets.ISO_8859_1)
                val (size, headerSize) = when (size32) {
                    0L -> (len - offset) to 8
                    1L -> {
                        if (offset + 16L > len) return boxes
                        raf.readFully(hdr, 8, 8)
                        readInt64(hdr, 8) to 16
                    }
                    else -> size32 to 8
                }
                if (size < headerSize.toLong() || offset + size > len) break
                boxes.add(TopBox(type, offset, size, headerSize))
                offset += size
            }
        }
        return boxes
    }

    private fun inspectMoov(payload: ByteArray): MoovInfo? {
        var timescale = 1000L
        var duration = 0L
        var nextTrackId = 1L
        var maxExistingTrackId = 0L
        var videoWidth = 1280
        var videoHeight = 720
        var sawMvhd = false

        forEachChildBox(payload, 0, payload.size) { type, off, size, hdr ->
            val pOff = off + hdr
            val pLen = size - hdr
            when (type) {
                "mvhd" -> {
                    if (pLen >= 100) {
                        val version = payload[pOff].toInt() and 0xFF
                        if (version == 0) {
                            timescale = readUInt32(payload, pOff + 12).coerceAtLeast(1L)
                            duration = readUInt32(payload, pOff + 16)
                            nextTrackId = readUInt32(payload, pOff + 96)
                            sawMvhd = true
                        } else if (version == 1 && pLen >= 112) {
                            timescale = readUInt32(payload, pOff + 20).coerceAtLeast(1L)
                            duration = readInt64(payload, pOff + 24).coerceAtLeast(0L)
                            nextTrackId = readUInt32(payload, pOff + 108)
                            sawMvhd = true
                        }
                    }
                }
                "trak" -> {
                    forEachChildBox(payload, pOff, pLen) { cType, cOff, cSize, cHdr ->
                        if (cType == "tkhd") {
                            val tOff = cOff + cHdr
                            val tLen = cSize - cHdr
                            if (tLen >= 84) {
                                val version = payload[tOff].toInt() and 0xFF
                                val tid = if (version == 0) readUInt32(payload, tOff + 12) else if (tLen >= 96) readUInt32(payload, tOff + 20) else 0L
                                val wRaw = if (version == 0) readUInt32(payload, tOff + 76) else if (tLen >= 96) readUInt32(payload, tOff + 88) else 0L
                                val hRaw = if (version == 0) readUInt32(payload, tOff + 80) else if (tLen >= 96) readUInt32(payload, tOff + 92) else 0L
                                if (tid > maxExistingTrackId) maxExistingTrackId = tid
                                val w = (wRaw ushr 16).toInt()
                                val h = (hRaw ushr 16).toInt()
                                if (w > 0 && h > 0) {
                                    videoWidth = w
                                    videoHeight = h
                                }
                            }
                        }
                    }
                }
            }
        }
        if (!sawMvhd) return null
        val movieDurMs = ((duration.toDouble() * 1000.0) / timescale.toDouble()).toLong().coerceAtLeast(0L)
        val safeNextId = maxOf(nextTrackId, maxExistingTrackId + 1L, 1L)
        return MoovInfo(
            timescale = timescale,
            duration = duration,
            movieDurationMs = movieDurMs,
            nextTrackId = safeNextId,
            videoWidthPx = videoWidth,
            videoHeightPx = videoHeight
        )
    }

    private fun rebuildMoov(
        oldMoovPayload: ByteArray,
        newTrackId: Long,
        newTrackBox: ByteArray,
        chunkShiftBytes: Long
    ): ByteArray? {
        val baos = ByteArrayOutputStream(oldMoovPayload.size + newTrackBox.size + 64)
        var ok = true
        forEachChildBox(oldMoovPayload, 0, oldMoovPayload.size) { type, off, size, hdr ->
            if (!ok) return@forEachChildBox
            when (type) {
                "mvhd" -> {
                    val patched = oldMoovPayload.copyOfRange(off, off + size)
                    val pOff = hdr
                    val version = patched[pOff].toInt() and 0xFF
                    val nextIdPos = if (version == 0) pOff + 96 else pOff + 108
                    if (nextIdPos + 4 <= patched.size) {
                        writeUInt32(patched, nextIdPos, newTrackId + 1L)
                    }
                    baos.write(patched)
                }
                "trak" -> {
                    if (chunkShiftBytes == 0L) {
                        baos.write(oldMoovPayload, off, size)
                    } else {
                        val rebuilt = rebuildBoxShiftingChunkOffsets(
                            src = oldMoovPayload,
                            boxOffset = off,
                            boxSize = size,
                            headerSize = hdr,
                            type = type,
                            shift = chunkShiftBytes
                        )
                        if (rebuilt == null) ok = false else baos.write(rebuilt)
                    }
                }
                else -> {
                    baos.write(oldMoovPayload, off, size)
                }
            }
        }
        if (!ok) return null
        baos.write(newTrackBox)
        return box("moov", baos.toByteArray())
    }

    private fun rebuildBoxShiftingChunkOffsets(
        src: ByteArray,
        boxOffset: Int,
        boxSize: Int,
        headerSize: Int,
        type: String,
        shift: Long
    ): ByteArray? {
        val pOff = boxOffset + headerSize
        val pLen = boxSize - headerSize
        return when (type) {
            "trak", "mdia", "minf", "stbl" -> {
                val out = ByteArrayOutputStream(boxSize + 32)
                var ok = true
                forEachChildBox(src, pOff, pLen) { cType, cOff, cSize, cHdr ->
                    if (!ok) return@forEachChildBox
                    val child = rebuildBoxShiftingChunkOffsets(src, cOff, cSize, cHdr, cType, shift)
                    if (child == null) ok = false else out.write(child)
                }
                if (!ok) null else box(type, out.toByteArray())
            }
            "stco" -> {
                if (pLen < 8) return null
                val count = readUInt32(src, pOff + 4).toInt()
                if (pLen < 8 + count * 4) return null
                var needsCo64 = false
                val shifted = LongArray(count)
                for (i in 0 until count) {
                    val v = readUInt32(src, pOff + 8 + i * 4) + shift
                    if (v < 0L) return null
                    if (v > 0xFFFFFFFFL) needsCo64 = true
                    shifted[i] = v
                }
                if (needsCo64) {
                    val baos = ByteArrayOutputStream(8 + count * 8)
                    val dos = DataOutputStream(baos)
                    dos.writeInt(count)
                    for (v in shifted) dos.writeLong(v)
                    fullBox("co64", 0, 0, baos.toByteArray())
                } else {
                    val baos = ByteArrayOutputStream(4 + count * 4)
                    val dos = DataOutputStream(baos)
                    dos.writeInt(count)
                    for (v in shifted) dos.writeInt(v.toInt())
                    fullBox("stco", 0, 0, baos.toByteArray())
                }
            }
            "co64" -> {
                if (pLen < 8) return null
                val count = readUInt32(src, pOff + 4).toInt()
                if (pLen < 8 + count * 8) return null
                val baos = ByteArrayOutputStream(4 + count * 8)
                val dos = DataOutputStream(baos)
                dos.writeInt(count)
                for (i in 0 until count) {
                    val v = readInt64(src, pOff + 8 + i * 8) + shift
                    if (v < 0L) return null
                    dos.writeLong(v)
                }
                fullBox("co64", 0, 0, baos.toByteArray())
            }
            else -> src.copyOfRange(boxOffset, boxOffset + boxSize)
        }
    }

    // ------------------------------------------------------------ Build tx3g Subtitle Track

    private fun buildTx3gTrack(
        trackId: Long,
        movieTimescale: Long,
        movieDuration: Long,
        videoWidthPx: Int,
        videoHeightPx: Int,
        isoLang: String,
        samples: List<Tx3gSample>,
        chunkOffset64: Long
    ): ByteArray {
        val subHeightPx = (videoHeightPx * 0.15f).toInt().coerceIn(48, 240)
        val totalSubDurationMs = samples.sumOf { it.durationMs }

        // tkhd (version 0, flags = 3: enabled + in_movie)
        val tkhdPayload = ByteArrayOutputStream(80).let { b ->
            val d = DataOutputStream(b)
            d.writeInt(0) // creation_time
            d.writeInt(0) // modification_time
            d.writeInt(trackId.toInt())
            d.writeInt(0) // reserved
            d.writeInt(movieDuration.coerceAtMost(0xFFFFFFFFL).toInt())
            d.writeInt(0); d.writeInt(0) // reserved[2]
            d.writeShort(-1) // layer (above video)
            d.writeShort(2)  // alternate_group (subtitles)
            d.writeShort(0)  // volume
            d.writeShort(0)  // reserved
            // identity matrix (36 bytes)
            d.writeInt(0x00010000); d.writeInt(0); d.writeInt(0)
            d.writeInt(0); d.writeInt(0x00010000); d.writeInt(0)
            d.writeInt(0); d.writeInt(0); d.writeInt(0x40000000)
            d.writeInt(videoWidthPx shl 16)
            d.writeInt(subHeightPx shl 16)
            b.toByteArray()
        }
        val tkhd = fullBox("tkhd", 0, 3, tkhdPayload)

        // edts -> elst
        val elstPayload = ByteArrayOutputStream(16).let { b ->
            val d = DataOutputStream(b)
            d.writeInt(1) // entry_count
            d.writeInt(movieDuration.coerceAtMost(0xFFFFFFFFL).toInt())
            d.writeInt(0) // media_time
            d.writeShort(1) // media_rate_integer
            d.writeShort(0) // media_rate_fraction
            b.toByteArray()
        }
        val edts = box("edts", fullBox("elst", 0, 0, elstPayload))

        // mdhd (version 0, timescale = 1000 ms)
        val mdhdPayload = ByteArrayOutputStream(20).let { b ->
            val d = DataOutputStream(b)
            d.writeInt(0) // creation_time
            d.writeInt(0) // modification_time
            d.writeInt(SUB_TIMESCALE.toInt())
            d.writeInt(totalSubDurationMs.coerceAtMost(0xFFFFFFFFL).toInt())
            d.writeShort(packIsoLang(isoLang))
            d.writeShort(0) // pre_defined
            b.toByteArray()
        }
        val mdhd = fullBox("mdhd", 0, 0, mdhdPayload)

        // hdlr (handler_type = 'sbtl')
        val hdlrPayload = ByteArrayOutputStream(40).let { b ->
            val d = DataOutputStream(b)
            d.writeInt(0) // pre_defined
            d.write("sbtl".toByteArray(StandardCharsets.ISO_8859_1))
            d.writeInt(0); d.writeInt(0); d.writeInt(0) // reserved[3]
            d.write("SubtitleHandler\u0000".toByteArray(StandardCharsets.UTF_8))
            b.toByteArray()
        }
        val hdlr = fullBox("hdlr", 0, 0, hdlrPayload)

        // nmhd
        val nmhd = fullBox("nmhd", 0, 0, ByteArray(0))

        // dinf -> dref -> url (flags=1 self-contained)
        val urlBox = fullBox("url ", 0, 1, ByteArray(0))
        val drefPayload = ByteArrayOutputStream(16).let { b ->
            val d = DataOutputStream(b)
            d.writeInt(1)
            d.write(urlBox)
            b.toByteArray()
        }
        val dinf = box("dinf", fullBox("dref", 0, 0, drefPayload))

        // stsd -> tx3g (3GPP TS 26.245 §5.16 TextSampleEntry)
        val fontName = "Sans-Serif".toByteArray(StandardCharsets.UTF_8)
        val ftabPayload = ByteArrayOutputStream(16).let { b ->
            val d = DataOutputStream(b)
            d.writeShort(1) // entry_count
            d.writeShort(1) // font_ID
            d.writeByte(fontName.size)
            d.write(fontName)
            b.toByteArray()
        }
        val ftab = box("ftab", ftabPayload)
        val tx3gPayload = ByteArrayOutputStream(64).let { b ->
            val d = DataOutputStream(b)
            d.write(ByteArray(6)) // reserved
            d.writeShort(1) // data_reference_index
            d.writeInt(0) // displayFlags
            d.writeByte(1) // horizontalJustification (center)
            d.writeByte(-1) // verticalJustification (bottom)
            d.write(byteArrayOf(0, 0, 0, 0)) // background color RGBA (transparent)
            // defaultTextBox: top, left, bottom, right
            d.writeShort(0); d.writeShort(0)
            d.writeShort(subHeightPx.coerceAtMost(Short.MAX_VALUE.toInt()))
            d.writeShort(videoWidthPx.coerceAtMost(Short.MAX_VALUE.toInt()))
            // defaultStyle (StyleRecord)
            d.writeShort(0) // startChar
            d.writeShort(0) // endChar
            d.writeShort(1) // font-ID
            d.writeByte(0)  // face-style-flags
            d.writeByte(18) // font-size
            d.write(byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())) // white opaque
            d.write(ftab)
            b.toByteArray()
        }
        val tx3g = box("tx3g", tx3gPayload)
        val stsdPayload = ByteArrayOutputStream(tx3g.size + 4).let { b ->
            val d = DataOutputStream(b)
            d.writeInt(1) // entry_count
            d.write(tx3g)
            b.toByteArray()
        }
        val stsd = fullBox("stsd", 0, 0, stsdPayload)

        // stts (run-length encoded sample durations)
        val sttsRuns = ArrayList<Pair<Int, Int>>()
        for (s in samples) {
            val delta = s.durationMs.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
            if (sttsRuns.isNotEmpty() && sttsRuns.last().second == delta) {
                val last = sttsRuns.last()
                sttsRuns[sttsRuns.lastIndex] = (last.first + 1) to delta
            } else {
                sttsRuns.add(1 to delta)
            }
        }
        val sttsPayload = ByteArrayOutputStream(4 + sttsRuns.size * 8).let { b ->
            val d = DataOutputStream(b)
            d.writeInt(sttsRuns.size)
            for ((count, delta) in sttsRuns) {
                d.writeInt(count)
                d.writeInt(delta)
            }
            b.toByteArray()
        }
        val stts = fullBox("stts", 0, 0, sttsPayload)

        // stsc (all samples in one contiguous chunk)
        val stscPayload = ByteArrayOutputStream(16).let { b ->
            val d = DataOutputStream(b)
            d.writeInt(1) // entry_count
            d.writeInt(1) // first_chunk
            d.writeInt(samples.size) // samples_per_chunk
            d.writeInt(1) // sample_description_index
            b.toByteArray()
        }
        val stsc = fullBox("stsc", 0, 0, stscPayload)

        // stsz
        val stszPayload = ByteArrayOutputStream(8 + samples.size * 4).let { b ->
            val d = DataOutputStream(b)
            d.writeInt(0) // sample_size = 0 (variable)
            d.writeInt(samples.size)
            for (s in samples) {
                d.writeInt(s.bytes.size)
            }
            b.toByteArray()
        }
        val stsz = fullBox("stsz", 0, 0, stszPayload)

        // co64 (safe for files > 4 GB)
        val co64Payload = ByteArrayOutputStream(12).let { b ->
            val d = DataOutputStream(b)
            d.writeInt(1)
            d.writeLong(chunkOffset64)
            b.toByteArray()
        }
        val co64 = fullBox("co64", 0, 0, co64Payload)

        val stbl = box("stbl", concatBytes(stsd, stts, stsc, stsz, co64))
        val minf = box("minf", concatBytes(nmhd, dinf, stbl))
        val mdia = box("mdia", concatBytes(mdhd, hdlr, minf))
        return box("trak", concatBytes(tkhd, edts, mdia))
    }

    // ------------------------------------------------------------ Binary Helpers

    private fun toIso6392(rawCode: String): String {
        val code = rawCode.lowercase(Locale.US).substringBefore('-').substringBefore('_').trim()
        if (code.length == 3 && code.all { it in 'a'..'z' }) return code
        return ISO_639_2_MAP[code] ?: "und"
    }

    private fun packIsoLang(iso3: String): Int {
        val s = if (iso3.length == 3) iso3.lowercase(Locale.US) else "und"
        val c0 = (s[0].code - 0x60).coerceIn(1, 26)
        val c1 = (s[1].code - 0x60).coerceIn(1, 26)
        val c2 = (s[2].code - 0x60).coerceIn(1, 26)
        return (c0 shl 10) or (c1 shl 5) or c2
    }

    private fun forEachChildBox(
        buf: ByteArray,
        start: Int,
        length: Int,
        action: (type: String, offset: Int, size: Int, headerSize: Int) -> Unit
    ) {
        val end = start + length
        var pos = start
        while (pos + 8 <= end) {
            val size32 = readUInt32(buf, pos)
            val type = String(buf, pos + 4, 4, StandardCharsets.ISO_8859_1)
            val (sizeLong, hdr) = when (size32) {
                0L -> (end - pos).toLong() to 8
                1L -> {
                    if (pos + 16 > end) return
                    readInt64(buf, pos + 8) to 16
                }
                else -> size32 to 8
            }
            if (sizeLong < hdr.toLong() || pos + sizeLong > end) return
            val sz = sizeLong.toInt()
            action(type, pos, sz, hdr)
            pos += sz
        }
    }

    private fun box(type: String, payload: ByteArray): ByteArray {
        val out = ByteArray(8 + payload.size)
        writeUInt32(out, 0, out.size.toLong())
        val t = type.toByteArray(StandardCharsets.ISO_8859_1)
        System.arraycopy(t, 0, out, 4, 4)
        System.arraycopy(payload, 0, out, 8, payload.size)
        return out
    }

    private fun fullBox(type: String, version: Int, flags: Int, payload: ByteArray): ByteArray {
        val full = ByteArray(4 + payload.size)
        full[0] = (version and 0xFF).toByte()
        full[1] = ((flags ushr 16) and 0xFF).toByte()
        full[2] = ((flags ushr 8) and 0xFF).toByte()
        full[3] = (flags and 0xFF).toByte()
        System.arraycopy(payload, 0, full, 4, payload.size)
        return box(type, full)
    }

    private fun concatBytes(vararg arrays: ByteArray): ByteArray {
        val total = arrays.sumOf { it.size }
        val out = ByteArray(total)
        var pos = 0
        for (a in arrays) {
            System.arraycopy(a, 0, out, pos, a.size)
            pos += a.size
        }
        return out
    }

    private fun readUInt32(b: ByteArray, off: Int): Long =
        ((b[off].toLong() and 0xFF) shl 24) or
            ((b[off + 1].toLong() and 0xFF) shl 16) or
            ((b[off + 2].toLong() and 0xFF) shl 8) or
            (b[off + 3].toLong() and 0xFF)

    private fun writeUInt32(b: ByteArray, off: Int, value: Long) {
        b[off] = ((value ushr 24) and 0xFF).toByte()
        b[off + 1] = ((value ushr 16) and 0xFF).toByte()
        b[off + 2] = ((value ushr 8) and 0xFF).toByte()
        b[off + 3] = (value and 0xFF).toByte()
    }

    private fun readInt64(b: ByteArray, off: Int): Long {
        var r = 0L
        for (i in 0 until 8) {
            r = (r shl 8) or (b[off + i].toLong() and 0xFF)
        }
        return r
    }

    private fun copyRange(src: RandomAccessFile, start: Long, length: Long, dst: FileOutputStream) {
        val buf = ByteArray(131072)
        src.seek(start)
        var remaining = length
        while (remaining > 0L) {
            val toRead = remaining.coerceAtMost(buf.size.toLong()).toInt()
            val read = src.read(buf, 0, toRead)
            if (read <= 0) break
            dst.write(buf, 0, read)
            remaining -= read
        }
    }
}
