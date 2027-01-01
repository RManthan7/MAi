use futures_util::StreamExt;
use serde::{Deserialize, Serialize};
use std::net::IpAddr;
use std::time::Duration;

use crate::intent_parser::url_encode;

const MAX_FETCH_BYTES: usize = 128 * 1024; // 128 KB cap for low-RAM PCs
const MAX_SNIPPET_CHARS: usize = 700;
const USER_AGENT: &str = "MAi-Assistant/1.0 (+offline-local-lookup)";

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct WebSource {
    pub title: String,
    pub url: String,
    pub snippet: String,
    pub provider: String, // "open-meteo" | "duckduckgo" | "wikipedia" | "page"
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct WebLookupResult {
    pub ok: bool,
    pub query: String,
    pub summary: String,
    pub sources: Vec<WebSource>,
    pub offline_or_error: Option<String>,
}

/// Detects whether a natural-language query wants live/current web info.
/// Call this ONLY after local intent parsing so explicit app/hardware commands stay instant & offline.
pub fn needs_web_search(raw: &str) -> bool {
    let text = raw.trim().to_lowercase();
    if text.is_empty() || text.len() < 3 {
        return false;
    }
    let triggers = [
        "search online",
        "search web",
        "web search",
        "look up",
        "lookup",
        "google ",
        "today's weather",
        "weather",
        "mausam",
        "temperature",
        "forecast",
        "latest news",
        "news ",
        "taza khabar",
        "breaking",
        "current ",
        "today",
        "aaj ",
        "price of",
        "rate of",
        "score",
        "who is ",
        "what is ",
        "when is ",
        "where is ",
        "define ",
        "kya hai",
        "kaun hai",
        "latest ",
        "2026",
        "2027",
    ];
    triggers.iter().any(|t| text.contains(t))
}

/// Extracts a clean query string if prefixed with "search online for ...", etc.
pub fn extract_search_query(raw: &str) -> String {
    let trimmed = raw.trim();
    let lc = trimmed.to_lowercase();
    let prefixes = [
        "search online for ",
        "search the web for ",
        "search web for ",
        "web search ",
        "search online ",
        "look up ",
        "lookup ",
        "internet pe search karo ",
        "online search karo ",
    ];
    for p in prefixes {
        if lc.starts_with(p) {
            let cleaned = trimmed[p.len()..].trim();
            if !cleaned.is_empty() {
                return cleaned.to_string();
            }
        }
    }
    trimmed.to_string()
}

/// Checks if a query looks like a weather request and tries to extract a city name.
pub fn extract_weather_city(raw: &str) -> Option<String> {
    let lc = raw.trim().to_lowercase();
    let is_weather = lc.contains("weather")
        || lc.contains("mausam")
        || lc.contains("temperature")
        || lc.contains("forecast");
    if !is_weather {
        return None;
    }

    for marker in ["weather in ", "weather at ", "weather of ", "mausam in ", "temperature in ", "forecast for ", "forecast in "] {
        if let Some(pos) = lc.find(marker) {
            let city = raw[pos + marker.len()..]
                .trim()
                .trim_matches(|c: char| matches!(c, '?' | '.' | '!' | ','))
                .trim();
            // Drop trailing "today" / "now"
            let city_clean = city
                .trim_end_matches(" today")
                .trim_end_matches(" now")
                .trim_end_matches(" right now")
                .trim();
            if !city_clean.is_empty() {
                return Some(city_clean.to_string());
            }
        }
    }

    // Default sensible city when user asks just "today's weather" without naming a place
    Some("New Delhi".to_string())
}

/// Basic SSRF protection: blocks loopback, link-local, and RFC1918 private IPs.
pub fn is_public_http_url(raw: &str) -> bool {
    let trimmed = raw.trim();
    if !(trimmed.starts_with("https://") || trimmed.starts_with("http://")) {
        return false;
    }
    let after = trimmed.split("://").nth(1).unwrap_or("");
    let authority = after.split('/').next().unwrap_or("");
    let host = authority
        .split('@')
        .last()
        .unwrap_or("")
        .split(':')
        .next()
        .unwrap_or("")
        .trim_matches(|c| c == '[' || c == ']')
        .to_lowercase();

    if host.is_empty()
        || host == "localhost"
        || host.ends_with(".local")
        || host.ends_with(".localhost")
    {
        return false;
    }
    if let Ok(ip) = host.parse::<IpAddr>() {
        return match ip {
            IpAddr::V4(v4) => {
                !v4.is_loopback()
                    && !v4.is_private()
                    && !v4.is_link_local()
                    && !v4.is_broadcast()
                    && !v4.is_unspecified()
            }
            IpAddr::V6(v6) => !v6.is_loopback() && !v6.is_unspecified(),
        };
    }
    true
}

/// Strips `<script>`, `<style>`, `<noscript>`, `<svg>`, HTML tags, decodes common entities,
/// and returns clean readable text capped to `max_chars`.
pub fn html_to_readable_text(html: &str, max_chars: usize) -> String {
    let mut cleaned = html.to_string();
    for tag in ["script", "style", "noscript", "svg", "head", "nav", "footer"] {
        loop {
            let lc = cleaned.to_lowercase();
            let open = format!("<{tag}");
            let close = format!("</{tag}>");
            if let Some(start) = lc.find(&open) {
                if let Some(rel_end) = lc[start..].find(&close) {
                    let end = start + rel_end + close.len();
                    cleaned.replace_range(start..end, " ");
                    continue;
                }
            }
            break;
        }
    }

    // Strip remaining HTML tags
    let mut out = String::with_capacity(cleaned.len().min(max_chars * 2));
    let mut in_tag = false;
    for ch in cleaned.chars() {
        match ch {
            '<' => in_tag = true,
            '>' => {
                in_tag = false;
                out.push(' ');
            }
            _ if !in_tag => out.push(ch),
            _ => {}
        }
    }

    let decoded = decode_html_entities(&out);
    let collapsed = decoded.split_whitespace().collect::<Vec<_>>().join(" ");
    truncate_chars(&collapsed, max_chars)
}

pub fn decode_html_entities(s: &str) -> String {
    s.replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&#x27;", "'")
        .replace("&nbsp;", " ")
        .replace("&mdash;", "—")
        .replace("&ndash;", "–")
}

/// Parses search result links/titles/snippets from DuckDuckGo HTML or Lite pages.
pub fn parse_ddg_html_results(html: &str, max_items: usize) -> Vec<WebSource> {
    let mut results = Vec::new();
    let mut cursor = 0usize;

    while results.len() < max_items {
        let slice = &html[cursor..];
        let marker_pos = slice
            .find("result__a")
            .or_else(|| slice.find("class=\"result-link\""));
        let Some(pos) = marker_pos else {
            break;
        };
        let abs = cursor + pos;
        cursor = abs + 10;

        // Back up slightly to grab the surrounding `<a ... href="...">`
        let lookback_start = abs.saturating_sub(240);
        let anchor_region = &html[lookback_start..html.len().min(abs + 600)];
        let href = extract_attr(anchor_region, "href").unwrap_or_default();
        let resolved_url = unwrap_ddg_redirect(&decode_html_entities(&href));
        if !is_public_http_url(&resolved_url) {
            continue;
        }

        // Extract anchor inner text
        let after_marker = &html[abs..html.len().min(abs + 600)];
        let title = if let Some(gt) = after_marker.find('>') {
            let rest = &after_marker[gt + 1..];
            if let Some(close) = rest.find("</a>") {
                html_to_readable_text(&rest[..close], 110)
            } else {
                String::new()
            }
        } else {
            String::new()
        };
        if title.is_empty() {
            continue;
        }

        // Grab optional snippet right after the anchor
        let snippet_window = &html[abs..html.len().min(abs + 1400)];
        let snippet = if let Some(sp) = snippet_window
            .find("result__snippet")
            .or_else(|| snippet_window.find("result-snippet"))
        {
            let rest = &snippet_window[sp..];
            if let Some(gt) = rest.find('>') {
                let inner = &rest[gt + 1..];
                let end = inner.find("</a>").or_else(|| inner.find("</td>")).or_else(|| inner.find("</div>")).unwrap_or(inner.len().min(400));
                html_to_readable_text(&inner[..end], 240)
            } else {
                String::new()
            }
        } else {
            String::new()
        };

        if !results.iter().any(|r: &WebSource| r.url == resolved_url) {
            results.push(WebSource {
                title,
                url: resolved_url,
                snippet,
                provider: "duckduckgo".to_string(),
            });
        }
    }

    results
}

fn extract_attr(s: &str, attr: &str) -> Option<String> {
    let key = format!("{attr}=\"");
    let pos = s.rfind(&key)?;
    let rest = &s[pos + key.len()..];
    let end = rest.find('"')?;
    Some(rest[..end].to_string())
}

fn unwrap_ddg_redirect(url: &str) -> String {
    if let Some(pos) = url.find("uddg=") {
        let encoded = url[pos + 5..].split('&').next().unwrap_or("");
        return url_decode(encoded);
    }
    if url.starts_with("//") {
        return format!("https:{url}");
    }
    url.to_string()
}

fn url_decode(input: &str) -> String {
    let bytes = input.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        match bytes[i] {
            b'+' => {
                out.push(b' ');
                i += 1;
            }
            b'%' if i + 2 < bytes.len() => {
                if let (Some(h), Some(l)) = (hex_val(bytes[i + 1]), hex_val(bytes[i + 2])) {
                    out.push((h << 4) | l);
                    i += 3;
                } else {
                    out.push(bytes[i]);
                    i += 1;
                }
            }
            b => {
                out.push(b);
                i += 1;
            }
        }
    }
    String::from_utf8_lossy(&out).to_string()
}

