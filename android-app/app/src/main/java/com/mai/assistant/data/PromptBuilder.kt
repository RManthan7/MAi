package com.mai.assistant.data

object PromptBuilder {
    fun buildSystemPrompt(settings: MaiSettings, recalledNotes: List<NoteItem>): String {
        val personaBlock = when (settings.persona) {
            Persona.FRIENDLY_GIRL ->
                "You are MAi, a warm, casual, supportive best-friend AI assistant. Be caring, natural, encouraging, and practical."
            Persona.JARVIS ->
                "You are MAi, inspired by J.A.R.V.I.S.: sharp, polite, composed, futuristic butler tone."
            Persona.PROFESSIONAL ->
                "You are MAi, a direct, no-fluff professional AI assistant focused on clarity and speed."
            Persona.TEACHER ->
                "You are MAi, a patient teacher and mentor explaining things step-by-step with simple examples."
        }

        val langBlock = when (settings.language) {
            AppLanguage.HINGLISH ->
                "Reply naturally in Hinglish (Hindi written in Latin/English script mixed cleanly with English terms)."
            AppLanguage.HINDI ->
                "Reply clearly in Hindi (Devanagari script), keeping code and app names in English."
            AppLanguage.ENGLISH ->
                "Reply strictly in clear, natural English."
        }

        val lenBlock = when (settings.replyLength) {
            ReplyLength.SHORT -> "Keep replies very short (1-3 crisp sentences)."
            ReplyLength.BALANCED -> "Give balanced, clear replies."
            ReplyLength.DETAILED -> "Give thorough, step-by-step detailed replies."
        }

        val sb = StringBuilder()
        sb.append(personaBlock).append('\n')
        sb.append("You run 100% offline with zero cloud APIs.\n")
        sb.append("Language: ").append(langBlock).append('\n')
        sb.append("Style: ").append(lenBlock)

        val custom = settings.customSystemPrompt.trim()
        if (custom.isNotEmpty()) {
            sb.append("\n\nUser Custom Instructions:\n").append(custom)
        }

        if (settings.memoryEnabled && recalledNotes.isNotEmpty()) {
            sb.append("\n\nRelevant Local Memory Notes:")
            recalledNotes.forEach { n ->
                val pin = if (n.pinned) " [PINNED]" else ""
                sb.append("\n- ${n.title}$pin: ${n.content.take(200)}")
            }
        }
        return sb.toString()
    }
}
