package com.mai.assistant.data

object PromptBuilder {
    private val STOP_MARKERS = listOf("<|im_end|>", "<|endoftext|>", "<|im_start|>", "<|eot_id|>")
    private val FAKE_IMAGE_MD = Regex("""!\[[^\]]*]\((https?://[^)\s]+)\)""", RegexOption.IGNORE_CASE)

    fun buildSystemPrompt(
        settings: MaiSettings,
        recalledNotes: List<NoteItem>,
        compactForSmallModel: Boolean = false,
    ): String {
        val personaBlock = when (settings.persona) {
            Persona.FRIENDLY_GIRL ->
                "You are MAi, a warm, helpful best-friend AI assistant."
            Persona.JARVIS ->
                "You are MAi, a sharp, polite J.A.R.V.I.S.-style AI assistant."
            Persona.FRIDAY ->
                "You are MAi, a crisp, tactical F.R.I.D.A.Y.-style AI co-pilot."
            Persona.PROFESSIONAL ->
                "You are MAi, a direct, clear professional AI assistant."
            Persona.TEACHER ->
                "You are MAi, a patient teacher who explains clearly step-by-step."
        }

        val langBlock = when (settings.language) {
            AppLanguage.HINGLISH ->
                "STRICT: Reply ONLY in natural Roman-script Hinglish (Hindi in English letters mixed with English terms, e.g., 'Excel me IF formula condition check karta hai'). Never reply in pure English for normal Q&A."
            AppLanguage.HINDI ->
                "STRICT: Reply ONLY in clear Hindi (Devanagari script); keep code/formulas in English."
            AppLanguage.ENGLISH ->
                "STRICT: Reply ONLY in clear, natural English."
        }

        val lenBlock = when (settings.replyLength) {
            ReplyLength.SHORT -> "Keep replies short (1-3 sentences)."
            ReplyLength.BALANCED -> "Give concise, clear replies."
            ReplyLength.DETAILED -> "Give thorough, step-by-step replies."
        }

        val sb = StringBuilder()
        sb.append(personaBlock).append('\n')
        sb.append("Stay strictly in persona (${settings.persona.label}). Run offline. Answer only the latest user question directly and do NOT repeat previous answers. Never output fake image URLs or markdown image links.\n")
        sb.append(langBlock).append('\n')
        sb.append("Style: ").append(lenBlock)

        val custom = settings.customSystemPrompt.trim()
        if (custom.isNotEmpty()) {
            val capped = if (compactForSmallModel) custom.take(240) else custom
            sb.append("\nInstructions: ").append(capped)
        }

        if (settings.memoryEnabled && recalledNotes.isNotEmpty()) {
            val notes = if (compactForSmallModel) recalledNotes.take(2) else recalledNotes
            val maxChars = if (compactForSmallModel) 120 else 200
            sb.append("\nNotes:")
            notes.forEach { n ->
                val pin = if (n.pinned) " [PINNED]" else ""
                sb.append("\n- ${n.title}$pin: ${n.content.take(maxChars)}")
            }
        }
        return sb.toString()
    }

    private fun stripSpecialTokens(text: String): String {
        var out = text
        for (marker in STOP_MARKERS) {
            out = out.replace(marker, "")
        }
        return out.replace("<|begin_of_text|>", "")
            .replace("<|start_header_id|>", "")
            .replace("<|end_header_id|>", "")
            .trim()
    }

    /**
     * Builds a proper multi-turn prompt so small models like Qwen2.5-1.5B/3B-Instruct never confuse
     * previous assistant replies or system/error alerts with the current user turn.
     */
    fun formatChatPrompt(
        modelNameOrPath: String,
        systemPrompt: String,
        history: List<ChatEntry>,
        userMessage: String,
        maxHistoryMessages: Int = 4,
    ): String {
        val lower = modelNameOrPath.lowercase()
        val isLlama3 = lower.contains("llama-3") || lower.contains("llama3")
        val cleanSystem = stripSpecialTokens(systemPrompt)
        val cleanUser = stripSpecialTokens(userMessage)
        val filteredHistory = history
            .filter {
                (it.role == "user" || it.role == "assistant") &&
                    it.source !in setOf("status", "stopped", "image-studio", "action") &&
                    !it.content.contains("Image Studio engine connect nahi hai") &&
                    it.content.isNotBlank()
            }
            .takeLast(maxHistoryMessages)

        val sb = StringBuilder()
        if (isLlama3) {
            sb.append("<|begin_of_text|><|start_header_id|>system<|end_header_id|>\n\n")
                .append(cleanSystem)
                .append("<|eot_id|>")
            for (h in filteredHistory) {
                val role = if (h.role == "user") "user" else "assistant"
                val content = stripSpecialTokens(h.content).take(320)
                if (content.isNotEmpty()) {
                    sb.append("<|start_header_id|>").append(role).append("<|end_header_id|>\n\n")
                        .append(content)
                        .append("<|eot_id|>")
                }
            }
            sb.append("<|start_header_id|>user<|end_header_id|>\n\n")
                .append(cleanUser)
                .append("<|eot_id|><|start_header_id|>assistant<|end_header_id|>\n\n")
        } else {
            // Exact Qwen2.5 ChatML template
            sb.append("<|im_start|>system\n")
                .append(cleanSystem)
                .append("<|im_end|>\n")
            for (h in filteredHistory) {
                val role = if (h.role == "user") "user" else "assistant"
                val content = stripSpecialTokens(h.content).take(320)
                if (content.isNotEmpty()) {
                    sb.append("<|im_start|>").append(role).append('\n')
                        .append(content)
                        .append("<|im_end|>\n")
                }
            }
            sb.append("<|im_start|>user\n")
                .append(cleanUser)
                .append("<|im_end|>\n<|im_start|>assistant\n")
        }
        return sb.toString()
    }

    /** Removes any leaked stop markers or hallucinated external markdown image URLs. */
    fun sanitizeAssistantReply(raw: String): String {
        var out = raw
        for (marker in STOP_MARKERS) {
            val idx = out.indexOf(marker)
            if (idx >= 0) out = out.substring(0, idx)
        }
        if (FAKE_IMAGE_MD.containsMatchIn(out)) {
            out = FAKE_IMAGE_MD.replace(out, "").trim()
            if (out.isEmpty()) {
                out = "Image generation ke liye PC ka Image Studio engine connect nahi hai. Actions → Image Studio mein jaakar check karo."
            }
        }
        return out.trim()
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
