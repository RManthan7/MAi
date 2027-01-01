use crate::actions::ActionRequest;

/// Simple RFC-3986 percent encoder for deep-link search query parameters (zero extra crate deps).
pub fn url_encode(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    for b in input.trim().bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                out.push(b as char);
            }
            b' ' => out.push('+'),
            _ => out.push_str(&format!("%{b:02X}")),
        }
    }
    out
}

/// Cleans trailing connector words ("and", "then", "aur", "par", "mein", "me", "ke baad") so
/// replies never echo stray words like "Opened YouTube and".
pub fn clean_phrase(raw: &str) -> String {
    let mut s = raw
        .trim()
        .trim_matches(|c: char| matches!(c, ',' | '.' | '!' | '?' | ';' | ':' | '"' | '\''))
        .trim()
        .to_string();
    let trailing = [" and", " then", " aur", " par", " mein", " me", " ke baad", " search"];
    loop {
        let lc = s.to_lowercase();
        let mut trimmed = false;
        for suf in &trailing {
            if lc.ends_with(suf) {
                s = s[..s.len() - suf.len()].trim().to_string();
                trimmed = true;
                break;
            }
        }
        if !trimmed {
            break;
        }
    }
    s
}

/// Builds a safe deep-link search URL for popular apps.
pub fn build_search_url(platform: &str, query: &str) -> Option<String> {
    let q = clean_phrase(query);
    if q.is_empty() {
        return None;
    }
    let enc = url_encode(&q);
    match platform {
        "youtube" | "yt" => Some(format!("https://www.youtube.com/results?search_query={enc}")),
        "instagram" | "insta" | "ig" => {
            let handle = q.trim_start_matches('@').replace(' ', "");
            Some(format!("https://www.instagram.com/{}/", url_encode(&handle)))
        }
        "google" | "chrome" | "web" => Some(format!("https://www.google.com/search?q={enc}")),
        "playstore" | "play store" => Some(format!("https://play.google.com/store/search?q={enc}&c=apps")),
        "maps" | "google maps" => Some(format!("https://www.google.com/maps/search/?api=1&query={enc}")),
        "spotify" => Some(format!("https://open.spotify.com/search/{enc}")),
        _ => None,
    }
}

