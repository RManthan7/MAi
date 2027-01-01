package com.mai.assistant.actions

import java.net.URLEncoder

sealed class MobileCommand {
    data class OpenApp(val appQuery: String) : MobileCommand()
    data class DeepLinkSearch(val platform: String, val query: String) : MobileCommand()
    data class ToggleFlashlight(val on: Boolean? = null) : MobileCommand()
    data class OpenPanel(val panel: String) : MobileCommand() // "wifi" | "bluetooth" | "hotspot" | "settings" | "brightness"
    data class SetVolume(val mode: String) : MobileCommand() // "up" | "down" | "mute"
    data class MediaControl(val action: String) : MobileCommand() // "play_pause" | "next" | "prev"
    data class SetTimer(val seconds: Int, val label: String) : MobileCommand()
    data class SetAlarm(val hour: Int, val minute: Int, val label: String) : MobileCommand()
    data class FindPhoneFile(val query: String) : MobileCommand()
    data class GenerateImage(val prompt: String) : MobileCommand()
    data object DeviceStatus : MobileCommand()
    data object ReadClipboard : MobileCommand()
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
     * Intercepts image-generation intents (English & Hinglish) before the text LLM so small local
     * models never hallucinate fake Unsplash/stock markdown image links.
     */
    fun parseImageCommand(raw: String): MobileCommand.GenerateImage? {
        val text = raw.trim()
        val lc = text.lowercase()
        if (lc.isEmpty()) return null

        // Avoid hijacking informational questions or YouTube/Google searches
        if (lc.startsWith("what is ") || lc.startsWith("how to ") || lc.startsWith("explain ") ||
            lc.startsWith("open ") || lc.contains("youtube") || lc.contains("google") || lc.contains("instagram")
        ) {
            return null
        }

        // English: "generate (an) image/picture/photo/pic/art/wallpaper (of/showing/for) <prompt>"
        val enNounMatch = Regex(
            """^(?:please\s+|pls\s+|can you\s+|could you\s+)?(?:generate|create|make|render|produce)\s+(?:me\s+)?(?:an?\s+)?(?:image|picture|photo|pic|art|artwork|wallpaper|illustration)\s*(?:of|showing|for|with|:)?\s*(.*)$""",
            RegexOption.IGNORE_CASE,
        ).find(text)
        if (enNounMatch != null) {
            val prompt = cleanPhrase(enNounMatch.groupValues[1])
                .replace(Regex("^(?:a|an|the)\\s+", RegexOption.IGNORE_CASE), "")
                .trim()
            if (prompt.isNotEmpty() && !prompt.lowercase().startsWith("about ")) {
                return MobileCommand.GenerateImage(prompt)
            }
        }

        // English: "draw/paint/sketch (me) (a/an) <prompt>"
        val drawMatch = Regex(
            """^(?:please\s+|pls\s+)?(?:draw|paint|sketch)\s+(?:me\s+)?(?:an?\s+|the\s+)?(.+)$""",
            RegexOption.IGNORE_CASE,
        ).find(text)
        if (drawMatch != null) {
            val prompt = cleanPhrase(drawMatch.groupValues[1])
            val pLc = prompt.lowercase()
            if (prompt.isNotEmpty() && pLc !in setOf("a conclusion", "conclusion", "attention", "a blank", "blank")) {
                return MobileCommand.GenerateImage(prompt)
            }
        }

        // Hinglish prefix: "banao (ek) photo/image/pic/tasveer (of/ki/ka/ke) <prompt>"
        // or "(ek) photo/image banao <prompt>" / "image generate karo <prompt>"
        val hiPrefix = Regex(
            """^(?:banao|banado|bna do|generate\s+karo)\s+(?:ek\s+)?(?:photo|image|pic|tasveer|wallpaper)\s*(?:of|ki|ka|ke|:)?\s*(.+)$""",
            RegexOption.IGNORE_CASE,
        ).find(text)
            ?: Regex(
                """^(?:ek\s+)?(?:photo|image|pic|tasveer|wallpaper)\s+(?:banao|banado|bna do|generate\s+karo)\s*(?:of|ki|ka|ke|:)?\s*(.+)$""",
                RegexOption.IGNORE_CASE,
            ).find(text)
        if (hiPrefix != null) {
            val prompt = cleanPhrase(hiPrefix.groupValues[1])
                .replace(Regex("^(?:a|an|the|ek)\\s+", RegexOption.IGNORE_CASE), "")
                .trim()
            if (prompt.isNotEmpty()) {
                return MobileCommand.GenerateImage(prompt)
            }
        }

        // Hinglish suffix: "(ek) <prompt> ki/ka/ke photo/image/pic/tasveer banao"
        val hiSuffix = Regex(
            """^(?:ek\s+)?(.+?)\s+(?:ki|ka|ke)\s+(?:ek\s+)?(?:photo|image|pic|tasveer|wallpaper)\s+(?:banao|banado|bna do|generate\s+karo)\s*$""",
            RegexOption.IGNORE_CASE,
        ).find(text)
            ?: Regex(
                """^(?:ek\s+)?(.+?)\s+(?:photo|image|pic|tasveer|wallpaper)\s+(?:banao|banado|bna do|generate\s+karo)\s*$""",
                RegexOption.IGNORE_CASE,
            ).find(text)
        if (hiSuffix != null) {
            val prompt = cleanPhrase(hiSuffix.groupValues[1])
                .replace(Regex("^(?:a|an|the|ek)\\s+", RegexOption.IGNORE_CASE), "")
                .trim()
            if (prompt.isNotEmpty()) {
                return MobileCommand.GenerateImage(prompt)
            }
        }

        return null
    }

