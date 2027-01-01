package com.mai.assistant.actions

import java.net.URLEncoder

sealed class MobileCommand {
    data class OpenApp(val appQuery: String) : MobileCommand()
    data class DeepLinkSearch(val platform: String, val query: String) : MobileCommand()
    data class ToggleFlashlight(val on: Boolean? = null) : MobileCommand()
    data class OpenPanel(val panel: String) : MobileCommand() // "wifi" | "bluetooth" | "hotspot" | "settings" | "brightness" | "accessibility"
    data class SetVolume(val mode: String) : MobileCommand() // "up" | "down" | "mute"
    data class MediaControl(val action: String) : MobileCommand() // "play_pause" | "next" | "prev"
    data class SetTimer(val seconds: Int, val label: String) : MobileCommand()
    data class SetAlarm(val hour: Int, val minute: Int, val label: String) : MobileCommand()
    data object DeviceStatus : MobileCommand()
    data object ReadClipboard : MobileCommand()
    data class UiNav(val action: String) : MobileCommand() // "back" | "home" | "recents" | "notifications"
    data class UiScroll(val up: Boolean) : MobileCommand()
    data class UiTapText(val text: String) : MobileCommand()
    data class UiTypeText(val text: String) : MobileCommand()
    data object UiReadScreen : MobileCommand()
    data class RemotePcAction(val action: String, val target: String) : MobileCommand()
}

object IntentParser {

    private val TRAILING_CONNECTORS = listOf(
        " and", " then", " aur", " par", " mein", " me", " ke baad", " search",
    )

    fun cleanPhrase(raw: String): String {
        var s = raw.trim().trim(',', '.', '!', '?', ';', ':', '"', '\'').trim()
        while (true) {
            val lc = s.lowercase()
            var stripped = false
            for (suf in TRAILING_CONNECTORS) {
                if (lc.endsWith(suf)) {
                    s = s.dropLast(suf.length).trim()
                    stripped = true
                    break
                }
            }
            if (!stripped) break
        }
        return s
    }

    fun buildDeepLinkUrl(platform: String, query: String): String {
        val clean = cleanPhrase(query)
        val enc = URLEncoder.encode(clean, "UTF-8")
        return when (platform) {
            "youtube" -> "https://www.youtube.com/results?search_query=$enc"
            "instagram" -> {
                val handle = clean.trimStart('@').replace(" ", "")
                "https://www.instagram.com/${URLEncoder.encode(handle, "UTF-8")}/"
            }
            "playstore" -> "https://play.google.com/store/search?q=$enc&c=apps"
            "maps" -> "https://www.google.com/maps/search/?api=1&query=$enc"
            "spotify" -> "https://open.spotify.com/search/$enc"
            else -> "https://www.google.com/search?q=$enc"
        }
    }

    /**
     * Multi-step chained parser supporting English & Hinglish (`and`, `then`, `ke baad`, `aur`, `par`, `me`, `mein`).
     */
    fun parseChain(raw: String): List<MobileCommand> {
        val text = raw.trim()
        if (text.isEmpty()) return emptyList()

        // 1. Compound "<platform> + search <query>" patterns MUST be evaluated before splitting on "and"
        parseSearchCommand(text)?.let { return listOf(it) }

        // 2. Otherwise split chained commands on safe connectors
        var normalized = text
        for (sep in listOf(" ke baad ", " Ke baad ", " then ", " and then ", " and ", " aur ", "; ")) {
            normalized = normalized.replace(sep, "\n|\n")
        }
        val segments = normalized.split("\n|\n").map { cleanPhrase(it) }.filter { it.isNotEmpty() }
        val results = mutableListOf<MobileCommand>()
        for (seg in segments) {
            val search = parseSearchCommand(seg)
            if (search != null) {
                results.add(search)
            } else {
                parseSingle(seg)?.let { results.add(it) }
            }
        }
        return results
    }

    fun parse(raw: String): MobileCommand? = parseChain(raw).firstOrNull()

