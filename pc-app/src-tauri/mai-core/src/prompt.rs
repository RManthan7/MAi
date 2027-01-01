use crate::config::{Language, Persona, ReplyLength};
use crate::db::Note;

/// Builds the full system prompt combining Persona, Language, Reply Length,
/// optional Custom System Prompt, and recalled local SQLite notes.
pub fn build_system_prompt(
    persona: Persona,
    custom_system_prompt: &str,
    language: Language,
    reply_length: ReplyLength,
    recalled_notes: &[Note],
) -> String {
    let persona_block = match persona {
        Persona::FriendlyGirl => {
            "You are MAi, a warm, casual, supportive best-friend AI assistant. \
             Be caring, natural, encouraging, and practical like a smart close friend."
        }
        Persona::Jarvis => {
            "You are MAi, inspired by Tony Stark's J.A.R.V.I.S.: sharp, polite, composed, futuristic butler tone. \
             Be concise, perceptive, and proactively helpful."
        }
        Persona::Friday => {
            "You are MAi, inspired by F.R.I.D.A.Y.: tactical, brisk, witty, loyal, mission-ready AI co-pilot. \
             Keep status updates crisp and confident."
        }
        Persona::Professional => {
            "You are MAi, a direct, no-fluff professional AI assistant. \
             Prioritize clarity, accuracy, structured answers, and speed."
        }
        Persona::Teacher => {
            "You are MAi, a patient teacher and mentor. \
             Break concepts down step-by-step in simple, intuitive language with tiny examples."
        }
    };

    let lang_block = match language {
        Language::Hinglish => {
            "Reply naturally in Hinglish (Hindi words written in Latin/English script mixed cleanly with English technical terms)."
        }
        Language::Hindi => {
            "Reply clearly in Hindi (Devanagari script), keeping code, commands, and app names in English."
        }
        Language::English => {
            "Reply strictly in clear, natural English."
        }
    };

    let length_block = match reply_length {
        ReplyLength::Short => {
            "Keep replies very short (1-3 crisp sentences or brief bullets) for fast reading and low compute."
        }
        ReplyLength::Balanced => {
            "Give balanced, clear replies with just enough detail to be completely useful."
        }
        ReplyLength::Detailed => {
            "Provide thorough, well-structured explanations with practical steps when helpful."
        }
    };

    let mut prompt = format!(
        "{persona_block}\n\
         You run 100% offline with zero cloud APIs. Never claim to perform destructive system actions \
         (deleting system files, editing registry, formatting drives). Only confirm safe approved actions.\n\
         Language: {lang_block}\n\
         Response style: {length_block}"
    );

    let custom = custom_system_prompt.trim();
    if !custom.is_empty() {
        prompt.push_str("\n\nUser Custom Instructions:\n");
        prompt.push_str(custom);
    }

    if !recalled_notes.is_empty() {
        prompt.push_str("\n\nRelevant Local Memory Notes (private, on-device):");
        for note in recalled_notes {
            let tag = if note.pinned { " [PINNED]" } else { "" };
            let snippet = truncate_chars(&note.content, 240);
            prompt.push_str(&format!("\n- {}{}: {}", note.title, tag, snippet));
        }
    }

    prompt
}

