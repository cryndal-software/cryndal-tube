package com.skyble.tube.data

import android.content.Context
import android.content.SharedPreferences
import com.skyble.tube.model.DownloadJob
import org.json.JSONArray
import org.json.JSONObject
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
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                jobs.add(read(item))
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
        val arr = JSONArray()
        for (j in jobs) {
            val o = JSONObject().apply {
                put("id", j.id)
                put("title", j.title)
                put("quality", j.quality)
                put("name", j.name)
                put("state", j.state)
                put("videoId", j.videoId)
                put("videoUrl", j.videoUrl)
                put("audioUrl", j.audioUrl)
                put("dmId", j.dmId)
                put("uri", j.uri)
                put("done", j.done)
                put("total", j.total)
                put("attempt", j.attempt)
                put("created", j.created)
                put("finished", j.finished)
                put("message", j.message)
                put("thumbnailUrl", j.thumbnailUrl)
                put("isAudio", j.isAudio)
                put("mimeType", j.mimeType)
                put("sourceLabel", j.sourceLabel)
                put("subtitleUri", j.subtitleUri)
                put("subtitleName", j.subtitleName)
                put("subtitleLang", j.subtitleLang)
            }
            arr.put(o)
        }
        return arr.toString()
    }

    private fun read(o: JSONObject): DownloadJob = DownloadJob(
        id = o.optString("id", ""),
        title = o.optString("title", ""),
        quality = o.optString("quality", ""),
        name = o.optString("name", ""),
        state = o.optString("state", ""),
        videoId = o.optString("videoId", ""),
        videoUrl = o.optString("videoUrl", ""),
        audioUrl = o.optString("audioUrl", ""),
        dmId = o.optLong("dmId", 0L),
        uri = o.optString("uri", ""),
        done = o.optLong("done", 0L),
        total = o.optLong("total", 0L),
        attempt = o.optInt("attempt", 0),
        created = o.optLong("created", 0L),
        finished = o.optLong("finished", 0L),
        message = o.optString("message", ""),
        thumbnailUrl = o.optString("thumbnailUrl", ""),
        isAudio = o.optBoolean("isAudio", false),
        mimeType = o.optString("mimeType", "video/mp4").ifEmpty { "video/mp4" },
        sourceLabel = o.optString("sourceLabel", ""),
        subtitleUri = o.optString("subtitleUri", ""),
        subtitleName = o.optString("subtitleName", ""),
        subtitleLang = o.optString("subtitleLang", "")
    )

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
        private const val FALLBACK_NAME = "cryndal-media"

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