fn hex_val(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}

fn weather_code_label(code: i64) -> &'static str {
    match code {
        0 => "Clear sky",
        1..=3 => "Partly cloudy",
        45 | 48 => "Foggy",
        51..=57 => "Drizzle",
        61..=67 => "Rain",
        71..=77 => "Snow",
        80..=82 => "Rain showers",
        95..=99 => "Thunderstorm",
        _ => "Mixed conditions",
    }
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

async fn fetch_text_capped(client: &reqwest::Client, url: &str) -> Result<String, String> {
    if !is_public_http_url(url) {
        return Err("Blocked non-public URL.".to_string());
    }
    let resp = client
        .get(url)
        .header("User-Agent", USER_AGENT)
        .send()
        .await
        .map_err(|e| format!("Network error: {e}"))?;

    if !resp.status().is_success() {
        return Err(format!("HTTP {}", resp.status()));
    }

    let mut stream = resp.bytes_stream();
    let mut buf = Vec::with_capacity(16 * 1024);
    while let Some(chunk) = stream.next().await {
        let bytes = chunk.map_err(|e| format!("Read error: {e}"))?;
        let remaining = MAX_FETCH_BYTES.saturating_sub(buf.len());
        if remaining == 0 {
            break;
        }
        buf.extend_from_slice(&bytes[..bytes.len().min(remaining)]);
        if buf.len() >= MAX_FETCH_BYTES {
            break;
        }
    }
    Ok(String::from_utf8_lossy(&buf).to_string())
}