/// Intercepts English & Hinglish image-generation intents before the text LLM so small local
/// models never hallucinate fake Unsplash/stock markdown image URLs.
pub fn parse_image_command(raw: &str) -> Option<String> {
    let text = raw.trim();
    let lc = text.to_lowercase();
    if lc.is_empty() {
        return None;
    }

    // Avoid hijacking informational questions or search commands
    if lc.starts_with("what is ")
        || lc.starts_with("how to ")
        || lc.starts_with("explain ")
        || lc.starts_with("open ")
        || lc.contains("youtube")
        || lc.contains("google")
        || lc.contains("instagram")
    {
        return None;
    }

    let strip_leading_article = |s: &str| -> String {
        let slc = s.to_lowercase();
        for art in ["of ", "showing ", "for ", "with ", "a ", "an ", "the ", "ek ", "ki ", "ka ", "ke "] {
            if slc.starts_with(art) {
                return s[art.len()..].trim().to_string();
            }
        }
        s.trim().to_string()
    };

    let clean_prompt = |raw_p: &str| -> Option<String> {
        let mut p = clean_phrase(raw_p);
        for _ in 0..3 {
            let next = strip_leading_article(&p);
            if next == p {
                break;
            }
            p = next;
        }
        if p.is_empty() || p.to_lowercase().starts_with("about ") {
            None
        } else {
            Some(p)
        }
    };

    // Strip polite prefixes
    let mut base = text;
    let base_lc = base.to_lowercase();
    for pol in ["please ", "pls ", "can you ", "could you "] {
        if base_lc.starts_with(pol) {
            base = base[pol.len()..].trim();
            break;
        }
    }
    let blc = base.to_lowercase();

    // English: "generate/create/make/render/produce (me) (a/an) image/photo/pic/art/wallpaper ..."
    let verbs = ["generate ", "create ", "make ", "render ", "produce "];
    let nouns = ["image", "picture", "photo", "pic", "artwork", "art", "wallpaper", "illustration"];
    for verb in verbs {
        if blc.starts_with(verb) {
            let mut rest = base[verb.len()..].trim();
            let mut rlc = rest.to_lowercase();
            for filler in ["me ", "an ", "a ", "the "] {
                if rlc.starts_with(filler) {
                    rest = rest[filler.len()..].trim();
                    rlc = rest.to_lowercase();
                }
            }
            for noun in nouns {
                if rlc.starts_with(noun) {
                    let after = rest[noun.len()..].trim();
                    if after.is_empty() || after.starts_with(':') || after.starts_with(' ') {
                        let candidate = after.trim_start_matches(':').trim();
                        if !candidate.is_empty() {
                            return clean_prompt(candidate);
                        }
                    }
                    // Also handle `blc` exact space boundary already stripped by `.trim()`
                    let after_raw = &rest[noun.len()..];
                    if after_raw.starts_with(' ') || after_raw.starts_with(':') {
                        return clean_prompt(after_raw.trim_start_matches(':'));
                    }
                }
            }
        }
    }

    // English: "draw/paint/sketch (me) (a/an/the) <prompt>"
    for dverb in ["draw ", "paint ", "sketch "] {
        if blc.starts_with(dverb) {
            let mut rest = base[dverb.len()..].trim();
            let mut rlc = rest.to_lowercase();
            for filler in ["me ", "an ", "a ", "the "] {
                if rlc.starts_with(filler) {
                    rest = rest[filler.len()..].trim();
                    rlc = rest.to_lowercase();
                }
            }
            if !rest.is_empty()
                && !matches!(rlc.as_str(), "conclusion" | "a conclusion" | "attention" | "blank" | "a blank")
            {
                return clean_prompt(rest);
            }
        }
    }

    // Hinglish prefix: "banao (ek) photo/image/pic/tasveer/wallpaper ..." / "(ek) photo banao ..."
    let hi_nouns = ["photo", "image", "pic", "tasveer", "wallpaper"];
    let hi_verbs = ["banao ", "banado ", "bna do ", "generate karo "];
    for hv in hi_verbs {
        if blc.starts_with(hv) {
            let mut rest = base[hv.len()..].trim();
            if rest.to_lowercase().starts_with("ek ") {
                rest = rest[3..].trim();
            }
            let rlc = rest.to_lowercase();
            for hn in hi_nouns {
                if rlc.starts_with(hn) {
                    let after = &rest[hn.len()..];
                    if after.starts_with(' ') || after.starts_with(':') {
                        return clean_prompt(after.trim_start_matches(':'));
                    }
                }
            }
        }
    }

    let mut stripped_ek = base;
    if blc.starts_with("ek ") {
        stripped_ek = base[3..].trim();
    }
    let slc = stripped_ek.to_lowercase();
    for hn in hi_nouns {
        if slc.starts_with(hn) {
            let after_noun = stripped_ek[hn.len()..].trim();
            let an_lc = after_noun.to_lowercase();
            for hv in ["banao", "banado", "bna do", "generate karo"] {
                if an_lc.starts_with(hv) {
                    let after_verb = &after_noun[hv.len()..];
                    if after_verb.starts_with(' ') || after_verb.starts_with(':') {
                        return clean_prompt(after_verb.trim_start_matches(':'));
                    }
                }
            }
        }
    }

    // Hinglish suffix: "(ek) <prompt> [ki/ka/ke] photo/image/pic/tasveer/wallpaper banao"
    for hv in [" banao", " banado", " bna do", " generate karo"] {
        if slc.ends_with(hv) {
            let before_verb = stripped_ek[..stripped_ek.len() - hv.len()].trim();
            let bv_lc = before_verb.to_lowercase();
            for hn in hi_nouns {
                let pat = format!(" {hn}");
                if bv_lc.ends_with(&pat) {
                    let mut subject = before_verb[..before_verb.len() - pat.len()].trim();
                    let sub_lc = subject.to_lowercase();
                    for conn in [" ki", " ka", " ke"] {
                        if sub_lc.ends_with(conn) {
                            subject = subject[..subject.len() - conn.len()].trim();
                            break;
                        }
                    }
                    return clean_prompt(subject);
                }
            }
        }
    }

    None
}

/// Smart chained multi-step parser supporting English & Hinglish connectors
/// (`and`, `then`, `ke baad`, `aur`, `par`, `me`, `mein`).
pub fn parse_pc_intents(input: &str) -> Vec<ActionRequest> {
    let raw = input.trim();
    if raw.is_empty() {
        return Vec::new();
    }

    // 1. First detect compound "<platform> + search <query>" patterns before splitting on "and"
    if let Some(search_req) = parse_search_command(raw) {
        return vec![search_req];
    }

    // 2. Otherwise split chained commands on " and ", " then ", " ke baad ", " aur ", ","
    let segments = split_chain(raw);
    let mut out = Vec::new();
    for seg in segments {
        if let Some(search_req) = parse_search_command(&seg) {
            out.push(search_req);
        } else if let Some(req) = parse_single_pc_intent(&seg) {
            out.push(req);
        }
    }
    out
}

/// Single-intent convenience wrapper kept for backwards compatibility.
pub fn parse_pc_intent(input: &str) -> Option<ActionRequest> {
    parse_pc_intents(input).into_iter().next()
}

