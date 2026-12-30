package com.skyble.tube.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.compose.runtime.Immutable
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AppThemeMode(val label: String) {
    DARK("Dark Studio"),
    LIGHT("Light Clean"),
    SYSTEM("System Default")
}

enum class DecoderMode(val shortLabel: String, val title: String, val subtitle: String) {
    AUTO("AUTO", "Auto", "Hardware first with automatic software fallback"),
    HW("HW", "Hardware (HW)", "GPU decoding for smooth 4K and best battery"),
    SW("SW", "Software (SW)", "CPU decoding for stubborn or unsupported videos")
}

@Immutable
data class AppSettings(
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val multiThreadEnabled: Boolean = true,
    val threadCount: Int = 4,
    val downloadFolderUri: String = "",
    val downloadFolderLabel: String = "Downloads/Cryndal Tube",
    val showNotifications: Boolean = true,
    val preferredAudioKbps: Int = 320,
    val autoDownloadSubtitles: Boolean = true,
    val decoderMode: DecoderMode = DecoderMode.AUTO,
    val subtitleTextScale: Float = 1.0f,
    val subtitleBackground: Boolean = true
) {
    val effectiveThreadCount: Int
        get() = if (multiThreadEnabled) threadCount.coerceIn(1, 8) else 1
}

/**
 * Persists user preferences (Theme, Multi-thread download settings, Custom download folder,
 * background notification toggle, preferred audio bitrate, auto-download subtitles,
 * HW/SW decoder preference, and subtitle appearance) in SharedPreferences.
 */
object SettingsStore {

    private const val PREFS = "cryndal_settings"
    private const val KEY_THEME = "theme_mode"
    private const val KEY_MULTI_THREAD = "multi_thread_enabled"
    private const val KEY_THREAD_COUNT = "thread_count"
    private const val KEY_FOLDER_URI = "download_folder_uri"
    private const val KEY_FOLDER_LABEL = "download_folder_label"
    private const val KEY_NOTIFICATIONS = "show_notifications"
    private const val KEY_AUDIO_KBPS = "preferred_audio_kbps"
    private const val KEY_AUTO_SUBTITLES = "auto_download_subtitles"
    private const val KEY_DECODER_MODE = "decoder_mode"
    private const val KEY_SUB_SCALE = "subtitle_text_scale"
    private const val KEY_SUB_BG = "subtitle_background"

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    @Volatile
    private var initialized = false

    fun current(): AppSettings = _settings.value

    @Synchronized
    fun init(context: Context): AppSettings {
        if (initialized) return _settings.value
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val themeStr = prefs.getString(KEY_THEME, AppThemeMode.SYSTEM.name) ?: AppThemeMode.SYSTEM.name
        val theme = try {
            AppThemeMode.valueOf(themeStr)
        } catch (_: Exception) {
            AppThemeMode.SYSTEM
        }
        val decStr = prefs.getString(KEY_DECODER_MODE, DecoderMode.AUTO.name) ?: DecoderMode.AUTO.name
        val decoder = try {
            DecoderMode.valueOf(decStr)
        } catch (_: Exception) {
            DecoderMode.AUTO
        }
        val loaded = AppSettings(
            themeMode = theme,
            multiThreadEnabled = prefs.getBoolean(KEY_MULTI_THREAD, true),
            threadCount = prefs.getInt(KEY_THREAD_COUNT, 4).coerceIn(1, 8),
            downloadFolderUri = prefs.getString(KEY_FOLDER_URI, "") ?: "",
            downloadFolderLabel = prefs.getString(KEY_FOLDER_LABEL, "Downloads/Cryndal Tube")
                ?: "Downloads/Cryndal Tube",
            showNotifications = prefs.getBoolean(KEY_NOTIFICATIONS, true),
            preferredAudioKbps = prefs.getInt(KEY_AUDIO_KBPS, 320),
            autoDownloadSubtitles = prefs.getBoolean(KEY_AUTO_SUBTITLES, true),
            decoderMode = decoder,
            subtitleTextScale = prefs.getFloat(KEY_SUB_SCALE, 1.0f).coerceIn(0.75f, 1.6f),
            subtitleBackground = prefs.getBoolean(KEY_SUB_BG, true)
        )
        _settings.value = loaded
        initialized = true
        return loaded
    }

