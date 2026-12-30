package com.skyble.tube.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skyble.tube.R
import com.skyble.tube.UpdateCheckUiState
import com.skyble.tube.data.AppSettings
import com.skyble.tube.data.AppThemeMode
import com.skyble.tube.data.AppUpdater
import com.skyble.tube.data.DecoderMode
import com.skyble.tube.ui.theme.SkybleColors

@Composable
fun SettingsScreen(
    settings: AppSettings,
    appVersion: String,
    updateState: UpdateCheckUiState,
    onSelectTheme: (AppThemeMode) -> Unit,
    onToggleMultiThread: (Boolean) -> Unit,
    onSelectThreadCount: (Int) -> Unit,
    onPickDownloadFolder: () -> Unit,
    onResetDownloadFolder: () -> Unit,
    onToggleNotifications: (Boolean) -> Unit,
    onSelectAudioBitrate: (Int) -> Unit,
    onToggleAutoSubtitles: (Boolean) -> Unit,
    onSelectDecoderMode: (DecoderMode) -> Unit,
    onCheckUpdates: () -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current

    BackHandler(onBack = onClose)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SkybleColors.Bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp)
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.horizontalGradient(
                            listOf(SkybleColors.Bg, SkybleColors.TopBarTint, SkybleColors.Bg)
                        )
                    )
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("settings_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = SkybleColors.Ink
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Settings",
                        style = MaterialTheme.typography.titleLarge,
                        color = SkybleColors.Ink
                    )
                    Text(
                        text = "Appearance · Downloads · Player & Subtitles · About",
                        fontSize = 11.sp,
                        color = SkybleColors.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. Theme
                item {
                    SettingsSectionCard(
                        icon = ImageVector.vectorResource(R.drawable.ic_palette),
                        title = "Appearance & Theme",
                        subtitle = "Switch between Dark Studio, Light Clean, or follow system theme"
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AppThemeMode.entries.forEach { mode ->
                                val selected = settings.themeMode == mode
                                SelectableChip(
                                    label = when (mode) {
                                        AppThemeMode.DARK -> "Dark"
                                        AppThemeMode.LIGHT -> "Light"
                                        AppThemeMode.SYSTEM -> "System"
                                    },
                                    selected = selected,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("theme_${mode.name.lowercase()}"),
                                    onClick = { onSelectTheme(mode) }
                                )
                            }
                        }
                    }
                }

                // 2. Multi-thread & Speed Engine
                item {
                    SettingsSectionCard(
                        icon = ImageVector.vectorResource(R.drawable.ic_bolt),
                        title = "Multi-Thread Download",
                        subtitle = "Split supported streams into parallel connections for maximum speed"
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (settings.multiThreadEnabled) {
                                        "Enabled (${settings.threadCount}x threads)"
                                    } else {
                                        "Single thread mode (1x)"
                                    },
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = SkybleColors.Ink
                                )
                                Text(
                                    text = "Automatically falls back if a server restricts parallel connections",
                                    fontSize = 11.sp,
                                    color = SkybleColors.Muted
                                )
                            }
                            Switch(
                                checked = settings.multiThreadEnabled,
                                onCheckedChange = onToggleMultiThread,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = SkybleColors.Brand
                                ),
                                modifier = Modifier.testTag("multi_thread_switch")
                            )
                        }

                        if (settings.multiThreadEnabled) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf(2, 4, 6, 8).forEach { count ->
                                    SelectableChip(
                                        label = "${count}x",
                                        selected = settings.threadCount == count,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("thread_count_$count"),
                                        onClick = { onSelectThreadCount(count) }
                                    )
                                }
                            }
                        }
                    }
                }

                // 3. Download Folder
                item {
                    SettingsSectionCard(
                        icon = ImageVector.vectorResource(R.drawable.ic_folder_open),
                        title = "Download Folder",
                        subtitle = "Choose where downloaded videos and audio are saved"
                    ) {
                        Surface(
                            color = SkybleColors.SurfaceElevated,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, SkybleColors.Line),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Current Location",
                                        fontSize = 11.sp,
                                        color = SkybleColors.Muted
                                    )
                                    Text(
                                        text = settings.downloadFolderLabel,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = SkybleColors.Ink,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                PillActionChip(
                                    text = "Change",
                                    backgroundColor = SkybleColors.Brand,
                                    textColor = Color.White,
                                    modifier = Modifier.testTag("change_folder_button"),
                                    onClick = onPickDownloadFolder
                                )
                            }
                        }
                        if (settings.downloadFolderUri.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            PillActionChip(
                                text = "Reset to Default Downloads",
                                backgroundColor = SkybleColors.SurfaceMuted,
                                textColor = SkybleColors.Muted,
                                onClick = onResetDownloadFolder
                            )
                        }
                    }
                }

                // 4. Background Notification & Audio Quality
                item {
                    SettingsSectionCard(
                        icon = Icons.Default.Notifications,
                        title = "Background & Audio Preferences",
                        subtitle = "Keep downloads active in background with live progress notifications"
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Download Progress Notifications",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = SkybleColors.Ink
                                )
                                Text(
                                    text = "Show live percentage, speed, and Cancel button in status bar",
                                    fontSize = 11.sp,
                                    color = SkybleColors.Muted
                                )
                            }
                            Switch(
                                checked = settings.showNotifications,
                                onCheckedChange = onToggleNotifications,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = SkybleColors.Emerald
                                ),
                                modifier = Modifier.testTag("notifications_switch")
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Preferred Audio Quality",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = SkybleColors.Muted
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(320, 192, 128).forEach { kbps ->
                                SelectableChip(
                                    label = "$kbps kbps",
                                    selected = settings.preferredAudioKbps == kbps,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onSelectAudioBitrate(kbps) }
                                )
                            }
                        }
                    }
                }

                // 4b. Video Player & Subtitles
                item {
                    SettingsSectionCard(
                        icon = ImageVector.vectorResource(R.drawable.ic_subtitles),
                        title = "Player & Subtitles",
                        subtitle = "Automatic SRT caption saving and hardware/software video decoding"
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Auto-Download Subtitles (.srt)",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = SkybleColors.Ink
                                )
                                Text(
                                    text = "Save matching captions alongside every downloaded video when available",
                                    fontSize = 11.sp,
                                    color = SkybleColors.Muted
                                )
                            }
                            Switch(
                                checked = settings.autoDownloadSubtitles,
                                onCheckedChange = onToggleAutoSubtitles,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = SkybleColors.Brand
                                ),
                                modifier = Modifier.testTag("auto_subtitles_switch")
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Default Video Decoder",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = SkybleColors.Muted
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            DecoderMode.entries.forEach { mode ->
                                SelectableChip(
                                    label = when (mode) {
                                        DecoderMode.AUTO -> "Auto"
                                        DecoderMode.HW -> "HW"
                                        DecoderMode.SW -> "SW"
                                    },
                                    selected = settings.decoderMode == mode,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("decoder_mode_${mode.name.lowercase()}"),
                                    onClick = { onSelectDecoderMode(mode) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = settings.decoderMode.subtitle,
                            fontSize = 11.sp,
                            color = SkybleColors.Muted
                        )
                    }
                }

                // 5. About Cryndal Tube
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = SkybleColors.Surface,
                        border = BorderStroke(1.dp, SkybleColors.Line),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Image(
                                    painter = painterResource(id = R.drawable.cryndal_icon_prism),
                                    contentDescription = "Cryndal Tube Logo",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .border(1.dp, SkybleColors.Brand.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Cryndal Tube",
                                        style = MaterialTheme.typography.titleLarge,
                                        color = SkybleColors.Ink
                                    )
                                    Text(
                                        text = "by Cryndal Software",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = SkybleColors.BrandGlow
                                    )
                                }
                                Surface(
                                    color = SkybleColors.BrandSoft,
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = "v$appVersion",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = SkybleColors.BrandGlow,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "Powered by NewPipeExtractor & OkHttp for 4K video, auto-saved SRT subtitles, and 320 kbps audio downloads — plus a built-in HW/SW media player.",
                                fontSize = 12.sp,
                                color = SkybleColors.Muted
                            )
                            Spacer(modifier = Modifier.height(10.dp))

                            AboutMetaRow(
                                label = "Website",
                                value = "cryndal.xyz",
                                tag = "settings_about_website",
                                onClick = { AppUpdater.open(context, AppUpdater.SITE) }
                            )
                            AboutMetaRow(
                                label = "Source Repo",
                                value = "github.com/cryndal-software/cryndal-tube",
                                tag = "settings_about_github",
                                onClick = { AppUpdater.open(context, AppUpdater.REPO) }
                            )

                            if (updateState !is UpdateCheckUiState.Idle) {
                                Spacer(modifier = Modifier.height(10.dp))
                                val (statusMsg, statusColor) = when (updateState) {
                                    UpdateCheckUiState.Idle -> "" to SkybleColors.Muted
                                    UpdateCheckUiState.Checking ->
                                        "Checking GitHub for new releases…" to SkybleColors.Muted
                                    UpdateCheckUiState.Failed ->
                                        "Could not check updates. Verify your internet connection." to SkybleColors.Bad
                                    UpdateCheckUiState.UpToDate ->
                                        "You are running the latest version." to SkybleColors.Emerald
                                    is UpdateCheckUiState.Available ->
                                        "New version ${updateState.version} is available!" to SkybleColors.Ink
                                }
                                Text(
                                    text = statusMsg,
                                    fontSize = 12.sp,
                                    color = statusColor,
                                    modifier = Modifier.testTag("settings_update_status")
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val isChecking = updateState is UpdateCheckUiState.Checking
                                PillActionChip(
                                    text = if (isChecking) "Checking…" else "Check for Updates",
                                    backgroundColor = SkybleColors.SurfaceMuted,
                                    textColor = SkybleColors.Ink,
                                    enabled = !isChecking,
                                    modifier = Modifier.testTag("settings_check_updates_button"),
                                    onClick = onCheckUpdates
                                )
                                if (updateState is UpdateCheckUiState.Available) {
                                    PillActionChip(
                                        text = "Download Update",
                                        backgroundColor = SkybleColors.Brand,
                                        textColor = Color.White,
                                        onClick = {
                                            AppUpdater.open(
                                                context,
                                                updateState.apkUrl ?: AppUpdater.RELEASES
                                            )
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                item { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = SkybleColors.Surface,
        border = BorderStroke(1.dp, SkybleColors.Line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(SkybleColors.BrandSoft),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = SkybleColors.BrandGlow,
                        modifier = Modifier.size(18.dp)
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
            }
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun SelectableChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) SkybleColors.Brand else SkybleColors.SurfaceElevated)
            .border(
                1.dp,
                if (selected) SkybleColors.Brand else SkybleColors.Line,
                RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = if (selected) Color.White else SkybleColors.Ink,
            maxLines = 1
        )
    }
}

@Composable
private fun AboutMetaRow(
    label: String,
    value: String,
    tag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = SkybleColors.Muted,
            modifier = Modifier.width(88.dp)
        )
        Text(
            text = value,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = SkybleColors.BrandGlow,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Icon(
            imageVector = ImageVector.vectorResource(R.drawable.ic_open_in_new),
            contentDescription = "Open link",
            tint = SkybleColors.Muted,
            modifier = Modifier.size(16.dp)
        )
    }
}
