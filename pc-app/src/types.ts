export type Persona = "friendly_girl" | "jarvis" | "friday" | "professional" | "teacher";
export type Language = "hinglish" | "hindi" | "english";
export type ReplyLength = "short" | "balanced" | "detailed";

export type NavTab = "chat" | "actions" | "files" | "studio" | "notes" | "brain";

export interface AppConfig {
  persona: Persona;
  custom_system_prompt: string;
  language: Language;
  reply_length: ReplyLength;
  memory_enabled: boolean;
  web_search_enabled: boolean;
  ollama_url: string;
  active_model: string;
  server_port: number;
  auth_token: string;
}

export interface WebSource {
  title: string;
  url: string;
  snippet: string;
  provider: string;
}

export interface OllamaModel {
  name: string;
  size_bytes: number;
  parameter_size: string;
}

export interface RuntimeStatus {
  cpu_percent: number;
  ram_used_mb: number;
  ram_total_mb: number;
  ram_percent: number;
  hostname: string;
  platform: string;
  ollama_online: boolean;
  active_model: string;
  models: OllamaModel[];
  server_port: number;
  local_ip: string;
  last_phone_seen: string | null;
  last_phone_ip: string | null;
  shared_dir_path?: string;
}

export interface SharedFileInfo {
  name: string;
  size_bytes: number;
  modified_ms: number;
  content_type: string;
  download_path: string;
}

export interface ImageEngineStatus {
  online: boolean;
  backend: string;
  endpoint: string;
  message: string;
}

export interface ImageGenResult {
  ok: boolean;
  backend: string;
  filename: string;
  download_path: string;
  message: string;
}

export interface Conversation {
  id: string;
  title: string;
  pinned: boolean;
  created_at: number;
  updated_at: number;
  message_count: number;
  last_preview: string;
}

export interface MemoryHit {
  entity_type: string;
  entity_id: string;
  conversation_id: string;
  title: string;
  content: string;
  created_at: number;
}

export interface MemoryStats {
  fts_engine: string;
  conversation_count: number;
  message_count: number;
  note_count: number;
  indexed_count: number;
}

export interface ChatMessage {
  id: string;
  conversation_id?: string;
  role: "user" | "assistant" | "system";
  content: string;
  source: string;
  created_at: number;
  sources?: WebSource[];
}

export interface StreamChunkEvent {
  request_id: string;
  delta: string;
  done: boolean;
  model: string;
}

export interface ActionRequest {
  action: string;
  target: string;
  confirmed: boolean;
}

export interface ActionResult {
  ok: boolean;
  action: string;
  target: string;
  message: string;
  needs_confirmation?: boolean;
}

export interface Note {
  id: string;
  title: string;
  content: string;
  category: string;
  pinned: boolean;
  created_at: number;
  updated_at: number;
  deleted?: boolean;
}

export interface FileEntry {
  name: string;
  path: string;
  folder: string;
  extension: string;
  size_bytes: number;
  modified_ms: number;
  readable_text: boolean;
}

export interface FileSummary {
  path: string;
  name: string;
  char_count: number;
  line_count: number;
  summary: string;
  preview: string;
}
