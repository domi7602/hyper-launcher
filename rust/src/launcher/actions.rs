use super::{AuthAction, Launcher, Selection};
use crate::catalog::{color_from_hex, search_key};
use crate::layout::{Category, Folder, HomeItem, COLORS, DOCK_SIZE};
use crate::{model, platform, AppWindow, ChoiceInfo, MenuAction, MenuEntry, Origin, Panel};

fn menu_entry(action: MenuAction, label: &str, danger: bool) -> MenuEntry {
    MenuEntry {
        action,
        label: label.into(),
        danger,
    }
}

impl Launcher {
    pub(super) fn app_menu(&mut self, ui: &AppWindow, key: &str, origin: Origin, slot: i32) {
        use MenuAction::*;
        let hidden = self.is_hidden(key);
        if hidden && !self.can_show_hidden(ui) {
            return;
        }
        let app = self.app(key);
        let mut menu = Vec::new();
        let layout = &self.store.data;
        let mut push = |action, label, danger| menu.push(menu_entry(action, label, danger));
        if let Some(app) = app {
            if hidden {
                if layout.settings.drawer_mode == 0 {
                    push(OpenApp, "App öffnen", false);
                }
                push(Unhide, "Wieder einblenden", false);
            } else {
                if self.store.data.settings.drawer_mode == 0 {
                    if !layout
                        .home
                        .iter()
                        .any(|item| !item.is_folder() && self.same_app(&item.package_name, key))
                    {
                        push(AddHome, "Zum Startbildschirm", false);
                    }
                    if !layout
                        .dock
                        .iter()
                        .flatten()
                        .any(|entry| self.same_app(entry, key))
                    {
                        push(Pin, "Ins Dock ablegen", false);
                    }
                    push(AddFolder, "In Ordner ablegen", false);
                }
                push(Categories, "Kategorien zuordnen", false);
                push(CustomizeIcon, "App-Icon ändern …", false);
                let component = format!("{}/{}", app.entry.package_name, app.entry.class_name);
                if self.appearance.custom_icons.contains_key(&app.key)
                    || self.appearance.custom_icons.contains_key(&component)
                    || self
                        .appearance
                        .custom_icons
                        .contains_key(&app.entry.package_name)
                {
                    push(ResetIcon, "Original-Icon wiederherstellen", false);
                }
                push(Hide, "App ausblenden …", false);
            }
            push(Details, "App-Info", false);
            if app.entry.profile.is_none() && !app.entry.system {
                push(Uninstall, "Deinstallieren …", true);
            }
        }
        let cell = match origin {
            Origin::Workspace => self.page * layout.settings.page_size() + slot.max(0) as usize,
            _ => slot.max(0) as usize,
        };
        match origin {
            Origin::Workspace => {
                if self.page > 0 {
                    push(PreviousPage, "Auf vorherige Seite", false);
                }
                push(NextPage, "Auf nächste Seite", false);
                push(RemoveHome, "Vom Startbildschirm entfernen", true);
            }
            Origin::Dock => push(Unpin, "Aus dem Dock entfernen", true),
            Origin::Folder => push(RemoveFromFolder, "Aus diesem Ordner entfernen", true),
            Origin::Drawer => {}
        }
        if menu.is_empty() {
            return;
        }
        ui.set_panel_title(app.map_or(key, |app| app.entry.label.as_str()).into());
        ui.set_menu_entries(model(menu));
        self.selection = Some(Selection::App {
            key: key.to_string(),
            origin,
            cell,
        });
        self.open_panel(ui, Panel::Actions);
    }

    pub(super) fn folder_menu(&mut self, ui: &AppWindow, id: &str) {
        use MenuAction::*;
        let layout = &self.store.data;
        let Some(folder) = layout.folders.iter().find(|folder| folder.id == id) else {
            return;
        };
        let mut menu = vec![menu_entry(EditFolder, "Name und Farbe ändern", false)];
        if let Some(cell) = layout
            .home
            .iter()
            .find(|item| item.folder_id == id)
            .and_then(|item| item.cell)
        {
            if cell >= layout.settings.page_size() {
                menu.push(menu_entry(PreviousPage, "Auf vorherige Seite", false));
            }
            menu.push(menu_entry(NextPage, "Auf nächste Seite", false));
        }
        menu.push(menu_entry(DeleteFolder, "Ordner löschen …", true));
        ui.set_panel_title(folder.name.as_str().into());
        ui.set_menu_entries(model(menu));
        self.selection = Some(Selection::Folder(id.to_string()));
        self.open_panel(ui, Panel::Actions);
    }

