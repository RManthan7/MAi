use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SharedFileInfo {
    pub name: String,
    pub size_bytes: u64,
    pub modified_ms: i64,
    pub content_type: String,
    pub download_path: String,
}

/// Returns (and creates) the persistent shared folder where ANY file type can be transferred
/// between Phone and PC (APKs, ZIPs, RARs, 7z, game mods, OBBs, photos, videos, PDFs, etc.).
pub fn shared_dir(data_dir: &Path) -> PathBuf {
    let dir = data_dir.join("shared");
    let _ = std::fs::create_dir_all(&dir);
    dir
}

/// Sanitizes a filename while strictly preserving its exact basename & extension.
/// Rejects path traversal (`..`, `/`, `\`, NUL) with zero extension restrictions!
pub fn sanitize_shared_filename(raw: &str) -> Result<String, String> {
    let trimmed = raw.trim().replace('\0', "");
    // Extract basename across both POSIX and Windows separators
    let base = trimmed
        .rsplit(['/', '\\'])
        .next()
        .unwrap_or("")
        .trim()
        .to_string();

    if base.is_empty() || base == "." || base == ".." {
        return Err("Invalid filename.".to_string());
    }
    if base.contains("..") && base.starts_with("..") {
        return Err("Invalid filename traversal.".to_string());
    }
    // Strip Windows reserved characters only
    let safe: String = base
        .chars()
        .map(|c| match c {
            '<' | '>' | ':' | '"' | '|' | '?' | '*' => '_',
            _ if c.is_control() => '_',
            _ => c,
        })
        .collect();
    if safe.trim().is_empty() {
        return Err("Filename became empty after sanitization.".to_string());
    }
    Ok(safe)
}

/// Maps common extensions to MIME types (fallback `application/octet-stream` supports ANY file type).
pub fn guess_mime_type(name: &str) -> String {
    let ext = Path::new(name)
        .extension()
        .and_then(|s| s.to_str())
        .unwrap_or("")
        .to_lowercase();
    match ext.as_str() {
        "apk" => "application/vnd.android.package-archive",
        "zip" => "application/zip",
        "rar" => "application/vnd.rar",
        "7z" => "application/x-7z-compressed",
        "pdf" => "application/pdf",
        "png" => "image/png",
        "jpg" | "jpeg" => "image/jpeg",
        "webp" => "image/webp",
        "gif" => "image/gif",
        "mp4" => "video/mp4",
        "mkv" => "video/x-matroska",
        "mp3" => "audio/mpeg",
        "wav" => "audio/wav",
        "json" => "application/json",
        "txt" | "md" | "log" | "cfg" | "ini" => "text/plain; charset=utf-8",
        _ => "application/octet-stream",
    }
    .to_string()
}

pub fn list_shared_files(data_dir: &Path) -> Result<Vec<SharedFileInfo>, String> {
    let dir = shared_dir(data_dir);
    let mut out = Vec::new();
    let entries = std::fs::read_dir(&dir)
        .map_err(|e| format!("Failed to read shared directory: {e}"))?;

    for entry in entries.filter_map(|e| e.ok()) {
        let meta = match entry.metadata() {
            Ok(m) if m.is_file() => m,
            _ => continue,
        };
        let name = entry.file_name().to_string_lossy().to_string();
        if name.ends_with(".mai_part") {
            continue;
        }
        let modified_ms = meta
            .modified()
            .ok()
            .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
            .map(|d| d.as_millis() as i64)
            .unwrap_or(0);
        let encoded = crate::intent_parser::url_encode(&name);
        out.push(SharedFileInfo {
            content_type: guess_mime_type(&name),
            download_path: format!("/api/files/download/{encoded}"),
            name,
            size_bytes: meta.len(),
            modified_ms,
        });
    }

    out.sort_by(|a, b| b.modified_ms.cmp(&a.modified_ms));
    Ok(out)
}

/// Copies a local PC file into the shared directory so the Android app can download it over port 48880.
pub fn share_local_pc_file(data_dir: &Path, source_path: &str) -> Result<SharedFileInfo, String> {
    let src = Path::new(source_path);
    if !src.is_file() {
        return Err("Selected path is not a readable file.".to_string());
    }
    let raw_name = src
        .file_name()
        .and_then(|s| s.to_str())
        .ok_or_else(|| "Invalid source filename.".to_string())?;
    let safe_name = sanitize_shared_filename(raw_name)?;
    let dst = shared_dir(data_dir).join(&safe_name);
    std::fs::copy(src, &dst).map_err(|e| format!("Failed to copy file to shared folder: {e}"))?;
    let meta = std::fs::metadata(&dst).map_err(|e| e.to_string())?;
    let encoded = crate::intent_parser::url_encode(&safe_name);
    Ok(SharedFileInfo {
        content_type: guess_mime_type(&safe_name),
        download_path: format!("/api/files/download/{encoded}"),
        name: safe_name,
        size_bytes: meta.len(),
        modified_ms: chrono::Utc::now().timestamp_millis(),
    })
}

pub fn resolve_shared_file(data_dir: &Path, name: &str) -> Result<PathBuf, String> {
    let safe = sanitize_shared_filename(name)?;
    let dir = shared_dir(data_dir);
    let candidate = dir.join(&safe);
    let canon_dir = std::fs::canonicalize(&dir).map_err(|e| e.to_string())?;
    let canon_file = std::fs::canonicalize(&candidate)
        .map_err(|_| format!("Shared file '{safe}' not found."))?;
    if !canon_file.starts_with(&canon_dir) {
        return Err("Access denied outside shared folder.".to_string());
    }
    Ok(canon_file)
}

pub fn delete_shared_file(data_dir: &Path, name: &str) -> Result<bool, String> {
    let path = resolve_shared_file(data_dir, name)?;
    std::fs::remove_file(path).map_err(|e| format!("Failed to delete file: {e}"))?;
    Ok(true)
}
