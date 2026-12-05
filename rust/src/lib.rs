#![cfg_attr(not(target_os = "android"), allow(dead_code))]

mod appearance;
mod catalog;
mod launcher;
mod layout;

#[cfg(target_os = "android")]
mod platform;

#[cfg(not(target_os = "android"))]
mod platform {
    use crate::Signals;

    pub fn installed_apps() -> Option<String> {
        Some("[]".into())
    }
    pub fn badge_counts() -> Option<String> {
        None
    }
    pub fn launch_app(_: &str, _: &str, _: Option<i64>) -> bool {
        false
    }
    pub fn app_details(_: &str, _: &str, _: Option<i64>) -> bool {
        false
    }
    pub fn uninstall(_: &str) -> bool {
        false
    }
    pub fn system_screen(_: i32) -> bool {
        false
    }
    pub fn pull_down(_: bool) -> bool {
        false
    }
    pub fn files_dir() -> String {
        "./hyperlaunch".into()
    }
    pub fn insets_dp() -> (f32, f32) {
        (0.0, 0.0)
    }
    pub fn signals() -> Option<Signals> {
        None
    }
    pub fn request_hidden_auth() -> bool {
        false
    }
    pub fn take_hidden_auth_result() -> i32 {
        0
    }
    pub fn dismiss_keyboard() {}
    pub fn take_agent_command() -> Option<String> {
        None
    }
    pub fn finish_agent_command(_: i64, _: &str) {}
    pub fn take_appearance_event() -> Option<String> {
        None
    }
    pub fn wallpaper_accent() -> Option<String> {
        None
    }
    pub fn icon_packs() -> Option<String> {
        None
    }
    pub fn icon_cache_info() -> Option<String> {
        None
    }
    pub fn clear_icon_cache() -> bool {
        false
    }
    pub fn delete_icon_pack(_: &str) -> bool {
        false
    }
    pub fn pick_icon_pack() -> bool {
        false
    }
    pub fn pick_custom_icon(_: &str) -> bool {
        false
    }
    pub fn refresh_catalog() {}
    pub fn widget_providers() -> Option<String> {
        None
    }
    pub fn bind_widget(_: &str) -> Option<i32> {
        None
    }
    pub fn remove_android_widget(_: i32) {}
    pub fn widget_label(_: &str) -> Option<String> {
        None
    }
    pub fn sync_android_widgets(_: &str) {}
    pub fn take_widget_event() -> Option<String> {
        None
    }
}

use slint::{ModelRc, VecModel};

slint::include_modules!();

#[derive(Clone, Copy, Default)]
struct Signals {
    back: i64,
    home: i64,
    pause: i64,
    catalog: i64,
    dark: bool,
    badges: i64,
    foreground: bool,
    appearance: i64,
    widgets: i64,
}

fn model<T: Clone + 'static>(items: Vec<T>) -> ModelRc<T> {
    ModelRc::new(VecModel::from(items))
}

/// Vorkompiliertes Skia referenziert diese libc++-Funktion auf einigen NDKs.
#[no_mangle]
pub unsafe extern "C" fn _ZNSt6__ndk113__hash_memoryEPKvm(ptr: *const u8, len: usize) -> usize {
    let mut hash: u64 = 0xcbf29ce484222325;
    if !ptr.is_null() {
        let bytes = std::slice::from_raw_parts(ptr, len);
        for byte in bytes {
            hash ^= *byte as u64;
            hash = hash.wrapping_mul(0x100000001b3);
        }
    }
    hash as usize
}

#[cfg(target_os = "android")]
#[allow(improper_ctypes_definitions)]
#[no_mangle]
pub extern "C" fn android_main(app: slint::android::AndroidApp) {
    use slint::ComponentHandle;

    android_logger::init_once(
        android_logger::Config::default()
            .with_max_level(log::LevelFilter::Info)
            .with_tag("HyperLaunch"),
    );
    log::info!("HyperLaunch startet");

    if let Err(err) = slint::android::init(app) {
        log::error!("Slint-Android-Backend konnte nicht initialisiert werden: {err:?}");
        return;
    }
    let ui = match AppWindow::new() {
        Ok(ui) => ui,
        Err(err) => {
            log::error!("Fenster konnte nicht erstellt werden: {err:?}");
            return;
        }
    };

    launcher::setup(&ui);

    if let Err(err) = ui.run() {
        log::error!("UI-Loop beendet: {err:?}");
    }
}
