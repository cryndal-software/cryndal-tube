package com.skyble.tube.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import com.skyble.tube.model.WhatsAppStatusItem
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale

/**
 * Loads WhatsApp / WhatsApp Business status stories safely via Storage Access Framework (SAF)
 * on Android 11+ (or legacy directory fallback on Android 7-10) and saves them to Downloads.
 */
object WhatsAppStatusRepository {

    private const val PREFS = "wa_status_prefs"
    private const val KEY_TREE_URI = "wa_tree_uri"

    fun savedTreeUri(context: Context): Uri? {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_TREE_URI, null) ?: return null
        return try {
            Uri.parse(raw)
        } catch (_: Exception) {
            null
        }
    }

    fun persistTreeUri(context: Context, uri: Uri) {
        try {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TREE_URI, uri.toString())
            .apply()
    }

    fun buildPickerIntent(): Intent {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        if (Build.VERSION.SDK_INT >= 26) {
            val initialUri = Uri.parse(
                "content://com.android.externalstorage.documents/document/primary%3AAndroid%2Fmedia%2Fcom.whatsapp%2FWhatsApp%2FMedia%2F.Statuses"
            )
            intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, initialUri)
        }
        return intent
    }

    fun loadStatuses(context: Context): List<WhatsAppStatusItem> {
        val treeUri = savedTreeUri(context)
        if (treeUri != null) {
            val fromSaf = loadFromSaf(context, treeUri)
            if (fromSaf.isNotEmpty()) return fromSaf
        }
        return loadFromLegacyFolders()
    }

    private fun loadFromSaf(context: Context, treeUri: Uri): List<WhatsAppStatusItem> {
        val results = ArrayList<WhatsAppStatusItem>()
        try {
            val root = DocumentFile.fromTreeUri(context, treeUri) ?: return results
            if (!root.canRead()) return results
            val children = root.listFiles()
            for (file in children) {
                val name = file.name ?: continue
                if (name.startsWith(".")) continue
                val lower = name.lowercase(Locale.US)
                val isVideo = lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".3gp")
                val isImage = lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp")
                if (!isVideo && !isImage) continue
                results.add(
                    WhatsAppStatusItem(
                        uri = file.uri.toString(),
                        name = name,
                        isVideo = isVideo,
                        sizeBytes = file.length(),
                        lastModified = file.lastModified()
                    )
                )
            }
            results.sortByDescending { it.lastModified }
        } catch (_: Exception) {
        }
        return results
    }

    @Suppress("DEPRECATION")
    private fun loadFromLegacyFolders(): List<WhatsAppStatusItem> {
        val ext = Environment.getExternalStorageDirectory() ?: return emptyList()
        val candidates = listOf(
            File(ext, "Android/media/com.whatsapp/WhatsApp/Media/.Statuses"),
            File(ext, "WhatsApp/Media/.Statuses"),
            File(ext, "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/.Statuses"),
            File(ext, "WhatsApp Business/Media/.Statuses")
        )
        val out = ArrayList<WhatsAppStatusItem>()
        for (dir in candidates) {
            if (!dir.exists() || !dir.isDirectory || !dir.canRead()) continue
            val files = dir.listFiles() ?: continue
            for (f in files) {
                val name = f.name
                if (name.startsWith(".")) continue
                val lower = name.lowercase(Locale.US)
                val isVideo = lower.endsWith(".mp4") || lower.endsWith(".mkv")
                val isImage = lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp")
                if (!isVideo && !isImage) continue
                out.add(
                    WhatsAppStatusItem(
                        uri = Uri.fromFile(f).toString(),
                        name = name,
                        isVideo = isVideo,
                        sizeBytes = f.length(),
                        lastModified = f.lastModified()
                    )
                )
            }
        }
        return out.sortedByDescending { it.lastModified }
    }

    fun saveStatusToDownloads(context: Context, item: WhatsAppStatusItem): Uri? {
        var temp: File? = null
        return try {
            val srcUri = Uri.parse(item.uri)
            val suffix = if (item.isVideo) ".mp4" else ".jpg"
            temp = File.createTempFile("wa-status", suffix, context.cacheDir)
            val input = if (srcUri.scheme == "file") {
                FileInputStream(File(srcUri.path ?: return null))
            } else {
                context.contentResolver.openInputStream(srcUri)
            } ?: return null

            input.use { stream ->
                FileOutputStream(temp).use { os ->
                    val buf = ByteArray(65536)
                    while (true) {
                        val read = stream.read(buf)
                        if (read <= 0) break
                        os.write(buf, 0, read)
                    }
                }
            }
            val mime = if (item.isVideo) "video/mp4" else "image/jpeg"
            val clean = "WA_Status_${System.currentTimeMillis() / 1000}_${item.name}"
            MuxerEngine.publish(context, temp, clean, mime)
        } catch (_: Exception) {
            null
        } finally {
            try { temp?.delete() } catch (_: Exception) {}
        }
    }
}
