package com.mai.assistant.actions

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File

data class PhoneFileHit(
    val name: String,
    val pathOrUri: String,
    val source: String,
    val sizeBytes: Long,
)

/**
 * Play-Protect-safe file search across accessible Phone storage (app Downloads, models, MediaStore Files)
 * with ZERO MANAGE_EXTERNAL_STORAGE permission required.
 */
object PhoneFileSearch {

    fun search(context: Context, query: String, limit: Int = 15): List<PhoneFileHit> {
        val q = query.trim().lowercase()
        val results = mutableListOf<PhoneFileHit>()

        // 1. Search app-scoped persistent folders (models, Downloads)
        val dirs = listOfNotNull(
            "MAi Downloads" to context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
            "MAi Models" to context.getExternalFilesDir("models"),
        )
        for ((label, dir) in dirs) {
            if (dir == null || !dir.exists()) continue
            dir.listFiles()?.forEach { f ->
                if (f.isFile && (q.isEmpty() || f.name.lowercase().contains(q))) {
                    results.add(PhoneFileHit(f.name, f.absolutePath, label, f.length()))
                }
            }
        }

        // 2. Query MediaStore.Files for Documents, Downloads, Pictures, APKs, ZIPs, PDFs
        if (results.size < limit) {
            runCatching {
                val uri: Uri = MediaStore.Files.getContentUri("external")
                val projection = arrayOf(
                    MediaStore.Files.FileColumns._ID,
                    MediaStore.Files.FileColumns.DISPLAY_NAME,
                    MediaStore.Files.FileColumns.SIZE,
                    MediaStore.Files.FileColumns.RELATIVE_PATH,
                )
                val selection = if (q.isNotEmpty()) "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?" else null
                val args = if (q.isNotEmpty()) arrayOf("%$q%") else null
                context.contentResolver.query(
                    uri,
                    projection,
                    selection,
                    args,
                    "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC",
                )?.use { c ->
                    while (c.moveToNext() && results.size < limit) {
                        val id = c.getLong(0)
                        val name = c.getString(1) ?: continue
                        val size = c.getLong(2)
                        val rel = c.getString(3) ?: "Storage"
                        val itemUri = Uri.withAppendedPath(uri, id.toString()).toString()
                        if (results.none { it.name == name && it.sizeBytes == size }) {
                            results.add(PhoneFileHit(name, itemUri, rel.trimEnd('/'), size))
                        }
                    }
                }
            }
        }
        return results.take(limit)
    }

    fun formatSearchReply(query: String, hits: List<PhoneFileHit>): String {
        if (hits.isEmpty()) {
            return if (query.isBlank()) "No files found in accessible phone storage."
            else "No files matching '$query' found on phone storage."
        }
        val lines = hits.take(8).joinToString("\n") { h ->
            val sizeLabel = if (h.sizeBytes >= 1024 * 1024) {
                String.format("%.1f MB", h.sizeBytes / (1024.0 * 1024.0))
            } else {
                String.format("%d KB", (h.sizeBytes / 1024).coerceAtLeast(1L))
            }
            "• ${h.name} ($sizeLabel • ${h.source})"
        }
        return "Found ${hits.size} file(s) on phone:\n$lines"
    }

    fun summarizeIfText(file: File): String? {
        val ext = file.extension.lowercase()
        if (ext !in setOf("txt", "md", "json", "csv", "log", "ini", "cfg")) return null
        if (file.length() > 512 * 1024) return "File exceeds 512 KB quick-summary limit."
        return runCatching {
            val lines = file.readLines()
            val preview = lines.map { it.trim() }.filter { it.isNotEmpty() }.take(5).joinToString("\n• ")
            "${lines.size} lines:\n• $preview"
        }.getOrNull()
    }
}
