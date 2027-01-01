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
import com.mai.assistant.data.ConversationItem
import com.mai.assistant.data.ImageEngineStatus
import com.mai.assistant.data.MaiSettings
import com.mai.assistant.data.MemoryHit
import com.mai.assistant.data.MemoryStats
import com.mai.assistant.data.ModelDownloadState
import com.mai.assistant.data.NoteItem
import com.mai.assistant.data.OrbState
import com.mai.assistant.data.PcHealth
import com.mai.assistant.data.PromptBuilder
import com.mai.assistant.data.RecommendedModel
import com.mai.assistant.data.SharedFileItem
import com.mai.assistant.data.TransferProgress
import com.mai.assistant.data.WebSource
import com.mai.assistant.engine.GgufLocalRunner
import com.mai.assistant.engine.LocalModelManager
import com.mai.assistant.engine.ModelDownloader
import com.mai.assistant.engine.PcLinkClient
import com.mai.assistant.engine.WebSearchClient
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

class MaiViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MAiApp
    private val store = app.settingsStore
    private val db = app.database
    val actions = DeviceActionRouter(application)
    private val ggufRunner = GgufLocalRunner(application)

    private val _activeTab = MutableStateFlow(AppTab.CHAT)
    val activeTab: StateFlow<AppTab> = _activeTab.asStateFlow()

    private val _settings = MutableStateFlow(store.load())
    val settings: StateFlow<MaiSettings> = _settings.asStateFlow()

    private val _conversations = MutableStateFlow(db.listConversations())
    val conversations: StateFlow<List<ConversationItem>> = _conversations.asStateFlow()

    private val initialConvId: String = _conversations.value.firstOrNull()?.id ?: db.createConversation().id
    private val _activeConversationId = MutableStateFlow(initialConvId)
    val activeConversationId: StateFlow<String> = _activeConversationId.asStateFlow()

    private val _messages = MutableStateFlow(db.listMessages(100, initialConvId))
    val messages: StateFlow<List<ChatEntry>> = _messages.asStateFlow()

    private val _memoryStats = MutableStateFlow(db.memoryStats())
    val memoryStats: StateFlow<MemoryStats> = _memoryStats.asStateFlow()

    private val _memoryHits = MutableStateFlow(db.searchMemories("", 20))
    val memoryHits: StateFlow<List<MemoryHit>> = _memoryHits.asStateFlow()

    private val _notes = MutableStateFlow(db.listNotes())
    val notes: StateFlow<List<NoteItem>> = _notes.asStateFlow()

    private val _pcHealth = MutableStateFlow(PcHealth(reachable = false))
    val pcHealth: StateFlow<PcHealth> = _pcHealth.asStateFlow()

    private val _orbState = MutableStateFlow(OrbState.IDLE)
    val orbState: StateFlow<OrbState> = _orbState.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private val _streamingText = MutableStateFlow("")
    val streamingText: StateFlow<String> = _streamingText.asStateFlow()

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

    private val _generatedImagePath = MutableStateFlow<String?>(null)
    val generatedImagePath: StateFlow<String?> = _generatedImagePath.asStateFlow()

    private val _downloadState = MutableStateFlow(ModelDownloadState())
    val downloadState: StateFlow<ModelDownloadState> = _downloadState.asStateFlow()

    val isNativeGgufReady: Boolean = ggufRunner.isNativeReady()

    private var downloadJob: Job? = null
    private var transferJob: Job? = null
    private var genJob: Job? = null
    @Volatile
    private var cancelRequested = false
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
            if (autoListenPending && _settings.value.autoListenAfterReply && _settings.value.voiceReplyEnabled) {
                autoListenPending = false
                startVoiceNow()
            }
        },
        onError = { err -> _statusBanner.value = err },
    )

    init {
        autoBindExistingModelIfPresent()
        _conversations.value = db.listConversations()
        refreshPcHealth()
    }

    /** Preserves user's already-downloaded ~1.04 GB model in persistent storage without re-downloading. */
    private fun autoBindExistingModelIfPresent() {
        val cfg = _settings.value
        if (cfg.ggufUri.isNotBlank()) return
        val existingPath = ggufRunner.resolveModelPath(cfg) ?: return
        val f = File(existingPath)
        if (!f.exists()) return
        val next = cfg.copy(
            ggufUri = Uri.fromFile(f).toString(),
            ggufName = f.name,
            ggufSizeBytes = f.length(),
            ggufVersion = 3,
        )
        store.save(next)
        _settings.value = next
    }

    fun selectTab(tab: AppTab) {
        _activeTab.value = tab
    }

    fun dismissBanner() {
        _statusBanner.value = null
    }

    fun updateSettings(next: MaiSettings) {
        if (!next.voiceReplyEnabled && _settings.value.voiceReplyEnabled) {
            voice.stopSpeaking()
        }
        store.save(next)
        _settings.value = next
        _statusBanner.value = "Settings saved locally."
    }

    /** 1-tap SPK Mute/Unmute toggle synced persistently with Brain's Voice Replies (TTS) switch. */
    fun toggleSpkMute() {
        val nextEnabled = !_settings.value.voiceReplyEnabled
        if (!nextEnabled) {
            autoListenPending = false
            voice.stopSpeaking()
        }
        val next = _settings.value.copy(voiceReplyEnabled = nextEnabled)
        store.save(next)
        _settings.value = next
        _statusBanner.value = if (nextEnabled) "Voice replies (TTS) ON" else "Voice replies muted (OFF)"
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
                _statusBanner.value = "Downloaded & ready: ${result.fileName}!"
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
        ggufRunner.unload()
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

    fun stopGenerating() {
        cancelRequested = true
        ggufRunner.stop()
        genJob?.cancel()
        val partial = _streamingText.value.trim()
        if (partial.isNotEmpty()) {
            appendAssistant(partial, "stopped")
        }
        _streamingText.value = ""
        _isGenerating.value = false
        _orbState.value = OrbState.IDLE
    }

    fun toggleWebSearch() {
        val next = _settings.value.copy(webSearchEnabled = !_settings.value.webSearchEnabled)
        store.save(next)
        _settings.value = next
        _statusBanner.value = if (next.webSearchEnabled) "Web Search ON (zero API key)" else "Web Search OFF (100% offline)"
    }

    fun refreshConversations(query: String = "") {
        _conversations.value = db.listConversations(query)
        _memoryStats.value = db.memoryStats()
    }

    fun startNewChat() {
        val conv = db.createConversation()
        _activeConversationId.value = conv.id
        _messages.value = emptyList()
        _activeTab.value = AppTab.CHAT
        refreshConversations()
    }

    fun openConversation(convId: String) {
        _activeConversationId.value = convId
        _messages.value = db.listMessages(100, convId)
        _activeTab.value = AppTab.CHAT
    }

    fun renameConversation(id: String, title: String) {
        db.renameConversation(id, title)
        refreshConversations()
    }

    fun pinConversation(id: String, pinned: Boolean) {
        db.pinConversation(id, pinned)
        refreshConversations()
    }

    fun deleteConversation(id: String) {
        db.deleteConversation(id)
        val remaining = db.listConversations()
        _conversations.value = remaining
        if (_activeConversationId.value == id) {
            if (remaining.isNotEmpty()) openConversation(remaining.first().id) else startNewChat()
        }
        refreshMemories("")
    }

    fun refreshMemories(query: String = "") {
        _memoryStats.value = db.memoryStats()
        _memoryHits.value = db.searchMemories(query, 20)
    }

    fun clearAllChatMemories() {
        db.clearMessages()
        val fresh = db.createConversation()
        _activeConversationId.value = fresh.id
        _messages.value = emptyList()
        refreshConversations()
        refreshMemories("")
        _statusBanner.value = "Cleared all chat history and indexed chat memories (Notes preserved)."
    }

    fun sendMessage(rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty() || _isGenerating.value) return
        _statusBanner.value = null
        cancelRequested = false

        val convId = _activeConversationId.value
        val userEntry = db.addMessage("user", text, "local", conversationId = convId)
        _messages.value = _messages.value + userEntry
        refreshConversations()

        val cfg = _settings.value

        // 1. Check smart multi-step chained intent parser (including GenerateImage before text LLM!)
        val cmds = IntentParser.parseChain(text)
        if (cmds.isNotEmpty()) {
            genJob = viewModelScope.launch {
                _orbState.value = OrbState.THINKING
                val outcomes = cmds.map { cmd ->
                    val src = if (cmd is MobileCommand.GenerateImage) "image-studio" else "action"
                    executeMobileCommand(cmd).message to src
                }
                val combinedSource = if (outcomes.any { it.second == "image-studio" }) "image-studio" else "action"
                appendAssistant(outcomes.joinToString("\n") { it.first }, combinedSource)
                _orbState.value = OrbState.IDLE
            }
            return
        }

        // 2. Warm instant persona-aware greeting even before any model finishes loading
        val greeting = PromptBuilder.matchInstantGreeting(text, cfg.persona, cfg.language)
        if (greeting != null) {
            appendAssistant(greeting, cfg.persona.key)
            return
        }

        // 3. Zero-API-key live web lookup + SQLite FTS5 recall + streaming llama.cpp / PC Ollama
        _isGenerating.value = true
        _streamingText.value = ""
        _orbState.value = OrbState.THINKING

        genJob = viewModelScope.launch {
            try {
                val history = _messages.value.dropLast(1)
                val usePc = when (cfg.computeMode) {
                    ComputeMode.PC_LINK -> true
                    ComputeMode.ON_DEVICE -> false
                    ComputeMode.AUTO -> {
                        val health = PcLinkClient.checkHealth(cfg)
                        _pcHealth.value = health
                        health.reachable && health.ollamaOnline && cfg.pcToken.isNotBlank()
                    }
                }

                // Keep on-device 1.5B context lean and sharp to prevent repetition & hallucinations
                val compact = !usePc
                val recalled = if (cfg.memoryEnabled) {
                    db.recallNotesForPrompt(text, if (compact) 2 else 5)
                } else {
                    emptyList()
                }
                var systemPrompt = PromptBuilder.buildSystemPrompt(cfg, recalled, compactForSmallModel = compact)

                if (cfg.memoryEnabled) {
                    systemPrompt += db.recallForPrompt(
                        query = text,
                        excludeConvId = convId,
                        limit = if (compact) 2 else 5,
                        maxSnippetChars = if (compact) 120 else 220,
                    )
                }

                val webLookup = if (cfg.webSearchEnabled && WebSearchClient.needsWebSearch(text)) {
                    val res = WebSearchClient.lookup(text)
                    if (res.ok) {
                        systemPrompt += WebSearchClient.formatContextForPrompt(res)
                        res
                    } else {
                        res.offlineError?.let { _statusBanner.value = it }
                        null
                    }
                } else {
                    null
                }

                val response = if (usePc) {
                    PcLinkClient.chat(cfg, history, text)
                } else {
                    val acc = StringBuilder()
                    ggufRunner.generateStreaming(cfg, systemPrompt, history, text) { piece ->
                        if (cancelRequested) {
                            false
                        } else {
                            acc.append(piece)
                            _streamingText.value = PromptBuilder.sanitizeAssistantReply(acc.toString())
                            true
                        }
                    }
                }

                if (!cancelRequested) {
                    if (response.ok) {
                        val cleanReply = PromptBuilder.sanitizeAssistantReply(response.reply)
                        val srcs = response.sources.ifEmpty { webLookup?.sources ?: emptyList() }
                        appendAssistant(cleanReply, response.source, srcs)
                    } else if (webLookup != null) {
                        appendAssistant(
                            "Live web results for \"${webLookup.query}\":\n${webLookup.summary}",
                            "web-lookup",
                            webLookup.sources,
                        )
                    } else {
                        appendAssistant(response.error ?: "No local model ready.", "status")
                    }
                }
            } finally {
                _streamingText.value = ""
                _isGenerating.value = false
                _orbState.value = OrbState.IDLE
            }
        }
    }

    private fun appendAssistant(
        content: String,
        source: String,
        sources: List<WebSource> = emptyList(),
    ) {
        val convId = _activeConversationId.value
        val persisted = db.addMessage("assistant", content, source, conversationId = convId, sources = sources)
        _messages.value = _messages.value + persisted
        refreshConversations()
        if (_settings.value.voiceReplyEnabled) {
            autoListenPending = _settings.value.autoListenAfterReply
            voice.speak(content, _settings.value.language.speechLocale)
        }
    }

    fun clearChat() {
        deleteConversation(_activeConversationId.value)
    }

    suspend fun executeMobileCommand(cmd: MobileCommand): ActionOutcome {
        return when (cmd) {
            is MobileCommand.DeepLinkSearch -> actions.openDeepLinkSearch(cmd.platform, cmd.query)
            is MobileCommand.OpenApp -> actions.openAppByName(cmd.appQuery)
            is MobileCommand.FindPhoneFile -> actions.searchPhoneFiles(cmd.query)
            is MobileCommand.GenerateImage -> {
                val cfg = _settings.value
                val status = PcLinkClient.checkImageEngine(cfg)
                _imageStatus.value = status
                if (!status.online) {
                    ActionOutcome(
                        false,
                        "Image generation ke liye PC ka Image Studio engine connect nahi hai. Actions → Image Studio mein jaakar check karo.",
                    )
                } else {
                    val enhanced = "${cmd.prompt}, highly detailed, cinematic lighting, crisp focus, sharp composition"
                    val (res, localPath) = PcLinkClient.generateImageAndDownload(app, cfg, enhanced)
                    if (localPath != null) {
                        _generatedImagePath.value = localPath
                        _statusBanner.value = "Image ready in Actions → Image Studio!"
                    }
                    if (res.ok) {
                        refreshSharedFiles()
                        ActionOutcome(true, "Image generated (${status.backend}): \"${cmd.prompt}\". Actions → Image Studio mein preview, Open aur Share kar sakte ho.")
                    } else {
                        res
                    }
                }
            }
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
            _transferProgress.value = _transferProgress.value.copy(
                active = false,
                percent = if (res.ok) 100 else 0,
                error = if (res.ok) null else res.message,
            )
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

    // Local Zero-API-Key Image Studio with automatic prompt enhancement + live preview
    fun detectImageEngine() {
        viewModelScope.launch {
            _imageStatus.value = PcLinkClient.checkImageEngine(_settings.value)
        }
    }

    fun generateLocalImage(rawPrompt: String, enhancePrompt: Boolean) {
        viewModelScope.launch {
            val finalPrompt = if (enhancePrompt) {
                "$rawPrompt, highly detailed, cinematic lighting, crisp focus, sharp composition, 8k digital art"
            } else {
                rawPrompt
            }
            _statusBanner.value = "Sending prompt to local PC Image Studio…"
            val (res, localPath) = PcLinkClient.generateImageAndDownload(app, _settings.value, finalPrompt)
            _statusBanner.value = res.message
            if (localPath != null) {
                _generatedImagePath.value = localPath
            }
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
        genJob?.cancel()
        ggufRunner.stop()
        voice.release()
        super.onCleared()
    }
}