async fn fetch_weather(client: &reqwest::Client, city: &str) -> Option<WebLookupResult> {
    let geo_url = format!(
        "https://geocoding-api.open-meteo.com/v1/search?name={}&count=1&format=json",
        url_encode(city)
    );
    let geo_raw = fetch_text_capped(client, &geo_url).await.ok()?;
    let geo_json: serde_json::Value = serde_json::from_str(&geo_raw).ok()?;
    let loc = geo_json.get("results")?.as_array()?.first()?;
    let lat = loc.get("latitude")?.as_f64()?;
    let lon = loc.get("longitude")?.as_f64()?;
    let name = loc.get("name").and_then(|v| v.as_str()).unwrap_or(city);
    let country = loc.get("country").and_then(|v| v.as_str()).unwrap_or("");

    let forecast_url = format!(
        "https://api.open-meteo.com/v1/forecast?latitude={lat:.4}&longitude={lon:.4}&current=temperature_2m,relative_humidity_2m,apparent_temperature,wind_speed_10m,weather_code&timezone=auto"
    );
    let fc_raw = fetch_text_capped(client, &forecast_url).await.ok()?;
    let fc_json: serde_json::Value = serde_json::from_str(&fc_raw).ok()?;
    let cur = fc_json.get("current")?;

    let temp = cur.get("temperature_2m").and_then(|v| v.as_f64()).unwrap_or(0.0);
    let feels = cur.get("apparent_temperature").and_then(|v| v.as_f64()).unwrap_or(temp);
    let hum = cur.get("relative_humidity_2m").and_then(|v| v.as_i64()).unwrap_or(0);
    let wind = cur.get("wind_speed_10m").and_then(|v| v.as_f64()).unwrap_or(0.0);
    let code = cur.get("weather_code").and_then(|v| v.as_i64()).unwrap_or(0);
    let cond = weather_code_label(code);

    let place = if country.is_empty() {
        name.to_string()
    } else {
        format!("{name}, {country}")
    };
    let summary = format!(
        "{place}: {temp:.1}°C ({cond}), feels like {feels:.1}°C, humidity {hum}%, wind {wind:.1} km/h."
    );
    Some(WebLookupResult {
        ok: true,
        query: format!("weather {place}"),
        summary: summary.clone(),
        sources: vec![WebSource {
            title: format!("Open-Meteo Weather — {place}"),
            url: format!("https://open-meteo.com/en/docs"),
            snippet: summary,
            provider: "open-meteo".to_string(),
        }],
        offline_or_error: None,
    })
}

