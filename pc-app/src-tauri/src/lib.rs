use futures_util::StreamExt;
use mai_core::actions::{capture_screenshot, execute_action_with_dir, ActionRequest, ActionResult};
use mai_core::config::AppConfig;
use mai_core::db::{ChatMessage, Conversation, MemoryHit, MemoryStats, Note};
use mai_core::file_share::{
    delete_shared_file, list_shared_files, share_local_pc_file, shared_dir, SharedFileInfo,
};
use mai_core::files::{
    approved_user_roots, quick_local_summary, read_approved_text_file, search_user_files,
    FileEntry, FileSummary,
};
use mai_core::image_gen::{
    detect_local_image_engine, generate_local_image, ImageEngineStatus, ImageGenRequest,
    ImageGenResult,
};
use mai_core::intent_parser::{parse_image_command, parse_pc_intents};
use mai_core::ollama::{ChatTurn, OllamaClient, OllamaModel};
use mai_core::prompt::{
    build_system_prompt, match_instant_greeting, sanitize_assistant_reply, IMAGE_OFFLINE_MSG,
};
use mai_core::server::start_server;
use mai_core::web_search::{
    format_web_context_for_llm, needs_web_search, perform_web_lookup, WebLookupResult, WebSource,
};
use mai_core::MaiState;
use serde::Serialize;
use std::sync::Arc;
use tauri::{AppHandle, Emitter, Manager, State};

#[derive(Serialize)]
struct RuntimeStatus {
    cpu_percent: f32,
    ram_used_mb: u64,
    ram_total_mb: u64,
    ram_percent: f32,
    hostname: String,
    platform: String,
    ollama_online: bool,
    active_model: String,
    models: Vec<OllamaModel>,
    server_port: u16,
    local_ip: String,
    last_phone_seen: Option<String>,
    last_phone_ip: Option<String>,
    shared_dir_path: String,
}

#[derive(Clone, Serialize)]
struct StreamChunkEvent {
    request_id: String,
    delta: String,
    done: bool,
    model: String,
}

#[derive(Serialize)]
struct ChatSendResult {
    reply: String,
    model: String,
    action_executed: Option<ActionResult>,
    sources: Vec<WebSource>,
}

#[tauri::command]
fn get_config(state: State<'_, Arc<MaiState>>) -> AppConfig {
    state.get_config()
}

#[tauri::command]
fn save_config(state: State<'_, Arc<MaiState>>, config: AppConfig) -> Result<AppConfig, String> {
    state.update_config(config)
}

#[tauri::command]
fn regenerate_token(state: State<'_, Arc<MaiState>>) -> Result<AppConfig, String> {
    state.regenerate_token()
}

#[tauri::command]
async fn get_runtime_status(state: State<'_, Arc<MaiState>>) -> Result<RuntimeStatus, String> {
    let cfg = state.get_config();
    let stats = {
        let mut mon = state.monitor.lock().expect("monitor lock poisoned");
        mon.snapshot()
    };
    let (ollama_online, models, active_model) = match state.ollama.list_models().await {
        Ok(list) => {
            let best = OllamaClient::pick_best_model(&list, &cfg.active_model);
            (true, list, best)
        }
        Err(_) => (false, Vec::new(), cfg.active_model),
    };
    let local_ip = local_ip_address::local_ip()
        .map(|ip| ip.to_string())
        .unwrap_or_else(|_| "127.0.0.1".to_string());
    let last_phone_seen = state.last_phone_seen.lock().ok().and_then(|g| g.clone());
    let last_phone_ip = state.last_phone_ip.lock().ok().and_then(|g| g.clone());
    let sdir = shared_dir(&state.data_dir).to_string_lossy().to_string();

    Ok(RuntimeStatus {
        cpu_percent: stats.cpu_percent,
        ram_used_mb: stats.ram_used_mb,
        ram_total_mb: stats.ram_total_mb,
        ram_percent: stats.ram_percent,
        hostname: stats.hostname,
        platform: stats.platform,
        ollama_online,
        active_model,
        models,
        server_port: cfg.server_port,
        local_ip,
        last_phone_seen,
        last_phone_ip,
        shared_dir_path: sdir,
    })
}

