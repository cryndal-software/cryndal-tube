package com.skyble.tube

import android.Manifest
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.skyble.tube.data.AppSettings
import com.skyble.tube.data.AppThemeMode
import com.skyble.tube.data.AppUpdater
import com.skyble.tube.data.DecoderMode
import com.skyble.tube.data.DownloadCoordinator
import com.skyble.tube.data.NpeResolver
import com.skyble.tube.data.SettingsStore
import com.skyble.tube.data.SocialExtractor
import com.skyble.tube.data.TubeResolver
import com.skyble.tube.model.DownloadJob
import com.skyble.tube.model.MediaSource
import com.skyble.tube.model.PlayerMediaItem
import com.skyble.tube.model.PlayerQualityOption
import com.skyble.tube.model.ResolutionResult
import com.skyble.tube.model.SearchVideoItem
import com.skyble.tube.model.StreamOption
import com.skyble.tube.service.DownloadService
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface UpdateCheckUiState {
    data object Idle : UpdateCheckUiState
    data object Checking : UpdateCheckUiState
    data object UpToDate : UpdateCheckUiState
    data class Available(val version: String, val apkUrl: String?) : UpdateCheckUiState
    data object Failed : UpdateCheckUiState
}

sealed interface UiEvent {
    data class ShowToast(val message: String) : UiEvent
    data object RequestWritePermission : UiEvent
    data object RequestNotificationPermission : UiEvent
}

data class ActivePlayerState(
    val playlist: List<PlayerMediaItem>,
    val initialIndex: Int
)

