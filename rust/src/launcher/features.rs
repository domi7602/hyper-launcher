use super::Launcher;
use crate::appearance::{AccentSource, IconShape};
use crate::{
    model, platform, AppWindow, AppearanceSettings, IconPackInfo, Panel, WidgetChoice, WidgetRect,
};
use serde_json::{json, Value};
use slint::Image;
use std::path::Path;

impl Launcher {
    pub(super) fn render_appearance(&self, ui: &AppWindow) {
        ui.set_appearance(AppearanceSettings {
            accent_source: self.appearance.accent_source().code(),
            icon_shape: self.appearance.icon_shape().code(),
            icon_pack: self.appearance.icon_pack.as_str().into(),
        });
    }

    pub(super) fn render_icon_packs(&self, ui: &AppWindow) {
        let packs = platform::icon_packs()
            .and_then(|json| serde_json::from_str::<Value>(&json).ok())
            .and_then(|value| value.as_array().cloned())
            .unwrap_or_default()
            .into_iter()
            .filter_map(|pack| {
                Some(IconPackInfo {
                    id: pack.get("id")?.as_str()?.into(),
                    name: pack.get("name")?.as_str()?.into(),
                    icons: pack.get("icons")?.as_i64().unwrap_or(0) as i32,
                })
            })
            .collect();
        ui.set_icon_packs(model(packs));
    }

    pub(super) fn save_appearance(&mut self, ui: &AppWindow, settings: AppearanceSettings) {
        self.appearance.accent_source = match AccentSource::from_code(settings.accent_source) {
            AccentSource::Wallpaper => "wallpaper",
            AccentSource::Custom => "custom",
        }
        .into();
        self.appearance.icon_shape = IconShape::from_code(settings.icon_shape).as_str().into();
        self.appearance.icon_pack = settings.icon_pack.to_string();
        if let Err(error) = self.appearance.save(&self.appearance_path) {
            log::error!("Darstellung konnte nicht gespeichert werden: {error}");
            self.toast(ui, "Darstellung konnte nicht gespeichert werden");
            return;
        }
        if self.appearance.accent_source() == AccentSource::Custom {
            let colors = crate::layout::ThemeColors {
                accent: self.appearance.custom_accent.clone(),
            }
            .normalized();
            let _ = colors.save(&self.theme_path);
        }
        self.reload_theme(ui);
        self.render_appearance(ui);
        platform::refresh_catalog();
        self.toast(ui, "Darstellung gespeichert");
    }

    pub(super) fn delete_icon_pack(&mut self, ui: &AppWindow, id: &str) {
        if !platform::delete_icon_pack(id) {
            self.toast(ui, "Icon-Pack konnte nicht gelöscht werden");
            return;
        }
        if self.appearance.icon_pack == id {
            self.appearance.icon_pack.clear();
            let _ = self.appearance.save(&self.appearance_path);
        }
        self.render_appearance(ui);
        self.render_icon_packs(ui);
        platform::refresh_catalog();
        self.toast(ui, "Icon-Pack gelöscht");
    }

    pub(super) fn handle_appearance_event(&mut self, ui: &AppWindow) {
        let Some(event) = platform::take_appearance_event() else {
            self.reload_theme(ui);
            self.render_appearance(ui);
            return;
        };
        let Ok(event) = serde_json::from_str::<Value>(&event) else {
            return;
        };
        match event
            .get("type")
            .and_then(Value::as_str)
            .unwrap_or_default()
        {
            "error" => {
                let message = event
                    .get("message")
                    .and_then(Value::as_str)
                    .unwrap_or("Import fehlgeschlagen");
                self.toast(ui, message);
            }
            "icon_pack_imported" => {
                if let Some(id) = event.pointer("/pack/id").and_then(Value::as_str) {
                    self.appearance.icon_pack = id.to_string();
                    let _ = self.appearance.save(&self.appearance_path);
                }
                self.render_appearance(ui);
                self.render_icon_packs(ui);
                platform::refresh_catalog();
                self.toast(ui, "Icon-Pack importiert");
            }
            "custom_icon" => {
                let component = event
                    .get("component")
                    .and_then(Value::as_str)
                    .unwrap_or_default();
                let path = event
                    .get("path")
                    .and_then(Value::as_str)
                    .unwrap_or_default();
                if !component.is_empty() && path.starts_with('/') {
                    self.appearance
                        .custom_icons
                        .insert(component.to_string(), path.to_string());
                    let _ = self.appearance.save(&self.appearance_path);
                }
                self.icon_editor_component.clear();
                ui.set_panel(Panel::Closed);
                platform::refresh_catalog();
                self.toast(ui, "App-Icon geändert");
            }
            _ => {}
        }
    }

