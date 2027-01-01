import {
  AlertCircle,
  CheckCircle2,
  FileText,
  RefreshCw,
  Search,
  Share2,
  Sparkles,
  Trash2,
} from "lucide-react";
import { useCallback, useEffect, useState } from "react";
import { maiApi } from "../api";
import { MarkdownView } from "../components/MarkdownView";
import type { FileEntry, FileSummary, SharedFileInfo } from "../types";

export function FilesSummaryView() {
  const [query, setQuery] = useState("");
  const [extension, setExtension] = useState("");
  const [results, setResults] = useState<FileEntry[]>([]);
  const [shared, setShared] = useState<SharedFileInfo[]>([]);
  const [selectedSummary, setSelectedSummary] = useState<FileSummary | null>(null);
  const [loading, setLoading] = useState(false);
  const [summarizing, setSummarizing] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const loadShared = useCallback(async () => {
    try {
      const list = await maiApi.listSharedFiles();
      setShared(list);
    } catch {
      // Ignore outside Tauri
    }
  }, []);

  useEffect(() => {
    loadShared();
  }, [loadShared]);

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

  const shareFile = async (file: FileEntry) => {
    setError(null);
    setNotice(null);
    try {
      const info = await maiApi.sharePcFile(file.path);
      setNotice(`Shared "${info.name}" — ready to download on Android over port 48880.`);
      await loadShared();
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  };

  const removeShared = async (name: string) => {
    setError(null);
    try {
      await maiApi.removeSharedFile(name);
      await loadShared();
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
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

  const formatBytes = (bytes: number) => {
    if (bytes >= 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
    return `${(bytes / 1024).toFixed(1)} KB`;
  };

  return (
    <div className="view-scroll">
      {error && (
        <div className="banner error">
          <AlertCircle size={16} />
          <span>{error}</span>
        </div>
      )}
      {notice && (
        <div className="banner ok">
          <CheckCircle2 size={16} />
          <span>{notice}</span>
        </div>
      )}

      <div className="panel-card" style={{ marginBottom: 16 }}>
        <div className="panel-heading">
          <span>Universal Shared Queue (Phone ↔ PC — APK, ZIP, Mods, OBB, Any File)</span>
          <button type="button" className="btn ghost" onClick={loadShared}>
            <RefreshCw size={13} />
            Refresh
          </button>
        </div>
        {shared.length === 0 ? (
          <p style={{ fontSize: 12.5, color: "var(--text-muted)" }}>
            No shared files yet. Send any file from Android (Actions → File Share) or click{" "}
            <strong>Send to Phone</strong> on any search result below.
          </p>
        ) : (
          <div style={{ display: "flex", flexDirection: "column", gap: 8 }}>
            {shared.map((item) => (
              <div className="toggle-row" key={item.name}>
                <div style={{ minWidth: 0 }}>
                  <div style={{ fontWeight: 600, fontSize: 13, overflow: "hidden", textOverflow: "ellipsis" }}>
                    {item.name}
                  </div>
                  <div style={{ fontSize: 11, color: "var(--text-muted)", fontFamily: "var(--mono)" }}>
                    {formatBytes(item.size_bytes)} • {item.content_type}
                  </div>
                </div>
                <button type="button" className="btn danger" onClick={() => removeShared(item.name)}>
                  <Trash2 size={13} />
                </button>
              </div>
            ))}
          </div>
        )}
      </div>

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
            placeholder="Ext (apk, zip, md)"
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
          Search Desktop, Documents, or Downloads to summarize text files or share any file (including
          APKs, ZIPs, and game mods) to your Redmi phone.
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
                <div style={{ display: "flex", gap: 6, flexWrap: "wrap" }}>
                  <button type="button" className="btn" onClick={() => shareFile(file)}>
                    <Share2 size={13} />
                    Send to Phone
                  </button>
                  {file.readable_text && (
                    <>
                      <button type="button" className="btn" disabled={summarizing} onClick={() => summarize(file, false)}>
                        Quick Summary
                      </button>
                      <button type="button" className="btn primary" disabled={summarizing} onClick={() => summarize(file, true)}>
                        <Sparkles size={14} />
                        AI Summary
                      </button>
                    </>
                  )}
                </div>
              </div>
              <div style={{ fontSize: 11.5, color: "var(--text-muted)", fontFamily: "var(--mono)" }}>
                {file.path} • {formatBytes(file.size_bytes)}
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
