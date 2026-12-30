package com.skyble.tube.player

import android.content.Context
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import com.skyble.tube.data.DecoderMode
import java.util.Locale

/**
 * Builds Media3 renderers with real HW / SW (software) / AUTO decoding modes and
 * resilient codec fallback compatible with Android 5 (API 21)+.
 */
@OptIn(UnstableApi::class)
object DecoderFactory {

    fun isSoftwareCodecName(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        return lower.startsWith("omx.google.") ||
            lower.startsWith("c2.android.") ||
            lower.startsWith("c2.google.") ||
            lower.startsWith("omx.sec.avc.sw.") ||
            lower.startsWith("omx.sec.hevc.sw.") ||
            lower.startsWith("omx.ffmpeg.") ||
            lower.startsWith("c2.ffmpeg.") ||
            lower.contains(".sw.") ||
            lower.contains(".software.")
    }

    private fun isSoftware(info: MediaCodecInfo): Boolean {
        if (Build.VERSION.SDK_INT >= 29) {
            // softwareOnly flag is the authoritative API 29+ indicator
            if (info.softwareOnly) return true
            if (info.hardwareAccelerated) return false
        }
        return isSoftwareCodecName(info.name)
    }

    fun buildRenderersFactory(context: Context, mode: DecoderMode): DefaultRenderersFactory {
        val selector = when (mode) {
            DecoderMode.AUTO -> MediaCodecSelector.DEFAULT
            DecoderMode.HW -> MediaCodecSelector { mimeType, requiresSecure, requiresTunneling ->
                val all = MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, requiresSecure, requiresTunneling)
                val hw = all.filter { !isSoftware(it) }
                val sw = all.filter { isSoftware(it) }
                if (hw.isNotEmpty()) hw + sw else all
            }
            DecoderMode.SW -> MediaCodecSelector { mimeType, requiresSecure, requiresTunneling ->
                val all = MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, requiresSecure, requiresTunneling)
                val sw = all.filter { isSoftware(it) }
                val hw = all.filter { !isSoftware(it) }
                if (sw.isNotEmpty()) sw + hw else all
            }
        }

        return DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setMediaCodecSelector(selector)
    }
}
