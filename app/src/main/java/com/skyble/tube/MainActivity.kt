package com.skyble.tube

import android.Manifest
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.skyble.tube.data.AppThemeMode
import com.skyble.tube.data.SettingsStore
import com.skyble.tube.ui.SkybleTubeApp
import com.skyble.tube.ui.theme.SkybleTubeTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val writePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onWritePermissionResult(granted)
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onNotificationPermissionResult(granted)
    }

    private val downloadFolderLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            viewModel.onDownloadFolderPicked(result.data?.data)
        }
    }

    private val openLocalMediaLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val mime = contentResolver.getType(uri) ?: ""
            val isAudio = mime.startsWith("audio/")
            var name = "Local Media"
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0) ?: name
            }
            viewModel.playLocalUri(uri, name, isAudio)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        clearAppBrightnessOverride()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(0xFF121722.toInt())
        )

        if (savedInstanceState == null) {
            viewModel.handleIncomingIntent(intent)
            if (viewModel.wantsWritePermission() && !viewModel.hasWritePermission()) {
                writePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val isDark = when (uiState.settings.themeMode) {
                AppThemeMode.DARK -> true
                AppThemeMode.LIGHT -> false
                AppThemeMode.SYSTEM -> systemDark
            }

            SideEffect {
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(0xFF121722.toInt())
                    } else {
                        SystemBarStyle.light(0xFFFFFFFF.toInt(), 0xFFE4E8F1.toInt())
                    }
                )
            }

            SkybleTubeTheme(themeMode = uiState.settings.themeMode) {
                LaunchedEffect(Unit) {
                    viewModel.events.collect { event ->
                        when (event) {
                            is UiEvent.ShowToast -> {
                                Toast.makeText(this@MainActivity, event.message, Toast.LENGTH_SHORT).show()
                            }
                            UiEvent.RequestWritePermission -> {
                                if (viewModel.wantsWritePermission()) {
                                    writePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                }
                            }
                            UiEvent.RequestNotificationPermission -> {
                                if (Build.VERSION.SDK_INT >= 33) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            }
                        }
                    }
                }

                SkybleTubeApp(
                    state = uiState,
                    onSelectTab = viewModel::selectTab,
                    onSelectDownloadsSubTab = viewModel::selectDownloadsSubTab,
                    onSelectPlayerFilter = viewModel::selectPlayerLibraryFilter,
                    onQueryChanged = viewModel::onQueryChanged,
                    onClearQuery = viewModel::clearQuery,
                    onPaste = viewModel::pasteFromClipboard,
                    onSubmitQuery = viewModel::submitQuery,
                    onResolveSearchItem = { item -> viewModel.resolveUrl(item.url) },
                    onPlaySearchItem = viewModel::playYouTubeSearchItem,
                    onSelectFeedCategory = viewModel::selectFeedCategory,
                    onRefreshFeed = viewModel::refreshRecommendedFeed,
                    onOpenCurrentQualitySheet = viewModel::openQualitySheetForCurrent,
                    onDismissQualitySheet = viewModel::dismissQualitySheet,
                    onSetQualityAudioFilter = viewModel::setQualitySheetAudioFilter,
                    onDownloadOption = viewModel::downloadOption,
                    onCancelJob = viewModel::cancelJob,
                    onRemoveJob = viewModel::removeJob,
                    onRetryJob = viewModel::retryJob,
                    onPlayDownloadedJob = viewModel::playDownloadedJob,
                    onOpenExternalJob = { job -> viewModel.openExternal(this@MainActivity, job) },
                    onClearDone = viewModel::clearDone,
                    onPickLocalMediaFile = {
                        openLocalMediaLauncher.launch(arrayOf("video/*", "audio/*"))
                    },
                    onClosePlayer = viewModel::closePlayer,
                    onOpenSettings = viewModel::openSettings,
                    onDismissSettings = viewModel::dismissSettings,
                    onSelectTheme = viewModel::setThemeMode,
                    onToggleMultiThread = viewModel::setMultiThreadEnabled,
                    onSelectThreadCount = viewModel::setThreadCount,
                    onPickDownloadFolder = {
                        downloadFolderLauncher.launch(SettingsStore.buildFolderPickerIntent())
                    },
                    onResetDownloadFolder = viewModel::resetDownloadFolder,
                    onToggleNotifications = viewModel::setShowNotifications,
                    onSelectAudioBitrate = viewModel::setPreferredAudioKbps,
                    onCheckUpdates = viewModel::checkForUpdates,
                    onDismissStartupUpdate = viewModel::dismissStartupUpdateOffer
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (viewModel.uiState.value.activePlayer == null) {
            clearAppBrightnessOverride()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.handleIncomingIntent(intent)
    }

    private fun clearAppBrightnessOverride() {
        val lp = window.attributes
        if (lp.screenBrightness != WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) {
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            window.attributes = lp
        }
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
