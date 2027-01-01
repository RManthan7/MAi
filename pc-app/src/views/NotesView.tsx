import { AlertCircle, Pin, Plus, Search, Trash2 } from "lucide-react";
import { useState } from "react";
import { maiApi } from "../api";
import { ConfirmModal } from "../components/ConfirmModal";
import type { Note } from "../types";

interface NotesViewProps {
  notes: Note[];
  onRefresh: (query?: string) => Promise<void>;
}

export function NotesView({ notes, onRefresh }: NotesViewProps) {
  const [search, setSearch] = useState("");
  const [title, setTitle] = useState("");
  const [content, setContent] = useState("");
  const [category, setCategory] = useState("note");
  const [pinned, setPinned] = useState(false);
  const [editingId, setEditingId] = useState<string | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<Note | null>(null);
  const [error, setError] = useState<string | null>(null);

  const resetForm = () => {
    setTitle("");
    setContent("");
    setCategory("note");
    setPinned(false);
    setEditingId(null);
  };

  const handleSave = async () => {
    if (!title.trim() && !content.trim()) return;
    setError(null);
    try {
      if (editingId) {
        await maiApi.updateNote(editingId, title, content, category, pinned);
      } else {
        await maiApi.createNote(title, content, category, pinned);
      }
      resetForm();
      await onRefresh(search);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  };

  const handleDelete = async (id: string) => {
    setError(null);
    try {
      await maiApi.deleteNote(id);
      if (editingId === id) resetForm();
      await onRefresh(search);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  };

  const startEdit = (n: Note) => {
    setEditingId(n.id);
    setTitle(n.title);
    setContent(n.content);
    setCategory(n.category);
    setPinned(n.pinned);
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
        <div className="panel-heading">
          <span>{editingId ? "Edit Local Memory Note" : "New Local Memory Note"}</span>
          {editingId && (
            <button type="button" className="btn ghost" onClick={resetForm}>
              Cancel edit
            </button>
          )}
        </div>
        <div className="form-grid-2">
          <input
            className="input"
            placeholder="Title (e.g. Redmi 12 setup)"
            value={title}
            onChange={(e) => setTitle(e.target.value)}
          />
          <select
            className="select"
            value={category}
            onChange={(e) => setCategory(e.target.value)}
          >
            <option value="note">Note</option>
            <option value="reminder">Reminder</option>
            <option value="preference">Preference</option>
            <option value="task">Task</option>
          </select>
        </div>
        <textarea
          className="textarea"
          placeholder="Private detail stored in local SQLite (never sent to any cloud)…"
          value={content}
          onChange={(e) => setContent(e.target.value)}
        />
        <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center" }}>
          <label style={{ display: "flex", alignItems: "center", gap: 6, fontSize: 12.5, cursor: "pointer" }}>
            <input
              type="checkbox"
              checked={pinned}
              onChange={(e) => setPinned(e.target.checked)}
            />
            Pin for priority memory recall
          </label>
          <button type="button" className="btn primary" onClick={handleSave}>
            <Plus size={15} />
            {editingId ? "Update Note" : "Save Note"}
          </button>
        </div>
      </div>

      <div style={{ display: "flex", gap: 8, marginBottom: 12 }}>
        <input
          className="input"
          placeholder="Search local notes…"
          value={search}
          onChange={(e) => {
            setSearch(e.target.value);
            onRefresh(e.target.value).catch(() => {});
          }}
        />
        <button type="button" className="btn" onClick={() => onRefresh(search).catch(() => {})}>
          <Search size={15} />
          Search
        </button>
      </div>

      <div style={{ display: "flex", flexDirection: "column", gap: 10 }}>
        {notes.length === 0 ? (
          <div className="panel-card" style={{ color: "var(--text-muted)", fontSize: 13 }}>
            No saved local notes yet. Add reminders or preferences so MAi remembers them when Memory
            is toggled ON.
          </div>
        ) : (
          notes.map((n) => (
            <div className="note-item" key={n.id}>
              <div className="note-head">
                <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
                  {n.pinned && <Pin size={14} color="#4cd7f6" />}
                  <strong style={{ fontSize: 14 }}>{n.title || "Untitled"}</strong>
                  <span className="pill">{n.category}</span>
                </div>
                <div style={{ display: "flex", gap: 6 }}>
                  <button type="button" className="btn" onClick={() => startEdit(n)}>
                    Edit
                  </button>
                  <button
                    type="button"
                    className="btn danger"
                    onClick={() => setDeleteTarget(n)}
                  >
                    <Trash2 size={14} />
                  </button>
                </div>
              </div>
              <p style={{ fontSize: 13, color: "var(--text-muted)", whiteSpace: "pre-wrap" }}>
                {n.content}
              </p>
            </div>
          ))
        )}
      </div>

      {deleteTarget && (
        <ConfirmModal
          title="Delete local note?"
          description={`Remove "${deleteTarget.title || "Untitled"}" from local SQLite memory? This syncs to linked devices.`}
          confirmLabel="Delete"
          onCancel={() => setDeleteTarget(null)}
          onConfirm={() => {
            const id = deleteTarget.id;
            setDeleteTarget(null);
            handleDelete(id);
          }}
        />
      )}
    </div>
  );
}
