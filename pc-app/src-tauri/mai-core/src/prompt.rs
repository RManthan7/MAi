use crate::config::{Language, Persona, ReplyLength};
use crate::db::Note;

pub const IMAGE_OFFLINE_MSG: &str =
    "Image generation ke liye PC ka Image Studio engine connect nahi hai. Image Studio tab mein jaakar check karo.";

const STOP_MARKERS: &[&str] = &["<|im_end|>", "<|endoftext|>", "<|im_start|>", "<|eot_id|>"];

/// Builds a concise system prompt tailored for small local models (1B–3B) combining Persona,
/// Language, Reply Length, optional Custom System Prompt, and recalled local SQLite notes.
pub fn build_system_prompt(
    persona: Persona,
    custom_system_prompt: &str,
    language: Language,
    reply_length: ReplyLength,
    recalled_notes: &[Note],
) -> String {
    let persona_block = match persona {
        Persona::FriendlyGirl => "You are MAi, a warm, helpful best-friend AI assistant.",
        Persona::Jarvis => "You are MAi, a sharp, polite J.A.R.V.I.S.-style AI assistant.",
        Persona::Friday => "You are MAi, a crisp, tactical F.R.I.D.A.Y.-style AI co-pilot.",
        Persona::Professional => "You are MAi, a direct, clear professional AI assistant.",
        Persona::Teacher => "You are MAi, a patient teacher who explains clearly step-by-step.",
    };

    let persona_label = match persona {
        Persona::FriendlyGirl => "Friendly Girl (Best Friend)",
        Persona::Jarvis => "JARVIS (Smart & Crisp)",
        Persona::Friday => "FRIDAY (Tactical & Witty)",
        Persona::Professional => "Professional Assistant",
        Persona::Teacher => "Teacher / Mentor",
    };

    let lang_block = match language {
        Language::Hinglish => {
            "STRICT: Reply ONLY in natural Roman-script Hinglish (Hindi in English letters mixed with English terms, e.g., 'Excel me IF formula condition check karta hai'). Never reply in pure English for normal Q&A."
        }
        Language::Hindi => {
            "STRICT: Reply ONLY in clear Hindi (Devanagari script); keep code/formulas in English."
        }
        Language::English => "STRICT: Reply ONLY in clear, natural English.",
    };

    let length_block = match reply_length {
        ReplyLength::Short => "Keep replies short (1-3 sentences).",
        ReplyLength::Balanced => "Give concise, clear replies.",
        ReplyLength::Detailed => "Give thorough, step-by-step replies.",
    };

    let mut prompt = format!(
        "{persona_block}\n\
         Stay strictly in persona ({persona_label}). Run offline. Answer only the latest user question directly and do NOT repeat previous answers. Never output fake image URLs or markdown image links.\n\
         {lang_block}\n\
         Style: {length_block}"
    );

    let custom = custom_system_prompt.trim();
    if !custom.is_empty() {
        prompt.push_str("\nInstructions: ");
        prompt.push_str(&truncate_chars(custom, 240));
    }

    if !recalled_notes.is_empty() {
        prompt.push_str("\nNotes:");
        for note in recalled_notes.iter().take(2) {
            let tag = if note.pinned { " [PINNED]" } else { "" };
            let snippet = truncate_chars(&note.content, 120);
            prompt.push_str(&format!("\n- {}{}: {}", note.title, tag, snippet));
        }
    }

    prompt
}

/// Strips leaked stop markers (`<|im_end|>`, `<|endoftext|>`, etc.) and any hallucinated
/// external markdown image links (`![...](https://...)`) without adding a regex crate.
pub fn sanitize_assistant_reply(raw: &str) -> String {
    let mut out = raw.to_string();
    for marker in STOP_MARKERS {
        if let Some(idx) = out.find(marker) {
            out.truncate(idx);
        }
    }

    // Strip markdown images pointing to external http(s) URLs
    let mut removed_img = false;
    loop {
        let Some(start) = out.find("![") else { break };
        let rest = &out[start..];
        let Some(mid) = rest.find("](") else { break };
        let after_mid = &rest[mid + 2..];
        let Some(end_rel) = after_mid.find(')') else { break };
        let url = after_mid[..end_rel].trim().to_lowercase();
        if url.starts_with("http://") || url.starts_with("https://") {
            let end = start + mid + 2 + end_rel + 1;
            out.replace_range(start..end, "");
            removed_img = true;
        } else {
            break;
        }
    }

    let trimmed = out.trim().to_string();
    if removed_img && trimmed.is_empty() {
        IMAGE_OFFLINE_MSG.to_string()
    } else {
        trimmed
    }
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