data class MainUiState(
    val selectedTab: Int = TAB_SEARCH,
    val downloadsSubTab: Int = 0, // 0 = Running, 1 = Done
    val playerLibraryFilter: Int = 0, // 0 = All, 1 = Video, 2 = Audio
    val queryInput: String = "",
    val statusText: String = "",
    val statusBad: Boolean = false,
    val isBusy: Boolean = false,
    val busyMessage: String = "",
    val searchResults: List<SearchVideoItem> = emptyList(),
    val recommendedFeed: List<SearchVideoItem> = emptyList(),
    val isLoadingFeed: Boolean = false,
    val selectedFeedCategory: String = "Trending",
    val resolvedMedia: ResolutionResult? = null,
    val showQualitySheet: Boolean = false,
    val qualitySheetFilterAudio: Boolean = false,
    val activeJobs: List<DownloadJob> = emptyList(),
    val failedJobs: List<DownloadJob> = emptyList(),
    val doneJobs: List<DownloadJob> = emptyList(),
    val activePlayer: ActivePlayerState? = null,
    val showSettings: Boolean = false,
    val settings: AppSettings = AppSettings(),
    val appVersion: String = "2.1.0",
    val updateState: UpdateCheckUiState = UpdateCheckUiState.Idle,
    val startupUpdateOffer: UpdateCheckUiState.Available? = null
) {
    companion object {
        const val TAB_SEARCH = 0
        const val TAB_DOWNLOADS = 1
        const val TAB_PLAYER = 2
    }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext: Context = application.applicationContext

    private val _uiState = MutableStateFlow(
        MainUiState(
            settings = SettingsStore.init(appContext),
            appVersion = AppUpdater.currentVersion(appContext)
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    private var requestToken = 0
    private var timeoutJob: Job? = null
    private var pendingDownloadOption: StreamOption? = null
    private var pendingDownloadResult: ResolutionResult? = null

    init {
        DownloadCoordinator.init(appContext)
        viewModelScope.launch {
            SettingsStore.settings.collect { prefs ->
                _uiState.update { it.copy(settings = prefs) }
            }
        }
        viewModelScope.launch {
            combine(
                DownloadCoordinator.activeJobs,
                DownloadCoordinator.failedJobs,
                DownloadCoordinator.doneJobs
            ) { active, failed, done ->
                Triple(active, failed, done)
            }.collect { (active, failed, done) ->
                _uiState.update {
                    it.copy(activeJobs = active, failedJobs = failed, doneJobs = done)
                }
            }
        }
        viewModelScope.launch {
            DownloadCoordinator.toasts.collect { msg ->
                _events.tryEmit(UiEvent.ShowToast(msg))
            }
        }
        loadRecommendedFeed("Trending")
        checkStartupUpdates()
    }

    private fun checkStartupUpdates() {
        val current = _uiState.value.appVersion
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    AppUpdater.checkBlocking(current)
                } catch (_: Throwable) {
                    null
                }
            }
            if (result != null && !result.failed && result.latestVersion != null) {
                _uiState.update {
                    it.copy(
                        startupUpdateOffer = UpdateCheckUiState.Available(
                            version = result.latestVersion,
                            apkUrl = result.apkUrl
                        )
                    )
                }
            }
        }
    }

    fun dismissStartupUpdateOffer() {
        _uiState.update { it.copy(startupUpdateOffer = null) }
    }

    fun selectFeedCategory(category: String) {
        loadRecommendedFeed(category)
    }

    fun refreshRecommendedFeed() {
        loadRecommendedFeed(_uiState.value.selectedFeedCategory)
    }

    private fun loadRecommendedFeed(category: String) {
        _uiState.update {
            it.copy(selectedFeedCategory = category, isLoadingFeed = true)
        }
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) {
                try {
                    NpeResolver.fetchRecommendedVideos(category)
                } catch (_: Throwable) {
                    emptyList()
                }
            }
            _uiState.update {
                if (it.selectedFeedCategory == category) {
                    it.copy(recommendedFeed = items, isLoadingFeed = false)
                } else {
                    it
                }
            }
        }
    }

    fun selectTab(tab: Int) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun selectDownloadsSubTab(subTab: Int) {
        _uiState.update { it.copy(downloadsSubTab = subTab) }
    }

    fun selectPlayerLibraryFilter(filter: Int) {
        _uiState.update { it.copy(playerLibraryFilter = filter) }
    }

    fun onQueryChanged(text: String) {
        _uiState.update { it.copy(queryInput = text) }
    }

    fun clearQuery() {
        _uiState.update {
            it.copy(
                queryInput = "",
                statusText = "",
                statusBad = false,
                resolvedMedia = null,
                searchResults = emptyList()
            )
        }
    }

    fun pasteFromClipboard() {
        val text = readClipboard()
        if (text.isNullOrBlank()) {
            _events.tryEmit(UiEvent.ShowToast("Clipboard is empty"))
            return
        }
        val link = TubeResolver.firstLink(text)
        _uiState.update { it.copy(queryInput = link ?: text) }
        submitQuery()
    }

    private fun readClipboard(): String? {
        return try {
            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            if (cm == null || !cm.hasPrimaryClip()) return null
            val clip: ClipData = cm.primaryClip ?: return null
            if (clip.itemCount == 0) return null
            clip.getItemAt(0).coerceToText(appContext)?.toString()
        } catch (_: Exception) {
            null
        }
    }

    fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(DownloadService.EXTRA_OPEN_DOWNLOADS, false)) {
            _uiState.update {
                it.copy(
                    selectedTab = MainUiState.TAB_DOWNLOADS,
                    downloadsSubTab = 0,
                    showSettings = false
                )
            }
        }

        val action = intent.action
        val dataUri = intent.data
        if (Intent.ACTION_VIEW == action && dataUri != null) {
            val scheme = dataUri.scheme?.lowercase(Locale.US) ?: ""
            val rawMime = intent.type ?: try {
                appContext.contentResolver.getType(dataUri)
            } catch (_: Exception) {
                null
            } ?: ""
            val uriLower = dataUri.toString().lowercase(Locale.US)
            val isLocalScheme = scheme == "content" || scheme == "file"
            val looksMedia = rawMime.startsWith("video/") ||
                rawMime.startsWith("audio/") ||
                uriLower.endsWith(".mp4") || uriLower.endsWith(".mkv") ||
                uriLower.endsWith(".webm") || uriLower.endsWith(".mov") ||
                uriLower.endsWith(".avi") || uriLower.endsWith(".3gp") ||
                uriLower.endsWith(".m4a") || uriLower.endsWith(".mp3") ||
                uriLower.endsWith(".aac") || uriLower.endsWith(".flac") ||
                uriLower.endsWith(".ogg") || uriLower.endsWith(".wav")
            if (isLocalScheme || (looksMedia && scheme != "http" && scheme != "https")) {
                var displayName = dataUri.lastPathSegment ?: "Local Media"
                try {
                    appContext.contentResolver.query(
                        dataUri,
                        arrayOf(OpenableColumns.DISPLAY_NAME),
                        null,
                        null,
                        null
                    )?.use { c ->
                        if (c.moveToFirst()) {
                            c.getString(0)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                        }
                    }
                } catch (_: Exception) {
                }
                val isAudio = rawMime.startsWith("audio/") ||
                    displayName.lowercase(Locale.US).let {
                        it.endsWith(".mp3") || it.endsWith(".m4a") || it.endsWith(".aac") ||
                            it.endsWith(".flac") || it.endsWith(".ogg") || it.endsWith(".wav")
                    }
                playLocalUri(dataUri, displayName, isAudio)
                return
            }
        }

        val raw: String? = when {
            Intent.ACTION_SEND == action -> {
                intent.getStringExtra(Intent.EXTRA_TEXT)
                    ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
            }
            Intent.ACTION_VIEW == action -> dataUri?.toString()
            intent.hasExtra("url") || intent.hasExtra("link") -> {
                intent.getStringExtra("url") ?: intent.getStringExtra("link")
            }
            else -> null
        }
        val link = TubeResolver.firstLink(raw)
        if (link.isNullOrBlank()) return
        _uiState.update {
            it.copy(
                selectedTab = MainUiState.TAB_SEARCH,
                queryInput = link
            )
        }
        resolveUrl(link)
    }

    fun submitQuery() {
        val raw = _uiState.value.queryInput.trim()
        if (raw.isEmpty()) {
            _uiState.update {
                it.copy(statusText = "Paste a video link or search YouTube", statusBad = true)
            }
            return
        }
        val maybeLink = TubeResolver.firstLink(raw)
        if (maybeLink != null && (maybeLink.startsWith("http://") || maybeLink.startsWith("https://") || TubeResolver.isYouTube(maybeLink))) {
            resolveUrl(maybeLink)
        } else {
            searchYouTube(raw)
        }
    }

    fun resolveUrl(url: String, openSheetOnSuccess: Boolean = true) {
        val token = ++requestToken
        timeoutJob?.cancel()
        _uiState.update {
            it.copy(
                isBusy = true,
                busyMessage = "Fetching video & audio formats…",
                statusText = "",
                statusBad = false,
                resolvedMedia = null
            )
        }

        timeoutJob = viewModelScope.launch {
            delay(28_000L)
            if (token == requestToken && _uiState.value.isBusy) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        statusText = "Request timed out · Please try again",
                        statusBad = true
                    )
                }
            }
        }

        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    SocialExtractor.resolve(url)
                } catch (_: Throwable) {
                    ResolutionResult(title = "", options = emptyList())
                }
            }
            if (token != requestToken) return@launch
            timeoutJob?.cancel()
            if (result.options.isEmpty()) {
                val why = if (result.source == MediaSource.YOUTUBE) TubeResolver.friendlyError() else ""
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        resolvedMedia = null,
                        statusText = "No playable video or audio found at this link" +
                            if (why.isEmpty()) "" else " · $why",
                        statusBad = true
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        resolvedMedia = result,
                        showQualitySheet = openSheetOnSuccess,
                        qualitySheetFilterAudio = false,
                        statusText = result.title,
                        statusBad = false
                    )
                }
            }
        }
    }

    private fun searchYouTube(query: String) {
        val token = ++requestToken
        timeoutJob?.cancel()
        _uiState.update {
            it.copy(
                isBusy = true,
                busyMessage = "Searching YouTube…",
                statusText = "",
                statusBad = false,
                resolvedMedia = null
            )
        }

        timeoutJob = viewModelScope.launch {
            delay(25_000L)
            if (token == requestToken && _uiState.value.isBusy) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        statusText = "Search timed out · Please try again",
                        statusBad = true
                    )
                }
            }
        }

        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) {
                try {
                    NpeResolver.searchYouTube(query)
                } catch (_: Throwable) {
                    emptyList()
                }
            }
            if (token != requestToken) return@launch
            timeoutJob?.cancel()
            if (items.isEmpty()) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        searchResults = emptyList(),
                        statusText = "No videos found for \"$query\"",
                        statusBad = true
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        searchResults = items,
                        statusText = "${items.size} results for \"$query\"",
                        statusBad = false
                    )
                }
            }
        }
    }

    fun playYouTubeSearchItem(item: SearchVideoItem) {
        val token = ++requestToken
        _uiState.update {
            it.copy(isBusy = true, busyMessage = "Opening in player…", statusText = "", statusBad = false)
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try { SocialExtractor.resolve(item.url) } catch (_: Throwable) { null }
            }
            if (token != requestToken) return@launch
            val videoOpts = result?.options?.filter { !it.isAudioOnly }.orEmpty()
            if (videoOpts.isEmpty()) {
                _uiState.update {
                    it.copy(isBusy = false, statusText = "Could not load video stream", statusBad = true)
                }
                return@launch
            }
            // Prefer progressive 720p/360p or highest <= 1080p adaptive for fast, smooth streaming
            val primaryOpt = videoOpts.firstOrNull {
                it.audioUrl.isEmpty() && !it.quality.contains("144")
            } ?: videoOpts.firstOrNull {
                !it.quality.contains("2160") && !it.quality.contains("1440")
            } ?: videoOpts.first()

            val qualityOptions = videoOpts.map { opt ->
                PlayerQualityOption(
                    label = opt.quality,
                    videoUrl = opt.url,
                    audioUrl = opt.audioUrl
                )
            }

            _uiState.update {
                it.copy(
                    isBusy = false,
                    activePlayer = ActivePlayerState(
                        playlist = listOf(
                            PlayerMediaItem(
                                uri = primaryOpt.url,
                                audioUri = primaryOpt.audioUrl,
                                title = item.title,
                                subtitle = "${item.channelName} · ${primaryOpt.quality}",
                                thumbnailUrl = item.thumbnailUrl,
                                isAudio = false,
                                qualityOptions = qualityOptions,
                                currentQualityLabel = primaryOpt.quality,
                                subtitleOptions = result?.subtitles ?: emptyList()
                            )
                        ),
                        initialIndex = 0
                    )
                )
            }
        }
    }

    fun setQualitySheetAudioFilter(audioOnly: Boolean) {
        _uiState.update { it.copy(qualitySheetFilterAudio = audioOnly) }
    }

    fun openQualitySheetForCurrent() {
        if (_uiState.value.resolvedMedia != null) {
            _uiState.update { it.copy(showQualitySheet = true) }
        }
    }

    fun dismissQualitySheet() {
        _uiState.update { it.copy(showQualitySheet = false) }
    }

    fun downloadOption(option: StreamOption) {
        val res = _uiState.value.resolvedMedia ?: return
        startDownload(option, res)
    }

    private fun startDownload(option: StreamOption, res: ResolutionResult) {
        if (!hasWritePermission()) {
            pendingDownloadOption = option
            pendingDownloadResult = res
            _uiState.update {
                it.copy(statusText = "Grant storage permission, then tap download again", statusBad = true)
            }
            _events.tryEmit(UiEvent.RequestWritePermission)
            return
        }

        if (_uiState.value.settings.showNotifications && !hasNotificationPermission()) {
            _events.tryEmit(UiEvent.RequestNotificationPermission)
        }

        DownloadCoordinator.startDownload(
            context = appContext,
            option = option,
            title = res.title.ifBlank { "Cryndal Media" },
            videoId = res.videoId,
            thumbnailUrl = res.thumbnailUrl,
            sourceLabel = res.source.displayName,
            subtitles = res.subtitles
        )

        val threads = _uiState.value.settings.effectiveThreadCount
        _uiState.update {
            it.copy(
                showQualitySheet = false,
                selectedTab = MainUiState.TAB_DOWNLOADS,
                downloadsSubTab = 0
            )
        }
        _events.tryEmit(
            UiEvent.ShowToast(
                if (threads > 1) "Download started · ${threads}x threads" else "Download started"
            )
        )
    }

    fun wantsWritePermission(): Boolean = Build.VERSION.SDK_INT <= 28

    fun hasWritePermission(): Boolean {
        if (!wantsWritePermission()) return true
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return true
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun onWritePermissionResult(granted: Boolean) {
        if (!granted) {
            _uiState.update {
                it.copy(statusText = "Storage permission is required to save downloads", statusBad = true)
            }
            return
        }
        val opt = pendingDownloadOption ?: return
        val res = pendingDownloadResult ?: return
        pendingDownloadOption = null
        pendingDownloadResult = null
        startDownload(opt, res)
    }

    fun onNotificationPermissionResult(granted: Boolean) {
        if (!granted) {
            _events.tryEmit(UiEvent.ShowToast("Notification permission denied · Downloads will still run"))
        }
    }

    fun cancelJob(job: DownloadJob) = DownloadCoordinator.cancelJob(appContext, job)

    fun removeJob(job: DownloadJob) = DownloadCoordinator.removeJob(appContext, job)

    fun clearDone() = DownloadCoordinator.clearDone(appContext)

    fun retryJob(job: DownloadJob) {
        DownloadCoordinator.retryJob(appContext, job) {
            _uiState.update {
                it.copy(
                    selectedTab = MainUiState.TAB_SEARCH,
                    statusText = "Stream link expired; please paste link again",
                    statusBad = true
                )
            }
        }
    }

    fun openExternal(context: Context, job: DownloadJob) {
        DownloadCoordinator.openExternal(context, job)
    }

    fun playDownloadedJob(job: DownloadJob) {
        val doneList = _uiState.value.doneJobs
        val playableItems = ArrayList<PlayerMediaItem>(doneList.size)
        var targetIdx = 0
        for (item in doneList) {
            val uri = DownloadCoordinator.resolvePlayableUri(appContext, item) ?: continue
            if (item.mimeType.startsWith("image/")) continue
            if (item.id == job.id) {
                targetIdx = playableItems.size
            }
            playableItems.add(
                PlayerMediaItem(
                    uri = uri.toString(),
                    title = item.title.ifEmpty { item.name },
                    subtitle = "${item.sourceLabel.ifEmpty { "Downloaded" }} · ${item.quality}",
                    thumbnailUrl = item.thumbnailUrl,
                    isAudio = item.isAudio,
                    bitrateLabel = if (item.isAudio) item.quality else "",
                    subtitleUri = item.subtitleUri,
                    subtitleName = item.subtitleName,
                    localFileName = item.name
                )
            )
        }
        if (playableItems.isEmpty()) {
            _events.tryEmit(UiEvent.ShowToast("Unable to play this file"))
            return
        }
        _uiState.update {
            it.copy(activePlayer = ActivePlayerState(playableItems, targetIdx))
        }
    }

    fun playLocalUri(uri: Uri, title: String, isAudio: Boolean) {
        _uiState.update {
            it.copy(
                activePlayer = ActivePlayerState(
                    playlist = listOf(
                        PlayerMediaItem(
                            uri = uri.toString(),
                            title = title,
                            subtitle = "Local File",
                            isAudio = isAudio,
                            localFileName = title
                        )
                    ),
                    initialIndex = 0
                )
            )
        }
    }

    fun closePlayer() {
        _uiState.update { it.copy(activePlayer = null) }
    }

    // ---- Settings & About ----

    fun openSettings() {
        _uiState.update {
            it.copy(showSettings = true, updateState = UpdateCheckUiState.Idle)
        }
    }

    fun dismissSettings() {
        _uiState.update { it.copy(showSettings = false) }
    }

    fun setThemeMode(mode: AppThemeMode) {
        SettingsStore.setThemeMode(appContext, mode)
    }

    fun setMultiThreadEnabled(enabled: Boolean) {
        SettingsStore.setMultiThreadEnabled(appContext, enabled)
    }

    fun setThreadCount(count: Int) {
        SettingsStore.setThreadCount(appContext, count)
    }

    fun onDownloadFolderPicked(uri: Uri?) {
        if (uri == null) return
        SettingsStore.setDownloadFolder(appContext, uri)
        _events.tryEmit(UiEvent.ShowToast("Download folder updated"))
    }

    fun resetDownloadFolder() {
        SettingsStore.resetDownloadFolder(appContext)
        _events.tryEmit(UiEvent.ShowToast("Reset to default Downloads folder"))
    }

    fun setShowNotifications(enabled: Boolean) {
        SettingsStore.setShowNotifications(appContext, enabled)
        if (enabled && !hasNotificationPermission()) {
            _events.tryEmit(UiEvent.RequestNotificationPermission)
        }
    }

    fun setPreferredAudioKbps(kbps: Int) {
        SettingsStore.setPreferredAudioKbps(appContext, kbps)
    }

    fun setAutoDownloadSubtitles(enabled: Boolean) {
        SettingsStore.setAutoDownloadSubtitles(appContext, enabled)
    }

    fun setDecoderMode(mode: DecoderMode) {
        SettingsStore.setDecoderMode(appContext, mode)
    }

    fun setSubtitleTextScale(scale: Float) {
        SettingsStore.setSubtitleTextScale(appContext, scale)
    }

    fun setSubtitleBackground(enabled: Boolean) {
        SettingsStore.setSubtitleBackground(appContext, enabled)
    }

    fun checkForUpdates() {
        if (_uiState.value.updateState is UpdateCheckUiState.Checking) return
        val current = _uiState.value.appVersion
        _uiState.update { it.copy(updateState = UpdateCheckUiState.Checking) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                AppUpdater.checkBlocking(current)
            }
            val next = when {
                result.failed -> UpdateCheckUiState.Failed
                result.latestVersion == null -> UpdateCheckUiState.UpToDate
                else -> UpdateCheckUiState.Available(result.latestVersion, result.apkUrl)
            }
            _uiState.update { it.copy(updateState = next) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        timeoutJob?.cancel()
    }
}
