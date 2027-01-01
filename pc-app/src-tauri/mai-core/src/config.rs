use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};
use uuid::Uuid;

pub const DEFAULT_OLLAMA_URL: &str = "http://127.0.0.1:11434";
pub const DEFAULT_SERVER_PORT: u16 = 48880;
pub const CONFIG_FILE_NAME: &str = "config.json";
pub const TOKEN_FILE_NAME: &str = "mai_token.txt";

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum Persona {
    FriendlyGirl,
    Jarvis,
    Friday,
    Professional,
    Teacher,
}

impl Default for Persona {
    fn default() -> Self {
        Self::FriendlyGirl
    }
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum Language {
    Hinglish,
    Hindi,
    English,
}

impl Default for Language {
    fn default() -> Self {
        Self::Hinglish
    }
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum ReplyLength {
    Short,
    Balanced,
    Detailed,
}

impl Default for ReplyLength {
    fn default() -> Self {
        Self::Short
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct AppConfig {
    pub persona: Persona,
    pub custom_system_prompt: String,
    pub language: Language,
    pub reply_length: ReplyLength,
    pub memory_enabled: bool,
    pub web_search_enabled: bool,
    pub ollama_url: String,
    pub active_model: String,
    pub server_port: u16,
    pub auth_token: String,
}

impl Default for AppConfig {
    fn default() -> Self {
        Self {
            persona: Persona::FriendlyGirl,
            custom_system_prompt: String::new(),
            language: Language::Hinglish,
            reply_length: ReplyLength::Short,
            memory_enabled: true,
            web_search_enabled: true,
            ollama_url: DEFAULT_OLLAMA_URL.to_string(),
            active_model: String::new(),
            server_port: DEFAULT_SERVER_PORT,
            auth_token: Self::generate_token(),
        }
    }
}

impl AppConfig {
    /// Generates a 256-bit random hex token using OS CSPRNG via UUID v4.
    pub fn generate_token() -> String {
        format!("{}{}", Uuid::new_v4().simple(), Uuid::new_v4().simple())
    }

    pub fn config_path(data_dir: &Path) -> PathBuf {
        data_dir.join(CONFIG_FILE_NAME)
    }

    pub fn token_path(data_dir: &Path) -> PathBuf {
        data_dir.join(TOKEN_FILE_NAME)
    }

    pub fn load_or_create(data_dir: &Path) -> Result<Self, String> {
        let cfg_path = Self::config_path(data_dir);
        if cfg_path.exists() {
            let raw = std::fs::read_to_string(&cfg_path)
                .map_err(|e| format!("Failed to read config: {e}"))?;
            let mut cfg: AppConfig = serde_json::from_str(&raw)
                .map_err(|e| format!("Invalid config JSON: {e}"))?;
            if cfg.auth_token.trim().is_empty() {
                cfg.auth_token = Self::generate_token();
                cfg.save(data_dir)?;
            } else {
                // Keep token file synchronized for easy user/debug reference
                let _ = std::fs::write(Self::token_path(data_dir), &cfg.auth_token);
            }
            if cfg.server_port == 0 {
                cfg.server_port = DEFAULT_SERVER_PORT;
            }
            if cfg.ollama_url.trim().is_empty() {
                cfg.ollama_url = DEFAULT_OLLAMA_URL.to_string();
            }
            Ok(cfg)
        } else {
            let cfg = AppConfig::default();
            cfg.save(data_dir)?;
            Ok(cfg)
        }
    }

    pub fn save(&self, data_dir: &Path) -> Result<(), String> {
        std::fs::create_dir_all(data_dir)
            .map_err(|e| format!("Failed to create config dir: {e}"))?;
        let json = serde_json::to_string_pretty(self)
            .map_err(|e| format!("Failed to serialize config: {e}"))?;
        std::fs::write(Self::config_path(data_dir), json)
            .map_err(|e| format!("Failed to write config: {e}"))?;
        std::fs::write(Self::token_path(data_dir), &self.auth_token)
            .map_err(|e| format!("Failed to write token file: {e}"))?;
        Ok(())
    }
}

/// Constant-time string comparison to prevent timing attacks on X-MAi-Token.
pub fn constant_time_eq(a: &str, b: &str) -> bool {
    let ab = a.as_bytes();
    let bb = b.as_bytes();
    if ab.len() != bb.len() || ab.is_empty() {
        return false;
    }
    let mut diff = 0u8;
    for (x, y) in ab.iter().zip(bb.iter()) {
        diff |= x ^ y;
    }
    diff == 0
}
