mod actions;
mod agent;
mod features;

use crate::appearance::{AccentSource, Appearance};
use crate::catalog::{
    color_from_hex, make_rows, missing_app, search_key, App, AppEntry, ANDROID_CATEGORIES,
};
use crate::layout::{Folder, Layout, LayoutStore, Settings, ThemeColors};
use crate::{
    model, platform, AppInfo, AppWindow, CellInfo, ChoiceInfo, FolderInfo, LauncherSettings,
    Origin, Panel, Signals, Theme, WidgetInfo,
};
use slint::{Color, ComponentHandle, Timer, TimerMode};
use std::cell::RefCell;
use std::collections::{BTreeMap, BTreeSet};
use std::path::PathBuf;
use std::rc::Rc;
use std::sync::mpsc::{self, Receiver, TryRecvError};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

const ALL: &str = "all";
const WORK: &str = "work";
const PERSONAL: &str = "personal";

#[derive(Clone)]
enum Selection {
    App {
        key: String,
        origin: Origin,
        cell: usize,
    },
    Folder(String),
}

enum AuthAction {
    Reveal,
    Hide(String),
    Discard,
}

type CatalogJob = (i64, Receiver<Option<Vec<AppEntry>>>);

struct Launcher {
    store: LayoutStore,
    apps: Vec<App>,
    badges: BTreeMap<String, i32>,
    page: usize,
    tab: String,
    folder: Option<String>,
    selection: Option<Selection>,
    picker_dock_slot: Option<usize>,
    editor_id: String,
    editor_return: Panel,
    signals: Signals,
    auth: Option<AuthAction>,
    catalog_loaded: Option<i64>,
    catalog_job: Option<CatalogJob>,
    catalog_retry: Option<Instant>,
    usage_dirty: bool,
    usage_pending: u32,
    toast_until: Option<Instant>,
    theme_path: PathBuf,
    appearance_path: PathBuf,
    appearance: Appearance,
    icon_editor_component: String,
    unavailable_widgets: BTreeSet<i32>,
    widget_rects: BTreeMap<String, (i32, f32, f32, f32, f32, bool)>,
    timer: Timer,
}

fn color_to_hex(color: Color) -> String {
    let argb = color.to_argb_u8();
    format!("#{:02X}{:02X}{:02X}", argb.red, argb.green, argb.blue)
}

fn contrast_ink(color: Color) -> Color {
    let argb = color.to_argb_u8();
    let luminance =
        0.299 * f32::from(argb.red) + 0.587 * f32::from(argb.green) + 0.114 * f32::from(argb.blue);
    if luminance >= 165.0 {
        Color::from_rgb_u8(0x10, 0x15, 0x20)
    } else {
        Color::from_rgb_u8(0xFF, 0xFF, 0xFF)
    }
}

impl Launcher {
    fn app(&self, reference: &str) -> Option<&App> {
        self.apps
            .iter()
            .find(|app| app.key == reference)
            .or_else(|| {
                // Version 0.1 speicherte das Paket ohne Aktivität.
                self.apps
                    .iter()
                    .find(|app| app.entry.profile.is_none() && app.entry.package_name == reference)
            })
    }

    fn same_app(&self, reference: &str, key: &str) -> bool {
        reference == key || self.app(reference).is_some_and(|app| app.key == key)
    }

    fn is_hidden(&self, reference: &str) -> bool {
        if let Some(app) = self.app(reference) {
            return self.store.data.hidden.contains(&app.group);
        }
        let package = reference.split('/').next().unwrap_or(reference);
        let group = match reference.split_once('@') {
            Some((_, profile)) => format!("{package}@{profile}"),
            None => package.to_string(),
        };
        self.store.data.hidden.contains(&group)
    }

    fn badges(&self) -> Option<&BTreeMap<String, i32>> {
        self.store.data.settings.badges.then_some(&self.badges)
    }

    fn visible_tile(&self, reference: &str) -> Option<AppInfo> {
        if self.is_hidden(reference) {
            return None;
        }
        Some(
            self.app(reference)
                .map_or_else(|| missing_app(reference), |app| app.tile(self.badges())),
        )
    }

    fn folder_info(&self, folder: &Folder) -> FolderInfo {
        let preview = folder
            .apps
            .iter()
            .filter_map(|reference| self.visible_tile(reference))
            .take(4)
            .collect();
        FolderInfo {
            id: folder.id.as_str().into(),
            name: folder.name.as_str().into(),
            tint: color_from_hex(&folder.color),
            preview: model(preview),
        }
    }

