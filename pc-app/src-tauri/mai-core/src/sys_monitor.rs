use serde::{Deserialize, Serialize};
use sysinfo::System;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SystemStats {
    pub cpu_percent: f32,
    pub ram_used_mb: u64,
    pub ram_total_mb: u64,
    pub ram_percent: f32,
    pub hostname: String,
    pub platform: String,
}

pub struct SystemMonitor {
    sys: System,
}

impl Default for SystemMonitor {
    fn default() -> Self {
        Self::new()
    }
}

impl SystemMonitor {
    pub fn new() -> Self {
        let mut sys = System::new();
        sys.refresh_memory();
        sys.refresh_cpu_usage();
        Self { sys }
    }

    pub fn snapshot(&mut self) -> SystemStats {
        self.sys.refresh_memory();
        self.sys.refresh_cpu_usage();

        let ram_total_bytes = self.sys.total_memory();
        let ram_used_bytes = self.sys.used_memory();
        let ram_total_mb = ram_total_bytes / (1024 * 1024);
        let ram_used_mb = ram_used_bytes / (1024 * 1024);
        let ram_percent = if ram_total_bytes > 0 {
            ((ram_used_bytes as f64 / ram_total_bytes as f64) * 100.0) as f32
        } else {
            0.0
        };

        let cpu_percent = self.sys.global_cpu_usage();
        let hostname = System::host_name().unwrap_or_else(|| "MAi-PC".to_string());
        let platform = std::env::consts::OS.to_string();

        SystemStats {
            cpu_percent: (cpu_percent * 10.0).round() / 10.0,
            ram_used_mb,
            ram_total_mb,
            ram_percent: (ram_percent * 10.0).round() / 10.0,
            hostname,
            platform,
        }
    }
}
