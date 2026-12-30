package com.skyble.tube

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.skyble.tube.data.AppUpdater
import com.skyble.tube.data.DownloadCoordinator
import com.skyble.tube.data.SettingsStore
import com.skyble.tube.data.SocialExtractor
import com.skyble.tube.data.TubeResolver
import com.skyble.tube.data.UpdateCheckResult
import com.skyble.tube.model.ResolutionResult
import com.skyble.tube.model.StreamOption
import com.skyble.tube.ui.InAppUpdateDialog
import com.skyble.tube.ui.PillActionChip
import com.skyble.tube.ui.QualityPickerSheetContent
import com.skyble.tube.ui.theme.SkybleColors
import com.skyble.tube.ui.theme.SkybleTubeTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Floating translucent popup activity shown over Facebook, YouTube, Instagram, etc.
 * when the user taps Share -> Cryndal Tube (ACTION_SEND or com.skyble.tube.DOWNLOAD).
 */
class SharePopupActivity : ComponentActivity() {

    private var pendingOption: StreamOption? = null
    private var pendingResult: ResolutionResult? = null
    private var promptedNotification = false
    private var updatePopupVisible = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val opt = pendingOption
        val res = pendingResult
        pendingOption = null
        pendingResult = null
        if (granted) {
            if (opt != null && res != null) {
                triggerDownload(opt, res)
            }
        } else {
            Toast.makeText(this, "Storage permission is required", Toast.LENGTH_SHORT).show()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(
                this,
                "Notification permission denied · Downloads will still run",
                Toast.LENGTH_SHORT
            ).show()
        }
        val opt = pendingOption
        val res = pendingResult
        pendingOption = null
        pendingResult = null
        if (opt != null && res != null) {
            triggerDownload(opt, res)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DownloadCoordinator.init(applicationContext)
        val settings = SettingsStore.init(applicationContext)

        val sharedUrl = extractUrl(intent)
        if (sharedUrl.isNullOrBlank()) {
            Toast.makeText(this, "No supported video link found", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        if (savedInstanceState == null && Build.VERSION.SDK_INT >= 33 && !hasNotificationPermission()) {
            promptedNotification = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent {
            SkybleTubeTheme(themeMode = settings.themeMode) {
                var loading by remember { mutableStateOf(true) }
                var error by remember { mutableStateOf<String?>(null) }
                var resolved by remember { mutableStateOf<ResolutionResult?>(null) }
                var audioFilter by remember { mutableStateOf(false) }
                val currentVersion = remember { AppUpdater.currentVersion(applicationContext) }
                var updateOffer by remember { mutableStateOf<UpdateCheckResult?>(null) }

                LaunchedEffect(Unit) {
                    val result = withContext(Dispatchers.IO) {
                        try {
                            AppUpdater.checkBlocking(currentVersion)
                        } catch (_: Throwable) {
                            null
                        }
                    }
                    if (result != null && !result.latestVersion.isNullOrBlank()) {
                        updatePopupVisible = true
                        updateOffer = result
                    }
                }

                LaunchedEffect(sharedUrl) {
                    loading = true
                    error = null
                    val res = withContext(Dispatchers.IO) {
                        try {
                            SocialExtractor.resolve(sharedUrl)
                        } catch (_: Throwable) {
                            null
                        }
                    }
                    loading = false
                    if (res == null || res.options.isEmpty()) {
                        error = "Could not extract video or audio from this link"
                    } else {
                        resolved = res
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x99000000))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { finish() }
                        ),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Surface(
                        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                        color = SkybleColors.Surface,
                        border = BorderStroke(1.dp, SkybleColors.Line),
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 600.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {}
                            )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .verticalScroll(rememberScrollState())
                                .padding(top = 10.dp, bottom = 12.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Cryndal Tube · Quick Download",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = SkybleColors.BrandGlow
                                )
                                IconButton(onClick = { finish() }) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Close",
                                        tint = SkybleColors.Muted
                                    )
                                }
                            }

                            when {
                                loading -> {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(32.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        CircularProgressIndicator(color = SkybleColors.Brand)
                                        Spacer(modifier = Modifier.height(12.dp))
                                        Text(
                                            text = "Fetching video & audio formats…",
                                            fontSize = 13.sp,
                                            color = SkybleColors.Muted
                                        )
                                    }
                                }
                                error != null -> {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = error ?: "",
                                            fontSize = 14.sp,
                                            color = SkybleColors.Bad
                                        )
                                        Spacer(modifier = Modifier.height(14.dp))
                                        PillActionChip(
                                            text = "Open in App",
                                            backgroundColor = SkybleColors.Brand,
                                            textColor = Color.White,
                                            onClick = {
                                                startActivity(
                                                    Intent(this@SharePopupActivity, MainActivity::class.java).apply {
                                                        action = Intent.ACTION_VIEW
                                                        putExtra("url", sharedUrl)
                                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    }
                                                )
                                                finish()
                                            }
                                        )
                                    }
                                }
                                resolved != null -> {
                                    QualityPickerSheetContent(
                                        result = resolved!!,
                                        audioOnlyFilter = audioFilter,
                                        threadCount = settings.effectiveThreadCount,
                                        preferredAudioKbps = settings.preferredAudioKbps,
                                        onToggleFilter = { audioFilter = it },
                                        onDownload = { opt ->
                                            handleDownloadClick(opt, resolved!!)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    updateOffer?.let { offer ->
                        val ver = offer.latestVersion
                        if (!ver.isNullOrBlank()) {
                            InAppUpdateDialog(
                                version = ver,
                                currentVersion = currentVersion,
                                apkUrl = offer.apkUrl,
                                onDismiss = {
                                    updatePopupVisible = false
                                    updateOffer = null
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    private fun hasNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return true
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun handleDownloadClick(option: StreamOption, res: ResolutionResult) {
        if (Build.VERSION.SDK_INT <= 28 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            pendingOption = option
            pendingResult = res
            permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && !hasNotificationPermission() && !promptedNotification) {
            promptedNotification = true
            pendingOption = option
            pendingResult = res
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        triggerDownload(option, res)
    }

    private fun triggerDownload(option: StreamOption, res: ResolutionResult) {
        DownloadCoordinator.startDownload(
            context = applicationContext,
            option = option,
            title = res.title.ifBlank { "Cryndal Media" },
            videoId = res.videoId,
            thumbnailUrl = res.thumbnailUrl,
            sourceLabel = res.source.displayName,
            subtitles = res.subtitles
        )
        val threads = SettingsStore.current().effectiveThreadCount
        Toast.makeText(
            this,
            if (threads > 1) "Download started · ${threads}x threads" else "Download started",
            Toast.LENGTH_SHORT
        ).show()
        if (!updatePopupVisible) {
            finish()
        }
    }

    private fun extractUrl(intent: Intent?): String? {
        if (intent == null) return null
        val raw = when {
            Intent.ACTION_SEND == intent.action -> {
                intent.getStringExtra(Intent.EXTRA_TEXT)
                    ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
            }
            intent.hasExtra("url") || intent.hasExtra("link") -> {
                intent.getStringExtra("url") ?: intent.getStringExtra("link")
            }
            else -> intent.data?.toString()
        }
        return TubeResolver.firstLink(raw)
    }
}
