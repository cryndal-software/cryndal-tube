package com.skyble.tube.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.TrackGroup
import com.skyble.tube.R
import com.skyble.tube.data.DecoderMode
import com.skyble.tube.model.PlayerMediaItem
import com.skyble.tube.model.PlayerQualityOption
import com.skyble.tube.model.SubtitleOption
import com.skyble.tube.ui.theme.SkybleColors

data class MediaTrackChoice(
    val group: TrackGroup,
    val trackIndex: Int,
    val title: String,
    val subtitle: String,
    val isSelected: Boolean,
    val isSupported: Boolean
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioTrackSelectionSheet(
    tracks: List<MediaTrackChoice>,
    isAudioDisabled: Boolean,
    externalAudioName: String?,
    canSwitchAudioStudio: Boolean,
    onSelectTrack: (MediaTrackChoice) -> Unit,
    onDisableAudio: () -> Unit,
    onPickExternalAudio: () -> Unit,
    onClearExternalAudio: () -> Unit,
    onSwitchAudioStudio: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SkybleColors.Surface,
        contentColor = SkybleColors.Ink
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            SheetHeader(
                icon = ImageVector.vectorResource(R.drawable.ic_audiotrack),
                title = "Audio Track Selection",
                subtitle = "Choose embedded audio track, mute, or load an external audio file",
                onDismiss = onDismiss
            )

            Spacer(modifier = Modifier.height(12.dp))

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(tracks) { _, item ->
                    TrackOptionRow(
                        title = item.title,
                        subtitle = item.subtitle,
                        selected = item.isSelected && !isAudioDisabled,
                        enabled = item.isSupported,
                        onClick = {
                            onSelectTrack(item)
                            onDismiss()
                        }
                    )
                }

                item {
                    TrackOptionRow(
                        title = "Disable Audio (Mute Track)",
                        subtitle = "Play video without audio output",
                        selected = isAudioDisabled,
                        enabled = true,
                        onClick = {
                            onDisableAudio()
                            onDismiss()
                        }
                    )
                }

                if (externalAudioName != null) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = SkybleColors.EmeraldSoft,
                            border = BorderStroke(1.dp, SkybleColors.Emerald.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = ImageVector.vectorResource(R.drawable.ic_headphones),
                                    contentDescription = null,
                                    tint = SkybleColors.Emerald
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "External Audio Active",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = SkybleColors.Ink
                                    )
                                    Text(
                                        text = externalAudioName,
                                        fontSize = 11.sp,
                                        color = SkybleColors.Muted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                PillActionChip(
                                    text = "Remove",
                                    backgroundColor = SkybleColors.BadSoft,
                                    textColor = SkybleColors.Bad,
                                    onClick = {
                                        onClearExternalAudio()
                                        onDismiss()
                                    }
                                )
                            }
                        }
                    }
                }

                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            color = SkybleColors.BrandSoft,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, SkybleColors.Brand.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    onDismiss()
                                    onPickExternalAudio()
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = ImageVector.vectorResource(R.drawable.ic_folder_open),
                                    contentDescription = null,
                                    tint = SkybleColors.BrandGlow,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "External Audio",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SkybleColors.BrandGlow
                                )
                            }
                        }

                        if (canSwitchAudioStudio) {
                            Surface(
                                color = SkybleColors.SurfaceElevated,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, SkybleColors.Line),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        onDismiss()
                                        onSwitchAudioStudio()
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = ImageVector.vectorResource(R.drawable.ic_headphones),
                                        contentDescription = null,
                                        tint = SkybleColors.Ink,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Audio Studio",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = SkybleColors.Ink
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubtitleSelectionSheet(
    tracks: List<MediaTrackChoice>,
    streamSubtitles: List<SubtitleOption>,
    activeStreamSubtitleUrl: String?,
    isLoadingRemoteSub: Boolean,
    isSubtitlesDisabled: Boolean,
    externalSubtitleName: String?,
    textScale: Float,
    backgroundEnabled: Boolean,
    onSelectTrack: (MediaTrackChoice) -> Unit,
    onSelectStreamSubtitle: (SubtitleOption) -> Unit,
    onDisableSubtitles: () -> Unit,
    onPickExternalSubtitle: () -> Unit,
    onClearExternalSubtitle: () -> Unit,
    onSelectTextScale: (Float) -> Unit,
    onToggleBackground: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SkybleColors.Surface,
        contentColor = SkybleColors.Ink
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            SheetHeader(
                icon = ImageVector.vectorResource(R.drawable.ic_subtitles),
                title = "Subtitles & Captions",
                subtitle = if (isLoadingRemoteSub) {
                    "Loading caption track…"
                } else {
                    "Embedded, online captions, or local .srt / .vtt / .ass files"
                },
                onDismiss = onDismiss
            )
            Spacer(modifier = Modifier.height(10.dp))

            // Subtitle Style quick bar (Size + Background)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = SkybleColors.SurfaceElevated,
                border = BorderStroke(1.dp, SkybleColors.Line),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Size",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = SkybleColors.Muted
                    )
                    listOf(0.85f to "S", 1.0f to "M", 1.2f to "L", 1.45f to "XL").forEach { (scale, label) ->
                        val active = kotlin.math.abs(textScale - scale) < 0.08f
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (active) SkybleColors.Brand else SkybleColors.SurfaceMuted,
                            modifier = Modifier
                                .clickable { onSelectTextScale(scale) }
                        ) {
                            Text(
                                text = label,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (active) Color.White else SkybleColors.Ink,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (backgroundEnabled) SkybleColors.BrandSoft else SkybleColors.SurfaceMuted,
                        border = BorderStroke(
                            1.dp,
                            if (backgroundEnabled) SkybleColors.Brand.copy(alpha = 0.5f) else SkybleColors.Line
                        ),
                        modifier = Modifier.clickable { onToggleBackground(!backgroundEnabled) }
                    ) {
                        Text(
                            text = if (backgroundEnabled) "Box On" else "Box Off",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (backgroundEnabled) SkybleColors.BrandGlow else SkybleColors.Muted,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 330.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    TrackOptionRow(
                        title = "Off (Hide Subtitles)",
                        subtitle = "No captions displayed",
                        selected = isSubtitlesDisabled || (tracks.none { it.isSelected } && activeStreamSubtitleUrl == null),
                        enabled = true,
                        onClick = {
                            onDisableSubtitles()
                            onDismiss()
                        }
                    )
                }

                if (externalSubtitleName != null) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = SkybleColors.EmeraldSoft,
                            border = BorderStroke(1.dp, SkybleColors.Emerald.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = ImageVector.vectorResource(R.drawable.ic_subtitles),
                                    contentDescription = null,
                                    tint = SkybleColors.Emerald,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Active Subtitle File",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = SkybleColors.Ink
                                    )
                                    Text(
                                        text = externalSubtitleName,
                                        fontSize = 11.sp,
                                        color = SkybleColors.Muted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                PillActionChip(
                                    text = "Remove",
                                    backgroundColor = SkybleColors.BadSoft,
                                    textColor = SkybleColors.Bad,
                                    onClick = {
                                        onClearExternalSubtitle()
                                        onDismiss()
                                    }
                                )
                            }
                        }
                    }
                }

                itemsIndexed(tracks) { _, item ->
                    TrackOptionRow(
                        title = item.title,
                        subtitle = item.subtitle.ifEmpty { "Embedded / Loaded Track" },
                        selected = item.isSelected && !isSubtitlesDisabled,
                        enabled = item.isSupported,
                        onClick = {
                            onSelectTrack(item)
                            onDismiss()
                        }
                    )
                }

                if (streamSubtitles.isNotEmpty()) {
                    item {
                        Text(
                            text = "ONLINE CAPTIONS (${streamSubtitles.size})",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = SkybleColors.Muted,
                            modifier = Modifier.padding(top = 6.dp, start = 4.dp)
                        )
                    }
                    itemsIndexed(streamSubtitles) { _, sub ->
                        val active = activeStreamSubtitleUrl == sub.url && !isSubtitlesDisabled
                        TrackOptionRow(
                            title = sub.label,
                            subtitle = if (sub.isAutoGenerated) {
                                "${sub.languageCode.uppercase()} · Auto-generated SRT"
                            } else {
                                "${sub.languageCode.uppercase()} · SRT Caption"
                            },
                            selected = active,
                            enabled = true,
                            onClick = {
                                onSelectStreamSubtitle(sub)
                                onDismiss()
                            }
                        )
                    }
                }

                item {
                    Surface(
                        color = SkybleColors.BrandSoft,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, SkybleColors.Brand.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onDismiss()
                                onPickExternalSubtitle()
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = ImageVector.vectorResource(R.drawable.ic_folder_open),
                                contentDescription = null,
                                tint = SkybleColors.BrandGlow,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Load External Subtitle (.srt / .vtt / .ass)",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = SkybleColors.BrandGlow
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DecoderModeSheet(
    currentMode: DecoderMode,
    activeCodecName: String,
    activeIsSoftware: Boolean,
    onSelectMode: (DecoderMode) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SkybleColors.Surface,
        contentColor = SkybleColors.Ink
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            SheetHeader(
                icon = ImageVector.vectorResource(R.drawable.ic_bolt),
                title = "Video Decoder (HW / SW)",
                subtitle = if (activeCodecName.isNotEmpty()) {
                    "Active: ${if (activeIsSoftware) "SW" else "HW"} · $activeCodecName"
                } else {
                    "Switch between Hardware GPU and Software CPU decoding"
                },
                onDismiss = onDismiss
            )
            Spacer(modifier = Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DecoderMode.entries.forEach { mode ->
                    TrackOptionRow(
                        title = mode.title,
                        subtitle = mode.subtitle,
                        selected = mode == currentMode,
                        enabled = true,
                        onClick = {
                            onSelectMode(mode)
                            onDismiss()
                        }
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoQualitySheet(
    options: List<PlayerQualityOption>,
    currentLabel: String,
    onSelectQuality: (PlayerQualityOption) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SkybleColors.Surface,
        contentColor = SkybleColors.Ink
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            SheetHeader(
                icon = ImageVector.vectorResource(R.drawable.ic_hd),
                title = "Streaming Resolution",
                subtitle = "Switch playback quality while keeping your position",
                onDismiss = onDismiss
            )
            Spacer(modifier = Modifier.height(12.dp))
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(options) { _, opt ->
                    TrackOptionRow(
                        title = opt.label,
                        subtitle = if (opt.audioUrl.isEmpty()) "Direct Stream" else "HD Video + Audio",
                        selected = opt.label == currentLabel,
                        enabled = true,
                        onClick = {
                            onSelectQuality(opt)
                            onDismiss()
                        }
                    )
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistQueueSheet(
    playlist: List<PlayerMediaItem>,
    currentIndex: Int,
    onSelectIndex: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SkybleColors.Surface,
        contentColor = SkybleColors.Ink
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            SheetHeader(
                icon = ImageVector.vectorResource(R.drawable.ic_playlist_play),
                title = "Up Next Queue (${playlist.size})",
                subtitle = "Tap any item to jump immediately",
                onDismiss = onDismiss
            )
            Spacer(modifier = Modifier.height(12.dp))
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(playlist) { idx, item ->
                    val active = idx == currentIndex
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (active) SkybleColors.BrandSoft else SkybleColors.SurfaceElevated,
                        border = BorderStroke(
                            1.dp,
                            if (active) SkybleColors.Brand else SkybleColors.Line
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelectIndex(idx)
                                onDismiss()
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(if (active) SkybleColors.Brand else SkybleColors.SurfaceMuted),
                                contentAlignment = Alignment.Center
                            ) {
                                if (active) {
                                    Icon(
                                        imageVector = Icons.Default.PlayArrow,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                } else {
                                    Text(
                                        text = "${idx + 1}",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = SkybleColors.Ink
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SkybleColors.Ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (item.subtitle.isNotEmpty()) {
                                    Text(
                                        text = item.subtitle,
                                        fontSize = 11.sp,
                                        color = SkybleColors.Muted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

@Composable
private fun SheetHeader(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onDismiss: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(SkybleColors.BrandSoft),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = SkybleColors.BrandGlow,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = SkybleColors.Ink
            )
            Text(
                text = subtitle,
                fontSize = 11.sp,
                color = SkybleColors.Muted
            )
        }
        IconButton(onClick = onDismiss) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Close",
                tint = SkybleColors.Muted
            )
        }
    }
}

@Composable
private fun TrackOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) SkybleColors.BrandSoft else SkybleColors.SurfaceElevated,
        border = BorderStroke(
            1.dp,
            if (selected) SkybleColors.Brand else SkybleColors.Line
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (enabled) SkybleColors.Ink else SkybleColors.Subtle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle.isNotEmpty()) {
                    Text(
                        text = if (enabled) subtitle else "$subtitle · Unsupported format",
                        fontSize = 11.sp,
                        color = SkybleColors.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(SkybleColors.Brand),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "Selected",
                        tint = Color.White,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
    }
}
