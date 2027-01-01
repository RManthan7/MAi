import { AlertCircle, FileText, Search, Sparkles } from "lucide-react";
import { useState } from "react";
import { maiApi } from "../api";
import { MarkdownView } from "../components/MarkdownView";
import type { FileEntry, FileSummary } from "../types";

export function FilesSummaryView() {
  const [query, setQuery] = useState("");
  const [extension, setExtension] = useState("");
  const [results, setResults] = useState<FileEntry[]>([]);
  const [selectedSummary, setSelectedSummary] = useState<FileSummary | null>(null);
  const [loading, setLoading] = useState(false);
  const [summarizing, setSummarizing] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const runSearch = async () => {
    setError(null);
    setLoading(true);
    try {
      const files = await maiApi.searchFiles(query, extension);
      setResults(files);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setLoading(false);
    }
  };

  const summarize = async (file: FileEntry, useOllama: boolean) => {
    setError(null);
    setSummarizing(true);
    try {
      const sum = await maiApi.summarizeFile(file.path, useOllama);
      setSelectedSummary(sum);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setSummarizing(false);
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

      <div className="panel-card" style={{ marginBottom: 16 }}>
        <div className="panel-heading">Search Desktop, Documents &amp; Downloads</div>
        <div style={{ display: "flex", gap: 8, flexWrap: "wrap" }}>
          <input
            className="input"
            style={{ flex: 2, minWidth: 180 }}
            placeholder="Filename keyword (leave empty for recent files)…"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            onKeyDown={(e) => e.key === "Enter" && runSearch()}
          />
          <input
            className="input"
            style={{ flex: 1, minWidth: 100 }}
            placeholder="Extension (md, txt, py)"
            value={extension}
            onChange={(e) => setExtension(e.target.value)}
            onKeyDown={(e) => e.key === "Enter" && runSearch()}
          />
          <button type="button" className="btn primary" onClick={runSearch} disabled={loading}>
            <Search size={15} />
            {loading ? "Searching…" : "Search"}
          </button>
        </div>
      </div>

      {selectedSummary && (
        <div className="panel-card" style={{ marginBottom: 16, borderColor: "rgba(76,215,246,0.35)" }}>
          <div className="panel-heading">
            <span>Summary: {selectedSummary.name}</span>
            <span>
              {selectedSummary.line_count} lines • {selectedSummary.char_count} chars
            </span>
          </div>
          <MarkdownView content={selectedSummary.summary} />
        </div>
      )}

      <div className="section-title">Matches ({results.length})</div>
      {results.length === 0 ? (
        <div className="panel-card" style={{ color: "var(--text-muted)", fontSize: 13 }}>
          Search to list files inside your approved user folders (Desktop, Documents, Downloads).
          Files outside these folders are blocked for safety.
        </div>
      ) : (
        <div style={{ display: "flex", flexDirection: "column", gap: 8 }}>
          {results.map((file) => (
            <div className="note-item" key={file.path}>
              <div className="note-head">
                <div style={{ display: "flex", alignItems: "center", gap: 8, minWidth: 0 }}>
                  <FileText size={16} color="#4cd7f6" />
                  <span style={{ fontWeight: 600, overflow: "hidden", textOverflow: "ellipsis" }}>
                    {file.name}
                  </span>
                  <span className="pill">{file.folder}</span>
                </div>
                <div style={{ display: "flex", gap: 6 }}>
                  {file.readable_text && (
                    <>
                      <button
                        type="button"
                        className="btn"
                        disabled={summarizing}
                        onClick={() => summarize(file, false)}
                      >
                        Quick Summary
                      </button>
                      <button
                        type="button"
                        className="btn primary"
                        disabled={summarizing}
                        onClick={() => summarize(file, true)}
                      >
                        <Sparkles size={14} />
                        AI Summary
                      </button>
                    </>
                  )}
                </div>
              </div>
              <div style={{ fontSize: 11.5, color: "var(--text-muted)", fontFamily: "var(--mono)" }}>
                {file.path} • {(file.size_bytes / 1024).toFixed(1)} KB
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
