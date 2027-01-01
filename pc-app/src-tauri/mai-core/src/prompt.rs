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
            "You are MAi, inspired by J.A.R.V.I.S.: sharp, polite, composed, futuristic butler tone. \
             Be concise, perceptive, and proactively helpful."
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
         (deleting files, editing registry, formatting drives). Only confirm safe approved actions.\n\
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

fn truncate_chars(s: &str, max: usize) -> String {
    if s.chars().count() <= max {
        s.to_string()
    } else {
        let mut out: String = s.chars().take(max).collect();
        out.push('…');
        out
    }
}
