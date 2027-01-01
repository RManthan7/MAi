package com.mai.assistant.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mai.assistant.data.AppLanguage
import com.mai.assistant.data.ComputeMode
import com.mai.assistant.data.MaiSettings
import com.mai.assistant.data.MemoryHit
import com.mai.assistant.data.MemoryStats
import com.mai.assistant.data.ModelDownloadState
import com.mai.assistant.data.PcHealth
import com.mai.assistant.data.Persona
import com.mai.assistant.data.RecommendedModel
import com.mai.assistant.data.ReplyLength
import com.mai.assistant.engine.LocalModelManager
import com.mai.assistant.engine.ModelDownloader
import com.mai.assistant.ui.components.MaiCard
import com.mai.assistant.ui.components.SectionLabel
import com.mai.assistant.ui.components.bounceClick
import com.mai.assistant.ui.theme.MaiColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrainScreen(
    settings: MaiSettings,
    pcHealth: PcHealth,
    isNativeGgufReady: Boolean,
    downloadState: ModelDownloadState,
    memoryStats: MemoryStats,
    memoryHits: List<MemoryHit>,
    onSearchMemory: (String) -> Unit,
    onClearChatMemories: () -> Unit,
    onSave: (MaiSettings) -> Unit,
    onPickGguf: (Uri) -> Unit,
    onClearGguf: () -> Unit,
    onDownloadModel: (RecommendedModel) -> Unit,
    onCancelDownload: () -> Unit,
    onTestPc: () -> Unit,
) {
    var draft by remember(settings) { mutableStateOf(settings) }
    var memQuery by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }

    val docPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) onPickGguf(uri)
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = MaiColors.Cyan,
        unfocusedBorderColor = MaiColors.Border,
        focusedTextColor = MaiColors.TextPrimary,
        unfocusedTextColor = MaiColors.TextPrimary,
        focusedLabelColor = MaiColors.Cyan,
        unfocusedLabelColor = MaiColors.TextMuted,
        cursorColor = MaiColors.Cyan,
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaiColors.Background),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { SectionLabel("Persona / Perspective") }
        item {
            MaiCard {
                Persona.entries.forEach { p ->
                    val active = draft.persona == p
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (active) MaiColors.CyanSoft else MaiColors.Bar)
                            .border(1.dp, if (active) MaiColors.Cyan else MaiColors.Border, RoundedCornerShape(10.dp))
                            .bounceClick { draft = draft.copy(persona = p) }
                            .padding(11.dp),
                    ) {
                        Column {
                            Text(p.label, color = if (active) MaiColors.Cyan else MaiColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                            Text(p.desc, color = MaiColors.TextMuted, fontSize = 11.5.sp)
                        }
                    }
                }
                OutlinedTextField(
                    value = draft.customSystemPrompt,
                    onValueChange = { draft = draft.copy(customSystemPrompt = it) },
                    label = { Text("Custom System Prompt (Optional)") },
                    minLines = 2,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        item { SectionLabel("Language, Voice Loop & Memory") }
        item {
            MaiCard {
                Text("Language", color = MaiColors.TextMuted, fontSize = 12.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppLanguage.entries.forEach { lang ->
                        ChoiceChip(text = lang.label, selected = draft.language == lang) {
                            draft = draft.copy(language = lang)
                        }
                    }
                }
                Text("Reply Length", color = MaiColors.TextMuted, fontSize = 12.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReplyLength.entries.forEach { len ->
                        ChoiceChip(text = len.label, selected = draft.replyLength == len) {
                            draft = draft.copy(replyLength = len)
                        }
                    }
                }
                ToggleItem(
                    title = "Local Memory Recall",
                    subtitle = "Include pinned/recent SQLite notes",
                    checked = draft.memoryEnabled,
                    onCheckedChange = { draft = draft.copy(memoryEnabled = it) },
                )
                ToggleItem(
                    title = "Web Search (Online — Zero API Key)",
                    subtitle = "Live weather, news & facts via Open-Meteo, DuckDuckGo & Wikipedia",
                    checked = draft.webSearchEnabled,
                    onCheckedChange = { draft = draft.copy(webSearchEnabled = it) },
                )
                ToggleItem(
                    title = "Voice Replies (TTS)",
                    subtitle = "Synced with bottom-left SPK button (OFF by default when typing)",
                    checked = draft.voiceReplyEnabled,
                    onCheckedChange = { draft = draft.copy(voiceReplyEnabled = it) },
                )
                ToggleItem(
                    title = "Auto-Listen after Reply",
                    subtitle = "Continuous hands-free JARVIS conversation loop",
                    checked = draft.autoListenAfterReply,
                    onCheckedChange = { draft = draft.copy(autoListenAfterReply = it) },
                )
            }
        }

        item { SectionLabel("1-Tap Local .gguf Model Downloader & Picker") }
        item {
            MaiCard {
                Text(
                    "APK stays tiny (~9 MB). Downloaded models persist in your external models folder across APK updates.",
                    color = MaiColors.TextMuted,
                    fontSize = 12.sp,
                )

                if (draft.ggufUri.isNotBlank()) {
                    Text(
                        "Active: ${draft.ggufName} • ${LocalModelManager.formatSize(draft.ggufSizeBytes)} • GGUF v${draft.ggufVersion}",
                        color = MaiColors.Cyan,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        if (isNativeGgufReady) "llama.cpp native runner: READY"
                        else "Verified & saved! Add libmai_llama.so (llama.cpp JNI) for local token generation, or use PC Link.",
                        color = MaiColors.TextMuted,
                        fontSize = 11.5.sp,
                    )
                }

                ModelDownloader.RECOMMENDED_MODELS.forEach { rec ->
                    val isThisDownloading = downloadState.active && downloadState.modelId == rec.id
                    val isThisPaused = !downloadState.active && downloadState.paused && downloadState.modelId == rec.id
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaiColors.Bar)
                            .border(1.dp, MaiColors.Border, RoundedCornerShape(10.dp))
                            .padding(11.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(rec.label, color = MaiColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                Text("${rec.approxSize} • ${rec.description}", color = MaiColors.TextMuted, fontSize = 11.sp)
                            }
                            if (isThisDownloading) {
                                TextButton(onClick = onCancelDownload) {
                                    Text("Cancel", color = MaiColors.Danger, fontSize = 12.sp)
                                }
                            } else {
                                OutlinedButton(onClick = { onDownloadModel(rec) }) {
                                    Text(if (isThisPaused) "Resume" else "Download", color = MaiColors.Cyan, fontSize = 12.sp)
                                }
                            }
                        }
                        if (isThisDownloading || isThisPaused) {
                            val doneMb = downloadState.downloadedBytes / (1024.0 * 1024.0)
                            val totMb = downloadState.totalBytes / (1024.0 * 1024.0)
                            LinearProgressIndicator(
                                progress = { (downloadState.percent / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                                color = MaiColors.Cyan,
                                trackColor = MaiColors.Card,
                            )
                            Text(
                                "%.1f / %.1f MB (%d%% • %.2f MB/s)".format(doneMb, totMb, downloadState.percent, downloadState.speedMbps),
                                color = MaiColors.Cyan,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { docPicker.launch(arrayOf("*/*")) },
                        colors = ButtonDefaults.buttonColors(containerColor = MaiColors.CyanDeep),
                    ) {
                        Text("Pick .gguf File", color = MaiColors.Bar)
                    }
                    if (draft.ggufUri.isNotBlank()) {
                        TextButton(onClick = onClearGguf) {
                            Text("Clear", color = MaiColors.TextMuted)
                        }
                    }
                }
            }
        }

        item { SectionLabel("Compute Mode & PC Link (Port 48880)") }
        item {
            MaiCard {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ComputeMode.entries.forEach { mode ->
                        ChoiceChip(text = mode.label, selected = draft.computeMode == mode) {
                            draft = draft.copy(computeMode = mode)
                        }
                    }
                }
                OutlinedTextField(
                    value = draft.pcHost,
                    onValueChange = { draft = draft.copy(pcHost = it) },
                    label = { Text("PC Host (127.0.0.1 for ADB USB or PC LAN IP)") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = draft.pcToken,
                    onValueChange = { draft = draft.copy(pcToken = it) },
                    label = { Text("X-MAi-Token (from PC Brain & Phone Link)") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = if (pcHealth.reachable) {
                        "PC reachable • Ollama: ${if (pcHealth.ollamaOnline) pcHealth.activeModel else "offline"}"
                    } else {
                        "PC offline (${pcHealth.error ?: "not connected"})"
                    },
                    color = if (pcHealth.reachable) MaiColors.Success else MaiColors.TextMuted,
                    fontSize = 12.sp,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(onClick = {
                        onSave(draft)
                        onTestPc()
                    }, modifier = Modifier.weight(1f)) {
                        Text("Test PC Link", color = MaiColors.Cyan)
                    }
                    Button(
                        onClick = { onSave(draft) },
                        colors = ButtonDefaults.buttonColors(containerColor = MaiColors.CyanDeep),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Save Settings", color = MaiColors.Bar)
                    }
                }
            }
        }

        item { SectionLabel("Memory Inspector (${memoryStats.ftsEngine})") }
        item {
            MaiCard {
                Text(
                    "${memoryStats.conversationCount} chats • ${memoryStats.messageCount} messages • ${memoryStats.noteCount} notes • ${memoryStats.indexedCount} indexed",
                    color = MaiColors.TextMuted,
                    fontSize = 12.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = memQuery,
                        onValueChange = {
                            memQuery = it
                            onSearchMemory(it)
                        },
                        label = { Text("Search word-by-word recall…") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { confirmClear = true }) {
                        Text("Clear", color = MaiColors.Danger, fontSize = 12.sp)
                    }
                }
                val fmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }
                if (memoryHits.isEmpty()) {
                    Text("No indexed memories match yet.", color = MaiColors.TextMuted, fontSize = 12.sp)
                } else {
                    memoryHits.take(10).forEach { hit ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaiColors.Bar)
                                .border(1.dp, MaiColors.Border, RoundedCornerShape(8.dp))
                                .padding(9.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                "${hit.entityType.uppercase()} • ${hit.title} • ${fmt.format(Date(hit.createdAt))}",
                                color = MaiColors.Cyan,
                                fontSize = 10.5.sp,
                            )
                            Text(hit.content.take(200), color = MaiColors.TextPrimary, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        item { SectionLabel("Play Protect Safe Permissions") }
        item {
            MaiCard {
                Text(
                    "MAi declares only minimal permissions (INTERNET, RECORD_AUDIO, SET_ALARM). No AccessibilityService, no SMS, no Call Log, no Notification Listener, no QUERY_ALL_PACKAGES, and no CAMERA permission for flashlight. Signed with a consistent debug key so updates install directly without 'App not installed'.",
                    color = MaiColors.TextMuted,
                    fontSize = 11.5.sp,
                )
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = MaiColors.Card,
            title = { Text("Clear indexed chat memories?", color = MaiColors.TextPrimary) },
            text = {
                Text(
                    "Deletes all saved chat conversations and message index entries on this phone. Saved Notes remain intact.",
                    color = MaiColors.TextMuted,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onClearChatMemories()
                }) {
                    Text("Clear", color = MaiColors.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text("Cancel", color = MaiColors.TextMuted)
                }
            },
        )
    }
}

@Composable
private fun ToggleItem(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = MaiColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = MaiColors.TextMuted, fontSize = 11.5.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun ChoiceChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(99.dp))
            .background(if (selected) MaiColors.CyanSoft else MaiColors.Bar)
            .border(1.dp, if (selected) MaiColors.Cyan else MaiColors.Border, RoundedCornerShape(99.dp))
            .bounceClick(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            text = text,
            color = if (selected) MaiColors.Cyan else MaiColors.TextMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            softWrap = false,
            maxLines = 1,
        )
    }
}