    fn render_home(&mut self, ui: &AppWindow) {
        let layout = &self.store.data;
        let count = layout.page_count();
        self.page = self.page.min(count - 1);
        let mut cells: Vec<CellInfo> = layout
            .home
            .iter()
            .filter_map(|item| {
                let cell = item.cell?;
                let mut view = CellInfo {
                    slot: cell as i32,
                    ..Default::default()
                };
                if item.is_folder() {
                    let folder = layout
                        .folders
                        .iter()
                        .find(|folder| folder.id == item.folder_id)?;
                    view.folder = self.folder_info(folder);
                } else {
                    view.app = self.visible_tile(&item.package_name)?;
                }
                Some(view)
            })
            .collect();
        cells.extend(layout.widgets.iter().map(|widget| CellInfo {
            slot: widget.cell as i32,
            widget: WidgetInfo {
                id: widget.id.as_str().into(),
                label: widget.label.as_str().into(),
                cell: widget.cell as i32,
                span_x: widget.span_x as i32,
                span_y: widget.span_y as i32,
                android_id: widget.app_widget_id,
                available: !self.unavailable_widgets.contains(&widget.app_widget_id),
            },
            ..Default::default()
        }));
        let dock = layout
            .dock
            .iter()
            .enumerate()
            .map(|(slot, reference)| CellInfo {
                slot: slot as i32,
                app: reference
                    .as_deref()
                    .and_then(|key| self.visible_tile(key))
                    .unwrap_or_default(),
                reserved: reference.as_deref().is_some_and(|key| self.is_hidden(key)),
                ..Default::default()
            })
            .collect();
        ui.set_page(self.page as i32);
        ui.set_page_count(count as i32);
        ui.set_home_cells(model(cells));
        ui.set_dock_apps(model(dock));
    }

    fn select_page(&mut self, ui: &AppWindow, page: usize) {
        self.page = page.min(self.store.data.page_count() - 1);
        ui.set_page(self.page as i32);
    }

    fn tabs(&self) -> Vec<ChoiceInfo> {
        let choice = |id: &str, label: &str| ChoiceInfo {
            id: id.into(),
            label: label.into(),
            selected: self.tab == id,
        };
        let layout = &self.store.data;
        let mut tabs = vec![choice(ALL, "Alle")];
        let visible_apps = || {
            self.apps
                .iter()
                .filter(|app| !layout.hidden.contains(&app.group))
        };
        if visible_apps().any(|app| app.entry.profile.is_some()) {
            tabs.push(choice(PERSONAL, "Privat"));
            tabs.push(choice(WORK, "Arbeit"));
        }
        tabs.extend(
            layout
                .categories
                .iter()
                .map(|cat| choice(&cat.id, &cat.name)),
        );
        if layout.settings.automatic_categories {
            for (id, label) in ANDROID_CATEGORIES {
                if visible_apps().any(|app| app.entry.category == id) {
                    tabs.push(choice(&format!("auto-{id}"), label));
                }
            }
        }
        tabs
    }

