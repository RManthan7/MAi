package com.mai.assistant.engine

import com.mai.assistant.data.ActionOutcome
import com.mai.assistant.data.ChatEntry
import com.mai.assistant.data.MaiSettings
import com.mai.assistant.data.NoteItem
import com.mai.assistant.data.PcHealth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Lightweight zero-dependency HTTP client communicating with the PC's 0.0.0.0:48880 server
 * over Wi-Fi LAN or USB (`adb reverse tcp:48880 tcp:48880` -> `127.0.0.1:48880`).
 * Sends persistent `X-MAi-Token` header on all authenticated routes.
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

            val conn = openConn("${baseUrl(settings)}/api/chat", "POST", settings.pcToken, timeoutMs = 60000)
            OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
            val code = conn.responseCode
            val body = readBody(conn)
            if (code in 200..299) {
                val json = JSONObject(body)
                InferenceResponse(
                    ok = true,
                    reply = json.optString("reply", ""),
                    source = "PC • ${json.optString("model", "ollama")}",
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
            val conn = openConn("${baseUrl(settings)}/api/action", "POST", settings.pcToken, timeoutMs = 8000)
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

    suspend fun syncNotes(
        settings: MaiSettings,
        localNotes: List<NoteItem>,
    ): Result<List<NoteItem>> = withContext(Dispatchers.IO) {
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
        if (!token.isNullOrBlank()) {
            conn.setRequestProperty("X-MAi-Token", token)
        }
        if (method == "POST" || method == "PUT") {
            conn.doOutput = true
        }
        return conn
    }

    private fun readBody(conn: HttpURLConnection): String {
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        if (stream == null) return ""
        return BufferedReader(InputStreamReader(stream)).use { it.readText() }
    }
}