    pub(super) fn home_menu(&mut self, ui: &AppWindow) {
        ui.set_panel_title("Startbildschirm".into());
        ui.set_menu_entries(model(vec![
            menu_entry(MenuAction::AddApp, "App hinzufügen", false),
            menu_entry(MenuAction::AddWidget, "Widget hinzufügen", false),
            menu_entry(
                MenuAction::EditHome,
                if ui.get_editing_home() {
                    "Bearbeitung beenden"
                } else {
                    "Startbildschirm bearbeiten"
                },
                false,
            ),
            menu_entry(MenuAction::NewFolder, "Neuer Ordner", false),
            menu_entry(MenuAction::HomeSettings, "Einstellungen", false),
        ]));
        self.selection = None;
        self.open_panel(ui, Panel::Actions);
    }

    pub(super) fn menu_action(&mut self, ui: &AppWindow, action: MenuAction) {
        match action {
            MenuAction::AddApp => {
                self.open_app_picker(ui, None);
                return;
            }
            MenuAction::HomeSettings => {
                self.selection = None;
                ui.set_panel(Panel::Settings);
                return;
            }
            MenuAction::AddWidget => {
                self.open_widget_picker(ui);
                return;
            }
            MenuAction::EditHome => {
                ui.set_editing_home(!ui.get_editing_home());
                ui.set_panel(Panel::Closed);
                return;
            }
            MenuAction::NewFolder => {
                self.edit_folder(ui, "");
                return;
            }
            _ => {}
        }
        match self.selection.clone() {
            Some(Selection::App { key, origin, cell }) => {
                self.app_action(ui, action, &key, origin, cell);
            }
            Some(Selection::Folder(id)) => match action {
                MenuAction::EditFolder => self.edit_folder(ui, &id),
                MenuAction::DeleteFolder => ui.set_panel(Panel::DeleteFolder),
                MenuAction::PreviousPage | MenuAction::NextPage => {
                    let cell = self
                        .store
                        .data
                        .home
                        .iter()
                        .find(|item| item.folder_id == id)
                        .and_then(|item| item.cell);
                    if let Some(cell) = cell {
                        self.move_to_page(ui, cell, action);
                    }
                }
                _ => {}
            },
            None => {}
        }
    }

    fn app_action(
        &mut self,
        ui: &AppWindow,
        action: MenuAction,
        key: &str,
        origin: Origin,
        cell: usize,
    ) {
        use MenuAction::*;
        if self.is_hidden(key) && !self.can_show_hidden(ui) {
            return;
        }
        let changed = match action {
            OpenApp => {
                self.launch(ui, key);
                return;
            }
            AddHome => self.add_home_app(ui, key),
            RemoveHome if origin == Origin::Workspace => self.edit(ui, |layout| {
                layout.home.retain(|item| item.cell != Some(cell));
                Ok(())
            }),
            Pin => self.edit(ui, |layout| {
                let Some(slot) = layout.dock.iter_mut().find(|slot| slot.is_none()) else {
                    return Err("Das Dock ist voll");
                };
                *slot = Some(key.to_string());
                Ok(())
            }),
            Unpin if origin == Origin::Dock => self.edit(ui, |layout| {
                if let Some(slot) = layout.dock.get_mut(cell) {
                    *slot = None;
                }
                Ok(())
            }),
            AddFolder => {
                self.folder_picker(ui, key);
                return;
            }
            RemoveFromFolder if origin == Origin::Folder => {
                let id = self.folder.clone().unwrap_or_default();
                let references = self
                    .store
                    .data
                    .folders
                    .iter()
                    .find(|folder| folder.id == id)
                    .map(|folder| {
                        folder
                            .apps
                            .iter()
                            .filter(|reference| !self.same_app(reference, key))
                            .cloned()
                            .collect()
                    });
                self.edit(ui, |layout| {
                    let Some(folder) = layout.folders.iter_mut().find(|folder| folder.id == id)
                    else {
                        return Err("Der Ordner ist nicht mehr vorhanden");
                    };
                    folder.apps = references.unwrap_or_default();
                    Ok(())
                })
            }
            CustomizeIcon => {
                self.open_icon_editor(ui, key);
                return;
            }
            ResetIcon => {
                self.reset_custom_icon(ui, key);
                return;
            }
            Categories => {
                self.category_choices(ui, Some(key));
                ui.set_panel(Panel::CategoryPicker);
                return;
            }
            Hide => {
                if let Some(app) = self.app(key) {
                    self.request_auth(ui, AuthAction::Hide(app.group.clone()));
                }
                return;
            }
            Unhide => {
                let Some(group) = self.app(key).map(|app| app.group.clone()) else {
                    return;
                };
                self.edit(ui, |layout| {
                    layout.hidden.remove(&group);
                    Ok(())
                })
            }
            Details | Uninstall => {
                let Some(app) = self.app(key) else { return };
                let entry = &app.entry;
                let opened = if action == Details {
                    platform::app_details(&entry.package_name, &entry.class_name, entry.profile)
                } else {
                    entry.profile.is_none() && platform::uninstall(&entry.package_name)
                };
                if !opened {
                    self.toast(ui, "Android-Aktion nicht verfügbar");
                }
                opened
            }
            PreviousPage | NextPage if origin == Origin::Workspace => {
                self.move_to_page(ui, cell, action);
                return;
            }
            _ => false,
        };
        if changed {
            self.close_actions(ui);
        }
    }