    fn render_drawer(&mut self, ui: &AppWindow, reset_scroll: bool) {
        if self.store.data.settings.drawer_mode == 0 {
            return;
        }
        let tabs = self.tabs();
        if !tabs.iter().any(|tab| tab.selected) {
            self.tab = ALL.to_string();
            ui.set_tabs(model(self.tabs()));
        } else {
            ui.set_tabs(model(tabs));
        }
        let query = search_key(ui.get_query().as_str());
        let unlocked = ui.get_hidden_open();
        let layout = &self.store.data;
        let automatic = self
            .tab
            .strip_prefix("auto-")
            .and_then(|id| id.parse::<i32>().ok());
        let custom = layout
            .categories
            .iter()
            .find(|category| category.id == self.tab);
        let mut matches: Vec<_> = self
            .apps
            .iter()
            .filter(|app| {
                if layout.hidden.contains(&app.group) != unlocked {
                    return false;
                }
                if !query.is_empty() {
                    return query
                        .split_whitespace()
                        .all(|word| app.search.contains(word));
                }
                if unlocked {
                    return true;
                }
                if let Some(category) = custom {
                    return category.apps.contains(&app.key);
                }
                if let Some(category) = automatic {
                    return app.entry.category == category;
                }
                match self.tab.as_str() {
                    PERSONAL => app.entry.profile.is_none(),
                    WORK => app.entry.profile.is_some(),
                    _ => true,
                }
            })
            .collect();
        let sections = query.is_empty();
        if sections {
            // Zusammengehörige Buchstaben bleiben unabhängig vom Locale-Sortierschlüssel beisammen.
            matches.sort_by_key(|app| (app.letter == '#', app.letter));
        }
        // Zuletzt genutzte Apps als Vorschlagsleiste über dem Raster
        // (nur in der Ansicht „Alle“ ohne Suche und ohne Versteckte-Ansicht).
        let recent: Vec<AppInfo> =
            if !unlocked && query.is_empty() && self.tab == ALL {
                let mut recent: Vec<&App> = self
                    .apps
                    .iter()
                    .filter(|app| {
                        !layout.hidden.contains(&app.group) && layout.usage.contains_key(&app.key)
                    })
                    .collect();
                recent.sort_by_key(|app| {
                    std::cmp::Reverse(
                        layout
                            .usage
                            .get(&app.key)
                            .map_or(0, |usage| usage.last_launch),
                    )
                });
                recent
                    .into_iter()
                    .take(10)
                    .map(|app| app.tile(self.badges()))
                    .collect()
            } else {
                Vec::new()
            };
        ui.set_recent_apps(model(recent));
        let tiles = matches
            .into_iter()
            .map(|app| (app.tile(self.badges()), app.letter));
        let (rows, fast_scroll) = make_rows(tiles, layout.settings.columns as usize, sections);
        ui.set_drawer_rows(model(rows));
        ui.set_sections(model(fast_scroll));
        ui.set_empty_text(
            if !query.is_empty() {
                "Keine Apps gefunden"
            } else if unlocked {
                "Keine versteckten Apps."
            } else {
                "Keine Apps in dieser Ansicht."
            }
            .into(),
        );
        if reset_scroll {
            ui.set_reset_scroll(ui.get_reset_scroll().wrapping_add(1));
        }
    }

    fn render_folder(&self, ui: &AppWindow) {
        let folder = self.folder.as_ref().and_then(|id| {
            self.store
                .data
                .folders
                .iter()
                .find(|folder| &folder.id == id)
        });
        if let Some(folder) = folder {
            let tiles = folder
                .apps
                .iter()
                .filter_map(|key| self.visible_tile(key))
                .map(|tile| (tile, '#'));
            let (rows, _) = make_rows(
                tiles,
                self.store.data.settings.columns.min(4) as usize,
                false,
            );
            ui.set_folder_name(folder.name.as_str().into());
            ui.set_folder_color(color_from_hex(&folder.color));
            ui.set_folder_rows(model(rows));
        } else {
            ui.set_folder_name("".into());
            ui.set_folder_rows(model(Vec::new()));
        }
    }

    fn render(&mut self, ui: &AppWindow) {
        ui.set_options(self.store.data.settings.into());
        self.render_home(ui);
        self.render_drawer(ui, false);
        self.render_folder(ui);
        self.render_app_picker(ui);
    }

    fn toast(&mut self, ui: &AppWindow, message: &str) {
        ui.set_toast_text(message.into());
        self.toast_until = Some(Instant::now() + Duration::from_secs(3));
    }

    fn edit(
        &mut self,
        ui: &AppWindow,
        change: impl FnOnce(&mut Layout) -> Result<(), &'static str>,
    ) -> bool {
        match self.store.edit(change) {
            Ok(()) => {
                // Das Schreiben enthielt auch offene Nutzungsdaten.
                self.usage_dirty = false;
                self.usage_pending = 0;
                self.render(ui);
                true
            }
            Err(message) => {
                self.toast(ui, message);
                false
            }
        }
    }

    fn show_drawer(&mut self, ui: &AppWindow, hidden: bool) {
        platform::dismiss_keyboard();
        self.folder = None;
        self.selection = None;
        self.render_folder(ui);
        ui.set_query("".into());
        ui.set_hidden_open(hidden);
        let classic = self.store.data.settings.drawer_mode == 0;
        ui.set_drawer_open(!classic);
        if classic && hidden {
            ui.set_panel_title("Versteckte Apps".into());
            ui.set_picker_query("".into());
            ui.set_panel(Panel::HiddenApps);
            self.render_app_picker(ui);
        } else {
            ui.set_panel(Panel::Closed);
            ui.set_picker_apps(model(Vec::new()));
        }
        self.render_drawer(ui, true);
    }

