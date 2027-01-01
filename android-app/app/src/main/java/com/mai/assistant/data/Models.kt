package com.mai.assistant.data

enum class Persona(val key: String, val label: String, val desc: String) {
    FRIENDLY_GIRL("friendly_girl", "Friendly Girl (Best Friend)", "Warm, casual, supportive tone"),
    JARVIS("jarvis", "JARVIS (Smart & Crisp)", "Sharp, polite, futuristic butler"),
    FRIDAY("friday", "FRIDAY (Tactical & Witty)", "Brisk, mission-ready co-pilot"),
    PROFESSIONAL("professional", "Professional Assistant", "Direct, to-the-point"),
    TEACHER("teacher", "Teacher / Mentor", "Step-by-step simple explanations");

    companion object {
        fun fromKey(key: String?): Persona = entries.find { it.key == key } ?: FRIENDLY_GIRL
    }
}

enum class AppLanguage(val key: String, val label: String, val speechLocale: String) {
    HINGLISH("hinglish", "Hinglish", "en-IN"),
    HINDI("hindi", "Hindi", "hi-IN"),
    ENGLISH("english", "English", "en-US");

    companion object {
        fun fromKey(key: String?): AppLanguage = entries.find { it.key == key } ?: HINGLISH
    }
}

enum class ReplyLength(val key: String, val label: String) {
    SHORT("short", "Short (Fast)"),
    BALANCED("balanced", "Balanced"),
    DETAILED("detailed", "Detailed");

    companion object {
        fun fromKey(key: String?): ReplyLength = entries.find { it.key == key } ?: SHORT
    }
}

enum class ComputeMode(val key: String, val label: String) {
    AUTO("auto", "Auto (PC → Phone)"),
    ON_DEVICE("on_device", "On-Device (.gguf)"),
    PC_LINK("pc_link", "PC Ollama Link");

    companion object {
        fun fromKey(key: String?): ComputeMode = entries.find { it.key == key } ?: AUTO
    }
}

enum class AppTab(val label: String) {
    CHAT("MAi"),
    ACTIONS("Actions"),
    NOTES("Notes"),
    BRAIN("Brain"),
}

data class MaiSettings(
    val persona: Persona = Persona.FRIENDLY_GIRL,
    val customSystemPrompt: String = "",
    val language: AppLanguage = AppLanguage.HINGLISH,
    val replyLength: ReplyLength = ReplyLength.SHORT,
    val memoryEnabled: Boolean = true,
    val webSearchEnabled: Boolean = true,
    val voiceReplyEnabled: Boolean = false, // OFF by default when typing manually; 1-tap SPK toggles ON
    val autoListenAfterReply: Boolean = false, // Optional continuous hands-free loop
    val computeMode: ComputeMode = ComputeMode.AUTO,
    val ggufUri: String = "",
    val ggufName: String = "",
    val ggufSizeBytes: Long = 0L,
    val ggufVersion: Int = 0,
    val pcHost: String = "127.0.0.1",
    val pcPort: Int = 48880,
    val pcToken: String = "",
)

data class WebSource(
    val title: String,
    val url: String,
    val snippet: String = "",
    val provider: String = "",
)

data class NoteItem(
    val id: String,
    val title: String,
    val content: String,
    val category: String = "note",
    val pinned: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val deleted: Boolean = false,
)

data class ConversationItem(
    val id: String,
    val title: String,
    val pinned: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val messageCount: Int = 0,
    val lastPreview: String = "",
)

data class MemoryHit(
    val entityType: String, // "message" | "note"
    val entityId: String,
    val conversationId: String,
    val title: String,
    val content: String,
    val createdAt: Long,
)

data class MemoryStats(
    val ftsEngine: String,
    val conversationCount: Int,
    val messageCount: Int,
    val noteCount: Int,
    val indexedCount: Int,
)

data class ChatEntry(
    val id: String,
    val role: String,
    val content: String,
    val source: String = "local",
    val createdAt: Long = System.currentTimeMillis(),
    val sources: List<WebSource> = emptyList(),
    val conversationId: String = "default",
)

data class PcHealth(
    val reachable: Boolean,
    val ollamaOnline: Boolean = false,
    val activeModel: String = "",
    val error: String? = null,
)

data class ActionOutcome(
    val ok: Boolean,
    val message: String,
    val needsConfirmation: Boolean = false,
)

data class SharedFileItem(
    val name: String,
    val sizeBytes: Long,
    val modifiedMs: Long,
    val contentType: String,
    val downloadPath: String,
)

data class TransferProgress(
    val active: Boolean = false,
    val direction: String = "", // "upload" | "download"
    val fileName: String = "",
    val transferredBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedMbps: Float = 0f,
    val percent: Int = 0,
    val completedPath: String? = null,
    val error: String? = null,
)

data class ImageEngineStatus(
    val online: Boolean = false,
    val backend: String = "none",
    val endpoint: String = "",
    val message: String = "Tap Detect to probe local PC image engine.",
)

data class RecommendedModel(
    val id: String,
    val label: String,
    val fileName: String,
    val approxSize: String,
    val url: String,
    val description: String,
)

data class ModelDownloadState(
    val active: Boolean = false,
    val modelId: String = "",
    val fileName: String = "",
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedMbps: Float = 0f,
    val percent: Int = 0,
    val paused: Boolean = false,
    val error: String? = null,
)

enum class OrbState {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
}
