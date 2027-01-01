import {
  Brain,
  FileSearch,
  Image,
  MessageSquare,
  NotebookPen,
  Radio,
  Zap,
} from "lucide-react";
import type { NavTab, RuntimeStatus } from "../types";

interface SidebarProps {
  activeTab: NavTab;
  onSelect: (tab: NavTab) => void;
  status: RuntimeStatus | null;
}

const NAV_ITEMS: { id: NavTab; label: string; icon: typeof MessageSquare }[] = [
  { id: "chat", label: "Chat", icon: MessageSquare },
  { id: "actions", label: "PC Actions", icon: Zap },
  { id: "files", label: "Files & Share", icon: FileSearch },
  { id: "studio", label: "Image Studio", icon: Image },
  { id: "notes", label: "Notes & Memory", icon: NotebookPen },
  { id: "brain", label: "Brain & Phone Link", icon: Brain },
];

export function Sidebar({ activeTab, onSelect, status }: SidebarProps) {
  const phoneOnline = Boolean(status?.last_phone_seen);

  return (
    <aside className="sidebar">
      <div className="brand-row">
        <div className="brand-mark" aria-hidden="true">
          <Radio size={18} />
        </div>
        <div className="brand-text">
          <div className="brand-title">MAi</div>
          <div className="brand-sub">Offline PC Core</div>
        </div>
      </div>

      <nav className="nav-list" aria-label="Primary navigation">
        {NAV_ITEMS.map(({ id, label, icon: Icon }) => (
          <button
            key={id}
            id={`nav-${id}`}
            className={`nav-item ${activeTab === id ? "active" : ""}`}
            onClick={() => onSelect(id)}
          >
            <Icon size={17} />
            <span className="nav-label">{label}</span>
          </button>
        ))}
      </nav>

      <div className="sidebar-footer">
        <div style={{ display: "flex", alignItems: "center", gap: 7 }}>
          <span className={`status-dot ${status?.ollama_online ? "online" : "offline"}`} />
          <span>Ollama: {status?.ollama_online ? "Ready" : "Offline"}</span>
        </div>
        <div style={{ display: "flex", alignItems: "center", gap: 7 }}>
          <span className={`status-dot ${phoneOnline ? "online" : "idle"}`} />
          <span>Phone: {phoneOnline ? "Linked" : "Waiting"}</span>
        </div>
        <div style={{ fontSize: 10.5, opacity: 0.75 }}>
          Port {status?.server_port ?? 48880} • Zero API Key
        </div>
      </div>
    </aside>
  );
}
