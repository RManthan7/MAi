import {
  Brain,
  FileSearch,
  Image,
  MessageSquare,
  NotebookPen,
  Pencil,
  Pin,
  Plus,
  Radio,
  Search,
  Trash2,
  Zap,
} from "lucide-react";
import { useState } from "react";
import type { Conversation, NavTab, RuntimeStatus } from "../types";

interface SidebarProps {
  activeTab: NavTab;
  onSelect: (tab: NavTab) => void;
  status: RuntimeStatus | null;
  conversations: Conversation[];
  activeConversationId: string | null;
  onNewChat: () => void;
  onSelectConversation: (id: string) => void;
  onRenameConversation: (id: string, title: string) => void;
  onPinConversation: (id: string, pinned: boolean) => void;
  onDeleteConversation: (id: string) => void;
  onSearchConversations: (query: string) => void;
}

const NAV_ITEMS: { id: NavTab; label: string; icon: typeof MessageSquare }[] = [
  { id: "chat", label: "Chat", icon: MessageSquare },
  { id: "actions", label: "PC Actions", icon: Zap },
  { id: "files", label: "Files & Share", icon: FileSearch },
  { id: "studio", label: "Image Studio", icon: Image },
  { id: "notes", label: "Notes & Memory", icon: NotebookPen },
  { id: "brain", label: "Brain & Phone Link", icon: Brain },
];

function groupLabel(ts: number): string {
  const now = new Date();
  const startToday = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
  const startYesterday = startToday - 86_400_000;
  const startWeek = startToday - 7 * 86_400_000;
  if (ts >= startToday) return "Today";
  if (ts >= startYesterday) return "Yesterday";
  if (ts >= startWeek) return "Previous 7 Days";
  return "Older";
}

const GROUP_ORDER = ["Pinned", "Today", "Yesterday", "Previous 7 Days", "Older"];

