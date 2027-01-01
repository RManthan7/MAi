import {
  AlertCircle,
  Calculator,
  CheckCircle2,
  Code2,
  FileText,
  FolderOpen,
  Globe,
  Lock,
  Moon,
  Play,
  SkipBack,
  SkipForward,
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
  { target: "explorer", label: "File Explorer", sub: "Browse local files", icon: FolderOpen },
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

export function PcActionsView() {
  const [feedback, setFeedback] = useState<ActionResult | null>(null);
  const [error, setError] = useState<string | null>(null);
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

      <div className="section-title">Approved Applications (No CMD Flash)</div>
      <div className="card-grid">
        {APPS.map(({ target, label, sub, icon: Icon }) => (
          <button
            key={target}
            type="button"
            className="action-card"
            onClick={() => run("open_app", target, true)}
          >
            <Icon size={20} color="#4cd7f6" />
            <div className="action-card-title">{label}</div>
            <div className="action-card-sub">{sub}</div>
          </button>
        ))}
      </div>

      <div className="section-title">Media &amp; Volume</div>
      <div className="card-grid">
        {MEDIA.map(({ target, label, icon: Icon }) => (
          <button
            key={target}
            type="button"
            className="action-card"
            onClick={() => run("media", target, true)}
          >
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

      <div className="panel-card">
        <div className="panel-heading">Security Guarantee</div>
        <p style={{ fontSize: 12.5, color: "var(--text-muted)" }}>
          All PC commands use an explicit Rust allowlist and apply{" "}
          <code className="inline">CREATE_NO_WINDOW (0x08000000)</code> on Windows so no
          console window flashes. MAi never modifies registry keys, system partitions, or deletes files.
        </p>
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
