package com.mai.assistant.engine

import com.mai.assistant.data.ChatEntry
import com.mai.assistant.data.MaiSettings
import com.mai.assistant.data.WebSource

data class InferenceResponse(
    val ok: Boolean,
    val reply: String,
    val source: String,
    val error: String? = null,
    val sources: List<WebSource> = emptyList(),
)

/**
 * Lightweight inference contract so a llama.cpp JNI runner can drop straight in
 * without changing any UI, storage, or action routing code.
 */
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
 * On-device GGUF runner hook (ready for optional llama.cpp native `.so` library).
 * Reports accurate model/runtime status instead of fabricating mock replies.
 */
class GgufLocalRunner : InferenceEngine {
    override val engineName: String = "on-device-gguf"

    private val nativeLoaded: Boolean = try {
        System.loadLibrary("mai_llama")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    fun isNativeReady(): Boolean = nativeLoaded

    // Optional JNI entrypoints provided when building with llama.cpp NDK module
    private external fun nativeGenerate(
        modelPath: String,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int,
    ): String

    override suspend fun generate(
        settings: MaiSettings,
        systemPrompt: String,
        history: List<ChatEntry>,
        userMessage: String,
    ): InferenceResponse {
        if (settings.ggufUri.isBlank()) {
            return InferenceResponse(
                ok = false,
                reply = "",
                source = engineName,
                error = "No .gguf model selected yet. Go to Brain → On-Device Model Picker to select Qwen2.5-1.5B-Instruct-Q4_K_M.gguf (or link your PC Ollama server).",
            )
        }
        if (!nativeLoaded) {
            return InferenceResponse(
                ok = false,
                reply = "",
                source = engineName,
                error = "Model '${settings.ggufName}' (GGUF v${settings.ggufVersion}) is verified and saved persistently! Add the optional llama.cpp native library (libmai_llama.so) for on-device token generation, or switch to PC Ollama Link.",
            )
        }
        return try {
            val maxTokens = when (settings.replyLength) {
                com.mai.assistant.data.ReplyLength.SHORT -> 160
                com.mai.assistant.data.ReplyLength.BALANCED -> 360
                com.mai.assistant.data.ReplyLength.DETAILED -> 768
            }
            val text = nativeGenerate(settings.ggufUri, systemPrompt, userMessage, maxTokens)
            InferenceResponse(ok = true, reply = text.trim(), source = settings.ggufName.ifBlank { engineName })
        } catch (e: Exception) {
            InferenceResponse(
                ok = false,
                reply = "",
                source = engineName,
                error = "On-device inference error: ${e.message}",
            )
        }
    }
}