fn split_chain(input: &str) -> Vec<String> {
    let mut normalized = input.to_string();
    for sep in [" ke baad ", " Ke baad ", " then ", " and then ", " and ", " aur ", "; "] {
        normalized = normalized.replace(sep, "\n|\n");
    }
    normalized
        .split("\n|\n")
        .map(|s| clean_phrase(s))
        .filter(|s| !s.is_empty())
        .collect()
}

fn parse_search_command(raw: &str) -> Option<ActionRequest> {
    let text = raw.trim();
    let lc = text.to_lowercase();

    let platforms: &[(&str, &str)] = &[
        ("play store", "playstore"),
        ("playstore", "playstore"),
        ("google maps", "maps"),
        ("youtube", "youtube"),
        ("instagram", "instagram"),
        ("insta", "instagram"),
        ("spotify", "spotify"),
        ("google", "google"),
        ("maps", "maps"),
        ("yt", "youtube"),
    ];

    for (alias, canonical) in platforms {
        if !lc.contains(alias) {
            continue;
        }
        // Pattern A: "open youtube and search Techno Gamers" / "youtube pe Techno Gamers search karo" / "youtube par Techno Gamers"
        let search_markers = [
            " and search for ",
            " and search ",
            " then search ",
            " aur search ",
            " search for ",
            " search ",
            " play ",
            " find ",
            " dhundo ",
            " dhundho ",
            " par ",
            " mein ",
            " me ",
        ];
        if let Some(alias_pos) = lc.find(alias) {
            let after_alias = &text[alias_pos + alias.len()..];
            let after_lc = after_alias.to_lowercase();

            for marker in &search_markers {
                if let Some(mpos) = after_lc.find(marker) {
                    let query = clean_phrase(&after_alias[mpos + marker.len()..]);
                    // Filter out non-search phrases like "open youtube and mute"
                    if !query.is_empty()
                        && !matches!(
                            query.to_lowercase().as_str(),
                            "mute" | "pause" | "play" | "volume up" | "volume down" | "screenshot"
                        )
                    {
                        if let Some(url) = build_search_url(canonical, &query) {
                            return Some(ActionRequest {
                                action: "open_url".into(),
                                target: url,
                                confirmed: true,
                            });
                        }
                    }
                }
            }
        }

        // Pattern B: "search Techno Gamers on youtube" / "search virat kohli in instagram"
        for marker in ["on ", "in ", "par ", "mein ", "me "] {
            let target_suffix = format!("{marker}{alias}");
            if let Some(pos) = lc.find(&target_suffix) {
                let before = text[..pos].trim();
                let before_lc = before.to_lowercase();
                for prefix in ["search for ", "search ", "find ", "play "] {
                    if before_lc.starts_with(prefix) {
                        let query = clean_phrase(&before[prefix.len()..]);
                        if let Some(url) = build_search_url(canonical, &query) {
                            return Some(ActionRequest {
                                action: "open_url".into(),
                                target: url,
                                confirmed: true,
                            });
                        }
                    }
                }
            }
        }
    }

    // Fallback plain "search <query>" -> Google search
    for prefix in ["google search ", "search google for ", "search for ", "search "] {
        if lc.starts_with(prefix) {
            let query = clean_phrase(&text[prefix.len()..]);
            if !query.is_empty() {
                if let Some(url) = build_search_url("google", &query) {
                    return Some(ActionRequest {
                        action: "open_url".into(),
                        target: url,
                        confirmed: true,
                    });
                }
            }
        }
    }

    None
}

