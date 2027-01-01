package com.mai.assistant.data

enum class Persona(val key: String, val label: String, val desc: String) {
    FRIENDLY_GIRL("friendly_girl", "Friendly Girl (Best Friend)", "Warm, casual, supportive tone"),
    JARVIS("jarvis", "JARVIS (Smart & Crisp)", "Sharp, polite, futuristic butler"),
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
    val voiceReplyEnabled: Boolean = false,
    val computeMode: ComputeMode = ComputeMode.AUTO,
    val ggufUri: String = "",
    val ggufName: String = "",
    val ggufSizeBytes: Long = 0L,
    val ggufVersion: Int = 0,
    val pcHost: String = "127.0.0.1",
    val pcPort: Int = 48880,
    val pcToken: String = "",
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

data class ChatEntry(
    val id: String,
    val role: String, // "user" | "assistant"
    val content: String,
    val source: String = "local",
    val createdAt: Long = System.currentTimeMillis(),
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

enum class OrbState {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
}