    fn close_drawer(&mut self, ui: &AppWindow) {
        if ui.get_search_focused() {
            ui.invoke_blur_search();
            platform::dismiss_keyboard();
        }
        // Im Schubladenmodus gibt es keine darunterliegende Startseite.
        // Die Schublade bleibt daher die sichtbare Hauptansicht.
        ui.set_drawer_open(self.store.data.settings.drawer_mode == 1);
        ui.set_hidden_open(false);
        ui.set_query("".into());
        self.render_drawer(ui, true);
    }

    fn reset_home(&mut self, ui: &AppWindow) {
        if self.auth.is_some() {
            self.auth = Some(AuthAction::Discard);
        }
        self.page = 0;
        self.selection = None;
        self.folder = None;
        ui.set_panel(Panel::Closed);
        self.render_folder(ui);
        self.render_home(ui);
        if self.store.data.settings.drawer_mode == 1 {
            self.show_drawer(ui, false);
        } else {
            self.close_drawer(ui);
        }
    }

    fn back(&mut self, ui: &AppWindow) {
        if ui.get_panel() != Panel::Closed {
            self.close_panel(ui);
        } else if self.folder.take().is_some() {
            self.render_folder(ui);
        } else if ui.get_search_focused() {
            ui.invoke_blur_search();
            platform::dismiss_keyboard();
        } else if !ui.get_query().is_empty() {
            ui.set_query("".into());
            self.render_drawer(ui, true);
        } else if ui.get_drawer_open() {
            self.close_drawer(ui);
        } else if self.page != 0 {
            self.page = 0;
            self.render_home(ui);
        }
    }

    fn can_show_hidden(&self, ui: &AppWindow) -> bool {
        ui.get_hidden_open()
            && platform::signals()
                .is_some_and(|signals| signals.foreground && self.signals.pause == signals.pause)
    }

    fn launch(&mut self, ui: &AppWindow, key: &str) {
        if let Err(message) = self.try_launch(ui, key) {
            self.toast(ui, message);
        }
    }

