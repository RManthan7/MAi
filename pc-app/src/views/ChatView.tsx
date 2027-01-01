import { AlertCircle, ExternalLink, Globe, Send, Trash2 } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { maiApi } from "../api";
import { MarkdownView } from "../components/MarkdownView";
import { VoiceOrb } from "../components/VoiceOrb";
import type { ChatMessage, RuntimeStatus } from "../types";

interface ChatViewProps {
  messages: ChatMessage[];
  onMessagesChange: (next: ChatMessage[]) => void;
  status: RuntimeStatus | null;
  tauriAvailable: boolean;
  webSearchEnabled: boolean;
  onToggleWebSearch: () => void;
  conversationId: string | null;
  onConversationActivity: () => void;
}

const QUICK_CHIPS = [
  "Chrome khol do",
  "Today's weather in Mumbai",
  "Latest news tech",
  "Open VS Code",
  "Explain recursion simply",
];

export function ChatView({
  messages,
  onMessagesChange,
  status,
  tauriAvailable,
  webSearchEnabled,
  onToggleWebSearch,
  conversationId,
  onConversationActivity,
}: ChatViewProps) {
  const [input, setInput] = useState("");
  const [sending, setSending] = useState(false);
  const [streamingText, setStreamingText] = useState("");
  const [streamingModel, setStreamingModel] = useState("");
  const [error, setError] = useState<string | null>(null);
  const activeRequestRef = useRef<string | null>(null);
  const endRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    endRef.current?.scrollIntoView({ behavior: "smooth" });
  }, [messages, streamingText]);

  useEffect(() => {
    let unlisten: (() => void) | undefined;
    maiApi
      .onChatChunk((ev) => {
        if (ev.request_id !== activeRequestRef.current) return;
        if (ev.model) setStreamingModel(ev.model);
        if (ev.delta) {
          setStreamingText((prev) => prev + ev.delta);
        }
      })
      .then((fn) => {
        unlisten = fn;
      })
      .catch(() => {});

    return () => {
      if (unlisten) unlisten();
    };
  }, []);

  const sendMessage = async (textOverride?: string) => {
    const text = (textOverride ?? input).trim();
    if (!text || sending) return;
    setError(null);
    setInput("");

    const userMsg: ChatMessage = {
      id: `u-${Date.now()}`,
      role: "user",
      content: text,
      source: "local",
      created_at: Date.now(),
    };
    const nextList = [...messages, userMsg];
    onMessagesChange(nextList);

    if (!tauriAvailable) {
      setError(
        "Desktop backend unavailable in plain browser view. Launch MAi with Tauri to chat with Ollama or run PC actions."
      );
      return;
    }

    const reqId = `req-${Date.now()}`;
    activeRequestRef.current = reqId;
    setSending(true);
    setStreamingText("");
    setStreamingModel("");

    try {
      const res = await maiApi.sendChatStream(reqId, text, conversationId ?? undefined, webSearchEnabled);
      const assistantMsg: ChatMessage = {
        id: `a-${Date.now()}`,
        role: "assistant",
        content: res.reply,
        source: res.model,
        created_at: Date.now(),
        sources: res.sources ?? [],
      };
      onMessagesChange([...nextList, assistantMsg]);
      onConversationActivity();
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      activeRequestRef.current = null;
      setSending(false);
      setStreamingText("");
      setStreamingModel("");
    }
  };

  const clearHistory = async () => {
    setError(null);
    if (tauriAvailable) {
      try {
        await maiApi.clearChatMessages();
      } catch (e) {
        setError(e instanceof Error ? e.message : String(e));
        return;
      }
    }
    onMessagesChange([]);
  };

  return (
    <div className="chat-wrap">
      <div className="chat-messages">
        {error && (
          <div className="banner error">
            <AlertCircle size={16} />
            <span>{error}</span>
          </div>
        )}

        {messages.length === 0 && !sending ? (
          <div className="chat-empty">
            <VoiceOrb
              state="idle"
              title="MAi Ready"
              onClick={() => document.getElementById("chat-input")?.focus()}
            />
            <h2>MAi is ready — local &amp; optional live web</h2>
            <p>
              {status?.ollama_online
                ? `Connected to local Ollama (${status.active_model || "no model selected"}). Toggle the globe icon for live zero-API-key web search.`
                : "Instant PC commands and zero-API-key web lookups work even before Ollama starts."}
            </p>
            <div className="chips-row">
              {QUICK_CHIPS.map((chip) => (
                <button
                  key={chip}
                  type="button"
                  className="chip"
                  onClick={() => sendMessage(chip)}
                >
                  {chip}
                </button>
              ))}
            </div>
          </div>
        ) : (
          <>
            {messages.map((m) => (
              <div className={`msg-row ${m.role}`} key={m.id}>
                <div className="msg-bubble">
                  {m.role === "assistant" ? (
                    <MarkdownView content={m.content} />
                  ) : (
                    <span>{m.content}</span>
                  )}
                  {m.sources && m.sources.length > 0 && (
                    <div
                      style={{
                        display: "flex",
                        flexWrap: "wrap",
                        gap: 6,
                        marginTop: 10,
                        paddingTop: 8,
                        borderTop: "1px solid var(--border)",
                      }}
                    >
                      {m.sources.map((src, si) => (
                        <a
                          key={si}
                          href={src.url}
                          target="_blank"
                          rel="noreferrer"
                          className="pill cyan"
                          style={{ textDecoration: "none", maxWidth: 260, overflow: "hidden", textOverflow: "ellipsis" }}
                          title={src.snippet || src.url}
                        >
                          <ExternalLink size={11} />
                          <span style={{ overflow: "hidden", textOverflow: "ellipsis" }}>{src.title}</span>
                        </a>
                      ))}
                    </div>
                  )}
                </div>
                <span className="msg-meta">
                  {m.role === "user" ? "You" : `MAi • ${m.source || "local"}`}
                </span>
              </div>
            ))}

            {sending && (
              <div className="msg-row assistant">
                <div className="msg-bubble">
                  {streamingText ? (
                    <MarkdownView content={streamingText} />
                  ) : (
                    <span style={{ color: "var(--text-muted)" }}>
                      {webSearchEnabled ? "Thinking / checking web…" : "Thinking locally…"}
                    </span>
                  )}
                </div>
                <span className="msg-meta">
                  MAi • {streamingModel || status?.active_model || "local"}
                </span>
              </div>
            )}
          </>
        )}
        <div ref={endRef} />
      </div>

      <div className="chat-composer">
        <div className="composer-box">
          <VoiceOrb
            compact
            state={sending ? "thinking" : "idle"}
            title={sending ? "Thinking…" : "Focus prompt"}
            onClick={() => document.getElementById("chat-input")?.focus()}
          />
          <textarea
            id="chat-input"
            className="composer-input"
            rows={1}
            placeholder={
              webSearchEnabled
                ? "Ask anything (Web Search ON) or run a command…"
                : "Ask MAi offline or type a command…"
            }
            value={input}
            onChange={(e) => setInput(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Enter" && !e.shiftKey) {
                e.preventDefault();
                sendMessage();
              }
            }}
          />
          <button
            type="button"
            className={`btn ${webSearchEnabled ? "primary" : "ghost"}`}
            style={{ padding: "7px 10px" }}
            title={webSearchEnabled ? "Live Web Search ON (zero API key)" : "Live Web Search OFF (100% offline)"}
            onClick={onToggleWebSearch}
            id="toggle-web-search-btn"
          >
            <Globe size={15} />
          </button>
          {messages.length > 0 && (
            <button
              type="button"
              className="btn ghost"
              title="Clear chat history"
              onClick={clearHistory}
              disabled={sending}
            >
              <Trash2 size={16} />
            </button>
          )}
          <button
            type="button"
            className="btn primary"
            onClick={() => sendMessage()}
            disabled={sending || !input.trim()}
          >
            <Send size={15} />
            Send
          </button>
        </div>
      </div>
    </div>
  );
}