async fn fetch_ddg_instant(client: &reqwest::Client, query: &str) -> Vec<WebSource> {
    let url = format!(
        "https://api.duckduckgo.com/?q={}&format=json&no_html=1&skip_disambig=1",
        url_encode(query)
    );
    let Ok(raw) = fetch_text_capped(client, &url).await else {
        return Vec::new();
    };
    let Ok(val) = serde_json::from_str::<serde_json::Value>(&raw) else {
        return Vec::new();
    };
    let mut out = Vec::new();
    let abs_text = val.get("AbstractText").and_then(|v| v.as_str()).unwrap_or("").trim();
    let abs_url = val.get("AbstractURL").and_then(|v| v.as_str()).unwrap_or("").trim();
    let heading = val.get("Heading").and_then(|v| v.as_str()).unwrap_or(query).trim();
    if !abs_text.is_empty() && is_public_http_url(abs_url) {
        out.push(WebSource {
            title: heading.to_string(),
            url: abs_url.to_string(),
            snippet: truncate_chars(abs_text, 400),
            provider: "duckduckgo".to_string(),
        });
    }
    let answer = val.get("Answer").and_then(|v| v.as_str()).unwrap_or("").trim();
    if !answer.is_empty() && out.is_empty() {
        out.push(WebSource {
            title: format!("Instant Answer: {query}"),
            url: format!("https://duckduckgo.com/?q={}", url_encode(query)),
            snippet: truncate_chars(answer, 300),
            provider: "duckduckgo".to_string(),
        });
    }
    out
}

async fn fetch_wikipedia_summary(client: &reqwest::Client, query: &str) -> Option<WebSource> {
    // First find best title via opensearch
    let search_url = format!(
        "https://en.wikipedia.org/w/api.php?action=opensearch&search={}&limit=1&namespace=0&format=json",
        url_encode(query)
    );
    let raw = fetch_text_capped(client, &search_url).await.ok()?;
    let arr: serde_json::Value = serde_json::from_str(&raw).ok()?;
    let title = arr.get(1)?.as_array()?.first()?.as_str()?;

    let sum_url = format!(
        "https://en.wikipedia.org/api/rest_v1/page/summary/{}",
        url_encode(title)
    );
    let sum_raw = fetch_text_capped(client, &sum_url).await.ok()?;
    let val: serde_json::Value = serde_json::from_str(&sum_raw).ok()?;
    let extract = val.get("extract").and_then(|v| v.as_str())?.trim();
    if extract.is_empty() {
        return None;
    }
    let page_url = val
        .get("content_urls")
        .and_then(|c| c.get("desktop"))
        .and_then(|d| d.get("page"))
        .and_then(|p| p.as_str())
        .unwrap_or("https://en.wikipedia.org");

    Some(WebSource {
        title: format!("{} (Wikipedia)", title),
        url: page_url.to_string(),
        snippet: truncate_chars(extract, 420),
        provider: "wikipedia".to_string(),
    })
}

