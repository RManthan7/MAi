use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};
use walkdir::WalkDir;

const MAX_SEARCH_RESULTS: usize = 80;
const MAX_READ_BYTES: u64 = 512 * 1024; // 512 KB cap for low-RAM safety

const TEXT_EXTENSIONS: &[&str] = &[
    "txt", "md", "markdown", "json", "csv", "log", "rs", "kt", "kts", "java", "py", "js", "ts",
    "tsx", "jsx", "html", "css", "xml", "yml", "yaml", "toml", "ini", "cfg", "sql", "sh", "bat",
    "ps1",
];

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct FileEntry {
    pub name: String,
    pub path: String,
    pub folder: String, // "Desktop" | "Documents" | "Downloads"
    pub extension: String,
    pub size_bytes: u64,
    pub modified_ms: i64,
    pub readable_text: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct FileSummary {
    pub path: String,
    pub name: String,
    pub char_count: usize,
    pub line_count: usize,
    pub summary: String,
    pub preview: String,
}

/// Returns approved user folders only: Desktop, Documents, Downloads.
pub fn approved_user_roots() -> Vec<(String, PathBuf)> {
    let mut roots = Vec::new();
    if let Some(p) = dirs::desktop_dir() {
        if p.exists() {
            roots.push(("Desktop".to_string(), p));
        }
    }
    if let Some(p) = dirs::document_dir() {
        if p.exists() {
            roots.push(("Documents".to_string(), p));
        }
    }
    if let Some(p) = dirs::download_dir() {
        if p.exists() {
            roots.push(("Downloads".to_string(), p));
        }
    }
    roots
}

pub fn search_user_files(query: &str, ext_filter: Option<&str>, limit: Option<usize>) -> Vec<FileEntry> {
    let roots = approved_user_roots();
    search_in_roots(&roots, query, ext_filter, limit.unwrap_or(MAX_SEARCH_RESULTS))
}

pub fn search_in_roots(
    roots: &[(String, PathBuf)],
    query: &str,
    ext_filter: Option<&str>,
    limit: usize,
) -> Vec<FileEntry> {
    let q = query.trim().to_lowercase();
    let ext = ext_filter
        .unwrap_or("")
        .trim()
        .trim_start_matches('.')
        .to_lowercase();

    let mut out = Vec::new();
    for (label, root) in roots {
        for entry in WalkDir::new(root)
            .max_depth(4)
            .follow_links(false)
            .into_iter()
            .filter_map(|e| e.ok())
        {
            if !entry.file_type().is_file() {
                continue;
            }
            let path = entry.path();
            let name = match path.file_name().and_then(|s| s.to_str()) {
                Some(n) => n.to_string(),
                None => continue,
            };
            if name.starts_with('.') {
                continue;
            }
            let file_ext = path
                .extension()
                .and_then(|s| s.to_str())
                .unwrap_or("")
                .to_lowercase();

            if !ext.is_empty() && file_ext != ext {
                continue;
            }
            if !q.is_empty() && !name.to_lowercase().contains(&q) {
                continue;
            }

            let meta = match entry.metadata() {
                Ok(m) => m,
                Err(_) => continue,
            };
            let modified_ms = meta
                .modified()
                .ok()
                .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
                .map(|d| d.as_millis() as i64)
                .unwrap_or(0);

            out.push(FileEntry {
                name,
                path: path.to_string_lossy().to_string(),
                folder: label.clone(),
                readable_text: TEXT_EXTENSIONS.contains(&file_ext.as_str()),
                extension: file_ext,
                size_bytes: meta.len(),
                modified_ms,
            });

            if out.len() >= limit {
                return out;
            }
        }
    }

    out.sort_by(|a, b| b.modified_ms.cmp(&a.modified_ms));
    out
}

/// Validates path stays inside one of the approved user roots (prevents directory traversal).
pub fn read_approved_text_file(target_path: &str, roots: &[(String, PathBuf)]) -> Result<(String, String), String> {
    let canonical = std::fs::canonicalize(target_path)
        .map_err(|e| format!("Cannot access file: {e}"))?;

    let allowed = roots.iter().any(|(_, root)| {
        std::fs::canonicalize(root)
            .map(|r| canonical.starts_with(&r))
            .unwrap_or(false)
    });
    if !allowed {
        return Err("Access denied: MAi can only read files inside Desktop, Documents, or Downloads.".to_string());
    }

    let ext = canonical
        .extension()
        .and_then(|s| s.to_str())
        .unwrap_or("")
        .to_lowercase();
    if !TEXT_EXTENSIONS.contains(&ext.as_str()) {
        return Err(format!("Unsupported binary or non-text file extension '.{ext}'."));
    }

    let meta = std::fs::metadata(&canonical)
        .map_err(|e| format!("Cannot read file metadata: {e}"))?;
    if meta.len() > MAX_READ_BYTES {
        return Err("File exceeds 512 KB limit for fast offline summarization.".to_string());
    }

    let name = Path::new(&canonical)
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("file")
        .to_string();
    let content = std::fs::read_to_string(&canonical)
        .map_err(|e| format!("Failed to read UTF-8 text: {e}"))?;

    Ok((name, content))
}

/// Deterministic local extractive summarizer (instant fallback when Ollama is offline).
pub fn quick_local_summary(name: &str, path: &str, content: &str) -> FileSummary {
    let lines: Vec<&str> = content.lines().collect();
    let non_empty: Vec<&str> = lines
        .iter()
        .map(|l| l.trim())
        .filter(|l| !l.is_empty())
        .collect();

    let key_lines: Vec<String> = non_empty
        .iter()
        .take(5)
        .map(|l| {
            if l.chars().count() > 140 {
                let mut s: String = l.chars().take(140).collect();
                s.push('…');
                s
            } else {
                (*l).to_string()
            }
        })
        .collect();

    let summary = if key_lines.is_empty() {
        "File is empty.".to_string()
    } else {
        format!(
            "{} lines ({} chars). Key excerpts:\n{}",
            lines.len(),
            content.chars().count(),
            key_lines
                .iter()
                .map(|l| format!("• {l}"))
                .collect::<Vec<_>>()
                .join("\n")
        )
    };

    let preview: String = content.chars().take(1800).collect();

    FileSummary {
        path: path.to_string(),
        name: name.to_string(),
        char_count: content.chars().count(),
        line_count: lines.len(),
        summary,
        preview,
    }
}
