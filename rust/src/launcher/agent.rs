use super::Launcher;
use crate::catalog::{search_key, App};
use crate::layout::{Folder, COLORS};
use crate::{platform, AppWindow};
use serde::Deserialize;
use serde_json::{json, Value};
use std::collections::BTreeSet;

type AgentError = (&'static str, &'static str);
type AgentResult = Result<Value, AgentError>;

#[derive(Deserialize)]
struct AgentRequest {
    id: i64,
    command: Value,
}

#[derive(Deserialize)]
#[serde(tag = "command", rename_all = "snake_case", deny_unknown_fields)]
enum AgentCommand {
    State {
        page: Option<usize>,
    },
    Apps {
        query: String,
        offset: usize,
        limit: usize,
    },
    Go {
        page: usize,
    },
    Launch {
        app: String,
    },
    CreateFolder {
        name: String,
        page: Option<usize>,
        apps: Vec<String>,
    },
}

impl Launcher {
    pub(super) fn poll_agent(&mut self, ui: &AppWindow) {
        let Some(packet) = platform::take_agent_command() else {
            return;
        };
        let Ok(request) = serde_json::from_str::<AgentRequest>(&packet) else {
            log::error!("Ungültiger Agenten-Umschlag von Android");
            return;
        };
        let result = match serde_json::from_value(request.command) {
            Ok(command) => self.agent_command(ui, command),
            Err(_) => Err((
                "invalid_request",
                "Unbekanntes Kommando oder ungültige Argumente.",
            )),
        };
        let response = match result {
            Ok(data) => json!({ "ok": true, "data": data }),
            Err((code, message)) => json!({ "ok": false, "code": code, "message": message }),
        };
        platform::finish_agent_command(request.id, &response.to_string());
    }

    fn agent_command(&mut self, ui: &AppWindow, command: AgentCommand) -> AgentResult {
        match command {
            AgentCommand::State { page } => self.agent_state(page),
            AgentCommand::Apps {
                query,
                offset,
                limit,
            } => self.agent_apps(&query, offset, limit),
            AgentCommand::Go { page } => {
                self.require_classic()?;
                let page = self.agent_page(Some(page), self.store.data.page_count())?;
                self.select_page(ui, page);
                Ok(json!({ "page": page + 1 }))
            }
            AgentCommand::Launch { app } => {
                let key = self.resolve_agent_app(&app)?.key.clone();
                self.try_launch(ui, &key)
                    .map_err(|message| ("launch_failed", message))?;
                Ok(json!({ "key": key }))
            }
            AgentCommand::CreateFolder { name, page, apps } => {
                self.agent_create_folder(ui, &name, page, &apps)
            }
        }
    }

    fn require_classic(&self) -> Result<(), AgentError> {
        if self.store.data.settings.drawer_mode == 0 {
            Ok(())
        } else {
            Err((
                "classic_required",
                "Dieses Kommando benötigt den Klassisch-Modus.",
            ))
        }
    }

    fn agent_page(&self, page: Option<usize>, maximum: usize) -> Result<usize, AgentError> {
        let page = page.unwrap_or(self.page + 1);
        if (1..=maximum).contains(&page) {
            Ok(page - 1)
        } else {
            Err(("invalid_page", "Die angegebene Seite ist nicht verfügbar."))
        }
    }

    fn agent_state(&self, page: Option<usize>) -> AgentResult {
        let layout = &self.store.data;
        if self.store.read_failed {
            return Err((
                "layout_unavailable",
                "Das Layout konnte nicht gelesen werden.",
            ));
        }
        let page = self.agent_page(page, layout.page_count())?;
        let size = layout.settings.page_size();
        let mut items: Vec<_> = layout
            .home
            .iter()
            .filter_map(|item| {
                let cell = item.cell.filter(|cell| cell / size == page)?;
                let details = if item.is_folder() {
                    let folder = layout
                        .folders
                        .iter()
                        .find(|folder| folder.id == item.folder_id)?;
                    json!({ "kind": "folder", "folder": self.agent_folder_value(folder) })
                } else {
                    json!({ "kind": "app", "app": self.agent_link_value(&item.package_name)? })
                };
                Some((cell % size, details))
            })
            .collect();
        items.sort_by_key(|(slot, _)| *slot);
        let items: Vec<_> = items
            .into_iter()
            .map(|(slot, mut item)| {
                item["slot"] = json!(slot + 1);
                item
            })
            .collect();
        let dock: Vec<_> = layout
            .dock
            .iter()
            .map(|entry| entry.as_deref().and_then(|key| self.agent_link_value(key)))
            .collect();
        Ok(json!({
            "protocol": 1,
            "mode": if layout.settings.drawer_mode == 0 { "classic" } else { "drawer" },
            "current_page": self.page + 1,
            "page": page + 1,
            "page_count": layout.page_count(),
            "columns": layout.settings.columns,
            "rows": layout.settings.rows,
            "items": items,
            "dock": dock,
        }))
    }

    fn agent_link_value(&self, reference: &str) -> Option<Value> {
        if self.is_hidden(reference) {
            return None;
        }
        Some(self.app(reference).map_or_else(
            || json!({ "key": reference, "available": false }),
            agent_app_value,
        ))
    }

