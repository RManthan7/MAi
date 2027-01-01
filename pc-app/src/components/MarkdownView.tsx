import { Check, Copy } from "lucide-react";
import { useState } from "react";

interface MarkdownViewProps {
  content: string;
}

/** Lightweight, zero-CDN markdown + fenced code block renderer (safe React nodes, no dangerouslySetInnerHTML). */
export function MarkdownView({ content }: MarkdownViewProps) {
  const [copiedIdx, setCopiedIdx] = useState<number | null>(null);

  const segments = content.split(/(```[\s\S]*?```)/g);

  const copyCode = async (code: string, idx: number) => {
    try {
      await navigator.clipboard.writeText(code);
      setCopiedIdx(idx);
      setTimeout(() => setCopiedIdx(null), 1600);
    } catch {
      // Clipboard may be restricted in headless contexts
    }
  };

  return (
    <div className="md-body">
      {segments.map((seg, i) => {
        if (seg.startsWith("```") && seg.endsWith("```")) {
          const inner = seg.slice(3, -3);
          const firstNewline = inner.indexOf("\n");
          const lang = firstNewline >= 0 ? inner.slice(0, firstNewline).trim() : "code";
          const code = firstNewline >= 0 ? inner.slice(firstNewline + 1) : inner;
          return (
            <div className="code-block" key={i}>
              <div className="code-head">
                <span>{lang || "text"}</span>
                <button
                  type="button"
                  className="btn ghost"
                  style={{ padding: "2px 6px", fontSize: 11 }}
                  onClick={() => copyCode(code, i)}
                >
                  {copiedIdx === i ? <Check size={12} /> : <Copy size={12} />}
                  {copiedIdx === i ? "Copied" : "Copy"}
                </button>
              </div>
              <pre>
                <code>{code}</code>
              </pre>
            </div>
          );
        }

        const lines = seg.split("\n");
        return (
          <div key={i}>
            {lines.map((line, li) => {
              const trimmed = line.trim();
              if (!trimmed) {
                return <div key={li} style={{ height: 6 }} />;
              }
              if (trimmed.startsWith("- ") || trimmed.startsWith("• ") || trimmed.startsWith("* ")) {
                return (
                  <div key={li} style={{ display: "flex", gap: 6, marginLeft: 4 }}>
                    <span style={{ color: "var(--cyan)" }}>•</span>
                    <span>{renderInline(trimmed.slice(2))}</span>
                  </div>
                );
              }
              return <p key={li}>{renderInline(line)}</p>;
            })}
          </div>
        );
      })}
    </div>
  );
}

function renderInline(text: string) {
  const parts = text.split(/(`[^`]+`|\*\*[^*]+\*\*)/g);
  return parts.map((part, idx) => {
    if (part.startsWith("`") && part.endsWith("`")) {
      return (
        <code className="inline" key={idx}>
          {part.slice(1, -1)}
        </code>
      );
    }
    if (part.startsWith("**") && part.endsWith("**")) {
      return <strong key={idx}>{part.slice(2, -2)}</strong>;
    }
    return <span key={idx}>{part}</span>;
  });
}
