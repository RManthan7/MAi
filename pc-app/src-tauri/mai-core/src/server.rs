use axum::{
    body::Body,
    extract::{ConnectInfo, DefaultBodyLimit, Path, Query, Request, State},
    http::{header, HeaderMap, Method, StatusCode},
    middleware::{self, Next},
    response::{IntoResponse, Response},
    routing::{delete, get, post, put},
    Json, Router,
};
use futures_util::StreamExt;
use serde::{Deserialize, Serialize};
use std::net::SocketAddr;
use std::sync::Arc;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tower_http::cors::{Any, CorsLayer};

use crate::actions::{capture_screenshot, execute_action_with_dir, ActionRequest, ActionResult};
use crate::config::{constant_time_eq, Language, Persona, ReplyLength};
use crate::db::Note;
use crate::file_share::{
    delete_shared_file, guess_mime_type, list_shared_files, resolve_shared_file,
    sanitize_shared_filename, shared_dir, SharedFileInfo,
};
use crate::files::search_user_files;
use crate::image_gen::{detect_local_image_engine, generate_local_image, ImageGenRequest};
use crate::intent_parser::{parse_image_command, parse_pc_intents};
use crate::ollama::{ChatTurn, OllamaClient};
use crate::prompt::{build_system_prompt, match_instant_greeting, sanitize_assistant_reply, IMAGE_OFFLINE_MSG};
use crate::web_search::{
    format_web_context_for_llm, needs_web_search, perform_web_lookup, WebSource,
};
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
    #[serde(default)]
    pub web_search_enabled: Option<bool>,
}

#[derive(Serialize)]
pub struct ChatResponse {
    pub reply: String,
    pub model: String,
    pub action_executed: Option<ActionResult>,
    #[serde(default)]
    pub actions_executed: Vec<ActionResult>,
    #[serde(default)]
    pub sources: Vec<WebSource>,
    pub done: bool,
}

#[derive(Deserialize)]
struct WebSearchPayload {
    query: String,
}

#[derive(Deserialize)]
struct BatchActionsPayload {
    actions: Vec<ActionRequest>,
}

#[derive(Deserialize)]
struct UploadQuery {
    name: String,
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
        .route("/api/actions/batch", post(batch_actions_handler))
        .route("/api/screenshot", post(screenshot_handler))
        .route("/api/files/shared", get(list_shared_handler))
        .route("/api/files/upload", post(upload_shared_handler))
        .route("/api/files/download/:name", get(download_shared_handler))
        .route("/api/files/shared/:name", delete(delete_shared_handler))
        .route("/api/image/status", get(image_status_handler))
        .route("/api/image/generate", post(image_generate_handler))
        .route("/api/web/search", post(web_search_handler))
        .route("/api/notes", get(list_notes_handler).post(create_note_handler))
        .route("/api/notes/:id", put(update_note_handler).delete(delete_note_handler))
        .route("/api/notes/sync", post(sync_notes_handler))
        .layer(DefaultBodyLimit::disable())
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

    let cfg = state.get_config();
    let persona = payload.persona.unwrap_or(cfg.persona);
    let language = payload.language.unwrap_or(cfg.language);

    // 0. Intercept image-generation intents before the text LLM (prevents fake Unsplash links!)
    if let Some(img_prompt) = parse_image_command(&user_msg) {
        let status = detect_local_image_engine().await;
        if !status.online {
            return Json(ChatResponse {
                reply: IMAGE_OFFLINE_MSG.to_string(),
                model: "image-studio".to_string(),
                action_executed: None,
                actions_executed: Vec::new(),
                sources: Vec::new(),
                done: true,
            })
            .into_response();
        }
        let enhanced = format!(
            "{img_prompt}, highly detailed, cinematic lighting, crisp focus, sharp composition"
        );
        let gen = generate_local_image(
            &state.data_dir,
            &ImageGenRequest {
                prompt: enhanced,
                negative_prompt: String::new(),
                width: 512,
                height: 512,
                steps: 20,
            },
        )
        .await;
        let reply = if gen.ok {
            format!(
                "Image generated ({}): \"{}\" (saved as {}). Image Studio / Shared Files mein open aur preview kar sakte ho.",
                gen.backend, img_prompt, gen.filename
            )
        } else {
            gen.message
        };
        return Json(ChatResponse {
            reply,
            model: "image-studio".to_string(),
            action_executed: None,
            actions_executed: Vec::new(),
            sources: Vec::new(),
            done: true,
        })
        .into_response();
    }