    private fun save(context: Context, transform: (AppSettings) -> AppSettings) {
        init(context)
        val next = transform(_settings.value)
        _settings.value = next
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME, next.themeMode.name)
            .putBoolean(KEY_MULTI_THREAD, next.multiThreadEnabled)
            .putInt(KEY_THREAD_COUNT, next.threadCount)
            .putString(KEY_FOLDER_URI, next.downloadFolderUri)
            .putString(KEY_FOLDER_LABEL, next.downloadFolderLabel)
            .putBoolean(KEY_NOTIFICATIONS, next.showNotifications)
            .putInt(KEY_AUDIO_KBPS, next.preferredAudioKbps)
            .putBoolean(KEY_AUTO_SUBTITLES, next.autoDownloadSubtitles)
            .putString(KEY_DECODER_MODE, next.decoderMode.name)
            .putFloat(KEY_SUB_SCALE, next.subtitleTextScale)
            .putBoolean(KEY_SUB_BG, next.subtitleBackground)
            .apply()
    }

    fun setThemeMode(context: Context, mode: AppThemeMode) {
        save(context) { it.copy(themeMode = mode) }
    }

    fun setMultiThreadEnabled(context: Context, enabled: Boolean) {
        save(context) { it.copy(multiThreadEnabled = enabled) }
    }

    fun setThreadCount(context: Context, count: Int) {
        save(context) { it.copy(threadCount = count.coerceIn(1, 8)) }
    }

    fun setShowNotifications(context: Context, enabled: Boolean) {
        save(context) { it.copy(showNotifications = enabled) }
    }

    fun setPreferredAudioKbps(context: Context, kbps: Int) {
        save(context) { it.copy(preferredAudioKbps = kbps) }
    }

    fun setAutoDownloadSubtitles(context: Context, enabled: Boolean) {
        save(context) { it.copy(autoDownloadSubtitles = enabled) }
    }

    fun setDecoderMode(context: Context, mode: DecoderMode) {
        save(context) { it.copy(decoderMode = mode) }
    }

    fun setSubtitleTextScale(context: Context, scale: Float) {
        save(context) { it.copy(subtitleTextScale = scale.coerceIn(0.75f, 1.6f)) }
    }

    fun setSubtitleBackground(context: Context, enabled: Boolean) {
        save(context) { it.copy(subtitleBackground = enabled) }
    }

    fun setDownloadFolder(context: Context, uri: Uri) {
        val appCtx = context.applicationContext
        try {
            val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            appCtx.contentResolver.takePersistableUriPermission(uri, takeFlags)
        } catch (_: Exception) {
        }
        val docName = try {
            DocumentFile.fromTreeUri(appCtx, uri)?.name
        } catch (_: Exception) {
            null
        }
        val friendlyLabel = docName?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast(':')?.ifBlank { null }
            ?: "Custom Folder"
        save(appCtx) {
            it.copy(
                downloadFolderUri = uri.toString(),
                downloadFolderLabel = friendlyLabel
            )
        }
    }

    fun resetDownloadFolder(context: Context) {
        save(context) {
            it.copy(
                downloadFolderUri = "",
                downloadFolderLabel = "Downloads/Cryndal Tube"
            )
        }
    }

    fun buildFolderPickerIntent(): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
            if (Build.VERSION.SDK_INT >= 26) {
                putExtra(
                    DocumentsContract.EXTRA_INITIAL_URI,
                    Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload")
                )
            }
        }
    }
}
