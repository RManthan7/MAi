# MAi — 100% Offline Personal AI Assistant

**MAi** is a lightweight, zero-API-key, JARVIS-style personal AI assistant built for:
- **Android** (`android-app/` — Jetpack Compose, tuned for Redmi 12 5G, external `.gguf` model picker)
- **Windows 11 PC** (`pc-app/` — Tauri v2 + Rust + React, tuned for Intel Core i3-2130 / 8 GB RAM / no GPU)

## Monorepo Layout
```
MAi/
├── .github/workflows/
│   ├── build-android.yml     # Outputs MAi-Android-Debug-APK
│   └── build-windows.yml     # Runs mai-core tests & outputs Windows NSIS .exe
├── shared/
│   └── PROTOCOL.md           # Port 48880 + X-MAi-Token REST/JSON contract
├── android-app/              # Jetpack Compose + SQLiteOpenHelper + Voice + SAF .gguf Picker
└── pc-app/
    ├── src/                  # React 18 + TypeScript + Vanilla CSS (AMOLED Dark + Cyan)
    └── src-tauri/
        ├── mai-core/         # Pure Rust backend (SQLite, Ollama, sysinfo, axum 48880, safe actions)
        └── src/              # Thin Tauri v2 shell
```

## Quick Setup — Windows 11 PC (Ollama Mode)
1. Install [Ollama](https://ollama.com) locally (`http://127.0.0.1:11434`).
2. Pull a lightweight CPU-friendly model:
   ```powershell
   ollama pull qwen2.5:1.5b
   # or: ollama pull llama3.2:1b
   ```
3. Launch **MAi** PC app. It auto-detects installed Ollama models and starts the authenticated Phone Link server on `0.0.0.0:48880` using a persistent `X-MAi-Token` saved inside `app_data_dir/config.json`.
4. All Windows `std::process::Command` invocations apply `CREATE_NO_WINDOW (0x08000000)` — zero CMD window flash.

## Quick Setup — Android (Redmi 12 5G)
- **Zero repeated 1 GB downloads:** Model weights are never bundled in the APK. Keep `Qwen2.5-1.5B-Instruct-Q4_K_M.gguf` (or `Llama-3.2-1B-Instruct`) in a user folder and select it once in **Brain → Pick .gguf File**.
- **PC Offload over USB (fastest & zero Wi-Fi config):**
  ```powershell
  adb reverse tcp:48880 tcp:48880
  ```
  Then in Android **Brain → PC Link**, keep Host as `127.0.0.1` and paste the `X-MAi-Token` from the PC app's **Brain & Phone Link** tab.
- **PC Offload over Wi-Fi:** Enter the PC's LAN IP shown in **Brain & Phone Link** (allow port `48880` in Windows Firewall on Private networks).

## Running Tests Locally
```bash
# Rust backend core tests (config, SQLite CRUD/sync, prompt builder, safe actions, auth server)
cargo test --manifest-path pc-app/src-tauri/mai-core/Cargo.toml

# React + TypeScript production build
cd pc-app && npm ci && npm run build

# Android unit tests + debug APK
cd android-app && gradle testDebugUnitTest assembleDebug
```