    fn add_home_app(&mut self, ui: &AppWindow, key: &str) -> bool {
        let page = self.page;
        let layout = &self.store.data;
        self.page = layout.free_cell(page) / layout.settings.page_size();
        let saved = self.edit(ui, |layout| {
            layout.place(HomeItem::app(key.to_string()), page);
            Ok(())
        });
        if !saved {
            self.page = page;
        } else if self.page != page {
            self.toast(ui, &format!("Seite war voll – auf Seite {} abgelegt", self.page + 1));
        }
        saved
    }

    fn already_linked(&self, key: &str) -> bool {
        let layout = &self.store.data;
        if self.picker_dock_slot.is_some() {
            layout
                .dock
                .iter()
                .flatten()
                .any(|entry| self.same_app(entry, key))
        } else {
            layout
                .home
                .iter()
                .any(|item| !item.is_folder() && self.same_app(&item.package_name, key))
        }
    }

    pub(super) fn open_app_picker(&mut self, ui: &AppWindow, dock_slot: Option<usize>) {
        if self.store.data.settings.drawer_mode != 0 {
            return;
        }
        if dock_slot.is_some_and(|slot| self.store.data.dock.get(slot).is_none_or(Option::is_some))
        {
            self.toast(ui, "Der Dock-Platz ist belegt");
            return;
        }
        self.selection = None;
        self.picker_dock_slot = dock_slot;
        ui.set_panel_title(
            if dock_slot.is_some() {
                "App zum Dock hinzufügen"
            } else {
                "App verknüpfen"
            }
            .into(),
        );
        ui.set_picker_query("".into());
        ui.set_panel(Panel::AppPicker);
        self.render_app_picker(ui);
    }

    pub(super) fn render_app_picker(&self, ui: &AppWindow) {
        let hidden = match ui.get_panel() {
            Panel::AppPicker => false,
            Panel::HiddenApps if self.can_show_hidden(ui) => true,
            _ => return,
        };
        let query = search_key(ui.get_picker_query().as_str());
        let apps: Vec<_> = self
            .apps
            .iter()
            .filter(|app| {
                self.store.data.hidden.contains(&app.group) == hidden
                    && (hidden || !self.already_linked(&app.key))
                    && query
                        .split_whitespace()
                        .all(|word| app.search.contains(word))
            })
            .map(|app| ChoiceInfo {
                id: app.key.as_str().into(),
                label: if app.entry.profile.is_some() {
                    format!("{} · Arbeit", app.entry.label).into()
                } else {
                    app.entry.label.as_str().into()
                },
                selected: false,
            })
            .collect();
        ui.set_picker_apps(model(apps));
        ui.set_picker_empty_text(
            if ui.get_drawer_loading() {
                "Apps werden geladen …"
            } else if !query.is_empty() {
                "Keine Apps gefunden"
            } else if hidden {
                "Keine versteckten Apps"
            } else {
                "Keine weiteren Apps zum Verknüpfen"
            }
            .into(),
        );
    }