#[tauri::command]
fn run_pc_action(state: State<'_, Arc<MaiState>>, req: ActionRequest) -> ActionResult {
    let dir = shared_dir(&state.data_dir);
    execute_action_with_dir(&req, Some(&dir))
}

#[tauri::command]
fn take_screenshot(state: State<'_, Arc<MaiState>>) -> ActionResult {
    let dir = shared_dir(&state.data_dir);
    capture_screenshot(Some(&dir))
}

#[tauri::command]
fn list_shared(state: State<'_, Arc<MaiState>>) -> Result<Vec<SharedFileInfo>, String> {
    list_shared_files(&state.data_dir)
}

#[tauri::command]
fn share_pc_file(state: State<'_, Arc<MaiState>>, path: String) -> Result<SharedFileInfo, String> {
    share_local_pc_file(&state.data_dir, &path)
}

#[tauri::command]
fn remove_shared_file(state: State<'_, Arc<MaiState>>, name: String) -> Result<bool, String> {
    delete_shared_file(&state.data_dir, &name)
}

#[tauri::command]
async fn get_image_engine_status() -> ImageEngineStatus {
    detect_local_image_engine().await
}

#[tauri::command]
async fn generate_image_local(
    state: State<'_, Arc<MaiState>>,
    req: ImageGenRequest,
) -> Result<ImageGenResult, String> {
    Ok(generate_local_image(&state.data_dir, &req).await)
}

#[tauri::command]
fn search_files(query: String, extension: Option<String>) -> Vec<FileEntry> {
    search_user_files(&query, extension.as_deref(), Some(80))
}

#[tauri::command]
async fn summarize_file(
    state: State<'_, Arc<MaiState>>,
    path: String,
    use_ollama: bool,
) -> Result<FileSummary, String> {
    let roots = approved_user_roots();
    let (name, content) = read_approved_text_file(&path, &roots)?;
    let mut base = quick_local_summary(&name, &path, &content);

    if use_ollama {
        let cfg = state.get_config();
        if let Ok(models) = state.ollama.list_models().await {
            let model = OllamaClient::pick_best_model(&models, &cfg.active_model);
            if !model.is_empty() {
                let excerpt: String = content.chars().take(3500).collect();
                let turns = vec![
                    ChatTurn {
                        role: "system".to_string(),
                        content: "Summarize the file concisely in bullet points. Stay factual.".to_string(),
                    },
                    ChatTurn {
                        role: "user".to_string(),
                        content: format!("File: {name}\n\n{excerpt}"),
                    },
                ];
                if let Ok(ai_summary) = state.ollama.chat(&model, turns).await {
                    if !ai_summary.is_empty() {
                        base.summary = ai_summary;
                    }
                }
            }
        }
    }
    Ok(base)
}

#[tauri::command]
fn list_notes(state: State<'_, Arc<MaiState>>, query: Option<String>) -> Result<Vec<Note>, String> {
    state.db.list_notes(query.as_deref(), false)
}

#[tauri::command]
fn create_note(
    state: State<'_, Arc<MaiState>>,
    title: String,
    content: String,
    category: String,
    pinned: bool,
) -> Result<Note, String> {
    state.db.create_note(title, content, category, pinned)
}

#[tauri::command]
fn update_note(
    state: State<'_, Arc<MaiState>>,
    id: String,
    title: String,
    content: String,
    category: String,
    pinned: bool,
) -> Result<Note, String> {
    state.db.update_note(&id, title, content, category, pinned)
}

#[tauri::command]
fn delete_note(state: State<'_, Arc<MaiState>>, id: String) -> Result<bool, String> {
    state.db.delete_note(&id)
}

#[tauri::command]
fn list_conversations(state: State<'_, Arc<MaiState>>, query: Option<String>) -> Result<Vec<Conversation>, String> {
    state.db.list_conversations(query.as_deref())
}

#[tauri::command]
fn create_conversation(state: State<'_, Arc<MaiState>>, title: Option<String>) -> Result<Conversation, String> {
    state.db.create_conversation(title.as_deref())
}

