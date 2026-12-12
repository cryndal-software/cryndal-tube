package com.skyble.tube.data

import android.content.Context
import android.content.SharedPreferences
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonWriter
import com.skyble.tube.model.DownloadJob
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class JobStore(ctx: Context?) {

    private val prefs: SharedPreferences? = try {
        val app = ctx?.applicationContext ?: ctx
        app?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    } catch (_: Throwable) {
        null
    }

    private val jobs = ArrayList<DownloadJob>()
    private var loaded = false
    private var seq = 0

    @Synchronized
    fun all(): List<DownloadJob> {
        load()
        return ArrayList(jobs)
    }

    @Synchronized
    fun byId(id: String?): DownloadJob? {
        load()
        if (id.isNullOrEmpty()) return null
        return jobs.firstOrNull { it.id == id }
    }

    @Synchronized
    fun byState(vararg states: String): List<DownloadJob> {
        load()
        if (states.isEmpty()) return ArrayList(jobs)
        val set = states.toSet()
        return jobs.filter { it.state in set }
    }

    @Synchronized
    fun add(job: DownloadJob): DownloadJob {
        load()
        val withDefaults = job.copy(
            id = if (job.id.isEmpty()) newId() else job.id,
            created = if (job.created <= 0L) System.currentTimeMillis() else job.created,
            state = if (job.state.isEmpty()) DownloadJob.STATE_QUEUED else job.state
        )
        val at = indexOf(withDefaults.id)
        if (at >= 0) {
            jobs[at] = withDefaults
        } else {
            jobs.add(withDefaults)
        }
        tidy()
        persist()
        return withDefaults
    }

    @Synchronized
    fun save(job: DownloadJob, persistToDisk: Boolean = true) {
        load()
        if (job.id.isEmpty()) {
            add(job)
            return
        }
        val at = indexOf(job.id)
        if (at >= 0) {
            jobs[at] = job
        } else {
            jobs.add(job)
        }
        tidy()
        if (persistToDisk) {
            persist()
        }
    }

    @Synchronized
    fun remove(id: String?) {
        load()
        if (id == null) return
        val at = indexOf(id)
        if (at < 0) return
        jobs.removeAt(at)
        persist()
    }

    @Synchronized
    fun clearDone() {
        load()
        val removed = jobs.removeAll {
            it.state == DownloadJob.STATE_DONE || it.state == DownloadJob.STATE_CANCELLED
        }
        if (removed) persist()
    }

    private fun load() {
        if (loaded) return
        loaded = true
        jobs.clear()
        val raw = try {
            prefs?.getString(KEY, "")
        } catch (_: Throwable) {
            null
        }
        if (raw.isNullOrBlank()) return
        try {
            val arr = JsonParser.array().from(raw)
            for (i in 0 until arr.size) {
                val item = arr[i]
                if (item is JsonObject) {
                    jobs.add(read(item))
                }
            }
        } catch (_: Throwable) {
            jobs.clear()
        }
        tidy()
    }

    private fun persist() {
        if (prefs == null) return
        try {
            prefs.edit().putString(KEY, write()).apply()
        } catch (_: Throwable) {
        }
    }

    private fun write(): String {
        val w = JsonWriter.string()
        w.array()
        for (j in jobs) {
            w.`object`()
            w.value("id", j.id)
            w.value("title", j.title)
            w.value("quality", j.quality)
            w.value("name", j.name)
            w.value("state", j.state)
            w.value("videoId", j.videoId)
            w.value("videoUrl", j.videoUrl)
            w.value("audioUrl", j.audioUrl)
            w.value("dmId", j.dmId)
            w.value("uri", j.uri)
            w.value("done", j.done)
            w.value("total", j.total)
            w.value("attempt", j.attempt)
            w.value("created", j.created)
            w.value("finished", j.finished)
            w.value("message", j.message)
            w.value("thumbnailUrl", j.thumbnailUrl)
            w.value("isAudio", j.isAudio)
            w.value("mimeType", j.mimeType)
            w.value("sourceLabel", j.sourceLabel)
            w.end()
        }
        w.end()
        return w.done()
    }

    private fun read(o: JsonObject): DownloadJob = DownloadJob(
        id = str(o, "id"),
        title = str(o, "title"),
        quality = str(o, "quality"),
        name = str(o, "name"),
        state = str(o, "state"),
        videoId = str(o, "videoId"),
        videoUrl = str(o, "videoUrl"),
        audioUrl = str(o, "audioUrl"),
        dmId = num(o, "dmId"),
        uri = str(o, "uri"),
        done = num(o, "done"),
        total = num(o, "total"),
        attempt = num(o, "attempt").toInt(),
        created = num(o, "created"),
        finished = num(o, "finished"),
        message = str(o, "message"),
        thumbnailUrl = str(o, "thumbnailUrl"),
        isAudio = bool(o, "isAudio"),
        mimeType = str(o, "mimeType").ifEmpty { "video/mp4" },
        sourceLabel = str(o, "sourceLabel")
    )

    private fun str(o: JsonObject, key: String): String = (o[key] as? String) ?: ""

    private fun num(o: JsonObject, key: String): Long = (o[key] as? Number)?.toLong() ?: 0L

    private fun bool(o: JsonObject, key: String): Boolean = (o[key] as? Boolean) ?: false

    private fun indexOf(id: String): Int = jobs.indexOfFirst { it.id == id }

    private fun newId(): String {
        val now = System.currentTimeMillis()
        var id: String
        do {
            seq++
            id = "$now-$seq"
        } while (indexOf(id) >= 0)
        return id
    }

    private fun tidy() {
        jobs.sortByDescending { it.created }
        while (jobs.size > MAX_JOBS) {
            val drop = jobs.indexOfLast {
                it.state == DownloadJob.STATE_DONE || it.state == DownloadJob.STATE_CANCELLED
            }
            if (drop < 0) break
            jobs.removeAt(drop)
        }
    }

    companion object {
        private const val PREFS = "jobs"
        private const val KEY = "jobs"
        private const val MAX_JOBS = 200
        private const val MAX_NAME = 60
        private const val FALLBACK_NAME = "skyble-media"

        fun whenText(millis: Long): String {
            if (millis <= 0) return ""
            val then = Calendar.getInstance().apply { timeInMillis = millis }
            val now = Calendar.getInstance()
            val clock = SimpleDateFormat("HH:mm", Locale.US).format(Date(millis))
            if (sameDay(then, now)) return "Today $clock"
            val yday = Calendar.getInstance().apply {
                timeInMillis = now.timeInMillis
                add(Calendar.DAY_OF_YEAR, -1)
            }
            if (sameDay(then, yday)) return "Yesterday $clock"
            return SimpleDateFormat("d MMM HH:mm", Locale.US).format(Date(millis))
        }

        private fun sameDay(a: Calendar, b: Calendar): Boolean =
            a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
                a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)

        fun cleanName(title: String?): String {
            if (title == null) return FALLBACK_NAME
            val sb = StringBuilder(title.length)
            for (c in title) {
                if (c == '\\' || c == '/' || c == ':' || c == '*' || c == '?' ||
                    c == '"' || c == '<' || c == '>' || c == '|' || c < ' '
                ) {
                    sb.append(' ')
                } else {
                    sb.append(c)
                }
            }
            var s = sb.toString().replace(Regex("\\s+"), " ").trim()
            if (s.length > MAX_NAME) {
                var cut = MAX_NAME
                if (Character.isHighSurrogate(s[cut - 1])) cut--
                s = s.substring(0, cut).trim()
            }
            return s.ifEmpty { FALLBACK_NAME }
        }
    }
}
