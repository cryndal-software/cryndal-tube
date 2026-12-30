package com.skyble.tube.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.skyble.tube.R
import com.skyble.tube.data.AppUpdater
import com.skyble.tube.ui.theme.SkybleColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

private enum class UpdatePopupPhase {
    OFFER,
    DOWNLOADING,
    NEEDS_PERMISSION,
    READY_TO_INSTALL,
    ERROR
}

@Composable
fun InAppUpdateDialog(
    version: String,
    currentVersion: String,
    apkUrl: String?,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var phase by remember(version) { mutableStateOf(UpdatePopupPhase.OFFER) }
    var progressPct by remember(version) { mutableIntStateOf(0) }
    var downloadedBytes by remember(version) { mutableLongStateOf(0L) }
    var totalBytes by remember(version) { mutableLongStateOf(-1L) }
    var downloadedApk by remember(version) { mutableStateOf<File?>(null) }
    var errorMessage by remember(version) { mutableStateOf<String?>(null) }
    var awaitingPermissionReturn by remember(version) { mutableStateOf(false) }

    val cancelFlag = remember(version) { AtomicBoolean(false) }

    DisposableEffect(Unit) {
        onDispose {
            cancelFlag.set(true)
        }
    }

    fun launchInstall(apk: File) {
        if (!AppUpdater.canRequestPackageInstalls(context)) {
            awaitingPermissionReturn = true
            phase = UpdatePopupPhase.NEEDS_PERMISSION
            return
        }
        val launched = AppUpdater.installApk(context, apk)
        if (launched) {
            phase = UpdatePopupPhase.READY_TO_INSTALL
        } else {
            errorMessage = "Could not open the Android installer for this APK."
            phase = UpdatePopupPhase.ERROR
        }
    }

    // Resume straight into installation once user enables "Install unknown apps" in Settings
    DisposableEffect(lifecycleOwner, downloadedApk, awaitingPermissionReturn) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && awaitingPermissionReturn) {
                val apk = downloadedApk
                if (apk != null && apk.isFile && AppUpdater.canRequestPackageInstalls(context)) {
                    awaitingPermissionReturn = false
                    launchInstall(apk)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    fun startDownload() {
        cancelFlag.set(false)
        errorMessage = null
        progressPct = 0
        downloadedBytes = 0L
        totalBytes = -1L
        phase = UpdatePopupPhase.DOWNLOADING

        scope.launch {
            val resolvedUrl = withContext(Dispatchers.IO) {
                apkUrl?.takeIf { it.isNotBlank() } ?: AppUpdater.resolveApkUrlBlocking(version)
            }
            if (cancelFlag.get()) {
                phase = UpdatePopupPhase.OFFER
                return@launch
            }
            if (resolvedUrl.isNullOrBlank()) {
                errorMessage = "APK link not found for v$version."
                phase = UpdatePopupPhase.ERROR
                return@launch
            }
            val file = withContext(Dispatchers.IO) {
                AppUpdater.downloadApkBlocking(
                    ctx = context.applicationContext,
                    apkUrl = resolvedUrl,
                    version = version,
                    onProgress = { p ->
                        downloadedBytes = p.downloadedBytes
                        totalBytes = p.totalBytes
                        progressPct = p.percent
                    },
                    isCancelled = { cancelFlag.get() }
                )
            }
            if (cancelFlag.get()) {
                phase = UpdatePopupPhase.OFFER
                return@launch
            }
            if (file == null || !file.isFile) {
                errorMessage = "Download failed. Check your connection and try again."
                phase = UpdatePopupPhase.ERROR
                return@launch
            }
            downloadedApk = file
            launchInstall(file)
        }
    }

    val isDownloading = phase == UpdatePopupPhase.DOWNLOADING

    AlertDialog(
        onDismissRequest = {
            if (!isDownloading) onDismiss()
        },
        properties = DialogProperties(
            dismissOnBackPress = !isDownloading,
            dismissOnClickOutside = !isDownloading
        ),
        containerColor = SkybleColors.Surface,
        titleContentColor = SkybleColors.Ink,
        textContentColor = SkybleColors.Muted,
        icon = {
            Icon(
                imageVector = ImageVector.vectorResource(
                    if (phase == UpdatePopupPhase.READY_TO_INSTALL) R.drawable.ic_download
                    else R.drawable.ic_bolt
                ),
                contentDescription = null,
                tint = if (phase == UpdatePopupPhase.READY_TO_INSTALL) SkybleColors.Emerald else SkybleColors.BrandGlow,
                modifier = Modifier.size(30.dp)
            )
        },
        title = {
            Text(
                text = when (phase) {
                    UpdatePopupPhase.OFFER -> "Update Available · v$version"
                    UpdatePopupPhase.DOWNLOADING -> "Downloading v$version…"
                    UpdatePopupPhase.NEEDS_PERMISSION -> "Allow App Install"
                    UpdatePopupPhase.READY_TO_INSTALL -> "Ready to Install · v$version"
                    UpdatePopupPhase.ERROR -> "Update Interrupted"
                },
                style = MaterialTheme.typography.titleLarge,
                color = SkybleColors.Ink
            )
        },
        text = {
            when (phase) {
                UpdatePopupPhase.OFFER -> {
                    Text(
                        text = "A newer release of Cryndal Tube is available (you have v$currentVersion). Download and install it right here without leaving this screen.",
                        fontSize = 13.sp,
                        color = SkybleColors.Muted
                    )
                }
                UpdatePopupPhase.DOWNLOADING -> {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = formatBytesProgress(downloadedBytes, totalBytes),
                                fontSize = 12.sp,
                                color = SkybleColors.Muted
                            )
                            Surface(
                                color = SkybleColors.BrandSoft,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = if (totalBytes > 0L) "$progressPct%" else "…",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SkybleColors.BrandGlow,
                                    modifier = Modifier
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                        .testTag("update_download_percent")
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        if (totalBytes > 0L) {
                            LinearProgressIndicator(
                                progress = { (progressPct / 100f).coerceIn(0f, 1f) },
                                color = SkybleColors.Brand,
                                trackColor = SkybleColors.SurfaceMuted,
                                strokeCap = StrokeCap.Round,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .testTag("update_download_progress")
                            )
                        } else {
                            LinearProgressIndicator(
                                color = SkybleColors.Brand,
                                trackColor = SkybleColors.SurfaceMuted,
                                strokeCap = StrokeCap.Round,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .testTag("update_download_progress")
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "The installer will open automatically once the download finishes.",
                            fontSize = 11.sp,
                            color = SkybleColors.Muted
                        )
                    }
                }
                UpdatePopupPhase.NEEDS_PERMISSION -> {
                    Text(
                        text = "v$version is downloaded! Enable \"Install unknown apps\" for Cryndal Tube to finish updating.",
                        fontSize = 13.sp,
                        color = SkybleColors.Muted
                    )
                }
                UpdatePopupPhase.READY_TO_INSTALL -> {
                    Text(
                        text = "v$version has been downloaded. Tap Install Now if the Android installer didn't open automatically.",
                        fontSize = 13.sp,
                        color = SkybleColors.Muted
                    )
                }
                UpdatePopupPhase.ERROR -> {
                    Text(
                        text = errorMessage ?: "Unable to download the update right now.",
                        fontSize = 13.sp,
                        color = SkybleColors.Bad
                    )
                }
            }
        },
        confirmButton = {
            when (phase) {
                UpdatePopupPhase.OFFER -> {
                    Button(
                        onClick = { startDownload() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SkybleColors.Brand,
                            contentColor = Color.White
                        ),
                        modifier = Modifier.testTag("update_now_button")
                    ) {
                        Text("Update Now", fontWeight = FontWeight.Bold)
                    }
                }
                UpdatePopupPhase.DOWNLOADING -> {
                    PillActionChip(
                        text = "Cancel",
                        backgroundColor = SkybleColors.SurfaceMuted,
                        textColor = SkybleColors.Ink,
                        modifier = Modifier.testTag("update_cancel_button"),
                        onClick = {
                            cancelFlag.set(true)
                            phase = UpdatePopupPhase.OFFER
                        }
                    )
                }
                UpdatePopupPhase.NEEDS_PERMISSION -> {
                    Button(
                        onClick = {
                            awaitingPermissionReturn = true
                            AppUpdater.openUnknownSourcesSettings(context)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SkybleColors.Brand,
                            contentColor = Color.White
                        ),
                        modifier = Modifier.testTag("update_allow_install_button")
                    ) {
                        Text("Allow & Install", fontWeight = FontWeight.Bold)
                    }
                }
                UpdatePopupPhase.READY_TO_INSTALL -> {
                    Button(
                        onClick = {
                            val apk = downloadedApk
                            if (apk != null && apk.isFile) {
                                launchInstall(apk)
                            } else {
                                startDownload()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SkybleColors.Emerald,
                            contentColor = Color.White
                        ),
                        modifier = Modifier.testTag("update_install_now_button")
                    ) {
                        Text("Install Now", fontWeight = FontWeight.Bold)
                    }
                }
                UpdatePopupPhase.ERROR -> {
                    Button(
                        onClick = { startDownload() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SkybleColors.Brand,
                            contentColor = Color.White
                        ),
                        modifier = Modifier.testTag("update_retry_button")
                    ) {
                        Text("Retry", fontWeight = FontWeight.Bold)
                    }
                }
            }
        },
        dismissButton = {
            when (phase) {
                UpdatePopupPhase.DOWNLOADING -> Unit
                UpdatePopupPhase.ERROR -> {
                    PillActionChip(
                        text = "Browser",
                        backgroundColor = SkybleColors.SurfaceMuted,
                        textColor = SkybleColors.Ink,
                        modifier = Modifier.testTag("update_browser_button"),
                        onClick = {
                            AppUpdater.open(context, apkUrl ?: AppUpdater.RELEASES)
                            onDismiss()
                        }
                    )
                }
                else -> {
                    PillActionChip(
                        text = if (phase == UpdatePopupPhase.READY_TO_INSTALL) "Close" else "Later",
                        backgroundColor = SkybleColors.SurfaceMuted,
                        textColor = SkybleColors.Ink,
                        modifier = Modifier.testTag("update_dismiss_button"),
                        onClick = onDismiss
                    )
                }
            }
        }
    )
}

private fun formatBytesProgress(downloaded: Long, total: Long): String {
    val dlMb = downloaded / (1024.0 * 1024.0)
    return if (total > 0L) {
        val totalMb = total / (1024.0 * 1024.0)
        String.format(Locale.US, "%.1f MB / %.1f MB", dlMb, totalMb)
    } else {
        String.format(Locale.US, "%.1f MB", dlMb)
    }
}
