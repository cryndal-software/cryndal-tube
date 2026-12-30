package com.skyble.tube.data

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.StrictMode
import android.provider.MediaStore
import com.skyble.tube.model.DownloadJob
import com.skyble.tube.model.ResolutionResult
import com.skyble.tube.model.StreamOption
import com.skyble.tube.model.SubtitleOption
import com.skyble.tube.service.DownloadService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Shared application-scoped download coordinator used by MainViewModel, SharePopupActivity,
 * and DownloadService.
 */
object DownloadCoordinator {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var store: JobStore? = null

    private val tasks = ConcurrentHashMap<String, MuxerEngine.Task>()
    private val lastSave = ConcurrentHashMap<String, Long>()
    @Volatile
    private var lastUiRefreshMs = 0L

    private val _activeJobs = MutableStateFlow<List<DownloadJob>>(emptyList())
    val activeJobs: StateFlow<List<DownloadJob>> = _activeJobs.asStateFlow()

    private val _failedJobs = MutableStateFlow<List<DownloadJob>>(emptyList())
    val failedJobs: StateFlow<List<DownloadJob>> = _failedJobs.asStateFlow()

    private val _doneJobs = MutableStateFlow<List<DownloadJob>>(emptyList())
    val doneJobs: StateFlow<List<DownloadJob>> = _doneJobs.asStateFlow()

    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val toasts: SharedFlow<String> = _toasts.asSharedFlow()

    @Synchronized
    fun init(context: Context): JobStore {
        SettingsStore.init(context)
        val existing = store
        if (existing != null) return existing
        val created = JobStore(context.applicationContext)
        store = created
        reconcile(created)
        refreshLists()
        return created
    }

    private fun ensureStore(context: Context): JobStore = init(context)

    fun refreshLists() {
        val s = store ?: return
        _activeJobs.value = s.byState(DownloadJob.STATE_QUEUED, DownloadJob.STATE_RUNNING)
        _failedJobs.value = s.byState(DownloadJob.STATE_FAILED)
        _doneJobs.value = s.byState(DownloadJob.STATE_DONE)
    }

    fun startDownload(
        context: Context,
        option: StreamOption,
        title: String,
        videoId: String,
        thumbnailUrl: String = "",
        sourceLabel: String = "YouTube",
        subtitles: List<SubtitleOption> = emptyList()
    ): DownloadJob {
        val s = ensureStore(context)
        val base = JobStore.cleanName(title)
        val ext = option.extension.ifEmpty { if (option.isAudioOnly) "m4a" else "mp4" }
        val fileName = "$base.$ext"
        val mime = when (ext) {
            "m4a" -> "audio/mp4"
            "webm" -> "video/webm"
            else -> "video/mp4"
        }
        val threads = SettingsStore.init(context).effectiveThreadCount

        val created = s.add(
            DownloadJob(
                title = title.ifBlank { fileName },
                quality = option.quality,
                name = fileName,
                state = DownloadJob.STATE_QUEUED,
                videoId = videoId,
                videoUrl = option.url,
                audioUrl = option.audioUrl,
                total = parseSize(option.sizeText),
                created = System.currentTimeMillis(),
                message = "Queued",
                thumbnailUrl = thumbnailUrl,
                isAudio = option.isAudioOnly,
                mimeType = mime,
                threadCount = threads,
                sourceLabel = sourceLabel,
                needsAudioExtraction = option.needsAudioExtraction,
                targetAudioBitrate = option.targetAudioBitrate,
                isWebM = option.isWebM
            )
        )
        runMuxerJob(context.applicationContext, created, subtitles)
        refreshLists()
        DownloadService.start(context.applicationContext)
        return created
    }

