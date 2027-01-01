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
pub struct Conversation {
    pub id: String,
    pub title: String,
    pub pinned: bool,
    pub created_at: i64,
    pub updated_at: i64,
    #[serde(default)]
    pub message_count: usize,
    #[serde(default)]
    pub last_preview: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ChatMessage {
    pub id: String,
    #[serde(default)]
    pub conversation_id: String,
    pub role: String, // "user" | "assistant" | "system"
    pub content: String,
    #[serde(default)]
    pub source: String,
    #[serde(default)]
    pub sources_json: String,
    pub created_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MemoryHit {
    pub entity_type: String, // "message" | "note"
    pub entity_id: String,
    pub conversation_id: String,
    pub title: String,
    pub content: String,
    pub created_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MemoryStats {
    pub fts_engine: String,
    pub conversation_count: usize,
    pub message_count: usize,
    pub note_count: usize,
    pub indexed_count: usize,
}

pub fn auto_title_from_text(text: &str) -> String {
    let cleaned = text.split_whitespace().collect::<Vec<_>>().join(" ");
    if cleaned.is_empty() {
        return "New Chat".to_string();
    }
    if cleaned.chars().count() <= 38 {
        cleaned
    } else {
        let mut s: String = cleaned.chars().take(36).collect();
        s.push('…');
        s
    }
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
            CREATE TABLE IF NOT EXISTS conversations (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                pinned INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS chat_messages (
                id TEXT PRIMARY KEY,
                conversation_id TEXT NOT NULL DEFAULT 'default',
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                source TEXT NOT NULL DEFAULT 'local',
                sources_json TEXT NOT NULL DEFAULT '[]',
                created_at INTEGER NOT NULL
            );
            CREATE INDEX IF NOT EXISTS idx_notes_updated ON notes(updated_at DESC);
            CREATE INDEX IF NOT EXISTS idx_conv_updated ON conversations(pinned DESC, updated_at DESC);
            CREATE INDEX IF NOT EXISTS idx_chat_created ON chat_messages(created_at ASC);
            "#,
        )
        .map_err(|e| format!("Database migration failed: {e}"))?;

        // Non-destructive column upgrades for existing DBs created before v1.1.0
        let _ = conn.execute("ALTER TABLE chat_messages ADD COLUMN conversation_id TEXT NOT NULL DEFAULT 'default'", []);
        let _ = conn.execute("ALTER TABLE chat_messages ADD COLUMN sources_json TEXT NOT NULL DEFAULT '[]'", []);
        let _ = conn.execute("CREATE INDEX IF NOT EXISTS idx_chat_conv ON chat_messages(conversation_id, created_at ASC)", []);

        // Create FTS5 full-text memory index (bundled rusqlite always includes FTS5)
        conn.execute_batch(
            r#"
            CREATE VIRTUAL TABLE IF NOT EXISTS memory_fts USING fts5(
                entity_type,
                entity_id UNINDEXED,
                conv_id UNINDEXED,
                title,
                body,
                created_at UNINDEXED,
                tokenize='porter unicode61'
            );
            "#,
        )
        .map_err(|e| format!("FTS5 virtual table creation failed: {e}"))?;

        // Ensure orphaned legacy messages belong to a valid conversation row
        let orphan_count: i64 = conn
            .query_row(
                "SELECT COUNT(*) FROM chat_messages WHERE conversation_id = 'default'",
                [],
                |r| r.get(0),
            )
            .unwrap_or(0);
        if orphan_count > 0 {
            let now = Self::now_ms();
            let _ = conn.execute(
                "INSERT OR IGNORE INTO conversations (id, title, pinned, created_at, updated_at) VALUES ('default', 'Previous Chat', 0, ?1, ?1)",
                params![now],
            );
        }

        // Backfill FTS5 index if empty while messages/notes already exist
        let fts_count: i64 = conn
            .query_row("SELECT COUNT(*) FROM memory_fts", [], |r| r.get(0))
            .unwrap_or(0);
        if fts_count == 0 {
            let _ = conn.execute(
                "INSERT INTO memory_fts (entity_type, entity_id, conv_id, title, body, created_at)
                 SELECT 'note', id, '', title, content, updated_at FROM notes WHERE deleted = 0",
                [],
            );
            let _ = conn.execute(
                "INSERT INTO memory_fts (entity_type, entity_id, conv_id, title, body, created_at)
                 SELECT 'message', id, conversation_id, role, content, created_at FROM chat_messages",
                [],
            );
        }

        Ok(())
    }

    fn now_ms() -> i64 {
        chrono::Utc::now().timestamp_millis()
    }

    fn fts_upsert(conn: &Connection, entity_type: &str, entity_id: &str, conv_id: &str, title: &str, body: &str, created_at: i64) {
        let _ = conn.execute(
            "DELETE FROM memory_fts WHERE entity_type = ?1 AND entity_id = ?2",
            params![entity_type, entity_id],
        );
        if !title.trim().is_empty() || !body.trim().is_empty() {
            let _ = conn.execute(
                "INSERT INTO memory_fts (entity_type, entity_id, conv_id, title, body, created_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
                params![entity_type, entity_id, conv_id, title, body, created_at],
            );
        }
    }

    // --- Conversations ---

    pub fn create_conversation(&self, title: Option<&str>) -> Result<Conversation, String> {
        let now = Self::now_ms();
        let conv = Conversation {
            id: Uuid::new_v4().to_string(),
            title: title
                .map(|t| t.trim())
                .filter(|t| !t.is_empty())
                .unwrap_or("New Chat")
                .to_string(),
            pinned: false,
            created_at: now,
            updated_at: now,
            message_count: 0,
            last_preview: String::new(),
        };
        let conn = self.conn.lock().expect("db lock poisoned");
        conn.execute(
            "INSERT INTO conversations (id, title, pinned, created_at, updated_at) VALUES (?1, ?2, 0, ?3, ?4)",
            params![conv.id, conv.title, conv.created_at, conv.updated_at],
        )
        .map_err(|e| format!("Failed to create conversation: {e}"))?;
        Ok(conv)
    }

    pub fn ensure_conversation(&self, conv_id: Option<&str>) -> Result<String, String> {
        if let Some(id) = conv_id.map(|s| s.trim()).filter(|s| !s.is_empty()) {
            let conn = self.conn.lock().expect("db lock poisoned");
            let exists: bool = conn
                .query_row("SELECT 1 FROM conversations WHERE id = ?1", params![id], |_| Ok(true))
                .unwrap_or(false);
            if exists {
                return Ok(id.to_string());
            }
            let now = Self::now_ms();
            conn.execute(
                "INSERT INTO conversations (id, title, pinned, created_at, updated_at) VALUES (?1, 'New Chat', 0, ?2, ?2)",
                params![id, now],
            )
            .map_err(|e| e.to_string())?;
            return Ok(id.to_string());
        }
        Ok(self.create_conversation(None)?.id)
    }

    pub fn list_conversations(&self, query: Option<&str>) -> Result<Vec<Conversation>, String> {
        let conn = self.conn.lock().expect("db lock poisoned");
        let q = query.unwrap_or("").trim();
        let sql = if q.is_empty() {
            r#"
            SELECT c.id, c.title, c.pinned, c.created_at, c.updated_at,
                   (SELECT COUNT(*) FROM chat_messages m WHERE m.conversation_id = c.id),
                   COALESCE((SELECT m.content FROM chat_messages m WHERE m.conversation_id = c.id ORDER BY m.created_at DESC LIMIT 1), '')
            FROM conversations c
            ORDER BY c.pinned DESC, c.updated_at DESC
            "#
        } else {
            r#"
            SELECT c.id, c.title, c.pinned, c.created_at, c.updated_at,
                   (SELECT COUNT(*) FROM chat_messages m WHERE m.conversation_id = c.id),
                   COALESCE((SELECT m.content FROM chat_messages m WHERE m.conversation_id = c.id ORDER BY m.created_at DESC LIMIT 1), '')
            FROM conversations c
            WHERE c.title LIKE ?1
               OR EXISTS (SELECT 1 FROM chat_messages m WHERE m.conversation_id = c.id AND m.content LIKE ?1)
            ORDER BY c.pinned DESC, c.updated_at DESC
            "#
        };
        let mut stmt = conn.prepare(sql).map_err(|e| e.to_string())?;
        let map_row = |row: &rusqlite::Row<'_>| -> rusqlite::Result<Conversation> {
            let preview: String = row.get(6)?;
            Ok(Conversation {
                id: row.get(0)?,
                title: row.get(1)?,
                pinned: row.get::<_, i64>(2)? != 0,
                created_at: row.get(3)?,
                updated_at: row.get(4)?,
                message_count: row.get::<_, i64>(5)? as usize,
                last_preview: preview.chars().take(80).collect(),
            })
        };
        let mut out = Vec::new();
        if q.is_empty() {
            let rows = stmt.query_map([], map_row).map_err(|e| e.to_string())?;
            for r in rows {
                out.push(r.map_err(|e| e.to_string())?);
            }
        } else {
            let pat = format!("%{q}%");
            let rows = stmt.query_map(params![pat], map_row).map_err(|e| e.to_string())?;
            for r in rows {
                out.push(r.map_err(|e| e.to_string())?);
            }
        }
        Ok(out)
    }

    pub fn rename_conversation(&self, id: &str, title: &str) -> Result<bool, String> {
        let conn = self.conn.lock().expect("db lock poisoned");
        let n = conn
            .execute(
                "UPDATE conversations SET title = ?1, updated_at = ?2 WHERE id = ?3",
                params![title.trim(), Self::now_ms(), id],
            )
            .map_err(|e| e.to_string())?;
        Ok(n > 0)
    }

    pub fn pin_conversation(&self, id: &str, pinned: bool) -> Result<bool, String> {
        let conn = self.conn.lock().expect("db lock poisoned");
        let n = conn
            .execute(
                "UPDATE conversations SET pinned = ?1 WHERE id = ?2",
                params![pinned as i64, id],
            )
            .map_err(|e| e.to_string())?;
        Ok(n > 0)
    }

    pub fn delete_conversation(&self, id: &str) -> Result<bool, String> {
        let conn = self.conn.lock().expect("db lock poisoned");
        let _ = conn.execute(
            "DELETE FROM memory_fts WHERE entity_type = 'message' AND conv_id = ?1",
            params![id],
        );
        let _ = conn.execute("DELETE FROM chat_messages WHERE conversation_id = ?1", params![id]);
        let n = conn
            .execute("DELETE FROM conversations WHERE id = ?1", params![id])
            .map_err(|e| e.to_string())?;
        Ok(n > 0)
    }

    // --- Notes ---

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
        Self::fts_upsert(&conn, "note", &note.id, "", &note.title, &note.content, note.updated_at);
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
        Self::fts_upsert(&conn, "note", id, "", title.trim(), content.trim(), now);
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
        let changed = conn
            .execute(
                "UPDATE notes SET deleted = 1, updated_at = ?1 WHERE id = ?2",
                params![now, id],
            )
            .map_err(|e| format!("Failed to delete note: {e}"))?;
        let _ = conn.execute(
            "DELETE FROM memory_fts WHERE entity_type = 'note' AND entity_id = ?1",
            params![id],
        );
        Ok(changed > 0)
    }

