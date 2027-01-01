pub mod actions;
pub mod config;
pub mod db;
pub mod file_share;
pub mod files;
pub mod image_gen;
pub mod intent_parser;
pub mod ollama;
pub mod prompt;
pub mod server;
pub mod sys_monitor;
pub mod web_search;

use std::path::PathBuf;
use std::sync::{Arc, Mutex};

use crate::config::AppConfig;
use crate::db::Database;
use crate::ollama::OllamaClient;
use crate::sys_monitor::SystemMonitor;

/// Shared application state used by both the Tauri shell and the axum LAN/USB server.
pub struct MaiState {
    pub data_dir: PathBuf,
    pub config: Mutex<AppConfig>,
    pub db: Database,
    pub ollama: OllamaClient,
    pub monitor: Mutex<SystemMonitor>,
    pub last_phone_seen: Mutex<Option<String>>,
    pub last_phone_ip: Mutex<Option<String>>,
}

impl MaiState {
    pub fn initialize(data_dir: PathBuf) -> Result<Arc<Self>, String> {
        std::fs::create_dir_all(&data_dir)
            .map_err(|e| format!("Failed to create app data dir: {e}"))?;

        let config = AppConfig::load_or_create(&data_dir)?;
        let ollama = OllamaClient::new(config.ollama_url.clone());
        let db = Database::open(&data_dir.join("mai_memory.db"))?;
        let monitor = SystemMonitor::new();

        Ok(Arc::new(Self {
            data_dir,
            config: Mutex::new(config),
            db,
            ollama,
            monitor: Mutex::new(monitor),
            last_phone_seen: Mutex::new(None),
            last_phone_ip: Mutex::new(None),
        }))
    }

    pub fn get_config(&self) -> AppConfig {
        self.config.lock().expect("config lock poisoned").clone()
    }

    pub fn update_config(&self, mut next: AppConfig) -> Result<AppConfig, String> {
        let mut current = self.config.lock().expect("config lock poisoned");
        // Never allow wiping out the persistent auth token via generic settings save
        if next.auth_token.trim().is_empty() {
            next.auth_token = current.auth_token.clone();
        }
        if next.server_port == 0 {
            next.server_port = current.server_port;
        }
        if next.ollama_url.trim().is_empty() {
            next.ollama_url = current.ollama_url.clone();
        }
        next.save(&self.data_dir)?;
        *current = next.clone();
        Ok(next)
    }

    pub fn regenerate_token(&self) -> Result<AppConfig, String> {
        let mut current = self.config.lock().expect("config lock poisoned");
        current.auth_token = AppConfig::generate_token();
        current.save(&self.data_dir)?;
        Ok(current.clone())
    }

    pub fn mark_phone_seen(&self, ip: Option<String>) {
        let now = chrono::Utc::now().to_rfc3339();
        if let Ok(mut ts) = self.last_phone_seen.lock() {
            *ts = Some(now);
        }
        if let Some(addr) = ip {
            if let Ok(mut stored) = self.last_phone_ip.lock() {
                *stored = Some(addr);
            }
        }
    }
}