    // 1. Check fast offline chained command router first
    let intents = parse_pc_intents(&user_msg);
    if !intents.is_empty() {
        let dir = shared_dir(&state.data_dir);
        let mut results = Vec::new();
        let mut messages = Vec::new();
        for intent in intents {
            let res = execute_action_with_dir(&intent, Some(&dir));
            let msg = if res.needs_confirmation {
                format!("{} Confirm in Actions.", res.message)
            } else {
                res.message.clone()
            };
            messages.push(msg);
            results.push(res);
        }
        let reply = messages.join(" ");
        let first = results.first().cloned();
        return Json(ChatResponse {
            reply,
            model: "local-router".to_string(),
            action_executed: first,
            actions_executed: results,
            sources: Vec::new(),
            done: true,
        })
        .into_response();
    }

    // 2. Warm instant persona greeting even if Ollama is offline
    if let Some(greeting) = match_instant_greeting(&user_msg, persona, language) {
        return Json(ChatResponse {
            reply: greeting,
            model: "instant-persona".to_string(),
            action_executed: None,
            actions_executed: Vec::new(),
            sources: Vec::new(),
            done: true,
        })
        .into_response();
    }

    // 3. Optional live zero-API-key web search when enabled and query needs current info
    let web_on = payload.web_search_enabled.unwrap_or(cfg.web_search_enabled);
    let web_lookup = if web_on && needs_web_search(&user_msg) {
        let res = perform_web_lookup(&user_msg).await;
        if res.ok { Some(res) } else { None }
    } else {
        None
    };

    // 4. Offload to local Ollama (or return clean web lookup card if Ollama is offline!)
    let models = match state.ollama.list_models().await {
        Ok(m) => m,
        Err(err) => {
            if let Some(wl) = web_lookup {
                return Json(ChatResponse {
                    reply: format!("Live web results for \"{}\":\n{}", wl.query, wl.summary),
                    model: "web-lookup".to_string(),
                    action_executed: None,
                    actions_executed: Vec::new(),
                    sources: wl.sources,
                    done: true,
                })
                .into_response();
            }
            return (
                StatusCode::SERVICE_UNAVAILABLE,
                Json(serde_json::json!({
                    "error": format!("Local Ollama is not running: {err}. Start Ollama and pull qwen2.5:3b (smart) or qwen2.5:1.5b / llama3.2:1b (lightweight).")
                })),
            )
                .into_response();
        }
    };

    let requested = payload.model.as_deref().unwrap_or(&cfg.active_model);
    let model = OllamaClient::pick_best_model(&models, requested);
    if model.is_empty() {
        if let Some(wl) = web_lookup {
            return Json(ChatResponse {
                reply: format!("Live web results for \"{}\":\n{}", wl.query, wl.summary),
                model: "web-lookup".to_string(),
                action_executed: None,
                actions_executed: Vec::new(),
                sources: wl.sources,
                done: true,
            })
            .into_response();
        }
        return (
            StatusCode::SERVICE_UNAVAILABLE,
            Json(serde_json::json!({
                "error": "No Ollama models installed yet. Run: ollama pull qwen2.5:3b (or qwen2.5:1.5b for faster CPU replies)"
            })),
        )
            .into_response();
    }

    let memory_on = payload.memory_enabled.unwrap_or(cfg.memory_enabled);
    let recalled = if memory_on {
        state.db.recall_notes_for_prompt(&user_msg, 2).unwrap_or_default()
    } else {
        Vec::new()
    };

    let mut system_prompt = build_system_prompt(
        persona,
        payload.custom_system_prompt.as_deref().unwrap_or(&cfg.custom_system_prompt),
        language,
        payload.reply_length.unwrap_or(cfg.reply_length),
        &recalled,
    );
    if memory_on {
        system_prompt.push_str(&state.db.recall_for_prompt(&user_msg, None, 2));
    }
    let sources = if let Some(ref wl) = web_lookup {
        system_prompt.push_str(&format_web_context_for_llm(wl));
        wl.sources.clone()
    } else {
        Vec::new()
    };

