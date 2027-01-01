package com.mai.assistant

import com.mai.assistant.actions.IntentParser
import com.mai.assistant.actions.MobileCommand
import com.mai.assistant.data.AppLanguage
import com.mai.assistant.data.MaiSettings
import com.mai.assistant.data.NoteItem
import com.mai.assistant.data.Persona
import com.mai.assistant.data.PromptBuilder
import com.mai.assistant.data.ReplyLength
import com.mai.assistant.engine.WebSearchClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
