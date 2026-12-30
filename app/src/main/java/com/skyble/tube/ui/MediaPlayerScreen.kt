package com.skyble.tube.ui

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Typeface
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Rational
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import coil3.compose.AsyncImage
import com.skyble.tube.R
import com.skyble.tube.data.DecoderMode
import com.skyble.tube.data.SubtitleHelper
import com.skyble.tube.model.PlayerMediaItem
import com.skyble.tube.player.CryndalHttpDataSource
import com.skyble.tube.player.DecoderFactory
import com.skyble.tube.ui.theme.SkybleColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs

private enum class PlayerRotationMode {
    AUTO,
    LANDSCAPE,
    PORTRAIT
}

@OptIn(UnstableApi::class)
@Composable
fun MediaPlayerOverlay(
    playlist: List<PlayerMediaItem>,
    initialIndex: Int,
    decoderMode: DecoderMode = DecoderMode.AUTO,
    subtitleTextScale: Float = 1.0f,
    subtitleBackground: Boolean = true,
    onChangeDecoderMode: (DecoderMode) -> Unit = {},
    onChangeSubtitleTextScale: (Float) -> Unit = {},
    onToggleSubtitleBackground: (Boolean) -> Unit = {},
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val configuration = LocalConfiguration.current
    val coroutineScope = rememberCoroutineScope()
    val isCurrentlyLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val isInPipMode = Build.VERSION.SDK_INT >= 26 && activity?.isInPictureInPictureMode == true
    val audioManager = remember {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    var currentIndex by remember(playlist, initialIndex) {
        mutableIntStateOf(initialIndex.coerceIn(0, (playlist.size - 1).coerceAtLeast(0)))
    }
    val currentItem = playlist.getOrNull(currentIndex) ?: return

    var audioStudioMode by remember(currentItem.uri) { mutableStateOf(currentItem.isAudio) }
    var isFullscreen by remember { mutableStateOf(!currentItem.isAudio) }
    var rotationMode by remember { mutableStateOf(PlayerRotationMode.AUTO) }
    var isLocked by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var resizeMode by remember { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var repeatMode by remember { mutableIntStateOf(Player.REPEAT_MODE_OFF) }
    var shuffleEnabled by remember { mutableStateOf(false) }
    var isMuted by remember { mutableStateOf(false) }
    var showRemainingTime by remember { mutableStateOf(false) }

    // HW / SW Decoder state
    var activeDecoderMode by remember(decoderMode) { mutableStateOf(decoderMode) }
    var activeCodecName by remember(activeDecoderMode) { mutableStateOf("") }
    var activeCodecIsSoftware by remember(activeDecoderMode) { mutableStateOf(activeDecoderMode == DecoderMode.SW) }
    var autoSwFallbackDone by remember(currentItem.uri) { mutableStateOf(false) }

    // Subtitle appearance state
    var localSubtitleScale by remember(subtitleTextScale) { mutableFloatStateOf(subtitleTextScale) }
    var localSubtitleBg by remember(subtitleBackground) { mutableStateOf(subtitleBackground) }

    // Quality switching & auto-fallback state
    var selectedQualityIndex by remember(currentItem.uri) {
        val idx = currentItem.qualityOptions.indexOfFirst { it.label == currentItem.currentQualityLabel }
        mutableIntStateOf(idx.coerceAtLeast(0))
    }
    var pendingResumePosition by remember { mutableLongStateOf(0L) }
    var autoFallbackCount by remember(currentItem.uri) { mutableIntStateOf(0) }
    var reloadNonce by remember { mutableIntStateOf(0) }

    // Sleep timer state
    var sleepTimerMinutes by remember { mutableIntStateOf(0) }
    var sleepRemainingSec by remember { mutableLongStateOf(0L) }

    // A-B Repeat Loop state
    var loopPointA by remember(currentItem.uri) { mutableLongStateOf(-1L) }
    var loopPointB by remember(currentItem.uri) { mutableLongStateOf(-1L) }

    // Track & External Audio / Subtitle state
    var currentTracks by remember { mutableStateOf(Tracks.EMPTY) }
    var externalAudioUri by remember(currentItem.uri) { mutableStateOf<Uri?>(null) }
    var externalAudioName by remember(currentItem.uri) { mutableStateOf<String?>(null) }
    var externalSubtitleUri by remember(currentItem.uri) { mutableStateOf<Uri?>(null) }
    var externalSubtitleName by remember(currentItem.uri) { mutableStateOf<String?>(null) }
    var externalSubtitleMime by remember(currentItem.uri) { mutableStateOf(MimeTypes.APPLICATION_SUBRIP) }
    var activeStreamSubtitleUrl by remember(currentItem.uri) { mutableStateOf<String?>(null) }
    var isLoadingRemoteSub by remember(currentItem.uri) { mutableStateOf(false) }
    var subtitlesExplicitlyOff by remember(currentItem.uri) { mutableStateOf(false) }
    var userTouchedSubtitle by remember(currentItem.uri) { mutableStateOf(false) }

    // Playback telemetry state
    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var playbackEnded by remember { mutableStateOf(false) }
    var playerErrorMsg by remember(currentItem.uri) { mutableStateOf<String?>(null) }
    var currentPosition by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var userSeeking by remember { mutableStateOf(false) }
    var seekSliderPos by remember { mutableFloatStateOf(0f) }

    // HUD & Gesture state
    var hudMessage by remember { mutableStateOf<String?>(null) }
    var hudLevel by remember { mutableFloatStateOf(-1f) }
    var lastSeekDir by remember { mutableIntStateOf(0) }
    var cumulativeSeekSec by remember { mutableIntStateOf(0) }
    var lastSeekTimestampMs by remember { mutableLongStateOf(0L) }

    // Menus & Sheets
    var showSpeedMenu by remember { mutableStateOf(false) }
    var showSleepMenu by remember { mutableStateOf(false) }
    var showAudioTrackSheet by remember { mutableStateOf(false) }
    var showSubtitleSheet by remember { mutableStateOf(false) }
    var showQualitySheet by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showDecoderSheet by remember { mutableStateOf(false) }

    val mediaDataSourceFactory = remember(context) {
        DefaultDataSource.Factory(context, CryndalHttpDataSource.Factory())
    }
    val mediaSourceFactory = remember(mediaDataSourceFactory) {
        DefaultMediaSourceFactory(mediaDataSourceFactory)
    }

    val exoPlayer = remember(mediaSourceFactory, activeDecoderMode) {
        val currentSpeed = playbackSpeed
        val currentRepeat = repeatMode
        val currentMuted = isMuted
        val renderersFactory = DecoderFactory.buildRenderersFactory(context, activeDecoderMode)
        ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
            .build().apply {
                playWhenReady = true
                repeatMode = currentRepeat
                volume = if (currentMuted) 0f else 1f
                setPlaybackSpeed(currentSpeed)
            }
    }

    fun switchDecoderMode(next: DecoderMode, autoFallback: Boolean = false) {
        if (next == activeDecoderMode) return
        val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
        if (pos > 0L) pendingResumePosition = pos
        activeDecoderMode = next
        if (!autoFallback) {
            onChangeDecoderMode(next)
            hudMessage = "Decoder: ${next.shortLabel}"
        } else {
            hudMessage = "Switched to SW decoder"
        }
        hudLevel = -1f
    }

    val activeQualityOpt = currentItem.qualityOptions.getOrNull(selectedQualityIndex)
    val effectiveVideoUri = activeQualityOpt?.videoUrl ?: currentItem.uri
    val effectiveAudioUri = activeQualityOpt?.audioUrl ?: currentItem.audioUri
    val activeQualityLabel = activeQualityOpt?.label ?: currentItem.currentQualityLabel

    // External Audio File Picker
    val pickExternalAudioLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            pendingResumePosition = exoPlayer.currentPosition.coerceAtLeast(0L)
            externalAudioUri = uri
            externalAudioName = queryDisplayName(context, uri, "External Audio")
            hudMessage = "Loaded External Audio"
            hudLevel = -1f
        }
    }

    // External Subtitle File Picker (caches to clean UTF-8 .srt / .ass for guaranteed rendering)
    val pickExternalSubtitleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val rawName = queryDisplayName(context, uri, "Subtitle.srt")
            userTouchedSubtitle = true
            isLoadingRemoteSub = true
            coroutineScope.launch {
                val cached = withContext(Dispatchers.IO) {
                    SubtitleHelper.cacheLocalSubtitleForPlayer(context, uri, rawName)
                }
                isLoadingRemoteSub = false
                if (cached != null) {
                    pendingResumePosition = exoPlayer.currentPosition.coerceAtLeast(0L)
                    externalSubtitleUri = cached.first
                    externalSubtitleMime = cached.second
                    externalSubtitleName = rawName
                    activeStreamSubtitleUrl = null
                    subtitlesExplicitlyOff = false
                    hudMessage = "Subtitle loaded"
                } else {
                    hudMessage = "Unsupported subtitle file"
                }
                hudLevel = -1f
            }
        }
    }

    // Auto-discover sidecar or saved subtitle for downloaded & local videos
    LaunchedEffect(currentItem.uri, currentItem.subtitleUri, currentItem.localFileName) {
        if (userTouchedSubtitle) return@LaunchedEffect
        val isHttpStream = currentItem.uri.startsWith("http://", ignoreCase = true) ||
            currentItem.uri.startsWith("https://", ignoreCase = true)
        val savedSub = currentItem.subtitleUri
        val savedSubIsExternalFile = savedSub.isNotEmpty() &&
            !savedSub.endsWith(".mp4", ignoreCase = true) &&
            !savedSub.endsWith(".webm", ignoreCase = true) &&
            !savedSub.endsWith(".mkv", ignoreCase = true)
        if (!savedSubIsExternalFile && isHttpStream) return@LaunchedEffect

        val autoLoaded = withContext(Dispatchers.IO) {
            if (savedSubIsExternalFile) {
                val subUri = Uri.parse(savedSub)
                val name = currentItem.subtitleName.ifEmpty { "Subtitle.srt" }
                val cached = SubtitleHelper.cacheLocalSubtitleForPlayer(context, subUri, name)
                cached?.let { Triple(it.first, it.second, name) }
            } else {
                val found = SubtitleHelper.findSidecarSubtitle(
                    context,
                    Uri.parse(currentItem.uri),
                    currentItem.localFileName.ifEmpty { currentItem.title }
                ) ?: return@withContext null
                val cached = SubtitleHelper.cacheLocalSubtitleForPlayer(context, found.first, found.second)
                cached?.let { Triple(it.first, it.second, found.second) }
            }
        }
        if (autoLoaded != null && !userTouchedSubtitle && externalSubtitleUri == null) {
            pendingResumePosition = exoPlayer.currentPosition.coerceAtLeast(0L)
            externalSubtitleUri = autoLoaded.first
            externalSubtitleMime = autoLoaded.second
            externalSubtitleName = autoLoaded.third
            subtitlesExplicitlyOff = false
        }
    }

    fun seekRelative(seconds: Int) {
        val now = System.currentTimeMillis()
        val dir = if (seconds < 0) -1 else 1
        if (dir == lastSeekDir && (now - lastSeekTimestampMs) <= 1000L) {
            cumulativeSeekSec += seconds
        } else {
            lastSeekDir = dir
            cumulativeSeekSec = seconds
        }
        lastSeekTimestampMs = now
        val dur = exoPlayer.duration.coerceAtLeast(0L)
        val rawTarget = exoPlayer.currentPosition + seconds * 1000L
        val clamped = if (dur > 0L) rawTarget.coerceIn(0L, dur) else rawTarget.coerceAtLeast(0L)
        exoPlayer.seekTo(clamped)
        currentPosition = clamped
        seekSliderPos = if (dur > 0L) (clamped.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f
        hudMessage = if (cumulativeSeekSec > 0) "+${cumulativeSeekSec}s" else "${cumulativeSeekSec}s"
        hudLevel = -1f
    }

    DisposableEffect(exoPlayer) {
        onDispose {
            exoPlayer.release()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (activity != null) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                val lp = activity.window.attributes
                lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                if (Build.VERSION.SDK_INT >= 28) {
                    lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                }
                activity.window.attributes = lp
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // Build and prepare MediaSource (uses native MediaItem subtitle transcoding for Media3 1.8.0+)
    LaunchedEffect(
        exoPlayer,
        effectiveVideoUri,
        effectiveAudioUri,
        externalAudioUri,
        externalSubtitleUri,
        externalSubtitleMime,
        reloadNonce
    ) {
        isBuffering = true
        playbackEnded = false
        playerErrorMsg = null

        val subConfigs = externalSubtitleUri?.let { subUri ->
            listOf(
                MediaItem.SubtitleConfiguration.Builder(subUri)
                    .setMimeType(externalSubtitleMime)
                    .setLanguage("en")
                    .setLabel(externalSubtitleName ?: "Subtitle")
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build()
            )
        } ?: emptyList()

        val baseMediaItem = MediaItem.Builder()
            .setUri(Uri.parse(effectiveVideoUri))
            .setSubtitleConfigurations(subConfigs)
            .build()
        val videoMediaSource = mediaSourceFactory.createMediaSource(baseMediaItem)

        val separateAudioUri = when {
            externalAudioUri != null -> externalAudioUri!!
            effectiveAudioUri.isNotEmpty() -> Uri.parse(effectiveAudioUri)
            else -> null
        }

        val finalSource: MediaSource = if (separateAudioUri == null) {
            videoMediaSource
        } else {
            val audioSource = mediaSourceFactory.createMediaSource(MediaItem.fromUri(separateAudioUri))
            MergingMediaSource(false, false, videoMediaSource, audioSource)
        }

        exoPlayer.setMediaSource(finalSource)
        if (externalSubtitleUri != null && !subtitlesExplicitlyOff) {
            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setSelectUndeterminedTextLanguage(true)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .build()
        }
        if (pendingResumePosition > 0L) {
            exoPlayer.seekTo(pendingResumePosition)
            pendingResumePosition = 0L
        }
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    LaunchedEffect(exoPlayer, playbackSpeed) {
        exoPlayer.setPlaybackSpeed(playbackSpeed)
    }

    LaunchedEffect(exoPlayer, repeatMode) {
        exoPlayer.repeatMode = repeatMode
    }

    LaunchedEffect(exoPlayer, isMuted) {
        exoPlayer.volume = if (isMuted) 0f else 1f
    }

    DisposableEffect(exoPlayer, currentItem.uri, currentItem.qualityOptions, activeDecoderMode, autoSwFallbackDone) {
        val analyticsListener = object : AnalyticsListener {
            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long
            ) {
                activeCodecName = decoderName
                activeCodecIsSoftware = DecoderFactory.isSoftwareCodecName(decoderName)
            }
        }
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onTracksChanged(tracks: Tracks) {
                currentTracks = tracks
                if (externalSubtitleUri != null && !subtitlesExplicitlyOff) {
                    val hasSelectedText = tracks.groups.any { g ->
                        g.type == C.TRACK_TYPE_TEXT && (0 until g.length).any { g.isTrackSelected(it) }
                    }
                    if (!hasSelectedText) {
                        val firstExtGroup = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_TEXT }
                        if (firstExtGroup != null && firstExtGroup.length > 0 && firstExtGroup.isTrackSupported(0)) {
                            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                .setSelectUndeterminedTextLanguage(true)
                                .setOverrideForType(TrackSelectionOverride(firstExtGroup.mediaTrackGroup, 0))
                                .build()
                        }
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                val isDecoderError = error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES
                if (isDecoderError && !autoSwFallbackDone && activeDecoderMode != DecoderMode.SW) {
                    autoSwFallbackDone = true
                    switchDecoderMode(DecoderMode.SW, autoFallback = true)
                    return
                }
                val isSubtitleOrRuntimeError = error.errorCode == PlaybackException.ERROR_CODE_UNSPECIFIED ||
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ||
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED
                if (externalSubtitleUri != null && isSubtitleOrRuntimeError) {
                    val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    if (pos > 0L) pendingResumePosition = pos
                    userTouchedSubtitle = true
                    externalSubtitleUri = null
                    externalSubtitleName = null
                    activeStreamSubtitleUrl = null
                    subtitlesExplicitlyOff = true
                    hudMessage = "Subtitle skipped (unsupported format)"
                    hudLevel = -1f
                    return
                }
                if (currentItem.qualityOptions.size > 1 && autoFallbackCount < currentItem.qualityOptions.lastIndex) {
                    autoFallbackCount++
                    val nextIdx = (selectedQualityIndex + 1) % currentItem.qualityOptions.size
                    selectedQualityIndex = nextIdx
                    hudMessage = "Switching to ${currentItem.qualityOptions[nextIdx].label}…"
                    hudLevel = -1f
                } else {
                    playerErrorMsg = error.localizedMessage ?: "Unable to play this media stream"
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                playbackEnded = playbackState == Player.STATE_ENDED
                if (playbackState == Player.STATE_READY) {
                    playerErrorMsg = null
                }
                if (playbackState == Player.STATE_ENDED && repeatMode == Player.REPEAT_MODE_OFF) {
                    if (currentIndex < playlist.lastIndex) {
                        currentIndex++
                    } else if (shuffleEnabled && playlist.size > 1) {
                        currentIndex = (playlist.indices).random()
                    }
                }
            }
        }
        exoPlayer.addAnalyticsListener(analyticsListener)
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeAnalyticsListener(analyticsListener)
            exoPlayer.removeListener(listener)
        }
    }

    // Position ticker + A-B loop enforcement (skip UI state ticks when controls are hidden)
    LaunchedEffect(exoPlayer, loopPointA, loopPointB, controlsVisible) {
        while (true) {
            if (!userSeeking && (controlsVisible || loopPointA >= 0L)) {
                val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                val dur = exoPlayer.duration.coerceAtLeast(0L)
                if (controlsVisible) {
                    currentPosition = pos
                    duration = dur
                    seekSliderPos = if (dur > 0L) (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f
                }
                if (loopPointA >= 0L && loopPointB > loopPointA + 500L && pos >= loopPointB) {
                    exoPlayer.seekTo(loopPointA)
                }
            }
            delay(300L)
        }
    }

    // Auto-hide controls in video mode
    LaunchedEffect(
        controlsVisible,
        isPlaying,
        audioStudioMode,
        showSpeedMenu,
        showSleepMenu,
        showAudioTrackSheet,
        showSubtitleSheet,
        showQualitySheet,
        showQueueSheet,
        showDecoderSheet
    ) {
        if (controlsVisible && isPlaying && !audioStudioMode &&
            !showSpeedMenu && !showSleepMenu && !showAudioTrackSheet &&
            !showSubtitleSheet && !showQualitySheet && !showQueueSheet && !showDecoderSheet
        ) {
            delay(3800L)
            controlsVisible = false
        }
    }

    // Auto-clear HUD pill
    LaunchedEffect(hudMessage) {
        if (hudMessage != null) {
            delay(1100L)
            hudMessage = null
            hudLevel = -1f
        }
    }

    // Sleep timer countdown
    LaunchedEffect(sleepTimerMinutes) {
        if (sleepTimerMinutes <= 0) {
            sleepRemainingSec = 0L
            return@LaunchedEffect
        }
        sleepRemainingSec = sleepTimerMinutes * 60L
        while (sleepRemainingSec > 0L) {
            delay(1000L)
            sleepRemainingSec--
        }
        exoPlayer.pause()
        sleepTimerMinutes = 0
        hudMessage = "Sleep Timer: Paused"
        hudLevel = -1f
    }

    // Keep screen on only during active video playback, and clear brightness override in Audio mode
    LaunchedEffect(isPlaying, audioStudioMode) {
        if (activity != null) {
            if (isPlaying && !audioStudioMode) {
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            if (audioStudioMode) {
                val lp = activity.window.attributes
                if (lp.screenBrightness != WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) {
                    lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    activity.window.attributes = lp
                }
            }
        }
    }

    // Immersive fullscreen system bars + display cutout + Auto/Manual rotation handling
    LaunchedEffect(isFullscreen, rotationMode, audioStudioMode) {
        if (activity != null) {
            activity.requestedOrientation = if (audioStudioMode) {
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            } else {
                when (rotationMode) {
                    PlayerRotationMode.AUTO -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
                    PlayerRotationMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    PlayerRotationMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }
            }
            if (Build.VERSION.SDK_INT >= 28) {
                val lp = activity.window.attributes
                val targetCutout = if (isFullscreen && !audioStudioMode) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                }
                if (lp.layoutInDisplayCutoutMode != targetCutout) {
                    lp.layoutInDisplayCutoutMode = targetCutout
                    activity.window.attributes = lp
                }
            }
            val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (isFullscreen && !audioStudioMode) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    BackHandler {
        when {
            showAudioTrackSheet -> showAudioTrackSheet = false
            showSubtitleSheet -> showSubtitleSheet = false
            showQualitySheet -> showQualitySheet = false
            showQueueSheet -> showQueueSheet = false
            showDecoderSheet -> showDecoderSheet = false
            else -> onClose()
        }
    }

    val audioTracks = remember(currentTracks) { extractTrackChoices(currentTracks, C.TRACK_TYPE_AUDIO) }
    val subtitleTracks = remember(currentTracks) { extractTrackChoices(currentTracks, C.TRACK_TYPE_TEXT) }
    val isAudioDisabled = exoPlayer.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_AUDIO)
    val isSubtitlesDisabled = exoPlayer.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) || subtitlesExplicitlyOff
    val hasActiveSubtitle = !isSubtitlesDisabled && (subtitleTracks.any { it.isSelected } || externalSubtitleUri != null)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (audioStudioMode) {
            AudioStudioPlayerView(
                item = currentItem,
                isPlaying = isPlaying,
                isBuffering = isBuffering,
                currentPosition = currentPosition,
                duration = duration,
                seekSliderPos = seekSliderPos,
                playbackSpeed = playbackSpeed,
                repeatMode = repeatMode,
                shuffleEnabled = shuffleEnabled,
                sleepRemainingSec = sleepRemainingSec,
                hasPrev = currentIndex > 0,
                hasNext = currentIndex < playlist.lastIndex,
                canSwitchToVideo = !currentItem.isAudio,
                onBack = onClose,
                onSwitchToVideo = { audioStudioMode = false },
                onPlayPause = {
                    if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                },
                onSeekChange = { frac ->
                    userSeeking = true
                    seekSliderPos = frac
                    if (duration > 0) currentPosition = (frac * duration).toLong()
                },
                onSeekFinish = {
                    if (duration > 0) exoPlayer.seekTo((seekSliderPos * duration).toLong())
                    userSeeking = false
                },
                onPrevious = { if (currentIndex > 0) currentIndex-- },
                onNext = {
                    if (shuffleEnabled && playlist.size > 1) {
                        currentIndex = playlist.indices.random()
                    } else if (currentIndex < playlist.lastIndex) {
                        currentIndex++
                    }
                },
                onToggleShuffle = { shuffleEnabled = !shuffleEnabled },
                onCycleRepeat = {
                    repeatMode = when (repeatMode) {
                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                        else -> Player.REPEAT_MODE_OFF
                    }
                },
                onCycleSpeed = { playbackSpeed = nextSpeed(playbackSpeed) },
                showSleepMenu = showSleepMenu,
                onToggleSleepMenu = { showSleepMenu = !showSleepMenu },
                onSelectSleep = { mins ->
                    sleepTimerMinutes = mins
                    showSleepMenu = false
                }
            )
        } else {
            // Cinema Video Player
            var brightnessFrac by remember {
                mutableFloatStateOf(
                    activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0f }
                        ?: run {
                            try {
                                (Settings.System.getInt(
                                    context.contentResolver,
                                    Settings.System.SCREEN_BRIGHTNESS
                                ) / 255f).coerceIn(0.05f, 1.0f)
                            } catch (_: Exception) {
                                0.5f
                            }
                        }
                )
            }
            val maxVol = remember(audioManager) {
                audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15
            }
            var volumeFrac by remember {
                mutableFloatStateOf(
                    valOrDefault(audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC), maxVol)
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(isLocked) {
                        detectTapGestures(
                            onTap = { controlsVisible = !controlsVisible },
                            onDoubleTap = { offset ->
                                if (isLocked) return@detectTapGestures
                                if (offset.x < size.width / 2f) {
                                    seekRelative(-10)
                                } else {
                                    seekRelative(10)
                                }
                            }
                        )
                    }
                    .pointerInput(isLocked) {
                        var totalX = 0f
                        detectVerticalDragGestures(
                            onDragStart = { startOffset -> totalX = startOffset.x },
                            onVerticalDrag = { _, dragAmount ->
                                if (isLocked) return@detectVerticalDragGestures
                                val delta = -dragAmount / (size.height.coerceAtLeast(400) * 0.65f)
                                if (totalX < size.width / 2f) {
                                    brightnessFrac = (brightnessFrac + delta).coerceIn(0.05f, 1.0f)
                                    activity?.window?.let { w ->
                                        val lp: WindowManager.LayoutParams = w.attributes
                                        lp.screenBrightness = brightnessFrac
                                        w.attributes = lp
                                    }
                                    hudMessage = "Brightness ${(brightnessFrac * 100).toInt()}%"
                                    hudLevel = brightnessFrac
                                } else {
                                    volumeFrac = (volumeFrac + delta).coerceIn(0f, 1.0f)
                                    isMuted = volumeFrac <= 0.01f
                                    audioManager?.setStreamVolume(
                                        AudioManager.STREAM_MUSIC,
                                        (volumeFrac * maxVol).toInt().coerceIn(0, maxVol),
                                        0
                                    )
                                    hudMessage = "Volume ${(volumeFrac * 100).toInt()}%"
                                    hudLevel = volumeFrac
                                }
                            }
                        )
                    }
                    .pointerInput(isLocked) {
                        var dragStartPos = 0L
                        var accumulatedPx = 0f
                        var activeDrag = false
                        detectHorizontalDragGestures(
                            onDragStart = {
                                if (isLocked) return@detectHorizontalDragGestures
                                val dur = exoPlayer.duration.coerceAtLeast(0L)
                                if (dur > 0L) {
                                    activeDrag = true
                                    userSeeking = true
                                    dragStartPos = exoPlayer.currentPosition.coerceAtLeast(0L)
                                    accumulatedPx = 0f
                                }
                            },
                            onHorizontalDrag = { _, dragAmount ->
                                if (!activeDrag || isLocked) return@detectHorizontalDragGestures
                                accumulatedPx += dragAmount
                                val dur = exoPlayer.duration.coerceAtLeast(0L)
                                val deltaMs = ((accumulatedPx / size.width.coerceAtLeast(300)) * 90_000f).toLong()
                                val target = (dragStartPos + deltaMs).coerceIn(0L, dur)
                                currentPosition = target
                                seekSliderPos = (target.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                                val deltaSec = ((target - dragStartPos) / 1000L).toInt()
                                val sign = if (deltaSec >= 0) "+" else ""
                                hudMessage = "Seek ${formatTime(target)} ($sign${deltaSec}s)"
                                hudLevel = -1f
                            },
                            onDragEnd = {
                                if (activeDrag) {
                                    exoPlayer.seekTo(currentPosition)
                                    userSeeking = false
                                    activeDrag = false
                                }
                            },
                            onDragCancel = {
                                userSeeking = false
                                activeDrag = false
                            }
                        )
                    }
            ) {
                PlayerVideoSurface(
                    exoPlayer = exoPlayer,
                    resizeMode = resizeMode,
                    textScale = localSubtitleScale,
                    backgroundEnabled = localSubtitleBg
                )

                if (isBuffering && playerErrorMsg == null) {
                    CircularProgressIndicator(
                        color = SkybleColors.Brand,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }

                // Error recovery card
                if (playerErrorMsg != null) {
                    Surface(
                        color = Color(0xEE121722),
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, SkybleColors.Bad.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "Playback Interrupted",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = playerErrorMsg ?: "",
                                color = SkybleColors.Muted,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = {
                                        playerErrorMsg = null
                                        reloadNonce++
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = SkybleColors.Brand)
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Retry", color = Color.White)
                                }
                                if (currentItem.qualityOptions.size > 1) {
                                    PillActionChip(
                                        text = "Switch Quality",
                                        backgroundColor = SkybleColors.SurfaceMuted,
                                        textColor = Color.White,
                                        onClick = { showQualitySheet = true }
                                    )
                                }
                            }
                        }
                    }
                }

                // Gesture / Action HUD pill (with live meter bar for Brightness & Volume)
                AnimatedVisibility(
                    visible = hudMessage != null && !isInPipMode,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    Surface(
                        color = Color(0xD90A0D14),
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, Color(0x33FFFFFF))
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val msg = hudMessage ?: ""
                                when {
                                    msg.startsWith("Brightness") -> Icon(
                                        ImageVector.vectorResource(R.drawable.ic_brightness),
                                        contentDescription = null,
                                        tint = SkybleColors.Amber
                                    )
                                    msg.startsWith("Volume") -> Icon(
                                        ImageVector.vectorResource(if (hudLevel <= 0.01f) R.drawable.ic_volume_off else R.drawable.ic_volume_up),
                                        contentDescription = null,
                                        tint = SkybleColors.Sky
                                    )
                                    msg.startsWith("-") -> Icon(
                                        ImageVector.vectorResource(R.drawable.ic_fast_rewind),
                                        contentDescription = null,
                                        tint = SkybleColors.BrandGlow
                                    )
                                    msg.startsWith("+") -> Icon(
                                        ImageVector.vectorResource(R.drawable.ic_fast_forward),
                                        contentDescription = null,
                                        tint = SkybleColors.BrandGlow
                                    )
                                    msg.startsWith("Rotat") -> Icon(
                                        ImageVector.vectorResource(R.drawable.ic_screen_rotation),
                                        contentDescription = null,
                                        tint = SkybleColors.Sky
                                    )
                                }
                                Text(
                                    text = msg,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                            }
                            if (hudLevel >= 0f) {
                                Spacer(modifier = Modifier.height(8.dp))
                                LinearProgressIndicator(
                                    progress = { hudLevel.coerceIn(0f, 1f) },
                                    color = if (hudMessage?.startsWith("Brightness") == true) SkybleColors.Amber else SkybleColors.Sky,
                                    trackColor = Color(0x33FFFFFF),
                                    strokeCap = StrokeCap.Round,
                                    modifier = Modifier
                                        .width(120.dp)
                                        .height(5.dp)
                                )
                            }
                        }
                    }
                }

                // Controls overlay (hidden automatically in PiP mode)
                AnimatedVisibility(
                    visible = controlsVisible && !isInPipMode,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    if (isLocked) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .statusBarsPadding()
                                .padding(20.dp)
                        ) {
                            Surface(
                                color = Color(0xBB0A0D14),
                                shape = RoundedCornerShape(24.dp),
                                border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .clickable { isLocked = false }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(ImageVector.vectorResource(R.drawable.ic_lock_open), contentDescription = "Unlock", tint = Color.White)
                                    Text("Unlock", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                }
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color(0xC8000000),
                                            Color.Transparent,
                                            Color(0xDA000000)
                                        )
                                    )
                                )
                                .then(
                                    if (!isFullscreen) {
                                        Modifier.statusBarsPadding().navigationBarsPadding()
                                    } else {
                                        Modifier.displayCutoutPadding().padding(horizontal = 10.dp, vertical = 6.dp)
                                    }
                                )
                        ) {
                            // Top Cinema Bar
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.TopCenter)
                                    .padding(horizontal = 6.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = onClose,
                                    modifier = Modifier.testTag("player_back_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = "Back",
                                        tint = Color.White
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = currentItem.title,
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val subMeta = buildString {
                                        if (currentItem.subtitle.isNotEmpty()) append(currentItem.subtitle)
                                        if (playlist.size > 1) {
                                            if (isNotEmpty()) append(" · ")
                                            append("${currentIndex + 1}/${playlist.size}")
                                        }
                                        if (sleepRemainingSec > 0L) {
                                            if (isNotEmpty()) append(" · ")
                                            append("Sleep ${sleepRemainingSec / 60 + 1}m")
                                        }
                                    }
                                    if (subMeta.isNotEmpty()) {
                                        Text(
                                            text = subMeta,
                                            color = SkybleColors.Muted,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                // Top Action Cluster: compact HW/SW chip + Audio + CC + Rotate + Lock
                                val badgeLabel = when (activeDecoderMode) {
                                    DecoderMode.SW -> "SW"
                                    DecoderMode.HW -> "HW"
                                    DecoderMode.AUTO -> if (activeCodecName.isNotEmpty() && activeCodecIsSoftware) "SW" else "HW+"
                                }
                                val badgeColor = when {
                                    activeDecoderMode == DecoderMode.SW || (activeCodecName.isNotEmpty() && activeCodecIsSoftware) -> SkybleColors.Amber
                                    activeDecoderMode == DecoderMode.HW -> SkybleColors.Emerald
                                    else -> Color.White
                                }
                                val badgeBg = when {
                                    activeDecoderMode == DecoderMode.SW || (activeCodecName.isNotEmpty() && activeCodecIsSoftware) -> SkybleColors.Amber.copy(alpha = 0.2f)
                                    activeDecoderMode == DecoderMode.HW -> SkybleColors.EmeraldSoft
                                    else -> Color(0x33FFFFFF)
                                }
                                Box(
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(badgeBg)
                                        .border(1.dp, badgeColor.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                                        .clickable { showDecoderSheet = true }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                        .testTag("player_decoder_button"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = badgeLabel,
                                        color = badgeColor,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                                IconButton(
                                    onClick = { showAudioTrackSheet = true },
                                    modifier = Modifier.testTag("player_audio_tracks_button")
                                ) {
                                    Icon(
                                        imageVector = ImageVector.vectorResource(R.drawable.ic_audiotrack),
                                        contentDescription = "Audio Track Selection",
                                        tint = if (externalAudioUri != null || isAudioDisabled) SkybleColors.BrandGlow else Color.White
                                    )
                                }
                                IconButton(
                                    onClick = { showSubtitleSheet = true },
                                    modifier = Modifier.testTag("player_subtitles_button")
                                ) {
                                    Box {
                                        Icon(
                                            imageVector = ImageVector.vectorResource(R.drawable.ic_subtitles),
                                            contentDescription = "Subtitles",
                                            tint = if (hasActiveSubtitle) SkybleColors.BrandGlow else Color.White
                                        )
                                        if (hasActiveSubtitle || currentItem.subtitleOptions.isNotEmpty()) {
                                            Box(
                                                modifier = Modifier
                                                    .size(7.dp)
                                                    .align(Alignment.TopEnd)
                                                    .clip(CircleShape)
                                                    .background(if (hasActiveSubtitle) SkybleColors.Emerald else SkybleColors.Brand)
                                            )
                                        }
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        val nextMode = if (isCurrentlyLandscape) {
                                            PlayerRotationMode.PORTRAIT
                                        } else {
                                            PlayerRotationMode.LANDSCAPE
                                        }
                                        rotationMode = nextMode
                                        if (nextMode == PlayerRotationMode.LANDSCAPE) {
                                            isFullscreen = true
                                        }
                                        hudMessage = if (nextMode == PlayerRotationMode.LANDSCAPE) {
                                            "Rotation: Landscape"
                                        } else {
                                            "Rotation: Portrait"
                                        }
                                        hudLevel = -1f
                                    },
                                    modifier = Modifier.testTag("player_rotate_button")
                                ) {
                                    Icon(
                                        imageVector = ImageVector.vectorResource(R.drawable.ic_screen_rotation),
                                        contentDescription = "Rotate Screen",
                                        tint = Color.White
                                    )
                                }
                                IconButton(onClick = { isLocked = true }) {
                                    Icon(
                                        imageVector = Icons.Default.Lock,
                                        contentDescription = "Lock Screen",
                                        tint = Color.White
                                    )
                                }
                            }

                            // Center Cinema Transport Deck
                            if (playerErrorMsg == null) {
                                Row(
                                    modifier = Modifier.align(Alignment.Center),
                                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (playlist.size > 1) {
                                        IconButton(
                                            onClick = { if (currentIndex > 0) currentIndex-- },
                                            enabled = currentIndex > 0
                                        ) {
                                            Icon(
                                                imageVector = ImageVector.vectorResource(R.drawable.ic_skip_previous),
                                                contentDescription = "Previous",
                                                tint = if (currentIndex > 0) Color.White else Color.Gray,
                                                modifier = Modifier.size(32.dp)
                                            )
                                        }
                                    }
                                    IconButton(onClick = { seekRelative(-10) }) {
                                        Icon(
                                            imageVector = ImageVector.vectorResource(R.drawable.ic_fast_rewind),
                                            contentDescription = "Rewind 10s",
                                            tint = Color.White,
                                            modifier = Modifier.size(34.dp)
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(72.dp)
                                            .clip(CircleShape)
                                            .background(
                                                Brush.radialGradient(
                                                    listOf(SkybleColors.Brand.copy(alpha = 0.42f), Color.Transparent)
                                                )
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(64.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    Brush.linearGradient(
                                                        listOf(SkybleColors.Brand, SkybleColors.BrandDeep)
                                                    )
                                                )
                                                .border(1.5.dp, Color(0x66FFFFFF), CircleShape)
                                                .clickable {
                                                    if (playbackEnded) {
                                                        exoPlayer.seekTo(0L)
                                                        exoPlayer.play()
                                                    } else if (exoPlayer.isPlaying) {
                                                        exoPlayer.pause()
                                                    } else {
                                                        exoPlayer.play()
                                                    }
                                                }
                                                .testTag("player_play_pause"),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = when {
                                                    playbackEnded -> Icons.Default.Refresh
                                                    isPlaying -> ImageVector.vectorResource(R.drawable.ic_pause)
                                                    else -> Icons.Default.PlayArrow
                                                },
                                                contentDescription = if (isPlaying) "Pause" else "Play",
                                                tint = Color.White,
                                                modifier = Modifier.size(36.dp)
                                            )
                                        }
                                    }
                                    IconButton(onClick = { seekRelative(10) }) {
                                        Icon(
                                            imageVector = ImageVector.vectorResource(R.drawable.ic_fast_forward),
                                            contentDescription = "Forward 10s",
                                            tint = Color.White,
                                            modifier = Modifier.size(34.dp)
                                        )
                                    }
                                    if (playlist.size > 1) {
                                        IconButton(
                                            onClick = { if (currentIndex < playlist.lastIndex) currentIndex++ },
                                            enabled = currentIndex < playlist.lastIndex
                                        ) {
                                            Icon(
                                                imageVector = ImageVector.vectorResource(R.drawable.ic_skip_next),
                                                contentDescription = "Next",
                                                tint = if (currentIndex < playlist.lastIndex) Color.White else Color.Gray,
                                                modifier = Modifier.size(32.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            // Bottom Pro Deck: Seekbar + Feature Pills
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.BottomCenter)
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = formatTime(currentPosition),
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Slider(
                                        value = seekSliderPos,
                                        onValueChange = { frac ->
                                            userSeeking = true
                                            seekSliderPos = frac
                                            if (duration > 0) currentPosition = (frac * duration).toLong()
                                        },
                                        onValueChangeFinished = {
                                            if (duration > 0) exoPlayer.seekTo((seekSliderPos * duration).toLong())
                                            userSeeking = false
                                        },
                                        colors = SliderDefaults.colors(
                                            thumbColor = SkybleColors.Brand,
                                            activeTrackColor = SkybleColors.Brand,
                                            inactiveTrackColor = Color(0x55FFFFFF)
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(horizontal = 8.dp)
                                    )
                                    Text(
                                        text = if (showRemainingTime && duration > currentPosition) {
                                            "-${formatTime(duration - currentPosition)}"
                                        } else {
                                            formatTime(duration)
                                        },
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.clickable { showRemainingTime = !showRemainingTime }
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        // Speed selector
                                        Box {
                                            PlayerPillChip(
                                                icon = ImageVector.vectorResource(R.drawable.ic_speed),
                                                label = "${playbackSpeed}x",
                                                active = playbackSpeed != 1.0f,
                                                onClick = { showSpeedMenu = true }
                                            )
                                            DropdownMenu(
                                                expanded = showSpeedMenu,
                                                onDismissRequest = { showSpeedMenu = false }
                                            ) {
                                                listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f).forEach { sp ->
                                                    DropdownMenuItem(
                                                        text = { Text("${sp}x") },
                                                        onClick = {
                                                            playbackSpeed = sp
                                                            showSpeedMenu = false
                                                        }
                                                    )
                                                }
                                            }
                                        }

                                        // Quality selector (when streaming YouTube/multi-quality)
                                        if (currentItem.qualityOptions.size > 1) {
                                            PlayerPillChip(
                                                icon = ImageVector.vectorResource(R.drawable.ic_hd),
                                                label = activeQualityLabel.ifEmpty { "Quality" },
                                                active = true,
                                                onClick = { showQualitySheet = true }
                                            )
                                        }

                                        // Audio track pill
                                        val selectedAudio = audioTracks.firstOrNull { it.isSelected }
                                        val audioLabel = when {
                                            isAudioDisabled -> "Audio Off"
                                            externalAudioName != null -> "Ext Audio"
                                            selectedAudio != null -> selectedAudio.title.take(14)
                                            else -> "Audio"
                                        }
                                        PlayerPillChip(
                                            icon = ImageVector.vectorResource(R.drawable.ic_audiotrack),
                                            label = audioLabel,
                                            active = externalAudioUri != null || audioTracks.size > 1,
                                            onClick = { showAudioTrackSheet = true }
                                        )

                                        // Mute toggle
                                        PlayerPillChip(
                                            icon = ImageVector.vectorResource(if (isMuted) R.drawable.ic_volume_off else R.drawable.ic_volume_up),
                                            label = if (isMuted) "Muted" else "Sound",
                                            active = isMuted,
                                            onClick = {
                                                isMuted = !isMuted
                                                hudMessage = if (isMuted) "Audio Muted" else "Audio On"
                                                hudLevel = -1f
                                            }
                                        )

                                        // Aspect Ratio
                                        PlayerPillChip(
                                            icon = ImageVector.vectorResource(R.drawable.ic_aspect_ratio),
                                            label = when (resizeMode) {
                                                AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "Zoom"
                                                AspectRatioFrameLayout.RESIZE_MODE_FILL -> "Stretch"
                                                AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH -> "Fit W"
                                                AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT -> "Fit H"
                                                else -> "Fit"
                                            },
                                            onClick = {
                                                resizeMode = when (resizeMode) {
                                                    AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                                    AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                                                    AspectRatioFrameLayout.RESIZE_MODE_FILL -> AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH
                                                    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                                                }
                                                hudMessage = when (resizeMode) {
                                                    AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "Zoom / Crop"
                                                    AspectRatioFrameLayout.RESIZE_MODE_FILL -> "Stretch Fill"
                                                    AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH -> "Fit Width"
                                                    else -> "Original Fit"
                                                }
                                                hudLevel = -1f
                                            }
                                        )

                                        // A-B Repeat Loop
                                        val abLabel = when {
                                            loopPointA < 0L -> "A-B Loop"
                                            loopPointB < 0L -> "Set B (${formatTime(loopPointA)})"
                                            else -> "A↔B On"
                                        }
                                        PlayerPillChip(
                                            icon = ImageVector.vectorResource(R.drawable.ic_repeat_one),
                                            label = abLabel,
                                            active = loopPointA >= 0L,
                                            onClick = {
                                                val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                                                when {
                                                    loopPointA < 0L -> {
                                                        loopPointA = pos
                                                        hudMessage = "A-B Loop: Start ${formatTime(pos)}"
                                                    }
                                                    loopPointB < 0L -> {
                                                        if (pos > loopPointA + 500L) {
                                                            loopPointB = pos
                                                            exoPlayer.seekTo(loopPointA)
                                                            hudMessage = "A-B Loop Active"
                                                        } else {
                                                            loopPointA = -1L
                                                            hudMessage = "A-B Loop Cleared"
                                                        }
                                                    }
                                                    else -> {
                                                        loopPointA = -1L
                                                        loopPointB = -1L
                                                        hudMessage = "A-B Loop Off"
                                                    }
                                                }
                                                hudLevel = -1f
                                            }
                                        )

                                        // Loop 1 / All
                                        PlayerPillChip(
                                            icon = if (repeatMode == Player.REPEAT_MODE_ONE) ImageVector.vectorResource(R.drawable.ic_repeat_one) else ImageVector.vectorResource(R.drawable.ic_repeat),
                                            label = when (repeatMode) {
                                                Player.REPEAT_MODE_ONE -> "Loop 1"
                                                Player.REPEAT_MODE_ALL -> "Loop All"
                                                else -> "Loop"
                                            },
                                            active = repeatMode != Player.REPEAT_MODE_OFF,
                                            onClick = {
                                                repeatMode = when (repeatMode) {
                                                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ONE
                                                    Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ALL
                                                    else -> Player.REPEAT_MODE_OFF
                                                }
                                            }
                                        )

                                        // Sleep Timer
                                        Box {
                                            PlayerPillChip(
                                                icon = ImageVector.vectorResource(R.drawable.ic_bedtime),
                                                label = if (sleepRemainingSec > 0) "${sleepRemainingSec / 60 + 1}m" else "Sleep",
                                                active = sleepRemainingSec > 0,
                                                onClick = { showSleepMenu = true }
                                            )
                                            DropdownMenu(
                                                expanded = showSleepMenu,
                                                onDismissRequest = { showSleepMenu = false }
                                            ) {
                                                listOf(0 to "Off", 10 to "10 min", 15 to "15 min", 30 to "30 min", 45 to "45 min", 60 to "60 min").forEach { (m, label) ->
                                                    DropdownMenuItem(
                                                        text = { Text(label) },
                                                        onClick = {
                                                            sleepTimerMinutes = m
                                                            showSleepMenu = false
                                                        }
                                                    )
                                                }
                                            }
                                        }

                                        // Auto / Manual Rotation
                                        PlayerPillChip(
                                            icon = ImageVector.vectorResource(R.drawable.ic_screen_rotation),
                                            label = when (rotationMode) {
                                                PlayerRotationMode.AUTO -> "Auto Rotate"
                                                PlayerRotationMode.LANDSCAPE -> "Landscape"
                                                PlayerRotationMode.PORTRAIT -> "Portrait"
                                            },
                                            active = rotationMode == PlayerRotationMode.AUTO,
                                            onClick = {
                                                rotationMode = when (rotationMode) {
                                                    PlayerRotationMode.AUTO -> PlayerRotationMode.LANDSCAPE
                                                    PlayerRotationMode.LANDSCAPE -> PlayerRotationMode.PORTRAIT
                                                    PlayerRotationMode.PORTRAIT -> PlayerRotationMode.AUTO
                                                }
                                                hudMessage = when (rotationMode) {
                                                    PlayerRotationMode.AUTO -> "Rotation: Auto"
                                                    PlayerRotationMode.LANDSCAPE -> "Rotation: Landscape"
                                                    PlayerRotationMode.PORTRAIT -> "Rotation: Portrait"
                                                }
                                                hudLevel = -1f
                                            }
                                        )

                                        // Decoder Mode (HW / SW / AUTO)
                                        PlayerPillChip(
                                            icon = ImageVector.vectorResource(R.drawable.ic_bolt),
                                            label = "Decoder: ${activeDecoderMode.shortLabel}",
                                            active = activeDecoderMode == DecoderMode.SW,
                                            onClick = { showDecoderSheet = true }
                                        )

                                        // Subtitles pill with count hint
                                        PlayerPillChip(
                                            icon = ImageVector.vectorResource(R.drawable.ic_subtitles),
                                            label = when {
                                                hasActiveSubtitle -> "CC On"
                                                currentItem.subtitleOptions.isNotEmpty() -> "CC (${currentItem.subtitleOptions.size})"
                                                else -> "CC"
                                            },
                                            active = hasActiveSubtitle,
                                            onClick = { showSubtitleSheet = true }
                                        )

                                        // Audio Studio mode pill
                                        PlayerPillChip(
                                            icon = ImageVector.vectorResource(R.drawable.ic_headphones),
                                            label = "Audio Mode",
                                            onClick = { audioStudioMode = true }
                                        )

                                        // Picture-in-Picture pill (Android 8+)
                                        if (Build.VERSION.SDK_INT >= 26 && activity != null) {
                                            PlayerPillChip(
                                                icon = ImageVector.vectorResource(R.drawable.ic_pip),
                                                label = "PiP",
                                                onClick = {
                                                    try {
                                                        val params = PictureInPictureParams.Builder()
                                                            .setAspectRatio(Rational(16, 9))
                                                            .build()
                                                        activity.enterPictureInPictureMode(params)
                                                    } catch (_: Exception) {
                                                    }
                                                }
                                            )
                                        }

                                        // Queue Sheet (if playlist has items)
                                        if (playlist.size > 1) {
                                            PlayerPillChip(
                                                icon = ImageVector.vectorResource(R.drawable.ic_playlist_play),
                                                label = "Queue (${playlist.size})",
                                                onClick = { showQueueSheet = true }
                                            )
                                        }
                                    }

                                    IconButton(
                                        onClick = {
                                            if (isCurrentlyLandscape) {
                                                rotationMode = PlayerRotationMode.PORTRAIT
                                                hudMessage = "Portrait Immersive"
                                            } else {
                                                rotationMode = PlayerRotationMode.LANDSCAPE
                                                isFullscreen = true
                                                hudMessage = "Landscape Fullscreen"
                                            }
                                            hudLevel = -1f
                                        },
                                        modifier = Modifier.testTag("player_fullscreen_button")
                                    ) {
                                        Icon(
                                            imageVector = if (isCurrentlyLandscape) {
                                                ImageVector.vectorResource(R.drawable.ic_fullscreen_exit)
                                            } else {
                                                ImageVector.vectorResource(R.drawable.ic_fullscreen)
                                            },
                                            contentDescription = "Toggle Landscape Fullscreen",
                                            tint = Color.White
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Modal Sheets
        if (showAudioTrackSheet) {
            AudioTrackSelectionSheet(
                tracks = audioTracks,
                isAudioDisabled = isAudioDisabled,
                externalAudioName = externalAudioName,
                canSwitchAudioStudio = !currentItem.isAudio && !audioStudioMode,
                onSelectTrack = { choice ->
                    exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                        .setOverrideForType(TrackSelectionOverride(choice.group, choice.trackIndex))
                        .build()
                    hudMessage = "Audio: ${choice.title}"
                    hudLevel = -1f
                },
                onDisableAudio = {
                    exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                        .build()
                    hudMessage = "Audio Disabled"
                    hudLevel = -1f
                },
                onPickExternalAudio = { pickExternalAudioLauncher.launch(arrayOf("audio/*")) },
                onClearExternalAudio = {
                    pendingResumePosition = exoPlayer.currentPosition.coerceAtLeast(0L)
                    externalAudioUri = null
                    externalAudioName = null
                    hudMessage = "Restored Original Audio"
                    hudLevel = -1f
                },
                onSwitchAudioStudio = { audioStudioMode = true },
                onDismiss = { showAudioTrackSheet = false }
            )
        }

        if (showSubtitleSheet) {
            SubtitleSelectionSheet(
                tracks = subtitleTracks,
                streamSubtitles = currentItem.subtitleOptions,
                activeStreamSubtitleUrl = activeStreamSubtitleUrl,
                isLoadingRemoteSub = isLoadingRemoteSub,
                isSubtitlesDisabled = isSubtitlesDisabled,
                externalSubtitleName = externalSubtitleName,
                textScale = localSubtitleScale,
                backgroundEnabled = localSubtitleBg,
                onSelectTrack = { choice ->
                    userTouchedSubtitle = true
                    subtitlesExplicitlyOff = false
                    exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .setSelectUndeterminedTextLanguage(true)
                        .setOverrideForType(TrackSelectionOverride(choice.group, choice.trackIndex))
                        .build()
                    hudMessage = "Subtitle: ${choice.title}"
                    hudLevel = -1f
                },
                onSelectStreamSubtitle = { option ->
                    userTouchedSubtitle = true
                    isLoadingRemoteSub = true
                    hudMessage = "Loading ${option.label}…"
                    hudLevel = -1f
                    coroutineScope.launch {
                        val cached = withContext(Dispatchers.IO) {
                            SubtitleHelper.cacheRemoteSubtitleForPlayer(context, option)
                        }
                        isLoadingRemoteSub = false
                        if (cached != null) {
                            pendingResumePosition = exoPlayer.currentPosition.coerceAtLeast(0L)
                            externalSubtitleUri = cached.first
                            externalSubtitleMime = cached.second
                            externalSubtitleName = "${option.label}.srt"
                            activeStreamSubtitleUrl = option.url
                            subtitlesExplicitlyOff = false
                            hudMessage = "Subtitle: ${option.label}"
                        } else {
                            hudMessage = "Failed to load caption"
                        }
                        hudLevel = -1f
                    }
                },
                onDisableSubtitles = {
                    userTouchedSubtitle = true
                    subtitlesExplicitlyOff = true
                    activeStreamSubtitleUrl = null
                    exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                        .build()
                    hudMessage = "Subtitles Off"
                    hudLevel = -1f
                },
                onPickExternalSubtitle = {
                    pickExternalSubtitleLauncher.launch(
                        arrayOf("application/x-subrip", "text/vtt", "text/x-ssa", "text/plain", "*/*")
                    )
                },
                onClearExternalSubtitle = {
                    userTouchedSubtitle = true
                    pendingResumePosition = exoPlayer.currentPosition.coerceAtLeast(0L)
                    externalSubtitleUri = null
                    externalSubtitleName = null
                    activeStreamSubtitleUrl = null
                    subtitlesExplicitlyOff = true
                    hudMessage = "Subtitle Removed"
                    hudLevel = -1f
                },
                onSelectTextScale = { scale ->
                    localSubtitleScale = scale
                    onChangeSubtitleTextScale(scale)
                },
                onToggleBackground = { enabled ->
                    localSubtitleBg = enabled
                    onToggleSubtitleBackground(enabled)
                },
                onDismiss = { showSubtitleSheet = false }
            )
        }

        if (showDecoderSheet) {
            DecoderModeSheet(
                currentMode = activeDecoderMode,
                activeCodecName = activeCodecName,
                activeIsSoftware = activeCodecIsSoftware,
                onSelectMode = { mode -> switchDecoderMode(mode, autoFallback = false) },
                onDismiss = { showDecoderSheet = false }
            )
        }

        if (showQualitySheet && currentItem.qualityOptions.isNotEmpty()) {
            VideoQualitySheet(
                options = currentItem.qualityOptions,
                currentLabel = activeQualityLabel,
                onSelectQuality = { opt ->
                    val newIdx = currentItem.qualityOptions.indexOfFirst { it.label == opt.label }
                    if (newIdx >= 0 && newIdx != selectedQualityIndex) {
                        pendingResumePosition = exoPlayer.currentPosition.coerceAtLeast(0L)
                        selectedQualityIndex = newIdx
                        hudMessage = "Quality: ${opt.label}"
                        hudLevel = -1f
                    }
                },
                onDismiss = { showQualitySheet = false }
            )
        }

        if (showQueueSheet) {
            PlaylistQueueSheet(
                playlist = playlist,
                currentIndex = currentIndex,
                onSelectIndex = { idx ->
                    if (idx in playlist.indices) {
                        currentIndex = idx
                    }
                },
                onDismiss = { showQueueSheet = false }
            )
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun PlayerVideoSurface(
    exoPlayer: ExoPlayer,
    resizeMode: Int,
    textScale: Float,
    backgroundEnabled: Boolean
) {
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = false
                player = exoPlayer
                this.resizeMode = resizeMode
                applySubtitleStyle(subtitleView, textScale, backgroundEnabled)
            }
        },
        update = { view ->
            if (view.player !== exoPlayer) {
                view.player = exoPlayer
            }
            if (view.resizeMode != resizeMode) {
                view.resizeMode = resizeMode
            }
            applySubtitleStyle(view.subtitleView, textScale, backgroundEnabled)
        },
        modifier = Modifier.fillMaxSize()
    )
}

@OptIn(UnstableApi::class)
private fun applySubtitleStyle(
    subtitleView: SubtitleView?,
    textScale: Float,
    backgroundEnabled: Boolean
) {
    subtitleView ?: return
    subtitleView.setApplyEmbeddedStyles(false)
    subtitleView.setApplyEmbeddedFontSizes(false)
    val bgColor = if (backgroundEnabled) {
        android.graphics.Color.argb(175, 10, 12, 18)
    } else {
        android.graphics.Color.TRANSPARENT
    }
    val edgeType = if (backgroundEnabled) {
        CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW
    } else {
        CaptionStyleCompat.EDGE_TYPE_OUTLINE
    }
    subtitleView.setStyle(
        CaptionStyleCompat(
            android.graphics.Color.WHITE,
            bgColor,
            android.graphics.Color.TRANSPARENT,
            edgeType,
            android.graphics.Color.BLACK,
            Typeface.DEFAULT_BOLD
        )
    )
    subtitleView.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * textScale)
    subtitleView.setBottomPaddingFraction(0.085f)
}

private fun extractTrackChoices(tracks: Tracks, trackType: Int): List<MediaTrackChoice> {
    val out = ArrayList<MediaTrackChoice>()
    var counter = 1
    for (group in tracks.groups) {
        if (group.type != trackType) continue
        val mediaGroup = group.mediaTrackGroup
        for (i in 0 until group.length) {
            val fmt = group.getTrackFormat(i)
            val langName = fmt.language?.takeIf { it.isNotBlank() && it != "und" }?.let { code ->
                try {
                    Locale.forLanguageTag(code).displayLanguage.takeIf { it.isNotBlank() } ?: code.uppercase(Locale.US)
                } catch (_: Exception) {
                    code.uppercase(Locale.US)
                }
            }
            val labelText = fmt.label?.takeIf { it.isNotBlank() }
            val title = when {
                labelText != null && langName != null && !labelText.contains(langName, ignoreCase = true) ->
                    "$langName · $labelText"
                labelText != null -> labelText
                langName != null -> "$langName (Track $counter)"
                else -> "Track $counter"
            }
            val subParts = ArrayList<String>(3)
            if (fmt.channelCount > 0 && trackType == C.TRACK_TYPE_AUDIO) {
                subParts.add(
                    when (fmt.channelCount) {
                        1 -> "Mono"
                        2 -> "Stereo"
                        6 -> "5.1 Surround"
                        else -> "${fmt.channelCount}ch"
                    }
                )
            }
            if (fmt.bitrate > 0) {
                subParts.add("${fmt.bitrate / 1000} kbps")
            }
            fmt.sampleMimeType?.substringAfter('/')?.uppercase(Locale.US)?.let { subParts.add(it) }

            out.add(
                MediaTrackChoice(
                    group = mediaGroup,
                    trackIndex = i,
                    title = title,
                    subtitle = subParts.joinToString(" · "),
                    isSelected = group.isTrackSelected(i),
                    isSupported = group.isTrackSupported(i)
                )
            )
            counter++
        }
    }
    return out
}

private fun queryDisplayName(context: Context, uri: Uri, fallback: String): String {
    try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getString(0)?.takeIf { it.isNotBlank() }?.let { return it }
            }
        }
    } catch (_: Exception) {
    }
    return uri.lastPathSegment?.takeIf { it.isNotBlank() } ?: fallback
}

@Composable
private fun AudioStudioPlayerView(
    item: PlayerMediaItem,
    isPlaying: Boolean,
    isBuffering: Boolean,
    currentPosition: Long,
    duration: Long,
    seekSliderPos: Float,
    playbackSpeed: Float,
    repeatMode: Int,
    shuffleEnabled: Boolean,
    sleepRemainingSec: Long,
    hasPrev: Boolean,
    hasNext: Boolean,
    canSwitchToVideo: Boolean,
    onBack: () -> Unit,
    onSwitchToVideo: () -> Unit,
    onPlayPause: () -> Unit,
    onSeekChange: (Float) -> Unit,
    onSeekFinish: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onCycleSpeed: () -> Unit,
    showSleepMenu: Boolean,
    onToggleSleepMenu: () -> Unit,
    onSelectSleep: (Int) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(SkybleColors.AudioBgTop, SkybleColors.Bg, SkybleColors.AudioBgBottom)
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = SkybleColors.Ink
                    )
                }
                Text(
                    text = "Cryndal Audio Studio",
                    style = MaterialTheme.typography.titleMedium,
                    color = SkybleColors.Muted,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center
                )
                if (canSwitchToVideo) {
                    IconButton(onClick = onSwitchToVideo) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.ic_videocam),
                            contentDescription = "Switch to Video",
                            tint = SkybleColors.Ink
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(48.dp))
                }
            }

            Spacer(modifier = Modifier.weight(0.5f))

            Box(
                modifier = Modifier
                    .fillMaxWidth(0.82f)
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(28.dp))
                    .border(1.dp, SkybleColors.Line, RoundedCornerShape(28.dp))
                    .background(SkybleColors.SurfaceElevated),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_audio_backdrop_1797056394359),
                    contentDescription = "Audio Cover Backdrop",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                if (item.thumbnailUrl.isNotEmpty()) {
                    AsyncImage(
                        model = item.thumbnailUrl,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp)
                            .clip(RoundedCornerShape(20.dp))
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(84.dp)
                            .clip(CircleShape)
                            .background(Color(0xAA0A0D14))
                            .border(1.5.dp, SkybleColors.Brand, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.ic_music_note),
                            contentDescription = null,
                            tint = SkybleColors.BrandGlow,
                            modifier = Modifier.size(40.dp)
                        )
                    }
                }

                if (item.bitrateLabel.isNotEmpty()) {
                    Surface(
                        color = Color(0xCC0A0D14),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(14.dp)
                    ) {
                        Text(
                            text = item.bitrateLabel,
                            color = SkybleColors.Emerald,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(28.dp))

            Text(
                text = item.title,
                style = MaterialTheme.typography.headlineSmall,
                color = SkybleColors.Ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            if (item.subtitle.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = item.subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = SkybleColors.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(22.dp))

            Slider(
                value = seekSliderPos,
                onValueChange = onSeekChange,
                onValueChangeFinished = onSeekFinish,
                colors = SliderDefaults.colors(
                    thumbColor = SkybleColors.Brand,
                    activeTrackColor = SkybleColors.Brand,
                    inactiveTrackColor = SkybleColors.SurfaceMuted
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(formatTime(currentPosition), color = SkybleColors.Muted, fontSize = 12.sp)
                Text(formatTime(duration), color = SkybleColors.Muted, fontSize = 12.sp)
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onToggleShuffle) {
                    Icon(
                        imageVector = ImageVector.vectorResource(R.drawable.ic_shuffle),
                        contentDescription = "Shuffle",
                        tint = if (shuffleEnabled) SkybleColors.Brand else SkybleColors.Muted
                    )
                }
                IconButton(onClick = onPrevious, enabled = hasPrev) {
                    Icon(
                        imageVector = ImageVector.vectorResource(R.drawable.ic_skip_previous),
                        contentDescription = "Previous",
                        tint = if (hasPrev) SkybleColors.Ink else SkybleColors.Subtle,
                        modifier = Modifier.size(34.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .size(70.dp)
                        .clip(CircleShape)
                        .background(SkybleColors.Brand)
                        .clickable(onClick = onPlayPause),
                    contentAlignment = Alignment.Center
                ) {
                    if (isBuffering) {
                        CircularProgressIndicator(color = Color.White, modifier = Modifier.size(28.dp))
                    } else {
                        Icon(
                            imageVector = if (isPlaying) ImageVector.vectorResource(R.drawable.ic_pause) else Icons.Default.PlayArrow,
                            contentDescription = if (isPlaying) "Pause" else "Play",
                            tint = Color.White,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                }
                IconButton(onClick = onNext, enabled = hasNext) {
                    Icon(
                        imageVector = ImageVector.vectorResource(R.drawable.ic_skip_next),
                        contentDescription = "Next",
                        tint = if (hasNext) SkybleColors.Ink else SkybleColors.Subtle,
                        modifier = Modifier.size(34.dp)
                    )
                }
                IconButton(onClick = onCycleRepeat) {
                    Icon(
                        imageVector = if (repeatMode == Player.REPEAT_MODE_ONE) ImageVector.vectorResource(R.drawable.ic_repeat_one) else ImageVector.vectorResource(R.drawable.ic_repeat),
                        contentDescription = "Repeat",
                        tint = if (repeatMode != Player.REPEAT_MODE_OFF) SkybleColors.Brand else SkybleColors.Muted
                    )
                }
            }

            Spacer(modifier = Modifier.weight(0.5f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                PlayerPillChip(
                    icon = ImageVector.vectorResource(R.drawable.ic_speed),
                    label = "${playbackSpeed}x",
                    active = playbackSpeed != 1.0f,
                    onClick = onCycleSpeed
                )
                Spacer(modifier = Modifier.width(12.dp))
                Box {
                    PlayerPillChip(
                        icon = ImageVector.vectorResource(R.drawable.ic_bedtime),
                        label = if (sleepRemainingSec > 0) "${sleepRemainingSec / 60 + 1}m" else "Sleep Timer",
                        active = sleepRemainingSec > 0,
                        onClick = onToggleSleepMenu
                    )
                    DropdownMenu(
                        expanded = showSleepMenu,
                        onDismissRequest = onToggleSleepMenu
                    ) {
                        listOf(0 to "Off", 15 to "15 min", 30 to "30 min", 60 to "60 min").forEach { (m, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = { onSelectSleep(m) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerPillChip(
    icon: ImageVector,
    label: String,
    active: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        color = if (active) SkybleColors.BrandSoft else Color(0x44FFFFFF),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (active) SkybleColors.BrandGlow else Color.White,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                color = if (active) SkybleColors.BrandGlow else Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

private fun nextSpeed(current: Float): Float = when (current) {
    0.5f -> 0.75f
    0.75f -> 1.0f
    1.0f -> 1.25f
    1.25f -> 1.5f
    1.5f -> 2.0f
    else -> 0.5f
}

private fun valOrDefault(value: Int?, max: Int): Float {
    if (value == null || max <= 0) return 0.5f
    return (value.toFloat() / max.toFloat()).coerceIn(0f, 1f)
}

private fun formatTime(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSec = ms / 1000L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%d:%02d", m, s)
    }
}