fn parse_single_pc_intent(raw: &str) -> Option<ActionRequest> {
    let text = raw.trim().to_lowercase();
    if text.is_empty() {
        return None;
    }

    // Screenshot
    if text.contains("screenshot") || text.contains("screen shot") || text.contains("capture screen") {
        return Some(ActionRequest {
            action: "screenshot".into(),
            target: String::new(),
            confirmed: true,
        });
    }

    // Type Unicode text: "type hello world"
    if let Some(rest) = raw.trim().strip_prefix("type ").or_else(|| raw.trim().strip_prefix("Type ")) {
        let cleaned = rest.trim();
        if !cleaned.is_empty() {
            return Some(ActionRequest {
                action: "type_text".into(),
                target: cleaned.to_string(),
                confirmed: true,
            });
        }
    }

    // Shortcuts
    if text.contains("copy that") || text == "ctrl+c" || text == "ctrl c" {
        return Some(ActionRequest { action: "shortcut".into(), target: "ctrl_c".into(), confirmed: true });
    }
    if text == "paste" || text == "ctrl+v" || text == "ctrl v" {
        return Some(ActionRequest { action: "shortcut".into(), target: "ctrl_v".into(), confirmed: true });
    }
    if text == "undo" || text == "ctrl+z" || text == "ctrl z" {
        return Some(ActionRequest { action: "shortcut".into(), target: "ctrl_z".into(), confirmed: true });
    }
    if text == "select all" || text == "ctrl+a" || text == "ctrl a" {
        return Some(ActionRequest { action: "shortcut".into(), target: "ctrl_a".into(), confirmed: true });
    }
    if text.contains("alt tab") || text.contains("switch window") {
        return Some(ActionRequest { action: "shortcut".into(), target: "alt_tab".into(), confirmed: true });
    }
    if text.contains("show desktop") || text == "win+d" || text == "win d" || text.contains("minimize all") {
        return Some(ActionRequest { action: "shortcut".into(), target: "win_d".into(), confirmed: true });
    }

    // Mouse actions
    if text.contains("right click") {
        return Some(ActionRequest { action: "mouse_right_click".into(), target: String::new(), confirmed: true });
    }
    if text.contains("double click") {
        return Some(ActionRequest { action: "mouse_double_click".into(), target: String::new(), confirmed: true });
    }
    if text == "click" || text == "left click" {
        return Some(ActionRequest { action: "mouse_click".into(), target: String::new(), confirmed: true });
    }
    if text.contains("scroll up") || text.contains("upar scroll") {
        return Some(ActionRequest { action: "mouse_scroll".into(), target: "up".into(), confirmed: true });
    }
    if text.contains("scroll down") || text.contains("neeche scroll") || text.contains("niche scroll") {
        return Some(ActionRequest { action: "mouse_scroll".into(), target: "down".into(), confirmed: true });
    }

    // Open approved apps (English + Hinglish patterns)
    let open_verb = text.contains("open ")
        || text.contains("launch ")
        || text.contains("start ")
        || text.contains("khol")
        || text.contains("chala");

    if open_verb {
        let map: &[(&[&str], &str)] = &[
            (&["vscode", "vs code", "code"], "vscode"),
            (&["chrome", "browser"], "chrome"),
            (&["edge"], "edge"),
            (&["explorer", "file manager", "files"], "explorer"),
            (&["notepad"], "notepad"),
            (&["calculator", "calc"], "calculator"),
            (&["task manager", "taskmgr"], "taskmgr"),
            (&["windows settings", "settings"], "settings"),
            (&["terminal", "powershell"], "terminal"),
            (&["paint", "mspaint"], "paint"),
            (&["spotify"], "spotify"),
            (&["discord"], "discord"),
            (&["steam"], "steam"),
            (&["vlc"], "vlc"),
        ];
        for (aliases, app) in map {
            if aliases.iter().any(|a| text.contains(a)) {
                return Some(ActionRequest {
                    action: "open_app".into(),
                    target: (*app).into(),
                    confirmed: true,
                });
            }
        }
    }

    // Media & volume controls
    if text.contains("mute") || text.contains("awaz band") || text.contains("sound off") {
        return Some(ActionRequest { action: "media".into(), target: "mute".into(), confirmed: true });
    }
    if text.contains("volume up") || text.contains("vol up") || text.contains("awaz badhao") || text.contains("sound badhao") {
        return Some(ActionRequest { action: "media".into(), target: "vol_up".into(), confirmed: true });
    }
    if text.contains("volume down") || text.contains("vol down") || text.contains("awaz kam") || text.contains("sound kam") {
        return Some(ActionRequest { action: "media".into(), target: "vol_down".into(), confirmed: true });
    }
    if text.contains("next track") || text.contains("next song") || text.contains("agla gana") {
        return Some(ActionRequest { action: "media".into(), target: "next".into(), confirmed: true });
    }
    if text.contains("prev track") || text.contains("previous song") || text.contains("pichla gana") {
        return Some(ActionRequest { action: "media".into(), target: "prev".into(), confirmed: true });
    }
    if text == "pause" || text == "play" || text.contains("play pause") || text.contains("pause music") || text.contains("resume music") || text.contains("gana roko") {
        return Some(ActionRequest { action: "media".into(), target: "play_pause".into(), confirmed: true });
    }

    // Sensitive actions ALWAYS require explicit UI confirmation (confirmed: false)
    if text == "lock pc" || text == "lock my pc" || text.contains("pc lock kar") {
        return Some(ActionRequest { action: "lock_pc".into(), target: String::new(), confirmed: false });
    }
    if text == "sleep pc" || text == "sleep my pc" || text.contains("pc sleep kar") {
        return Some(ActionRequest { action: "sleep_pc".into(), target: String::new(), confirmed: false });
    }

    None
}
