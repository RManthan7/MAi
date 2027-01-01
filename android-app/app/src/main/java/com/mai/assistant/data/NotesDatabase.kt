package com.mai.assistant.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Pure Android SQLiteOpenHelper (v2) with:
 * - Persistent Gemini-style conversations table (auto-title, pin, rename, search, delete)
 * - Word-by-word full-text recall using SQLite FTS5 (automatic safe fallback to FTS4 / LIKE if a ROM omits FTS5)
 * - Non-destructive migration preserving existing notes and messages
 */
class NotesDatabase(context: Context) :
    SQLiteOpenHelper(context, "mai_memory.db", null, 2) {

    @Volatile
    private var ftsMode: String = "LIKE"

    override fun onCreate(db: SQLiteDatabase) {
        createCoreTables(db)
        ensureFtsTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        createCoreTables(db)
        if (oldVersion < 2) {
            runCatching {
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN conversation_id TEXT NOT NULL DEFAULT 'default'")
            }
            runCatching {
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN sources_json TEXT NOT NULL DEFAULT '[]'")
            }
            runCatching {
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_chat_conv ON chat_messages(conversation_id, created_at ASC)")
            }
            val orphanCount = db.rawQuery("SELECT COUNT(*) FROM chat_messages WHERE conversation_id = 'default'", null)
                .use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
            if (orphanCount > 0) {
                val now = System.currentTimeMillis()
                db.execSQL(
                    "INSERT OR IGNORE INTO conversations (id, title, pinned, created_at, updated_at) VALUES ('default', 'Previous Chat', 0, ?, ?)",
                    arrayOf(now, now),
                )
            }
        }
        ensureFtsTable(db)
        backfillFtsIfEmpty(db)
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        detectFtsMode(db)
    }

    private fun createCoreTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS notes (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                content TEXT NOT NULL,
                category TEXT NOT NULL DEFAULT 'note',
                pinned INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                deleted INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS conversations (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                pinned INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS chat_messages (
                id TEXT PRIMARY KEY,
                conversation_id TEXT NOT NULL DEFAULT 'default',
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                source TEXT NOT NULL DEFAULT 'local',
                sources_json TEXT NOT NULL DEFAULT '[]',
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_notes_updated ON notes(updated_at DESC)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_conv_updated ON conversations(pinned DESC, updated_at DESC)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_chat_created ON chat_messages(created_at ASC)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_chat_conv ON chat_messages(conversation_id, created_at ASC)")
    }

    private fun ensureFtsTable(db: SQLiteDatabase) {
        // Try FTS5 first; gracefully fall back to FTS4 if vendor ROM omits FTS5
        val ok5 = runCatching {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS memory_fts USING fts5(
                    entity_type,
                    entity_id UNINDEXED,
                    conv_id UNINDEXED,
                    title,
                    body,
                    created_at UNINDEXED
                )
                """.trimIndent()
            )
            true
        }.getOrDefault(false)

        if (ok5) {
            ftsMode = "SQLite FTS5"
            return
        }

        val ok4 = runCatching {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS memory_fts USING fts4(
                    entity_type,
                    entity_id,
                    conv_id,
                    title,
                    body,
                    created_at
                )
                """.trimIndent()
            )
            true
        }.getOrDefault(false)
        ftsMode = if (ok4) "SQLite FTS4" else "SQLite LIKE"
    }

    private fun detectFtsMode(db: SQLiteDatabase) {
        val hasTable = db.rawQuery(
            "SELECT sql FROM sqlite_master WHERE type='table' AND name='memory_fts'",
            null,
        ).use { c -> if (c.moveToFirst()) c.getString(0).orEmpty() else "" }
        ftsMode = when {
            hasTable.contains("fts5", ignoreCase = true) -> "SQLite FTS5"
            hasTable.contains("fts4", ignoreCase = true) -> "SQLite FTS4"
            hasTable.isBlank() -> {
                ensureFtsTable(db)
                ftsMode
            }
            else -> "SQLite LIKE"
        }
    }

    private fun backfillFtsIfEmpty(db: SQLiteDatabase) {
        if (ftsMode == "SQLite LIKE") return
        val count = runCatching {
            db.rawQuery("SELECT COUNT(*) FROM memory_fts", null).use { c ->
                if (c.moveToFirst()) c.getInt(0) else 0
            }
        }.getOrDefault(0)
        if (count == 0) {
            runCatching {
                db.execSQL(
                    """
                    INSERT INTO memory_fts (entity_type, entity_id, conv_id, title, body, created_at)
                    SELECT 'note', id, '', title, content, updated_at FROM notes WHERE deleted = 0
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO memory_fts (entity_type, entity_id, conv_id, title, body, created_at)
                    SELECT 'message', id, conversation_id, role, content, created_at FROM chat_messages
                    """.trimIndent()
                )
            }
        }
    }

    private fun ftsUpsert(
        db: SQLiteDatabase,
        entityType: String,
        entityId: String,
        convId: String,
        title: String,
        body: String,
        createdAt: Long,
    ) {
        if (ftsMode == "SQLite LIKE") return
        runCatching {
            db.execSQL(
                "DELETE FROM memory_fts WHERE entity_type = ? AND entity_id = ?",
                arrayOf(entityType, entityId),
            )
            if (title.isNotBlank() || body.isNotBlank()) {
                db.execSQL(
                    "INSERT INTO memory_fts (entity_type, entity_id, conv_id, title, body, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                    arrayOf(entityType, entityId, convId, title, body, createdAt),
                )
            }
        }
    }

    // --- Conversations ---

    fun autoTitleFromText(text: String): String {
        val cleaned = text.trim().replace(Regex("\\s+"), " ")
        if (cleaned.isEmpty()) return "New Chat"
        return if (cleaned.length <= 36) cleaned else cleaned.take(34) + "…"
    }

    fun createConversation(title: String = "New Chat"): ConversationItem {
        val now = System.currentTimeMillis()
        val item = ConversationItem(
            id = UUID.randomUUID().toString(),
            title = title.trim().ifEmpty { "New Chat" },
            pinned = false,
            createdAt = now,
            updatedAt = now,
        )
        val cv = ContentValues().apply {
            put("id", item.id)
            put("title", item.title)
            put("pinned", 0)
            put("created_at", item.createdAt)
            put("updated_at", item.updatedAt)
        }
        writableDatabase.insert("conversations", null, cv)
        return item
    }

    fun ensureConversation(convId: String?): String {
        val id = convId?.trim().orEmpty()
        if (id.isNotEmpty()) {
            val exists = readableDatabase.rawQuery("SELECT 1 FROM conversations WHERE id = ?", arrayOf(id)).use { it.moveToFirst() }
            if (exists) return id
            val now = System.currentTimeMillis()
            val cv = ContentValues().apply {
                put("id", id)
                put("title", "New Chat")
                put("pinned", 0)
                put("created_at", now)
                put("updated_at", now)
            }
            writableDatabase.insert("conversations", null, cv)
            return id
        }
        return createConversation().id
    }

    fun listConversations(query: String = ""): List<ConversationItem> {
        val q = query.trim()
        val sql = if (q.isEmpty()) {
            """
            SELECT c.id, c.title, c.pinned, c.created_at, c.updated_at,
                   (SELECT COUNT(*) FROM chat_messages m WHERE m.conversation_id = c.id),
                   COALESCE((SELECT m.content FROM chat_messages m WHERE m.conversation_id = c.id ORDER BY m.created_at DESC LIMIT 1), '')
            FROM conversations c
            ORDER BY c.pinned DESC, c.updated_at DESC
            """.trimIndent()
        } else {
            """
            SELECT c.id, c.title, c.pinned, c.created_at, c.updated_at,
                   (SELECT COUNT(*) FROM chat_messages m WHERE m.conversation_id = c.id),
                   COALESCE((SELECT m.content FROM chat_messages m WHERE m.conversation_id = c.id ORDER BY m.created_at DESC LIMIT 1), '')
            FROM conversations c
            WHERE c.title LIKE ? OR EXISTS (
                SELECT 1 FROM chat_messages m WHERE m.conversation_id = c.id AND m.content LIKE ?
            )
            ORDER BY c.pinned DESC, c.updated_at DESC
            """.trimIndent()
        }
        val args = if (q.isEmpty()) emptyArray() else arrayOf("%$q%", "%$q%")
        val out = mutableListOf<ConversationItem>()
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                out.add(
                    ConversationItem(
                        id = c.getString(0),
                        title = c.getString(1),
                        pinned = c.getInt(2) != 0,
                        createdAt = c.getLong(3),
                        updatedAt = c.getLong(4),
                        messageCount = c.getInt(5),
                        lastPreview = c.getString(6).take(80),
                    )
                )
            }
        }
        return out
    }

    fun renameConversation(id: String, title: String) {
        val cv = ContentValues().apply {
            put("title", title.trim().ifEmpty { "Untitled Chat" })
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.update("conversations", cv, "id = ?", arrayOf(id))
    }

    fun pinConversation(id: String, pinned: Boolean) {
        val cv = ContentValues().apply { put("pinned", if (pinned) 1 else 0) }
        writableDatabase.update("conversations", cv, "id = ?", arrayOf(id))
    }

    fun deleteConversation(id: String) {
        val db = writableDatabase
        if (ftsMode != "SQLite LIKE") {
            runCatching {
                db.execSQL("DELETE FROM memory_fts WHERE entity_type = 'message' AND conv_id = ?", arrayOf(id))
            }
        }
        db.delete("chat_messages", "conversation_id = ?", arrayOf(id))
        db.delete("conversations", "id = ?", arrayOf(id))
    }

    // --- Notes ---

    fun listNotes(query: String = "", includeDeleted: Boolean = false): List<NoteItem> {
        val trimmed = query.trim()
        val args = mutableListOf<String>()
        val whereClauses = mutableListOf<String>()
        if (!includeDeleted) whereClauses.add("deleted = 0")
        if (trimmed.isNotEmpty()) {
            whereClauses.add("(title LIKE ? OR content LIKE ? OR category LIKE ?)")
            val p = "%$trimmed%"
            args.addAll(listOf(p, p, p))
        }
        val where = if (whereClauses.isEmpty()) "" else "WHERE ${whereClauses.joinToString(" AND ")}"
        val sql = "SELECT id, title, content, category, pinned, created_at, updated_at, deleted FROM notes $where ORDER BY pinned DESC, updated_at DESC"
        val out = mutableListOf<NoteItem>()
        readableDatabase.rawQuery(sql, args.toTypedArray()).use { cursor ->
            while (cursor.moveToNext()) {
                out.add(
                    NoteItem(
                        id = cursor.getString(0),
                        title = cursor.getString(1),
                        content = cursor.getString(2),
                        category = cursor.getString(3),
                        pinned = cursor.getInt(4) != 0,
                        createdAt = cursor.getLong(5),
                        updatedAt = cursor.getLong(6),
                        deleted = cursor.getInt(7) != 0,
                    )
                )
            }
        }
        return out
    }

    fun createNote(title: String, content: String, category: String, pinned: Boolean): NoteItem {
        val now = System.currentTimeMillis()
        val note = NoteItem(
            id = UUID.randomUUID().toString(),
            title = title.trim(),
            content = content.trim(),
            category = category.trim().lowercase().ifEmpty { "note" },
            pinned = pinned,
            createdAt = now,
            updatedAt = now,
            deleted = false,
        )
        upsertRaw(note)
        return note
    }

    fun updateNote(id: String, title: String, content: String, category: String, pinned: Boolean): NoteItem? {
        val now = System.currentTimeMillis()
        val db = writableDatabase
        val values = ContentValues().apply {
            put("title", title.trim())
            put("content", content.trim())
            put("category", category.trim().lowercase().ifEmpty { "note" })
            put("pinned", if (pinned) 1 else 0)
            put("updated_at", now)
            put("deleted", 0)
        }
        val count = db.update("notes", values, "id = ?", arrayOf(id))
        if (count == 0) return null
        ftsUpsert(db, "note", id, "", title.trim(), content.trim(), now)
        return listNotes(includeDeleted = true).find { it.id == id }
    }

    fun deleteNote(id: String): Boolean {
        val db = writableDatabase
        val values = ContentValues().apply {
            put("deleted", 1)
            put("updated_at", System.currentTimeMillis())
        }
        if (ftsMode != "SQLite LIKE") {
            runCatching { db.execSQL("DELETE FROM memory_fts WHERE entity_type = 'note' AND entity_id = ?", arrayOf(id)) }
        }
        return db.update("notes", values, "id = ?", arrayOf(id)) > 0
    }

    fun mergeSyncedNotes(remote: List<NoteItem>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (note in remote) {
                var existingTs: Long? = null
                db.rawQuery("SELECT updated_at FROM notes WHERE id = ?", arrayOf(note.id)).use { c ->
                    if (c.moveToFirst()) existingTs = c.getLong(0)
                }
                if (existingTs == null || note.updatedAt > existingTs!!) {
                    upsertRaw(note, db)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun upsertRaw(note: NoteItem, db: SQLiteDatabase = writableDatabase) {
        val values = ContentValues().apply {
            put("id", note.id)
            put("title", note.title)
            put("content", note.content)
            put("category", note.category)
            put("pinned", if (note.pinned) 1 else 0)
            put("created_at", note.createdAt)
            put("updated_at", note.updatedAt)
            put("deleted", if (note.deleted) 1 else 0)
        }
        db.insertWithOnConflict("notes", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        if (note.deleted) {
            if (ftsMode != "SQLite LIKE") {
                runCatching { db.execSQL("DELETE FROM memory_fts WHERE entity_type = 'note' AND entity_id = ?", arrayOf(note.id)) }
            }
        } else {
            ftsUpsert(db, "note", note.id, "", note.title, note.content, note.updatedAt)
        }
    }

    fun recallNotesForPrompt(query: String, limit: Int = 5): List<NoteItem> {
        val notes = listNotes()
        if (notes.isEmpty()) return emptyList()
        val terms = query.lowercase().split(" ").filter { it.length >= 3 }
        return notes.sortedByDescending { n ->
            val hay = "${n.title} ${n.content} ${n.category}".lowercase()
            var score = if (n.pinned) 10 else 0
            for (t in terms) if (hay.contains(t)) score += 5
            score
        }.take(limit)
    }

    // --- Messages ---

    fun listMessages(limit: Int = 100, conversationId: String? = null): List<ChatEntry> {
        val out = mutableListOf<ChatEntry>()
        val sql = if (!conversationId.isNullOrBlank()) {
            "SELECT id, conversation_id, role, content, source, sources_json, created_at FROM chat_messages WHERE conversation_id = ? ORDER BY created_at DESC LIMIT ?"
        } else {
            "SELECT id, conversation_id, role, content, source, sources_json, created_at FROM chat_messages ORDER BY created_at DESC LIMIT ?"
        }
        val args = if (!conversationId.isNullOrBlank()) arrayOf(conversationId, limit.toString()) else arrayOf(limit.toString())
        readableDatabase.rawQuery(sql, args).use { cursor ->
            while (cursor.moveToNext()) {
                out.add(
                    ChatEntry(
                        id = cursor.getString(0),
                        conversationId = cursor.getString(1),
                        role = cursor.getString(2),
                        content = cursor.getString(3),
                        source = cursor.getString(4),
                        sources = decodeSources(cursor.getString(5)),
                        createdAt = cursor.getLong(6),
                    )
                )
            }
        }
        out.reverse()
        return out
    }

    fun addMessage(
        role: String,
        content: String,
        source: String,
        conversationId: String = "default",
        sources: List<WebSource> = emptyList(),
    ): ChatEntry {
        val now = System.currentTimeMillis()
        val db = writableDatabase
        val convId = ensureConversation(conversationId)
        val entry = ChatEntry(
            id = UUID.randomUUID().toString(),
            role = role,
            content = content,
            source = source,
            createdAt = now,
            sources = sources,
            conversationId = convId,
        )
        val values = ContentValues().apply {
            put("id", entry.id)
            put("conversation_id", convId)
            put("role", entry.role)
            put("content", entry.content)
            put("source", entry.source)
            put("sources_json", encodeSources(sources))
            put("created_at", entry.createdAt)
        }
        db.insert("chat_messages", null, values)

        // Auto-title conversation on first user message
        if (role == "user") {
            val curTitle = db.rawQuery("SELECT title FROM conversations WHERE id = ?", arrayOf(convId)).use { c ->
                if (c.moveToFirst()) c.getString(0) else ""
            }
            val cv = ContentValues().apply {
                put("updated_at", now)
                if (curTitle == "New Chat" || curTitle.isBlank()) {
                    put("title", autoTitleFromText(content))
                }
            }
            db.update("conversations", cv, "id = ?", arrayOf(convId))
        } else {
            val cv = ContentValues().apply { put("updated_at", now) }
            db.update("conversations", cv, "id = ?", arrayOf(convId))
        }

        // Index every word into FTS5 / FTS4 long-term recall memory
        ftsUpsert(db, "message", entry.id, convId, role, content, now)
        return entry
    }

    fun clearMessages() {
        val db = writableDatabase
        if (ftsMode != "SQLite LIKE") {
            runCatching { db.execSQL("DELETE FROM memory_fts WHERE entity_type = 'message'") }
        }
        db.delete("chat_messages", null, null)
        db.delete("conversations", null, null)
    }

    // --- FTS5 Word-by-Word Recall ---

    private fun buildFtsQuery(raw: String): String {
        val stop = setOf(
            "the", "and", "for", "that", "this", "with", "you", "your", "are", "was",
            "what", "when", "where", "how", "who", "kya", "hai", "hain", "tha", "thi",
            "maine", "mera", "meri", "mere", "kal", "aaj", "mein", "par", "aur", "nahi",
            "kar", "karo", "bola", "batao", "show", "about", "from", "have", "has", "did", "chat",
        )
        return raw.lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 && it !in stop }
            .take(8)
            .joinToString(" OR ") { "\"$it\"*" }
    }

    fun searchMemories(query: String, limit: Int = 25): List<MemoryHit> {
        val q = query.trim()
        val out = mutableListOf<MemoryHit>()
        if (ftsMode != "SQLite LIKE") {
            if (q.isEmpty()) {
                runCatching {
                    readableDatabase.rawQuery(
                        "SELECT entity_type, entity_id, conv_id, title, body, created_at FROM memory_fts ORDER BY created_at DESC LIMIT ?",
                        arrayOf(limit.toString()),
                    ).use { c ->
                        while (c.moveToNext()) {
                            out.add(MemoryHit(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getLong(5)))
                        }
                    }
                }
                if (out.isNotEmpty()) return out
            } else {
                val matchExpr = buildFtsQuery(q)
                if (matchExpr.isNotEmpty()) {
                    runCatching {
                        readableDatabase.rawQuery(
                            "SELECT entity_type, entity_id, conv_id, title, body, created_at FROM memory_fts WHERE memory_fts MATCH ? LIMIT ?",
                            arrayOf(matchExpr, limit.toString()),
                        ).use { c ->
                            while (c.moveToNext()) {
                                out.add(MemoryHit(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getLong(5)))
                            }
                        }
                    }
                    if (out.isNotEmpty()) return out
                }
            }
        }

        // Exact LIKE fallback across chat_messages & notes
        val pat = "%$q%"
        val msgSql = if (q.isEmpty()) {
            "SELECT id, conversation_id, role, content, created_at FROM chat_messages ORDER BY created_at DESC LIMIT ?"
        } else {
            "SELECT id, conversation_id, role, content, created_at FROM chat_messages WHERE content LIKE ? ORDER BY created_at DESC LIMIT ?"
        }
        val msgArgs = if (q.isEmpty()) arrayOf(limit.toString()) else arrayOf(pat, limit.toString())
        readableDatabase.rawQuery(msgSql, msgArgs).use { c ->
            while (c.moveToNext()) {
                out.add(MemoryHit("message", c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4)))
            }
        }
        return out.take(limit)
    }

    fun recallForPrompt(
        query: String,
        excludeConvId: String? = null,
        limit: Int = 5,
        maxSnippetChars: Int = 220,
    ): String {
        val lc = query.lowercase()
        val temporal = lc.contains("kal ") || lc.contains("yesterday") || lc.contains("pichhl") ||
            lc.contains("previous chat") || lc.contains("last chat") || lc.contains("maine kya bola") || lc.contains("remember")

        val hits = searchMemories(query, limit + 4)
            .filter { it.entityType == "note" || excludeConvId == null || it.conversationId != excludeConvId }
            .toMutableList()

        if (temporal && hits.size < limit) {
            searchMemories("", 10).forEach { r ->
                if (r.entityType == "message" &&
                    (excludeConvId == null || r.conversationId != excludeConvId) &&
                    hits.none { it.entityId == r.entityId }
                ) {
                    hits.add(r)
                }
            }
        }

        val top = hits.take(limit)
        if (top.isEmpty()) return ""
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        val sb = StringBuilder("\nMemory:")
        top.forEach { h ->
            val tag = if (h.entityType == "note") "NOTE" else "CHAT"
            sb.append("\n- [$tag • ${fmt.format(Date(h.createdAt))}] ${h.title}: \"${h.content.take(maxSnippetChars)}\"")
        }
        return sb.toString()
    }

    fun memoryStats(): MemoryStats {
        val convs = readableDatabase.rawQuery("SELECT COUNT(*) FROM conversations", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        val msgs = readableDatabase.rawQuery("SELECT COUNT(*) FROM chat_messages", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        val notes = readableDatabase.rawQuery("SELECT COUNT(*) FROM notes WHERE deleted = 0", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        val indexed = if (ftsMode != "SQLite LIKE") {
            runCatching {
                readableDatabase.rawQuery("SELECT COUNT(*) FROM memory_fts", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
            }.getOrDefault(msgs + notes)
        } else msgs + notes
        return MemoryStats(ftsMode, convs, msgs, notes, indexed)
    }

    private fun encodeSources(list: List<WebSource>): String {
        if (list.isEmpty()) return "[]"
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(JSONObject().put("title", s.title).put("url", s.url).put("snippet", s.snippet).put("provider", s.provider))
        }
        return arr.toString()
    }

    private fun decodeSources(raw: String?): List<WebSource> {
        if (raw.isNullOrBlank() || raw == "[]") return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                WebSource(o.optString("title"), o.optString("url"), o.optString("snippet"), o.optString("provider"))
            }
        }.getOrDefault(emptyList())
    }
}
