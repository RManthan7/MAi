package com.mai.assistant.data

import android.content.Context
import android.content.SharedPreferences

/**
 * Persistent preferences stored on-device so APK updates keep persona, language,
 * PC link config, voice loop settings, and persistent .gguf model reference intact.
 */
class SettingsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("mai_settings", Context.MODE_PRIVATE)

    fun load(): MaiSettings = MaiSettings(
        persona = Persona.fromKey(prefs.getString("persona", Persona.FRIENDLY_GIRL.key)),
        customSystemPrompt = prefs.getString("custom_system_prompt", "") ?: "",
        language = AppLanguage.fromKey(prefs.getString("language", AppLanguage.HINGLISH.key)),
        replyLength = ReplyLength.fromKey(prefs.getString("reply_length", ReplyLength.SHORT.key)),
        memoryEnabled = prefs.getBoolean("memory_enabled", true),
        webSearchEnabled = prefs.getBoolean("web_search_enabled", true),
        voiceReplyEnabled = prefs.getBoolean("voice_reply_enabled", false),
        autoListenAfterReply = prefs.getBoolean("auto_listen_after_reply", false),
        computeMode = ComputeMode.fromKey(prefs.getString("compute_mode", ComputeMode.AUTO.key)),
        ggufUri = prefs.getString("gguf_uri", "") ?: "",
        ggufName = prefs.getString("gguf_name", "") ?: "",
        ggufSizeBytes = prefs.getLong("gguf_size_bytes", 0L),
        ggufVersion = prefs.getInt("gguf_version", 0),
        pcHost = prefs.getString("pc_host", "127.0.0.1") ?: "127.0.0.1",
        pcPort = prefs.getInt("pc_port", 48880),
        pcToken = prefs.getString("pc_token", "") ?: "",
    )

    fun save(settings: MaiSettings) {
        prefs.edit()
            .putString("persona", settings.persona.key)
            .putString("custom_system_prompt", settings.customSystemPrompt)
            .putString("language", settings.language.key)
            .putString("reply_length", settings.replyLength.key)
            .putBoolean("memory_enabled", settings.memoryEnabled)
            .putBoolean("web_search_enabled", settings.webSearchEnabled)
            .putBoolean("voice_reply_enabled", settings.voiceReplyEnabled)
            .putBoolean("auto_listen_after_reply", settings.autoListenAfterReply)
            .putString("compute_mode", settings.computeMode.key)
            .putString("gguf_uri", settings.ggufUri)
            .putString("gguf_name", settings.ggufName)
            .putLong("gguf_size_bytes", settings.ggufSizeBytes)
            .putInt("gguf_version", settings.ggufVersion)
            .putString("pc_host", settings.pcHost.trim().ifEmpty { "127.0.0.1" })
            .putInt("pc_port", if (settings.pcPort in 1..65535) settings.pcPort else 48880)
            .putString("pc_token", settings.pcToken.trim())
            .apply()
    }
}
