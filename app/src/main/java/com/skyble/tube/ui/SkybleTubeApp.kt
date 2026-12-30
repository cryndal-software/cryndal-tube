package com.skyble.tube.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.skyble.tube.MainUiState
import com.skyble.tube.R
import com.skyble.tube.UpdateCheckUiState
import com.skyble.tube.data.AppThemeMode
import com.skyble.tube.data.AppUpdater
import com.skyble.tube.data.DecoderMode
import com.skyble.tube.data.JobStore
import com.skyble.tube.data.MuxerEngine
import com.skyble.tube.model.DownloadJob
import com.skyble.tube.model.ResolutionResult
import com.skyble.tube.model.SearchVideoItem
import com.skyble.tube.model.StreamOption
import com.skyble.tube.ui.theme.SkybleColors
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkybleTubeApp(
    state: MainUiState,
    onSelectTab: (Int) -> Unit,
    onSelectDownloadsSubTab: (Int) -> Unit,
    onSelectPlayerFilter: (Int) -> Unit,
    onQueryChanged: (String) -> Unit,
    onClearQuery: () -> Unit,
    onPaste: () -> Unit,
    onSubmitQuery: () -> Unit,
    onResolveSearchItem: (SearchVideoItem) -> Unit,
    onPlaySearchItem: (SearchVideoItem) -> Unit,
    onSelectFeedCategory: (String) -> Unit,
    onRefreshFeed: () -> Unit,
    onOpenCurrentQualitySheet: () -> Unit,
    onDismissQualitySheet: () -> Unit,
    onSetQualityAudioFilter: (Boolean) -> Unit,
    onDownloadOption: (StreamOption) -> Unit,
    onCancelJob: (DownloadJob) -> Unit,
    onRemoveJob: (DownloadJob) -> Unit,
    onRetryJob: (DownloadJob) -> Unit,
    onPlayDownloadedJob: (DownloadJob) -> Unit,
    onOpenExternalJob: (DownloadJob) -> Unit,
    onClearDone: () -> Unit,
    onPickLocalMediaFile: () -> Unit,
    onClosePlayer: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismissSettings: () -> Unit,
    onSelectTheme: (AppThemeMode) -> Unit,
    onToggleMultiThread: (Boolean) -> Unit,
    onSelectThreadCount: (Int) -> Unit,
    onPickDownloadFolder: () -> Unit,
    onResetDownloadFolder: () -> Unit,
    onToggleNotifications: (Boolean) -> Unit,
    onSelectAudioBitrate: (Int) -> Unit,
    onToggleAutoSubtitles: (Boolean) -> Unit = {},
    onSelectDecoderMode: (DecoderMode) -> Unit = {},
    onChangeSubtitleTextScale: (Float) -> Unit = {},
    onToggleSubtitleBackground: (Boolean) -> Unit = {},
    onCheckUpdates: () -> Unit,
    onDismissStartupUpdate: () -> Unit
) {
    val activeThreads = state.settings.effectiveThreadCount
    val context = LocalContext.current

    if (state.selectedTab != MainUiState.TAB_SEARCH &&
        !state.showSettings &&
        !state.showQualitySheet &&
        state.activePlayer == null
    ) {
        BackHandler { onSelectTab(MainUiState.TAB_SEARCH) }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(SkybleColors.Bg)
    ) {
        val useRail = maxWidth >= 700.dp

        Scaffold(
            containerColor = SkybleColors.Bg,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                if (!useRail) {
                    BottomNavBar(
                        selectedTab = state.selectedTab,
                        activeCount = state.activeJobs.size,
                        doneCount = state.doneJobs.size,
                        onSelectTab = onSelectTab
                    )
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    SideNavRail(
                        selectedTab = state.selectedTab,
                        activeCount = state.activeJobs.size,
                        doneCount = state.doneJobs.size,
                        onSelectTab = onSelectTab
                    )
                }

                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    StudioTopBar(
                        threadCount = activeThreads,
                        appVersion = state.appVersion,
                        onOpenSettings = onOpenSettings
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        when (state.selectedTab) {
                            MainUiState.TAB_SEARCH -> ExploreDownloadScreen(
                                queryInput = state.queryInput,
                                statusText = state.statusText,
                                statusBad = state.statusBad,
                                isBusy = state.isBusy,
                                busyMessage = state.busyMessage,
                                searchResults = state.searchResults,
                                recommendedFeed = state.recommendedFeed,
                                isLoadingFeed = state.isLoadingFeed,
                                selectedFeedCategory = state.selectedFeedCategory,
                                resolvedMedia = state.resolvedMedia,
                                threadCount = activeThreads,
                                onQueryChanged = onQueryChanged,
                                onClearQuery = onClearQuery,
                                onPaste = onPaste,
                                onSubmitQuery = onSubmitQuery,
                                onResolveSearchItem = onResolveSearchItem,
                                onPlaySearchItem = onPlaySearchItem,
                                onSelectFeedCategory = onSelectFeedCategory,
                                onRefreshFeed = onRefreshFeed,
                                onOpenCurrentQualitySheet = onOpenCurrentQualitySheet
                            )
                            MainUiState.TAB_DOWNLOADS -> DownloadsScreen(
                                subTab = state.downloadsSubTab,
                                activeJobs = state.activeJobs,
                                failedJobs = state.failedJobs,
                                doneJobs = state.doneJobs,
                                folderLabel = state.settings.downloadFolderLabel,
                                onSelectSubTab = onSelectDownloadsSubTab,
                                onCancelJob = onCancelJob,
                                onRemoveJob = onRemoveJob,
                                onRetryJob = onRetryJob,
                                onPlayJob = onPlayDownloadedJob,
                                onOpenExternal = onOpenExternalJob,
                                onClearDone = onClearDone
                            )
                            else -> PlayerLibraryScreen(
                                doneJobs = state.doneJobs,
                                filter = state.playerLibraryFilter,
                                onSelectFilter = onSelectPlayerFilter,
                                onPlayJob = onPlayDownloadedJob,
                                onPickLocalFile = onPickLocalMediaFile
                            )
                        }
                    }
                }
            }
        }

        if (state.showQualitySheet && state.resolvedMedia != null) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = onDismissQualitySheet,
                sheetState = sheetState,
                containerColor = SkybleColors.Surface,
                contentColor = SkybleColors.Ink
            ) {
                QualityPickerSheetContent(
                    result = state.resolvedMedia,
                    audioOnlyFilter = state.qualitySheetFilterAudio,
                    threadCount = activeThreads,
                    preferredAudioKbps = state.settings.preferredAudioKbps,
                    onToggleFilter = onSetQualityAudioFilter,
                    onDownload = onDownloadOption
                )
            }
        }

        if (state.showSettings) {
            SettingsScreen(
                settings = state.settings,
                appVersion = state.appVersion,
                updateState = state.updateState,
                onSelectTheme = onSelectTheme,
                onToggleMultiThread = onToggleMultiThread,
                onSelectThreadCount = onSelectThreadCount,
                onPickDownloadFolder = onPickDownloadFolder,
                onResetDownloadFolder = onResetDownloadFolder,
                onToggleNotifications = onToggleNotifications,
                onSelectAudioBitrate = onSelectAudioBitrate,
                onToggleAutoSubtitles = onToggleAutoSubtitles,
                onSelectDecoderMode = onSelectDecoderMode,
                onCheckUpdates = onCheckUpdates,
                onClose = onDismissSettings
            )
        }

        state.activePlayer?.let { playerState ->
            MediaPlayerOverlay(
                playlist = playerState.playlist,
                initialIndex = playerState.initialIndex,
                decoderMode = state.settings.decoderMode,
                subtitleTextScale = state.settings.subtitleTextScale,
                subtitleBackground = state.settings.subtitleBackground,
                onChangeDecoderMode = onSelectDecoderMode,
                onChangeSubtitleTextScale = onChangeSubtitleTextScale,
                onToggleSubtitleBackground = onToggleSubtitleBackground,
                onClose = onClosePlayer
            )
        }

        state.startupUpdateOffer?.let { offer ->
            AlertDialog(
                onDismissRequest = onDismissStartupUpdate,
                containerColor = SkybleColors.Surface,
                titleContentColor = SkybleColors.Ink,
                textContentColor = SkybleColors.Muted,
                icon = {
                    Icon(
                        imageVector = ImageVector.vectorResource(R.drawable.ic_bolt),
                        contentDescription = null,
                        tint = SkybleColors.BrandGlow,
                        modifier = Modifier.size(30.dp)
                    )
                },
                title = {
                    Text(
                        text = "Update Available · v${offer.version}",
                        style = MaterialTheme.typography.titleLarge,
                        color = SkybleColors.Ink
                    )
                },
                text = {
                    Text(
                        text = "A newer release of Cryndal Tube is available (you have v${state.appVersion}). Download and install the latest build for improved speed and stream support.",
                        fontSize = 13.sp,
                        color = SkybleColors.Muted
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            AppUpdater.open(context, offer.apkUrl ?: AppUpdater.RELEASES)
                            onDismissStartupUpdate()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SkybleColors.Brand,
                            contentColor = Color.White
                        ),
                        modifier = Modifier.testTag("startup_update_confirm")
                    ) {
                        Text("Update Now", fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    PillActionChip(
                        text = "Later",
                        backgroundColor = SkybleColors.SurfaceMuted,
                        textColor = SkybleColors.Ink,
                        modifier = Modifier.testTag("startup_update_dismiss"),
                        onClick = onDismissStartupUpdate
                    )
                }
            )
        }
    }
}

