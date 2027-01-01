import { Cpu, HardDrive, Link2, Smartphone } from "lucide-react";
import type { RuntimeStatus } from "../types";

interface RightPanelProps {
  status: RuntimeStatus | null;
  tauriAvailable: boolean;
}

export function RightPanel({ status, tauriAvailable }: RightPanelProps) {
  const cpu = status?.cpu_percent ?? 0;
  const ramPct = status?.ram_percent ?? 0;
  const ramUsedGb = status ? (status.ram_used_mb / 1024).toFixed(1) : "—";
  const ramTotalGb = status ? (status.ram_total_mb / 1024).toFixed(1) : "—";

  return (
    <aside className="right-panel" aria-label="System telemetry panel">
      <div className="panel-card">
        <div className="panel-heading">
          <span>System Load</span>
          <Cpu size={14} />
        </div>
        <div className="metric-row">
          <span>CPU</span>
          <span className="metric-val">{status ? `${cpu.toFixed(1)}%` : "—"}</span>
        </div>
        <div className="meter">
          <div className="meter-fill" style={{ width: `${Math.min(100, cpu)}%` }} />
        </div>
        <div className="metric-row" style={{ marginTop: 4 }}>
          <span>RAM</span>
          <span className="metric-val">
            {status ? `${ramUsedGb} / ${ramTotalGb} GB` : "—"}
          </span>
        </div>
        <div className="meter">
          <div className="meter-fill" style={{ width: `${Math.min(100, ramPct)}%` }} />
        </div>
        <div style={{ fontSize: 11, color: "var(--text-muted)", marginTop: 2 }}>
          {status ? `${status.hostname} • ${status.platform}` : tauriAvailable ? "Collecting telemetry…" : "Desktop shell required"}
        </div>
      </div>

      <div className="panel-card">
        <div className="panel-heading">
          <span>Active Model</span>
          <HardDrive size={14} />
        </div>
        <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
          <span className={`status-dot ${status?.ollama_online ? "online" : "offline"}`} />
          <span style={{ fontWeight: 600, fontSize: 13 }}>
            {status?.ollama_online
              ? status.active_model || "No model pulled"
              : "Ollama offline"}
          </span>
        </div>
        <div style={{ fontSize: 11.5, color: "var(--text-muted)" }}>
          {status?.ollama_online
            ? `${status.models.length} local model(s) detected`
            : "Start Ollama on 127.0.0.1:11434 & pull qwen2.5:3b (or 1.5b)"}
        </div>
      </div>

      <div className="panel-card">
        <div className="panel-heading">
          <span>Phone Link</span>
          <Smartphone size={14} />
        </div>
        <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
          <span className={`status-dot ${status?.last_phone_seen ? "online" : "idle"}`} />
          <span style={{ fontWeight: 600, fontSize: 13 }}>
            {status?.last_phone_seen ? "Android Connected" : "Waiting for Redmi"}
          </span>
        </div>
        {status?.last_phone_seen ? (
          <div style={{ fontSize: 11.5, color: "var(--text-muted)" }}>
            IP: {status.last_phone_ip || "USB/ADB"}
          </div>
        ) : (
          <div style={{ fontSize: 11.5, color: "var(--text-muted)" }}>
            Wi-Fi: <span style={{ color: "var(--cyan)", fontFamily: "var(--mono)" }}>
              {status ? `${status.local_ip}:${status.server_port}` : "LAN:48880"}
            </span>
          </div>
        )}
        <div style={{ fontSize: 11, color: "var(--text-muted)", display: "flex", alignItems: "center", gap: 5 }}>
          <Link2 size={12} />
          <span>Protected by X-MAi-Token</span>
        </div>
      </div>
    </aside>
  );
}
