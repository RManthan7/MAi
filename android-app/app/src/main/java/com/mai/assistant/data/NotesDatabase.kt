package com.mai.assistant.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID

/**
 * Pure Android SQLiteOpenHelper (zero Room/kapt overhead) for fast private notes,
 * chat history, and tombstone-based sync with the Windows PC app.
 */
class NotesDatabase(context: Context) :
    SQLiteOpenHelper(context, "mai_memory.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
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
            CREATE TABLE IF NOT EXISTS chat_messages (
                id TEXT PRIMARY KEY,
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                source TEXT NOT NULL DEFAULT 'local',
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_notes_updated ON notes(updated_at DESC)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_chat_created ON chat_messages(created_at ASC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun listNotes(query: String = "", includeDeleted: Boolean = false): List<NoteItem> {
        val trimmed = query.trim()
        val args = mutableListOf<String>()
        val whereClauses = mutableListOf<String>()
        if (!includeDeleted) {
            whereClauses.add("deleted = 0")
        }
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
        val values = ContentValues().apply {
            put("title", title.trim())
            put("content", content.trim())
            put("category", category.trim().lowercase().ifEmpty { "note" })
            put("pinned", if (pinned) 1 else 0)
            put("updated_at", now)
            put("deleted", 0)
        }
        val count = writableDatabase.update("notes", values, "id = ?", arrayOf(id))
        if (count == 0) return null
        return listNotes(includeDeleted = true).find { it.id == id }
    }

    fun deleteNote(id: String): Boolean {
        val values = ContentValues().apply {
            put("deleted", 1)
            put("updated_at", System.currentTimeMillis())
        }
        return writableDatabase.update("notes", values, "id = ?", arrayOf(id)) > 0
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

    fun listMessages(limit: Int = 60): List<ChatEntry> {
        val out = mutableListOf<ChatEntry>()
        readableDatabase.rawQuery(
            "SELECT id, role, content, source, created_at FROM chat_messages ORDER BY created_at DESC LIMIT ?",
            arrayOf(limit.toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                out.add(
                    ChatEntry(
                        id = cursor.getString(0),
                        role = cursor.getString(1),
                        content = cursor.getString(2),
                        source = cursor.getString(3),
                        createdAt = cursor.getLong(4),
                    )
                )
            }
        }
        out.reverse()
        return out
    }

    fun addMessage(role: String, content: String, source: String): ChatEntry {
        val entry = ChatEntry(
            id = UUID.randomUUID().toString(),
            role = role,
            content = content,
            source = source,
            createdAt = System.currentTimeMillis(),
        )
        val values = ContentValues().apply {
            put("id", entry.id)
            put("role", entry.role)
            put("content", entry.content)
            put("source", entry.source)
            put("created_at", entry.createdAt)
        }
        writableDatabase.insert("chat_messages", null, values)
        return entry
    }

    fun clearMessages() {
        writableDatabase.delete("chat_messages", null, null)
    }
}
