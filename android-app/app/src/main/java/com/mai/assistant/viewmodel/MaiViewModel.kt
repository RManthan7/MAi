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
import com.mai.assistant.data.ImageEngineStatus
import com.mai.assistant.data.MaiSettings
import com.mai.assistant.data.ModelDownloadState
import com.mai.assistant.data.NoteItem
import com.mai.assistant.data.OrbState
import com.mai.assistant.data.PcHealth
import com.mai.assistant.data.PromptBuilder
import com.mai.assistant.data.RecommendedModel
import com.mai.assistant.data.SharedFileItem
import com.mai.assistant.data.TransferProgress
import com.mai.assistant.engine.GgufLocalRunner
import com.mai.assistant.engine.LocalModelManager
import com.mai.assistant.engine.ModelDownloader
import com.mai.assistant.engine.PcLinkClient
import kotlinx.coroutines.Job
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

    private val _sharedFiles = MutableStateFlow<List<SharedFileItem>>(emptyList())
    val sharedFiles: StateFlow<List<SharedFileItem>> = _sharedFiles.asStateFlow()

    private val _transferProgress = MutableStateFlow(TransferProgress())
    val transferProgress: StateFlow<TransferProgress> = _transferProgress.asStateFlow()

    private val _imageStatus = MutableStateFlow(ImageEngineStatus())
    val imageStatus: StateFlow<ImageEngineStatus> = _imageStatus.asStateFlow()

    private val _downloadState = MutableStateFlow(ModelDownloadState())
    val downloadState: StateFlow<ModelDownloadState> = _downloadState.asStateFlow()

    val isNativeGgufReady: Boolean = ggufRunner.isNativeReady()

    private var downloadJob: Job? = null
    private var transferJob: Job? = null
    private var autoListenPending = false

    private val voice = VoiceController(
        context = application,
        onListeningChanged = { listening ->
            _orbState.value = if (listening) OrbState.LISTENING else OrbState.IDLE
        },
        onSpeakingChanged = { speaking ->
            if (speaking) _orbState.value = OrbState.SPEAKING
            else if (_orbState.value == OrbState.SPEAKING) _orbState.value = OrbState.IDLE
        },
        onTranscript = { text -> sendMessage(text) },
        onSpeakDone = {
            if (autoListenPending && _settings.value.autoListenAfterReply) {
                autoListenPending = false
                startVoiceNow()
            }
        },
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
            val h = PcLinkClient.checkHealth(_settings.value)
            _pcHealth.value = h
            if (h.reachable && _settings.value.pcToken.isNotBlank()) {
                refreshSharedFiles()
            }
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

    fun startRecommendedDownload(model: RecommendedModel) {
        downloadJob?.cancel()
        _downloadState.value = ModelDownloadState(active = true, modelId = model.id, fileName = model.fileName)
        downloadJob = viewModelScope.launch {
            val result = ModelDownloader.downloadWithResume(app, model) { progress ->
                _downloadState.value = progress
            }
            if (result.valid) {
                val next = _settings.value.copy(
                    ggufUri = result.uri,
                    ggufName = result.fileName,
                    ggufSizeBytes = result.sizeBytes,
                    ggufVersion = result.ggufVersion,
                )
                store.save(next)
                _settings.value = next
                _downloadState.value = ModelDownloadState(active = false, modelId = model.id, fileName = model.fileName, percent = 100)
                _statusBanner.value = "Downloaded & auto-loaded ${result.fileName}!"
            } else {
                _downloadState.value = _downloadState.value.copy(active = false, error = result.error)
                _statusBanner.value = result.error
            }
        }
    }

    fun cancelModelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        _downloadState.value = _downloadState.value.copy(active = false, paused = true)
    }

    fun clearGgufModel() {
        val next = _settings.value.copy(ggufUri = "", ggufName = "", ggufSizeBytes = 0L, ggufVersion = 0)
        store.save(next)
        _settings.value = next
    }

    private fun startVoiceNow() {
        voice.startListening(_settings.value.language.speechLocale)
    }

    fun toggleVoicePushToTalk() {
        if (_orbState.value == OrbState.LISTENING) {
            autoListenPending = false
            voice.stopListening()
        } else {
            startVoiceNow()
        }
    }

    fun toggleWebSearch() {
        val next = _settings.value.copy(webSearchEnabled = !_settings.value.webSearchEnabled)
        store.save(next)
        _settings.value = next
        _statusBanner.value = if (next.webSearchEnabled) "Web Search ON (zero API key)" else "Web Search OFF (100% offline)"
    }

    fun sendMessage(rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty()) return
        _statusBanner.value = null

        val userEntry = db.addMessage("user", text, "local")
        _messages.value = _messages.value + userEntry

        val cfg = _settings.value

        // 1. Check smart multi-step chained intent parser first
        val cmds = IntentParser.parseChain(text)
        if (cmds.isNotEmpty()) {
            viewModelScope.launch {
                _orbState.value = OrbState.THINKING
                val outcomes = cmds.map { executeMobileCommand(it).message }
                appendAssistant(outcomes.joinToString(" "), "action")
                _orbState.value = OrbState.IDLE
            }
            return
        }

        // 2. Warm instant persona-aware greeting even without any model loaded
        val greeting = PromptBuilder.matchInstantGreeting(text, cfg.persona, cfg.language)
        if (greeting != null) {
            appendAssistant(greeting, cfg.persona.key)
            return
        }

        // 3. Optional zero-API-key live web lookup + PC Ollama / On-Device GGUF / clean card fallback
        viewModelScope.launch {
            _orbState.value = OrbState.THINKING
            val history = _messages.value.dropLast(1)
            val recalled = if (cfg.memoryEnabled) db.recallNotesForPrompt(text, 5) else emptyList()
            var systemPrompt = PromptBuilder.buildSystemPrompt(cfg, recalled)

            val webLookup = if (cfg.webSearchEnabled && com.mai.assistant.engine.WebSearchClient.needsWebSearch(text)) {
                val res = com.mai.assistant.engine.WebSearchClient.lookup(text)
                if (res.ok) {
                    systemPrompt += com.mai.assistant.engine.WebSearchClient.formatContextForPrompt(res)
                    res
                } else {
                    res.offlineError?.let { _statusBanner.value = it }
                    null
                }
            } else {
                null
            }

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
                val srcs = response.sources.ifEmpty { webLookup?.sources ?: emptyList() }
                appendAssistant(response.reply, response.source, srcs)
            } else if (webLookup != null) {
                // No local model loaded yet — show clean summarized live web result card directly!
                appendAssistant(
                    "Live web results for \"${webLookup.query}\":\n${webLookup.summary}",
                    "web-lookup",
                    webLookup.sources,
                )
            } else {
                appendAssistant(response.error ?: "No local model ready.", "status")
            }
            _orbState.value = OrbState.IDLE
        }
    }

    private fun appendAssistant(
        content: String,
        source: String,
        sources: List<com.mai.assistant.data.WebSource> = emptyList(),
    ) {
        val persisted = db.addMessage("assistant", content, source)
        val withSources = if (sources.isNotEmpty()) persisted.copy(sources = sources) else persisted
        _messages.value = _messages.value + withSources
        if (_settings.value.voiceReplyEnabled) {
            autoListenPending = _settings.value.autoListenAfterReply
            voice.speak(content, _settings.value.language.speechLocale)
        }
    }

    fun clearChat() {
        db.clearMessages()
        _messages.value = emptyList()
    }

    suspend fun executeMobileCommand(cmd: MobileCommand): ActionOutcome {
        return when (cmd) {
            is MobileCommand.DeepLinkSearch -> actions.openDeepLinkSearch(cmd.platform, cmd.query)
            is MobileCommand.OpenApp -> actions.openAppByName(cmd.appQuery)
            is MobileCommand.ToggleFlashlight -> {
                val res = actions.toggleFlashlight(cmd.on)
                _torchOn.value = actions.isTorchOn()
                res
            }
            is MobileCommand.OpenPanel -> actions.openSettingsPanel(cmd.panel)
            is MobileCommand.SetVolume -> actions.adjustVolume(cmd.mode)
            is MobileCommand.MediaControl -> actions.dispatchMedia(cmd.action)
            is MobileCommand.SetTimer -> actions.setTimer(cmd.seconds, cmd.label)
            is MobileCommand.SetAlarm -> actions.setAlarm(cmd.hour, cmd.minute, cmd.label)
            MobileCommand.DeviceStatus -> actions.readDeviceStatus()
            MobileCommand.ReadClipboard -> {
                val cb = actions.readClipboardText()
                if (cb.ok) ActionOutcome(true, "Clipboard: ${cb.message.take(400)}") else cb
            }
            is MobileCommand.UiNav,
            is MobileCommand.UiScroll,
            is MobileCommand.UiTapText,
            is MobileCommand.UiTypeText,
            MobileCommand.UiReadScreen -> actions.runAccessibilityAction(cmd)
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

    // Universal File Sharing (Phone <-> PC — any file type)
    fun refreshSharedFiles() {
        viewModelScope.launch {
            PcLinkClient.listSharedFiles(_settings.value)
                .onSuccess { _sharedFiles.value = it }
                .onFailure { _statusBanner.value = "Shared list error: ${it.message}" }
        }
    }

    fun uploadFileToPc(uri: Uri) {
        transferJob?.cancel()
        _transferProgress.value = TransferProgress(active = true, direction = "upload", fileName = "Preparing…")
        transferJob = viewModelScope.launch {
            val res = PcLinkClient.uploadAnyFile(app, _settings.value, uri) { prog ->
                _transferProgress.value = prog
            }
            _transferProgress.value = _transferProgress.value.copy(active = false, percent = if (res.ok) 100 else 0, error = if (res.ok) null else res.message)
            _statusBanner.value = res.message
            if (res.ok) refreshSharedFiles()
        }
    }

    fun downloadFileFromPc(item: SharedFileItem) {
        transferJob?.cancel()
        _transferProgress.value = TransferProgress(active = true, direction = "download", fileName = item.name, totalBytes = item.sizeBytes)
        transferJob = viewModelScope.launch {
            val res = PcLinkClient.downloadSharedFile(app, _settings.value, item) { prog ->
                _transferProgress.value = prog
            }
            if (!res.ok) {
                _transferProgress.value = _transferProgress.value.copy(active = false, error = res.message)
            }
            _statusBanner.value = res.message
        }
    }

    fun cancelTransfer() {
        transferJob?.cancel()
        transferJob = null
        _transferProgress.value = TransferProgress()
    }

    fun openDownloadedFile(path: String) {
        _statusBanner.value = actions.openLocalFile(path).message
    }

    fun shareDownloadedFile(path: String) {
        _statusBanner.value = actions.shareLocalFile(path).message
    }

    // Local Zero-API-Key Image Studio
    fun detectImageEngine() {
        viewModelScope.launch {
            _imageStatus.value = PcLinkClient.checkImageEngine(_settings.value)
        }
    }

    fun generateLocalImage(prompt: String) {
        viewModelScope.launch {
            _statusBanner.value = "Sending prompt to local PC Image Studio…"
            val res = PcLinkClient.generateImage(_settings.value, prompt)
            _statusBanner.value = res.message
            if (res.ok) refreshSharedFiles()
        }
    }

    fun refreshNotes(query: String = "") {
        _notes.value = db.listNotes(query)
    }

    fun saveNote(id: String?, title: String, content: String, category: String, pinned: Boolean) {
        if (title.isBlank() && content.isBlank()) return
        if (id == null) db.createNote(title, content, category, pinned)
        else db.updateNote(id, title, content, category, pinned)
        refreshNotes()
    }

    fun deleteNote(id: String) {
        db.deleteNote(id)
        refreshNotes()
    }

    fun syncNotesWithPc() {
        viewModelScope.launch {
            val allLocal = db.listNotes(includeDeleted = true)
            PcLinkClient.syncNotes(_settings.value, allLocal)
                .onSuccess { merged ->
                    db.mergeSyncedNotes(merged)
                    refreshNotes()
                    _statusBanner.value = "Synced ${merged.count { !it.deleted }} note(s) with PC."
                }
                .onFailure { err -> _statusBanner.value = "Note sync failed: ${err.message}" }
        }
    }

    fun runRemotePcAction(action: String, target: String, confirmed: Boolean) {
        viewModelScope.launch {
            val res = PcLinkClient.runPcAction(_settings.value, action, target, confirmed)
            _statusBanner.value = res.message
            if (res.ok && action == "screenshot") refreshSharedFiles()
        }
    }

    override fun onCleared() {
        downloadJob?.cancel()
        transferJob?.cancel()
        voice.release()
        super.onCleared()
    }
}
