package com.skyble.tube

import android.Manifest
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.skyble.tube.data.WhatsAppStatusRepository
import com.skyble.tube.ui.SkybleTubeApp
import com.skyble.tube.ui.theme.SkybleTubeTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val writePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onWritePermissionResult(granted)
    }

    private val whatsAppFolderLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            viewModel.onWhatsAppFolderPicked(result.data?.data)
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
            SkybleTubeTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()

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
                    onPickWhatsAppFolder = {
                        whatsAppFolderLauncher.launch(WhatsAppStatusRepository.buildPickerIntent())
                    },
                    onRefreshWhatsApp = viewModel::refreshWhatsAppStatuses,
                    onOpenWhatsAppStatus = viewModel::openWhatsAppStatus,
                    onSaveWhatsAppStatus = viewModel::saveWhatsAppStatus,
                    onDismissImagePreview = viewModel::dismissImagePreview,
                    onPickLocalMediaFile = {
                        openLocalMediaLauncher.launch(arrayOf("video/*", "audio/*"))
                    },
                    onClosePlayer = viewModel::closePlayer,
                    onOpenAbout = viewModel::openAbout,
                    onDismissAbout = viewModel::dismissAbout,
                    onCheckUpdates = viewModel::checkForUpdates
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.handleIncomingIntent(intent)
    }
}
