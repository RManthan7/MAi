import { PanelRightClose, PanelRightOpen } from "lucide-react";
import { useCallback, useEffect, useState } from "react";
import { isTauriRuntime, maiApi } from "./api";
import { RightPanel } from "./components/RightPanel";
import { Sidebar } from "./components/Sidebar";
import type { AppConfig, ChatMessage, NavTab, Note, RuntimeStatus } from "./types";
import { BrainLinkView } from "./views/BrainLinkView";
import { ChatView } from "./views/ChatView";
import { FilesSummaryView } from "./views/FilesSummaryView";
import { ImageStudioView } from "./views/ImageStudioView";
import { NotesView } from "./views/NotesView";
import { PcActionsView } from "./views/PcActionsView";

const TITLES: Record<NavTab, string> = {
  chat: "MAi Chat",
  actions: "PC Actions",
  files: "Files & Share",
  studio: "Image Studio",
  notes: "Notes & Memory",
  brain: "Brain & Phone Link",
};

export function App() {
  const tauriAvailable = isTauriRuntime();
  const [activeTab, setActiveTab] = useState<NavTab>("chat");
  const [rightOpen, setRightOpen] = useState(true);
  const [config, setConfig] = useState<AppConfig | null>(null);
  const [status, setStatus] = useState<RuntimeStatus | null>(null);
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [notes, setNotes] = useState<Note[]>([]);

  const refreshStatus = useCallback(async () => {
    if (!tauriAvailable) return;
    try {
      const s = await maiApi.getRuntimeStatus();
      setStatus(s);
    } catch {
      // Ignore transient poll errors
    }
  }, [tauriAvailable]);

  const refreshNotes = useCallback(
    async (query?: string) => {
      if (!tauriAvailable) return;
      const list = await maiApi.listNotes(query);
      setNotes(list);
    },
    [tauriAvailable]
  );

  useEffect(() => {
    if (!tauriAvailable) return;
    maiApi.getConfig().then(setConfig).catch(() => {});
    maiApi.listChatMessages(60).then(setMessages).catch(() => {});
    refreshNotes().catch(() => {});
    refreshStatus();

    const timer = window.setInterval(refreshStatus, 4000);
    return () => window.clearInterval(timer);
  }, [tauriAvailable, refreshNotes, refreshStatus]);

  return (
    <div className={`app-shell ${rightOpen ? "" : "right-collapsed"}`}>
      <Sidebar activeTab={activeTab} onSelect={setActiveTab} status={status} />

      <div className="main-column">
        <header className="topbar">
          <div className="topbar-left">
            <h1 className="topbar-title">{TITLES[activeTab]}</h1>
            <span className={`pill ${status?.ollama_online ? "ok" : "warn"}`}>
              {status?.ollama_online ? status.active_model || "Ollama Ready" : "Ollama Offline"}
            </span>
            {config && (
              <span className="pill cyan">
                {config.language.toUpperCase()} • {config.reply_length}
              </span>
            )}
          </div>
          <button
            type="button"
            className="btn ghost"
            onClick={() => setRightOpen((o) => !o)}
            title={rightOpen ? "Collapse status panel" : "Expand status panel"}
          >
            {rightOpen ? <PanelRightClose size={18} /> : <PanelRightOpen size={18} />}
          </button>
        </header>

        {activeTab === "chat" && (
          <ChatView
            messages={messages}
            onMessagesChange={setMessages}
            status={status}
            tauriAvailable={tauriAvailable}
            webSearchEnabled={config?.web_search_enabled ?? true}
            onToggleWebSearch={() => {
              if (!config) return;
              const next = { ...config, web_search_enabled: !config.web_search_enabled };
              setConfig(next);
              if (tauriAvailable) {
                maiApi.saveConfig(next).then(setConfig).catch(() => {});
              }
            }}
          />
        )}
        {activeTab === "actions" && <PcActionsView />}
        {activeTab === "files" && <FilesSummaryView />}
        {activeTab === "studio" && <ImageStudioView />}
        {activeTab === "notes" && <NotesView notes={notes} onRefresh={refreshNotes} />}
        {activeTab === "brain" && (
          <BrainLinkView
            config={config}
            status={status}
            onConfigSaved={setConfig}
            onRefreshStatus={refreshStatus}
          />
        )}
      </div>

      <RightPanel status={status} tauriAvailable={tauriAvailable} />
    </div>
  );
}
export default App;
