package com.mai.assistant.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mai.assistant.actions.MobileCommand
import com.mai.assistant.ui.components.SectionLabel
import com.mai.assistant.ui.components.bounceClick
import com.mai.assistant.ui.theme.MaiColors

@Composable
fun ActionsScreen(
    torchOn: Boolean,
    pcReachable: Boolean,
    onMobileCommand: (MobileCommand) -> Unit,
    onClipboardSummary: (String?) -> Unit,
    onRemotePcAction: (action: String, target: String, confirmed: Boolean) -> Unit,
) {
    var confirmPcPower by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaiColors.Background),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { SectionLabel("Phone Apps") }
        item {
            TwoColRow(
                left = ActionSpec("YouTube", "Launch app") { onMobileCommand(MobileCommand.OpenApp("youtube")) },
                right = ActionSpec("WhatsApp", "Launch app") { onMobileCommand(MobileCommand.OpenApp("whatsapp")) },
            )
        }
        item {
            TwoColRow(
                left = ActionSpec("Chrome", "Browser") { onMobileCommand(MobileCommand.OpenApp("chrome")) },
                right = ActionSpec("Settings", "System settings") { onMobileCommand(MobileCommand.OpenPanel("settings")) },
            )
        }

        item { SectionLabel("Hardware & Panels") }
        item {
            TwoColRow(
                left = ActionSpec(
                    title = if (torchOn) "Flashlight: ON" else "Flashlight: OFF",
                    subtitle = "Toggle torch",
                    accent = torchOn,
                ) { onMobileCommand(MobileCommand.ToggleFlashlight(null)) },
                right = ActionSpec("Battery / Storage", "Read status") {
                    onMobileCommand(MobileCommand.DeviceStatus)
                },
            )
        }
        item {
            TwoColRow(
                left = ActionSpec("Wi-Fi Panel", "Open panel") { onMobileCommand(MobileCommand.OpenPanel("wifi")) },
                right = ActionSpec("Bluetooth", "Open panel") { onMobileCommand(MobileCommand.OpenPanel("bluetooth")) },
            )
        }
        item {
            TwoColRow(
                left = ActionSpec("Hotspot", "Wireless panel") { onMobileCommand(MobileCommand.OpenPanel("hotspot")) },
                right = ActionSpec("5-Min Timer", "AlarmClock intent") {
                    onMobileCommand(MobileCommand.SetTimer(300, "MAi Timer"))
                },
            )
        }

        item { SectionLabel("Clipboard Tools") }
        item {
            TwoColRow(
                left = ActionSpec("Read Clipboard", "Show copied text") {
                    onMobileCommand(MobileCommand.ReadClipboard)
                },
                right = ActionSpec("Summarize Clip", "Send to MAi") {
                    onClipboardSummary(null)
                },
            )
        }
        item {
            TwoColRow(
                left = ActionSpec("Translate → Hindi", "Clipboard") { onClipboardSummary("Hindi") },
                right = ActionSpec("Translate → English", "Clipboard") { onClipboardSummary("English") },
            )
        }

        item {
            SectionLabel(if (pcReachable) "Remote PC Actions (48880 Connected)" else "Remote PC Actions (Link PC in Brain)")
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
                left = ActionSpec("PC: Vol +", "Increase volume") { onRemotePcAction("media", "vol_up", true) },
                right = ActionSpec("PC: Vol −", "Decrease volume") { onRemotePcAction("media", "vol_down", true) },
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
            title = {
                Text(
                    if (action == "lock_pc") "Lock Windows PC?" else "Put Windows PC to sleep?",
                    color = MaiColors.TextPrimary,
                )
            },
            text = {
                Text(
                    "Confirm sending '$action' to your paired PC over port 48880.",
                    color = MaiColors.TextMuted,
                )
            },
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
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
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
