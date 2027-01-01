package com.mai.assistant.actions

sealed class MobileCommand {
    data class OpenApp(val appQuery: String) : MobileCommand()
    data class ToggleFlashlight(val on: Boolean? = null) : MobileCommand()
    data class OpenPanel(val panel: String) : MobileCommand() // "wifi" | "bluetooth" | "hotspot" | "settings"
    data class SetTimer(val seconds: Int, val label: String) : MobileCommand()
    data class SetAlarm(val hour: Int, val minute: Int, val label: String) : MobileCommand()
    data object DeviceStatus : MobileCommand()
    data object ReadClipboard : MobileCommand()
    data class RemotePcAction(val action: String, val target: String) : MobileCommand()
}

object IntentParser {
    fun parse(raw: String): MobileCommand? {
        val text = raw.trim().lowercase()
        if (text.isEmpty()) return null

        // Flashlight / Torch
        if (text.contains("flashlight") || text.contains("torch") || text.contains("flash")) {
            return when {
                text.contains("off") || text.contains("band") -> MobileCommand.ToggleFlashlight(false)
                text.contains("on") || text.contains("jala") -> MobileCommand.ToggleFlashlight(true)
                else -> MobileCommand.ToggleFlashlight(null)
            }
        }

        // Settings panels
        if (text.contains("wi-fi") || text.contains("wifi")) return MobileCommand.OpenPanel("wifi")
        if (text.contains("bluetooth")) return MobileCommand.OpenPanel("bluetooth")
        if (text.contains("hotspot")) return MobileCommand.OpenPanel("hotspot")

        // Device status
        if (text.contains("battery") || text.contains("storage") || text.contains("space left")) {
            return MobileCommand.DeviceStatus
        }

        // Clipboard
        if (text.contains("clipboard") || text.contains("copied text")) {
            return MobileCommand.ReadClipboard
        }

        // Timer: e.g. "set timer 5 minutes" or "timer 30 seconds"
        if (text.contains("timer")) {
            val match = Regex("""(\d+)\s*(min|minute|minutes|sec|second|seconds|s|m)?""").find(text)
            val num = match?.groupValues?.get(1)?.toIntOrNull() ?: 60
            val unit = match?.groupValues?.get(2).orEmpty()
            val secs = if (unit.startsWith("m")) num * 60 else num
            return MobileCommand.SetTimer(secs.coerceIn(5, 86400), "MAi Timer")
        }

        // Alarm: e.g. "set alarm 7:30"
        if (text.contains("alarm")) {
            val match = Regex("""(\d{1,2})[:.](\d{2})""").find(text)
            if (match != null) {
                val h = match.groupValues[1].toIntOrNull()?.coerceIn(0, 23) ?: 7
                val m = match.groupValues[2].toIntOrNull()?.coerceIn(0, 59) ?: 0
                return MobileCommand.SetAlarm(h, m, "MAi Alarm")
            }
        }

        // Remote PC actions prefixed with "pc "
        if (text.startsWith("pc ") || text.contains(" on pc")) {
            return when {
                text.contains("vscode") || text.contains("vs code") -> MobileCommand.RemotePcAction("open_app", "vscode")
                text.contains("chrome") -> MobileCommand.RemotePcAction("open_app", "chrome")
                text.contains("explorer") -> MobileCommand.RemotePcAction("open_app", "explorer")
                text.contains("notepad") -> MobileCommand.RemotePcAction("open_app", "notepad")
                text.contains("calc") -> MobileCommand.RemotePcAction("open_app", "calculator")
                text.contains("mute") -> MobileCommand.RemotePcAction("media", "mute")
                text.contains("vol up") || text.contains("volume up") -> MobileCommand.RemotePcAction("media", "vol_up")
                text.contains("vol down") || text.contains("volume down") -> MobileCommand.RemotePcAction("media", "vol_down")
                text.contains("pause") || text.contains("play") -> MobileCommand.RemotePcAction("media", "play_pause")
                else -> null
            }
        }

        // Open Android apps (English & Hinglish)
        val openVerb = text.startsWith("open ") || text.startsWith("launch ") ||
            text.contains("khol do") || text.contains("kholo")
        if (openVerb) {
            val cleaned = text
                .replace(Regex("^(open|launch)\\s+"), "")
                .replace("khol do", "")
                .replace("kholo", "")
                .trim()
            if (cleaned.isNotEmpty()) {
                return if (cleaned == "settings") MobileCommand.OpenPanel("settings")
                else MobileCommand.OpenApp(cleaned)
            }
        }

        return null
    }
}