#[tauri::command]
fn rename_conversation(state: State<'_, Arc<MaiState>>, id: String, title: String) -> Result<bool, String> {
    state.db.rename_conversation(&id, &title)
}

#[tauri::command]
fn pin_conversation(state: State<'_, Arc<MaiState>>, id: String, pinned: bool) -> Result<bool, String> {
    state.db.pin_conversation(&id, pinned)
}

#[tauri::command]
fn delete_conversation(state: State<'_, Arc<MaiState>>, id: String) -> Result<bool, String> {
    state.db.delete_conversation(&id)
}

#[tauri::command]
fn search_memories(state: State<'_, Arc<MaiState>>, query: String, limit: Option<usize>) -> Result<Vec<MemoryHit>, String> {
    state.db.search_memories(&query, limit.unwrap_or(25))
}

#[tauri::command]
fn get_memory_stats(state: State<'_, Arc<MaiState>>) -> MemoryStats {
    state.db.memory_stats()
}

#[tauri::command]
fn list_chat_messages(
    state: State<'_, Arc<MaiState>>,
    conversation_id: Option<String>,
    limit: Option<usize>,
) -> Result<Vec<ChatMessage>, String> {
    state.db.list_messages_in_conversation(conversation_id.as_deref(), limit.unwrap_or(100))
}

#[tauri::command]
fn clear_chat_messages(state: State<'_, Arc<MaiState>>) -> Result<(), String> {
    state.db.clear_messages()
}

#[tauri::command]
async fn web_lookup(query: String) -> Result<WebLookupResult, String> {
    Ok(perform_web_lookup(&query).await)
}