    fn try_launch(&mut self, ui: &AppWindow, key: &str) -> Result<(), &'static str> {
        let app = self.app(key).ok_or("App ist derzeit nicht verfügbar")?;
        if self.is_hidden(key) && !self.can_show_hidden(ui) {
            return Err("App ist derzeit nicht verfügbar");
        }
        let entry = &app.entry;
        if !platform::launch_app(&entry.package_name, &entry.class_name, entry.profile) {
            return Err("App konnte nicht gestartet werden");
        }
        let key = app.key.clone();
        let time = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap_or_default()
            .as_millis() as u64;
        // Nutzungsstatistik nur im Speicher fortschreiben; persistiert wird
        // gebündelt (Pause/ Vordergrundwechsel oder nach 10 Starts), damit
        // nicht jeder App-Start ein Layout-Schreiben auslöst.
        {
            let usage = self.store.data.usage.entry(key).or_default();
            usage.launches = usage.launches.saturating_add(1);
            usage.last_launch = time;
        }
        self.usage_dirty = true;
        self.usage_pending = self.usage_pending.saturating_add(1);
        if self.usage_pending >= 10 {
            self.flush_usage();
        }
        self.selection = None;
        self.folder = None;
        ui.set_panel(Panel::Closed);
        self.close_drawer(ui);
        self.render_folder(ui);
        Ok(())
    }

    fn flush_usage(&mut self) {
        if !self.usage_dirty {
            return;
        }
        if self.store.read_failed {
            self.usage_dirty = false;
            self.usage_pending = 0;
            return;
        }
        match self.store.flush() {
            Ok(()) => {
                self.usage_dirty = false;
                self.usage_pending = 0;
            }
            Err(error) => log::error!("Nutzungsstatistik nicht gespeichert: {error}"),
        }
    }

    fn refresh_icon_cache_info(&self, ui: &AppWindow) {
        let text = platform::icon_cache_info()
            .and_then(|raw| {
                let mut parts = raw.split('|');
                let count: u64 = parts.next()?.parse().ok()?;
                let bytes: u64 = parts.next()?.parse().ok()?;
                let size = if bytes >= 1024 * 1024 {
                    format!("{:.1} MB", bytes as f64 / 1048576.0).replace('.', ",")
                } else if bytes >= 1024 {
                    format!("{:.1} KB", bytes as f64 / 1024.0).replace('.', ",")
                } else {
                    format!("{bytes} B")
                };
                Some(format!("{count} Symbole · {size}"))
            })
            .unwrap_or_default();
        ui.set_icon_cache_info(text.into());
    }

    fn request_auth(&mut self, ui: &AppWindow, action: AuthAction) {
        if self.auth.is_some() {
            return;
        }
        if !platform::request_hidden_auth() {
            self.toast(
                ui,
                "Zum Schutz versteckter Apps ist eine sichere Gerätesperre nötig",
            );
            return;
        }
        self.auth = Some(action);
        ui.set_authentication_pending(true);
    }

    fn finish_auth(&mut self, ui: &AppWindow, accepted: bool) {
        ui.set_authentication_pending(false);
        let action = self.auth.take();
        if !accepted {
            return;
        }
        match action {
            Some(AuthAction::Reveal) => self.show_drawer(ui, true),
            Some(AuthAction::Hide(group)) => {
                if self.edit(ui, |layout| {
                    layout.hidden.insert(group);
                    Ok(())
                }) {
                    self.selection = None;
                    ui.set_panel(Panel::Closed);
                    self.toast(ui, "App ausgeblendet");
                }
            }
            _ => {}
        }
    }

    fn poll_catalog(&mut self, ui: &AppWindow, epoch: i64) {
        if let Some((version, receiver)) = &self.catalog_job {
            let received = match receiver.try_recv() {
                Ok(apps) => apps,
                Err(TryRecvError::Empty) => return,
                Err(TryRecvError::Disconnected) => None,
            };
            let version = *version;
            self.catalog_job = None;
            ui.set_drawer_loading(false);
            match received {
                Some(entries) => {
                    self.catalog_loaded = Some(version);
                    self.catalog_retry = None;
                    self.apps = entries.into_iter().map(App::new).collect();
                    self.render(ui);
                }
                None => {
                    // Nicht als geladen markieren: sonst bliebe die Liste bis zur
                    // nächsten Paketänderung leer. Gedrosselt erneut versuchen.
                    self.catalog_retry = Some(Instant::now() + Duration::from_secs(2));
                    self.toast(ui, "App-Liste konnte nicht geladen werden");
                }
            }
        }
        if self.catalog_loaded != Some(epoch) {
            if self.catalog_retry.is_some_and(|retry| Instant::now() < retry) {
                return;
            }
            let (sender, receiver) = mpsc::channel();
            std::thread::spawn(move || {
                let apps =
                    platform::installed_apps().and_then(|json| serde_json::from_str(&json).ok());
                let _ = sender.send(apps);
            });
            ui.set_drawer_loading(self.catalog_loaded.is_none());
            self.catalog_job = Some((epoch, receiver));
        }
    }

    fn tick(&mut self, ui: &AppWindow) {
        let (top, bottom) = platform::insets_dp();
        if (ui.get_safe_top() - top).abs() >= 0.5 {
            ui.set_safe_top(top);
        }
        if (ui.get_safe_bottom() - bottom).abs() >= 0.5 {
            ui.set_safe_bottom(bottom);
        }
        if let Some(signals) = platform::signals() {
            let previous = std::mem::replace(&mut self.signals, signals);
            ui.set_system_dark(signals.dark);
            self.handle_launcher_signals(ui, previous);
        }
        if self
            .toast_until
            .is_some_and(|until| Instant::now() >= until)
        {
            self.toast_until = None;
            ui.set_toast_text("".into());
        }
    }

    fn reload_theme(&self, ui: &AppWindow) {
        let colors = ThemeColors::load(&self.theme_path).unwrap_or_else(|error| {
            log::warn!("Gespeicherte Akzentfarbe konnte nicht gelesen werden: {error}");
            ThemeColors::default()
        });
        let accent = match self.appearance.accent_source() {
            AccentSource::Wallpaper => platform::wallpaper_accent()
                .map(|hex| color_from_hex(&hex))
                .unwrap_or_else(|| color_from_hex(&self.appearance.custom_accent)),
            AccentSource::Custom => color_from_hex(&colors.accent),
        };
        if self.appearance.accent_source() == AccentSource::Wallpaper {
            let effective = ThemeColors {
                accent: color_to_hex(accent),
            }
            .normalized();
            let _ = effective.save(&self.theme_path);
        }
        self.apply_accent(ui, accent);
    }

    fn apply_accent(&self, ui: &AppWindow, accent: Color) {
        let theme = ui.global::<Theme>();
        theme.set_accent(accent);
        theme.set_accent_ink(contrast_ink(accent));
    }

    fn save_accent(&mut self, ui: &AppWindow, accent: Color) {
        self.appearance.accent_source = "custom".into();
        self.appearance.custom_accent = color_to_hex(accent);
        if let Err(error) = self.appearance.save(&self.appearance_path) {
            log::error!("Darstellung konnte nicht gespeichert werden: {error}");
            self.toast(ui, "Darstellung konnte nicht gespeichert werden");
            return;
        }
        let colors = ThemeColors {
            accent: self.appearance.custom_accent.clone(),
        }
        .normalized();
        match colors.save(&self.theme_path) {
            Ok(()) => self.apply_accent(ui, color_from_hex(&colors.accent)),
            Err(error) => {
                log::error!("Akzentfarbe konnte nicht gespeichert werden: {error}");
                self.toast(ui, "Akzentfarbe konnte nicht gespeichert werden");
            }
        }
        self.render_appearance(ui);
    }

    fn reset_accent(&mut self, ui: &AppWindow) {
        self.appearance.accent_source = "custom".into();
        self.appearance.custom_accent = crate::layout::DEFAULT_ACCENT.into();
        if let Err(error) = self.appearance.save(&self.appearance_path) {
            log::error!("Darstellung konnte nicht gespeichert werden: {error}");
            self.toast(ui, "Darstellung konnte nicht gespeichert werden");
            return;
        }
        let colors = ThemeColors::default();
        match colors.save(&self.theme_path) {
            Ok(()) => {
                self.apply_accent(ui, color_from_hex(&colors.accent));
                self.toast(ui, "Standardfarbe wiederhergestellt");
            }
            Err(error) => {
                log::error!("Akzentfarbe konnte nicht gespeichert werden: {error}");
                self.toast(ui, "Akzentfarbe konnte nicht gespeichert werden");
            }
        }
        self.render_appearance(ui);
    }
    fn handle_launcher_signals(&mut self, ui: &AppWindow, previous: Signals) {
        let signals = self.signals;
        if previous.home != signals.home {
            self.flush_usage();
            self.reset_home(ui);
        } else if previous.pause != signals.pause {
            self.flush_usage();
            if ui.get_hidden_open() {
                self.show_drawer(ui, false);
            }
        } else if previous.back != signals.back {
            self.back(ui);
        }
        if signals.foreground {
            if !previous.foreground {
                self.reload_theme(ui);
                self.resync_widgets();
            }
            if self.auth.is_some() {
                match platform::take_hidden_auth_result() {
                    2 => self.finish_auth(ui, true),
                    3 => self.finish_auth(ui, false),
                    _ => {}
                }
            }
            self.poll_catalog(ui, signals.catalog);
            self.poll_agent(ui);
        }
        if signals.badges != previous.badges {
            self.refresh_badges(ui);
        }
        if signals.appearance != previous.appearance {
            self.handle_appearance_event(ui);
        }
        if signals.widgets != previous.widgets {
            self.handle_widget_event(ui);
        }
    }

    fn refresh_badges(&mut self, ui: &AppWindow) {
        self.badges = platform::badge_counts()
            .and_then(|json| serde_json::from_str(&json).ok())
            .unwrap_or_default();
        if self.store.data.settings.badges {
            self.render(ui);
        }
    }
}