    /**
     * Multi-step chained parser supporting English & Hinglish (`and`, `then`, `ke baad`, `aur`, `par`, `me`, `mein`).
     */
    fun parseChain(raw: String): List<MobileCommand> {
        val text = raw.trim()
        if (text.isEmpty()) return emptyList()

        // 0. Intercept image-generation intents first so prompts with "and" stay intact and never hit the text LLM
        parseImageCommand(text)?.let { return listOf(it) }

        // 1. Compound "<platform> + search <query>" patterns evaluated before splitting on "and"
        parseSearchCommand(text)?.let { return listOf(it) }

        // 2. Otherwise split chained commands on safe connectors
        var normalized = text
        for (sep in listOf(" ke baad ", " Ke baad ", " then ", " and then ", " and ", " aur ", "; ")) {
            normalized = normalized.replace(sep, "\n|\n")
        }
        val segments = normalized.split("\n|\n").map { cleanPhrase(it) }.filter { it.isNotEmpty() }
        val results = mutableListOf<MobileCommand>()
        for (seg in segments) {
            val img = parseImageCommand(seg)
            if (img != null) {
                results.add(img)
                continue
            }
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
        if (lc.startsWith("pc ") || lc.startsWith("find file") || lc.startsWith("search file") || lc.startsWith("search phone")) {
            return null
        }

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
            " and search for ", " and search ", " then search ", " aur search ",
            " search for ", " search ", " play ", " find ", " dhundo ", " dhundho ",
            " par ", " mein ", " me ",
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
                        if (query.isNotEmpty() && query.lowercase() !in setOf("mute", "pause", "play", "volume up", "volume down")) {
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
        return null
    }

    private fun parseSingle(raw: String): MobileCommand? {
        val text = cleanPhrase(raw).lowercase()
        if (text.isEmpty()) return null

        // Smart Phone & PC file search
        for (p in listOf("search pc files ", "find pc file ", "pc file ")) {
            if (text.startsWith(p)) {
                val q = cleanPhrase(raw.substring(p.length))
                return MobileCommand.RemotePcAction("search_files", q)
            }
        }
        for (p in listOf("find file ", "search file ", "search phone for ", "search phone ", "find on phone ")) {
            if (text.startsWith(p)) {
                val q = cleanPhrase(raw.substring(p.length))
                return MobileCommand.FindPhoneFile(q)
            }
        }
        if (text == "find files" || text == "search files" || text == "show apks") {
            val q = if (text.contains("apk")) "apk" else ""
            return MobileCommand.FindPhoneFile(q)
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