    private fun runMuxerJob(
        appCtx: Context,
        initialJob: DownloadJob,
        subtitles: List<SubtitleOption> = emptyList()
    ) {
        val s = ensureStore(appCtx)
        val running = initialJob.copy(
            state = DownloadJob.STATE_RUNNING,
            message = "Starting"
        )
        s.save(running)
        refreshLists()

        val task = MuxerEngine.start(
            ctx = appCtx,
            videoId = running.videoId,
            quality = running.quality,
            videoUrl = running.videoUrl,
            audioUrl = running.audioUrl,
            name = running.name,
            total = running.total,
            isAudioOnly = running.isAudio,
            needsAudioExtraction = running.needsAudioExtraction,
            targetAudioBitrate = running.targetAudioBitrate,
            isWebM = running.isWebM,
            subtitles = subtitles,
            listener = object : MuxerEngine.Listener {
                override fun progress(
                    done: Long,
                    total: Long,
                    stage: String,
                    speedText: String,
                    threads: Int,
                    progressPercent: Int
                ) {
                    val live = s.byId(running.id) ?: return
                    if (live.state == DownloadJob.STATE_CANCELLED) return
                    val updated = live.copy(
                        done = done,
                        total = if (total > 0) total else live.total,
                        progressPercent = progressPercent,
                        message = stage,
                        speedText = speedText,
                        threadCount = threads,
                        state = DownloadJob.STATE_RUNNING
                    )
                    persistThrottled(s, updated)
                    val now = System.currentTimeMillis()
                    if (now - lastUiRefreshMs >= 180L) {
                        lastUiRefreshMs = now
                        refreshLists()
                    }
                }

                override fun done(uri: String, name: String, bytes: Long) {
                    val live = s.byId(running.id)
                    tasks.remove(running.id)
                    if (live == null || live.state == DownloadJob.STATE_CANCELLED) return
                    val updated = live.copy(
                        state = DownloadJob.STATE_DONE,
                        uri = uri,
                        name = name.ifEmpty { live.name },
                        done = bytes,
                        total = bytes,
                        progressPercent = 100,
                        finished = System.currentTimeMillis(),
                        message = "",
                        speedText = ""
                    )
                    s.save(updated, persistToDisk = true)
                    refreshLists()
                    val folderLabel = SettingsStore.current().downloadFolderLabel
                    val destLabel = if (updated.isAudio) "$folderLabel/Audio" else folderLabel
                    _toasts.tryEmit("Saved to $destLabel")
                    DownloadService.notifyCompletion(
                        context = appCtx,
                        title = updated.title.ifEmpty { updated.name },
                        success = true,
                        detail = MuxerEngine.sizeText(bytes)
                    )
                }

                override fun fail(message: String) {
                    val live = s.byId(running.id)
                    tasks.remove(running.id)
                    if (live == null || live.state == DownloadJob.STATE_CANCELLED) return
                    val err = message.ifEmpty { "Failed" }
                    val updated = live.copy(
                        state = DownloadJob.STATE_FAILED,
                        message = err,
                        speedText = ""
                    )
                    s.save(updated, persistToDisk = true)
                    refreshLists()
                    DownloadService.notifyCompletion(
                        context = appCtx,
                        title = updated.title.ifEmpty { updated.name },
                        success = false,
                        detail = err
                    )
                }

                override fun onSubtitleSaved(uri: String, name: String, languageCode: String) {
                    val live = s.byId(running.id) ?: return
                    s.save(
                        live.copy(
                            subtitleUri = uri,
                            subtitleName = name,
                            subtitleLang = languageCode
                        ),
                        persistToDisk = true
                    )
                    refreshLists()
                }
            }
        )
        tasks[running.id] = task
    }

    fun cancelJob(context: Context, job: DownloadJob) {
        val s = ensureStore(context)
        s.save(job.copy(state = DownloadJob.STATE_CANCELLED, message = "Cancelled", speedText = ""))
        tasks.remove(job.id)?.cancel()
        refreshLists()
    }

    fun cancelAll(context: Context) {
        val s = ensureStore(context)
        for (job in _activeJobs.value) {
            s.save(job.copy(state = DownloadJob.STATE_CANCELLED, message = "Cancelled", speedText = ""))
            tasks.remove(job.id)?.cancel()
        }
        refreshLists()
    }

    fun removeJob(context: Context, job: DownloadJob) {
        ensureStore(context).remove(job.id)
        refreshLists()
    }