    /// Last-write-wins merge for Android <-> PC SQLite synchronization.
    pub fn sync_notes(&self, incoming: &[Note]) -> Result<(Vec<Note>, usize), String> {
        let conn = self.conn.lock().expect("db lock poisoned");
        let mut applied = 0usize;
        for note in incoming {
            let existing: Option<i64> = conn
                .query_row("SELECT updated_at FROM notes WHERE id = ?1", params![note.id], |r| r.get(0))
                .ok();
            if existing.map(|ts| note.updated_at > ts).unwrap_or(true) {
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
                        note.id, note.title, note.content, note.category,
                        note.pinned as i64, note.created_at, note.updated_at, note.deleted as i64
                    ],
                )
                .map_err(|e| format!("Sync upsert failed: {e}"))?;
                if note.deleted {
                    let _ = conn.execute("DELETE FROM memory_fts WHERE entity_type = 'note' AND entity_id = ?1", params![note.id]);
                } else {
                    Self::fts_upsert(&conn, "note", &note.id, "", &note.title, &note.content, note.updated_at);
                }
                applied += 1;
            }
        }
        drop(conn);
        Ok((self.list_notes(None, true)?, applied))
    }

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

    // --- Messages ---

    pub fn list_messages(&self, limit: usize) -> Result<Vec<ChatMessage>, String> {
        self.list_messages_in_conversation(None, limit)
    }

    pub fn list_messages_in_conversation(&self, conv_id: Option<&str>, limit: usize) -> Result<Vec<ChatMessage>, String> {
        let conn = self.conn.lock().expect("db lock poisoned");
        let mut out = Vec::new();
        let map_row = |row: &rusqlite::Row<'_>| -> rusqlite::Result<ChatMessage> {
            Ok(ChatMessage {
                id: row.get(0)?,
                conversation_id: row.get(1)?,
                role: row.get(2)?,
                content: row.get(3)?,
                source: row.get(4)?,
                sources_json: row.get(5)?,
                created_at: row.get(6)?,
            })
        };
        if let Some(cid) = conv_id.map(|s| s.trim()).filter(|s| !s.is_empty()) {
            let mut stmt = conn
                .prepare("SELECT id, conversation_id, role, content, source, sources_json, created_at FROM chat_messages WHERE conversation_id = ?1 ORDER BY created_at DESC LIMIT ?2")
                .map_err(|e| e.to_string())?;
            let rows = stmt.query_map(params![cid, limit as i64], map_row).map_err(|e| e.to_string())?;
            for r in rows {
                out.push(r.map_err(|e| e.to_string())?);
            }
        } else {
            let mut stmt = conn
                .prepare("SELECT id, conversation_id, role, content, source, sources_json, created_at FROM chat_messages ORDER BY created_at DESC LIMIT ?1")
                .map_err(|e| e.to_string())?;
            let rows = stmt.query_map(params![limit as i64], map_row).map_err(|e| e.to_string())?;
            for r in rows {
                out.push(r.map_err(|e| e.to_string())?);
            }
        }
        out.reverse();
        Ok(out)
    }

    pub fn add_message(&self, role: &str, content: &str, source: &str) -> Result<ChatMessage, String> {
        self.add_message_in_conversation("default", role, content, source, "[]")
    }

    pub fn add_message_in_conversation(
        &self,
        conv_id: &str,
        role: &str,
        content: &str,
        source: &str,
        sources_json: &str,
    ) -> Result<ChatMessage, String> {
        let now = Self::now_ms();
        let msg = ChatMessage {
            id: Uuid::new_v4().to_string(),
            conversation_id: conv_id.to_string(),
            role: role.to_string(),
            content: content.to_string(),
            source: source.to_string(),
            sources_json: sources_json.to_string(),
            created_at: now,
        };
        let conn = self.conn.lock().expect("db lock poisoned");
        conn.execute(
            "INSERT OR IGNORE INTO conversations (id, title, pinned, created_at, updated_at) VALUES (?1, 'New Chat', 0, ?2, ?2)",
            params![conv_id, now],
        )
        .map_err(|e| e.to_string())?;
        conn.execute(
            "INSERT INTO chat_messages (id, conversation_id, role, content, source, sources_json, created_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)",
            params![msg.id, msg.conversation_id, msg.role, msg.content, msg.source, msg.sources_json, msg.created_at],
        )
        .map_err(|e| format!("Failed to store chat message: {e}"))?;

        // Auto-title conversation from first user message
        if role == "user" {
            let cur_title: String = conn
                .query_row("SELECT title FROM conversations WHERE id = ?1", params![conv_id], |r| r.get(0))
                .unwrap_or_default();
            if cur_title == "New Chat" || cur_title.trim().is_empty() {
                let next_title = auto_title_from_text(content);
                let _ = conn.execute(
                    "UPDATE conversations SET title = ?1, updated_at = ?2 WHERE id = ?3",
                    params![next_title, now, conv_id],
                );
            } else {
                let _ = conn.execute("UPDATE conversations SET updated_at = ?1 WHERE id = ?2", params![now, conv_id]);
            }
        } else {
            let _ = conn.execute("UPDATE conversations SET updated_at = ?1 WHERE id = ?2", params![now, conv_id]);
        }

        // Index every word into SQLite FTS5 long-term memory
        Self::fts_upsert(&conn, "message", &msg.id, &msg.conversation_id, &msg.role, &msg.content, msg.created_at);
        Ok(msg)
    }

    pub fn clear_messages(&self) -> Result<(), String> {
        let conn = self.conn.lock().expect("db lock poisoned");
        let _ = conn.execute("DELETE FROM memory_fts WHERE entity_type = 'message'", []);
        conn.execute("DELETE FROM chat_messages", []).map_err(|e| e.to_string())?;
        conn.execute("DELETE FROM conversations", []).map_err(|e| e.to_string())?;
        Ok(())
    }

    // --- FTS5 Word-by-Word Recall Memory ---

    fn extract_fts_query(raw: &str) -> String {
        let stop = [
            "the", "and", "for", "that", "this", "with", "you", "your", "are", "was", "were",
            "what", "when", "where", "how", "who", "kya", "hai", "hain", "tha", "thi", "maine",
            "mera", "meri", "mere", "kal", "aaj", "mein", "par", "aur", "nahi", "kar", "karo",
            "bola", "tha", "batao", "show", "about", "from", "have", "has", "did", "chat",
        ];
        let tokens: Vec<String> = raw
            .to_lowercase()
            .split(|c: char| !c.is_alphanumeric())
            .filter(|t| t.len() >= 3 && !stop.contains(t))
            .take(8)
            .map(|t| format!("\"{t}\"*"))
            .collect();
        tokens.join(" OR ")
    }

    pub fn search_memories(&self, query: &str, limit: usize) -> Result<Vec<MemoryHit>, String> {
        let conn = self.conn.lock().expect("db lock poisoned");
        let trimmed = query.trim();
        let mut out = Vec::new();

        if trimmed.is_empty() {
            let mut stmt = conn
                .prepare("SELECT entity_type, entity_id, conv_id, title, body, created_at FROM memory_fts ORDER BY created_at DESC LIMIT ?1")
                .map_err(|e| e.to_string())?;
            let rows = stmt
                .query_map(params![limit as i64], |r| {
                    Ok(MemoryHit {
                        entity_type: r.get(0)?,
                        entity_id: r.get(1)?,
                        conversation_id: r.get(2)?,
                        title: r.get(3)?,
                        content: r.get(4)?,
                        created_at: r.get(5)?,
                    })
                })
                .map_err(|e| e.to_string())?;
            for r in rows {
                out.push(r.map_err(|e| e.to_string())?);
            }
            return Ok(out);
        }

        let match_expr = Self::extract_fts_query(trimmed);
        if !match_expr.is_empty() {
            let sql = r#"
                SELECT entity_type, entity_id, conv_id, title, body, created_at
                FROM memory_fts
                WHERE memory_fts MATCH ?1
                ORDER BY bm25(memory_fts), created_at DESC
                LIMIT ?2
            "#;
            if let Ok(mut stmt) = conn.prepare(sql) {
                if let Ok(rows) = stmt.query_map(params![match_expr, limit as i64], |r| {
                    Ok(MemoryHit {
                        entity_type: r.get(0)?,
                        entity_id: r.get(1)?,
                        conversation_id: r.get(2)?,
                        title: r.get(3)?,
                        content: r.get(4)?,
                        created_at: r.get(5)?,
                    })
                }) {
                    for r in rows.flatten() {
                        out.push(r);
                    }
                }
            }
        }

        // Exact LIKE fallback for short/Hinglish/exact phrase queries
        if out.is_empty() {
            let pat = format!("%{trimmed}%");
            let mut stmt = conn
                .prepare("SELECT entity_type, entity_id, conv_id, title, body, created_at FROM memory_fts WHERE title LIKE ?1 OR body LIKE ?1 ORDER BY created_at DESC LIMIT ?2")
                .map_err(|e| e.to_string())?;
            let rows = stmt
                .query_map(params![pat, limit as i64], |r| {
                    Ok(MemoryHit {
                        entity_type: r.get(0)?,
                        entity_id: r.get(1)?,
                        conversation_id: r.get(2)?,
                        title: r.get(3)?,
                        content: r.get(4)?,
                        created_at: r.get(5)?,
                    })
                })
                .map_err(|e| e.to_string())?;
            for r in rows {
                out.push(r.map_err(|e| e.to_string())?);
            }
        }
        Ok(out)
    }

    /// Automatic JARVIS word-by-word recall before generating a reply.
    /// Excludes messages from `exclude_conv_id` so MAi recalls *previous* conversations too.
    pub fn recall_for_prompt(&self, query: &str, exclude_conv_id: Option<&str>, limit: usize) -> String {
        let lc = query.to_lowercase();
        let temporal = lc.contains("kal ")
            || lc.contains("yesterday")
            || lc.contains("pichhl")
            || lc.contains("previous chat")
            || lc.contains("last chat")
            || lc.contains("maine kya bola")
            || lc.contains("remember");

        let mut hits = self.search_memories(query, limit + 4).unwrap_or_default();
        if let Some(ex) = exclude_conv_id {
            hits.retain(|h| h.entity_type == "note" || h.conversation_id != ex);
        }

        if temporal && hits.len() < limit {
            if let Ok(recent) = self.search_memories("", 10) {
                for r in recent {
                    if r.entity_type == "message"
                        && exclude_conv_id.map(|ex| r.conversation_id != ex).unwrap_or(true)
                        && !hits.iter().any(|h| h.entity_id == r.entity_id)
                    {
                        hits.push(r);
                    }
                    if hits.len() >= limit {
                        break;
                    }
                }
            }
        }

        let top: Vec<MemoryHit> = hits.into_iter().take(limit).collect();
        if top.is_empty() {
            return String::new();
        }
        let mut sb = String::from("\n\nExact Word-by-Word Recalled Memory (SQLite FTS5):");
        for h in top {
            let ts = chrono::DateTime::<chrono::Utc>::from_timestamp_millis(h.created_at)
                .map(|dt| dt.format("%Y-%m-%d %H:%M UTC").to_string())
                .unwrap_or_default();
            let snippet: String = h.content.chars().take(240).collect();
            let label = if h.entity_type == "note" { "NOTE" } else { "CHAT" };
            sb.push_str(&format!("\n- [{label} • {ts}] {}: \"{}\"", h.title, snippet));
        }
        sb
    }

    pub fn memory_stats(&self) -> MemoryStats {
        let conn = self.conn.lock().expect("db lock poisoned");
        let conversation_count = conn.query_row("SELECT COUNT(*) FROM conversations", [], |r| r.get::<_, i64>(0)).unwrap_or(0) as usize;
        let message_count = conn.query_row("SELECT COUNT(*) FROM chat_messages", [], |r| r.get::<_, i64>(0)).unwrap_or(0) as usize;
        let note_count = conn.query_row("SELECT COUNT(*) FROM notes WHERE deleted = 0", [], |r| r.get::<_, i64>(0)).unwrap_or(0) as usize;
        let indexed_count = conn.query_row("SELECT COUNT(*) FROM memory_fts", [], |r| r.get::<_, i64>(0)).unwrap_or(0) as usize;
        MemoryStats {
            fts_engine: "SQLite FTS5".to_string(),
            conversation_count,
            message_count,
            note_count,
            indexed_count,
        }
    }
}