    let mut turns = vec![ChatTurn {
        role: "system".to_string(),
        content: system_prompt,
    }];
    let filtered_hist: Vec<ChatTurn> = payload
        .history
        .into_iter()
        .filter(|h| {
            (h.role == "user" || h.role == "assistant")
                && !h.content.trim().is_empty()
                && !h.content.contains("Image Studio engine connect nahi hai")
        })
        .collect();
    let start = filtered_hist.len().saturating_sub(4);
    turns.extend(filtered_hist.into_iter().skip(start));
    turns.push(ChatTurn {
        role: "user".to_string(),
        content: user_msg,
    });

    match state.ollama.chat(&model, turns).await {
        Ok(reply) => Json(ChatResponse {
            reply: sanitize_assistant_reply(&reply),
            model,
            action_executed: None,
            actions_executed: Vec::new(),
            sources,
            done: true,
        })
        .into_response(),
        Err(err) => {
            if let Some(wl) = web_lookup {
                return Json(ChatResponse {
                    reply: format!("Live web results for \"{}\":\n{}", wl.query, wl.summary),
                    model: "web-lookup".to_string(),
                    action_executed: None,
                    actions_executed: Vec::new(),
                    sources: wl.sources,
                    done: true,
                })
                .into_response();
            }
            (
                StatusCode::BAD_GATEWAY,
                Json(serde_json::json!({ "error": err })),
            )
                .into_response()
        }
    }
}

async fn web_search_handler(Json(payload): Json<WebSearchPayload>) -> Json<crate::web_search::WebLookupResult> {
    Json(perform_web_lookup(&payload.query).await)
}

async fn action_handler(
    State(state): State<Arc<MaiState>>,
    Json(req): Json<ActionRequest>,
) -> Json<ActionResult> {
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
    let dir = shared_dir(&state.data_dir);
    Json(execute_action_with_dir(&req, Some(&dir)))
}

async fn batch_actions_handler(
    State(state): State<Arc<MaiState>>,
    Json(payload): Json<BatchActionsPayload>,
) -> Json<Vec<ActionResult>> {
    let dir = shared_dir(&state.data_dir);
    let results = payload
        .actions
        .iter()
        .take(10)
        .map(|req| execute_action_with_dir(req, Some(&dir)))
        .collect();
    Json(results)
}

async fn screenshot_handler(State(state): State<Arc<MaiState>>) -> Json<ActionResult> {
    let dir = shared_dir(&state.data_dir);
    Json(capture_screenshot(Some(&dir)))
}

async fn list_shared_handler(State(state): State<Arc<MaiState>>) -> Response {
    match list_shared_files(&state.data_dir) {
        Ok(files) => Json(files).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(serde_json::json!({ "error": e }))).into_response(),
    }
}

/// Streams ANY uploaded file type (APK, ZIP, RAR, 7z, game mods, OBB, photos, videos, PDFs)
/// directly to disk in chunks so memory stays tiny even for multi-GB transfers.
async fn upload_shared_handler(
    State(state): State<Arc<MaiState>>,
    Query(query): Query<UploadQuery>,
    req: Request,
) -> Response {
    let safe_name = match sanitize_shared_filename(&query.name) {
        Ok(n) => n,
        Err(e) => {
            return (StatusCode::BAD_REQUEST, Json(serde_json::json!({ "error": e }))).into_response();
        }
    };

    let dir = shared_dir(&state.data_dir);
    let part_path = dir.join(format!("{safe_name}.mai_part"));
    let final_path = dir.join(&safe_name);

    let mut file = match tokio::fs::File::create(&part_path).await {
        Ok(f) => f,
        Err(e) => {
            return (
                StatusCode::INTERNAL_SERVER_ERROR,
                Json(serde_json::json!({ "error": format!("Failed to create target file: {e}") })),
            )
                .into_response();
        }
    };

    let mut body_stream = req.into_body().into_data_stream();
    let mut total_bytes: u64 = 0;

    while let Some(chunk_res) = body_stream.next().await {
        match chunk_res {
            Ok(bytes) => {
                total_bytes += bytes.len() as u64;
                if let Err(e) = file.write_all(&bytes).await {
                    let _ = tokio::fs::remove_file(&part_path).await;
                    return (
                        StatusCode::INTERNAL_SERVER_ERROR,
                        Json(serde_json::json!({ "error": format!("Disk write error: {e}") })),
                    )
                        .into_response();
                }
            }
            Err(e) => {
                let _ = tokio::fs::remove_file(&part_path).await;
                return (
                    StatusCode::BAD_REQUEST,
                    Json(serde_json::json!({ "error": format!("Upload stream interrupted: {e}") })),
                )
                    .into_response();
            }
        }
    }

    if let Err(e) = file.flush().await {
        let _ = tokio::fs::remove_file(&part_path).await;
        return (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(serde_json::json!({ "error": format!("Flush failed: {e}") })),
        )
            .into_response();
    }
    drop(file);

    if let Err(e) = tokio::fs::rename(&part_path, &final_path).await {
        let _ = tokio::fs::remove_file(&part_path).await;
        return (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(serde_json::json!({ "error": format!("Finalize failed: {e}") })),
        )
            .into_response();
    }

    let encoded = crate::intent_parser::url_encode(&safe_name);
    let info = SharedFileInfo {
        content_type: guess_mime_type(&safe_name),
        download_path: format!("/api/files/download/{encoded}"),
        name: safe_name,
        size_bytes: total_bytes,
        modified_ms: chrono::Utc::now().timestamp_millis(),
    };
    (StatusCode::CREATED, Json(info)).into_response()
}

