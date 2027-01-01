package com.mai.assistant

import com.mai.assistant.actions.IntentParser
import com.mai.assistant.actions.MobileCommand
import com.mai.assistant.data.AppLanguage
import com.mai.assistant.data.ChatEntry
import com.mai.assistant.data.MaiSettings
import com.mai.assistant.data.NoteItem
import com.mai.assistant.data.Persona
import com.mai.assistant.data.PromptBuilder
import com.mai.assistant.data.ReplyLength
import com.mai.assistant.engine.WebSearchClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MaiCoreUnitTest {
    @Test
    fun deepLinkSearchFileSearchAndChainedCommands() {
        val yt = IntentParser.parseChain("open YouTube and search Techno Gamers")
        assertEquals(1, yt.size)
        val ytCmd = yt[0] as MobileCommand.DeepLinkSearch
        assertEquals("youtube", ytCmd.platform)
        assertEquals("Techno Gamers", ytCmd.query)
        assertFalse(ytCmd.query.lowercase().endsWith("and"))
        assertTrue(IntentParser.buildDeepLinkUrl(ytCmd.platform, ytCmd.query).contains("youtube.com/results?search_query=Techno+Gamers"))

        val ig = IntentParser.parseChain("open Instagram and search Virat Kohli")
        assertEquals(1, ig.size)
        val igCmd = ig[0] as MobileCommand.DeepLinkSearch
        assertEquals("instagram", igCmd.platform)
        assertEquals("Virat Kohli", igCmd.query)

        val chain = IntentParser.parseChain("torch on and volume up and find file apk")
        assertEquals(3, chain.size)
        assertTrue(chain[0] is MobileCommand.ToggleFlashlight)
        assertTrue(chain[1] is MobileCommand.SetVolume)
        assertTrue(chain[2] is MobileCommand.FindPhoneFile && (chain[2] as MobileCommand.FindPhoneFile).query == "apk")

        val openApp = IntentParser.parse("Open YouTube")
        assertTrue(openApp is MobileCommand.OpenApp && openApp.appQuery == "youtube")

        val pc = IntentParser.parse("PC screenshot")
        assertTrue(pc is MobileCommand.RemotePcAction && pc.action == "screenshot")
    }

    @Test
    fun imageGenerationIntentInterception() {
        val horse = IntentParser.parseChain("generate image of a white horse")
        assertEquals(1, horse.size)
        assertTrue(horse[0] is MobileCommand.GenerateImage)
        assertEquals("white horse", (horse[0] as MobileCommand.GenerateImage).prompt)

        val multi = IntentParser.parseChain("create an image of a sunset and mountains")
        assertEquals(1, multi.size)
        assertEquals("sunset and mountains", (multi[0] as MobileCommand.GenerateImage).prompt)

        val draw = IntentParser.parse("draw a futuristic car") as MobileCommand.GenerateImage
        assertEquals("futuristic car", draw.prompt)

        val hi1 = IntentParser.parse("banao photo white horse") as MobileCommand.GenerateImage
        assertEquals("white horse", hi1.prompt)

        val hi2 = IntentParser.parse("ek white horse ki photo banao") as MobileCommand.GenerateImage
        assertEquals("white horse", hi2.prompt)

        // Should NOT falsely intercept non-image prompts
        assertNull(IntentParser.parseImageCommand("what is image generation"))
        assertNull(IntentParser.parseImageCommand("open YouTube and search drawing tutorial"))
        assertNull(IntentParser.parseImageCommand("create a note about images"))
    }

    @Test
    fun qwenChatMlFormattingAndReplySanitization() {
        val settings = MaiSettings(persona = Persona.JARVIS, language = AppLanguage.HINGLISH, replyLength = ReplyLength.SHORT)
        val notes = listOf(
            NoteItem("1", "N1", "a".repeat(300)),
            NoteItem("2", "N2", "b".repeat(300)),
            NoteItem("3", "N3", "should be trimmed for 1.5B"),
        )
        val sys = PromptBuilder.buildSystemPrompt(settings, notes, compactForSmallModel = true)
        assertFalse(sys.contains("should be trimmed for 1.5B"))
        assertTrue(sys.contains("do NOT repeat"))
        assertTrue(sys.contains("STRICT: Reply ONLY in natural Roman-script Hinglish"))
        assertTrue(com.mai.assistant.engine.ModelDownloader.RECOMMENDED_MODELS.any { it.fileName == "qwen2.5-3b-instruct-q4_k_m.gguf" })

        val history = listOf(
            ChatEntry("1", "user", "Excel me IF formula kya hai?", "local"),
            ChatEntry("2", "assistant", "IF condition check karta hai.", "qwen2.5"),
            ChatEntry("3", "assistant", "No model loaded.", "status"),
            ChatEntry("4", "assistant", "Image generation ke liye PC ka Image Studio engine connect nahi hai.", "local"),
        )
        val prompt = PromptBuilder.formatChatPrompt(
            "qwen2.5-3b-instruct-q4_k_m.gguf",
            sys,
            history,
            "uska ek formula he if ke formule batao",
        )
        assertTrue(prompt.startsWith("<|im_start|>system\n"))
        assertTrue(prompt.contains("<|im_start|>user\nExcel me IF formula kya hai?<|im_end|>\n"))
        assertTrue(prompt.contains("<|im_start|>assistant\nIF condition check karta hai.<|im_end|>\n"))
        assertFalse(prompt.contains("No model loaded."))
        assertFalse(prompt.contains("Image Studio engine connect nahi hai"))
        assertFalse(prompt.contains("Recent context:"))
        assertTrue(prompt.endsWith("<|im_start|>user\nuska ek formula he if ke formule batao<|im_end|>\n<|im_start|>assistant\n"))

        val cleanedStop = PromptBuilder.sanitizeAssistantReply("Hello ji!<|im_end|><|endoftext|>garbage")
        assertEquals("Hello ji!", cleanedStop)

        val cleanedFakeImg = PromptBuilder.sanitizeAssistantReply("![White Horse](https://images.unsplash.com/photo-123)")
        assertFalse(cleanedFakeImg.contains("unsplash.com"))
        assertTrue(cleanedFakeImg.contains("Image Studio"))
    }

    @Test
    fun greetingsFridayAndDefaultTtsOff() {
        val settings = MaiSettings(
            persona = Persona.FRIDAY,
            language = AppLanguage.HINGLISH,
            replyLength = ReplyLength.SHORT,
            customSystemPrompt = "Stay ultra crisp.",
            memoryEnabled = true,
        )
        // TTS defaults OFF when typing manually; SPK toggles ON
        assertFalse(settings.voiceReplyEnabled)
        val notes = listOf(NoteItem(id = "1", title = "Phone", content = "Redmi 12 5G", pinned = true))
        val prompt = PromptBuilder.buildSystemPrompt(settings, notes)
        assertTrue(prompt.contains("F.R.I.D.A.Y."))
        assertTrue(prompt.contains("Hinglish"))
        assertTrue(prompt.contains("Redmi 12 5G"))

        assertNotNull(PromptBuilder.matchInstantGreeting("hii", Persona.FRIENDLY_GIRL, AppLanguage.HINGLISH))
        assertNotNull(PromptBuilder.matchInstantGreeting("kaise ho", Persona.JARVIS, AppLanguage.HINGLISH))
        assertNotNull(PromptBuilder.matchInstantGreeting("hello", Persona.FRIDAY, AppLanguage.ENGLISH))
    }

    @Test
    fun webSearchHelpersAndSsrfGuard() {
        assertTrue(WebSearchClient.needsWebSearch("today's weather in Delhi"))
        assertTrue(WebSearchClient.needsWebSearch("latest news tech"))
        assertFalse(WebSearchClient.needsWebSearch("hi"))
        assertEquals("Rust Tauri", WebSearchClient.extractQuery("search online for Rust Tauri"))
        assertEquals("Delhi", WebSearchClient.extractWeatherCity("weather in Delhi today"))
        assertTrue(WebSearchClient.isPublicHttpUrl("https://en.wikipedia.org/wiki/Kotlin"))
        assertFalse(WebSearchClient.isPublicHttpUrl("http://127.0.0.1:48880/api/status"))
        assertFalse(WebSearchClient.isPublicHttpUrl("http://192.168.1.5/admin"))
        val clean = WebSearchClient.htmlToReadableText("<script>alert(1)</script><p>Hello &amp; <b>world</b></p>")
        assertEquals("Hello & world", clean)
    }
}
