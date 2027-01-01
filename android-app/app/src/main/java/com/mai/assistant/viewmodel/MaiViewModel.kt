package com.mai.assistant.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mai.assistant.MAiApp
import com.mai.assistant.actions.DeviceActionRouter
import com.mai.assistant.actions.IntentParser
import com.mai.assistant.actions.MobileCommand
import com.mai.assistant.actions.VoiceController
import com.mai.assistant.data.ActionOutcome
import com.mai.assistant.data.AppTab
import com.mai.assistant.data.ChatEntry
import com.mai.assistant.data.ComputeMode
import com.mai.assistant.data.MaiSettings
import com.mai.assistant.data.NoteItem
import com.mai.assistant.data.OrbState
import com.mai.assistant.data.PcHealth
import com.mai.assistant.data.PromptBuilder
import com.mai.assistant.engine.GgufLocalRunner
import com.mai.assistant.engine.LocalModelManager
import com.mai.assistant.engine.PcLinkClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class MaiViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MAiApp
    private val store = app.settingsStore
    private val db = app.database
    val actions = DeviceActionRouter(application)
    private val ggufRunner = GgufLocalRunner()

    private val _activeTab = MutableStateFlow(AppTab.CHAT)
    val activeTab: StateFlow<AppTab> = _activeTab.asStateFlow()

    private val _settings = MutableStateFlow(store.load())
    val settings: StateFlow<MaiSettings> = _settings.asStateFlow()

    private val _messages = MutableStateFlow(db.listMessages(60))
    val messages: StateFlow<List<ChatEntry>> = _messages.asStateFlow()

    private val _notes = MutableStateFlow(db.listNotes())
    val notes: StateFlow<List<NoteItem>> = _notes.asStateFlow()

    private val _pcHealth = MutableStateFlow(PcHealth(reachable = false))
    val pcHealth: StateFlow<PcHealth> = _pcHealth.asStateFlow()

    private val _orbState = MutableStateFlow(OrbState.IDLE)
    val orbState: StateFlow<OrbState> = _orbState.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _torchOn = MutableStateFlow(false)
    val torchOn: StateFlow<Boolean> = _torchOn.asStateFlow()

    val isNativeGgufReady: Boolean = ggufRunner.isNativeReady()

    private val voice = VoiceController(
        context = application,
        onListeningChanged = { listening ->
            _orbState.value = if (listening) OrbState.LISTENING else OrbState.IDLE
        },
        onTranscript = { text -> sendMessage(text) },
        onError = { err -> _statusBanner.value = err },
    )

    init {
        refreshPcHealth()
    }

    fun selectTab(tab: AppTab) {
        _activeTab.value = tab
    }

    fun dismissBanner() {
        _statusBanner.value = null
    }

    fun updateSettings(next: MaiSettings) {
        store.save(next)
        _settings.value = next
        _statusBanner.value = "Settings saved locally."
    }

    fun refreshPcHealth() {
        viewModelScope.launch {
            _pcHealth.value = PcLinkClient.checkHealth(_settings.value)
        }
    }

    fun selectGgufModel(uri: Uri) {
        val result = LocalModelManager.persistAndInspect(app, uri)
        if (result.valid) {
            val next = _settings.value.copy(
                ggufUri = result.uri,
                ggufName = result.fileName,
                ggufSizeBytes = result.sizeBytes,
                ggufVersion = result.ggufVersion,
            )
            store.save(next)
            _settings.value = next
            _statusBanner.value = "Saved ${result.fileName} (GGUF v${result.ggufVersion}). Updates won't re-download it."
        } else {
            _statusBanner.value = result.error ?: "Invalid .gguf model file."
        }
    }

    fun clearGgufModel() {
        val next = _settings.value.copy(ggufUri = "", ggufName = "", ggufSizeBytes = 0L, ggufVersion = 0)
        store.save(next)
        _settings.value = next
    }

    fun toggleVoicePushToTalk() {
        if (_orbState.value == OrbState.LISTENING) {
            voice.stopListening()
        } else {
            voice.startListening(_settings.value.language.speechLocale)
        }
    }

    fun sendMessage(rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty()) return
        _statusBanner.value = null

        val userEntry = db.addMessage("user", text, "local")
        _messages.value = _messages.value + userEntry

        // 1. Check fast offline mobile/PC intent router first
        val cmd = IntentParser.parse(text)
        if (cmd != null) {
            viewModelScope.launch {
                _orbState.value = OrbState.THINKING
                val outcome = executeMobileCommand(cmd)
                appendAssistant(outcome.message, "action")
                _orbState.value = OrbState.IDLE
            }
            return
        }

        // 2. Route to PC Ollama or On-Device GGUF based on computeMode
        viewModelScope.launch {
            _orbState.value = OrbState.THINKING
            val cfg = _settings.value
            val history = _messages.value.dropLast(1)
            val recalled = if (cfg.memoryEnabled) db.recallNotesForPrompt(text, 5) else emptyList()
            val systemPrompt = PromptBuilder.buildSystemPrompt(cfg, recalled)

            val response = when (cfg.computeMode) {
                ComputeMode.PC_LINK -> PcLinkClient.chat(cfg, history, text)
                ComputeMode.ON_DEVICE -> ggufRunner.generate(cfg, systemPrompt, history, text)
                ComputeMode.AUTO -> {
                    val health = PcLinkClient.checkHealth(cfg)
                    _pcHealth.value = health
                    if (health.reachable && health.ollamaOnline && cfg.pcToken.isNotBlank()) {
                        PcLinkClient.chat(cfg, history, text)
                    } else {
                        ggufRunner.generate(cfg, systemPrompt, history, text)
                    }
                }
            }

            if (response.ok) {
                appendAssistant(response.reply, response.source)
            } else {
                appendAssistant(response.error ?: "No local model ready.", "status")
            }
            _orbState.value = OrbState.IDLE
        }
    }

    private fun appendAssistant(content: String, source: String) {
        val entry = db.addMessage("assistant", content, source)
        _messages.value = _messages.value + entry
        if (_settings.value.voiceReplyEnabled) {
            voice.speak(content, _settings.value.language.speechLocale)
        }
    }

    fun clearChat() {
        db.clearMessages()
        _messages.value = emptyList()
    }

    suspend fun executeMobileCommand(cmd: MobileCommand): ActionOutcome {
        return when (cmd) {
            is MobileCommand.OpenApp -> actions.openAppByName(cmd.appQuery)
            is MobileCommand.ToggleFlashlight -> {
                val res = actions.toggleFlashlight(cmd.on)
                _torchOn.value = actions.isTorchOn()
                res
            }
            is MobileCommand.OpenPanel -> actions.openSettingsPanel(cmd.panel)
            is MobileCommand.SetTimer -> actions.setTimer(cmd.seconds, cmd.label)
            is MobileCommand.SetAlarm -> actions.setAlarm(cmd.hour, cmd.minute, cmd.label)
            MobileCommand.DeviceStatus -> actions.readDeviceStatus()
            MobileCommand.ReadClipboard -> {
                val cb = actions.readClipboardText()
                if (cb.ok) ActionOutcome(true, "Clipboard: ${cb.message.take(400)}") else cb
            }
            is MobileCommand.RemotePcAction -> {
                PcLinkClient.runPcAction(_settings.value, cmd.action, cmd.target, confirmed = true)
            }
        }
    }

    fun runQuickAction(cmd: MobileCommand) {
        viewModelScope.launch {
            val out = executeMobileCommand(cmd)
            _statusBanner.value = out.message
        }
    }

    fun summarizeClipboard(translateTo: String? = null) {
        val clip = actions.readClipboardText()
        if (!clip.ok) {
            _statusBanner.value = clip.message
            return
        }
        val prompt = if (translateTo != null) {
            "Translate this clipboard text clearly into $translateTo:\n\n${clip.message.take(1500)}"
        } else {
            "Summarize this clipboard text in 2-3 crisp bullets:\n\n${clip.message.take(1500)}"
        }
        _activeTab.value = AppTab.CHAT
        sendMessage(prompt)
    }

    fun refreshNotes(query: String = "") {
        _notes.value = db.listNotes(query)
    }

    fun saveNote(id: String?, title: String, content: String, category: String, pinned: Boolean) {
        if (title.isBlank() && content.isBlank()) return
        if (id == null) {
            db.createNote(title, content, category, pinned)
        } else {
            db.updateNote(id, title, content, category, pinned)
        }
        refreshNotes()
    }

    fun deleteNote(id: String) {
        db.deleteNote(id)
        refreshNotes()
    }

    fun syncNotesWithPc() {
        viewModelScope.launch {
            val allLocal = db.listNotes(includeDeleted = true)
            val result = PcLinkClient.syncNotes(_settings.value, allLocal)
            result.onSuccess { merged ->
                db.mergeSyncedNotes(merged)
                refreshNotes()
                _statusBanner.value = "Synced ${merged.count { !it.deleted }} note(s) with PC."
            }.onFailure { err ->
                _statusBanner.value = "Note sync failed: ${err.message}"
            }
        }
    }

    fun runRemotePcAction(action: String, target: String, confirmed: Boolean) {
        viewModelScope.launch {
            val res = PcLinkClient.runPcAction(_settings.value, action, target, confirmed)
            _statusBanner.value = res.message
        }
    }

    override fun onCleared() {
        voice.release()
        super.onCleared()
    }
}