    fun clearDone(context: Context) {
        ensureStore(context).clearDone()
        refreshLists()
    }

    fun retryJob(context: Context, job: DownloadJob, onUnavailable: () -> Unit) {
        val id = job.videoId
        if (id.length != 11) {
            _toasts.tryEmit("Original link unavailable; please paste link again")
            return
        }
        _toasts.tryEmit("Refreshing stream link…")
        scope.launch {
            val res: ResolutionResult? = withContext(Dispatchers.IO) {
                try {
                    SocialExtractor.resolve("https://www.youtube.com/watch?v=$id")
                } catch (_: Throwable) {
                    null
                }
            }
            val options = res?.options ?: emptyList()
            if (options.isEmpty()) {
                onUnavailable()
                return@launch
            }
            val pick = options.firstOrNull { it.quality == job.quality && it.isAudioOnly == job.isAudio }
                ?: options.firstOrNull { it.isAudioOnly == job.isAudio }
                ?: options.first()
            ensureStore(context).remove(job.id)
            startDownload(
                context = context,
                option = pick,
                title = job.title,
                videoId = id,
                thumbnailUrl = job.thumbnailUrl,
                sourceLabel = job.sourceLabel.ifEmpty { "YouTube" },
                subtitles = res?.subtitles ?: emptyList()
            )
        }
    }

    fun resolvePlayableUri(context: Context, job: DownloadJob): Uri? {
        if (job.uri.isNotEmpty()) {
            try {
                return Uri.parse(job.uri)
            } catch (_: Exception) {
            }
        }
        namedUri(context, job.name)?.let { return it }
        return null
    }

    fun openExternal(context: Context, job: DownloadJob) {
        val uri = resolvePlayableUri(context, job)
        if (uri == null) {
            _toasts.tryEmit("File saved in ${SettingsStore.current().downloadFolderLabel}")
            return
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, job.mimeType.ifEmpty { if (job.isAudio) "audio/*" else "video/mp4" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (uri.scheme == "file") {
            try {
                StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().build())
            } catch (_: Throwable) {
            }
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            _toasts.tryEmit("No external player app installed")
        }
    }

    private fun namedUri(context: Context, name: String): Uri? {
        if (Build.VERSION.SDK_INT < 29 || name.isEmpty()) return null
        var c: android.database.Cursor? = null
        return try {
            c = context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Downloads._ID),
                "${MediaStore.Downloads.DISPLAY_NAME}=?",
                arrayOf(name),
                "${MediaStore.Downloads.DATE_ADDED} DESC"
            )
            if (c != null && c.moveToFirst()) {
                ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0))
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            try { c?.close() } catch (_: Exception) {}
        }
    }

    private fun reconcile(s: JobStore) {
        for (job in s.byState(DownloadJob.STATE_QUEUED, DownloadJob.STATE_RUNNING)) {
            if (!tasks.containsKey(job.id)) {
                s.save(job.copy(state = DownloadJob.STATE_FAILED, message = "Interrupted when app closed"))
            }
        }
    }

    private fun persistThrottled(s: JobStore, job: DownloadJob) {
        val now = System.currentTimeMillis()
        val last = lastSave[job.id]
        if (last != null && now - last < 1500L) {
            s.save(job, persistToDisk = false)
            return
        }
        lastSave[job.id] = now
        s.save(job, persistToDisk = true)
    }

    private fun parseSize(text: String?): Long {
        if (text.isNullOrBlank()) return 0L
        return try {
            var s = text.trim().uppercase(Locale.US)
            var mul = 1.0
            when {
                s.endsWith("KB") -> { mul = 1024.0; s = s.dropLast(2) }
                s.endsWith("MB") -> { mul = 1048576.0; s = s.dropLast(2) }
                s.endsWith("GB") -> { mul = 1073741824.0; s = s.dropLast(2) }
                s.endsWith("B") -> { s = s.dropLast(1) }
            }
            (s.trim().replace(",", ".").toDouble() * mul).toLong()
        } catch (_: Exception) {
            0L
        }
    }
}
