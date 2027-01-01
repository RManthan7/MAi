import { invoke } from "@tauri-apps/api/core";
import { listen, type UnlistenFn } from "@tauri-apps/api/event";
import type {
  ActionRequest,
  ActionResult,
  AppConfig,
  ChatMessage,
  FileEntry,
  FileSummary,
  ImageEngineStatus,
  ImageGenResult,
  Note,
  RuntimeStatus,
  SharedFileInfo,
  StreamChunkEvent,
  WebSource,
} from "./types";

export const isTauriRuntime = (): boolean => {
  return typeof window !== "undefined" && "__TAURI_INTERNALS__" in window;
};

function requireTauri(): void {
  if (!isTauriRuntime()) {
    throw new Error(
      "Desktop backend unavailable in plain browser view. Launch MAi via Tauri desktop app."
    );
  }
}

export const maiApi = {
  getConfig: async (): Promise<AppConfig> => {
    requireTauri();
    return invoke<AppConfig>("get_config");
  },
  saveConfig: async (config: AppConfig): Promise<AppConfig> => {
    requireTauri();
    return invoke<AppConfig>("save_config", { config });
  },
  regenerateToken: async (): Promise<AppConfig> => {
    requireTauri();
    return invoke<AppConfig>("regenerate_token");
  },
  getRuntimeStatus: async (): Promise<RuntimeStatus> => {
    requireTauri();
    return invoke<RuntimeStatus>("get_runtime_status");
  },
  runPcAction: async (req: ActionRequest): Promise<ActionResult> => {
    requireTauri();
    return invoke<ActionResult>("run_pc_action", { req });
  },
  takeScreenshot: async (): Promise<ActionResult> => {
    requireTauri();
    return invoke<ActionResult>("take_screenshot");
  },
  listSharedFiles: async (): Promise<SharedFileInfo[]> => {
    requireTauri();
    return invoke<SharedFileInfo[]>("list_shared");
  },
  sharePcFile: async (path: string): Promise<SharedFileInfo> => {
    requireTauri();
    return invoke<SharedFileInfo>("share_pc_file", { path });
  },
  removeSharedFile: async (name: string): Promise<boolean> => {
    requireTauri();
    return invoke<boolean>("remove_shared_file", { name });
  },
  getImageEngineStatus: async (): Promise<ImageEngineStatus> => {
    requireTauri();
    return invoke<ImageEngineStatus>("get_image_engine_status");
  },
  generateImageLocal: async (
    prompt: string,
    negativePrompt = "",
    width = 512,
    height = 512,
    steps = 20
  ): Promise<ImageGenResult> => {
    requireTauri();
    return invoke<ImageGenResult>("generate_image_local", {
      req: { prompt, negative_prompt: negativePrompt, width, height, steps },
    });
  },
  searchFiles: async (query: string, extension?: string): Promise<FileEntry[]> => {
    requireTauri();
    return invoke<FileEntry[]>("search_files", {
      query,
      extension: extension?.trim() || null,
    });
  },
  summarizeFile: async (path: string, useOllama: boolean): Promise<FileSummary> => {
    requireTauri();
    return invoke<FileSummary>("summarize_file", { path, useOllama });
  },
  listNotes: async (query?: string): Promise<Note[]> => {
    requireTauri();
    return invoke<Note[]>("list_notes", { query: query?.trim() || null });
  },
  createNote: async (title: string, content: string, category: string, pinned: boolean): Promise<Note> => {
    requireTauri();
    return invoke<Note>("create_note", { title, content, category, pinned });
  },
  updateNote: async (id: string, title: string, content: string, category: string, pinned: boolean): Promise<Note> => {
    requireTauri();
    return invoke<Note>("update_note", { id, title, content, category, pinned });
  },
  deleteNote: async (id: string): Promise<boolean> => {
    requireTauri();
    return invoke<boolean>("delete_note", { id });
  },
  listChatMessages: async (limit = 60): Promise<ChatMessage[]> => {
    requireTauri();
    return invoke<ChatMessage[]>("list_chat_messages", { limit });
  },
  clearChatMessages: async (): Promise<void> => {
    requireTauri();
    return invoke<void>("clear_chat_messages");
  },
  sendChatStream: async (
    requestId: string,
    message: string,
    webSearchEnabled?: boolean
  ): Promise<{ reply: string; model: string; action_executed: ActionResult | null; sources?: WebSource[] }> => {
    requireTauri();
    return invoke("send_chat_stream", { requestId, message, webSearchEnabled });
  },
  onChatChunk: async (cb: (event: StreamChunkEvent) => void): Promise<UnlistenFn> => {
    if (!isTauriRuntime()) return () => {};
    return listen<StreamChunkEvent>("mai-chat-chunk", (ev) => cb(ev.payload));
  },
};