/// Streams ANY shared file back in 64 KB chunks preserving exact filename & extension.
async fn download_shared_handler(
    State(state): State<Arc<MaiState>>,
    Path(name): Path<String>,
) -> Response {
    let path = match resolve_shared_file(&state.data_dir, &name) {
        Ok(p) => p,
        Err(e) => {
            return (StatusCode::NOT_FOUND, Json(serde_json::json!({ "error": e }))).into_response();
        }
    };
    let file = match tokio::fs::File::open(&path).await {
        Ok(f) => f,
        Err(e) => {
            return (StatusCode::NOT_FOUND, Json(serde_json::json!({ "error": e.to_string() }))).into_response();
        }
    };
    let size = file.metadata().await.map(|m| m.len()).unwrap_or(0);
    let exact_name = path
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("file")
        .to_string();
    let mime = guess_mime_type(&exact_name);

    let stream = futures_util::stream::unfold(file, |mut f| async move {
        let mut buf = vec![0u8; 64 * 1024];
        match f.read(&mut buf).await {
            Ok(0) => None,
            Ok(n) => {
                buf.truncate(n);
                Some((Ok::<_, std::io::Error>(axum::body::Bytes::from(buf)), f))
            }
            Err(e) => Some((Err(e), f)),
        }
    });

    Response::builder()
        .status(StatusCode::OK)
        .header(header::CONTENT_TYPE, mime)
        .header(header::CONTENT_LENGTH, size.to_string())
        .header(
            header::CONTENT_DISPOSITION,
            format!("attachment; filename=\"{}\"", exact_name.replace('"', "_")),
        )
        .body(Body::from_stream(stream))
        .unwrap_or_else(|_| StatusCode::INTERNAL_SERVER_ERROR.into_response())
}

async fn delete_shared_handler(
    State(state): State<Arc<MaiState>>,
    Path(name): Path<String>,
) -> Response {
    match delete_shared_file(&state.data_dir, &name) {
        Ok(true) => Json(serde_json::json!({ "ok": true, "name": name })).into_response(),
        Ok(false) => (StatusCode::NOT_FOUND, Json(serde_json::json!({ "error": "File not found" }))).into_response(),
        Err(e) => (StatusCode::NOT_FOUND, Json(serde_json::json!({ "error": e }))).into_response(),
    }
}

async fn image_status_handler() -> Json<crate::image_gen::ImageEngineStatus> {
    Json(detect_local_image_engine().await)
}

