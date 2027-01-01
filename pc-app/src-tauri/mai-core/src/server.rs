use axum::{
    extract::{ConnectInfo, Path, Query, Request, State},
    http::{HeaderMap, Method, StatusCode},
    middleware::{self, Next},
    response::{IntoResponse, Response},
    routing::{get, post, put},
    Json, Router,
};
use serde::{Deserialize, Serialize};
use std::net::SocketAddr;
use std::sync::Arc;
use tower_http::cors::{Any, CorsLayer};

use crate::actions::{execute_action, ActionRequest, ActionResult};
use crate::config::{constant_time_eq, Language, Persona, ReplyLength};
use crate::db::Note;
use crate::files::search_user_files;
use crate::intent_parser::parse_pc_intent;
use crate::ollama::{ChatTurn, OllamaClient};
use crate::prompt::build_system_prompt;
use crate::MaiState;

pub const TOKEN_HEADER: &str = "x-mai-token";

#[derive(Serialize)]
struct HealthResponse {
    ok: bool,
    service: &'static str,
    version: &'static str,
    ollama_online: bool,
    active_model: String,
    auth_required: bool,
}

#[derive(Serialize)]
struct StatusResponse {
    cpu_percent: f32,
    ram_used_mb: u64,
    ram_total_mb: u64,
    ram_percent: f32,
    ollama_online: bool,
    active_model: String,
    models: Vec<String>,
    hostname: String,
    platform: String,
    listen_port: u16,
    last_phone_seen: Option<String>,
    last_phone_ip: Option<String>,
}

#[derive(Deserialize)]
pub struct ChatPayload {
    pub message: String,
    #[serde(default)]
    pub history: Vec<ChatTurn>,
    #[serde(default)]
    pub model: Option<String>,
    #[serde(default)]
    pub persona: Option<Persona>,
    #[serde(default)]
    pub custom_system_prompt: Option<String>,
    #[serde(default)]
    pub language: Option<Language>,
    #[serde(default)]
    pub reply_length: Option<ReplyLength>,
    #[serde(default)]
    pub memory_enabled: Option<bool>,
}

#[derive(Serialize)]
pub struct ChatResponse {
    pub reply: String,
    pub model: String,
    pub action_executed: Option<ActionResult>,
    pub done: bool,
}

#[derive(Deserialize)]
struct NotesQuery {
    #[serde(default)]
    q: Option<String>,
}

#[derive(Deserialize)]
struct NotePayload {
    title: String,
    content: String,
    #[serde(default)]
    category: String,
    #[serde(default)]
    pinned: bool,
}

#[derive(Deserialize)]
struct SyncPayload {
    notes: Vec<Note>,
}

#[derive(Serialize)]
struct SyncResponse {
    notes: Vec<Note>,
    synced_count: usize,
}

pub fn build_router(state: Arc<MaiState>) -> Router {
    let cors = CorsLayer::new()
        .allow_origin(Any)
        .allow_methods([Method::GET, Method::POST, Method::PUT, Method::DELETE, Method::OPTIONS])
        .allow_headers(Any);

    let protected = Router::new()
        .route("/api/status", get(status_handler))
        .route("/api/models", get(models_handler))
        .route("/api/chat", post(chat_handler))
        .route("/api/action", post(action_handler))
        .route("/api/notes", get(list_notes_handler).post(create_note_handler))
        .route("/api/notes/:id", put(update_note_handler).delete(delete_note_handler))
        .route("/api/notes/sync", post(sync_notes_handler))
        .route_layer(middleware::from_fn_with_state(state.clone(), auth_middleware));

    Router::new()
        .route("/api/health", get(health_handler))
        .merge(protected)
        .layer(cors)
        .with_state(state)
}

pub async fn start_server(state: Arc<MaiState>, port: u16) -> Result<(), String> {
    let addr = SocketAddr::from(([0, 0, 0, 0], port));
    let listener = tokio::net::TcpListener::bind(addr)
        .await
        .map_err(|e| format!("Failed to bind MAi link server on {addr}: {e}"))?;
    let router = build_router(state);
    axum::serve(
        listener,
        router.into_make_service_with_connect_info::<SocketAddr>(),
    )
    .await
    .map_err(|e| format!("MAi link server error: {e}"))
}