    pub(super) fn choose_app(&mut self, ui: &AppWindow, key: &str) {
        match ui.get_panel() {
            Panel::HiddenApps if self.can_show_hidden(ui) && self.is_hidden(key) => {
                platform::dismiss_keyboard();
                self.app_menu(ui, key, Origin::Drawer, -1);
                return;
            }
            Panel::AppPicker if !self.is_hidden(key) && !self.already_linked(key) => {}
            _ => return,
        }
        if self.app(key).is_none() {
            self.toast(ui, "App ist derzeit nicht verfügbar");
            return;
        }
        let saved = if let Some(slot) = self.picker_dock_slot {
            self.edit(ui, |layout| {
                let entry = &mut layout.dock[slot];
                if entry.is_some() {
                    return Err("Der Dock-Platz ist belegt");
                }
                *entry = Some(key.to_string());
                Ok(())
            })
        } else {
            self.add_home_app(ui, key)
        };
        if saved {
            self.close_panel(ui);
        }
    }

    fn move_to_page(&mut self, ui: &AppWindow, cell: usize, action: MenuAction) {
        let size = self.store.data.settings.page_size();
        let page = cell / size;
        let target = if action == MenuAction::NextPage {
            page + 1
        } else {
            page.saturating_sub(1)
        };
        let destination = self.store.data.free_cell(target);
        if destination / size != target {
            self.toast(ui, "Die Zielseite ist voll");
        } else if self.edit(ui, |layout| layout.move_cell(cell, destination)) {
            self.page = target;
            self.render_home(ui);
            self.close_actions(ui);
            self.folder = None;
            self.render_folder(ui);
        }
    }

    pub(super) fn move_cell(
        &mut self,
        ui: &AppWindow,
        from_origin: Origin,
        from: usize,
        to_origin: Origin,
        to: usize,
        group: bool,
    ) {
        let size = self.store.data.settings.page_size();
        let count = self.store.data.page_count();
        let valid = |origin, slot, pages| match origin {
            Origin::Workspace => slot / size < pages && slot < i32::MAX as usize,
            Origin::Dock => slot < DOCK_SIZE,
            _ => false,
        };
        if !valid(from_origin, from, count)
            || !valid(to_origin, to, count + 1)
            || (from_origin == to_origin && from == to)
        {
            return;
        }
        let previous_page = self.page;
        if to_origin == Origin::Workspace {
            self.page = to / size;
        }
        if group && to_origin == Origin::Workspace {
            let target = self.store.data.home.iter().position(|item| {
                item.cell == Some(to) && (item.is_folder() || !self.is_hidden(&item.package_name))
            });
            if let Some(target) = target {
                if !self.group_app(ui, from_origin, from, target) {
                    self.page = previous_page;
                }
                return;
            }
        }
        let moved = self.edit(ui, |layout| match (from_origin, to_origin) {
            (Origin::Workspace, Origin::Workspace) => layout.move_cell(from, to),
            (Origin::Dock, Origin::Dock) => {
                layout.dock.swap(from, to);
                Ok(())
            }
            (Origin::Workspace, Origin::Dock) => {
                let Some(index) = layout.home.iter().position(|item| item.cell == Some(from))
                else {
                    return Err("Der Startbildschirm-Eintrag ist nicht mehr vorhanden");
                };
                let item = &layout.home[index];
                if item.is_folder() {
                    return Err("Im Dock sind nur Apps möglich");
                }
                let key = item.package_name.clone();
                if layout
                    .dock
                    .iter()
                    .enumerate()
                    .any(|(slot, entry)| slot != to && entry.as_ref() == Some(&key))
                {
                    return Err("Die App ist bereits im Dock");
                }
                if let Some(previous) = layout.dock[to].replace(key) {
                    let mut replacement = HomeItem::app(previous);
                    replacement.cell = Some(from);
                    layout.home[index] = replacement;
                } else {
                    layout.home.remove(index);
                }
                Ok(())
            }
            (Origin::Dock, Origin::Workspace) => {
                let key = layout.dock[from]
                    .take()
                    .ok_or("Das Dock-Symbol ist nicht mehr vorhanden")?;
                if let Some(item) = layout.home.iter_mut().find(|item| item.cell == Some(to)) {
                    if item.is_folder() {
                        return Err("Ordner können nicht mit Dock-Symbolen getauscht werden");
                    }
                    layout.dock[from] = Some(std::mem::replace(&mut item.package_name, key));
                } else {
                    let mut item = HomeItem::app(key);
                    item.cell = Some(to);
                    layout.home.push(item);
                }
                Ok(())
            }
            _ => Ok(()),
        });
        if !moved {
            self.page = previous_page;
        }
    }