async fn image_generate_handler(
    State(state): State<Arc<MaiState>>,
    Json(req): Json<ImageGenRequest>,
) -> Json<crate::image_gen::ImageGenResult> {
    Json(generate_local_image(&state.data_dir, &req).await)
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
    use crate::actions::{execute_action, is_safe_search_url};
    use crate::config::{constant_time_eq, AppConfig};
    use crate::files::{quick_local_summary, read_approved_text_file, search_in_roots};
    use crate::intent_parser::parse_pc_intent;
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
    fn prompt_builder_and_instant_greetings() {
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
            Persona::Friday,
            "Always end with a crisp status.",
            Language::Hinglish,
            ReplyLength::Short,
            &[note],
        );
        assert!(p.contains("F.R.I.D.A.Y."));
        assert!(p.contains("Hinglish"));
        assert!(p.contains("PC Spec"));

        assert!(match_instant_greeting("hii", Persona::FriendlyGirl, Language::Hinglish).is_some());
        assert!(match_instant_greeting("kaise ho", Persona::Jarvis, Language::Hinglish).is_some());
        assert!(match_instant_greeting("hello", Persona::Friday, Language::English).is_some());
        assert!(match_instant_greeting("explain quantum mechanics", Persona::Jarvis, Language::English).is_none());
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

        assert!(is_safe_search_url("https://www.youtube.com/results?search_query=Techno+Gamers"));
        assert!(!is_safe_search_url("https://evil.example.com/steal"));
    }

    #[test]
    fn chained_intent_and_deeplink_search_parsing() {
        let yt = parse_pc_intents("open YouTube and search Techno Gamers");
        assert_eq!(yt.len(), 1);
        assert_eq!(yt[0].action, "open_url");
        assert_eq!(yt[0].target, "https://www.youtube.com/results?search_query=Techno+Gamers");

        let ig = parse_pc_intents("open Instagram and search Virat Kohli");
        assert_eq!(ig.len(), 1);
        assert_eq!(ig[0].target, "https://www.instagram.com/ViratKohli/");

        let chain = parse_pc_intents("open chrome and mute and screenshot");
        assert_eq!(chain.len(), 3);
        assert_eq!(chain[0].action, "open_app");
        assert_eq!(chain[1].action, "media");
        assert_eq!(chain[2].action, "screenshot");

        let a = parse_pc_intent("Chrome khol do").unwrap();
        assert_eq!(a.action, "open_app");
        assert_eq!(a.target, "chrome");

        let b = parse_pc_intent("awaz badhao").unwrap();
        assert_eq!(b.action, "media");
        assert_eq!(b.target, "vol_up");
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
    async fn server_enforces_token_universal_file_share_and_notes() {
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

        // Universal file share: upload an APK / game mod file preserving exact extension!
        let payload = b"FAKE_APK_OR_MOD_BYTES_123456";
        let up_resp = app
            .clone()
            .oneshot(
                HttpRequest::builder()
                    .method("POST")
                    .uri("/api/files/upload?name=gta_mod_v2.apk")
                    .header(TOKEN_HEADER, &token)
                    .body(Body::from(payload.to_vec()))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(up_resp.status(), StatusCode::CREATED);

        // Download it back and verify byte-for-byte identity
        let dl_resp = app
            .clone()
            .oneshot(
                HttpRequest::builder()
                    .uri("/api/files/download/gta_mod_v2.apk")
                    .header(TOKEN_HEADER, &token)
                    .body(Body::empty())
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(dl_resp.status(), StatusCode::OK);
        let dl_bytes = dl_resp.into_body().collect().await.unwrap().to_bytes();
        assert_eq!(&dl_bytes[..], payload);

        // Verify instant greeting over /api/chat even with Ollama offline
        let chat_resp = app
            .clone()
            .oneshot(
                HttpRequest::builder()
                    .method("POST")
                    .uri("/api/chat")
                    .header("content-type", "application/json")
                    .header(TOKEN_HEADER, &token)
                    .body(Body::from(r#"{"message":"hii"}"#))
                    .unwrap(),
            )
            .await
            .unwrap();
        assert_eq!(chat_resp.status(), StatusCode::OK);
    }

    #[test]
    fn web_search_helpers_and_ssrf_guard() {
        use crate::web_search::{
            extract_search_query, extract_weather_city, html_to_readable_text, is_public_http_url,
            needs_web_search, parse_ddg_html_results,
        };

        assert!(needs_web_search("today's weather in Mumbai"));
        assert!(needs_web_search("latest news about SpaceX"));
        assert!(needs_web_search("search online for Rust Tauri"));
        assert!(!needs_web_search("hi"));

        assert_eq!(extract_search_query("search online for Rust Tauri"), "Rust Tauri");
        assert_eq!(extract_weather_city("weather in Mumbai today").as_deref(), Some("Mumbai"));

        assert!(is_public_http_url("https://en.wikipedia.org/wiki/Rust"));
        assert!(!is_public_http_url("http://127.0.0.1:48880/api/status"));
        assert!(!is_public_http_url("http://192.168.1.5/admin"));
        assert!(!is_public_http_url("http://localhost:11434"));

        let sample = "<html><head><style>.x{}</style><script>alert(1)</script></head><body><p>Hello &amp; <b>world</b></p></body></html>";
        let clean = html_to_readable_text(sample, 100);
        assert_eq!(clean, "Hello & world");

        let ddg = r#"<a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fpost">Example Post</a><a class="result__snippet">Fresh snippet text.</a>"#;
        let parsed = parse_ddg_html_results(ddg, 3);
        assert_eq!(parsed.len(), 1);
        assert_eq!(parsed[0].url, "https://example.com/post");
        assert_eq!(parsed[0].title, "Example Post");
        assert!(parsed[0].snippet.contains("Fresh snippet"));
    }

    #[test]
    fn conversations_and_fts5_word_by_word_recall() {
        let db = crate::db::Database::open_in_memory().unwrap();
        let c1 = db.create_conversation(None).unwrap();
        db.add_message_in_conversation(&c1.id, "user", "My secret project codename is ArcReactor77", "local", "[]").unwrap();
        db.add_message_in_conversation(&c1.id, "assistant", "Got it, saved ArcReactor77!", "local", "[]").unwrap();

        let convs = db.list_conversations(None).unwrap();
        assert_eq!(convs.len(), 1);
        assert!(convs[0].title.contains("My secret project"));

        let c2 = db.create_conversation(None).unwrap();
        let hits = db.search_memories("ArcReactor77", 5).unwrap();
        assert!(!hits.is_empty());
        assert!(hits.iter().any(|h| h.content.contains("ArcReactor77")));

        let recall = db.recall_for_prompt("What was my codename ArcReactor77?", Some(&c2.id), 4);
        assert!(recall.contains("ArcReactor77"));

        assert!(db.rename_conversation(&c1.id, "Arc Reactor Notes").unwrap());
        assert!(db.pin_conversation(&c1.id, true).unwrap());
        let stats = db.memory_stats();
        assert_eq!(stats.fts_engine, "SQLite FTS5");
        assert_eq!(stats.conversation_count, 2);
        assert_eq!(stats.message_count, 2);

        assert!(db.delete_conversation(&c1.id).unwrap());
        assert_eq!(db.search_memories("ArcReactor77", 5).unwrap().len(), 0);
    }

    #[test]
    fn image_intent_and_reply_sanitization() {
        assert_eq!(parse_image_command("generate image of a white horse").as_deref(), Some("white horse"));
        assert_eq!(
            parse_image_command("create an image of a sunset and mountains").as_deref(),
            Some("sunset and mountains")
        );
        assert_eq!(parse_image_command("draw a futuristic car").as_deref(), Some("futuristic car"));
        assert_eq!(parse_image_command("banao photo white horse").as_deref(), Some("white horse"));
        assert_eq!(parse_image_command("ek white horse ki photo banao").as_deref(), Some("white horse"));
        assert!(parse_image_command("what is image generation").is_none());
        assert!(parse_image_command("open YouTube and search drawing tutorial").is_none());
        assert!(parse_image_command("create a note about images").is_none());
        assert!(parse_image_command("create an article").is_none());

        assert_eq!(
            sanitize_assistant_reply("Hello ji!<|im_end|><|endoftext|>garbage"),
            "Hello ji!"
        );
        let img_stripped = sanitize_assistant_reply("![White Horse](https://images.unsplash.com/photo-123)");
        assert!(!img_stripped.contains("unsplash.com"));
        assert!(img_stripped.contains("Image Studio"));

        let notes = vec![
            Note {
                id: "1".into(), title: "N1".into(), content: "a".repeat(300),
                category: "note".into(), pinned: false, created_at: 0, updated_at: 0, deleted: false,
            },
            Note {
                id: "2".into(), title: "N2".into(), content: "b".repeat(300),
                category: "note".into(), pinned: false, created_at: 0, updated_at: 0, deleted: false,
            },
            Note {
                id: "3".into(), title: "N3".into(), content: "SHOULD_NOT_APPEAR".into(),
                category: "note".into(), pinned: false, created_at: 0, updated_at: 0, deleted: false,
            },
        ];
        let prompt = build_system_prompt(Persona::Jarvis, "", Language::Hinglish, ReplyLength::Short, &notes);
        assert!(prompt.contains("do NOT repeat"));
        assert!(prompt.contains("Never output fake image URLs"));
        assert!(prompt.contains("STRICT: Reply ONLY in natural Roman-script Hinglish"));
        assert!(!prompt.contains("SHOULD_NOT_APPEAR"));
        assert_eq!(crate::ollama::PREFERRED_MODELS[0], "qwen2.5:3b");
    }
}
