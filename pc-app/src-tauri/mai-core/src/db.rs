use rusqlite::{params, Connection};
use serde::{Deserialize, Serialize};
use std::path::Path;
use std::sync::Mutex;
use uuid::Uuid;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Note {
    pub id: String,
    pub title: String,
    pub content: String,
    #[serde(default = "default_category")]
    pub category: String,
    #[serde(default)]
    pub pinned: bool,
    pub created_at: i64,
    pub updated_at: i64,
    #[serde(default)]
    pub deleted: bool,
}

fn default_category() -> String {
    "note".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ChatMessage {
    pub id: String,
    pub role: String, // "user" | "assistant" | "system"
    pub content: String,
    #[serde(default)]
    pub source: String, // "ollama" | "action" | "pc" | "local"
    pub created_at: i64,
}

pub struct Database {
    conn: Mutex<Connection>,
}

impl Database {
    pub fn open(path: &Path) -> Result<Self, String> {
        let conn = Connection::open(path)
            .map_err(|e| format!("Failed to open SQLite DB at {}: {e}", path.display()))?;
        let db = Self {
            conn: Mutex::new(conn),
        };
        db.migrate()?;
        Ok(db)
    }

    #[cfg(test)]
    pub fn open_in_memory() -> Result<Self, String> {
        let conn = Connection::open_in_memory()
            .map_err(|e| format!("Failed to open in-memory SQLite DB: {e}"))?;
        let db = Self {
            conn: Mutex::new(conn),
        };
        db.migrate()?;
        Ok(db)
    }

    fn migrate(&self) -> Result<(), String> {
        let conn = self.conn.lock().expect("db lock poisoned");
        conn.execute_batch(
            r#"
            PRAGMA journal_mode = WAL;
            CREATE TABLE IF NOT EXISTS notes (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                content TEXT NOT NULL,
                category TEXT NOT NULL DEFAULT 'note',
                pinned INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                deleted INTEGER NOT NULL DEFAULT 0
            );
            CREATE TABLE IF NOT EXISTS chat_messages (
                id TEXT PRIMARY KEY,
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                source TEXT NOT NULL DEFAULT 'local',
                created_at INTEGER NOT NULL
            );
            CREATE INDEX IF NOT EXISTS idx_notes_updated ON notes(updated_at DESC);
            CREATE INDEX IF NOT EXISTS idx_chat_created ON chat_messages(created_at ASC);
            "#,
        )
        .map_err(|e| format!("Database migration failed: {e}"))
    }

    fn now_ms() -> i64 {
        chrono::Utc::now().timestamp_millis()
    }

    pub fn list_notes(&self, query: Option<&str>, include_deleted: bool) -> Result<Vec<Note>, String> {
        let conn = self.conn.lock().expect("db lock poisoned");
        let q = query.unwrap_or("").trim();
        let mut results = Vec::new();

        let map_row = |row: &rusqlite::Row<'_>| -> rusqlite::Result<Note> {
            Ok(Note {
                id: row.get(0)?,
                title: row.get(1)?,
                content: row.get(2)?,
                category: row.get(3)?,
                pinned: row.get::<_, i64>(4)? != 0,
                created_at: row.get(5)?,
                updated_at: row.get(6)?,
                deleted: row.get::<_, i64>(7)? != 0,
            })
        };

        if q.is_empty() {
            let sql = if include_deleted {
                "SELECT id, title, content, category, pinned, created_at, updated_at, deleted FROM notes ORDER BY pinned DESC, updated_at DESC"
            } else {
                "SELECT id, title, content, category, pinned, created_at, updated_at, deleted FROM notes WHERE deleted = 0 ORDER BY pinned DESC, updated_at DESC"
            };
            let mut stmt = conn.prepare(sql).map_err(|e| e.to_string())?;
            let rows = stmt.query_map([], map_row).map_err(|e| e.to_string())?;
            for r in rows {
                results.push(r.map_err(|e| e.to_string())?);
            }
        } else {
            let pattern = format!("%{q}%");
            let sql = if include_deleted {
                "SELECT id, title, content, category, pinned, created_at, updated_at, deleted FROM notes WHERE (title LIKE ?1 OR content LIKE ?1 OR category LIKE ?1) ORDER BY pinned DESC, updated_at DESC"
            } else {
                "SELECT id, title, content, category, pinned, created_at, updated_at, deleted FROM notes WHERE deleted = 0 AND (title LIKE ?1 OR content LIKE ?1 OR category LIKE ?1) ORDER BY pinned DESC, updated_at DESC"
            };
            let mut stmt = conn.prepare(sql).map_err(|e| e.to_string())?;
            let rows = stmt.query_map(params![pattern], map_row).map_err(|e| e.to_string())?;
            for r in rows {
                results.push(r.map_err(|e| e.to_string())?);
            }
        }
        Ok(results)
    }

    pub fn create_note(&self, title: String, content: String, category: String, pinned: bool) -> Result<Note, String> {
        let now = Self::now_ms();
        let note = Note {
            id: Uuid::new_v4().to_string(),
            title: title.trim().to_string(),
            content: content.trim().to_string(),
            category: if category.trim().is_empty() { "note".to_string() } else { category.trim().to_lowercase() },
            pinned,
            created_at: now,
            updated_at: now,
            deleted: false,
        };
        let conn = self.conn.lock().expect("db lock poisoned");
        conn.execute(
            "INSERT INTO notes (id, title, content, category, pinned, created_at, updated_at, deleted) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, 0)",
            params![note.id, note.title, note.content, note.category, note.pinned as i64, note.created_at, note.updated_at],
        )
        .map_err(|e| format!("Failed to create note: {e}"))?;
        Ok(note)
    }

    pub fn update_note(&self, id: &str, title: String, content: String, category: String, pinned: bool) -> Result<Note, String> {
        let now = Self::now_ms();
        let conn = self.conn.lock().expect("db lock poisoned");
        let changed = conn.execute(
            "UPDATE notes SET title = ?1, content = ?2, category = ?3, pinned = ?4, updated_at = ?5, deleted = 0 WHERE id = ?6",
            params![title.trim(), content.trim(), category.trim().to_lowercase(), pinned as i64, now, id],
        )
        .map_err(|e| format!("Failed to update note: {e}"))?;
        if changed == 0 {
            return Err("Note not found".to_string());
        }
        conn.query_row(
            "SELECT id, title, content, category, pinned, created_at, updated_at, deleted FROM notes WHERE id = ?1",
            params![id],
            |row| {
                Ok(Note {
                    id: row.get(0)?,
                    title: row.get(1)?,
                    content: row.get(2)?,
                    category: row.get(3)?,
                    pinned: row.get::<_, i64>(4)? != 0,
                    created_at: row.get(5)?,
                    updated_at: row.get(6)?,
                    deleted: row.get::<_, i64>(7)? != 0,
                })
            },
        )
        .map_err(|e| e.to_string())
    }

    pub fn delete_note(&self, id: &str) -> Result<bool, String> {
        let now = Self::now_ms();
        let conn = self.conn.lock().expect("db lock poisoned");
        // Soft-delete tombstone so deletions propagate across phone/PC sync
        let changed = conn
            .execute(
                "UPDATE notes SET deleted = 1, updated_at = ?1 WHERE id = ?2",
                params![now, id],
            )
            .map_err(|e| format!("Failed to delete note: {e}"))?;
        Ok(changed > 0)
    }

    /// Last-write-wins merge for Android <-> PC SQLite synchronization.
    pub fn sync_notes(&self, incoming: &[Note]) -> Result<(Vec<Note>, usize), String> {
        let conn = self.conn.lock().expect("db lock poisoned");
        let mut applied = 0usize;
        for note in incoming {
            let existing: Option<i64> = conn
                .query_row(
                    "SELECT updated_at FROM notes WHERE id = ?1",
                    params![note.id],
                    |r| r.get(0),
                )
                .ok();
            let should_write = match existing {
                None => true,
                Some(ts) => note.updated_at > ts,
            };
            if should_write {
                conn.execute(
                    r#"
                    INSERT INTO notes (id, title, content, category, pinned, created_at, updated_at, deleted)
                    VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)
                    ON CONFLICT(id) DO UPDATE SET
                        title = excluded.title,
                        content = excluded.content,
                        category = excluded.category,
                        pinned = excluded.pinned,
                        updated_at = excluded.updated_at,
                        deleted = excluded.deleted
                    "#,
                    params![
                        note.id,
                        note.title,
                        note.content,
                        note.category,
                        note.pinned as i64,
                        note.created_at,
                        note.updated_at,
                        note.deleted as i64
                    ],
                )
                .map_err(|e| format!("Sync upsert failed: {e}"))?;
                applied += 1;
            }
        }
        drop(conn);
        let merged = self.list_notes(None, true)?;
        Ok((merged, applied))
    }

    /// Retrieves top pinned/recent/relevant notes to inject into system prompt when memory is enabled.
    pub fn recall_notes_for_prompt(&self, user_query: &str, limit: usize) -> Result<Vec<Note>, String> {
        let all = self.list_notes(None, false)?;
        if all.is_empty() {
            return Ok(Vec::new());
        }
        let terms: Vec<String> = user_query
            .to_lowercase()
            .split_whitespace()
            .filter(|t| t.len() >= 3)
            .map(|t| t.to_string())
            .collect();

        let mut scored: Vec<(i32, Note)> = all
            .into_iter()
            .map(|n| {
                let hay = format!("{} {} {}", n.title, n.content, n.category).to_lowercase();
                let mut score = if n.pinned { 10 } else { 0 };
                for term in &terms {
                    if hay.contains(term) {
                        score += 5;
                    }
                }
                (score, n)
            })
            .collect();

        scored.sort_by(|a, b| b.0.cmp(&a.0).then_with(|| b.1.updated_at.cmp(&a.1.updated_at)));
        Ok(scored.into_iter().take(limit).map(|(_, n)| n).collect())
    }

    pub fn list_messages(&self, limit: usize) -> Result<Vec<ChatMessage>, String> {
        let conn = self.conn.lock().expect("db lock poisoned");
        let mut stmt = conn
            .prepare("SELECT id, role, content, source, created_at FROM chat_messages ORDER BY created_at DESC LIMIT ?1")
            .map_err(|e| e.to_string())?;
        let rows = stmt
            .query_map(params![limit as i64], |row| {
                Ok(ChatMessage {
                    id: row.get(0)?,
                    role: row.get(1)?,
                    content: row.get(2)?,
                    source: row.get(3)?,
                    created_at: row.get(4)?,
                })
            })
            .map_err(|e| e.to_string())?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r.map_err(|e| e.to_string())?);
        }
        out.reverse();
        Ok(out)
    }

    pub fn add_message(&self, role: &str, content: &str, source: &str) -> Result<ChatMessage, String> {
        let msg = ChatMessage {
            id: Uuid::new_v4().to_string(),
            role: role.to_string(),
            content: content.to_string(),
            source: source.to_string(),
            created_at: Self::now_ms(),
        };
        let conn = self.conn.lock().expect("db lock poisoned");
        conn.execute(
            "INSERT INTO chat_messages (id, role, content, source, created_at) VALUES (?1, ?2, ?3, ?4, ?5)",
            params![msg.id, msg.role, msg.content, msg.source, msg.created_at],
        )
        .map_err(|e| format!("Failed to store chat message: {e}"))?;
        Ok(msg)
    }

    pub fn clear_messages(&self) -> Result<(), String> {
        let conn = self.conn.lock().expect("db lock poisoned");
        conn.execute("DELETE FROM chat_messages", [])
            .map_err(|e| format!("Failed to clear chat history: {e}"))?;
        Ok(())
    }
}