    fn agent_folder_value(&self, folder: &Folder) -> Value {
        let apps: Vec<_> = folder
            .apps
            .iter()
            .filter_map(|reference| self.agent_link_value(reference))
            .collect();
        json!({ "id": folder.id, "name": folder.name, "apps": apps })
    }

    fn agent_apps(&self, query: &str, offset: usize, limit: usize) -> AgentResult {
        if self.catalog_loaded.is_none() {
            return Err(("catalog_loading", "Die App-Liste wird noch geladen."));
        }
        if !(1..=100).contains(&limit) {
            return Err(("invalid_limit", "Das Limit muss zwischen 1 und 100 liegen."));
        }
        let query = search_key(query);
        let matches: Vec<_> = self
            .apps
            .iter()
            .filter(|app| {
                !self.store.data.hidden.contains(&app.group)
                    && query
                        .split_whitespace()
                        .all(|word| app.search.contains(word))
            })
            .collect();
        let apps: Vec<_> = matches
            .iter()
            .skip(offset)
            .take(limit)
            .map(|app| agent_app_value(app))
            .collect();
        let next_offset = offset + apps.len();
        Ok(json!({
            "apps": apps,
            "total": matches.len(),
            "next_offset": (next_offset < matches.len()).then_some(next_offset),
        }))
    }

    fn resolve_agent_app(&self, reference: &str) -> Result<&App, AgentError> {
        if self.catalog_loaded.is_none() {
            return Err(("catalog_loading", "Die App-Liste wird noch geladen."));
        }
        let reference = reference.trim();
        let visible = self
            .apps
            .iter()
            .filter(|app| !self.store.data.hidden.contains(&app.group));
        if let Some(app) = visible.clone().find(|app| app.key == reference) {
            return Ok(app);
        }
        let label = search_key(reference);
        let mut matches = visible.filter(|app| {
            app.entry.package_name.eq_ignore_ascii_case(reference)
                || search_key(&app.entry.label) == label
        });
        let app = matches.next().ok_or((
            "app_not_found",
            "Keine sichtbare App passt zu diesem Namen oder Schlüssel.",
        ))?;
        if matches.next().is_some() {
            return Err((
                "ambiguous_app",
                "Mehrere Apps passen. Verwende den genauen Schlüssel aus „apps“.",
            ));
        }
        Ok(app)
    }

    fn agent_create_folder(
        &mut self,
        ui: &AppWindow,
        name: &str,
        page: Option<usize>,
        apps: &[String],
    ) -> AgentResult {
        self.require_classic()?;
        let name = name.trim();
        if name.is_empty()
            || name.chars().count() > 80
            || name.chars().any(char::is_control)
            || apps.len() > 100
        {
            return Err((
                "invalid_folder",
                "Ordnername: 1–80 Zeichen; maximal 100 Apps.",
            ));
        }
        let layout = &self.store.data;
        let page = self.agent_page(page, layout.page_count() + 1)?;
        let keys: Vec<_> = apps
            .iter()
            .map(|app| self.resolve_agent_app(app).map(|app| app.key.clone()))
            .collect::<Result<_, _>>()?;
        if keys.iter().collect::<BTreeSet<_>>().len() != keys.len() {
            return Err(("duplicate_app", "Eine App wurde mehrfach angegeben."));
        }
        let size = layout.settings.page_size();
        let mut existing = layout.home.iter().filter_map(|item| {
            let cell = item.cell.filter(|cell| cell / size == page)?;
            let folder = layout
                .folders
                .iter()
                .find(|folder| folder.id == item.folder_id && folder.name == name)?;
            Some((cell, folder))
        });
        if let Some((cell, folder)) = existing.next() {
            if existing.next().is_none()
                && folder.apps.len() == keys.len()
                && folder
                    .apps
                    .iter()
                    .zip(&keys)
                    .all(|(stored, key)| self.same_app(stored, key))
            {
                return Ok(
                    json!({ "created": false, "page": page + 1, "slot": cell % size + 1,
                    "folder": self.agent_folder_value(folder) }),
                );
            }
            return Err((
                "folder_conflict",
                "Auf dieser Seite gibt es bereits einen Ordner mit diesem Namen.",
            ));
        }
        let cell = layout.free_cell(page);
        if cell / size != page {
            return Err((
                "page_full",
                "Auf der angegebenen Seite ist kein freies Feld.",
            ));
        }
        let id = self
            .store
            .edit(|layout| {
                Ok(layout.create_folder(cell, name.to_owned(), COLORS[0].to_owned(), keys))
            })
            .map_err(|message| ("layout_write_failed", message))?;
        self.render(ui);
        let folder = self
            .store
            .data
            .folders
            .iter()
            .find(|folder| folder.id == id)
            .ok_or((
                "layout_unavailable",
                "Der gespeicherte Ordner ist nicht verfügbar.",
            ))?;
        Ok(
            json!({ "created": true, "page": page + 1, "slot": cell % size + 1,
            "folder": self.agent_folder_value(folder) }),
        )
    }
}

fn agent_app_value(app: &App) -> Value {
    json!({ "key": app.key, "label": app.entry.label, "package": app.entry.package_name,
        "profile": app.entry.profile, "available": true })
}
