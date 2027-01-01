import { AlertCircle, Send, Trash2 } from "lucide-react";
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
}

const QUICK_CHIPS = [
  "Chrome khol do",
  "Open VS Code",
  "Volume up",
  "Summarize my day plan",
  "Explain recursion simply",
];

export function ChatView({
  messages,
  onMessagesChange,
  status,
  tauriAvailable,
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
      const res = await maiApi.sendChatStream(reqId, text);
      const assistantMsg: ChatMessage = {
        id: `a-${Date.now()}`,
        role: "assistant",
        content: res.reply,
        source: res.model,
        created_at: Date.now(),
      };
      onMessagesChange([...nextList, assistantMsg]);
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
            <h2>MAi is ready — 100% offline</h2>
            <p>
              {status?.ollama_online
                ? `Connected to local Ollama (${status.active_model || "no model selected"}). Try a quick PC action or ask anything.`
                : "Instant PC commands work even when Ollama is offline. Start Ollama locally with qwen2.5:1.5b for full AI chat."}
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
                    <span style={{ color: "var(--text-muted)" }}>Thinking locally…</span>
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
            placeholder="Ask MAi or type a command (e.g. Chrome khol do, volume up)…"
            value={input}
            onChange={(e) => setInput(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Enter" && !e.shiftKey) {
                e.preventDefault();
                sendMessage();
              }
            }}
          />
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
