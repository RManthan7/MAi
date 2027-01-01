import {
  AlertCircle,
  Calculator,
  Camera,
  CheckCircle2,
  Code2,
  FileText,
  FolderOpen,
  Globe,
  Keyboard,
  Lock,
  Moon,
  MousePointerClick,
  Play,
  SkipBack,
  SkipForward,
  Terminal,
  Volume1,
  Volume2,
  VolumeX,
} from "lucide-react";
import { useState } from "react";
import { maiApi } from "../api";
import { ConfirmModal } from "../components/ConfirmModal";
import type { ActionResult } from "../types";

const APPS = [
  { target: "vscode", label: "VS Code", sub: "Code editor", icon: Code2 },
  { target: "chrome", label: "Chrome", sub: "Web browser", icon: Globe },
  { target: "edge", label: "Edge", sub: "Microsoft Edge", icon: Globe },
  { target: "explorer", label: "File Explorer", sub: "Browse local files", icon: FolderOpen },
  { target: "terminal", label: "Terminal", sub: "Windows Terminal", icon: Terminal },
  { target: "notepad", label: "Notepad", sub: "Quick plain text", icon: FileText },
  { target: "calculator", label: "Calculator", sub: "System calculator", icon: Calculator },
];

const MEDIA = [
  { target: "prev", label: "Previous", icon: SkipBack },
  { target: "play_pause", label: "Play / Pause", icon: Play },
  { target: "next", label: "Next", icon: SkipForward },
  { target: "vol_down", label: "Vol −", icon: Volume1 },
  { target: "vol_up", label: "Vol +", icon: Volume2 },
  { target: "mute", label: "Mute", icon: VolumeX },
];

const SHORTCUTS = [
  { target: "ctrl_c", label: "Ctrl + C" },
  { target: "ctrl_v", label: "Ctrl + V" },
  { target: "ctrl_z", label: "Ctrl + Z" },
  { target: "ctrl_a", label: "Ctrl + A" },
  { target: "alt_tab", label: "Alt + Tab" },
  { target: "win_d", label: "Win + D" },
];

export function PcActionsView() {
  const [feedback, setFeedback] = useState<ActionResult | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [typeInput, setTypeInput] = useState("");
  const [pendingConfirm, setPendingConfirm] = useState<{
    action: "lock_pc" | "sleep_pc";
    title: string;
    description: string;
  } | null>(null);

  const run = async (action: string, target: string, confirmed = false) => {
    setError(null);
    try {
      const res = await maiApi.runPcAction({ action, target, confirmed });
      setFeedback(res);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  };

  const screenshot = async () => {
    setError(null);
    try {
      const res = await maiApi.takeScreenshot();
      setFeedback(res);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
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
      {feedback && (
        <div className={`banner ${feedback.ok ? "ok" : "error"}`}>
          {feedback.ok ? <CheckCircle2 size={16} /> : <AlertCircle size={16} />}
          <span>{feedback.message}</span>
        </div>
      )}

      <div className="section-title">Approved Applications (Zero CMD Flash)</div>
      <div className="card-grid">
        {APPS.map(({ target, label, sub, icon: Icon }) => (
          <button key={target} type="button" className="action-card" onClick={() => run("open_app", target, true)}>
            <Icon size={20} color="#4cd7f6" />
            <div className="action-card-title">{label}</div>
            <div className="action-card-sub">{sub}</div>
          </button>
        ))}
      </div>

      <div className="section-title">Cursor, Screen &amp; Keyboard</div>
      <div className="card-grid">
        <button type="button" className="action-card" onClick={screenshot}>
          <Camera size={20} color="#4cd7f6" />
          <div className="action-card-title">Capture Screenshot</div>
          <div className="action-card-sub">Saves PNG to MAi Shared</div>
        </button>
        <button type="button" className="action-card" onClick={() => run("mouse_click", "", true)}>
          <MousePointerClick size={20} color="#4cd7f6" />
          <div className="action-card-title">Left Click</div>
          <div className="action-card-sub">At current cursor</div>
        </button>
        <button type="button" className="action-card" onClick={() => run("mouse_scroll", "up", true)}>
          <MousePointerClick size={20} color="#4cd7f6" />
          <div className="action-card-title">Scroll Up</div>
          <div className="action-card-sub">Active window</div>
        </button>
        <button type="button" className="action-card" onClick={() => run("mouse_scroll", "down", true)}>
          <MousePointerClick size={20} color="#4cd7f6" />
          <div className="action-card-title">Scroll Down</div>
          <div className="action-card-sub">Active window</div>
        </button>
      </div>

      <div className="panel-card" style={{ marginBottom: 18 }}>
        <div className="panel-heading">
          <span>Shortcuts &amp; Unicode Typing</span>
          <Keyboard size={14} />
        </div>
        <div style={{ display: "flex", flexWrap: "wrap", gap: 8 }}>
          {SHORTCUTS.map((s) => (
            <button key={s.target} type="button" className="chip" onClick={() => run("shortcut", s.target, true)}>
              {s.label}
            </button>
          ))}
        </div>
        <div style={{ display: "flex", gap: 8, marginTop: 6 }}>
          <input
            className="input"
            placeholder="Text to type into active window…"
            value={typeInput}
            onChange={(e) => setTypeInput(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Enter" && typeInput.trim()) {
                run("type_text", typeInput, true);
                setTypeInput("");
              }
            }}
          />
          <button
            type="button"
            className="btn primary"
            disabled={!typeInput.trim()}
            onClick={() => {
              run("type_text", typeInput, true);
              setTypeInput("");
            }}
          >
            Type
          </button>
        </div>
      </div>

      <div className="section-title">Media &amp; Volume</div>
      <div className="card-grid">
        {MEDIA.map(({ target, label, icon: Icon }) => (
          <button key={target} type="button" className="action-card" onClick={() => run("media", target, true)}>
            <Icon size={20} color="#4cd7f6" />
            <div className="action-card-title">{label}</div>
            <div className="action-card-sub">Silent Windows media key</div>
          </button>
        ))}
      </div>

      <div className="section-title">Power (Confirmation Required)</div>
      <div className="card-grid">
        <button
          type="button"
          className="action-card danger-card"
          onClick={() =>
            setPendingConfirm({
              action: "lock_pc",
              title: "Lock Windows PC?",
              description: "This will immediately lock your Windows workstation session.",
            })
          }
        >
          <Lock size={20} color="#fbbf24" />
          <div className="action-card-title">Lock PC</div>
          <div className="action-card-sub">Safe session lock</div>
        </button>
        <button
          type="button"
          className="action-card danger-card"
          onClick={() =>
            setPendingConfirm({
              action: "sleep_pc",
              title: "Put PC to Sleep?",
              description: "MAi will enter Windows sleep mode and pause active local links.",
            })
          }
        >
          <Moon size={20} color="#fbbf24" />
          <div className="action-card-title">Sleep PC</div>
          <div className="action-card-sub">Suspend state</div>
        </button>
      </div>

      {pendingConfirm && (
        <ConfirmModal
          title={pendingConfirm.title}
          description={pendingConfirm.description}
          confirmLabel="Confirm"
          onCancel={() => setPendingConfirm(null)}
          onConfirm={() => {
            const action = pendingConfirm.action;
            setPendingConfirm(null);
            run(action, "", true);
          }}
        />
      )}
    </div>
  );
}
