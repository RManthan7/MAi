use base64::Engine;
use serde::{Deserialize, Serialize};
use std::path::Path;
use std::time::Duration;

use crate::file_share::shared_dir;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ImageEngineStatus {
    pub online: bool,
    pub backend: String, // "automatic1111" | "comfyui" | "sd_cpp" | "none"
    pub endpoint: String,
    pub message: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ImageGenRequest {
    pub prompt: String,
    #[serde(default)]
    pub negative_prompt: String,
    #[serde(default = "default_dim")]
    pub width: u32,
    #[serde(default = "default_dim")]
    pub height: u32,
    #[serde(default = "default_steps")]
    pub steps: u32,
}

fn default_dim() -> u32 {
    512
}
fn default_steps() -> u32 {
    20
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ImageGenResult {
    pub ok: bool,
    pub backend: String,
    pub filename: String,
    pub download_path: String,
    pub message: String,
}

/// Probes optional local zero-API-key image backends on localhost:
/// Automatic1111/Forge (7860), ComfyUI (8188), and stable-diffusion.cpp server (8080).
pub async fn detect_local_image_engine() -> ImageEngineStatus {
    let client = reqwest::Client::builder()
        .connect_timeout(Duration::from_millis(700))
        .timeout(Duration::from_millis(1200))
        .build()
        .unwrap_or_else(|_| reqwest::Client::new());

    if let Ok(resp) = client.get("http://127.0.0.1:7860/sdapi/v1/sd-models").send().await {
        if resp.status().is_success() {
            return ImageEngineStatus {
                online: true,
                backend: "automatic1111".into(),
                endpoint: "http://127.0.0.1:7860".into(),
                message: "Automatic1111 / Forge detected locally (zero API key).".into(),
            };
        }
    }

    if let Ok(resp) = client.get("http://127.0.0.1:8188/system_stats").send().await {
        if resp.status().is_success() {
            return ImageEngineStatus {
                online: true,
                backend: "comfyui".into(),
                endpoint: "http://127.0.0.1:8188".into(),
                message: "ComfyUI detected locally (zero API key).".into(),
            };
        }
    }

    if let Ok(resp) = client.get("http://127.0.0.1:8080/health").send().await {
        if resp.status().is_success() {
            return ImageEngineStatus {
                online: true,
                backend: "sd_cpp".into(),
                endpoint: "http://127.0.0.1:8080".into(),
                message: "stable-diffusion.cpp server detected locally.".into(),
            };
        }
    }

    ImageEngineStatus {
        online: false,
        backend: "none".into(),
        endpoint: String::new(),
        message: "No local image engine running yet. Start Automatic1111 (--api on 7860), ComfyUI (8188), or stable-diffusion.cpp (8080) — zero paid API keys required.".into(),
    }
}

pub async fn generate_local_image(data_dir: &Path, req: &ImageGenRequest) -> ImageGenResult {
    let prompt = req.prompt.trim();
    if prompt.is_empty() {
        return ImageGenResult {
            ok: false,
            backend: "none".into(),
            filename: String::new(),
            download_path: String::new(),
            message: "Prompt cannot be empty.".into(),
        };
    }

    let status = detect_local_image_engine().await;
    if !status.online {
        return ImageGenResult {
            ok: false,
            backend: "none".into(),
            filename: String::new(),
            download_path: String::new(),
            message: status.message,
        };
    }

    let width = req.width.clamp(256, 1024);
    let height = req.height.clamp(256, 1024);
    let steps = req.steps.clamp(4, 50);

    let client = reqwest::Client::builder()
        .connect_timeout(Duration::from_secs(3))
        .timeout(Duration::from_secs(180))
        .build()
        .unwrap_or_else(|_| reqwest::Client::new());

    if status.backend == "automatic1111" {
        let body = serde_json::json!({
            "prompt": prompt,
            "negative_prompt": req.negative_prompt,
            "width": width,
            "height": height,
            "steps": steps,
        });
        let resp = match client
            .post("http://127.0.0.1:7860/sdapi/v1/txt2img")
            .json(&body)
            .send()
            .await
        {
            Ok(r) if r.status().is_success() => r,
            Ok(r) => {
                return ImageGenResult {
                    ok: false,
                    backend: status.backend,
                    filename: String::new(),
                    download_path: String::new(),
                    message: format!("Automatic1111 returned HTTP {}.", r.status()),
                };
            }
            Err(e) => {
                return ImageGenResult {
                    ok: false,
                    backend: status.backend,
                    filename: String::new(),
                    download_path: String::new(),
                    message: format!("Image generation request failed: {e}"),
                };
            }
        };

        let val: serde_json::Value = match resp.json().await {
            Ok(v) => v,
            Err(e) => {
                return ImageGenResult {
                    ok: false,
                    backend: status.backend,
                    filename: String::new(),
                    download_path: String::new(),
                    message: format!("Invalid JSON from Automatic1111: {e}"),
                };
            }
        };
        let b64 = match val
            .get("images")
            .and_then(|arr| arr.as_array())
            .and_then(|arr| arr.first())
            .and_then(|v| v.as_str())
        {
            Some(s) => s,
            None => {
                return ImageGenResult {
                    ok: false,
                    backend: status.backend,
                    filename: String::new(),
                    download_path: String::new(),
                    message: "No image returned by local backend.".into(),
                };
            }
        };
        let png_bytes = match base64::engine::general_purpose::STANDARD.decode(b64) {
            Ok(b) => b,
            Err(e) => {
                return ImageGenResult {
                    ok: false,
                    backend: status.backend,
                    filename: String::new(),
                    download_path: String::new(),
                    message: format!("Failed to decode PNG bytes: {e}"),
                };
            }
        };
        let filename = format!("mai_img_{}.png", chrono::Utc::now().format("%Y%m%d_%H%M%S"));
        let path = shared_dir(data_dir).join(&filename);
        if let Err(e) = std::fs::write(&path, png_bytes) {
            return ImageGenResult {
                ok: false,
                backend: status.backend,
                filename: String::new(),
                download_path: String::new(),
                message: format!("Failed to save image: {e}"),
            };
        }
        let encoded = crate::intent_parser::url_encode(&filename);
        return ImageGenResult {
            ok: true,
            backend: status.backend,
            download_path: format!("/api/files/download/{encoded}"),
            message: format!("Generated {filename} locally (saved to MAi Shared)."),
            filename,
        };
    }

    ImageGenResult {
        ok: false,
        backend: status.backend.clone(),
        filename: String::new(),
        download_path: String::new(),
        message: format!(
            "{} detected on {}, direct txt2img adapter currently targets Automatic1111 (--api on 7860).",
            status.backend, status.endpoint
        ),
    }
}
