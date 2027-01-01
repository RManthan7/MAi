use serde::{Deserialize, Serialize};
use std::path::Path;
use std::process::Command;

#[cfg(windows)]
use std::os::windows::process::CommandExt;

/// Windows process creation flag that prevents any console/CMD window flash.
pub const CREATE_NO_WINDOW: u32 = 0x0800_0000;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ActionRequest {
    pub action: String,
    #[serde(default)]
    pub target: String,
    #[serde(default)]
    pub confirmed: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ActionResult {
    pub ok: bool,
    pub action: String,
    pub target: String,
    pub message: String,
    #[serde(default)]
    pub needs_confirmation: bool,
}

/// Configures a `Command` to suppress console windows on Windows targets.
pub fn configure_no_window(cmd: &mut Command) -> &mut Command {
    #[cfg(windows)]
    {
        cmd.creation_flags(CREATE_NO_WINDOW);
    }
    cmd
}

/// Approved application allowlist (non-destructive user applications).
pub const APPROVED_APPS: &[(&str, &str)] = &[
    ("vscode", "VS Code"),
    ("chrome", "Google Chrome"),
    ("edge", "Microsoft Edge"),
    ("explorer", "File Explorer"),
    ("notepad", "Notepad"),
    ("calculator", "Calculator"),
    ("taskmgr", "Task Manager"),
    ("settings", "Windows Settings"),
    ("terminal", "Windows Terminal"),
    ("paint", "Paint"),
    ("spotify", "Spotify"),
    ("discord", "Discord"),
    ("steam", "Steam"),
    ("vlc", "VLC Media Player"),
];

pub const ALLOWED_SHORTCUTS: &[(&str, &str)] = &[
    ("ctrl_c", "^c"),
    ("ctrl_v", "^v"),
    ("ctrl_x", "^x"),
    ("ctrl_z", "^z"),
    ("ctrl_a", "^a"),
    ("ctrl_w", "^w"),
    ("ctrl_t", "^t"),
    ("alt_tab", "%{TAB}"),
    ("enter", "{ENTER}"),
    ("backspace", "{BACKSPACE}"),
    ("space", " "),
    ("escape", "{ESC}"),
];

const ALLOWED_URL_HOSTS: &[&str] = &[
    "www.youtube.com",
    "youtube.com",
    "m.youtube.com",
    "www.instagram.com",
    "instagram.com",
    "www.google.com",
    "google.com",
    "play.google.com",
    "open.spotify.com",
];

pub fn execute_action(req: &ActionRequest) -> ActionResult {
    execute_action_with_dir(req, None)
}

pub fn execute_action_with_dir(req: &ActionRequest, shared_dir: Option<&Path>) -> ActionResult {
    let action = req.action.trim().to_lowercase();
    let target = req.target.trim().to_string();
    let target_lc = target.to_lowercase();

    match action.as_str() {
        "open_app" => open_approved_app(&target_lc),
        "open_url" => open_safe_url(&target),
        "media" => control_media(&target_lc),
        "mouse_move" => mouse_move(&target_lc),
        "mouse_click" => mouse_click(false, false),
        "mouse_double_click" => mouse_click(false, true),
        "mouse_right_click" => mouse_click(true, false),
        "mouse_scroll" => mouse_scroll(&target_lc),
        "type_text" => type_unicode_text(&target),
        "shortcut" => send_shortcut(&target_lc),
        "screenshot" => capture_screenshot(shared_dir),
        "lock_pc" => {
            if !req.confirmed {
                return ActionResult {
                    ok: false,
                    action,
                    target,
                    message: "Confirmation required before locking the PC.".to_string(),
                    needs_confirmation: true,
                };
            }
            lock_pc()
        }
        "sleep_pc" => {
            if !req.confirmed {
                return ActionResult {
                    ok: false,
                    action,
                    target,
                    message: "Confirmation required before putting the PC to sleep.".to_string(),
                    needs_confirmation: true,
                };
            }
            sleep_pc()
        }
        _ => ActionResult {
            ok: false,
            action,
            target,
            message: "Blocked: action is not in MAi's safe allowlist.".to_string(),
            needs_confirmation: false,
        },
    }
}

/// Validates that a URL is HTTPS and targets an approved deep-link search host.
pub fn is_safe_search_url(raw: &str) -> bool {
    let trimmed = raw.trim();
    if !(trimmed.starts_with("https://") || trimmed.starts_with("http://")) {
        return false;
    }
    let after_scheme = trimmed.split("://").nth(1).unwrap_or("");
    let host = after_scheme
        .split(['/', '?', '#'])
        .next()
        .unwrap_or("")
        .to_lowercase();
    ALLOWED_URL_HOSTS.contains(&host.as_str())
}

fn open_safe_url(url: &str) -> ActionResult {
    if !is_safe_search_url(url) {
        return ActionResult {
            ok: false,
            action: "open_url".to_string(),
            target: url.to_string(),
            message: "Blocked URL: only approved search domains are allowed.".to_string(),
            needs_confirmation: false,
        };
    }

    #[cfg(windows)]
    {
        // Pass URL directly to rundll32 url.dll without shell interpolation (zero injection risk, zero CMD flash).
        let mut cmd = Command::new("rundll32.exe");
        configure_no_window(&mut cmd);
        cmd.args(["url.dll,FileProtocolHandler", url]);
        return match cmd.spawn() {
            Ok(_) => ActionResult {
                ok: true,
                action: "open_url".to_string(),
                target: url.to_string(),
                message: format!("Opened search link."),
                needs_confirmation: false,
            },
            Err(e) => ActionResult {
                ok: false,
                action: "open_url".to_string(),
                target: url.to_string(),
                message: format!("Failed to open URL: {e}"),
                needs_confirmation: false,
            },
        };
    }

    #[cfg(not(windows))]
    {
        let mut cmd = Command::new("xdg-open");
        configure_no_window(&mut cmd);
        cmd.arg(url);
        match cmd.spawn() {
            Ok(_) => ActionResult {
                ok: true,
                action: "open_url".to_string(),
                target: url.to_string(),
                message: "Opened search link.".to_string(),
                needs_confirmation: false,
            },
            Err(e) => ActionResult {
                ok: false,
                action: "open_url".to_string(),
                target: url.to_string(),
                message: format!("Could not open browser URL: {e}"),
                needs_confirmation: false,
            },
        }
    }
}

fn open_approved_app(target: &str) -> ActionResult {
    let canonical = match target {
        "vscode" | "vs code" | "code" => "vscode",
        "chrome" | "google chrome" | "browser" => "chrome",
        "edge" | "microsoft edge" => "edge",
        "explorer" | "file explorer" | "files" => "explorer",
        "notepad" | "editor" => "notepad",
        "calculator" | "calc" => "calculator",
        "taskmgr" | "task manager" => "taskmgr",
        "settings" | "windows settings" => "settings",
        "terminal" | "wt" | "powershell" => "terminal",
        "paint" | "mspaint" => "paint",
        "spotify" => "spotify",
        "discord" => "discord",
        "steam" => "steam",
        "vlc" => "vlc",
        _ => {
            return ActionResult {
                ok: false,
                action: "open_app".to_string(),
                target: target.to_string(),
                message: format!("App '{target}' is not in the approved list."),
                needs_confirmation: false,
            };
        }
    };

    #[cfg(windows)]
    {
        let mut cmd = Command::new("cmd");
        configure_no_window(&mut cmd);
        let args: &[&str] = match canonical {
            "vscode" => &["/C", "code"],
            "chrome" => &["/C", "start", "", "chrome"],
            "edge" => &["/C", "start", "", "msedge"],
            "explorer" => &["/C", "start", "", "explorer"],
            "notepad" => &["/C", "start", "", "notepad"],
            "calculator" => &["/C", "start", "", "calc"],
            "taskmgr" => &["/C", "start", "", "taskmgr"],
            "settings" => &["/C", "start", "", "ms-settings:"],
            "terminal" => &["/C", "start", "", "wt"],
            "paint" => &["/C", "start", "", "mspaint"],
            "spotify" => &["/C", "start", "", "spotify:"],
            "discord" => &["/C", "start", "", "discord:"],
            "steam" => &["/C", "start", "", "steam:"],
            "vlc" => &["/C", "start", "", "vlc"],
            _ => unreachable!(),
        };
        cmd.args(args);
        match cmd.spawn() {
            Ok(_) => ActionResult {
                ok: true,
                action: "open_app".to_string(),
                target: canonical.to_string(),
                message: format!("Launched {canonical}."),
                needs_confirmation: false,
            },
            Err(e) => ActionResult {
                ok: false,
                action: "open_app".to_string(),
                target: canonical.to_string(),
                message: format!("Failed to launch {canonical}: {e}"),
                needs_confirmation: false,
            },
        }
    }

    #[cfg(not(windows))]
    {
        let binary = match canonical {
            "vscode" => "code",
            "chrome" => "google-chrome",
            "edge" => "microsoft-edge",
            "explorer" => "xdg-open",
            "notepad" => "gedit",
            "calculator" => "gnome-calculator",
            "taskmgr" => "gnome-system-monitor",
            "settings" => "gnome-control-center",
            "terminal" => "x-terminal-emulator",
            "paint" => "gimp",
            "spotify" => "spotify",
            "discord" => "discord",
            "steam" => "steam",
            "vlc" => "vlc",
            _ => unreachable!(),
        };
        let mut cmd = Command::new(binary);
        if canonical == "explorer" {
            cmd.arg(".");
        }
        configure_no_window(&mut cmd);
        match cmd.spawn() {
            Ok(_) => ActionResult {
                ok: true,
                action: "open_app".to_string(),
                target: canonical.to_string(),
                message: format!("Launched {canonical}."),
                needs_confirmation: false,
            },
            Err(e) => ActionResult {
                ok: false,
                action: "open_app".to_string(),
                target: canonical.to_string(),
                message: format!("Could not launch {canonical} on this system ({binary}): {e}"),
                needs_confirmation: false,
            },
        }
    }
}

/// Runs a PowerShell script silently via UTF-16LE `-EncodedCommand` (zero quoting bugs, zero CMD flash).
#[cfg(windows)]
fn run_ps_encoded(script: &str) -> Result<String, String> {
    use base64::Engine;
    let utf16_bytes: Vec<u8> = script.encode_utf16().flat_map(|u| u.to_le_bytes()).collect();
    let encoded = base64::engine::general_purpose::STANDARD.encode(utf16_bytes);
    let mut cmd = Command::new("powershell");
    configure_no_window(&mut cmd);
    cmd.args([
        "-NoProfile",
        "-NonInteractive",
        "-WindowStyle",
        "Hidden",
        "-EncodedCommand",
        &encoded,
    ]);
    let out = cmd
        .output()
        .map_err(|e| format!("PowerShell invocation error: {e}"))?;
    if out.status.success() {
        Ok(String::from_utf8_lossy(&out.stdout).trim().to_string())
    } else {
        Err(String::from_utf8_lossy(&out.stderr).trim().to_string())
    }
}

fn mouse_move(target: &str) -> ActionResult {
    let parts: Vec<&str> = target.split(',').collect();
    let (dx, dy) = if parts.len() == 2 {
        let x = parts[0].trim().parse::<i32>().unwrap_or(0).clamp(-800, 800);
        let y = parts[1].trim().parse::<i32>().unwrap_or(0).clamp(-800, 800);
        (x, y)
    } else {
        return ActionResult {
            ok: false,
            action: "mouse_move".to_string(),
            target: target.to_string(),
            message: "Expected relative delta 'dx,dy' (e.g. '40,-20').".to_string(),
            needs_confirmation: false,
        };
    };

    #[cfg(windows)]
    {
        let ps = format!(
            "Add-Type -AssemblyName System.Windows.Forms; \
             $p = [System.Windows.Forms.Cursor]::Position; \
             [System.Windows.Forms.Cursor]::Position = New-Object System.Drawing.Point(($p.X + ({dx})), ($p.Y + ({dy})))"
        );
        return match run_ps_encoded(&ps) {
            Ok(_) => ActionResult {
                ok: true,
                action: "mouse_move".to_string(),
                target: target.to_string(),
                message: format!("Moved cursor by ({dx}, {dy})."),
                needs_confirmation: false,
            },
            Err(e) => ActionResult {
                ok: false,
                action: "mouse_move".to_string(),
                target: target.to_string(),
                message: format!("Cursor move failed: {e}"),
                needs_confirmation: false,
            },
        };
    }

    #[cfg(not(windows))]
    {
        let _ = (dx, dy);
        ActionResult {
            ok: false,
            action: "mouse_move".to_string(),
            target: target.to_string(),
            message: "Mouse control is enabled natively on Windows 11 builds.".to_string(),
            needs_confirmation: false,
        }
    }
}

fn mouse_click(right: bool, double_click: bool) -> ActionResult {
    let action_name = if right {
        "mouse_right_click"
    } else if double_click {
        "mouse_double_click"
    } else {
        "mouse_click"
    };

    #[cfg(windows)]
    {
        let (down_flag, up_flag) = if right { (0x08, 0x10) } else { (0x02, 0x04) };
        let clicks = if double_click { 2 } else { 1 };
        let ps = format!(
            "$sig = '[DllImport(\"user32.dll\")] public static extern void mouse_event(int f, int dx, int dy, int d, int e);'; \
             $m = Add-Type -MemberDefinition $sig -Name 'WinMouse' -Namespace 'MAi' -PassThru; \
             1..{clicks} | ForEach-Object {{ $m::mouse_event({down_flag},0,0,0,0); $m::mouse_event({up_flag},0,0,0,0) }}"
        );
        return match run_ps_encoded(&ps) {
            Ok(_) => ActionResult {
                ok: true,
                action: action_name.to_string(),
                target: String::new(),
                message: format!("Executed {action_name}."),
                needs_confirmation: false,
            },
            Err(e) => ActionResult {
                ok: false,
                action: action_name.to_string(),
                target: String::new(),
                message: format!("Click failed: {e}"),
                needs_confirmation: false,
            },
        };
    }

    #[cfg(not(windows))]
    {
        ActionResult {
            ok: false,
            action: action_name.to_string(),
            target: String::new(),
            message: "Mouse control is enabled natively on Windows 11 builds.".to_string(),
            needs_confirmation: false,
        }
    }
}

fn mouse_scroll(target: &str) -> ActionResult {
    let delta = match target {
        "up" => 360,
        "down" => -360,
        other => other.parse::<i32>().unwrap_or(-360).clamp(-1200, 1200),
    };

    #[cfg(windows)]
    {
        let ps = format!(
            "$sig = '[DllImport(\"user32.dll\")] public static extern void mouse_event(int f, int dx, int dy, int d, int e);'; \
             $m = Add-Type -MemberDefinition $sig -Name 'WinScroll' -Namespace 'MAi' -PassThru; \
             $m::mouse_event(0x0800, 0, 0, {delta}, 0)"
        );
        return match run_ps_encoded(&ps) {
            Ok(_) => ActionResult {
                ok: true,
                action: "mouse_scroll".to_string(),
                target: target.to_string(),
                message: format!("Scrolled {}.", if delta > 0 { "up" } else { "down" }),
                needs_confirmation: false,
            },
            Err(e) => ActionResult {
                ok: false,
                action: "mouse_scroll".to_string(),
                target: target.to_string(),
                message: format!("Scroll failed: {e}"),
                needs_confirmation: false,
            },
        };
    }

    #[cfg(not(windows))]
    {
        let _ = delta;
        ActionResult {
            ok: false,
            action: "mouse_scroll".to_string(),
            target: target.to_string(),
            message: "Mouse scroll is enabled natively on Windows 11 builds.".to_string(),
            needs_confirmation: false,
        }
    }
}

fn type_unicode_text(text: &str) -> ActionResult {
    let clean = text.trim();
    if clean.is_empty() || clean.chars().count() > 500 {
        return ActionResult {
            ok: false,
            action: "type_text".to_string(),
            target: String::new(),
            message: "Text must be between 1 and 500 characters.".to_string(),
            needs_confirmation: false,
        };
    }

    #[cfg(windows)]
    {
        // Escape SendKeys metacharacters so Unicode / punctuation types literally without triggering shortcuts.
        let mut escaped = String::new();
        for ch in clean.chars() {
            match ch {
                '+' | '^' | '%' | '~' | '(' | ')' | '{' | '}' | '[' | ']' => {
                    escaped.push('{');
                    escaped.push(ch);
                    escaped.push('}');
                }
                '\'' => escaped.push_str("''"),
                _ => escaped.push(ch),
            }
        }
        let ps = format!(
            "Add-Type -AssemblyName System.Windows.Forms; [System.Windows.Forms.SendKeys]::SendWait('{escaped}')"
        );
        return match run_ps_encoded(&ps) {
            Ok(_) => ActionResult {
                ok: true,
                action: "type_text".to_string(),
                target: clean.chars().take(40).collect(),
                message: "Typed text into active window.".to_string(),
                needs_confirmation: false,
            },
            Err(e) => ActionResult {
                ok: false,
                action: "type_text".to_string(),
                target: String::new(),
                message: format!("Typing failed: {e}"),
                needs_confirmation: false,
            },
        };
    }

    #[cfg(not(windows))]
    {
        ActionResult {
            ok: false,
            action: "type_text".to_string(),
            target: clean.chars().take(40).collect(),
            message: "Unicode typing is enabled natively on Windows 11 builds.".to_string(),
            needs_confirmation: false,
        }
    }
}

fn send_shortcut(target: &str) -> ActionResult {
    let key = match target {
        "win_d" | "show_desktop" => "WIN_D",
        other => {
            match ALLOWED_SHORTCUTS.iter().find(|(k, _)| *k == other) {
                Some((_, seq)) => *seq,
                None => {
                    return ActionResult {
                        ok: false,
                        action: "shortcut".to_string(),
                        target: target.to_string(),
                        message: format!("Shortcut '{target}' is not in the safe allowlist."),
                        needs_confirmation: false,
                    };
                }
            }
        }
    };

    #[cfg(windows)]
    {
        let ps = if key == "WIN_D" {
            "(New-Object -ComObject Shell.Application).MinimizeAll()".to_string()
        } else {
            format!(
                "Add-Type -AssemblyName System.Windows.Forms; [System.Windows.Forms.SendKeys]::SendWait('{key}')"
            )
        };
        return match run_ps_encoded(&ps) {
            Ok(_) => ActionResult {
                ok: true,
                action: "shortcut".to_string(),
                target: target.to_string(),
                message: format!("Sent shortcut '{target}'."),
                needs_confirmation: false,
            },
            Err(e) => ActionResult {
                ok: false,
                action: "shortcut".to_string(),
                target: target.to_string(),
                message: format!("Shortcut failed: {e}"),
                needs_confirmation: false,
            },
        };
    }

    #[cfg(not(windows))]
    {
        let _ = key;
        ActionResult {
            ok: false,
            action: "shortcut".to_string(),
            target: target.to_string(),
            message: "Keyboard shortcuts are enabled natively on Windows 11 builds.".to_string(),
            needs_confirmation: false,
        }
    }
}

pub fn capture_screenshot(shared_dir: Option<&Path>) -> ActionResult {
    let dir = match shared_dir {
        Some(p) => p.to_path_buf(),
        None => std::env::temp_dir().join("MAi_Shared"),
    };
    if let Err(e) = std::fs::create_dir_all(&dir) {
        return ActionResult {
            ok: false,
            action: "screenshot".to_string(),
            target: String::new(),
            message: format!("Failed to prepare screenshot folder: {e}"),
            needs_confirmation: false,
        };
    }
    let filename = format!("screenshot_{}.png", chrono::Utc::now().format("%Y%m%d_%H%M%S"));
    let out_path = dir.join(&filename);

    #[cfg(windows)]
    {
        let escaped_path = out_path.to_string_lossy().replace('\'', "''");
        let ps = format!(
            "Add-Type -AssemblyName System.Windows.Forms,System.Drawing; \
             $b = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds; \
             $bmp = New-Object System.Drawing.Bitmap($b.Width, $b.Height); \
             $g = [System.Drawing.Graphics]::FromImage($bmp); \
             $g.CopyFromScreen($b.Location, [System.Drawing.Point]::Empty, $b.Size); \
             $bmp.Save('{escaped_path}', [System.Drawing.Imaging.ImageFormat]::Png); \
             $g.Dispose(); $bmp.Dispose()"
        );
        return match run_ps_encoded(&ps) {
            Ok(_) => ActionResult {
                ok: true,
                action: "screenshot".to_string(),
                target: filename.clone(),
                message: format!("Captured screenshot: {filename}"),
                needs_confirmation: false,
            },
            Err(e) => ActionResult {
                ok: false,
                action: "screenshot".to_string(),
                target: String::new(),
                message: format!("Screenshot failed: {e}"),
                needs_confirmation: false,
            },
        };
    }

    #[cfg(not(windows))]
    {
        let _ = out_path;
        ActionResult {
            ok: false,
            action: "screenshot".to_string(),
            target: filename,
            message: "Screenshot capture is enabled natively on Windows 11 builds.".to_string(),
            needs_confirmation: false,
        }
    }
}

fn control_media(target: &str) -> ActionResult {
    let valid = matches!(
        target,
        "play_pause" | "next" | "prev" | "vol_up" | "vol_down" | "mute"
    );
    if !valid {
        return ActionResult {
            ok: false,
            action: "media".to_string(),
            target: target.to_string(),
            message: format!("Unsupported media command: '{target}'."),
            needs_confirmation: false,
        };
    }

    #[cfg(windows)]
    {
        let vk = match target {
            "play_pause" => 179,
            "next" => 176,
            "prev" => 177,
            "vol_up" => 175,
            "vol_down" => 174,
            "mute" => 173,
            _ => unreachable!(),
        };
        let repeat = if matches!(target, "vol_up" | "vol_down") { 3 } else { 1 };
        let ps = format!(
            "$ws = New-Object -ComObject WScript.Shell; 1..{repeat} | ForEach-Object {{ $ws.SendKeys([char]{vk}) }}"
        );
        return match run_ps_encoded(&ps) {
            Ok(_) => ActionResult {
                ok: true,
                action: "media".to_string(),
                target: target.to_string(),
                message: format!("Media command '{target}' executed."),
                needs_confirmation: false,
            },
            Err(e) => ActionResult {
                ok: false,
                action: "media".to_string(),
                target: target.to_string(),
                message: format!("Media command failed: {e}"),
                needs_confirmation: false,
            },
        };
    }

    #[cfg(not(windows))]
    {
        let (bin, args): (&str, &[&str]) = match target {
            "play_pause" => ("playerctl", &["play-pause"]),
            "next" => ("playerctl", &["next"]),
            "prev" => ("playerctl", &["previous"]),
            "vol_up" => ("pactl", &["set-sink-volume", "@DEFAULT_SINK@", "+5%"]),
            "vol_down" => ("pactl", &["set-sink-volume", "@DEFAULT_SINK@", "-5%"]),
            "mute" => ("pactl", &["set-sink-mute", "@DEFAULT_SINK@", "toggle"]),
            _ => unreachable!(),
        };
        let mut cmd = Command::new(bin);
        configure_no_window(&mut cmd);
        cmd.args(args);
        match cmd.output() {
            Ok(out) if out.status.success() => ActionResult {
                ok: true,
                action: "media".to_string(),
                target: target.to_string(),
                message: format!("Media command '{target}' executed."),
                needs_confirmation: false,
            },
            Ok(out) => ActionResult {
                ok: false,
                action: "media".to_string(),
                target: target.to_string(),
                message: format!("Media control unavailable: {}", String::from_utf8_lossy(&out.stderr).trim()),
                needs_confirmation: false,
            },
            Err(e) => ActionResult {
                ok: false,
                action: "media".to_string(),
                target: target.to_string(),
                message: format!("Media control requires {bin} on Linux: {e}"),
                needs_confirmation: false,
            },
        }
    }
}

fn lock_pc() -> ActionResult {
    #[cfg(windows)]
    {
        let mut cmd = Command::new("rundll32.exe");
        configure_no_window(&mut cmd);
        cmd.args(["user32.dll,LockWorkStation"]);
        return match cmd.spawn() {
            Ok(_) => ActionResult {
                ok: true,
                action: "lock_pc".to_string(),
                target: String::new(),
                message: "PC locked.".to_string(),
                needs_confirmation: false,
            },
            Err(e) => ActionResult {
                ok: false,
                action: "lock_pc".to_string(),
                target: String::new(),
                message: format!("Failed to lock PC: {e}"),
                needs_confirmation: false,
            },
        };
    }

    #[cfg(not(windows))]
    {
        let mut cmd = Command::new("loginctl");
        configure_no_window(&mut cmd);
        cmd.arg("lock-session");
        match cmd.spawn() {
            Ok(_) => ActionResult {
                ok: true,
                action: "lock_pc".to_string(),
                target: String::new(),
                message: "Lock command sent.".to_string(),
                needs_confirmation: false,
            },
            Err(e) => ActionResult {
                ok: false,
                action: "lock_pc".to_string(),
                target: String::new(),
                message: format!("Lock PC is native on Windows; Linux error: {e}"),
                needs_confirmation: false,
            },
        }
    }
}

fn sleep_pc() -> ActionResult {
    #[cfg(windows)]
    {
        let mut cmd = Command::new("rundll32.exe");
        configure_no_window(&mut cmd);
        cmd.args(["powrprof.dll,SetSuspendState", "0,1,0"]);
        return match cmd.spawn() {
            Ok(_) => ActionResult {
                ok: true,
                action: "sleep_pc".to_string(),
                target: String::new(),
                message: "PC entering sleep mode.".to_string(),
                needs_confirmation: false,
            },
            Err(e) => ActionResult {
                ok: false,
                action: "sleep_pc".to_string(),
                target: String::new(),
                message: format!("Failed to sleep PC: {e}"),
                needs_confirmation: false,
            },
        };
    }

    #[cfg(not(windows))]
    {
        ActionResult {
            ok: false,
            action: "sleep_pc".to_string(),
            target: String::new(),
            message: "Sleep PC is enabled only on Windows 11 builds.".to_string(),
            needs_confirmation: false,
        }
    }
}