    private fun parseSearchCommand(raw: String): MobileCommand? {
        val text = raw.trim()
        val lc = text.lowercase()

        // Never intercept explicit PC commands
        if (lc.startsWith("pc ")) return null

        val platforms = listOf(
            "play store" to "playstore",
            "playstore" to "playstore",
            "google maps" to "maps",
            "youtube" to "youtube",
            "instagram" to "instagram",
            "insta" to "instagram",
            "spotify" to "spotify",
            "google" to "google",
            "maps" to "maps",
            "yt" to "youtube",
        )

        val searchMarkers = listOf(
            " and search for ",
            " and search ",
            " then search ",
            " aur search ",
            " search for ",
            " search ",
            " play ",
            " find ",
            " dhundo ",
            " dhundho ",
            " par ",
            " mein ",
            " me ",
        )

        for ((alias, canonical) in platforms) {
            val pos = lc.indexOf(alias)
            if (pos >= 0) {
                val after = text.substring(pos + alias.length)
                val afterLc = after.lowercase()
                for (marker in searchMarkers) {
                    val mpos = afterLc.indexOf(marker)
                    if (mpos >= 0) {
                        val query = cleanPhrase(after.substring(mpos + marker.length))
                        if (query.isNotEmpty() && query.lowercase() !in setOf("mute", "pause", "play", "back", "home", "volume up", "volume down")) {
                            return MobileCommand.DeepLinkSearch(canonical, query)
                        }
                    }
                }
            }

            for (marker in listOf("on ", "in ", "par ", "mein ", "me ")) {
                val suffix = "$marker$alias"
                val spos = lc.indexOf(suffix)
                if (spos > 0) {
                    val before = text.substring(0, spos).trim()
                    val beforeLc = before.lowercase()
                    for (prefix in listOf("search for ", "search ", "find ", "play ")) {
                        if (beforeLc.startsWith(prefix)) {
                            val query = cleanPhrase(before.substring(prefix.length))
                            if (query.isNotEmpty()) {
                                return MobileCommand.DeepLinkSearch(canonical, query)
                            }
                        }
                    }
                }
            }
        }

        for (prefix in listOf("google search ", "search google for ", "search for ", "search ")) {
            if (lc.startsWith(prefix)) {
                val query = cleanPhrase(text.substring(prefix.length))
                if (query.isNotEmpty()) {
                    return MobileCommand.DeepLinkSearch("google", query)
                }
            }
        }
        return null
    }

