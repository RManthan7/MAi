package com.mai.assistant.engine

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import com.mai.assistant.data.ActionOutcome
import com.mai.assistant.data.ChatEntry
import com.mai.assistant.data.ImageEngineStatus
import com.mai.assistant.data.MaiSettings
import com.mai.assistant.data.NoteItem
import com.mai.assistant.data.PcHealth
import com.mai.assistant.data.SharedFileItem
import com.mai.assistant.data.TransferProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.coroutineContext

/**
 * Lightweight zero-dependency HTTP client communicating with the PC's 0.0.0.0:48880 server
 * over Wi-Fi LAN or USB (`adb reverse tcp:48880 tcp:48880` -> `127.0.0.1:48880`).
 * Supports chat, remote PC control, universal chunked file transfers (APK/ZIP/Mods/Any),
 * local Image Studio, and bidirectional SQLite note sync.
 */
object PcLinkClient {

    private fun baseUrl(settings: MaiSettings): String {
        val host = settings.pcHost.trim().ifEmpty { "127.0.0.1" }
        val port = if (settings.pcPort in 1..65535) settings.pcPort else 48880
        return "http://$host:$port"
    }

    suspend fun checkHealth(settings: MaiSettings): PcHealth = withContext(Dispatchers.IO) {
        try {
            val conn = openConn("${baseUrl(settings)}/api/health", "GET", token = null, timeoutMs = 2500)
            val code = conn.responseCode
            val body = readBody(conn)
            if (code in 200..299) {
                val json = JSONObject(body)
                PcHealth(
                    reachable = json.optBoolean("ok", false),
                    ollamaOnline = json.optBoolean("ollama_online", false),
                    activeModel = json.optString("active_model", ""),
                )
            } else {
                PcHealth(reachable = false, error = "HTTP $code")
            }
        } catch (e: Exception) {
            PcHealth(reachable = false, error = e.message ?: "PC unreachable")
        }
    }