impl From<Settings> for LauncherSettings {
    fn from(settings: Settings) -> Self {
        Self {
            columns: settings.columns,
            rows: settings.rows,
            icon_size: settings.icon_size,
            drawer_mode: settings.drawer_mode,
            drawer_tone: settings.drawer_tone,
            drawer_opacity: settings.drawer_opacity,
            automatic_categories: settings.automatic_categories,
            badges: settings.badges,
        }
    }
}

impl From<LauncherSettings> for Settings {
    fn from(settings: LauncherSettings) -> Self {
        Self {
            columns: settings.columns,
            rows: settings.rows,
            icon_size: settings.icon_size,
            drawer_mode: settings.drawer_mode,
            drawer_tone: settings.drawer_tone,
            drawer_opacity: settings.drawer_opacity,
            automatic_categories: settings.automatic_categories,
            badges: settings.badges,
        }
        .validated()
    }
}

pub fn setup(ui: &AppWindow) {
    let files = PathBuf::from(platform::files_dir());
    let appearance_path = files.join("appearance.json");
    let appearance = Appearance::load(&appearance_path).unwrap_or_else(|error| {
        log::warn!("Darstellung konnte nicht gelesen werden: {error}");
        // Defekte Datei zur Seite legen statt sie beim nächsten Speichern
        // still zu überschreiben; der Inhalt bleibt als .bak erhalten.
        let backup = appearance_path.with_extension("json.bak");
        if let Err(rename) = std::fs::rename(&appearance_path, &backup) {
            log::warn!("Defekte Darstellungsdatei konnte nicht gesichert werden: {rename}");
        }
        Appearance::default()
    });
    let initial = Launcher {
        store: LayoutStore::open(files.join("layout.json")),
        apps: Vec::new(),
        badges: BTreeMap::new(),
        page: 0,
        tab: ALL.to_string(),
        folder: None,
        selection: None,
        picker_dock_slot: None,
        editor_id: String::new(),
        editor_return: Panel::Closed,
        signals: platform::signals().unwrap_or_default(),
        auth: None,
        catalog_loaded: None,
        catalog_job: None,
        catalog_retry: None,
        usage_dirty: false,
        usage_pending: 0,
        toast_until: None,
        theme_path: files.join("theme.json"),
        appearance_path,
        appearance,
        icon_editor_component: String::new(),
        unavailable_widgets: BTreeSet::new(),
        widget_rects: BTreeMap::new(),
        timer: Timer::default(),
    };
    let state = Rc::new(RefCell::new(initial));
    {
        let mut state = state.borrow_mut();
        ui.set_system_dark(state.signals.dark);
        state.reload_theme(ui);
        state.render_appearance(ui);
        state.render_icon_packs(ui);
        state.refresh_icon_cache_info(ui);
        ui.set_drawer_loading(true);
        state.refresh_badges(ui);
        state.render(ui);
        ui.set_drawer_open(state.store.data.settings.drawer_mode == 1);
        if state.store.read_failed {
            state.toast(ui, "Gespeichertes Layout konnte nicht gelesen werden");
        }
    }
    let weak_ui = ui.as_weak();
    let weak_state = Rc::downgrade(&state);
    state
        .borrow()
        .timer
        .start(TimerMode::Repeated, Duration::from_millis(100), move || {
            if let (Some(ui), Some(state)) = (weak_ui.upgrade(), weak_state.upgrade()) {
                state.borrow_mut().tick(&ui);
            }
        });

    macro_rules! callback {
        ($method:ident, |$ui:ident, $state:ident $(, $arg:ident)*| $body:block) => {{
            let weak_ui = ui.as_weak();
            let state = Rc::clone(&state);
            ui.$method(move |$($arg),*| {
                if let Some($ui) = weak_ui.upgrade() {
                    let $state = &mut *state.borrow_mut();
                    $body
                }
            });
        }};
    }

    callback!(on_pick_app, |ui, state, slot| {
        state.open_app_picker(&ui, usize::try_from(slot).ok());
    });
    callback!(on_picker_search_changed, |ui, state| {
        state.render_app_picker(&ui);
    });
    callback!(on_choose_app, |ui, state, key| {
        state.choose_app(&ui, &key);
    });
    callback!(on_search_changed, |ui, state, _query| {
        state.render_drawer(&ui, true);
    });
    callback!(on_select_tab, |ui, state, id| {
        state.tab = id.to_string();
        state.render_drawer(&ui, true);
    });
    callback!(on_change_page, |ui, state, delta| {
        state.select_page(&ui, state.page.saturating_add_signed(delta as isize));
    });
    callback!(on_pull_down, |_ui, _state, right_side| {
        let _ = platform::pull_down(right_side);
    });
    callback!(on_launch, |ui, state, key| {
        state.launch(&ui, &key);
    });
    callback!(on_reveal_hidden, |ui, state| {
        state.request_auth(&ui, AuthAction::Reveal);
    });
    callback!(on_open_folder, |ui, state, id| {
        state.folder = Some(id.to_string());
        state.render_folder(&ui);
    });
    callback!(on_close_folder, |ui, state| {
        state.folder = None;
        state.render_folder(&ui);
    });
    callback!(on_open_folder_menu, |ui, state| {
        if let Some(id) = state.folder.clone() {
            state.folder_menu(&ui, &id);
        }
    });
    callback!(on_app_menu, |ui, state, key, origin, slot| {
        state.app_menu(&ui, &key, origin, slot);
    });
    callback!(on_folder_menu, |ui, state, id| {
        state.folder_menu(&ui, &id);
    });
    callback!(on_extract_from_folder, |ui, state, key| {
        state.extract_from_folder(&ui, &key);
    });
    callback!(on_move_cell, |ui,
                             state,
                             from_origin,
                             from,
                             to_origin,
                             to,
                             group| {
        if let (Ok(from), Ok(to)) = (usize::try_from(from), usize::try_from(to)) {
            state.move_cell(&ui, from_origin, from, to_origin, to, group);
        }
    });
    callback!(on_menu_action, |ui, state, action| {
        state.menu_action(&ui, action);
    });
    callback!(on_home_menu, |ui, state| {
        state.home_menu(&ui);
    });
    callback!(on_show_settings, |ui, state| {
        state.selection = None;
        state.refresh_icon_cache_info(&ui);
        ui.set_panel(Panel::Settings);
    });
    callback!(on_save_settings, |ui, state, settings| {
        if state.edit(&ui, |layout| {
            layout.settings = settings.into();
            layout.normalize();
            Ok(())
        }) {
            state.widget_rects.clear();
            platform::sync_android_widgets("[]");
            state.render_home(&ui);
            ui.set_panel(Panel::Closed);
            if state.store.data.settings.drawer_mode == 1 {
                platform::sync_android_widgets("[]");
                state.show_drawer(&ui, false);
            } else {
                state.close_drawer(&ui);
            }
        }
    });
    callback!(on_system_screen, |ui, state, screen| {
        if platform::system_screen(screen) {
            ui.set_panel(Panel::Closed);
        } else {
            state.toast(&ui, "Android-Einstellung konnte nicht geöffnet werden");
        }
    });
    callback!(on_close_panel, |ui, state| {
        state.close_panel(&ui);
    });
    callback!(on_save_accent, |ui, state, accent| {
        state.save_accent(&ui, accent);
    });
    callback!(on_reset_accent, |ui, state| {
        state.reset_accent(&ui);
    });
    callback!(on_save_appearance, |ui, state, appearance| {
        state.save_appearance(&ui, appearance);
    });
    callback!(on_import_icon_pack, |_ui, _state| {
        if !platform::pick_icon_pack() {
            _state.toast(&_ui, "Dateiauswahl konnte nicht geöffnet werden");
        }
    });
    callback!(on_delete_icon_pack, |ui, state, id| {
        state.delete_icon_pack(&ui, &id);
    });
    callback!(on_clear_icon_cache, |ui, state| {
        if platform::clear_icon_cache() {
            state.refresh_icon_cache_info(&ui);
            platform::refresh_catalog();
            state.toast(&ui, "Icon-Cache geleert – Symbole werden neu erstellt");
        } else {
            state.toast(&ui, "Icon-Cache konnte nicht geleert werden");
        }
    });
    callback!(on_choose_custom_icon, |ui, state, component| {
        if component.is_empty() {
            return;
        }
        if !platform::pick_custom_icon(&component) {
            state.toast(&ui, "Bildauswahl konnte nicht geöffnet werden");
        }
    });
    callback!(on_reset_custom_icon, |ui, state, component| {
        state.reset_custom_icon(&ui, &component);
    });
    callback!(on_close_icon_editor, |ui, state| {
        state.icon_editor_component.clear();
        ui.set_panel(Panel::Closed);
    });
    callback!(on_widget_rect, |_ui, state, rect| {
        state.sync_widget_rect(rect);
    });
    callback!(on_show_widgets, |ui, state| {
        state.open_widget_picker(&ui);
    });
    callback!(on_choose_widget, |ui, state, provider| {
        state.choose_widget(&ui, &provider);
    });
    callback!(on_remove_widget, |ui, state, id| {
        state.remove_widget(&ui, &id);
    });
    callback!(on_resize_widget, |ui, state, id, delta| {
        state.resize_widget(&ui, &id, delta);
    });
    callback!(on_move_widget, |ui, state, id, cell| {
        if let (Ok(id), Ok(cell)) = (String::try_from(id), usize::try_from(cell)) {
            state.move_widget(&ui, &id, cell);
        }
    });
    callback!(on_new_folder, |ui, state| {
        state.edit_folder(&ui, "");
    });
    callback!(on_choose_folder, |ui, state, id| {
        state.choose_folder(&ui, &id);
    });
    callback!(on_save_folder, |ui, state| {
        state.save_folder(&ui);
    });
    callback!(on_confirm_delete_folder, |ui, state| {
        state.delete_folder(&ui);
    });
    callback!(on_show_categories, |ui, state| {
        state.show_categories(&ui);
    });
    callback!(on_edit_category, |ui, state, id| {
        state.edit_category(&ui, &id);
    });
    callback!(on_save_category, |ui, state| {
        state.save_category(&ui);
    });
    callback!(on_toggle_category, |ui, state, id| {
        state.toggle_category(&ui, &id);
    });
    callback!(on_confirm_delete_category, |ui, state| {
        state.delete_category(&ui);
    });

    state.borrow_mut().render(ui);
}
