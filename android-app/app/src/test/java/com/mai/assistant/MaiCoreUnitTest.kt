package com.mai.assistant

import com.mai.assistant.actions.IntentParser
import com.mai.assistant.actions.MobileCommand
import com.mai.assistant.data.AppLanguage
import com.mai.assistant.data.MaiSettings
import com.mai.assistant.data.NoteItem
import com.mai.assistant.data.Persona
import com.mai.assistant.data.PromptBuilder
import com.mai.assistant.data.ReplyLength
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MaiCoreUnitTest {
    @Test
    fun intentParserMatchesAppsTorchAndPcPrefix() {
        val yt = IntentParser.parse("Open YouTube")
        assertTrue(yt is MobileCommand.OpenApp && yt.appQuery == "youtube")

        val torch = IntentParser.parse("torch on")
        assertTrue(torch is MobileCommand.ToggleFlashlight && torch.on == true)

        val wifi = IntentParser.parse("open wi-fi")
        assertTrue(wifi is MobileCommand.OpenPanel && wifi.panel == "wifi")

        val timer = IntentParser.parse("set timer 5 minutes")
        assertTrue(timer is MobileCommand.SetTimer && timer.seconds == 300)

        val pc = IntentParser.parse("PC chrome khol do")
        assertTrue(pc is MobileCommand.RemotePcAction && pc.action == "open_app" && pc.target == "chrome")
    }

    @Test
    fun promptBuilderIncludesPersonaLanguageAndNotes() {
        val settings = MaiSettings(
            persona = Persona.JARVIS,
            language = AppLanguage.HINGLISH,
            replyLength = ReplyLength.SHORT,
            customSystemPrompt = "Stay ultra crisp.",
            memoryEnabled = true,
        )
        val notes = listOf(NoteItem(id = "1", title = "Phone", content = "Redmi 12 5G", pinned = true))
        val prompt = PromptBuilder.buildSystemPrompt(settings, notes)
        assertTrue(prompt.contains("J.A.R.V.I.S."))
        assertTrue(prompt.contains("Hinglish"))
        assertTrue(prompt.contains("Stay ultra crisp."))
        assertTrue(prompt.contains("Redmi 12 5G"))
        assertEquals("short", settings.replyLength.key)
    }
}