    suspend fun chat(
        settings: MaiSettings,
        history: List<ChatEntry>,
        message: String,
    ): InferenceResponse = withContext(Dispatchers.IO) {
        if (settings.pcToken.isBlank()) {
            return@withContext InferenceResponse(
                ok = false,
                reply = "",
                source = "pc-link",
                error = "Missing X-MAi-Token. Copy the token from PC App → Brain & Phone Link.",
            )
        }
        try {
            val histArr = JSONArray()
            history.takeLast(8).forEach { entry ->
                histArr.put(JSONObject().put("role", entry.role).put("content", entry.content))
            }
            val payload = JSONObject()
                .put("message", message)
                .put("history", histArr)
                .put("persona", settings.persona.key)
                .put("custom_system_prompt", settings.customSystemPrompt)
                .put("language", settings.language.key)
                .put("reply_length", settings.replyLength.key)
                .put("memory_enabled", settings.memoryEnabled)
                .put("web_search_enabled", settings.webSearchEnabled)

            val conn = openConn("${baseUrl(settings)}/api/chat", "POST", settings.pcToken, timeoutMs = 60000)
            OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
            val code = conn.responseCode
            val body = readBody(conn)
            if (code in 200..299) {
                val json = JSONObject(body)
                val parsedSources = mutableListOf<com.mai.assistant.data.WebSource>()
                json.optJSONArray("sources")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        parsedSources.add(
                            com.mai.assistant.data.WebSource(
                                title = o.optString("title", "Source"),
                                url = o.optString("url", ""),
                                snippet = o.optString("snippet", ""),
                                provider = o.optString("provider", ""),
                            )
                        )
                    }
                }
                InferenceResponse(
                    ok = true,
                    reply = json.optString("reply", ""),
                    source = "PC • ${json.optString("model", "ollama")}",
                    sources = parsedSources,
                )
            } else {
                val err = runCatching { JSONObject(body).optString("error") }.getOrNull().orEmpty()
                InferenceResponse(
                    ok = false,
                    reply = "",
                    source = "pc-link",
                    error = err.ifBlank { "PC returned HTTP $code" },
                )
            }
        } catch (e: Exception) {
            InferenceResponse(
                ok = false,
                reply = "",
                source = "pc-link",
                error = "Cannot reach PC at ${baseUrl(settings)}: ${e.message}",
            )
        }
    }

    suspend fun runPcAction(
        settings: MaiSettings,
        action: String,
        target: String,
        confirmed: Boolean,
    ): ActionOutcome = withContext(Dispatchers.IO) {
        if (settings.pcToken.isBlank()) {
            return@withContext ActionOutcome(false, "Set X-MAi-Token in Brain → PC Link first.")
        }
        try {
            val payload = JSONObject()
                .put("action", action)
                .put("target", target)
                .put("confirmed", confirmed)
            val conn = openConn("${baseUrl(settings)}/api/action", "POST", settings.pcToken, timeoutMs = 15000)
            OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
            val code = conn.responseCode
            val body = readBody(conn)
            if (code in 200..299) {
                val json = JSONObject(body)
                ActionOutcome(
                    ok = json.optBoolean("ok", false),
                    message = json.optString("message", "Done"),
                    needsConfirmation = json.optBoolean("needs_confirmation", false),
                )
            } else {
                val err = runCatching { JSONObject(body).optString("error") }.getOrNull().orEmpty()
                ActionOutcome(false, err.ifBlank { "PC returned HTTP $code" })
            }
        } catch (e: Exception) {
            ActionOutcome(false, "PC unreachable: ${e.message}")
        }
    }

    suspend fun listSharedFiles(settings: MaiSettings): Result<List<SharedFileItem>> = withContext(Dispatchers.IO) {
        if (settings.pcToken.isBlank()) return@withContext Result.failure(IllegalStateException("Missing X-MAi-Token."))
        try {
            val conn = openConn("${baseUrl(settings)}/api/files/shared", "GET", settings.pcToken, timeoutMs = 6000)
            val code = conn.responseCode
            val body = readBody(conn)
            if (code !in 200..299) return@withContext Result.failure(IllegalStateException("HTTP $code: $body"))
            val arr = JSONArray(body)
            val out = mutableListOf<SharedFileItem>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    SharedFileItem(
                        name = o.getString("name"),
                        sizeBytes = o.optLong("size_bytes", 0L),
                        modifiedMs = o.optLong("modified_ms", 0L),
                        contentType = o.optString("content_type", "application/octet-stream"),
                        downloadPath = o.optString("download_path", ""),
                    )
                )
            }
            Result.success(out)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Streams ANY file (APK, ZIP, RAR, 7z, game mod, OBB, photo, video, PDF) to PC preserving exact filename.
     */
    suspend fun uploadAnyFile(
        context: Context,
        settings: MaiSettings,
        uri: Uri,
        onProgress: (TransferProgress) -> Unit,
    ): ActionOutcome = withContext(Dispatchers.IO) {
        if (settings.pcToken.isBlank()) return@withContext ActionOutcome(false, "Set X-MAi-Token first.")

        var fileName = uri.lastPathSegment?.substringAfterLast('/') ?: "shared_file"
        var totalBytes = 0L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val si = c.getColumnIndex(OpenableColumns.SIZE)
                if (ni >= 0 && !c.isNull(ni)) fileName = c.getString(ni)
                if (si >= 0 && !c.isNull(si)) totalBytes = c.getLong(si)
            }
        }

        val encName = URLEncoder.encode(fileName, "UTF-8")
        var conn: HttpURLConnection? = null
        try {
            conn = (URL("${baseUrl(settings)}/api/files/upload?name=$encName").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 5000
                readTimeout = 120000
                setRequestProperty("X-MAi-Token", settings.pcToken)
                setRequestProperty("Content-Type", "application/octet-stream")
                if (totalBytes > 0L) setFixedLengthStreamingMode(totalBytes) else setChunkedStreamingMode(64 * 1024)
            }

            var sent = 0L
            val start = System.currentTimeMillis()
            var lastEmit = 0L
            context.contentResolver.openInputStream(uri)?.use { input ->
                conn.outputStream.use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (!coroutineContext.isActive) {
                            return@withContext ActionOutcome(false, "Upload cancelled.")
                        }
                        val n = input.read(buf)
                        if (n == -1) break
                        out.write(buf, 0, n)
                        sent += n
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 180L) {
                            lastEmit = now
                            val sec = ((now - start).coerceAtLeast(1L)) / 1000.0
                            val mbps = ((sent / (1024.0 * 1024.0)) / sec).toFloat()
                            val pct = if (totalBytes > 0) ((sent * 100) / totalBytes).toInt().coerceIn(0, 100) else 0
                            onProgress(TransferProgress(true, "upload", fileName, sent, totalBytes, mbps, pct))
                        }
                    }
                    out.flush()
                }
            } ?: return@withContext ActionOutcome(false, "Could not open selected file.")

            val code = conn.responseCode
            val body = readBody(conn)
            if (code in 200..299) {
                ActionOutcome(true, "Sent '$fileName' to PC successfully.")
            } else {
                ActionOutcome(false, "Upload failed (HTTP $code): $body")
            }
        } catch (e: Exception) {
            ActionOutcome(false, "Upload error: ${e.message}")
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Streams ANY file from PC down to app Downloads preserving exact filename & extension.
     */
    suspend fun downloadSharedFile(
        context: Context,
        settings: MaiSettings,
        item: SharedFileItem,
        onProgress: (TransferProgress) -> Unit,
    ): ActionOutcome = withContext(Dispatchers.IO) {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, "downloads")
        if (!dir.exists()) dir.mkdirs()
        val dest = File(dir, item.name)
        var conn: HttpURLConnection? = null
        try {
            val encPath = if (item.downloadPath.startsWith("/")) {
                item.downloadPath
            } else {
                "/api/files/download/${URLEncoder.encode(item.name, "UTF-8")}"
            }
            conn = openConn("${baseUrl(settings)}$encPath", "GET", settings.pcToken, timeoutMs = 120000)
            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext ActionOutcome(false, "Download HTTP $code")
            }
            val total = if (item.sizeBytes > 0) item.sizeBytes else conn.contentLengthLong.coerceAtLeast(0L)
            var got = 0L
            val start = System.currentTimeMillis()
            var lastEmit = 0L
            conn.inputStream.use { input ->
                FileOutputStream(dest).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (!coroutineContext.isActive) {
                            dest.delete()
                            return@withContext ActionOutcome(false, "Download cancelled.")
                        }
                        val n = input.read(buf)
                        if (n == -1) break
                        out.write(buf, 0, n)
                        got += n
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 180L) {
                            lastEmit = now
                            val sec = ((now - start).coerceAtLeast(1L)) / 1000.0
                            val mbps = ((got / (1024.0 * 1024.0)) / sec).toFloat()
                            val pct = if (total > 0) ((got * 100) / total).toInt().coerceIn(0, 100) else 0
                            onProgress(TransferProgress(true, "download", item.name, got, total, mbps, pct))
                        }
                    }
                }
            }
            onProgress(
                TransferProgress(
                    active = false,
                    direction = "download",
                    fileName = item.name,
                    transferredBytes = got,
                    totalBytes = total,
                    percent = 100,
                    completedPath = dest.absolutePath,
                )
            )
            ActionOutcome(true, "Saved '${item.name}'. Tap Open or Share below.")
        } catch (e: Exception) {
            ActionOutcome(false, "Download error: ${e.message}")
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun checkImageEngine(settings: MaiSettings): ImageEngineStatus = withContext(Dispatchers.IO) {
        if (settings.pcToken.isBlank()) {
            return@withContext ImageEngineStatus(false, "none", "", "Link PC with X-MAi-Token in Brain to use local Image Studio.")
        }
        try {
            val conn = openConn("${baseUrl(settings)}/api/image/status", "GET", settings.pcToken, timeoutMs = 4000)
            val body = readBody(conn)
            if (conn.responseCode in 200..299) {
                val j = JSONObject(body)
                ImageEngineStatus(
                    online = j.optBoolean("online", false),
                    backend = j.optString("backend", "none"),
                    endpoint = j.optString("endpoint", ""),
                    message = j.optString("message", ""),
                )
            } else {
                ImageEngineStatus(false, "none", "", "PC returned HTTP ${conn.responseCode}")
            }
        } catch (e: Exception) {
            ImageEngineStatus(false, "none", "", "PC offline: ${e.message}")
        }
    }

    suspend fun generateImageAndDownload(
        context: Context,
        settings: MaiSettings,
        prompt: String,
    ): Pair<ActionOutcome, String?> = withContext(Dispatchers.IO) {
        if (settings.pcToken.isBlank()) {
            return@withContext ActionOutcome(false, "Set X-MAi-Token in Brain first.") to null
        }
        try {
            val payload = JSONObject().put("prompt", prompt).put("width", 512).put("height", 512).put("steps", 20)
            val conn = openConn("${baseUrl(settings)}/api/image/generate", "POST", settings.pcToken, timeoutMs = 180000)
            OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
            val body = readBody(conn)
            if (conn.responseCode in 200..299) {
                val j = JSONObject(body)
                val ok = j.optBoolean("ok", false)
                val msg = j.optString("message", "Done.")
                val fname = j.optString("filename", "")
                val dlPath = j.optString("download_path", "")
                if (ok && dlPath.isNotBlank() && fname.isNotBlank()) {
                    val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(context.filesDir, "downloads")
                    if (!dir.exists()) dir.mkdirs()
                    val dest = File(dir, fname)
                    val dlConn = openConn("${baseUrl(settings)}$dlPath", "GET", settings.pcToken, timeoutMs = 30000)
                    if (dlConn.responseCode in 200..299) {
                        dlConn.inputStream.use { input ->
                            FileOutputStream(dest).use { out -> input.copyTo(out) }
                        }
                        return@withContext ActionOutcome(true, msg) to dest.absolutePath
                    }
                }
                ActionOutcome(ok, msg) to null
            } else {
                ActionOutcome(false, "Image backend error: HTTP ${conn.responseCode}") to null
            }
        } catch (e: Exception) {
            ActionOutcome(false, "Image generation error: ${e.message}") to null
        }
    }

    suspend fun syncNotes(settings: MaiSettings, localNotes: List<NoteItem>): Result<List<NoteItem>> =
        withContext(Dispatchers.IO) {
            if (settings.pcToken.isBlank()) {
                return@withContext Result.failure(IllegalStateException("Set X-MAi-Token in Brain → PC Link first."))
            }
            try {
                val arr = JSONArray()
                localNotes.forEach { n ->
                    arr.put(
                        JSONObject()
                            .put("id", n.id)
                            .put("title", n.title)
                            .put("content", n.content)
                            .put("category", n.category)
                            .put("pinned", n.pinned)
                            .put("created_at", n.createdAt)
                            .put("updated_at", n.updatedAt)
                            .put("deleted", n.deleted)
                    )
                }
                val conn = openConn("${baseUrl(settings)}/api/notes/sync", "POST", settings.pcToken, timeoutMs = 10000)
                OutputStreamWriter(conn.outputStream).use {
                    it.write(JSONObject().put("notes", arr).toString())
                }
                val code = conn.responseCode
                val body = readBody(conn)
                if (code !in 200..299) {
                    return@withContext Result.failure(IllegalStateException("Sync HTTP $code: $body"))
                }
                val notesJson = JSONObject(body).optJSONArray("notes") ?: JSONArray()
                val merged = mutableListOf<NoteItem>()
                for (i in 0 until notesJson.length()) {
                    val o = notesJson.getJSONObject(i)
                    merged.add(
                        NoteItem(
                            id = o.getString("id"),
                            title = o.optString("title", ""),
                            content = o.optString("content", ""),
                            category = o.optString("category", "note"),
                            pinned = o.optBoolean("pinned", false),
                            createdAt = o.optLong("created_at", System.currentTimeMillis()),
                            updatedAt = o.optLong("updated_at", System.currentTimeMillis()),
                            deleted = o.optBoolean("deleted", false),
                        )
                    )
                }
                Result.success(merged)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private fun openConn(url: String, method: String, token: String?, timeoutMs: Int): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 3000
        conn.readTimeout = timeoutMs
        conn.setRequestProperty("Content-Type", "application/json")
        if (!token.isNullOrBlank()) conn.setRequestProperty("X-MAi-Token", token)
        if (method == "POST" || method == "PUT") conn.doOutput = true
        return conn
    }

    private fun readBody(conn: HttpURLConnection): String {
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        if (stream == null) return ""
        return BufferedReader(InputStreamReader(stream)).use { it.readText() }
    }
}