    pub(super) fn open_icon_editor(&mut self, ui: &AppWindow, key: &str) {
        let Some(app) = self.app(key) else {
            return;
        };
        let component = format!("{}/{}", app.entry.package_name, app.entry.class_name);
        let label = app.entry.label.clone();
        self.icon_editor_component = component.clone();
        ui.set_icon_editor_name(component.as_str().into());
        ui.set_icon_editor_label(label.as_str().into());
        ui.set_panel(Panel::IconEditor);
    }

    pub(super) fn reset_custom_icon(&mut self, ui: &AppWindow, component: &str) {
        let package = component.split('/').next().unwrap_or(component);
        self.appearance.custom_icons.remove(component);
        self.appearance.custom_icons.remove(package);
        if let Err(error) = self.appearance.save(&self.appearance_path) {
            log::error!("Icon-Zuordnung konnte nicht gespeichert werden: {error}");
            self.toast(ui, "Icon-Zuordnung konnte nicht gespeichert werden");
            return;
        }
        self.icon_editor_component.clear();
        ui.set_panel(Panel::Closed);
        platform::refresh_catalog();
        self.toast(ui, "Original-Icon wiederhergestellt");
    }

    pub(super) fn open_widget_picker(&mut self, ui: &AppWindow) {
        if self.store.data.settings.drawer_mode != 0 {
            self.toast(ui, "Widgets benötigen den Klassisch-Modus");
            return;
        }
        self.render_widget_picker(ui);
        ui.set_panel(Panel::WidgetPicker);
    }

    pub(super) fn render_widget_picker(&self, ui: &AppWindow) {
        let choices = platform::widget_providers()
            .and_then(|json| serde_json::from_str::<Value>(&json).ok())
            .and_then(|value| value.as_array().cloned())
            .unwrap_or_default()
            .into_iter()
            .filter_map(|provider| {
                let preview_path = provider.get("preview_path")?.as_str()?;
                let preview = if preview_path.is_empty() {
                    Image::default()
                } else {
                    Image::load_from_path(Path::new(preview_path)).unwrap_or_default()
                };
                Some(WidgetChoice {
                    id: provider.get("id")?.as_str()?.into(),
                    label: provider.get("label")?.as_str()?.into(),
                    description: provider.get("description")?.as_str()?.into(),
                    has_preview: preview.size().width > 0,
                    preview,
                })
            })
            .collect();
        ui.set_widget_choices(model(choices));
    }

    pub(super) fn choose_widget(&mut self, ui: &AppWindow, provider: &str) {
        match platform::bind_widget(provider) {
            Some(-2) => {
                ui.set_panel(Panel::Closed);
                self.toast(ui, "Bitte die Widget-Freigabe bestätigen");
            }
            Some(app_widget_id) => self.place_bound_widget(ui, app_widget_id, provider),
            None => self.toast(ui, "Widget konnte nicht hinzugefügt werden"),
        }
    }