#[tauri::command]
async fn send_chat_stream(
    app: AppHandle,
    state: State<'_, Arc<MaiState>>,
    request_id: String,
    message: String,
    conversation_id: Option<String>,
    web_search_enabled: Option<bool>,
) -> Result<ChatSendResult, String> {
    let trimmed = message.trim().to_string();
    if trimmed.is_empty() {
        return Err("Message cannot be empty.".to_string());
    }
    let conv_id = state.db.ensure_conversation(conversation_id.as_deref())?;
    state.db.add_message_in_conversation(&conv_id, "user", &trimmed, "local", "[]")?;
    let cfg = state.get_config();

    // 0. Intercept image-generation intents before the text LLM (prevents fake Unsplash links!)
    if let Some(img_prompt) = parse_image_command(&trimmed) {
        let status = detect_local_image_engine().await;
        let reply = if !status.online {
            IMAGE_OFFLINE_MSG.to_string()
        } else {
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
            if gen.ok {
                format!(
                    "Image generated ({}): \"{}\" (saved as {}). Image Studio / Shared Files mein open aur preview kar sakte ho.",
                    gen.backend, img_prompt, gen.filename
                )
            } else {
                gen.message
            }
        };
        state.db.add_message_in_conversation(&conv_id, "assistant", &reply, "image-studio", "[]")?;
        let _ = app.emit(
            "mai-chat-chunk",
            StreamChunkEvent {
                request_id,
                delta: reply.clone(),
                done: true,
                model: "image-studio".to_string(),
            },
        );
        return Ok(ChatSendResult {
            reply,
            model: "image-studio".to_string(),
            action_executed: None,
            sources: Vec::new(),
        });
    }

    // 1. Check fast offline chained action router first
    let intents = parse_pc_intents(&trimmed);
    if !intents.is_empty() {
        let dir = shared_dir(&state.data_dir);
        let mut msgs = Vec::new();
        let mut first_res = None;
        for intent in intents {
            let res = execute_action_with_dir(&intent, Some(&dir));
            let line = if res.needs_confirmation {
                format!("{} Confirm in PC Actions.", res.message)
            } else {
                res.message.clone()
            };
            msgs.push(line);
            if first_res.is_none() {
                first_res = Some(res);
            }
        }
        let reply = msgs.join(" ");
        state.db.add_message_in_conversation(&conv_id, "assistant", &reply, "action", "[]")?;
        let _ = app.emit(
            "mai-chat-chunk",
            StreamChunkEvent {
                request_id,
                delta: reply.clone(),
                done: true,
                model: "local-router".to_string(),
            },
        );
        return Ok(ChatSendResult {
            reply,
            model: "local-router".to_string(),
            action_executed: first_res,
            sources: Vec::new(),
        });
    }

    // 2. Instant persona-aware greeting even without Ollama running
    if let Some(greeting) = match_instant_greeting(&trimmed, cfg.persona, cfg.language) {
        state.db.add_message_in_conversation(&conv_id, "assistant", &greeting, "instant-persona", "[]")?;
        let _ = app.emit(
            "mai-chat-chunk",
            StreamChunkEvent {
                request_id,
                delta: greeting.clone(),
                done: true,
                model: "instant-persona".to_string(),
            },
        );
        return Ok(ChatSendResult {
            reply: greeting,
            model: "instant-persona".to_string(),
            action_executed: None,
            sources: Vec::new(),
        });
    }

    // 3. Optional zero-API-key live web lookup when enabled and query needs fresh info
    let web_on = web_search_enabled.unwrap_or(cfg.web_search_enabled);
    let web_lookup_res = if web_on && needs_web_search(&trimmed) {
        let wl = perform_web_lookup(&trimmed).await;
        if wl.ok { Some(wl) } else { None }
    } else {
        None
    };

    // 4. Stream response from local Ollama (or return clean web lookup card if Ollama is offline!)
    let models = match state.ollama.list_models().await {
        Ok(m) => m,
        Err(e) => {
            if let Some(wl) = web_lookup_res {
                let reply = format!("Live web results for \"{}\":\n{}", wl.query, wl.summary);
                let srcs_json = serde_json::to_string(&wl.sources).unwrap_or_else(|_| "[]".into());
                state.db.add_message_in_conversation(&conv_id, "assistant", &reply, "web-lookup", &srcs_json)?;
                let _ = app.emit(
                    "mai-chat-chunk",
                    StreamChunkEvent {
                        request_id,
                        delta: reply.clone(),
                        done: true,
                        model: "web-lookup".to_string(),
                    },
                );
                return Ok(ChatSendResult {
                    reply,
                    model: "web-lookup".to_string(),
                    action_executed: None,
                    sources: wl.sources,
                });
            }
            return Err(format!(
                "Ollama is offline ({e}). Start Ollama locally and pull qwen2.5:3b (recommended) or qwen2.5:1.5b / llama3.2:1b."
            ));
        }
    };
    let model = OllamaClient::pick_best_model(&models, &cfg.active_model);
    if model.is_empty() {
        if let Some(wl) = web_lookup_res {
            let reply = format!("Live web results for \"{}\":\n{}", wl.query, wl.summary);
            let srcs_json = serde_json::to_string(&wl.sources).unwrap_or_else(|_| "[]".into());
            state.db.add_message_in_conversation(&conv_id, "assistant", &reply, "web-lookup", &srcs_json)?;
            return Ok(ChatSendResult {
                reply,
                model: "web-lookup".to_string(),
                action_executed: None,
                sources: wl.sources,
            });
        }
        return Err("No Ollama models installed. Run: ollama pull qwen2.5:3b (or qwen2.5:1.5b for faster CPU replies)".to_string());
    }

    let recalled = if cfg.memory_enabled {
        state.db.recall_notes_for_prompt(&trimmed, 2).unwrap_or_default()
    } else {
        Vec::new()
    };

    let mut system_prompt = build_system_prompt(
        cfg.persona,
        &cfg.custom_system_prompt,
        cfg.language,
        cfg.reply_length,
        &recalled,
    );
    if cfg.memory_enabled {
        system_prompt.push_str(&state.db.recall_for_prompt(&trimmed, Some(&conv_id), 2));
    }
    let sources = if let Some(ref wl) = web_lookup_res {
        system_prompt.push_str(&format_web_context_for_llm(wl));
        wl.sources.clone()
    } else {
        Vec::new()
    };

    let history = state.db.list_messages_in_conversation(Some(&conv_id), 10).unwrap_or_default();
    let mut turns = vec![ChatTurn {
        role: "system".to_string(),
        content: system_prompt,
    }];
    let hist_slice = if !history.is_empty() {
        &history[..history.len() - 1]
    } else {
        &[]
    };
    let clean_hist: Vec<&ChatMessage> = hist_slice
        .iter()
        .filter(|m| {
            (m.role == "user" || m.role == "assistant")
                && !matches!(m.source.as_str(), "status" | "stopped" | "image-studio" | "action")
                && !m.content.contains("Image Studio engine connect nahi hai")
                && !m.content.trim().is_empty()
        })
        .collect();
    for m in clean_hist.into_iter().rev().take(4).rev() {
        turns.push(ChatTurn {
            role: m.role.clone(),
            content: m.content.chars().take(320).collect(),
        });
    }
    turns.push(ChatTurn {
        role: "user".to_string(),
        content: trimmed,
    });

    let resp = state.ollama.chat_stream_response(&model, turns).await?;
    let mut stream = resp.bytes_stream();
    let mut buffer = String::new();
    let mut full_reply = String::new();

    while let Some(item) = stream.next().await {
        let bytes = item.map_err(|e| format!("Stream interrupted: {e}"))?;
        buffer.push_str(&String::from_utf8_lossy(&bytes));
        while let Some(pos) = buffer.find('\n') {
            let line = buffer[..pos].trim().to_string();
            buffer = buffer[pos + 1..].to_string();
            if line.is_empty() {
                continue;
            }
            if let Ok(val) = serde_json::from_str::<serde_json::Value>(&line) {
                let delta = val
                    .get("message")
                    .and_then(|m| m.get("content"))
                    .and_then(|c| c.as_str())
                    .unwrap_or("")
                    .to_string();
                let done = val.get("done").and_then(|d| d.as_bool()).unwrap_or(false);
                if !delta.is_empty() {
                    full_reply.push_str(&delta);
                    let _ = app.emit(
                        "mai-chat-chunk",
                        StreamChunkEvent {
                            request_id: request_id.clone(),
                            delta,
                            done,
                            model: model.clone(),
                        },
                    );
                } else if done {
                    let _ = app.emit(
                        "mai-chat-chunk",
                        StreamChunkEvent {
                            request_id: request_id.clone(),
                            delta: String::new(),
                            done: true,
                            model: model.clone(),
                        },
                    );
                }
            }
        }
    }

    let final_reply = sanitize_assistant_reply(&full_reply);
    let srcs_json = serde_json::to_string(&sources).unwrap_or_else(|_| "[]".into());
    state.db.add_message_in_conversation(&conv_id, "assistant", &final_reply, &model, &srcs_json)?;
    Ok(ChatSendResult {
        reply: final_reply,
        model,
        action_executed: None,
        sources,
    })
}

pub fn run() {
    tauri::Builder::default()
        .setup(|app| {
            let data_dir = app
                .path()
                .app_data_dir()
                .expect("Failed to resolve app_data_dir");
            let state = MaiState::initialize(data_dir).expect("Failed to initialize MAi core");
            let server_port = state.get_config().server_port;
            let server_state = Arc::clone(&state);

            tauri::async_runtime::spawn(async move {
                if let Err(err) = start_server(server_state, server_port).await {
                    eprintln!("[MAi] Local link server error: {err}");
                }
            });

            app.manage(state);
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            get_config,
            save_config,
            regenerate_token,
            get_runtime_status,
            run_pc_action,
            take_screenshot,
            list_shared,
            share_pc_file,
            remove_shared_file,
            get_image_engine_status,
            generate_image_local,
            web_lookup,
            search_files,
            summarize_file,
            list_notes,
            create_note,
            update_note,
            delete_note,
            list_conversations,
            create_conversation,
            rename_conversation,
            pin_conversation,
            delete_conversation,
            search_memories,
            get_memory_stats,
            list_chat_messages,
            clear_chat_messages,
            send_chat_stream,
        ])
        .run(tauri::generate_context!())
        .expect("error while running MAi PC application");
}