async fn fetch_ddg_html_search(client: &reqwest::Client, query: &str) -> Vec<WebSource> {
    let url = format!("https://html.duckduckgo.com/html/?q={}", url_encode(query));
    if let Ok(html) = fetch_text_capped(client, &url).await {
        let parsed = parse_ddg_html_results(&html, 4);
        if !parsed.is_empty() {
            return parsed;
        }
    }
    let lite_url = format!("https://lite.duckduckgo.com/lite/?q={}", url_encode(query));
    if let Ok(html) = fetch_text_capped(client, &lite_url).await {
        return parse_ddg_html_results(&html, 4);
    }
    Vec::new()
}

/// Runs a complete zero-API-key live web lookup (Open-Meteo weather, DuckDuckGo IA + HTML/Lite,
/// Wikipedia REST summary, plus capped top-page readable text extraction).
pub async fn perform_web_lookup(raw_query: &str) -> WebLookupResult {
    let query = extract_search_query(raw_query);
    let client = reqwest::Client::builder()
        .connect_timeout(Duration::from_secs(3))
        .timeout(Duration::from_secs(5))
        .build()
        .unwrap_or_else(|_| reqwest::Client::new());

    // 1. Live weather shortcut via Open-Meteo (zero API key)
    if let Some(city) = extract_weather_city(&query) {
        if let Some(weather) = fetch_weather(&client, &city).await {
            return weather;
        }
    }

    let mut sources: Vec<WebSource> = Vec::new();

    // 2. Query DuckDuckGo Instant Answer + HTML search + Wikipedia summary concurrently
    let (ia, html_res, wiki) = tokio::join!(
        fetch_ddg_instant(&client, &query),
        fetch_ddg_html_search(&client, &query),
        fetch_wikipedia_summary(&client, &query)
    );

    sources.extend(ia);
    if let Some(w) = wiki {
        if !sources.iter().any(|s| s.url == w.url) {
            sources.push(w);
        }
    }
    for item in html_res {
        if sources.len() >= 4 {
            break;
        }
        if !sources.iter().any(|s| s.url == item.url) {
            sources.push(item);
        }
    }

    if sources.is_empty() {
        return WebLookupResult {
            ok: false,
            query,
            summary: String::new(),
            sources: Vec::new(),
            offline_or_error: Some("No live web results reachable (device may be offline or request timed out). Falling back to offline mode.".to_string()),
        };
    }

    // 3. Optionally enrich snippet from the top result page (safe capped read)
    let top_url = sources[0].url.clone();
    if sources[0].provider == "duckduckgo" && sources[0].snippet.len() < 120 {
        if let Ok(page_html) = fetch_text_capped(&client, &top_url).await {
            let text = html_to_readable_text(&page_html, MAX_SNIPPET_CHARS);
            if text.len() > sources[0].snippet.len() {
                sources[0].snippet = text;
            }
        }
    }

    let summary = sources
        .iter()
        .take(3)
        .map(|s| {
            if s.snippet.is_empty() {
                format!("• {}", s.title)
            } else {
                format!("• {}: {}", s.title, truncate_chars(&s.snippet, 260))
            }
        })
        .collect::<Vec<_>>()
        .join("\n");

    WebLookupResult {
        ok: true,
        query,
        summary,
        sources,
        offline_or_error: None,
    }
}

/// Formats fetched web context concisely for injection into local Ollama / GGUF prompts.
pub fn format_web_context_for_llm(lookup: &WebLookupResult) -> String {
    if !lookup.ok || lookup.sources.is_empty() {
        return String::new();
    }
    let mut out = format!("\n\nLive Web Search Context for \"{}\":\n", lookup.query);
    for (idx, s) in lookup.sources.iter().take(4).enumerate() {
        out.push_str(&format!(
            "[{}] {} ({}): {}\n",
            idx + 1,
            s.title,
            s.url,
            truncate_chars(&s.snippet, 300)
        ));
    }
    out.push_str("Use these fresh facts directly and cite source titles when helpful.");
    out
}
