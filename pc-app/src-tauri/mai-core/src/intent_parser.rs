use crate::actions::ActionRequest;

/// Fast offline intent parser for English & Hinglish PC commands.
/// Executes immediately without waiting on an LLM call.
pub fn parse_pc_intent(input: &str) -> Option<ActionRequest> {
    let text = input.trim().to_lowercase();
    if text.is_empty() {
        return None;
    }

    // Open approved apps (English + Hinglish patterns like "chrome khol do", "open vs code")
    let open_verb = text.contains("open ")
        || text.contains("launch ")
        || text.contains("start ")
        || text.contains("khol")
        || text.contains("chala");

    if open_verb {
        if text.contains("vscode") || text.contains("vs code") || text.contains(" code") || text.starts_with("code ") {
            return Some(ActionRequest {
                action: "open_app".into(),
                target: "vscode".into(),
                confirmed: true,
            });
        }
        if text.contains("chrome") || text.contains("browser") {
            return Some(ActionRequest {
                action: "open_app".into(),
                target: "chrome".into(),
                confirmed: true,
            });
        }
        if text.contains("explorer") || text.contains("file manager") || text.contains("files") {
            return Some(ActionRequest {
                action: "open_app".into(),
                target: "explorer".into(),
                confirmed: true,
            });
        }
        if text.contains("notepad") {
            return Some(ActionRequest {
                action: "open_app".into(),
                target: "notepad".into(),
                confirmed: true,
            });
        }
        if text.contains("calculator") || text.contains("calc") {
            return Some(ActionRequest {
                action: "open_app".into(),
                target: "calculator".into(),
                confirmed: true,
            });
        }
    }

    // Media & volume controls
    if text.contains("mute") || text.contains("awaz band") || text.contains("sound off") {
        return Some(ActionRequest {
            action: "media".into(),
            target: "mute".into(),
            confirmed: true,
        });
    }
    if text.contains("volume up") || text.contains("vol up") || text.contains("awaz badhao") || text.contains("sound badhao") {
        return Some(ActionRequest {
            action: "media".into(),
            target: "vol_up".into(),
            confirmed: true,
        });
    }
    if text.contains("volume down") || text.contains("vol down") || text.contains("awaz kam") || text.contains("sound kam") {
        return Some(ActionRequest {
            action: "media".into(),
            target: "vol_down".into(),
            confirmed: true,
        });
    }
    if text.contains("next track") || text.contains("next song") || text.contains("agla gana") {
        return Some(ActionRequest {
            action: "media".into(),
            target: "next".into(),
            confirmed: true,
        });
    }
    if text.contains("prev track") || text.contains("previous song") || text.contains("pichla gana") {
        return Some(ActionRequest {
            action: "media".into(),
            target: "prev".into(),
            confirmed: true,
        });
    }
    if text == "pause" || text == "play" || text.contains("play pause") || text.contains("pause music") || text.contains("resume music") || text.contains("gana roko") {
        return Some(ActionRequest {
            action: "media".into(),
            target: "play_pause".into(),
            confirmed: true,
        });
    }

    // Sensitive actions ALWAYS require explicit UI confirmation (confirmed: false)
    if text == "lock pc" || text == "lock my pc" || text.contains("pc lock kar") {
        return Some(ActionRequest {
            action: "lock_pc".into(),
            target: String::new(),
            confirmed: false,
        });
    }
    if text == "sleep pc" || text == "sleep my pc" || text.contains("pc sleep kar") {
        return Some(ActionRequest {
            action: "sleep_pc".into(),
            target: String::new(),
            confirmed: false,
        });
    }

    None
}
