package com.mai.assistant.engine

import android.content.Context
import android.net.Uri
import com.mai.assistant.data.ChatEntry
import com.mai.assistant.data.MaiSettings
import com.mai.assistant.data.ReplyLength
import com.mai.assistant.data.WebSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class InferenceResponse(
    val ok: Boolean,
    val reply: String,
    val source: String,
    val error: String? = null,
    val sources: List<WebSource> = emptyList(),
)

/** Streaming callback invoked from native llama.cpp for each complete UTF-8 token chunk. */
interface TokenStreamCallback {
    fun onToken(piece: String): Boolean
}

interface InferenceEngine {
    val engineName: String
    suspend fun generate(
        settings: MaiSettings,
        systemPrompt: String,
        history: List<ChatEntry>,
        userMessage: String,
    ): InferenceResponse
}

/**
 * Real on-device llama.cpp JNI runner (`libmai_llama.so`, arm64-v8a).
 * Streams tokens smoothly with instant `stop()` cancellation and never deletes or moves
 * the user's persistent `qwen2.5-1.5b-instruct-q4_k_m.gguf` model file.
 */
class GgufLocalRunner(private val context: Context) : InferenceEngine {
    override val engineName: String = "on-device-llama.cpp"

    private val nativeLoaded: Boolean = try {
        System.loadLibrary("mai_llama")
        nativeIsReady()
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    fun isNativeReady(): Boolean = nativeLoaded

    private external fun nativeIsReady(): Boolean
    private external fun nativeStop()
    private external fun nativeUnload()
    private external fun nativeGenerateStream(
        modelPath: String,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int,
        callback: TokenStreamCallback?,
    ): String

    fun stop() {
        if (nativeLoaded) {
            runCatching { nativeStop() }
        }
    }

    fun unload() {
        if (nativeLoaded) {
            runCatching { nativeUnload() }
        }
    }

    /**
     * Resolves a saved model URI (`file://`, raw path, or `content://`) to a real path readable by C++.
     * Never modifies or deletes the user's existing `.gguf` file.
     */
    fun resolveModelPath(settings: MaiSettings): String? {
        val raw = settings.ggufUri.trim()
        if (raw.isNotEmpty()) {
            if (raw.startsWith("file://")) {
                val p = Uri.parse(raw).path
                if (!p.isNullOrBlank() && File(p).exists()) return p
            } else if (raw.startsWith("/")) {
                if (File(raw).exists()) return raw
            } else if (raw.startsWith("content://")) {
                // Check if same filename already exists inside persistent models/ folder
                val cached = File(ModelDownloader.modelsDir(context), settings.ggufName.ifBlank { "model.gguf" })
                if (cached.exists() && cached.length() > 1024 * 1024) return cached.absolutePath
                // Indicate SAF URI is present; generateStreaming will keep the fd open while reading
                return raw
            }
        }
        // Auto-discover any existing .gguf inside persistent external models folder (zero re-download!)
        val existing = ModelDownloader.modelsDir(context)
            .listFiles { f -> f.isFile && f.name.lowercase().endsWith(".gguf") && f.length() > 1024 * 1024 }
            ?.maxByOrNull { it.lastModified() }
        return existing?.absolutePath
    }

    override suspend fun generate(
        settings: MaiSettings,
        systemPrompt: String,
        history: List<ChatEntry>,
        userMessage: String,
    ): InferenceResponse = generateStreaming(settings, systemPrompt, history, userMessage) { true }

    suspend fun generateStreaming(
        settings: MaiSettings,
        systemPrompt: String,
        history: List<ChatEntry>,
        userMessage: String,
        onChunk: (String) -> Boolean,
    ): InferenceResponse = withContext(Dispatchers.IO) {
        val resolved = resolveModelPath(settings)
        if (resolved.isNullOrBlank()) {
            return@withContext InferenceResponse(
                ok = false,
                reply = "",
                source = engineName,
                error = "No .gguf model found yet. Go to Brain to pick or download Qwen2.5-1.5B-Instruct-Q4_K_M.gguf (or link PC Ollama).",
            )
        }
        val displayLabel = settings.ggufName.ifBlank {
            if (resolved.startsWith("content://")) "local.gguf" else File(resolved).name
        }
        if (!nativeLoaded) {
            return@withContext InferenceResponse(
                ok = false,
                reply = "",
                source = engineName,
                error = "Model '$displayLabel' found! Native libmai_llama.so is included in arm64-v8a GitHub Actions APK builds.",
            )
        }
        try {
            val maxTokens = when (settings.replyLength) {
                ReplyLength.SHORT -> 128
                ReplyLength.BALANCED -> 256
                ReplyLength.DETAILED -> 512
            }
            val recentBlock = history.takeLast(4).joinToString("\n") { h ->
                val who = if (h.role == "user") "User" else "MAi"
                "$who: ${h.content.take(200)}"
            }
            val combinedUser = if (recentBlock.isNotBlank()) {
                "Recent context:\n$recentBlock\n\nCurrent message: $userMessage"
            } else {
                userMessage
            }
            val cb = object : TokenStreamCallback {
                override fun onToken(piece: String): Boolean = onChunk(piece)
            }
            val result = if (resolved.startsWith("content://")) {
                val pfd = context.contentResolver.openFileDescriptor(Uri.parse(resolved), "r")
                    ?: return@withContext InferenceResponse(
                        ok = false,
                        reply = "",
                        source = engineName,
                        error = "Cannot open selected .gguf file. Please re-pick it in Brain.",
                    )
                pfd.use {
                    nativeGenerateStream("/proc/self/fd/${it.fd}", systemPrompt, combinedUser, maxTokens, cb)
                }
            } else {
                nativeGenerateStream(resolved, systemPrompt, combinedUser, maxTokens, cb)
            }
            if (result.startsWith("ERROR:")) {
                InferenceResponse(ok = false, reply = "", source = engineName, error = result.removePrefix("ERROR:"))
            } else {
                InferenceResponse(
                    ok = true,
                    reply = result.trim(),
                    source = displayLabel.take(28),
                )
            }
        } catch (e: Exception) {
            InferenceResponse(ok = false, reply = "", source = engineName, error = "On-device inference error: ${e.message}")
        }
    }
}
