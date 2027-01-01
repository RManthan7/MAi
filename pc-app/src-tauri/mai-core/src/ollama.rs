use serde::{Deserialize, Serialize};
use std::time::Duration;

pub const PREFERRED_MODELS: &[&str] = &["qwen2.5:3b", "qwen2.5:1.5b", "llama3.2:1b"];

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct OllamaModel {
    pub name: String,
    #[serde(default)]
    pub size_bytes: u64,
    #[serde(default)]
    pub parameter_size: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ChatTurn {
    pub role: String,
    pub content: String,
}

#[derive(Debug, Deserialize)]
struct TagsResponse {
    models: Vec<RawTagModel>,
}

#[derive(Debug, Deserialize)]
struct RawTagModel {
    name: String,
    #[serde(default)]
    size: u64,
    #[serde(default)]
    details: Option<RawTagDetails>,
}

#[derive(Debug, Deserialize)]
struct RawTagDetails {
    #[serde(default)]
    parameter_size: String,
}

#[derive(Debug, Serialize)]
struct OllamaChatRequest {
    model: String,
    messages: Vec<ChatTurn>,
    stream: bool,
    options: OllamaOptions,
}

#[derive(Debug, Serialize)]
struct OllamaOptions {
    temperature: f32,
    top_p: f32,
    top_k: u32,
    repeat_penalty: f32,
    repeat_last_n: i32,
    num_ctx: u32,
    stop: Vec<&'static str>,
}

impl Default for OllamaOptions {
    fn default() -> Self {
        Self {
            temperature: 0.6,
            top_p: 0.9,
            top_k: 40,
            repeat_penalty: 1.15,
            repeat_last_n: 64,
            num_ctx: 2048,
            stop: vec!["<|im_end|>", "<|endoftext|>", "<|eot_id|>", "<|im_start|>"],
        }
    }
}

#[derive(Debug, Deserialize)]
struct OllamaChatResponse {
    message: Option<OllamaMsg>,
    #[serde(default)]
    done: bool,
}

#[derive(Debug, Deserialize)]
struct OllamaMsg {
    content: String,
}

#[derive(Clone)]
pub struct OllamaClient {
    base_url: String,
    http: reqwest::Client,
}

impl OllamaClient {
    pub fn new(base_url: String) -> Self {
        let http = reqwest::Client::builder()
            .connect_timeout(Duration::from_secs(2))
            .timeout(Duration::from_secs(120))
            .build()
            .unwrap_or_else(|_| reqwest::Client::new());
        Self {
            base_url: base_url.trim_end_matches('/').to_string(),
            http,
        }
    }

    pub fn base_url(&self) -> &str {
        &self.base_url
    }

    /// Queries local Ollama (`GET /api/tags`). Returns Ok(models) if online, Err if offline.
    pub async fn list_models(&self) -> Result<Vec<OllamaModel>, String> {
        let url = format!("{}/api/tags", self.base_url);
        let resp = self
            .http
            .get(&url)
            .timeout(Duration::from_secs(3))
            .send()
            .await
            .map_err(|e| format!("Ollama unreachable at {}: {e}", self.base_url))?;

        if !resp.status().is_success() {
            return Err(format!("Ollama returned HTTP {}", resp.status()));
        }

        let tags: TagsResponse = resp
            .json()
            .await
            .map_err(|e| format!("Failed to parse Ollama model list: {e}"))?;

        Ok(tags
            .models
            .into_iter()
            .map(|m| OllamaModel {
                name: m.name,
                size_bytes: m.size,
                parameter_size: m.details.map(|d| d.parameter_size).unwrap_or_default(),
            })
            .collect())
    }

    /// Picks configured active model if installed, otherwise prefers lightweight CPU-friendly models.
    pub fn pick_best_model(models: &[OllamaModel], configured: &str) -> String {
        if !configured.trim().is_empty() && models.iter().any(|m| m.name == configured) {
            return configured.to_string();
        }
        for pref in PREFERRED_MODELS {
            if let Some(found) = models.iter().find(|m| m.name == *pref || m.name.starts_with(pref)) {
                return found.name.clone();
            }
        }
        models
            .first()
            .map(|m| m.name.clone())
            .unwrap_or_default()
    }

    /// Non-streaming chat completion tuned for small local models on low-RAM CPUs (num_ctx = 2048).
    pub async fn chat(&self, model: &str, messages: Vec<ChatTurn>) -> Result<String, String> {
        let url = format!("{}/api/chat", self.base_url);
        let body = OllamaChatRequest {
            model: model.to_string(),
            messages,
            stream: false,
            options: OllamaOptions::default(),
        };

        let resp = self
            .http
            .post(&url)
            .json(&body)
            .send()
            .await
            .map_err(|e| format!("Ollama chat error: {e}"))?;

        if !resp.status().is_success() {
            let status = resp.status();
            let text = resp.text().await.unwrap_or_default();
            return Err(format!("Ollama HTTP {status}: {text}"));
        }

        let parsed: OllamaChatResponse = resp
            .json()
            .await
            .map_err(|e| format!("Failed to parse Ollama response: {e}"))?;
        let _ = parsed.done;
        let raw = parsed.message.map(|m| m.content).unwrap_or_default();
        Ok(crate::prompt::sanitize_assistant_reply(&raw))
    }

    /// Starts a streaming NDJSON chat request and returns raw byte chunks from Ollama.
    pub async fn chat_stream_response(
        &self,
        model: &str,
        messages: Vec<ChatTurn>,
    ) -> Result<reqwest::Response, String> {
        let url = format!("{}/api/chat", self.base_url);
        let body = OllamaChatRequest {
            model: model.to_string(),
            messages,
            stream: true,
            options: OllamaOptions::default(),
        };

        let resp = self
            .http
            .post(&url)
            .json(&body)
            .send()
            .await
            .map_err(|e| format!("Ollama stream error: {e}"))?;

        if !resp.status().is_success() {
            let status = resp.status();
            let text = resp.text().await.unwrap_or_default();
            return Err(format!("Ollama HTTP {status}: {text}"));
        }

        Ok(resp)
    }
}