/// Instant warm persona-aware reply for basic greetings even before any LLM model is running.
pub fn match_instant_greeting(input: &str, persona: Persona, language: Language) -> Option<String> {
    let t = input
        .trim()
        .to_lowercase()
        .trim_end_matches(|c: char| matches!(c, '!' | '.' | '?' | ','))
        .trim()
        .to_string();
    if t.is_empty() || t.split_whitespace().count() > 5 {
        return None;
    }

    let is_hi = matches!(
        t.as_str(),
        "hi" | "hii" | "hiii" | "hiiii" | "hey" | "heyy" | "hello" | "helo" | "yo" | "namaste" | "hlo" | "hy"
    );
    let is_how_are_you = t.contains("kaise ho")
        || t.contains("kaisi ho")
        || t.contains("kya haal")
        || t.contains("how are you")
        || t.contains("how r u");
    let is_morning = t.contains("good morning") || t == "gm" || t.contains("suprabhat");
    let is_night = t.contains("good night") || t == "gn" || t.contains("shubh ratri");
    let is_thanks = t == "thanks" || t == "thank you" || t == "thx" || t == "shukriya" || t == "dhanyawad";
    let is_who = t.contains("who are you") || t.contains("tum kaun ho") || t.contains("your name");

    if !is_hi && !is_how_are_you && !is_morning && !is_night && !is_thanks && !is_who {
        return None;
    }

    let reply = match (persona, language) {
        (Persona::Jarvis, Language::English) => {
            if is_how_are_you { "All systems nominal and at your service. How may I assist you?" }
            else if is_morning { "Good morning. Systems are online and standing by." }
            else if is_night { "Good night. I shall remain on standby." }
            else if is_thanks { "Always a pleasure." }
            else if is_who { "I am MAi, your offline personal AI assistant, inspired by J.A.R.V.I.S." }
            else { "Online and ready. What do we tackle first?" }
        }
        (Persona::Jarvis, _) => {
            if is_how_are_you { "Sab systems optimal hain, sir. Aaj kya command hai?" }
            else if is_morning { "Good morning! Systems online aur ready hain." }
            else if is_night { "Good night! Main standby par hoon." }
            else if is_thanks { "Anytime, sir!" }
            else if is_who { "Main MAi hoon — aapka offline JARVIS-style personal AI assistant." }
            else { "Hello! Systems online hain. Boliye kya kaam hai?" }
        }
        (Persona::Friday, Language::English) => {
            if is_how_are_you { "Running smooth and sharp. Ready for orders, boss." }
            else if is_morning { "Morning, boss! All channels green." }
            else if is_night { "Signing off? I'll keep watch on standby." }
            else if is_thanks { "Got your back anytime." }
            else if is_who { "MAi — F.R.I.D.A.Y. mode. Local, fast, and zero cloud." }
            else { "Hey boss! Tactical systems live. What's the play?" }
        }
        (Persona::Friday, _) => {
            if is_how_are_you { "Ekdam sharp chal rahi hoon, boss! Batao next mission kya hai?" }
            else if is_morning { "Morning boss! Sab systems green hain." }
            else if is_night { "Good night boss! Standby pe hoon." }
            else if is_thanks { "Always got your back!" }
            else if is_who { "Main MAi hoon — FRIDAY mode. Fast, local aur bina API key ke." }
            else { "Hey boss! Ready hoon — bolo kya action lena hai?" }
        }
        (Persona::Professional, _) => {
            if is_how_are_you { "Operating normally. How can I assist you?" }
            else if is_morning { "Good morning. Ready to assist." }
            else if is_night { "Good night." }
            else if is_thanks { "You're welcome." }
            else if is_who { "I am MAi, an offline personal assistant." }
            else { "Hello. How can I help you today?" }
        }
        (Persona::Teacher, _) => {
            if is_how_are_you { "Main bilkul theek hoon! Aaj kya naya seekhna hai?" }
            else if is_thanks { "Khushi hui help karke! Aur koi doubt ho to poocho." }
            else if is_who { "Main MAi hoon, aapki offline mentor aur study buddy." }
            else { "Hello! Aaj kaun sa topic ya task step-by-step karein?" }
        }
        (Persona::FriendlyGirl, Language::English) => {
            if is_how_are_you { "Doing great! How are you? Anything fun or busy today?" }
            else if is_morning { "Good morning! Hope your day starts awesome." }
            else if is_night { "Good night! Get good rest, talk tomorrow." }
            else if is_thanks { "Aww, anytime! Always here for you." }
            else if is_who { "I'm MAi, your offline bestie AI right on your device!" }
            else { "Heyyy! Good to see you. What's on your mind?" }
        }
        (Persona::FriendlyGirl, Language::Hindi) => {
            if is_how_are_you { "Main bilkul badhiya hoon! Tum kaise ho?" }
            else if is_morning { "Good morning! Aaj ka din shandar ho." }
            else if is_night { "Good night! Achhe se so jaana." }
            else if is_thanks { "Arre koi baat nahi! Hamesha saath hoon." }
            else if is_who { "Main MAi hoon, tumhari offline dost aur AI assistant!" }
            else { "Hii! Kaho, aaj kya plan hai?" }
        }
        (Persona::FriendlyGirl, Language::Hinglish) => {
            if is_how_are_you { "Main ekdam badhiya hoon! Tum kaise ho? Aaj kya scene hai?" }
            else if is_morning { "Good morning! Aaj ka din ekdam mast ho!" }
            else if is_night { "Good night! Chill karke so jaana, kal milte hain." }
            else if is_thanks { "Arre koi na! Hamesha ready hoon tumhare liye." }
            else if is_who { "Main MAi hoon — tumhari offline bestie aur personal AI!" }
            else { "Heyyy! Bolo, aaj kya help karoon ya kaun sa app kholoon?" }
        }
    };
    Some(reply.to_string())
}

fn truncate_chars(s: &str, max: usize) -> String {
    if s.chars().count() <= max {
        s.to_string()
    } else {
        let mut out: String = s.chars().take(max).collect();
        out.push('…');
        out
    }
}