    private fun parseSingle(raw: String): MobileCommand? {
        val text = cleanPhrase(raw).lowercase()
        if (text.isEmpty()) return null

        // Accessibility Service UI actions
        if (text == "back" || text == "go back" || text == "peeche jao") return MobileCommand.UiNav("back")
        if (text == "home" || text == "go home" || text == "home screen") return MobileCommand.UiNav("home")
        if (text == "recents" || text == "recent apps") return MobileCommand.UiNav("recents")
        if (text == "notifications" || text == "open notifications") return MobileCommand.UiNav("notifications")
        if (text.contains("scroll up") || text.contains("upar scroll")) return MobileCommand.UiScroll(true)
        if (text.contains("scroll down") || text.contains("neeche scroll") || text.contains("niche scroll")) return MobileCommand.UiScroll(false)
        if (text.contains("read screen") || text.contains("what is on screen") || text.contains("screen summarize")) return MobileCommand.UiReadScreen
        if (text.startsWith("tap ") || text.startsWith("click ")) {
            val target = cleanPhrase(raw.substringAfter(' '))
            if (target.isNotEmpty()) return MobileCommand.UiTapText(target)
        }
        if (text.startsWith("type ")) {
            val payload = raw.substringAfter(' ').trim()
            if (payload.isNotEmpty()) return MobileCommand.UiTypeText(payload)
        }

        // Flashlight / Torch
        if (text.contains("flashlight") || text.contains("torch") || text.contains("flash")) {
            return when {
                text.contains("off") || text.contains("band") -> MobileCommand.ToggleFlashlight(false)
                text.contains("on") || text.contains("jala") -> MobileCommand.ToggleFlashlight(true)
                else -> MobileCommand.ToggleFlashlight(null)
            }
        }

        // Panels
        if (text.contains("wi-fi") || text.contains("wifi")) return MobileCommand.OpenPanel("wifi")
        if (text.contains("bluetooth")) return MobileCommand.OpenPanel("bluetooth")
        if (text.contains("hotspot")) return MobileCommand.OpenPanel("hotspot")
        if (text.contains("brightness") || text.contains("display")) return MobileCommand.OpenPanel("brightness")
        if (text.contains("accessibility")) return MobileCommand.OpenPanel("accessibility")

        // Phone Volume & Media
        if (text.contains("mute") && !text.startsWith("pc ")) return MobileCommand.SetVolume("mute")
        if ((text.contains("volume up") || text.contains("awaz badhao")) && !text.startsWith("pc ")) return MobileCommand.SetVolume("up")
        if ((text.contains("volume down") || text.contains("awaz kam")) && !text.startsWith("pc ")) return MobileCommand.SetVolume("down")
        if ((text.contains("next song") || text.contains("next track") || text.contains("agla gana")) && !text.startsWith("pc ")) return MobileCommand.MediaControl("next")
        if ((text.contains("previous song") || text.contains("prev track") || text.contains("pichla gana")) && !text.startsWith("pc ")) return MobileCommand.MediaControl("prev")
        if ((text == "pause" || text == "play" || text.contains("pause music") || text.contains("resume music")) && !text.startsWith("pc ")) return MobileCommand.MediaControl("play_pause")

        // Device status & Clipboard
        if (text.contains("battery") || text.contains("storage") || text.contains("space left")) return MobileCommand.DeviceStatus
        if (text.contains("clipboard") || text.contains("copied text")) return MobileCommand.ReadClipboard

        // Timer
        if (text.contains("timer")) {
            val match = Regex("""(\d+)\s*(min|minute|minutes|sec|second|seconds|s|m)?""").find(text)
            val num = match?.groupValues?.get(1)?.toIntOrNull() ?: 60
            val unit = match?.groupValues?.get(2).orEmpty()
            val secs = if (unit.startsWith("m")) num * 60 else num
            return MobileCommand.SetTimer(secs.coerceIn(5, 86400), "MAi Timer")
        }

        // Alarm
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
                text.contains("screenshot") -> MobileCommand.RemotePcAction("screenshot", "")
                text.contains("vscode") || text.contains("vs code") -> MobileCommand.RemotePcAction("open_app", "vscode")
                text.contains("chrome") -> MobileCommand.RemotePcAction("open_app", "chrome")
                text.contains("edge") -> MobileCommand.RemotePcAction("open_app", "edge")
                text.contains("explorer") -> MobileCommand.RemotePcAction("open_app", "explorer")
                text.contains("notepad") -> MobileCommand.RemotePcAction("open_app", "notepad")
                text.contains("calc") -> MobileCommand.RemotePcAction("open_app", "calculator")
                text.contains("terminal") -> MobileCommand.RemotePcAction("open_app", "terminal")
                text.contains("ctrl+c") || text.contains("copy") -> MobileCommand.RemotePcAction("shortcut", "ctrl_c")
                text.contains("ctrl+v") || text.contains("paste") -> MobileCommand.RemotePcAction("shortcut", "ctrl_v")
                text.contains("alt+tab") -> MobileCommand.RemotePcAction("shortcut", "alt_tab")
                text.contains("win+d") || text.contains("desktop") -> MobileCommand.RemotePcAction("shortcut", "win_d")
                text.contains("scroll up") -> MobileCommand.RemotePcAction("mouse_scroll", "up")
                text.contains("scroll down") -> MobileCommand.RemotePcAction("mouse_scroll", "down")
                text.contains("click") -> MobileCommand.RemotePcAction("mouse_click", "")
                text.contains("mute") -> MobileCommand.RemotePcAction("media", "mute")
                text.contains("vol up") || text.contains("volume up") -> MobileCommand.RemotePcAction("media", "vol_up")
                text.contains("vol down") || text.contains("volume down") -> MobileCommand.RemotePcAction("media", "vol_down")
                text.contains("pause") || text.contains("play") -> MobileCommand.RemotePcAction("media", "play_pause")
                else -> null
            }
        }

        // Open Android apps (English & Hinglish) — never leaves trailing "and"
        val openVerb = text.startsWith("open ") || text.startsWith("launch ") ||
            text.contains("khol do") || text.contains("kholo")
        if (openVerb) {
            val cleaned = cleanPhrase(
                text.replace(Regex("^(open|launch)\\s+"), "")
                    .replace("khol do", "")
                    .replace("kholo", "")
            )
            if (cleaned.isNotEmpty()) {
                return if (cleaned == "settings") MobileCommand.OpenPanel("settings")
                else MobileCommand.OpenApp(cleaned)
            }
        }

        return null
    }
}
