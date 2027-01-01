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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import com.mai.assistant.data.PcHealth
import com.mai.assistant.data.Persona
import com.mai.assistant.data.ReplyLength
import com.mai.assistant.engine.LocalModelManager
import com.mai.assistant.ui.components.MaiCard
import com.mai.assistant.ui.components.SectionLabel
import com.mai.assistant.ui.components.bounceClick
import com.mai.assistant.ui.theme.MaiColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrainScreen(
    settings: MaiSettings,
    pcHealth: PcHealth,
    isNativeGgufReady: Boolean,
    onSave: (MaiSettings) -> Unit,
    onPickGguf: (Uri) -> Unit,
    onClearGguf: () -> Unit,
    onTestPc: () -> Unit,
) {
    var draft by remember(settings) { mutableStateOf(settings) }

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

        item { SectionLabel("Language & Reply Length") }
        item {
            MaiCard {
                Text("Language", color = MaiColors.TextMuted, fontSize = 12.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppLanguage.entries.forEach { lang ->
                        ChoiceChip(
                            text = lang.label,
                            selected = draft.language == lang,
                            onClick = { draft = draft.copy(language = lang) },
                        )
                    }
                }
                Text("Reply Length", color = MaiColors.TextMuted, fontSize = 12.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReplyLength.entries.forEach { len ->
                        ChoiceChip(
                            text = len.label,
                            selected = draft.replyLength == len,
                            onClick = { draft = draft.copy(replyLength = len) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Local Memory Recall", color = MaiColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        Text("Include pinned/recent SQLite notes", color = MaiColors.TextMuted, fontSize = 11.5.sp)
                    }
                    Switch(
                        checked = draft.memoryEnabled,
                        onCheckedChange = { draft = draft.copy(memoryEnabled = it) },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Voice Replies (TTS)", color = MaiColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        Text("Read MAi responses aloud", color = MaiColors.TextMuted, fontSize = 11.5.sp)
                    }
                    Switch(
                        checked = draft.voiceReplyEnabled,
                        onCheckedChange = { draft = draft.copy(voiceReplyEnabled = it) },
                    )
                }
            }
        }

        item { SectionLabel("Separate Local Model Engine (.gguf)") }
        item {
            MaiCard {
                Text(
                    "Model weights stay in a persistent user folder — updating the APK never re-downloads 1 GB files.",
                    color = MaiColors.TextMuted,
                    fontSize = 12.sp,
                )
                if (draft.ggufUri.isNotBlank()) {
                    Text(
                        "${draft.ggufName} • ${LocalModelManager.formatSize(draft.ggufSizeBytes)} • GGUF v${draft.ggufVersion}",
                        color = MaiColors.Cyan,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        if (isNativeGgufReady) "llama.cpp native runner: READY"
                        else "File verified! Add libmai_llama.so (llama.cpp JNI) for local generation, or use PC Link.",
                        color = MaiColors.TextMuted,
                        fontSize = 11.5.sp,
                    )
                } else {
                    Text(
                        "No .gguf file selected (recommended: Qwen2.5-1.5B-Instruct-Q4_K_M.gguf or Llama-3.2-1B-Instruct).",
                        color = MaiColors.Warning,
                        fontSize = 12.sp,
                    )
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
                        ChoiceChip(
                            text = mode.label,
                            selected = draft.computeMode == mode,
                            onClick = { draft = draft.copy(computeMode = mode) },
                        )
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