async fn auth_middleware(
    State(state): State<Arc<MaiState>>,
    headers: HeaderMap,
    request: Request,
    next: Next,
) -> Response {
    let expected = state.get_config().auth_token;
    let provided = headers
        .get(TOKEN_HEADER)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("");

    if !constant_time_eq(provided, &expected) {
        return (
            StatusCode::UNAUTHORIZED,
            Json(serde_json::json!({
                "error": "Unauthorized: invalid or missing X-MAi-Token"
            })),
        )
            .into_response();
    }

    let remote_ip = request
        .extensions()
        .get::<ConnectInfo<SocketAddr>>()
        .map(|c| c.0.ip().to_string());
    state.mark_phone_seen(remote_ip);

    next.run(request).await
}

async fn health_handler(State(state): State<Arc<MaiState>>) -> Json<HealthResponse> {
    let cfg = state.get_config();
    let (ollama_online, active_model) = match state.ollama.list_models().await {
        Ok(models) => {
            let best = OllamaClient::pick_best_model(&models, &cfg.active_model);
            (true, best)
        }
        Err(_) => (false, cfg.active_model),
    };
    Json(HealthResponse {
        ok: true,
        service: "MAi-PC",
        version: env!("CARGO_PKG_VERSION"),
        ollama_online,
        active_model,
        auth_required: true,
    })
}

async fn status_handler(State(state): State<Arc<MaiState>>) -> Json<StatusResponse> {
    let cfg = state.get_config();
    let stats = {
        let mut mon = state.monitor.lock().expect("monitor lock poisoned");
        mon.snapshot()
    };
    let (ollama_online, models, active_model) = match state.ollama.list_models().await {
        Ok(list) => {
            let best = OllamaClient::pick_best_model(&list, &cfg.active_model);
            (true, list.into_iter().map(|m| m.name).collect(), best)
        }
        Err(_) => (false, Vec::new(), cfg.active_model),
    };
    let last_phone_seen = state.last_phone_seen.lock().ok().and_then(|g| g.clone());
    let last_phone_ip = state.last_phone_ip.lock().ok().and_then(|g| g.clone());

    Json(StatusResponse {
        cpu_percent: stats.cpu_percent,
        ram_used_mb: stats.ram_used_mb,
        ram_total_mb: stats.ram_total_mb,
        ram_percent: stats.ram_percent,
        ollama_online,
        active_model,
        models,
        hostname: stats.hostname,
        platform: stats.platform,
        listen_port: cfg.server_port,
        last_phone_seen,
        last_phone_ip,
    })
}

async fn models_handler(State(state): State<Arc<MaiState>>) -> Json<serde_json::Value> {
    let cfg = state.get_config();
    match state.ollama.list_models().await {
        Ok(models) => {
            let active = OllamaClient::pick_best_model(&models, &cfg.active_model);
            Json(serde_json::json!({
                "ollama_online": true,
                "active_model": active,
                "models": models
            }))
        }
        Err(err) => Json(serde_json::json!({
            "ollama_online": false,
            "active_model": cfg.active_model,
            "models": [],
            "error": err
        })),
    }
}

