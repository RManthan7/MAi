// Prevents additional console window flash on Windows in release mode.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

fn main() {
    mai_pc_lib::run()
}
