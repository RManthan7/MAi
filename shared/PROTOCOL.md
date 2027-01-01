# MAi Local Link Protocol (`0.0.0.0:48880`)

This document defines the exact REST/JSON contract between the **MAi Android App** and the **MAi Windows PC App** over local Wi-Fi or USB (`adb reverse tcp:48880 tcp:48880` → `http://127.0.0.1:48880`).

## Authentication

Every endpoint **except** `GET /api/health` requires the HTTP header:

```
X-MAi-Token: <persistent-token>
```

- Generated automatically on first launch of the PC app using a cryptographically random 32-byte hex token.
- Saved persistently inside `app_data_dir/config.json` (never hardcoded, never committed).
- Requests missing or passing an invalid `X-MAi-Token` return `401 Unauthorized` with `{"error": "Unauthorized: invalid or missing X-MAi-Token"}`.
- Constant-time byte comparison is used on the server.

## Endpoints

### `GET /api/health` (Unauthenticated)
```json
{
  "ok": true,
  "service": "MAi-PC",
  "version": "1.0.0",
  "ollama_online": true,
  "active_model": "qwen2.5:1.5b",
  "auth_required": true
}
```

### `GET /api/status`
Returns live system telemetry, Ollama status, active model, and server info.
```json
{
  "cpu_percent": 18.4,
  "ram_used_mb": 3420,
  "ram_total_mb": 8192,
  "ram_percent": 41.7,
  "ollama_online": true,
  "active_model": "qwen2.5:1.5b",
  "models": ["qwen2.5:1.5b", "llama3.2:1b"],
  "hostname": "WIN11-PC",
  "platform": "windows",
  "listen_port": 48880,
  "last_phone_seen": "2027-01-01T07:30:00Z"
}
```

### `GET /api/models`
Lists installed local Ollama models from `http://127.0.0.1:11434/api/tags`.
```json
{
  "ollama_online": true,
  "active_model": "qwen2.5:1.5b",
  "models": [
    { "name": "qwen2.5:1.5b", "size_bytes": 986000000, "parameter_size": "1.5B" }
  ]
}
```

### `POST /api/chat`
Send a message to the PC's local Ollama instance (or fast offline action router if it matches a safe local command). Supports optional `"stream": true` (NDJSON chunks `{"delta":"...","done":false}`) or `"stream": false` (single JSON response).

Request:
```json
{
  "message": "Hello MAi, Chrome khol do",
  "history": [{ "role": "user", "content": "..." }],
  "model": "qwen2.5:1.5b",
  "persona": "friendly_girl",
  "custom_system_prompt": "",
  "language": "hinglish",
  "reply_length": "short",
  "memory_enabled": true,
  "stream": false
}
```

Response (`stream: false`):
```json
{
  "reply": "Done! Chrome open kar diya.",
  "model": "qwen2.5:1.5b",
  "action_executed": {
    "ok": true,
    "action": "open_app",
    "target": "chrome",
    "message": "Opened Chrome"
  },
  "done": true
}
```

### `POST /api/action`
Execute an approved, safe PC action directly from Android.

Request:
```json
{
  "action": "open_app",
  "target": "vscode",
  "confirmed": false
}
```

Allowed `action` values:
- `open_app` — `target`: `"vscode" | "chrome" | "explorer" | "notepad" | "calculator"`
- `media` — `target`: `"play_pause" | "next" | "prev" | "vol_up" | "vol_down" | "mute"`
- `lock_pc` — requires `"confirmed": true`
- `sleep_pc` — requires `"confirmed": true`
- `search_files` — `target`: query string (searches Desktop/Documents/Downloads only)

Response:
```json
{
  "ok": true,
  "action": "open_app",
  "target": "vscode",
  "message": "Launched VS Code"
}
```

### `GET /api/notes` / `POST /api/notes` / `PUT /api/notes/:id` / `DELETE /api/notes/:id`
Full SQLite CRUD for local notes/reminders. Supports `?q=<search>` query parameter on `GET`.

### `POST /api/notes/sync`
Bidirectional merge sync using `(id, updated_at)` last-write-wins between Android SQLite and PC SQLite.

Request:
```json
{
  "notes": [
    {
      "id": "uuid",
      "title": "Buy milk",
      "content": "2L full cream",
      "category": "reminder",
      "pinned": false,
      "created_at": 1798789000000,
      "updated_at": 1798789000000,
      "deleted": false
    }
  ]
}
```

Response:
```json
{
  "notes": [ /* merged non-deleted + tombstone records */ ],
  "synced_count": 1
}
```