async fn chat_handler(
    State(state): State<Arc<MaiState>>,
    Json(payload): Json<ChatPayload>,
) -> Response {
    let user_msg = payload.message.trim().to_string();
    if user_msg.is_empty() {
        return (
            StatusCode::BAD_REQUEST,
            Json(serde_json::json!({"error": "Message cannot be empty"})),
        )
            .into_response();
    }

    // 1. Check fast offline safe command router first
    if let Some(intent) = parse_pc_intent(&user_msg) {
        let result = execute_action(&intent);
        let reply = if result.needs_confirmation {
            format!("{} Confirm this action in the Actions screen first.", result.message)
        } else if result.ok {
            format!("Done! {}", result.message)
        } else {
            result.message.clone()
        };
        return Json(ChatResponse {
            reply,
            model: "local-router".to_string(),
            action_executed: Some(result),
            done: true,
        })
        .into_response();
    }

    // 2. Otherwise offload to local Ollama
    let cfg = state.get_config();
    let models = match state.ollama.list_models().await {
        Ok(m) => m,
        Err(err) => {
            return (
                StatusCode::SERVICE_UNAVAILABLE,
                Json(serde_json::json!({
                    "error": format!("Local Ollama is not running: {err}. Start Ollama and pull a lightweight model like qwen2.5:1.5b or llama3.2:1b.")
                })),
            )
                .into_response();
        }
    };

    let requested = payload.model.as_deref().unwrap_or(&cfg.active_model);
    let model = OllamaClient::pick_best_model(&models, requested);
    if model.is_empty() {
        return (
            StatusCode::SERVICE_UNAVAILABLE,
            Json(serde_json::json!({
                "error": "No Ollama models installed yet. Run: ollama pull qwen2.5:1.5b"
            })),
        )
            .into_response();
    }

    let memory_on = payload.memory_enabled.unwrap_or(cfg.memory_enabled);
    let recalled = if memory_on {
        state.db.recall_notes_for_prompt(&user_msg, 5).unwrap_or_default()
    } else {
        Vec::new()
    };

    let system_prompt = build_system_prompt(
        payload.persona.unwrap_or(cfg.persona),
        payload.custom_system_prompt.as_deref().unwrap_or(&cfg.custom_system_prompt),
        payload.language.unwrap_or(cfg.language),
        payload.reply_length.unwrap_or(cfg.reply_length),
        &recalled,
    );

    let mut turns = vec![ChatTurn {
        role: "system".to_string(),
        content: system_prompt,
    }];
    // Keep last 8 turns to stay snappy on dual-core CPUs / 8 GB RAM
    let start = payload.history.len().saturating_sub(8);
    turns.extend(payload.history[start..].iter().cloned());
    turns.push(ChatTurn {
        role: "user".to_string(),
        content: user_msg,
    });

    match state.ollama.chat(&model, turns).await {
        Ok(reply) => Json(ChatResponse {
            reply,
            model,
            action_executed: None,
            done: true,
        })
        .into_response(),
        Err(err) => (
            StatusCode::BAD_GATEWAY,
            Json(serde_json::json!({ "error": err })),
        )
            .into_response(),
    }
}

async fn action_handler(Json(req): Json<ActionRequest>) -> Json<ActionResult> {
    if req.action.trim().eq_ignore_ascii_case("search_files") {
        let matches = search_user_files(&req.target, None, Some(15));
        let msg = if matches.is_empty() {
            format!("No matching files found for '{}' in Desktop/Documents/Downloads.", req.target)
        } else {
            let names: Vec<String> = matches
                .iter()
                .map(|f| format!("{} ({})", f.name, f.folder))
                .collect();
            format!("Found {} file(s): {}", matches.len(), names.join(", "))
        };
        return Json(ActionResult {
            ok: true,
            action: "search_files".to_string(),
            target: req.target,
            message: msg,
            needs_confirmation: false,
        });
    }
    Json(execute_action(&req))
}

async fn list_notes_handler(
    State(state): State<Arc<MaiState>>,
    Query(query): Query<NotesQuery>,
) -> Response {
    match state.db.list_notes(query.q.as_deref(), false) {
        Ok(notes) => Json(notes).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(serde_json::json!({ "error": e }))).into_response(),
    }
}

async fn create_note_handler(
    State(state): State<Arc<MaiState>>,
    Json(payload): Json<NotePayload>,
) -> Response {
    if payload.title.trim().is_empty() && payload.content.trim().is_empty() {
        return (
            StatusCode::BAD_REQUEST,
            Json(serde_json::json!({ "error": "Note title or content is required" })),
        )
            .into_response();
    }
    match state.db.create_note(payload.title, payload.content, payload.category, payload.pinned) {
        Ok(note) => (StatusCode::CREATED, Json(note)).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(serde_json::json!({ "error": e }))).into_response(),
    }
}