@Composable
private fun StudioTopBar(
    threadCount: Int,
    appVersion: String,
    onOpenSettings: () -> Unit
) {
    val bgColor = SkybleColors.Bg
    val tintColor = SkybleColors.TopBarTint
    val topBarBrush = remember(bgColor, tintColor) {
        Brush.horizontalGradient(listOf(bgColor, tintColor, bgColor))
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(topBarBrush)
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(id = R.drawable.cryndal_icon_prism),
            contentDescription = "Cryndal Tube",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .border(1.dp, SkybleColors.Brand.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Cryndal",
                    style = MaterialTheme.typography.titleLarge,
                    color = SkybleColors.Ink
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "Tube",
                    style = MaterialTheme.typography.titleLarge,
                    color = SkybleColors.Brand
                )
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    color = SkybleColors.BrandSoft,
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(0.5.dp, SkybleColors.Brand.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = if (threadCount > 1) "4K · ${threadCount}x" else "4K · 1x",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = SkybleColors.BrandGlow,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            Text(
                text = "v$appVersion · 4K · Auto SRT · HW/SW Player",
                fontSize = 11.sp,
                color = SkybleColors.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(
            onClick = onOpenSettings,
            modifier = Modifier.testTag("settings_button")
        ) {
            Icon(
                imageVector = Icons.Default.Settings,
                contentDescription = "Settings",
                tint = SkybleColors.Muted
            )
        }
    }
}

@Composable
private fun BottomNavBar(
    selectedTab: Int,
    activeCount: Int,
    doneCount: Int,
    onSelectTab: (Int) -> Unit
) {
    NavigationBar(
        containerColor = SkybleColors.Surface,
        contentColor = SkybleColors.Ink,
        tonalElevation = 0.dp
    ) {
        val navItems = listOf(
            Triple(MainUiState.TAB_SEARCH, "Search", Icons.Default.Search),
            Triple(MainUiState.TAB_DOWNLOADS, "Downloads", ImageVector.vectorResource(R.drawable.ic_download)),
            Triple(MainUiState.TAB_PLAYER, "Player", ImageVector.vectorResource(R.drawable.ic_play_circle))
        )
        navItems.forEach { (tab, label, icon) ->
            NavigationBarItem(
                selected = selectedTab == tab,
                onClick = { onSelectTab(tab) },
                modifier = Modifier.testTag("nav_tab_$tab"),
                icon = {
                    val badgeCount = if (tab == MainUiState.TAB_DOWNLOADS) activeCount else 0
                    if (badgeCount > 0) {
                        BadgedBox(
                            badge = {
                                Badge(containerColor = SkybleColors.Brand) {
                                    Text("$badgeCount", color = Color.White)
                                }
                            }
                        ) {
                            Icon(icon, contentDescription = label)
                        }
                    } else {
                        Icon(icon, contentDescription = label)
                    }
                },
                label = {
                    val text = if (tab == MainUiState.TAB_DOWNLOADS && doneCount > 0 && activeCount == 0) {
                        "$label ($doneCount)"
                    } else {
                        label
                    }
                    Text(text, fontSize = 11.sp, maxLines = 1)
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = SkybleColors.BrandGlow,
                    selectedTextColor = SkybleColors.Ink,
                    indicatorColor = SkybleColors.BrandSoft,
                    unselectedIconColor = SkybleColors.Muted,
                    unselectedTextColor = SkybleColors.Muted
                )
            )
        }
    }
}

@Composable
private fun SideNavRail(
    selectedTab: Int,
    activeCount: Int,
    doneCount: Int,
    onSelectTab: (Int) -> Unit
) {
    NavigationRail(
        containerColor = SkybleColors.Surface,
        contentColor = SkybleColors.Ink
    ) {
        val navItems = listOf(
            Triple(MainUiState.TAB_SEARCH, "Search", Icons.Default.Search),
            Triple(MainUiState.TAB_DOWNLOADS, "Downloads", ImageVector.vectorResource(R.drawable.ic_download)),
            Triple(MainUiState.TAB_PLAYER, "Player", ImageVector.vectorResource(R.drawable.ic_play_circle))
        )
        Spacer(modifier = Modifier.height(16.dp))
        navItems.forEach { (tab, label, icon) ->
            NavigationRailItem(
                selected = selectedTab == tab,
                onClick = { onSelectTab(tab) },
                icon = {
                    val badgeCount = if (tab == MainUiState.TAB_DOWNLOADS) activeCount else 0
                    if (badgeCount > 0) {
                        BadgedBox(
                            badge = {
                                Badge(containerColor = SkybleColors.Brand) {
                                    Text("$badgeCount", color = Color.White)
                                }
                            }
                        ) {
                            Icon(icon, contentDescription = label)
                        }
                    } else {
                        Icon(icon, contentDescription = label)
                    }
                },
                label = {
                    val text = if (tab == MainUiState.TAB_DOWNLOADS && doneCount > 0 && activeCount == 0) {
                        "$label ($doneCount)"
                    } else {
                        label
                    }
                    Text(text, fontSize = 11.sp)
                },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = SkybleColors.BrandGlow,
                    selectedTextColor = SkybleColors.Ink,
                    indicatorColor = SkybleColors.BrandSoft,
                    unselectedIconColor = SkybleColors.Muted,
                    unselectedTextColor = SkybleColors.Muted
                )
            )
        }
    }
}

// ------------------------------------------------------------ Screen 1: Search & Link

@Composable
private fun ExploreDownloadScreen(
    queryInput: String,
    statusText: String,
    statusBad: Boolean,
    isBusy: Boolean,
    busyMessage: String,
    searchResults: List<SearchVideoItem>,
    recommendedFeed: List<SearchVideoItem>,
    isLoadingFeed: Boolean,
    selectedFeedCategory: String,
    resolvedMedia: ResolutionResult?,
    threadCount: Int,
    onQueryChanged: (String) -> Unit,
    onClearQuery: () -> Unit,
    onPaste: () -> Unit,
    onSubmitQuery: () -> Unit,
    onResolveSearchItem: (SearchVideoItem) -> Unit,
    onPlaySearchItem: (SearchVideoItem) -> Unit,
    onSelectFeedCategory: (String) -> Unit,
    onRefreshFeed: () -> Unit,
    onOpenCurrentQualitySheet: () -> Unit
) {
    val keyboardController = LocalSoftwareKeyboardController.current

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 720.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "search_header", contentType = "search_header") {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = SkybleColors.Surface,
                border = BorderStroke(1.dp, SkybleColors.Line)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(SkybleColors.SurfaceElevated)
                            .border(1.dp, SkybleColors.Line, RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = SkybleColors.Muted,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (queryInput.isEmpty()) {
                                Text(
                                    text = "Search YouTube or paste a video link…",
                                    fontSize = 14.sp,
                                    color = SkybleColors.Subtle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = queryInput,
                                onValueChange = onQueryChanged,
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(
                                    onSearch = {
                                        keyboardController?.hide()
                                        onSubmitQuery()
                                    }
                                ),
                                textStyle = TextStyle(
                                    fontSize = 14.sp,
                                    color = SkybleColors.Ink
                                ),
                                cursorBrush = SolidColor(SkybleColors.Brand),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("link_input")
                            )
                        }
                        if (queryInput.isNotEmpty()) {
                            IconButton(onClick = onClearQuery) {
                                Icon(
                                    imageVector = Icons.Default.Clear,
                                    contentDescription = "Clear",
                                    tint = SkybleColors.Muted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = SkybleColors.SurfaceMuted,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clickable {
                                    keyboardController?.hide()
                                    onPaste()
                                }
                                .testTag("paste_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = ImageVector.vectorResource(R.drawable.ic_content_paste),
                                    contentDescription = null,
                                    tint = SkybleColors.Ink,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Paste",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SkybleColors.Ink
                                )
                            }
                        }

                        Button(
                            onClick = {
                                keyboardController?.hide()
                                onSubmitQuery()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SkybleColors.Brand,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .testTag("search_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Search / Fetch",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    val platforms = listOf(
                        "YouTube 4K" to SkybleColors.BrandSoft,
                        "Facebook HD" to SkybleColors.SkySoft,
                        "Instagram Reels" to SkybleColors.BrandSoft,
                        "TikTok / X" to SkybleColors.SurfaceMuted,
                        "320 kbps Audio" to SkybleColors.EmeraldSoft
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(platforms) { (label, bg) ->
                            Surface(color = bg, shape = RoundedCornerShape(8.dp)) {
                                Text(
                                    text = label,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = SkybleColors.Ink,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (statusText.isNotEmpty()) {
            item(key = "status_banner", contentType = "status_banner") {
                Text(
                    text = statusText,
                    fontSize = 13.sp,
                    color = if (statusBad) SkybleColors.Bad else SkybleColors.Muted,
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .testTag("status_text")
                )
            }
        }

        if (isBusy) {
            item(key = "busy_card", contentType = "busy_card") {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = SkybleColors.Surface,
                    border = BorderStroke(1.dp, SkybleColors.Line),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = SkybleColors.Brand)
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = busyMessage.ifEmpty { "Loading…" },
                            color = SkybleColors.Muted,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }

        resolvedMedia?.let { res ->
            item(key = "resolved_media", contentType = "resolved_media") {
                ResolvedMediaCard(
                    result = res,
                    onOpenOptions = onOpenCurrentQualitySheet
                )
            }
        }

        if (searchResults.isNotEmpty()) {
            item(key = "search_results_header", contentType = "section_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Search Results (${searchResults.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = SkybleColors.Ink
                    )
                    PillActionChip(
                        text = "Home Feed",
                        backgroundColor = SkybleColors.SurfaceMuted,
                        textColor = SkybleColors.Ink,
                        onClick = onClearQuery
                    )
                }
            }
            items(
                items = searchResults,
                key = { it.videoId },
                contentType = { "video_card" }
            ) { item ->
                YouTubeSearchResultCard(
                    item = item,
                    onPlay = { onPlaySearchItem(item) },
                    onDownload = { onResolveSearchItem(item) }
                )
            }
        } else if (!isBusy && resolvedMedia == null) {
            item(key = "feed_header", contentType = "section_header") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                text = "Recommended Videos",
                                style = MaterialTheme.typography.titleMedium,
                                color = SkybleColors.Ink
                            )
                            Text(
                                text = "YouTube · $selectedFeedCategory · ${threadCount}x engine",
                                fontSize = 11.sp,
                                color = SkybleColors.Muted
                            )
                        }
                        IconButton(
                            onClick = onRefreshFeed,
                            modifier = Modifier.testTag("refresh_feed_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Refresh Feed",
                                tint = SkybleColors.Muted
                            )
                        }
                    }

                    val categories = listOf("Trending", "Music", "Gaming", "Tech", "Movies", "News")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(categories, key = { it }) { cat ->
                            val selected = selectedFeedCategory == cat
                            Surface(
                                color = if (selected) SkybleColors.Brand else SkybleColors.Surface,
                                shape = RoundedCornerShape(18.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) SkybleColors.Brand else SkybleColors.Line
                                ),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(18.dp))
                                    .clickable { onSelectFeedCategory(cat) }
                                    .testTag("feed_cat_${cat.lowercase(Locale.US)}")
                            ) {
                                Text(
                                    text = cat,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selected) Color.White else SkybleColors.Ink,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (isLoadingFeed && recommendedFeed.isEmpty()) {
                item(key = "feed_loading", contentType = "busy_card") {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = SkybleColors.Surface,
                        border = BorderStroke(1.dp, SkybleColors.Line),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator(color = SkybleColors.Brand)
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "Loading recommended videos…",
                                color = SkybleColors.Muted,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            } else if (recommendedFeed.isNotEmpty()) {
                items(
                    items = recommendedFeed,
                    key = { "feed_${it.videoId}" },
                    contentType = { "video_card" }
                ) { item ->
                    YouTubeSearchResultCard(
                        item = item,
                        onPlay = { onPlaySearchItem(item) },
                        onDownload = { onResolveSearchItem(item) }
                    )
                }
            } else {
                item {
                    val engineNote = if (threadCount > 1) {
                        "${threadCount}x multi-thread engine"
                    } else {
                        "Single-thread engine"
                    }
                    StudioEmptyCard(
                        icon = ImageVector.vectorResource(R.drawable.ic_bolt),
                        title = "Search any video or paste a link",
                        subtitle = "Supports YouTube 4K (2160p), 320 kbps audio, Facebook, Instagram, TikTok, SoundCloud & Bandcamp · $engineNote"
                    )
                }
            }
        }
    }
}

@Composable
private fun ResolvedMediaCard(
    result: ResolutionResult,
    onOpenOptions: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = SkybleColors.Surface,
        border = BorderStroke(1.dp, SkybleColors.Brand.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenOptions)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (result.thumbnailUrl.isNotEmpty()) {
                AsyncImage(
                    model = result.thumbnailUrl,
                    contentDescription = result.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 112.dp, height = 74.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(SkybleColors.SurfaceElevated)
                )
                Spacer(modifier = Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = SkybleColors.BrandSoft,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = result.source.displayName,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = SkybleColors.BrandGlow,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    if (result.subtitles.isNotEmpty()) {
                        Surface(
                            color = SkybleColors.EmeraldSoft,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "CC · ${result.subtitles.size} Sub",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = SkybleColors.Emerald,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = result.title.ifEmpty { "Ready to Download" },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = SkybleColors.Ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(6.dp))
                PillActionChip(
                    text = "Choose Quality (${result.options.size})",
                    backgroundColor = SkybleColors.Brand,
                    textColor = Color.White,
                    onClick = onOpenOptions
                )
            }
        }
    }
}

@Composable
private fun YouTubeSearchResultCard(
    item: SearchVideoItem,
    onPlay: () -> Unit,
    onDownload: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = SkybleColors.Surface,
        border = BorderStroke(1.dp, SkybleColors.Line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(SkybleColors.SurfaceElevated)
                    .clickable(onClick = onPlay)
            ) {
                AsyncImage(
                    model = item.thumbnailUrl,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .align(Alignment.Center)
                        .clip(CircleShape)
                        .background(Color(0xAA0A0D14)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Play",
                        tint = Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                }
                if (item.durationSeconds > 0L) {
                    Surface(
                        color = Color(0xCC0A0D14),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                    ) {
                        Text(
                            text = formatDuration(item.durationSeconds),
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Column(modifier = Modifier.padding(12.dp)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = SkybleColors.Ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                val meta = buildString {
                    if (item.channelName.isNotEmpty()) append(item.channelName)
                    if (item.viewCount > 0) {
                        if (isNotEmpty()) append(" · ")
                        append("${formatCompact(item.viewCount)} views")
                    }
                }
                if (meta.isNotEmpty()) {
                    Text(
                        text = meta,
                        fontSize = 12.sp,
                        color = SkybleColors.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PillActionChip(
                        text = "Play",
                        backgroundColor = SkybleColors.SurfaceMuted,
                        textColor = SkybleColors.Ink,
                        modifier = Modifier.weight(1f),
                        onClick = onPlay
                    )
                    PillActionChip(
                        text = "Download",
                        backgroundColor = SkybleColors.Brand,
                        textColor = Color.White,
                        modifier = Modifier.weight(1f),
                        onClick = onDownload
                    )
                }
            }
        }
    }
}

@Composable
fun QualityPickerSheetContent(
    result: ResolutionResult,
    audioOnlyFilter: Boolean,
    threadCount: Int = 4,
    preferredAudioKbps: Int = 320,
    onToggleFilter: (Boolean) -> Unit,
    onDownload: (StreamOption) -> Unit
) {
    val videoOptions = result.options.filter { !it.isAudioOnly }
    val audioOptions = result.options.filter { it.isAudioOnly }
    val shown = if (audioOnlyFilter) audioOptions else videoOptions

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (result.thumbnailUrl.isNotEmpty()) {
                AsyncImage(
                    model = result.thumbnailUrl,
                    contentDescription = result.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 88.dp, height = 58.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(SkybleColors.SurfaceElevated)
                )
                Spacer(modifier = Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = SkybleColors.BrandSoft,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        val threadLabel = if (threadCount > 1) "${threadCount}x Threads" else "1x Thread"
                        Text(
                            text = "${result.source.displayName} · $threadLabel",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = SkybleColors.BrandGlow,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    if (result.subtitles.isNotEmpty()) {
                        Surface(
                            color = SkybleColors.EmeraldSoft,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "SRT Ready",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = SkybleColors.Emerald,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = result.title.ifEmpty { "Select Quality" },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = SkybleColors.Ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(SkybleColors.SurfaceElevated)
                .padding(4.dp)
        ) {
            SegmentTab(
                icon = ImageVector.vectorResource(R.drawable.ic_videocam),
                label = "Video (${videoOptions.size})",
                selected = !audioOnlyFilter,
                modifier = Modifier.weight(1f),
                onClick = { onToggleFilter(false) }
            )
            SegmentTab(
                icon = ImageVector.vectorResource(R.drawable.ic_audiotrack),
                label = "Audio (${audioOptions.size})",
                selected = audioOnlyFilter,
                modifier = Modifier.weight(1f),
                onClick = { onToggleFilter(true) }
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (shown.isEmpty()) {
                Text(
                    text = "No streams available in this format",
                    color = SkybleColors.Muted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            } else {
                shown.forEachIndexed { idx, opt ->
                    val isPreferredAudio = opt.isAudioOnly &&
                        opt.quality.contains(preferredAudioKbps.toString())
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(SkybleColors.SurfaceElevated)
                            .border(1.dp, SkybleColors.Line, RoundedCornerShape(14.dp))
                            .clickable { onDownload(opt) }
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                            .testTag("download_quality_$idx"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = ImageVector.vectorResource(
                                if (opt.isAudioOnly) R.drawable.ic_headphones else R.drawable.ic_videocam
                            ),
                            contentDescription = null,
                            tint = if (opt.isAudioOnly) SkybleColors.Emerald else SkybleColors.BrandGlow,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = opt.quality,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SkybleColors.Ink
                                )
                                if (opt.quality.contains("4K") || opt.quality.contains("320") || isPreferredAudio) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Surface(
                                        color = if (opt.isAudioOnly) SkybleColors.EmeraldSoft else SkybleColors.BrandSoft,
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        val badgeText = when {
                                            isPreferredAudio && !opt.quality.contains("320") -> "PREFERRED"
                                            opt.isAudioOnly -> "ULTRA HQ"
                                            else -> "4K UHD"
                                        }
                                        Text(
                                            text = badgeText,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (opt.isAudioOnly) SkybleColors.Emerald else SkybleColors.BrandGlow,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            val sub = buildString {
                                append(opt.extension.uppercase(Locale.US))
                                if (opt.isMuxed) append(" · Video + Audio")
                                if (opt.sizeText.isNotEmpty()) append(" · ${opt.sizeText}")
                            }
                            Text(text = sub, fontSize = 12.sp, color = SkybleColors.Muted)
                        }
                        PillActionChip(
                            text = "Download",
                            backgroundColor = if (opt.isAudioOnly) SkybleColors.Emerald else SkybleColors.Brand,
                            textColor = Color.White,
                            onClick = { onDownload(opt) }
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

// ------------------------------------------------------------ Screen 2: Downloads

@Composable
private fun DownloadsScreen(
    subTab: Int,
    activeJobs: List<DownloadJob>,
    failedJobs: List<DownloadJob>,
    doneJobs: List<DownloadJob>,
    folderLabel: String,
    onSelectSubTab: (Int) -> Unit,
    onCancelJob: (DownloadJob) -> Unit,
    onRemoveJob: (DownloadJob) -> Unit,
    onRetryJob: (DownloadJob) -> Unit,
    onPlayJob: (DownloadJob) -> Unit,
    onOpenExternal: (DownloadJob) -> Unit,
    onClearDone: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 720.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(SkybleColors.Surface)
                .border(1.dp, SkybleColors.Line, RoundedCornerShape(14.dp))
                .padding(4.dp)
        ) {
            SegmentTab(
                icon = ImageVector.vectorResource(R.drawable.ic_bolt),
                label = "Active (${activeJobs.size + failedJobs.size})",
                selected = subTab == 0,
                modifier = Modifier.weight(1f).testTag("downloads_tab_running"),
                onClick = { onSelectSubTab(0) }
            )
            SegmentTab(
                icon = ImageVector.vectorResource(R.drawable.ic_download),
                label = "Completed (${doneJobs.size})",
                selected = subTab == 1,
                modifier = Modifier.weight(1f).testTag("downloads_tab_done"),
                onClick = { onSelectSubTab(1) }
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (subTab == 0) {
                if (activeJobs.isEmpty() && failedJobs.isEmpty()) {
                    item {
                        StudioEmptyCard(
                            icon = ImageVector.vectorResource(R.drawable.ic_download),
                            title = "No active downloads",
                            subtitle = if (doneJobs.isNotEmpty()) {
                                "Your saved files are in the Completed tab"
                            } else {
                                "Search or paste a video link in the Search tab to begin"
                            }
                        )
                    }
                } else {
                    items(activeJobs, key = { it.id }) { job ->
                        ActiveJobCard(job = job, failed = false, onAction = { onCancelJob(job) }, onRetry = {})
                    }
                    if (failedJobs.isNotEmpty()) {
                        item {
                            Text(
                                text = "Incomplete",
                                style = MaterialTheme.typography.labelSmall,
                                color = SkybleColors.Muted,
                                modifier = Modifier.padding(start = 4.dp, top = 4.dp)
                            )
                        }
                        items(failedJobs, key = { it.id }) { job ->
                            ActiveJobCard(job = job, failed = true, onAction = { onRemoveJob(job) }, onRetry = { onRetryJob(job) })
                        }
                    }
                }
            } else {
                if (doneJobs.isEmpty()) {
                    item {
                        StudioEmptyCard(
                            icon = ImageVector.vectorResource(R.drawable.ic_library_music),
                            title = "Nothing downloaded yet",
                            subtitle = "Completed videos and audio tracks will appear here"
                        )
                    }
                } else {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${doneJobs.size} files · $folderLabel",
                                fontSize = 12.sp,
                                color = SkybleColors.Muted,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            PillActionChip(
                                text = "Clear List",
                                backgroundColor = SkybleColors.SurfaceMuted,
                                textColor = SkybleColors.Muted,
                                modifier = Modifier.testTag("clear_done_button"),
                                onClick = onClearDone
                            )
                        }
                    }
                    items(doneJobs, key = { it.id }) { job ->
                        DoneJobCard(
                            job = job,
                            onPlay = { onPlayJob(job) },
                            onOpenExternal = { onOpenExternal(job) },
                            onRemove = { onRemoveJob(job) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveJobCard(
    job: DownloadJob,
    failed: Boolean,
    onAction: () -> Unit,
    onRetry: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = SkybleColors.Surface,
        border = BorderStroke(1.dp, if (failed) SkybleColors.Bad.copy(alpha = 0.4f) else SkybleColors.Line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = job.title.ifEmpty { job.name },
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = SkybleColors.Ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (!failed && job.threadCount > 1) {
                            Surface(color = SkybleColors.SkySoft, shape = RoundedCornerShape(6.dp)) {
                                Text(
                                    text = "${job.threadCount}x Threads",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SkybleColors.Sky,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        if (job.speedText.isNotEmpty() && !failed) {
                            Surface(color = SkybleColors.EmeraldSoft, shape = RoundedCornerShape(6.dp)) {
                                Text(
                                    text = job.speedText,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SkybleColors.Emerald,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = buildString {
                                if (job.quality.isNotEmpty()) append(job.quality)
                                if (job.message.isNotEmpty()) {
                                    if (isNotEmpty()) append(" · ")
                                    append(job.message)
                                }
                            },
                            fontSize = 12.sp,
                            color = if (failed) SkybleColors.Bad else SkybleColors.Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                PillActionChip(
                    text = if (failed) "Remove" else "Cancel",
                    backgroundColor = if (failed) SkybleColors.SurfaceMuted else SkybleColors.BadSoft,
                    textColor = if (failed) SkybleColors.Muted else SkybleColors.Bad,
                    onClick = onAction
                )
            }

            if (!failed) {
                Spacer(modifier = Modifier.height(10.dp))
                val weightedPct = job.progressPercent.takeIf { it in 0..99 }
                val isProcessingStage = job.message.startsWith("Encoding") ||
                    job.message.startsWith("Muxing") ||
                    job.message.startsWith("Preparing")
                if (weightedPct != null) {
                    val fraction = (weightedPct / 100f).coerceIn(0f, 0.99f)
                    LinearProgressIndicator(
                        progress = { fraction },
                        color = SkybleColors.Brand,
                        trackColor = SkybleColors.SurfaceMuted,
                        strokeCap = StrokeCap.Round,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    val detailText = when {
                        isProcessingStage && job.message.isNotEmpty() -> "$weightedPct% · ${job.message}"
                        job.total > 0L -> {
                            val shown = job.done.coerceAtMost(job.total)
                            "$weightedPct% · ${MuxerEngine.sizeText(shown)} / ${MuxerEngine.sizeText(job.total)}"
                        }
                        job.done > 0L -> "$weightedPct% · ${MuxerEngine.sizeText(job.done)}"
                        else -> "$weightedPct% · ${job.message.ifEmpty { "Working…" }}"
                    }
                    Text(
                        text = detailText,
                        fontSize = 12.sp,
                        color = SkybleColors.Muted
                    )
                } else if (job.total > 0L) {
                    val shown = job.done.coerceAtMost(job.total)
                    val fraction = (shown.toFloat() / job.total.toFloat()).coerceIn(0f, 0.99f)
                    LinearProgressIndicator(
                        progress = { fraction },
                        color = SkybleColors.Brand,
                        trackColor = SkybleColors.SurfaceMuted,
                        strokeCap = StrokeCap.Round,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    val pct = ((shown * 100) / job.total).toInt().coerceAtMost(99)
                    Text(
                        text = "$pct% · ${MuxerEngine.sizeText(shown)} / ${MuxerEngine.sizeText(job.total)}",
                        fontSize = 12.sp,
                        color = SkybleColors.Muted
                    )
                } else {
                    LinearProgressIndicator(
                        color = SkybleColors.Brand,
                        trackColor = SkybleColors.SurfaceMuted,
                        strokeCap = StrokeCap.Round,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = MuxerEngine.sizeText(job.done),
                        fontSize = 12.sp,
                        color = SkybleColors.Muted
                    )
                }
            } else {
                Spacer(modifier = Modifier.height(10.dp))
                PillActionChip(
                    text = "Retry",
                    backgroundColor = SkybleColors.BrandSoft,
                    textColor = SkybleColors.BrandGlow,
                    onClick = onRetry
                )
            }
        }
    }
}

@Composable
private fun DoneJobCard(
    job: DownloadJob,
    onPlay: () -> Unit,
    onOpenExternal: () -> Unit,
    onRemove: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = SkybleColors.Surface,
        border = BorderStroke(1.dp, SkybleColors.Line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (job.isAudio) SkybleColors.EmeraldSoft else SkybleColors.SurfaceElevated)
                        .clickable(onClick = onPlay),
                    contentAlignment = Alignment.Center
                ) {
                    if (job.thumbnailUrl.isNotEmpty() && !job.isAudio) {
                        AsyncImage(
                            model = job.thumbnailUrl,
                            contentDescription = job.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = ImageVector.vectorResource(
                                if (job.isAudio) R.drawable.ic_headphones else R.drawable.ic_videocam
                            ),
                            contentDescription = null,
                            tint = if (job.isAudio) SkybleColors.Emerald else SkybleColors.BrandGlow
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = job.title.ifEmpty { job.name },
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = SkybleColors.Ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    val meta = buildString {
                        if (job.quality.isNotEmpty()) append(job.quality)
                        if (job.total > 0) {
                            if (isNotEmpty()) append(" · ")
                            append(MuxerEngine.sizeText(job.total))
                        }
                        if (job.finished > 0) {
                            if (isNotEmpty()) append(" · ")
                            append(JobStore.whenText(job.finished))
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = meta,
                            fontSize = 12.sp,
                            color = SkybleColors.Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (job.subtitleUri.isNotEmpty()) {
                            Surface(
                                color = SkybleColors.EmeraldSoft,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = "SRT",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SkybleColors.Emerald,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!job.mimeType.startsWith("image/")) {
                    PillActionChip(
                        text = "Play",
                        backgroundColor = SkybleColors.Brand,
                        textColor = Color.White,
                        onClick = onPlay
                    )
                }
                PillActionChip(
                    text = "Open External",
                    backgroundColor = SkybleColors.SurfaceMuted,
                    textColor = SkybleColors.Ink,
                    onClick = onOpenExternal
                )
                Spacer(modifier = Modifier.weight(1f))
                IconButton(onClick = onRemove) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Remove from list",
                        tint = SkybleColors.Muted,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

// ------------------------------------------------------------ Screen 4: Built-in Player Library

@Composable
private fun PlayerLibraryScreen(
    doneJobs: List<DownloadJob>,
    filter: Int,
    onSelectFilter: (Int) -> Unit,
    onPlayJob: (DownloadJob) -> Unit,
    onPickLocalFile: () -> Unit
) {
    val playable = doneJobs.filter { !it.mimeType.startsWith("image/") }
    val filtered = when (filter) {
        1 -> playable.filter { !it.isAudio }
        2 -> playable.filter { it.isAudio }
        else -> playable
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 720.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = SkybleColors.Surface,
            border = BorderStroke(1.dp, SkybleColors.Line),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Built-In Video & Audio Player",
                        style = MaterialTheme.typography.titleMedium,
                        color = SkybleColors.Ink
                    )
                    Text(
                        text = "HW/SW decoder, styled subtitles, gestures, speed, PiP & audio studio",
                        fontSize = 12.sp,
                        color = SkybleColors.Muted
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                PillActionChip(
                    text = "Open File",
                    backgroundColor = SkybleColors.Brand,
                    textColor = Color.White,
                    onClick = onPickLocalFile
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(SkybleColors.Surface)
                .border(1.dp, SkybleColors.Line, RoundedCornerShape(14.dp))
                .padding(4.dp)
        ) {
            SegmentTab(
                icon = ImageVector.vectorResource(R.drawable.ic_play_circle),
                label = "All (${playable.size})",
                selected = filter == 0,
                modifier = Modifier.weight(1f),
                onClick = { onSelectFilter(0) }
            )
            SegmentTab(
                icon = ImageVector.vectorResource(R.drawable.ic_videocam),
                label = "Video",
                selected = filter == 1,
                modifier = Modifier.weight(1f),
                onClick = { onSelectFilter(1) }
            )
            SegmentTab(
                icon = ImageVector.vectorResource(R.drawable.ic_headphones),
                label = "Audio",
                selected = filter == 2,
                modifier = Modifier.weight(1f),
                onClick = { onSelectFilter(2) }
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (filtered.isEmpty()) {
            StudioEmptyCard(
                icon = ImageVector.vectorResource(R.drawable.ic_play_circle),
                title = "No playable media yet",
                subtitle = "Downloaded videos & audio appear here, or tap 'Open File' to play media from device storage."
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filtered, key = { it.id }) { job ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = SkybleColors.Surface,
                        border = BorderStroke(1.dp, SkybleColors.Line),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPlayJob(job) }
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (job.isAudio) SkybleColors.EmeraldSoft else SkybleColors.BrandSoft),
                                contentAlignment = Alignment.Center
                            ) {
                                if (job.thumbnailUrl.isNotEmpty() && !job.isAudio) {
                                    AsyncImage(
                                        model = job.thumbnailUrl,
                                        contentDescription = job.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Icon(
                                        imageVector = if (job.isAudio) {
                                            ImageVector.vectorResource(R.drawable.ic_headphones)
                                        } else {
                                            Icons.Default.PlayArrow
                                        },
                                        contentDescription = null,
                                        tint = if (job.isAudio) SkybleColors.Emerald else SkybleColors.BrandGlow
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = job.title.ifEmpty { job.name },
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SkybleColors.Ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${if (job.isAudio) "Audio" else "Video"} · ${job.quality} · ${MuxerEngine.sizeText(job.total)}",
                                    fontSize = 12.sp,
                                    color = SkybleColors.Muted
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = "Play",
                                tint = SkybleColors.BrandGlow
                            )
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------ Shared UI Helpers

@Composable
private fun SegmentTab(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) SkybleColors.Brand else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) Color.White else SkybleColors.Muted,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = if (selected) Color.White else SkybleColors.Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun StudioEmptyCard(
    icon: ImageVector,
    title: String,
    subtitle: String
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = SkybleColors.Surface,
        border = BorderStroke(1.dp, SkybleColors.Line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(SkybleColors.BrandSoft),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = SkybleColors.BrandGlow,
                    modifier = Modifier.size(26.dp)
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = SkybleColors.Ink,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = SkybleColors.Muted,
                textAlign = TextAlign.Center
            )
        }
    }
}

private fun formatDuration(seconds: Long): String {
    if (seconds <= 0L) return ""
    val h = seconds / 3600L
    val m = (seconds % 3600L) / 60L
    val s = seconds % 60L
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%d:%02d", m, s)
    }
}

private fun formatCompact(count: Long): String = when {
    count >= 1_000_000L -> String.format(Locale.US, "%.1fM", count / 1_000_000.0)
    count >= 1_000L -> String.format(Locale.US, "%.1fK", count / 1_000.0)
    else -> count.toString()
}
