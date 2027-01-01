package com.mai.assistant.ui.screens

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mai.assistant.actions.MobileCommand
import com.mai.assistant.data.ImageEngineStatus
import com.mai.assistant.data.SharedFileItem
import com.mai.assistant.data.TransferProgress
import com.mai.assistant.ui.components.MaiCard
import com.mai.assistant.ui.components.SectionLabel
import com.mai.assistant.ui.components.bounceClick
import com.mai.assistant.ui.theme.MaiColors
import java.io.File

@Composable
fun ActionsScreen(
    torchOn: Boolean,
    pcReachable: Boolean,
    sharedFiles: List<SharedFileItem>,
    transferProgress: TransferProgress,
    imageStatus: ImageEngineStatus,
    generatedImagePath: String?,
    onMobileCommand: (MobileCommand) -> Unit,
    onClipboardSummary: (String?) -> Unit,
    onRemotePcAction: (action: String, target: String, confirmed: Boolean) -> Unit,
    onUploadAnyFile: (Uri) -> Unit,
    onRefreshShared: () -> Unit,
    onDownloadShared: (SharedFileItem) -> Unit,
    onCancelTransfer: () -> Unit,
    onOpenDownloaded: (String) -> Unit,
    onShareDownloaded: (String) -> Unit,
    onDetectImage: () -> Unit,
    onGenerateImage: (prompt: String, enhance: Boolean) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var confirmPcPower by remember { mutableStateOf<String?>(null) }
    var imgPrompt by remember { mutableStateOf("") }
    var enhancePrompt by remember { mutableStateOf(true) }
    var fileQuery by remember { mutableStateOf("") }

    val anyFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) onUploadAnyFile(uri)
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
        modifier = Modifier.fillMaxSize().background(MaiColors.Background),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { SectionLabel("Smart File Search (Phone & PC)") }
        item {
            MaiCard {
                OutlinedTextField(
                    value = fileQuery,
                    onValueChange = { fileQuery = it },
                    label = { Text("Search APKs, ZIPs, PDFs, mods, docs…") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onMobileCommand(MobileCommand.FindPhoneFile(fileQuery.trim())) },
                        colors = ButtonDefaults.buttonColors(containerColor = MaiColors.CyanDeep),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Search Phone", color = MaiColors.Bar, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { onRemotePcAction("search_files", fileQuery.trim(), true) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Search PC", color = MaiColors.Cyan, maxLines = 1)
                    }
                }
            }
        }

        item { SectionLabel("Universal File Share (Phone ↔ PC — Any File Type)") }
        item {
            MaiCard {
                Text(
                    "Send APKs, ZIPs, RARs, 7z, game mods, OBBs, photos, videos, PDFs — exact filenames preserved over port 48880.",
                    color = MaiColors.TextMuted,
                    fontSize = 12.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { anyFilePicker.launch(arrayOf("*/*")) },
                        colors = ButtonDefaults.buttonColors(containerColor = MaiColors.CyanDeep),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Send Any File", color = MaiColors.Bar, maxLines = 1)
                    }
                    OutlinedButton(onClick = onRefreshShared, modifier = Modifier.weight(1f)) {
                        Text("Refresh PC List", color = MaiColors.Cyan, maxLines = 1)
                    }
                }

                if (transferProgress.active || transferProgress.completedPath != null) {
                    val totalMb = transferProgress.totalBytes / (1024.0 * 1024.0)
                    val doneMb = transferProgress.transferredBytes / (1024.0 * 1024.0)
                    Text(
                        text = if (transferProgress.active) {
                            "${transferProgress.direction.uppercase()}: ${transferProgress.fileName} (${transferProgress.percent}% • %.1f/%.1f MB • %.1f MB/s)".format(
                                doneMb, totalMb, transferProgress.speedMbps
                            )
                        } else {
                            "Ready: ${transferProgress.fileName}"
                        },
                        color = MaiColors.Cyan,
                        fontSize = 11.5.sp,
                    )
                    if (transferProgress.active) {
                        LinearProgressIndicator(
                            progress = { (transferProgress.percent / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            color = MaiColors.Cyan,
                            trackColor = MaiColors.Bar,
                        )
                        TextButton(onClick = onCancelTransfer) {
                            Text("Cancel Transfer", color = MaiColors.Danger)
                        }
                    } else {
                        transferProgress.completedPath?.let { path ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { onOpenDownloaded(path) }, modifier = Modifier.weight(1f)) {
                                    Text("Open", color = MaiColors.Cyan)
                                }
                                OutlinedButton(onClick = { onShareDownloaded(path) }, modifier = Modifier.weight(1f)) {
                                    Text("Share", color = MaiColors.Cyan)
                                }
                            }
                        }
                    }
                }

                sharedFiles.take(6).forEach { file ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaiColors.Bar)
                            .border(1.dp, MaiColors.Border, RoundedCornerShape(10.dp))
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(file.name, color = MaiColors.TextPrimary, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("%.2f MB".format(file.sizeBytes / (1024.0 * 1024.0)), color = MaiColors.TextMuted, fontSize = 11.sp)
                        }
                        TextButton(onClick = { onDownloadShared(file) }) {
                            Text("Save", color = MaiColors.Cyan, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        item { SectionLabel("Image Studio (Local Zero-API-Key)") }
        item {
            MaiCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (imageStatus.online) "Online: ${imageStatus.backend}" else "Offline (optional PC engine)",
                        color = if (imageStatus.online) MaiColors.Success else MaiColors.TextMuted,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    TextButton(onClick = onDetectImage) {
                        Text("Detect", color = MaiColors.Cyan, fontSize = 12.sp)
                    }
                }
                if (!imageStatus.online) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaiColors.Bar)
                            .border(1.dp, MaiColors.Border, RoundedCornerShape(10.dp))
                            .padding(10.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("1-Tap Local Setup Guide (No API Key)", color = MaiColors.Cyan, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            Text("• Automatic1111/Forge: launch with --api (port 7860)\n• ComfyUI: port 8188\n• stable-diffusion.cpp: port 8080", color = MaiColors.TextMuted, fontSize = 11.sp)
                            TextButton(onClick = {
                                clipboard.setText(AnnotatedString("webui-user.bat --api --listen"))
                            }) {
                                Text("Copy Launch Flag", color = MaiColors.Cyan, fontSize = 11.5.sp)
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = imgPrompt,
                    onValueChange = { imgPrompt = it },
                    label = { Text("Image prompt") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Auto-enhance prompt", color = MaiColors.TextMuted, fontSize = 12.sp)
                    Switch(checked = enhancePrompt, onCheckedChange = { enhancePrompt = it })
                }
                Button(
                    onClick = { if (imgPrompt.isNotBlank()) onGenerateImage(imgPrompt.trim(), enhancePrompt) },
                    enabled = imgPrompt.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = MaiColors.CyanDeep),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Generate on PC", color = MaiColors.Bar)
                }

                // Live image preview with Save / Share buttons
                val bmp = remember(generatedImagePath) {
                    generatedImagePath?.takeIf { File(it).exists() }?.let {
                        runCatching { BitmapFactory.decodeFile(it)?.asImageBitmap() }.getOrNull()
                    }
                }
                if (bmp != null && generatedImagePath != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = "Generated image preview",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.dp, MaiColors.Cyan.copy(alpha = 0.4f), RoundedCornerShape(12.dp)),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onOpenDownloaded(generatedImagePath) }, modifier = Modifier.weight(1f)) {
                            Text("Open / Save", color = MaiColors.Cyan)
                        }
                        OutlinedButton(onClick = { onShareDownloaded(generatedImagePath) }, modifier = Modifier.weight(1f)) {
                            Text("Share", color = MaiColors.Cyan)
                        }
                    }
                }
            }
        }

        item { SectionLabel("Phone Hardware, Volume & Media (Play Protect Safe)") }
        item {
            TwoColRow(
                left = ActionSpec(
                    title = if (torchOn) "Flashlight: ON" else "Flashlight: OFF",
                    subtitle = "CameraManager torch",
                    accent = torchOn,
                ) { onMobileCommand(MobileCommand.ToggleFlashlight(null)) },
                right = ActionSpec("Battery / Storage", "Read status") { onMobileCommand(MobileCommand.DeviceStatus) },
            )
        }
        item {
            TwoColRow(
                left = ActionSpec("Volume +", "AudioManager") { onMobileCommand(MobileCommand.SetVolume("up")) },
                right = ActionSpec("Volume −", "AudioManager") { onMobileCommand(MobileCommand.SetVolume("down")) },
            )
        }
        item {
            TwoColRow(
                left = ActionSpec("Play / Pause", "MediaSession key") { onMobileCommand(MobileCommand.MediaControl("play_pause")) },
                right = ActionSpec("Brightness Panel", "Display settings") { onMobileCommand(MobileCommand.OpenPanel("brightness")) },
            )
        }
        item {
            TwoColRow(
                left = ActionSpec("Wi-Fi Panel", "Settings panel") { onMobileCommand(MobileCommand.OpenPanel("wifi")) },
                right = ActionSpec("Bluetooth", "Settings panel") { onMobileCommand(MobileCommand.OpenPanel("bluetooth")) },
            )
        }
        item {
            TwoColRow(
                left = ActionSpec("Hotspot", "Wireless panel") { onMobileCommand(MobileCommand.OpenPanel("hotspot")) },
                right = ActionSpec("5-Min Timer", "AlarmClock intent") { onMobileCommand(MobileCommand.SetTimer(300, "MAi Timer")) },
            )
        }

        item { SectionLabel("Clipboard Tools") }
        item {
            TwoColRow(
                left = ActionSpec("Read Clipboard", "Show copied text") { onMobileCommand(MobileCommand.ReadClipboard) },
                right = ActionSpec("Summarize Clip", "Send to MAi") { onClipboardSummary(null) },
            )
        }
        item {
            TwoColRow(
                left = ActionSpec("Translate → Hindi", "Clipboard") { onClipboardSummary("Hindi") },
                right = ActionSpec("Translate → English", "Clipboard") { onClipboardSummary("English") },
            )
        }

        item {
            SectionLabel(if (pcReachable) "Remote PC Control (48880 Connected)" else "Remote PC Control (Link PC in Brain)")
        }
        item {
            TwoColRow(
                left = ActionSpec("PC: Screenshot", "Saves to Shared") { onRemotePcAction("screenshot", "", true) },
                right = ActionSpec("PC: Left Click", "Cursor click") { onRemotePcAction("mouse_click", "", true) },
            )
        }
        item {
            TwoColRow(
                left = ActionSpec("PC: Scroll Up", "Mouse wheel") { onRemotePcAction("mouse_scroll", "up", true) },
                right = ActionSpec("PC: Scroll Down", "Mouse wheel") { onRemotePcAction("mouse_scroll", "down", true) },
            )
        }
        item {
            TwoColRow(
                left = ActionSpec("PC: VS Code", "Open on Windows") { onRemotePcAction("open_app", "vscode", true) },
                right = ActionSpec("PC: Chrome", "Open on Windows") { onRemotePcAction("open_app", "chrome", true) },
            )
        }
        item {
            TwoColRow(
                left = ActionSpec("PC: Play / Pause", "Media key") { onRemotePcAction("media", "play_pause", true) },
                right = ActionSpec("PC: Mute", "Volume toggle") { onRemotePcAction("media", "mute", true) },
            )
        }
        item {
            TwoColRow(
                left = ActionSpec("PC: Alt + Tab", "Switch window") { onRemotePcAction("shortcut", "alt_tab", true) },
                right = ActionSpec("PC: Win + D", "Show desktop") { onRemotePcAction("shortcut", "win_d", true) },
            )
        }
        item {
            TwoColRow(
                left = ActionSpec("Lock PC", "Needs confirm", warn = true) { confirmPcPower = "lock_pc" },
                right = ActionSpec("Sleep PC", "Needs confirm", warn = true) { confirmPcPower = "sleep_pc" },
            )
        }
    }

    confirmPcPower?.let { action ->
        AlertDialog(
            onDismissRequest = { confirmPcPower = null },
            containerColor = MaiColors.Card,
            title = { Text(if (action == "lock_pc") "Lock Windows PC?" else "Put Windows PC to sleep?", color = MaiColors.TextPrimary) },
            text = { Text("Confirm sending '$action' to your paired PC over port 48880.", color = MaiColors.TextMuted) },
            confirmButton = {
                TextButton(onClick = {
                    onRemotePcAction(action, "", true)
                    confirmPcPower = null
                }) {
                    Text("Confirm", color = MaiColors.Warning)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmPcPower = null }) {
                    Text("Cancel", color = MaiColors.TextMuted)
                }
            },
        )
    }
}

private data class ActionSpec(
    val title: String,
    val subtitle: String,
    val accent: Boolean = false,
    val warn: Boolean = false,
    val onClick: () -> Unit,
)

@Composable
private fun TwoColRow(left: ActionSpec, right: ActionSpec) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ActionTile(left, Modifier.weight(1f))
        ActionTile(right, Modifier.weight(1f))
    }
}

@Composable
private fun ActionTile(spec: ActionSpec, modifier: Modifier = Modifier) {
    val borderColor = when {
        spec.accent -> MaiColors.Cyan
        spec.warn -> MaiColors.Warning.copy(alpha = 0.45f)
        else -> MaiColors.Border
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (spec.accent) MaiColors.CyanSoft else MaiColors.Card)
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
            .bounceClick(onClick = spec.onClick)
            .padding(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = spec.title,
                color = if (spec.warn) MaiColors.Warning else MaiColors.TextPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = spec.subtitle,
                color = Color(0xFF94A3B8),
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
