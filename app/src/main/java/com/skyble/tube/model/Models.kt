package com.skyble.tube.model

import androidx.compose.runtime.Immutable

enum class MediaSource(val displayName: String) {
    YOUTUBE("YouTube"),
    FACEBOOK("Facebook"),
    INSTAGRAM("Instagram"),
    TIKTOK("TikTok"),
    TWITTER("X / Twitter"),
    WEB("Web")
}

@Immutable
data class StreamOption(
    val url: String,
    val quality: String,
    val sizeText: String = "",
    val audioUrl: String = "",
    val isAudioOnly: Boolean = false,
    val needsAudioExtraction: Boolean = false,
    val targetAudioBitrate: Int = 0,
    val isWebM: Boolean = false,
    val extension: String = "mp4"
) {
    val isMuxed: Boolean get() = !isAudioOnly && audioUrl.isNotEmpty()
}

@Immutable
data class ResolutionResult(
    val title: String,
    val options: List<StreamOption>,
    val author: String = "",
    val thumbnailUrl: String = "",
    val durationSeconds: Long = 0L,
    val source: MediaSource = MediaSource.YOUTUBE,
    val videoId: String = "",
    val pageUrl: String = ""
)

@Immutable
data class SearchVideoItem(
    val videoId: String,
    val url: String,
    val title: String,
    val channelName: String,
    val thumbnailUrl: String,
    val durationSeconds: Long,
    val viewCount: Long
)

@Immutable
data class PlayerQualityOption(
    val label: String,
    val videoUrl: String,
    val audioUrl: String = ""
)

@Immutable
data class PlayerMediaItem(
    val uri: String,
    val audioUri: String = "",
    val title: String,
    val subtitle: String = "",
    val thumbnailUrl: String = "",
    val isAudio: Boolean = false,
    val bitrateLabel: String = "",
    val qualityOptions: List<PlayerQualityOption> = emptyList(),
    val currentQualityLabel: String = ""
)

@Immutable
data class DownloadJob(
    val id: String = "",
    val title: String = "",
    val quality: String = "",
    val name: String = "",
    val state: String = STATE_QUEUED,
    val videoId: String = "",
    val videoUrl: String = "",
    val audioUrl: String = "",
    val dmId: Long = 0L,
    val uri: String = "",
    val done: Long = 0L,
    val total: Long = 0L,
    val progressPercent: Int = -1,
    val attempt: Int = 0,
    val created: Long = 0L,
    val finished: Long = 0L,
    val message: String = "",
    val thumbnailUrl: String = "",
    val isAudio: Boolean = false,
    val mimeType: String = "video/mp4",
    val speedText: String = "",
    val threadCount: Int = 4,
    val sourceLabel: String = "",
    val needsAudioExtraction: Boolean = false,
    val targetAudioBitrate: Int = 0,
    val isWebM: Boolean = false
) {
    companion object {
        const val STATE_QUEUED = "queued"
        const val STATE_RUNNING = "running"
        const val STATE_DONE = "done"
        const val STATE_FAILED = "failed"
        const val STATE_CANCELLED = "cancelled"
    }
}