    fn group_app(&mut self, ui: &AppWindow, origin: Origin, from: usize, target: usize) -> bool {
        let layout = &self.store.data;
        let source = match origin {
            Origin::Workspace => layout
                .home
                .iter()
                .enumerate()
                .find(|(_, item)| item.cell == Some(from) && !item.is_folder())
                .map(|(index, item)| (Some(index), &item.package_name)),
            Origin::Dock => layout.dock[from].as_ref().map(|key| (None, key)),
            _ => None,
        };
        let Some((source_index, key)) = source else {
            return false;
        };
        let key = self.app(key).map_or(key.as_str(), |app| app.key.as_str());
        let item = &layout.home[target];
        let folder_index = if item.is_folder() {
            let Some(index) = layout
                .folders
                .iter()
                .position(|folder| folder.id == item.folder_id)
            else {
                self.toast(ui, "Der Ordner ist nicht mehr vorhanden");
                return false;
            };
            if layout.folders[index]
                .apps
                .iter()
                .any(|entry| self.same_app(entry, key))
            {
                self.toast(ui, "Die App ist bereits im Ordner");
                return false;
            }
            Some(index)
        } else {
            if self.same_app(&item.package_name, key) {
                self.toast(ui, "Ziehe zwei verschiedene Apps zusammen");
                return false;
            }
            None
        };

        let key = key.to_owned();
        if !self.edit(ui, |layout| {
            if let Some(index) = folder_index {
                layout.folders[index].apps.push(key);
            } else {
                let id = layout.new_folder_id();
                let item = &mut layout.home[target];
                let first_app = std::mem::take(&mut item.package_name);
                let mut folder_tile = HomeItem::folder(id.clone());
                folder_tile.cell = item.cell;
                *item = folder_tile;
                layout.folders.push(Folder {
                    id,
                    name: "Ordner".into(),
                    color: COLORS[0].into(),
                    apps: vec![first_app, key],
                });
            }
            if let Some(index) = source_index {
                layout.home.remove(index);
            } else {
                layout.dock[from] = None;
            }
            Ok(())
        }) {
            return false;
        }
        self.toast(
            ui,
            if folder_index.is_some() {
                "App zum Ordner hinzugefügt"
            } else {
                "Ordner erstellt"
            },
        );
        true
    }

    fn folder_picker(&mut self, ui: &AppWindow, key: &str) {
        ui.set_choices(model(
            self.store
                .data
                .folders
                .iter()
                .map(|folder| ChoiceInfo {
                    id: folder.id.as_str().into(),
                    label: folder.name.as_str().into(),
                    selected: folder
                        .apps
                        .iter()
                        .any(|reference| self.same_app(reference, key)),
                })
                .collect(),
        ));
        ui.set_panel(Panel::FolderPicker);
    }

    pub(super) fn choose_folder(&mut self, ui: &AppWindow, id: &str) {
        let Some(Selection::App { key, .. }) = self.selection.clone() else {
            return;
        };
        if self.is_hidden(&key) {
            return;
        }
        if self.edit(ui, |layout| {
            let folder = layout
                .folders
                .iter_mut()
                .find(|folder| folder.id == id)
                .ok_or("Der Ordner ist nicht mehr vorhanden")?;
            if !folder.apps.contains(&key) {
                folder.apps.push(key);
            }
            Ok(())
        }) {
            self.close_actions(ui);
            self.toast(ui, "App zum Ordner hinzugefügt");
        }
    }