async fn update_note_handler(
    State(state): State<Arc<MaiState>>,
    Path(id): Path<String>,
    Json(payload): Json<NotePayload>,
) -> Response {
    match state.db.update_note(&id, payload.title, payload.content, payload.category, payload.pinned) {
        Ok(note) => Json(note).into_response(),
        Err(e) => (StatusCode::NOT_FOUND, Json(serde_json::json!({ "error": e }))).into_response(),
    }
}

async fn delete_note_handler(
    State(state): State<Arc<MaiState>>,
    Path(id): Path<String>,
) -> Response {
    match state.db.delete_note(&id) {
        Ok(true) => Json(serde_json::json!({ "ok": true, "id": id })).into_response(),
        Ok(false) => (StatusCode::NOT_FOUND, Json(serde_json::json!({ "error": "Note not found" }))).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(serde_json::json!({ "error": e }))).into_response(),
    }
}

async fn sync_notes_handler(
    State(state): State<Arc<MaiState>>,
    Json(payload): Json<SyncPayload>,
) -> Response {
    match state.db.sync_notes(&payload.notes) {
        Ok((notes, synced_count)) => Json(SyncResponse { notes, synced_count }).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(serde_json::json!({ "error": e }))).into_response(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::actions::execute_action;
    use crate::config::{constant_time_eq, AppConfig};
    use crate::files::{quick_local_summary, read_approved_text_file, search_in_roots};
    use axum::body::Body;
    use axum::http::Request as HttpRequest;
    use http_body_util::BodyExt;
    use tower::ServiceExt;

    #[test]
    fn config_persists_token_across_reloads() {
        let dir = tempfile::tempdir().unwrap();
        let cfg1 = AppConfig::load_or_create(dir.path()).unwrap();
        assert_eq!(cfg1.auth_token.len(), 64);
        assert_eq!(cfg1.persona, Persona::FriendlyGirl);
        assert_eq!(cfg1.language, Language::Hinglish);
        let cfg2 = AppConfig::load_or_create(dir.path()).unwrap();
        assert_eq!(cfg1.auth_token, cfg2.auth_token);
        assert!(constant_time_eq(&cfg1.auth_token, &cfg2.auth_token));
        assert!(!constant_time_eq(&cfg1.auth_token, "wrong"));
    }

    #[test]
    fn sqlite_crud_sync_and_recall() {
        let db = crate::db::Database::open_in_memory().unwrap();
        let n1 = db
            .create_note("Redmi Tips".into(), "Use Qwen2.5-1.5B GGUF Q4_K_M".into(), "tech".into(), true)
            .unwrap();
        let _n2 = db
            .create_note("Groceries".into(), "Milk and apples".into(), "todo".into(), false)
            .unwrap();

        let search = db.list_notes(Some("Qwen"), false).unwrap();
        assert_eq!(search.len(), 1);
        assert_eq!(search[0].id, n1.id);

        let updated = db
            .update_note(&n1.id, "Redmi 12 Tips".into(), "Updated content".into(), "tech".into(), true)
            .unwrap();
        assert_eq!(updated.title, "Redmi 12 Tips");

        let recalled = db.recall_notes_for_prompt("redmi tips", 2).unwrap();
        assert_eq!(recalled[0].id, n1.id);

        assert!(db.delete_note(&n1.id).unwrap());
        assert_eq!(db.list_notes(None, false).unwrap().len(), 1);
    }

    #[test]
    fn prompt_builder_respects_all_settings() {
        let note = Note {
            id: "1".into(),
            title: "PC Spec".into(),
            content: "i3-2130 8GB RAM".into(),
            category: "note".into(),
            pinned: true,
            created_at: 1,
            updated_at: 1,
            deleted: false,
        };
        let p = build_system_prompt(
            Persona::Jarvis,
            "Always end with a crisp status.",
            Language::Hinglish,
            ReplyLength::Short,
            &[note],
        );
        assert!(p.contains("J.A.R.V.I.S."));
        assert!(p.contains("Hinglish"));
        assert!(p.contains("very short"));
        assert!(p.contains("Always end with a crisp status."));
        assert!(p.contains("PC Spec"));
    }

    #[test]
    fn safe_action_gates_and_allowlist() {
        let blocked = execute_action(&ActionRequest {
            action: "delete_system32".into(),
            target: "".into(),
            confirmed: true,
        });
        assert!(!blocked.ok);

        let lock = execute_action(&ActionRequest {
            action: "lock_pc".into(),
            target: "".into(),
            confirmed: false,
        });
        assert!(!lock.ok);
        assert!(lock.needs_confirmation);

        let bad_app = execute_action(&ActionRequest {
            action: "open_app".into(),
            target: "regedit".into(),
            confirmed: true,
        });
        assert!(!bad_app.ok);
    }

    #[test]
    fn intent_parser_handles_english_and_hinglish() {
        let a = parse_pc_intent("Chrome khol do").unwrap();
        assert_eq!(a.action, "open_app");
        assert_eq!(a.target, "chrome");

        let b = parse_pc_intent("awaz badhao").unwrap();
        assert_eq!(b.action, "media");
        assert_eq!(b.target, "vol_up");

        let c = parse_pc_intent("lock pc").unwrap();
        assert_eq!(c.action, "lock_pc");
        assert!(!c.confirmed);
    }

    #[test]
    fn file_search_and_traversal_block() {
        let dir = tempfile::tempdir().unwrap();
        let docs = dir.path().join("Documents");
        std::fs::create_dir_all(&docs).unwrap();
        let f = docs.join("notes.md");
        std::fs::write(&f, "# MAi Notes\nOffline assistant ready.").unwrap();

        let roots = vec![("Documents".to_string(), docs)];
        let found = search_in_roots(&roots, "notes", Some("md"), 10);
        assert_eq!(found.len(), 1);

        let (name, content) = read_approved_text_file(f.to_str().unwrap(), &roots).unwrap();
        let sum = quick_local_summary(&name, f.to_str().unwrap(), &content);
        assert!(sum.summary.contains("MAi Notes"));

        let outside = dir.path().join("secret.txt");
        std::fs::write(&outside, "secret").unwrap();
        let denied = read_approved_text_file(outside.to_str().unwrap(), &roots);
        assert!(denied.is_err());
    }

    #[tokio::test]
    async fn server_enforces_token_and_serves_notes_crud() {
        let dir = tempfile::tempdir().unwrap();
        let state = MaiState::initialize(dir.path().to_path_buf()).unwrap();
        let token = state.get_config().auth_token;
        let app = build_router(state);

        // /api/health works without token
        let health_resp = app
            .clone()
            .oneshot(HttpRequest::builder().uri("/api/health").body(Body::empty()).unwrap())
            .await
            .unwrap();
        assert_eq!(health_resp.status(), StatusCode::OK);

        // /api/notes rejects missing token
        let unauth_resp = app
            .clone()
            .oneshot(HttpRequest::builder().uri("/api/notes").body(Body::empty()).unwrap())
            .await
            .unwrap();
        assert_eq!(unauth_resp.status(), StatusCode::UNAUTHORIZED);

        // POST /api/notes succeeds with valid X-MAi-Token
        let create_resp = app
            .clone()
            .oneshot(
                HttpRequest::builder()
                    .method("POST")
                    .uri("/api/notes")
                    .header("content-type", "application/json")
                    .header(TOKEN_HEADER, &token)
                    .body(Body::from(r#"{"title":"Test","content":"Hello MAi","category":"note","pinned":true}"#))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(create_resp.status(), StatusCode::CREATED);
        let bytes = create_resp.into_body().collect().await.unwrap().to_bytes();
        let created: Note = serde_json::from_slice(&bytes).unwrap();
        assert_eq!(created.title, "Test");
    }
}
