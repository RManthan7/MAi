import { AlertCircle, CheckCircle2, Copy, Database, RefreshCw, Save, Search, Trash2 } from "lucide-react";
import { useEffect, useState } from "react";
import { maiApi } from "../api";
import { ConfirmModal } from "../components/ConfirmModal";
import type { AppConfig, Language, MemoryHit, MemoryStats, Persona, ReplyLength, RuntimeStatus } from "../types";

interface BrainLinkViewProps {
  config: AppConfig | null;
  status: RuntimeStatus | null;
  onConfigSaved: (next: AppConfig) => void;
  onRefreshStatus: () => Promise<void>;
}

const PERSONAS: { id: Persona; label: string; desc: string }[] = [
  { id: "friendly_girl", label: "Friendly Girl (Best Friend)", desc: "Warm, casual, supportive tone" },
  { id: "jarvis", label: "JARVIS (Smart & Crisp)", desc: "Sharp, polite, futuristic butler" },
  { id: "friday", label: "FRIDAY (Tactical & Witty)", desc: "Brisk, mission-ready co-pilot" },
  { id: "professional", label: "Professional Assistant", desc: "Direct, to-the-point" },
  { id: "teacher", label: "Teacher / Mentor", desc: "Step-by-step simple explanations" },
];

export function BrainLinkView({
  config,
  status,
  onConfigSaved,
  onRefreshStatus,
}: BrainLinkViewProps) {
  const [draft, setDraft] = useState<AppConfig | null>(config);
  const [savedNotice, setSavedNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);
  const [memQuery, setMemQuery] = useState("");
  const [memHits, setMemHits] = useState<MemoryHit[]>([]);
  const [memStats, setMemStats] = useState<MemoryStats | null>(null);
  const [confirmClearMem, setConfirmClearMem] = useState(false);

  useEffect(() => {
    setDraft(config);
  }, [config]);

  const loadMemories = async (q = memQuery) => {
    try {
      const [stats, hits] = await Promise.all([
        maiApi.getMemoryStats(),
        maiApi.searchMemories(q, 15),
      ]);
      setMemStats(stats);
      setMemHits(hits);
    } catch {
      // Ignore outside Tauri
    }
  };

  useEffect(() => {
    loadMemories("");
  }, []);

  if (!draft) {
    return (
      <div className="view-scroll">
        <div className="panel-card" style={{ color: "var(--text-muted)" }}>
          Settings load from the local Tauri desktop backend (`app_data_dir/config.json`). Launch MAi PC
          via Tauri to customize Persona, Ollama model, and Phone Link token.
        </div>
      </div>
    );
  }

  const save = async () => {
    setError(null);
    setSavedNotice(null);
    try {
      const updated = await maiApi.saveConfig(draft);
      onConfigSaved(updated);
      setSavedNotice("Settings saved persistently to app_data_dir.");
      await onRefreshStatus();
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  };

  const rotateToken = async () => {
    setError(null);
    setSavedNotice(null);
    try {
      const updated = await maiApi.regenerateToken();
      onConfigSaved(updated);
      setSavedNotice("Generated a new X-MAi-Token. Update it on your Android app.");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  };

  const copyToken = async () => {
    try {
      await navigator.clipboard.writeText(draft.auth_token);
      setCopied(true);
      setTimeout(() => setCopied(false), 1600);
    } catch {
      // Ignore clipboard failure
    }
  };

  return (
    <div className="view-scroll">
      {error && (
        <div className="banner error">
          <AlertCircle size={16} />
          <span>{error}</span>
        </div>
      )}
      {savedNotice && (
        <div className="banner ok">
          <CheckCircle2 size={16} />
          <span>{savedNotice}</span>
        </div>
      )}

      <div className="panel-card" style={{ marginBottom: 16 }}>
        <div className="panel-heading">Persona &amp; Perspective</div>
        <div className="card-grid" style={{ marginBottom: 8 }}>
          {PERSONAS.map((p) => {
            const active = draft.persona === p.id;
            return (
              <button
                key={p.id}
                type="button"
                className="action-card"
                style={{
                  borderColor: active ? "var(--cyan)" : undefined,
                  background: active ? "var(--cyan-soft)" : undefined,
                }}
                onClick={() => setDraft({ ...draft, persona: p.id })}
              >
                <div className="action-card-title">{p.label}</div>
                <div className="action-card-sub">{p.desc}</div>
              </button>
            );
          })}
        </div>

        <div className="field">
          <label htmlFor="custom-prompt">Custom System Prompt (Optional)</label>
          <textarea
            id="custom-prompt"
            className="textarea"
            placeholder="Write your own instructions for how MAi should behave or address you…"
            value={draft.custom_system_prompt}
            onChange={(e) => setDraft({ ...draft, custom_system_prompt: e.target.value })}
          />
        </div>
      </div>

      <div className="panel-card" style={{ marginBottom: 16 }}>
        <div className="panel-heading">Language, Length &amp; Memory</div>
        <div className="form-grid-2">
          <div className="field">
            <label htmlFor="lang-select">Language</label>
            <select
              id="lang-select"
              className="select"
              value={draft.language}
              onChange={(e) => setDraft({ ...draft, language: e.target.value as Language })}
            >
              <option value="hinglish">Hinglish (Default)</option>
              <option value="hindi">Hindi</option>
              <option value="english">English</option>
            </select>
          </div>
          <div className="field">
            <label htmlFor="len-select">Reply Length</label>
            <select
              id="len-select"
              className="select"
              value={draft.reply_length}
              onChange={(e) => setDraft({ ...draft, reply_length: e.target.value as ReplyLength })}
            >
              <option value="short">Short (Fast)</option>
              <option value="balanced">Balanced</option>
              <option value="detailed">Detailed</option>
            </select>
          </div>
        </div>

        <div className="toggle-row" style={{ marginTop: 4 }}>
          <div>
            <div style={{ fontWeight: 600, fontSize: 13 }}>Local Memory Recall</div>
            <div style={{ fontSize: 11.5, color: "var(--text-muted)" }}>
              Include relevant pinned/recent SQLite notes in MAi&apos;s context.
            </div>
          </div>
          <button
            type="button"
            className={`switch ${draft.memory_enabled ? "on" : ""}`}
            aria-label="Toggle local memory recall"
            onClick={() => setDraft({ ...draft, memory_enabled: !draft.memory_enabled })}
          >
            <span className="switch-thumb" />
          </button>
        </div>

        <div className="toggle-row" style={{ marginTop: 4 }}>
          <div>
            <div style={{ fontWeight: 600, fontSize: 13 }}>Web Search (Online — Zero API Key)</div>
            <div style={{ fontSize: 11.5, color: "var(--text-muted)" }}>
              Auto-lookup live weather, news, and facts via Open-Meteo, DuckDuckGo &amp; Wikipedia with offline fallback.
            </div>
          </div>
          <button
            type="button"
            className={`switch ${draft.web_search_enabled ? "on" : ""}`}
            aria-label="Toggle live web search"
            onClick={() => setDraft({ ...draft, web_search_enabled: !draft.web_search_enabled })}
          >
            <span className="switch-thumb" />
          </button>
        </div>
      </div>

      <div className="panel-card" style={{ marginBottom: 16 }}>
        <div className="panel-heading">
          <span>Local Ollama Engine (127.0.0.1:11434)</span>
          <button type="button" className="btn ghost" onClick={() => onRefreshStatus()}>
            <RefreshCw size={13} />
            Refresh
          </button>
        </div>
        <div className="field">
          <label htmlFor="model-select">Installed Model</label>
          <select
            id="model-select"
            className="select"
            value={draft.active_model}
            onChange={(e) => setDraft({ ...draft, active_model: e.target.value })}
          >
            <option value="">Auto-select smart model (qwen2.5:3b → 1.5b → llama3.2:1b)</option>
            {(status?.models ?? []).map((m) => (
              <option key={m.name} value={m.name}>
                {m.name} ({(m.size_bytes / (1024 * 1024 * 1024)).toFixed(2)} GB)
              </option>
            ))}
          </select>
        </div>
        <div
          style={{
            marginTop: 8,
            padding: "10px 12px",
            borderRadius: 10,
            border: "1px solid var(--border)",
            background: "var(--bg)",
            fontSize: 12,
            display: "flex",
            flexDirection: "column",
            gap: 6,
          }}
        >
          <div style={{ fontWeight: 600, color: "var(--cyan)" }}>
            Recommended for Intel Core i3-2130 / 8GB RAM:
          </div>
          <div style={{ color: "var(--text-muted)" }}>
            • <strong>Smart (Recommended):</strong>{" "}
            <code className="inline">ollama pull qwen2.5:3b</code> (~1.9 GB — stronger Hinglish &amp; reasoning)
          </div>
          <div style={{ color: "var(--text-muted)" }}>
            • <strong>Fast Lightweight Fallback:</strong>{" "}
            <code className="inline">ollama pull qwen2.5:1.5b</code> (~1.0 GB) or{" "}
            <code className="inline">ollama pull llama3.2:1b</code> (~0.8 GB)
          </div>
          <div style={{ display: "flex", gap: 8, marginTop: 2 }}>
            <button
              type="button"
              className="btn ghost"
              style={{ padding: "4px 10px", fontSize: 11.5 }}
              onClick={() => navigator.clipboard?.writeText("ollama pull qwen2.5:3b")}
            >
              <Copy size={12} />
              Copy qwen2.5:3b cmd
            </button>
          </div>
        </div>
        <div style={{ display: "flex", justifyContent: "flex-end", marginTop: 10 }}>
          <button type="button" className="btn primary" onClick={save}>
            <Save size={15} />
            Save Brain Settings
          </button>
        </div>
      </div>

      <div className="panel-card">
        <div className="panel-heading">Phone Link Server (0.0.0.0:{draft.server_port})</div>
        <div className="form-grid-2">
          <div>
            <div style={{ fontSize: 12, color: "var(--text-muted)" }}>Wi-Fi Endpoint</div>
            <div className="mono-box">
              http://{status?.local_ip || "PC-LAN-IP"}:{draft.server_port}
            </div>
          </div>
          <div>
            <div style={{ fontSize: 12, color: "var(--text-muted)" }}>USB (ADB Reverse)</div>
            <div className="mono-box">adb reverse tcp:{draft.server_port} tcp:{draft.server_port}</div>
          </div>
        </div>
        <div className="field" style={{ marginTop: 6 }}>
          <label>Persistent Token (X-MAi-Token)</label>
          <div style={{ display: "flex", gap: 8, alignItems: "center" }}>
            <div className="mono-box" style={{ flex: 1 }}>
              {draft.auth_token}
            </div>
            <button type="button" className="btn" onClick={copyToken}>
              <Copy size={14} />
              {copied ? "Copied" : "Copy"}
            </button>
            <button type="button" className="btn danger" onClick={rotateToken}>
              Rotate
            </button>
          </div>
        </div>
      </div>

      <div className="panel-card" style={{ marginTop: 16 }}>
        <div className="panel-heading">
          <span style={{ display: "flex", alignItems: "center", gap: 6 }}>
            <Database size={14} />
            Memory Inspector ({memStats?.fts_engine ?? "SQLite FTS5"})
          </span>
          <button type="button" className="btn danger" onClick={() => setConfirmClearMem(true)}>
            <Trash2 size={13} />
            Clear Chat Memories
          </button>
        </div>
        <div style={{ fontSize: 12, color: "var(--text-muted)" }}>
          {memStats
            ? `${memStats.conversation_count} chats • ${memStats.message_count} messages • ${memStats.note_count} notes • ${memStats.indexed_count} indexed entries`
            : "Loading index stats…"}
        </div>
        <div style={{ display: "flex", gap: 8 }}>
          <input
            className="input"
            placeholder="Search every word from past chats & notes…"
            value={memQuery}
            onChange={(e) => setMemQuery(e.target.value)}
            onKeyDown={(e) => e.key === "Enter" && loadMemories(memQuery)}
          />
          <button type="button" className="btn primary" onClick={() => loadMemories(memQuery)}>
            <Search size={14} />
            Search
          </button>
        </div>
        <div style={{ display: "flex", flexDirection: "column", gap: 6, maxHeight: 240, overflowY: "auto" }}>
          {memHits.length === 0 ? (
            <div style={{ fontSize: 12, color: "var(--text-muted)" }}>No matching indexed memories found.</div>
          ) : (
            memHits.map((h) => (
              <div
                key={`${h.entity_type}-${h.entity_id}`}
                style={{
                  padding: "8px 10px",
                  borderRadius: 10,
                  background: "#0b1012",
                  border: "1px solid var(--border)",
                  fontSize: 12,
                }}
              >
                <div style={{ display: "flex", justifyContent: "space-between", color: "var(--cyan)", fontSize: 11 }}>
                  <span>{h.entity_type.toUpperCase()} • {h.title}</span>
                  <span>{new Date(h.created_at).toLocaleString()}</span>
                </div>
                <div style={{ color: "var(--text)", marginTop: 3 }}>{h.content}</div>
              </div>
            ))
          )}
        </div>
      </div>

      {confirmClearMem && (
        <ConfirmModal
          title="Clear indexed chat memories?"
          description="This deletes all saved chat conversations and FTS5 message index entries on this PC (saved Notes remain intact)."
          confirmLabel="Clear"
          onCancel={() => setConfirmClearMem(false)}
          onConfirm={async () => {
            setConfirmClearMem(false);
            try {
              await maiApi.clearChatMessages();
              setSavedNotice("Cleared all chat history and indexed chat memories.");
              await loadMemories("");
            } catch (e) {
              setError(e instanceof Error ? e.message : String(e));
            }
          }}
        />
      )}
    </div>
  );
}
