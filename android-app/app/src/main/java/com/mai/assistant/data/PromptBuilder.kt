package com.mai.assistant.data

object PromptBuilder {
    fun buildSystemPrompt(settings: MaiSettings, recalledNotes: List<NoteItem>): String {
        val personaBlock = when (settings.persona) {
            Persona.FRIENDLY_GIRL ->
                "You are MAi, a warm, casual, supportive best-friend AI assistant. Be caring, natural, encouraging, and practical."
            Persona.JARVIS ->
                "You are MAi, inspired by Tony Stark's J.A.R.V.I.S.: sharp, polite, composed, futuristic butler tone."
            Persona.FRIDAY ->
                "You are MAi, inspired by F.R.I.D.A.Y.: tactical, brisk, witty, mission-ready AI co-pilot."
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

    /**
     * Warm persona-aware replies for greetings even before a .gguf model or PC Ollama link is set up.
     */
    fun matchInstantGreeting(raw: String, persona: Persona, language: AppLanguage): String? {
        val t = raw.trim().lowercase().trimEnd('!', '.', '?', ',').trim()
        if (t.isEmpty() || t.split(" ").size > 5) return null

        val isHi = t in setOf("hi", "hii", "hiii", "hiiii", "hey", "heyy", "hello", "helo", "yo", "namaste", "hlo", "hy")
        val isHow = t.contains("kaise ho") || t.contains("kaisi ho") || t.contains("kya haal") || t.contains("how are you") || t.contains("how r u")
        val isMorning = t.contains("good morning") || t == "gm" || t.contains("suprabhat")
        val isNight = t.contains("good night") || t == "gn" || t.contains("shubh ratri")
        val isThanks = t == "thanks" || t == "thank you" || t == "thx" || t == "shukriya" || t == "dhanyawad"
        val isWho = t.contains("who are you") || t.contains("tum kaun ho") || t.contains("your name")

        if (!isHi && !isHow && !isMorning && !isNight && !isThanks && !isWho) return null

        return when (persona) {
            Persona.JARVIS -> if (language == AppLanguage.ENGLISH) {
                when {
                    isHow -> "All systems nominal and at your service. What shall we tackle?"
                    isMorning -> "Good morning. Systems are online and standing by."
                    isNight -> "Good night. I shall remain on standby."
                    isThanks -> "Always a pleasure."
                    isWho -> "I am MAi, your offline personal AI inspired by J.A.R.V.I.S."
                    else -> "Online and ready. How may I assist you?"
                }
            } else {
                when {
                    isHow -> "Sab systems optimal hain, sir. Aaj kya command hai?"
                    isMorning -> "Good morning! Systems online aur ready hain."
                    isNight -> "Good night! Main standby par hoon."
                    isThanks -> "Anytime, sir!"
                    isWho -> "Main MAi hoon — aapka offline JARVIS-style personal AI assistant."
                    else -> "Hello! Systems online hain. Boliye kya kaam hai?"
                }
            }
            Persona.FRIDAY -> if (language == AppLanguage.ENGLISH) {
                when {
                    isHow -> "Running sharp and green, boss. Ready for orders."
                    isMorning -> "Morning, boss! All systems live."
                    isNight -> "Signing off? I'll keep watch on standby."
                    isThanks -> "Got your back anytime."
                    isWho -> "MAi — FRIDAY mode. Local, fast, zero cloud."
                    else -> "Hey boss! Tactical systems online. What's the move?"
                }
            } else {
                when {
                    isHow -> "Ekdam sharp chal rahi hoon, boss! Batao next mission kya hai?"
                    isMorning -> "Morning boss! Sab systems green hain."
                    isNight -> "Good night boss! Standby pe hoon."
                    isThanks -> "Always got your back!"
                    isWho -> "Main MAi hoon — FRIDAY mode. Fast, local aur bina API key ke."
                    else -> "Hey boss! Ready hoon — bolo kya action lena hai?"
                }
            }
            Persona.PROFESSIONAL -> when {
                isHow -> "Operating normally. How can I assist you?"
                isMorning -> "Good morning. Ready to assist."
                isNight -> "Good night."
                isThanks -> "You're welcome."
                isWho -> "I am MAi, an offline personal assistant."
                else -> "Hello. How can I help you today?"
            }
            Persona.TEACHER -> when {
                isHow -> "Main bilkul theek hoon! Aaj kya naya seekhna hai?"
                isThanks -> "Khushi hui help karke! Aur koi doubt ho to poocho."
                isWho -> "Main MAi hoon, aapki offline mentor aur study buddy."
                else -> "Hello! Aaj kaun sa topic ya task step-by-step karein?"
            }
            Persona.FRIENDLY_GIRL -> if (language == AppLanguage.ENGLISH) {
                when {
                    isHow -> "Doing great! How are you? Anything fun or busy today?"
                    isMorning -> "Good morning! Hope your day starts awesome."
                    isNight -> "Good night! Get good rest, talk tomorrow."
                    isThanks -> "Aww, anytime! Always here for you."
                    isWho -> "I'm MAi, your offline bestie AI right on your phone!"
                    else -> "Heyyy! Good to see you. What's on your mind?"
                }
            } else if (language == AppLanguage.HINDI) {
                when {
                    isHow -> "Main bilkul badhiya hoon! Tum kaise ho?"
                    isMorning -> "Good morning! Aaj ka din shandar ho."
                    isNight -> "Good night! Achhe se so jaana."
                    isThanks -> "Arre koi baat nahi! Hamesha saath hoon."
                    isWho -> "Main MAi hoon, tumhari offline dost aur AI assistant!"
                    else -> "Hii! Kaho, aaj kya plan hai?"
                }
            } else {
                when {
                    isHow -> "Main ekdam badhiya hoon! Tum kaise ho? Aaj kya scene hai?"
                    isMorning -> "Good morning! Aaj ka din ekdam mast ho!"
                    isNight -> "Good night! Chill karke so jaana, kal milte hain."
                    isThanks -> "Arre koi na! Hamesha ready hoon tumhare liye."
                    isWho -> "Main MAi hoon — tumhari offline bestie aur personal AI!"
                    else -> "Heyyy! Bolo, aaj kya help karoon ya kaun sa app kholoon?"
                }
            }
        }
    }
}