    pub(super) fn edit_folder(&mut self, ui: &AppWindow, id: &str) {
        self.editor_return = ui.get_panel();
        self.editor_id = id.to_string();
        let folder = self
            .store
            .data
            .folders
            .iter()
            .find(|folder| folder.id == id);
        ui.set_panel_title(
            if folder.is_some() {
                "Ordner bearbeiten"
            } else {
                "Neuer Ordner"
            }
            .into(),
        );
        ui.set_editor_name(folder.map_or("", |folder| folder.name.as_str()).into());
        ui.set_editor_color(color_from_hex(
            folder.map_or(COLORS[0], |folder| folder.color.as_str()),
        ));
        ui.set_panel(Panel::FolderEditor);
    }

    pub(super) fn save_folder(&mut self, ui: &AppWindow) {
        let name = ui.get_editor_name().trim().to_string();
        if name.is_empty() {
            self.toast(ui, "Bitte einen Ordnernamen eingeben");
            return;
        }
        let id = self.editor_id.clone();
        let color = ui.get_editor_color().to_argb_u8();
        let color = format!("#{:02X}{:02X}{:02X}", color.red, color.green, color.blue);
        let apps = match &self.selection {
            Some(Selection::App { key, .. })
                if self.editor_return == Panel::FolderPicker && !self.is_hidden(key) =>
            {
                vec![key.clone()]
            }
            _ => Vec::new(),
        };
        let page = self.page;
        if self.edit(ui, |layout| {
            if id.is_empty() {
                layout.create_folder(layout.free_cell(page), name, color, apps);
            } else {
                let folder = layout
                    .folders
                    .iter_mut()
                    .find(|folder| folder.id == id)
                    .ok_or("Der Ordner ist nicht mehr vorhanden")?;
                folder.name = name;
                folder.color = color;
            }
            Ok(())
        }) {
            platform::dismiss_keyboard();
            self.close_actions(ui);
        }
    }

    pub(super) fn extract_from_folder(&mut self, ui: &AppWindow, key: &str) {
        let Some(folder_id) = self.folder.clone() else {
            return;
        };
        let page = self.page;
        let mut placed_cell = None;
        let saved = self.edit(ui, |layout| {
            let Some(folder) = layout
                .folders
                .iter_mut()
                .find(|folder| folder.id == folder_id)
            else {
                return Err("Der Ordner ist nicht mehr vorhanden");
            };
            folder.apps.retain(|reference| reference != key);
            if !layout
                .home
                .iter()
                .any(|item| !item.is_folder() && item.package_name == key)
            {
                placed_cell = Some(layout.place(HomeItem::app(key.to_string()), page));
            }
            Ok(())
        });
        if saved {
            if let Some(cell) = placed_cell {
                self.page = cell / self.store.data.settings.page_size();
            }
            self.folder = None;
            self.selection = None;
            self.render_folder(ui);
            self.render_home(ui);
            if placed_cell.is_some_and(|cell| cell / self.store.data.settings.page_size() != page) {
                self.toast(
                    ui,
                    &format!(
                        "Seite war voll – auf Seite {} abgelegt",
                        self.page + 1
                    ),
                );
            } else {
                self.toast(ui, "App auf den Startbildschirm verschoben");
            }
        }
    }

    pub(super) fn delete_folder(&mut self, ui: &AppWindow) {
        let Some(Selection::Folder(id)) = self.selection.clone() else {
            return;
        };
        if self.edit(ui, |layout| {
            layout.folders.retain(|folder| folder.id != id);
            layout.home.retain(|item| item.folder_id != id);
            Ok(())
        }) {
            if self.folder.as_deref() == Some(id.as_str()) {
                self.folder = None;
            }
            self.close_actions(ui);
            self.render_folder(ui);
        }
    }

    pub(super) fn show_categories(&mut self, ui: &AppWindow) {
        self.selection = None;
        self.category_choices(ui, None);
        self.open_panel(ui, Panel::CategoryManager);
    }

    fn category_choices(&self, ui: &AppWindow, key: Option<&str>) {
        ui.set_choices(model(
            self.store
                .data
                .categories
                .iter()
                .map(|category| ChoiceInfo {
                    id: category.id.as_str().into(),
                    label: category.name.as_str().into(),
                    selected: key.is_some_and(|key| category.apps.contains(key)),
                })
                .collect(),
        ));
    }

