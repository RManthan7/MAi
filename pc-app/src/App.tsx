import { PanelRightClose, PanelRightOpen } from "lucide-react";
import { useCallback, useEffect, useState } from "react";
import { isTauriRuntime, maiApi } from "./api";
import { RightPanel } from "./components/RightPanel";
import { Sidebar } from "./components/Sidebar";
import type { AppConfig, ChatMessage, Conversation, NavTab, Note, RuntimeStatus } from "./types";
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
  const [conversations, setConversations] = useState<Conversation[]>([]);
  const [activeConversationId, setActiveConversationId] = useState<string | null>(null);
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

  const refreshConversations = useCallback(
    async (query?: string) => {
      if (!tauriAvailable) return [];
      const list = await maiApi.listConversations(query);
      setConversations(list);
      return list;
    },
    [tauriAvailable]
  );

  const openConversation = useCallback(
    async (id: string) => {
      setActiveConversationId(id);
      setActiveTab("chat");
      if (!tauriAvailable) return;
      try {
        const msgs = await maiApi.listChatMessages(id, 100);
        setMessages(msgs);
      } catch {
        setMessages([]);
      }
    },
    [tauriAvailable]
  );

  const startNewChat = useCallback(async () => {
    setActiveTab("chat");
    if (!tauriAvailable) {
      setActiveConversationId(null);
      setMessages([]);
      return;
    }
    try {
      const conv = await maiApi.createConversation();
      setActiveConversationId(conv.id);
      setMessages([]);
      await refreshConversations();
    } catch {
      setActiveConversationId(null);
      setMessages([]);
    }
  }, [tauriAvailable, refreshConversations]);

  useEffect(() => {
    if (!tauriAvailable) return;
    maiApi.getConfig().then(setConfig).catch(() => {});
    refreshNotes().catch(() => {});
    refreshStatus();
    refreshConversations()
      .then((list) => {
        if (list.length > 0) {
          setActiveConversationId(list[0].id);
          maiApi.listChatMessages(list[0].id, 100).then(setMessages).catch(() => {});
        }
      })
      .catch(() => {});

    const timer = window.setInterval(refreshStatus, 4000);
    return () => window.clearInterval(timer);
  }, [tauriAvailable, refreshNotes, refreshStatus, refreshConversations]);

  return (
    <div className={`app-shell ${rightOpen ? "" : "right-collapsed"}`}>
      <Sidebar
        activeTab={activeTab}
        onSelect={setActiveTab}
        status={status}
        conversations={conversations}
        activeConversationId={activeConversationId}
        onNewChat={startNewChat}
        onSelectConversation={openConversation}
        onRenameConversation={async (id, title) => {
          await maiApi.renameConversation(id, title);
          await refreshConversations();
        }}
        onPinConversation={async (id, pinned) => {
          await maiApi.pinConversation(id, pinned);
          await refreshConversations();
        }}
        onDeleteConversation={async (id) => {
          await maiApi.deleteConversation(id);
          const list = await refreshConversations();
          if (activeConversationId === id) {
            if (list.length > 0) await openConversation(list[0].id);
            else {
              setActiveConversationId(null);
              setMessages([]);
            }
          }
        }}
        onSearchConversations={(q) => refreshConversations(q).catch(() => {})}
      />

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
            conversationId={activeConversationId}
            onConversationActivity={() => refreshConversations().catch(() => {})}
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