    fn place_bound_widget(&mut self, ui: &AppWindow, app_widget_id: i32, provider: &str) {
        let page = self.page;
        let label = platform::widget_label(provider).unwrap_or_else(|| "Widget".into());
        let saved = self.edit(ui, |layout| {
            layout.place_widget(page, 2, 2, app_widget_id, provider.to_string(), label)?;
            Ok(())
        });
        if saved {
            ui.set_panel(Panel::Closed);
            self.toast(ui, "Widget hinzugefügt");
        } else {
            platform::remove_android_widget(app_widget_id);
            self.toast(ui, "Auf dieser Seite ist nicht genug Platz");
        }
    }
    pub(super) fn remove_widget(&mut self, ui: &AppWindow, id: &str) {
        let Some(widget) = self
            .store
            .data
            .widgets
            .iter()
            .find(|widget| widget.id == id)
            .cloned()
        else {
            return;
        };
        platform::remove_android_widget(widget.app_widget_id);
        self.widget_rects.remove(id);
        self.unavailable_widgets.remove(&widget.app_widget_id);
        self.edit(ui, |layout| {
            layout.remove_widget(id);
            Ok(())
        });
    }

    pub(super) fn resize_widget(&mut self, ui: &AppWindow, id: &str, delta: i32) {
        let Some(widget) = self
            .store
            .data
            .widgets
            .iter()
            .find(|widget| widget.id == id)
        else {
            return;
        };
        let presets = [(2, 2), (4, 2), (4, 4), (2, 4)];
        let current = presets
            .iter()
            .position(|(x, y)| *x == widget.span_x && *y == widget.span_y)
            .unwrap_or(0);
        let next = (current as i32 + delta).rem_euclid(presets.len() as i32) as usize;
        let (span_x, span_y) = presets[next];
        if !self.edit(ui, |layout| layout.resize_widget(id, span_x, span_y)) {
            self.toast(ui, "Für diese Größe ist nicht genug Platz");
        }
    }

    pub(super) fn move_widget(&mut self, ui: &AppWindow, id: &str, cell: usize) {
        let page = cell / self.store.data.settings.page_size();
        if self.edit(ui, |layout| layout.move_widget(id, page, cell)) {
            self.page = page;
            self.render_home(ui);
        } else {
            self.toast(ui, "Das Widget passt hier nicht");
        }
    }

    pub(super) fn sync_widget_rect(&mut self, rect: WidgetRect) {
        let value = (
            rect.android_id,
            rect.x,
            rect.y,
            rect.width,
            rect.height,
            rect.visible,
        );
        // Geometrie-Callbacks feuern auch während Seiten-Animationen;
        // unveränderte Rects nicht erneut an den Android-Host synchronisieren.
        if self.widget_rects.get(rect.id.as_str()) == Some(&value) {
            return;
        }
        self.widget_rects.insert(rect.id.to_string(), value);
        self.resync_widgets();
    }

    pub(super) fn resync_widgets(&self) {
        let values: Vec<_> = self
            .widget_rects
            .iter()
            .map(|(id, (android_id, x, y, width, height, visible))| {
                json!({
                    "id": id,
                    "android_id": android_id,
                    "x": x,
                    "y": y,
                    "width": width,
                    "height": height,
                    "visible": visible,
                })
            })
            .collect();
        platform::sync_android_widgets(&Value::Array(values).to_string());
    }
    pub(super) fn handle_widget_event(&mut self, ui: &AppWindow) {
        let Some(event) = platform::take_widget_event() else {
            return;
        };
        let Ok(event) = serde_json::from_str::<Value>(&event) else {
            return;
        };
        match event
            .get("type")
            .and_then(Value::as_str)
            .unwrap_or_default()
        {
            "widget_unavailable" => {
                if let Some(id) = event.get("android_id").and_then(Value::as_i64) {
                    self.unavailable_widgets.insert(id as i32);
                    self.render_home(ui);
                }
            }
            "widget_bound" => {
                let id = event
                    .get("android_id")
                    .and_then(Value::as_i64)
                    .unwrap_or(-1);
                let provider = event
                    .get("provider")
                    .and_then(Value::as_str)
                    .unwrap_or_default();
                if id >= 0 && !provider.is_empty() {
                    self.place_bound_widget(ui, id as i32, provider);
                }
            }
            "widget_bind_cancelled" => self.toast(ui, "Widget-Freigabe abgebrochen"),
            _ => {}
        }
    }
}