export function Sidebar({
  activeTab,
  onSelect,
  status,
  conversations,
  activeConversationId,
  onNewChat,
  onSelectConversation,
  onRenameConversation,
  onPinConversation,
  onDeleteConversation,
  onSearchConversations,
}: SidebarProps) {
  const [search, setSearch] = useState("");
  const [renamingId, setRenamingId] = useState<string | null>(null);
  const [renameText, setRenameText] = useState("");
  const phoneOnline = Boolean(status?.last_phone_seen);

  const grouped = new Map<string, Conversation[]>();
  for (const c of conversations) {
    const key = c.pinned ? "Pinned" : groupLabel(c.updated_at);
    const list = grouped.get(key) ?? [];
    list.push(c);
    grouped.set(key, list);
  }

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

      <button
        type="button"
        className="btn primary nav-label"
        style={{ width: "100%", marginBottom: 4 }}
        onClick={onNewChat}
      >
        <Plus size={15} />
        New Chat
      </button>

      <nav className="nav-list" style={{ flex: "none" }} aria-label="Primary navigation">
        {NAV_ITEMS.map(({ id, label, icon: Icon }) => (
          <button
            key={id}
            id={`nav-${id}`}
            className={`nav-item ${activeTab === id ? "active" : ""}`}
            onClick={() => onSelect(id)}
          >
            <Icon size={16} />
            <span className="nav-label">{label}</span>
          </button>
        ))}
      </nav>

      {/* Gemini-style Persistent Chat History */}
      <div
        className="nav-label"
        style={{
          flex: 1,
          minHeight: 0,
          display: "flex",
          flexDirection: "column",
          gap: 6,
          marginTop: 10,
          paddingTop: 10,
          borderTop: "1px solid var(--border)",
          overflow: "hidden",
        }}
      >
        <div style={{ display: "flex", alignItems: "center", gap: 6, position: "relative" }}>
          <Search size={12} color="#94a3b8" style={{ position: "absolute", left: 8 }} />
          <input
            className="input"
            style={{ padding: "5px 8px 5px 25px", fontSize: 11.5 }}
            placeholder="Search chats…"
            value={search}
            onChange={(e) => {
              setSearch(e.target.value);
              onSearchConversations(e.target.value);
            }}
          />
        </div>

        <div style={{ flex: 1, overflowY: "auto", display: "flex", flexDirection: "column", gap: 8 }}>
          {conversations.length === 0 ? (
            <div style={{ fontSize: 11, color: "var(--text-muted)", padding: "4px 6px" }}>
              Past chats appear here (SQLite + FTS5).
            </div>
          ) : (
            GROUP_ORDER.map((group) => {
              const items = grouped.get(group);
              if (!items || items.length === 0) return null;
              return (
                <div key={group} style={{ display: "flex", flexDirection: "column", gap: 2 }}>
                  <div
                    style={{
                      fontSize: 10,
                      fontWeight: 600,
                      color: "var(--text-muted)",
                      textTransform: "uppercase",
                      letterSpacing: "0.06em",
                      padding: "0 6px",
                    }}
                  >
                    {group}
                  </div>
                  {items.map((c) => {
                    const active = c.id === activeConversationId && activeTab === "chat";
                    return (
                      <div
                        key={c.id}
                        style={{
                          display: "flex",
                          alignItems: "center",
                          gap: 3,
                          padding: "5px 6px",
                          borderRadius: 8,
                          background: active ? "var(--cyan-soft)" : "transparent",
                          border: active ? "1px solid rgba(76,215,246,0.28)" : "1px solid transparent",
                          cursor: "pointer",
                        }}
                        onClick={() => {
                          if (renamingId !== c.id) onSelectConversation(c.id);
                        }}
                      >
                        {renamingId === c.id ? (
                          <input
                            className="input"
                            style={{ padding: "2px 6px", fontSize: 11.5 }}
                            value={renameText}
                            autoFocus
                            onChange={(e) => setRenameText(e.target.value)}
                            onBlur={() => {
                              if (renameText.trim()) onRenameConversation(c.id, renameText.trim());
                              setRenamingId(null);
                            }}
                            onKeyDown={(e) => {
                              if (e.key === "Enter") {
                                if (renameText.trim()) onRenameConversation(c.id, renameText.trim());
                                setRenamingId(null);
                              } else if (e.key === "Escape") {
                                setRenamingId(null);
                              }
                            }}
                          />
                        ) : (
                          <>
                            <span
                              style={{
                                flex: 1,
                                minWidth: 0,
                                overflow: "hidden",
                                textOverflow: "ellipsis",
                                whiteSpace: "nowrap",
                                fontSize: 12,
                                color: active ? "var(--cyan)" : "var(--text)",
                              }}
                              title={c.title}
                            >
                              {c.title}
                            </span>
                            <button
                              type="button"
                              className="btn ghost"
                              style={{ padding: 2 }}
                              title={c.pinned ? "Unpin" : "Pin"}
                              onClick={(e) => {
                                e.stopPropagation();
                                onPinConversation(c.id, !c.pinned);
                              }}
                            >
                              <Pin size={11} color={c.pinned ? "#4cd7f6" : "#64748b"} />
                            </button>
                            <button
                              type="button"
                              className="btn ghost"
                              style={{ padding: 2 }}
                              title="Rename"
                              onClick={(e) => {
                                e.stopPropagation();
                                setRenamingId(c.id);
                                setRenameText(c.title);
                              }}
                            >
                              <Pencil size={11} color="#64748b" />
                            </button>
                            <button
                              type="button"
                              className="btn ghost"
                              style={{ padding: 2 }}
                              title="Delete"
                              onClick={(e) => {
                                e.stopPropagation();
                                onDeleteConversation(c.id);
                              }}
                            >
                              <Trash2 size={11} color="#94a3b8" />
                            </button>
                          </>
                        )}
                      </div>
                    );
                  })}
                </div>
              );
            })
          )}
        </div>
      </div>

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
          Port {status?.server_port ?? 48880} • FTS5 Memory
        </div>
      </div>
    </aside>
  );
}