    pub(super) fn edit_category(&mut self, ui: &AppWindow, id: &str) {
        self.editor_return = ui.get_panel();
        self.editor_id = id.to_string();
        let category = self
            .store
            .data
            .categories
            .iter()
            .find(|category| category.id == id);
        ui.set_panel_title(
            if category.is_some() {
                "Kategorie bearbeiten"
            } else {
                "Neue Kategorie"
            }
            .into(),
        );
        ui.set_editor_name(
            category
                .map_or("", |category| category.name.as_str())
                .into(),
        );
        ui.set_editing_existing(category.is_some());
        ui.set_panel(Panel::CategoryEditor);
    }

    pub(super) fn save_category(&mut self, ui: &AppWindow) {
        let name = ui.get_editor_name().trim().to_string();
        if name.is_empty() {
            self.toast(ui, "Bitte einen Kategorienamen eingeben");
            return;
        }
        let id = self.editor_id.clone();
        let key = match &self.selection {
            Some(Selection::App { key, .. })
                if self.editor_return == Panel::CategoryPicker && !self.is_hidden(key) =>
            {
                Some(key.clone())
            }
            _ => None,
        };
        if self.edit(ui, |layout| {
            if layout.categories.iter().any(|category| {
                category.id != id && category.name.to_lowercase() == name.to_lowercase()
            }) {
                return Err("Diese Kategorie gibt es bereits");
            }
            if id.is_empty() {
                layout.categories.push(Category {
                    id: layout.new_category_id(),
                    name,
                    apps: key.iter().cloned().collect(),
                });
            } else {
                let category = layout
                    .categories
                    .iter_mut()
                    .find(|category| category.id == id)
                    .ok_or("Die Kategorie ist nicht mehr vorhanden")?;
                category.name = name;
            }
            Ok(())
        }) {
            platform::dismiss_keyboard();
            self.category_choices(ui, key.as_deref());
            ui.set_panel(self.editor_return);
        }
    }

    pub(super) fn toggle_category(&mut self, ui: &AppWindow, id: &str) {
        let Some(Selection::App { key, .. }) = self.selection.clone() else {
            return;
        };
        if self.is_hidden(&key) {
            return;
        }
        if self.edit(ui, |layout| {
            let category = layout
                .categories
                .iter_mut()
                .find(|category| category.id == id)
                .ok_or("Die Kategorie ist nicht mehr vorhanden")?;
            if !category.apps.remove(&key) {
                category.apps.insert(key.clone());
            }
            Ok(())
        }) {
            self.category_choices(ui, Some(&key));
        }
    }

    pub(super) fn delete_category(&mut self, ui: &AppWindow) {
        let id = self.editor_id.clone();
        if self.edit(ui, |layout| {
            layout.categories.retain(|category| category.id != id);
            Ok(())
        }) {
            self.show_categories(ui);
        }
    }

    pub(super) fn open_panel(&self, ui: &AppWindow, panel: Panel) {
        if ui.get_search_focused() {
            ui.invoke_blur_search();
            platform::dismiss_keyboard();
        }
        ui.set_panel(panel);
    }

    fn close_actions(&mut self, ui: &AppWindow) {
        self.selection = None;
        if self.store.data.settings.drawer_mode == 0 && self.can_show_hidden(ui) {
            ui.set_panel_title("Versteckte Apps".into());
            ui.set_panel(Panel::HiddenApps);
            self.render_app_picker(ui);
        } else {
            ui.set_panel(Panel::Closed);
        }
    }

    pub(super) fn close_panel(&mut self, ui: &AppWindow) {
        match ui.get_panel() {
            Panel::AppPicker | Panel::HiddenApps => {
                platform::dismiss_keyboard();
                if ui.get_panel() == Panel::HiddenApps {
                    self.close_drawer(ui);
                }
                ui.set_picker_query("".into());
                ui.set_picker_apps(model(Vec::new()));
                self.close_actions(ui);
            }
            Panel::DeleteFolder | Panel::FolderPicker | Panel::CategoryPicker => {
                ui.set_panel(Panel::Actions)
            }
            Panel::DeleteCategory => ui.set_panel(Panel::CategoryEditor),
            Panel::FolderEditor | Panel::CategoryEditor => {
                platform::dismiss_keyboard();
                ui.set_panel(self.editor_return);
            }
            _ => self.close_actions(ui),
        }
    }
}
