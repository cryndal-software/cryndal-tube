package com.skyble.tube.ui

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.util.Rational
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.skyble.tube.R
import com.skyble.tube.model.PlayerMediaItem
import com.skyble.tube.ui.theme.SkybleColors
import kotlinx.coroutines.delay
import java.util.Locale

@OptIn(UnstableApi::class)
@Composable
fun MediaPlayerOverlay(
    playlist: List<PlayerMediaItem>,
    initialIndex: Int,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val audioManager = remember {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    var currentIndex by remember(playlist, initialIndex) {
        mutableIntStateOf(initialIndex.coerceIn(0, (playlist.size - 1).coerceAtLeast(0)))
    }
    val currentItem = playlist.getOrNull(currentIndex) ?: return

    var audioStudioMode by remember(currentItem.uri) { mutableStateOf(currentItem.isAudio) }
    var isFullscreen by remember { mutableStateOf(false) }
    var isLocked by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var resizeMode by remember { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var repeatMode by remember { mutableIntStateOf(Player.REPEAT_MODE_OFF) }
    var shuffleEnabled by remember { mutableStateOf(false) }
    var sleepTimerMinutes by remember { mutableIntStateOf(0) }
    var sleepRemainingSec by remember { mutableLongStateOf(0L) }

    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var currentPosition by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var userSeeking by remember { mutableStateOf(false) }
    var seekSliderPos by remember { mutableFloatStateOf(0f) }

    var hudMessage by remember { mutableStateOf<String?>(null) }
    var showSpeedMenu by remember { mutableStateOf(false) }
    var showSleepMenu by remember { mutableStateOf(false) }

    val exoPlayer = remember {
        ExoPlayer.Builder(context).build().apply {
            playWhenReady = true
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            exoPlayer.release()
            if (activity != null) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    LaunchedEffect(currentItem.uri) {
        isBuffering = true
        exoPlayer.setMediaItem(MediaItem.fromUri(Uri.parse(currentItem.uri)))
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    LaunchedEffect(playbackSpeed) {
        exoPlayer.setPlaybackSpeed(playbackSpeed)
    }

    LaunchedEffect(repeatMode) {
        exoPlayer.repeatMode = repeatMode
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_ENDED && repeatMode == Player.REPEAT_MODE_OFF) {
                    if (currentIndex < playlist.lastIndex) {
                        currentIndex++
                    } else if (shuffleEnabled && playlist.size > 1) {
                        currentIndex = (playlist.indices).random()
                    }
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose { exoPlayer.removeListener(listener) }
    }

    // Position ticker
    LaunchedEffect(exoPlayer) {
        while (true) {
            if (!userSeeking) {
                currentPosition = exoPlayer.currentPosition.coerceAtLeast(0L)
                duration = exoPlayer.duration.coerceAtLeast(0L)
                seekSliderPos = if (duration > 0L) (currentPosition.toFloat() / duration.toFloat()).coerceIn(0f, 1f) else 0f
            }
            delay(350L)
        }
    }

    // Auto-hide controls in video mode
    LaunchedEffect(controlsVisible, isPlaying, audioStudioMode) {
        if (controlsVisible && isPlaying && !audioStudioMode && !showSpeedMenu) {
            delay(3500L)
            controlsVisible = false
        }
    }

    // Auto-clear HUD message
    LaunchedEffect(hudMessage) {
        if (hudMessage != null) {
            delay(1100L)
            hudMessage = null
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
    }

    // Fullscreen system bars + orientation handling
    LaunchedEffect(isFullscreen) {
        if (activity != null) {
            activity.requestedOrientation = if (isFullscreen) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (isFullscreen) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    BackHandler {
        if (isFullscreen) {
            isFullscreen = false
        } else {
            onClose()
        }
    }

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
                onCycleSpeed = {
                    playbackSpeed = nextSpeed(playbackSpeed)
                },
                showSleepMenu = showSleepMenu,
                onToggleSleepMenu = { showSleepMenu = !showSleepMenu },
                onSelectSleep = { mins ->
                    sleepTimerMinutes = mins
                    showSleepMenu = false
                }
            )
        } else {
            // Full-featured Video Player
            var brightnessFrac by remember {
                mutableFloatStateOf(
                    activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0f } ?: 0.5f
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
                                    exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L))
                                    hudMessage = "⏪ -10s"
                                } else {
                                    val target = exoPlayer.currentPosition + 10_000L
                                    exoPlayer.seekTo(if (duration > 0) target.coerceAtMost(duration) else target)
                                    hudMessage = "⏩ +10s"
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
                                } else {
                                    volumeFrac = (volumeFrac + delta).coerceIn(0f, 1.0f)
                                    audioManager?.setStreamVolume(
                                        AudioManager.STREAM_MUSIC,
                                        (volumeFrac * maxVol).toInt().coerceIn(0, maxVol),
                                        0
                                    )
                                    hudMessage = "Volume ${(volumeFrac * 100).toInt()}%"
                                }
                            }
                        )
                    }
            ) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            player = exoPlayer
                            this.resizeMode = resizeMode
                        }
                    },
                    update = { view ->
                        view.player = exoPlayer
                        view.resizeMode = resizeMode
                    },
                    modifier = Modifier.fillMaxSize()
                )

                if (isBuffering) {
                    CircularProgressIndicator(
                        color = SkybleColors.Brand,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }

                // Gesture / Action HUD pill
                AnimatedVisibility(
                    visible = hudMessage != null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    Surface(
                        color = Color(0xCC0A0D14),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val msg = hudMessage ?: ""
                            if (msg.startsWith("Brightness")) {
                                Icon(Icons.Default.BrightnessHigh, contentDescription = null, tint = SkybleColors.Amber)
                            } else if (msg.startsWith("Volume")) {
                                Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, tint = SkybleColors.Sky)
                            }
                            Text(
                                text = msg,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                        }
                    }
                }

                // Controls overlay
                AnimatedVisibility(
                    visible = controlsVisible,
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
                                color = Color(0xAA0A0D14),
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .clickable { isLocked = false }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(Icons.Default.LockOpen, contentDescription = "Unlock", tint = Color.White)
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
                                            Color(0xBB000000),
                                            Color.Transparent,
                                            Color(0xCC000000)
                                        )
                                    )
                                )
                                .then(if (!isFullscreen) Modifier.statusBarsPadding().navigationBarsPadding() else Modifier)
                        ) {
                            // Top bar
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.TopCenter)
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = {
                                        if (isFullscreen) isFullscreen = false else onClose()
                                    },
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
                                    if (currentItem.subtitle.isNotEmpty()) {
                                        Text(
                                            text = currentItem.subtitle,
                                            color = SkybleColors.Muted,
                                            fontSize = 11.sp,
                                            maxLines = 1
                                        )
                                    }
                                }
                                IconButton(onClick = { audioStudioMode = true }) {
                                    Icon(
                                        imageVector = Icons.Default.Headphones,
                                        contentDescription = "Audio Mode",
                                        tint = Color.White
                                    )
                                }
                                if (Build.VERSION.SDK_INT >= 26 && activity != null) {
                                    IconButton(
                                        onClick = {
                                            try {
                                                val params = PictureInPictureParams.Builder()
                                                    .setAspectRatio(Rational(16, 9))
                                                    .build()
                                                activity.enterPictureInPictureMode(params)
                                            } catch (_: Exception) {
                                            }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PictureInPictureAlt,
                                            contentDescription = "Picture in Picture",
                                            tint = Color.White
                                        )
                                    }
                                }
                                IconButton(onClick = { isLocked = true }) {
                                    Icon(
                                        imageVector = Icons.Default.Lock,
                                        contentDescription = "Lock Screen",
                                        tint = Color.White
                                    )
                                }
                            }

                            // Center transport buttons
                            Row(
                                modifier = Modifier.align(Alignment.Center),
                                horizontalArrangement = Arrangement.spacedBy(24.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (playlist.size > 1) {
                                    IconButton(
                                        onClick = { if (currentIndex > 0) currentIndex-- },
                                        enabled = currentIndex > 0
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.SkipPrevious,
                                            contentDescription = "Previous",
                                            tint = if (currentIndex > 0) Color.White else Color.Gray,
                                            modifier = Modifier.size(34.dp)
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L))
                                        hudMessage = "⏪ -10s"
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.FastRewind,
                                        contentDescription = "Rewind 10s",
                                        tint = Color.White,
                                        modifier = Modifier.size(36.dp)
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(CircleShape)
                                        .background(SkybleColors.Brand)
                                        .clickable {
                                            if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                                        }
                                        .testTag("player_play_pause"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                        contentDescription = if (isPlaying) "Pause" else "Play",
                                        tint = Color.White,
                                        modifier = Modifier.size(36.dp)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        val target = exoPlayer.currentPosition + 10_000L
                                        exoPlayer.seekTo(if (duration > 0) target.coerceAtMost(duration) else target)
                                        hudMessage = "⏩ +10s"
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.FastForward,
                                        contentDescription = "Forward 10s",
                                        tint = Color.White,
                                        modifier = Modifier.size(36.dp)
                                    )
                                }
                                if (playlist.size > 1) {
                                    IconButton(
                                        onClick = { if (currentIndex < playlist.lastIndex) currentIndex++ },
                                        enabled = currentIndex < playlist.lastIndex
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.SkipNext,
                                            contentDescription = "Next",
                                            tint = if (currentIndex < playlist.lastIndex) Color.White else Color.Gray,
                                            modifier = Modifier.size(34.dp)
                                        )
                                    }
                                }
                            }

                            // Bottom seekbar & pro video controls
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.BottomCenter)
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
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
                                        text = formatTime(duration),
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Box {
                                            PlayerPillChip(
                                                icon = Icons.Default.Speed,
                                                label = "${playbackSpeed}x",
                                                onClick = { showSpeedMenu = true }
                                            )
                                            DropdownMenu(
                                                expanded = showSpeedMenu,
                                                onDismissRequest = { showSpeedMenu = false }
                                            ) {
                                                listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { sp ->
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

                                        PlayerPillChip(
                                            icon = Icons.Default.AspectRatio,
                                            label = when (resizeMode) {
                                                AspectRatioFrameLayout.RESIZE_MODE_FILL -> "Fill"
                                                AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "Zoom"
                                                else -> "Fit"
                                            },
                                            onClick = {
                                                resizeMode = when (resizeMode) {
                                                    AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                                    AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                                                    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                                                }
                                            }
                                        )

                                        PlayerPillChip(
                                            icon = if (repeatMode == Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                                            label = if (repeatMode == Player.REPEAT_MODE_ONE) "Loop On" else "Loop",
                                            active = repeatMode == Player.REPEAT_MODE_ONE,
                                            onClick = {
                                                repeatMode = if (repeatMode == Player.REPEAT_MODE_ONE) {
                                                    Player.REPEAT_MODE_OFF
                                                } else {
                                                    Player.REPEAT_MODE_ONE
                                                }
                                            }
                                        )
                                    }

                                    IconButton(
                                        onClick = { isFullscreen = !isFullscreen },
                                        modifier = Modifier.testTag("player_fullscreen_button")
                                    ) {
                                        Icon(
                                            imageVector = if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                            contentDescription = "Fullscreen",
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
    }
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
                    listOf(Color(0xFF1B0912), SkybleColors.Bg, Color(0xFF06080D))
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
                    text = "Skyble Audio Studio",
                    style = MaterialTheme.typography.titleMedium,
                    color = SkybleColors.Muted,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center
                )
                if (canSwitchToVideo) {
                    IconButton(onClick = onSwitchToVideo) {
                        Icon(
                            imageVector = Icons.Default.Videocam,
                            contentDescription = "Switch to Video",
                            tint = SkybleColors.Ink
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(48.dp))
                }
            }

            Spacer(modifier = Modifier.weight(0.5f))

            // Artwork Card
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
                            imageVector = Icons.Default.MusicNote,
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
                        imageVector = Icons.Default.Shuffle,
                        contentDescription = "Shuffle",
                        tint = if (shuffleEnabled) SkybleColors.Brand else SkybleColors.Muted
                    )
                }
                IconButton(onClick = onPrevious, enabled = hasPrev) {
                    Icon(
                        imageVector = Icons.Default.SkipPrevious,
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
                            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (isPlaying) "Pause" else "Play",
                            tint = Color.White,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                }
                IconButton(onClick = onNext, enabled = hasNext) {
                    Icon(
                        imageVector = Icons.Default.SkipNext,
                        contentDescription = "Next",
                        tint = if (hasNext) SkybleColors.Ink else SkybleColors.Subtle,
                        modifier = Modifier.size(34.dp)
                    )
                }
                IconButton(onClick = onCycleRepeat) {
                    Icon(
                        imageVector = if (repeatMode == Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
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
                    icon = Icons.Default.Speed,
                    label = "${playbackSpeed}x",
                    active = playbackSpeed != 1.0f,
                    onClick = onCycleSpeed
                )
                Spacer(modifier = Modifier.width(12.dp))
                Box {
                    PlayerPillChip(
                        icon = Icons.Default.Bedtime,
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
    icon: androidx.compose.ui.graphics.vector.ImageVector,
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
                fontWeight = FontWeight.SemiBold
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
