use serde::{Deserialize, Serialize};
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

/// Approved application allowlist (strictly non-destructive user apps).
pub const APPROVED_APPS: &[(&str, &str)] = &[
    ("vscode", "VS Code"),
    ("chrome", "Google Chrome"),
    ("explorer", "File Explorer"),
    ("notepad", "Notepad"),
    ("calculator", "Calculator"),
];

pub fn execute_action(req: &ActionRequest) -> ActionResult {
    let action = req.action.trim().to_lowercase();
    let target = req.target.trim().to_lowercase();

    match action.as_str() {
        "open_app" => open_approved_app(&target),
        "media" => control_media(&target),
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

fn open_approved_app(target: &str) -> ActionResult {
    let canonical = match target {
        "vscode" | "vs code" | "code" => "vscode",
        "chrome" | "google chrome" | "browser" => "chrome",
        "explorer" | "file explorer" | "files" => "explorer",
        "notepad" | "editor" => "notepad",
        "calculator" | "calc" => "calculator",
        _ => {
            return ActionResult {
                ok: false,
                action: "open_app".to_string(),
                target: target.to_string(),
                message: format!(
                    "App '{target}' is not in the approved list (vscode, chrome, explorer, notepad, calculator)."
                ),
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
            "explorer" => &["/C", "start", "", "explorer"],
            "notepad" => &["/C", "start", "", "notepad"],
            "calculator" => &["/C", "start", "", "calc"],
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
            "explorer" => "xdg-open",
            "notepad" => "gedit",
            "calculator" => "gnome-calculator",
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
        // Send virtual media key code via hidden PowerShell (CREATE_NO_WINDOW prevents any flash).
        let vk = match target {
            "play_pause" => 179, // VK_MEDIA_PLAY_PAUSE
            "next" => 176,       // VK_MEDIA_NEXT_TRACK
            "prev" => 177,       // VK_MEDIA_PREV_TRACK
            "vol_up" => 175,     // VK_VOLUME_UP
            "vol_down" => 174,   // VK_VOLUME_DOWN
            "mute" => 173,       // VK_VOLUME_MUTE
            _ => unreachable!(),
        };
        let repeat = if matches!(target, "vol_up" | "vol_down") {
            3
        } else {
            1
        };
        let ps = format!(
            "$ws = New-Object -ComObject WScript.Shell; 1..{repeat} | ForEach-Object {{ $ws.SendKeys([char]{vk}) }}"
        );
        let mut cmd = Command::new("powershell");
        configure_no_window(&mut cmd);
        cmd.args(["-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-Command", &ps]);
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
                message: format!(
                    "Media command failed: {}",
                    String::from_utf8_lossy(&out.stderr).trim()
                ),
                needs_confirmation: false,
            },
            Err(e) => ActionResult {
                ok: false,
                action: "media".to_string(),
                target: target.to_string(),
                message: format!("Failed to invoke media controller: {e}"),
                needs_confirmation: false,
            },
        }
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
