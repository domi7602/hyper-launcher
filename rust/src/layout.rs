use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, BTreeSet};
use std::fs::{self, File};
use std::io::{self, Write};
use std::path::{Path, PathBuf};

pub const DOCK_SIZE: usize = 5;
// Gedämpfte Ordnerpalette: Blau, Grün, Violett, Ocker, Lehmrot, Himmelblau.
// Gleiche Reihenfolge wie die Farbauswahl im Ordner-Editor (app.slint).
pub const COLORS: [&str; 6] = [
    "#5B7FA6", "#6FA287", "#8E7CC3", "#C29A4B", "#C46A72", "#6399B4",
];

const LEGACY_COLORS: [&str; 6] = [
    "#3B82F6", "#22C55E", "#F59E0B", "#EF4444", "#A855F7", "#14B8A6",
];

// Frühere knallige Palette; wird vor LEGACY_COLORS geprüft, weil sich
// "#F59E0B" in beiden Listen mit unterschiedlicher Bedeutung findet.
const PREVIOUS_COLORS: [&str; 6] = [
    "#4F8BFF", "#34D399", "#A78BFA", "#F59E0B", "#FB7185", "#38BDF8",
];

fn migrate_folder_color(color: &str) -> String {
    let trimmed = color.trim();
    if let Some(index) = PREVIOUS_COLORS
        .iter()
        .position(|previous| previous.eq_ignore_ascii_case(trimmed))
    {
        return COLORS[index].to_string();
    }
    LEGACY_COLORS
        .iter()
        .position(|legacy| legacy.eq_ignore_ascii_case(trimmed))
        .map_or_else(|| color.to_string(), |index| COLORS[index].to_string())
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct Folder {
    pub id: String,
    pub name: String,
    pub color: String,
    pub apps: Vec<String>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct Category {
    pub id: String,
    pub name: String,
    pub apps: BTreeSet<String>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct HomeItem {
    kind: i32,
    pub package_name: String,
    pub folder_id: String,
    #[serde(default)]
    pub cell: Option<usize>,
}

impl HomeItem {
    pub fn app(key: String) -> Self {
        Self {
            kind: 0,
            package_name: key,
            folder_id: String::new(),
            cell: None,
        }
    }

    pub fn folder(id: String) -> Self {
        Self {
            kind: 1,
            package_name: String::new(),
            folder_id: id,
            cell: None,
        }
    }

    pub fn is_folder(&self) -> bool {
        self.kind == 1
    }
}

#[derive(Clone, Copy, Debug, Serialize, Deserialize)]
#[serde(default)]
pub struct Settings {
    pub columns: i32,
    pub rows: i32,
    pub icon_size: i32,
    pub drawer_mode: i32,
    pub drawer_tone: i32,
    pub drawer_opacity: i32,
    pub automatic_categories: bool,
    pub badges: bool,
}

impl Default for Settings {
    fn default() -> Self {
        Self {
            columns: 5,
            rows: 5,
            icon_size: 52,
            drawer_mode: 1,
            drawer_tone: 0,
            drawer_opacity: 100,
            automatic_categories: true,
            badges: false,
        }
    }
}

impl Settings {
    pub fn validated(self) -> Self {
        Self {
            columns: self.columns.clamp(4, 6),
            rows: self.rows.clamp(4, 6),
            icon_size: self.icon_size.clamp(36, 60),
            drawer_mode: self.drawer_mode.clamp(0, 1),
            drawer_tone: self.drawer_tone.clamp(0, 3),
            drawer_opacity: self.drawer_opacity.clamp(0, 100),
            ..self
        }
    }

    pub fn page_size(self) -> usize {
        (self.columns * self.rows) as usize
    }
}

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct WidgetPlacement {
    pub id: String,
    pub app_widget_id: i32,
    pub provider: String,
    pub label: String,
    pub cell: usize,
    pub span_x: usize,
    pub span_y: usize,
}

impl WidgetPlacement {
    pub fn cells(&self, columns: usize) -> impl Iterator<Item = usize> + '_ {
        let columns = columns.max(1);
        (0..self.span_y).flat_map(move |row| {
            (0..self.span_x).map(move |column| self.cell + row * columns + column)
        })
    }
}

#[derive(Clone, Copy, Debug, Default, Serialize, Deserialize)]
pub struct Usage {
    pub launches: u32,
    pub last_launch: u64,
}

pub const DEFAULT_ACCENT: &str = "#4F8BFF";

pub(crate) fn sanitize_hex(value: &str, fallback: &str) -> String {
    let trimmed = value.trim();
    if trimmed.len() == 7
        && trimmed.starts_with('#')
        && trimmed[1..].bytes().all(|b| b.is_ascii_hexdigit())
    {
        trimmed.to_ascii_uppercase()
    } else {
        fallback.to_string()
    }
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct ThemeColors {
    pub accent: String,
}

impl Default for ThemeColors {
    fn default() -> Self {
        Self {
            accent: DEFAULT_ACCENT.to_string(),
        }
    }
}

impl ThemeColors {
    pub fn normalized(&self) -> Self {
        Self {
            accent: sanitize_hex(&self.accent, DEFAULT_ACCENT),
        }
    }

    pub fn load(path: &Path) -> io::Result<Self> {
        match fs::read(path) {
            Ok(bytes) => Ok(serde_json::from_slice::<Self>(&bytes)?.normalized()),
            Err(error) if error.kind() == io::ErrorKind::NotFound => Ok(Self::default()),
            Err(error) => Err(error),
        }
    }

    pub fn save(&self, path: &Path) -> io::Result<()> {
        write_json(path, &self.normalized())
    }
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(default)]
pub struct Layout {
    pub home: Vec<HomeItem>,
    pub folders: Vec<Folder>,
    pub dock: [Option<String>; DOCK_SIZE],
    pub categories: Vec<Category>,
    pub widgets: Vec<WidgetPlacement>,
    pub hidden: BTreeSet<String>,
    pub usage: BTreeMap<String, Usage>,
    pub settings: Settings,
}

impl Default for Layout {
    fn default() -> Self {
        Self {
            home: Vec::new(),
            folders: Vec::new(),
            dock: Default::default(),
            categories: Vec::new(),
            widgets: Vec::new(),
            hidden: BTreeSet::new(),
            usage: BTreeMap::new(),
            settings: Settings::default(),
        }
    }
}

impl Layout {
    /// Einmalige Aufräumaktion der früheren Demo (nur leere Standardordner).
    pub(crate) fn clear_demo_layout(&mut self) {
        if self.home.iter().all(HomeItem::is_folder)
            && self.folders.iter().all(|folder| folder.apps.is_empty())
            && self.dock.iter().all(Option::is_none)
        {
            self.home.clear();
            self.folders.clear();
        }
    }

    pub(crate) fn normalize(&mut self) {
        for folder in &mut self.folders {
            folder.color = migrate_folder_color(&folder.color);
        }
        // Die frühere Demo-Aufräumaktion läuft nur einmalig beim Öffnen
        // des Stores (siehe LayoutStore::open), nicht bei jedem Laden:
        // Ein später selbst angelegter leerer Ordner darf nicht verschwinden.
        // Alte Layouts enthalten nur eine Reihenfolge. Bereits gespeicherte
        // freie Plätze und Seiten bleiben bei der Umstellung erhalten.
        let mut occupied = BTreeSet::new();
        for item in &mut self.home {
            item.cell = item
                .cell
                .filter(|cell| *cell < i32::MAX as usize && occupied.insert(*cell));
        }
        let mut next = 0;
        for item in self.home.iter_mut().filter(|item| item.cell.is_none()) {
            while occupied.contains(&next) {
                next += 1;
            }
            item.cell = Some(next);
            next += 1;
        }
        self.settings = self.settings.validated();
        let columns = self.settings.columns.max(1) as usize;
        let rows = self.settings.rows.max(1) as usize;
        let home_occupied: BTreeSet<_> = self.home.iter().filter_map(|item| item.cell).collect();
        let mut widget_occupied = BTreeSet::new();
        let mut widget_ids = BTreeSet::new();
        self.widgets.retain_mut(|widget| {
            widget.span_x = widget.span_x.clamp(1, columns);
            widget.span_y = widget.span_y.clamp(1, rows);
            if widget.id.is_empty() || !widget_ids.insert(widget.id.clone()) {
                return false;
            }
            let column = widget.cell % columns;
            let row = (widget.cell / columns) % rows;
            widget.span_x = widget.span_x.min(columns - column);
            widget.span_y = widget.span_y.min(rows - row);
            let cells: BTreeSet<_> = widget.cells(columns).collect();
            if cells
                .iter()
                .any(|cell| home_occupied.contains(cell) || widget_occupied.contains(cell))
            {
                return false;
            }
            widget_occupied.extend(cells);
            true
        });
    }

    pub fn page_count(&self) -> usize {
        let size = self.settings.page_size();
        let home_last = self.home.iter().filter_map(|item| item.cell).max();
        let widget_last = self
            .widgets
            .iter()
            .map(|widget| {
                widget.cell
                    + widget.span_y.saturating_sub(1) * self.settings.columns.max(1) as usize
                    + widget.span_x.saturating_sub(1)
            })
            .max();
        home_last
            .into_iter()
            .chain(widget_last)
            .max()
            .map_or(1, |cell| cell / size + 1)
    }

    pub fn occupied_cells(&self) -> BTreeSet<usize> {
        let columns = self.settings.columns.max(1) as usize;
        let mut occupied: BTreeSet<_> = self.home.iter().filter_map(|item| item.cell).collect();
        for widget in &self.widgets {
            occupied.extend(widget.cells(columns));
        }
        occupied
    }

    pub fn widget_cells(&self) -> BTreeSet<usize> {
        let columns = self.settings.columns.max(1) as usize;
        self.widgets
            .iter()
            .flat_map(|widget| widget.cells(columns))
            .collect()
    }

    pub fn free_cell(&self, page: usize) -> usize {
        let occupied = self.occupied_cells();
        let mut cell = page * self.settings.page_size();
        while occupied.contains(&cell) {
            cell += 1;
        }
        cell
    }

    pub fn can_place_widget(
        &self,
        page: usize,
        cell: usize,
        span_x: usize,
        span_y: usize,
        exclude: Option<&str>,
    ) -> bool {
        let columns = self.settings.columns.max(1) as usize;
        let rows = self.settings.rows.max(1) as usize;
        if span_x == 0 || span_y == 0 || span_x > columns || span_y > rows {
            return false;
        }
        let page_start = page * self.settings.page_size();
        if cell < page_start || cell >= page_start + self.settings.page_size() {
            return false;
        }
        let column = cell % columns;
        let row = (cell / columns) % rows;
        if column + span_x > columns || row + span_y > rows {
            return false;
        }
        let mut occupied = self.occupied_cells();
        if let Some(exclude) = exclude {
            if let Some(widget) = self.widgets.iter().find(|widget| widget.id == exclude) {
                for existing in widget.cells(columns) {
                    occupied.remove(&existing);
                }
            }
        }
        (0..span_y).all(|dy| (0..span_x).all(|dx| !occupied.contains(&(cell + dy * columns + dx))))
    }

    pub fn find_free_area(&self, page: usize, span_x: usize, span_y: usize) -> Option<usize> {
        let columns = self.settings.columns.max(1) as usize;
        let rows = self.settings.rows.max(1) as usize;
        let start = page * self.settings.page_size();
        for row in 0..=rows.saturating_sub(span_y) {
            for column in 0..=columns.saturating_sub(span_x) {
                let cell = start + row * columns + column;
                if self.can_place_widget(page, cell, span_x, span_y, None) {
                    return Some(cell);
                }
            }
        }
        None
    }

    pub fn place(&mut self, mut item: HomeItem, page: usize) -> usize {
        let cell = self.free_cell(page);
        item.cell = Some(cell);
        self.home.push(item);
        cell
    }

    pub fn move_cell(&mut self, from: usize, to: usize) -> Result<(), &'static str> {
        let Some(index) = self.home.iter().position(|item| item.cell == Some(from)) else {
            return Err("Der Startbildschirm-Eintrag ist nicht mehr vorhanden");
        };
        if self.widget_cells().contains(&to) {
            return Err("Dieses Feld wird von einem Widget belegt");
        }
        if let Some(other) = self.home.iter_mut().find(|item| item.cell == Some(to)) {
            other.cell = Some(from);
        }
        self.home[index].cell = Some(to);
        Ok(())
    }

    pub fn place_widget(
        &mut self,
        page: usize,
        span_x: usize,
        span_y: usize,
        app_widget_id: i32,
        provider: String,
        label: String,
    ) -> Result<String, &'static str> {
        let cell = self
            .find_free_area(page, span_x, span_y)
            .ok_or("Auf dieser Seite ist nicht genug Platz")?;
        let id = format!("widget-{app_widget_id}");
        self.widgets.push(WidgetPlacement {
            id: id.clone(),
            app_widget_id,
            provider,
            label,
            cell,
            span_x,
            span_y,
        });
        Ok(id)
    }

    pub fn move_widget(&mut self, id: &str, page: usize, cell: usize) -> Result<(), &'static str> {
        let widget = self
            .widgets
            .iter()
            .find(|widget| widget.id == id)
            .ok_or("Das Widget ist nicht mehr vorhanden")?;
        let span_x = widget.span_x;
        let span_y = widget.span_y;
        if !self.can_place_widget(page, cell, span_x, span_y, Some(id)) {
            return Err("Das Widget passt hier nicht");
        }
        let widget = self
            .widgets
            .iter_mut()
            .find(|widget| widget.id == id)
            .ok_or("Das Widget ist nicht mehr vorhanden")?;
        widget.cell = cell;
        Ok(())
    }

    pub fn resize_widget(
        &mut self,
        id: &str,
        span_x: usize,
        span_y: usize,
    ) -> Result<(), &'static str> {
        let widget = self
            .widgets
            .iter()
            .find(|widget| widget.id == id)
            .ok_or("Das Widget ist nicht mehr vorhanden")?;
        let page = widget.cell / self.settings.page_size();
        let cell = widget.cell;
        if !self.can_place_widget(page, cell, span_x, span_y, Some(id)) {
            return Err("Für diese Größe ist nicht genug Platz");
        }
        let widget = self
            .widgets
            .iter_mut()
            .find(|widget| widget.id == id)
            .ok_or("Das Widget ist nicht mehr vorhanden")?;
        widget.span_x = span_x;
        widget.span_y = span_y;
        Ok(())
    }

    pub fn remove_widget(&mut self, id: &str) -> bool {
        let before = self.widgets.len();
        self.widgets.retain(|widget| widget.id != id);
        self.widgets.len() != before
    }
    pub fn new_folder_id(&self) -> String {
        (1..)
            .map(|n| format!("folder-{n}"))
            .find(|id| self.folders.iter().all(|folder| folder.id != *id))
            .expect("Ein freier Ordnername ist verfügbar")
    }

    pub fn create_folder(
        &mut self,
        cell: usize,
        name: String,
        color: String,
        apps: Vec<String>,
    ) -> String {
        let id = self.new_folder_id();
        let mut tile = HomeItem::folder(id.clone());
        tile.cell = Some(cell);
        self.home.push(tile);
        self.folders.push(Folder {
            id: id.clone(),
            name,
            color,
            apps,
        });
        id
    }

    pub fn new_category_id(&self) -> String {
        (1..)
            .map(|n| format!("category-{n}"))
            .find(|id| self.categories.iter().all(|category| category.id != *id))
            .expect("Ein freier Kategoriename ist verfügbar")
    }
}

pub struct LayoutStore {
    pub data: Layout,
    path: PathBuf,
    pub read_failed: bool,
}

impl LayoutStore {
    pub fn open(path: PathBuf) -> Self {
        let (mut data, read_failed) = match fs::read(&path) {
            Ok(bytes) => match serde_json::from_slice(&bytes) {
                Ok(data) => (data, false),
                Err(err) => {
                    log::error!("Layout unter {} ist ungültig: {err}", path.display());
                    (Layout::default(), true)
                }
            },
            Err(err) if err.kind() == io::ErrorKind::NotFound => (Layout::default(), false),
            Err(err) => {
                log::error!("Layout unter {} nicht lesbar: {err}", path.display());
                (Layout::default(), true)
            }
        };
        data.normalize();
        // Demo-Aufräumaktion nur beim allerersten Laden nach dem Redesign
        // ausführen; das Marker-Flag verhindert jede Wiederholung.
        let marker = path.with_extension("demo-cleaned");
        if !marker.exists() {
            data.clear_demo_layout();
            let _ = fs::write(&marker, b"1");
        }
        Self {
            data,
            path,
            read_failed,
        }
    }

    pub fn flush(&self) -> io::Result<()> {
        self.write(&self.data)
    }

    pub fn edit<T>(
        &mut self,
        change: impl FnOnce(&mut Layout) -> Result<T, &'static str>,
    ) -> Result<T, &'static str> {
        if self.read_failed {
            return Err("Das bestehende Layout ist nicht lesbar");
        }
        let mut updated = self.data.clone();
        let result = change(&mut updated)?;
        if let Err(err) = self.write(&updated) {
            log::error!(
                "Layout unter {} nicht gespeichert: {err}",
                self.path.display()
            );
            return Err("Layout konnte nicht gespeichert werden");
        }
        self.data = updated;
        Ok(result)
    }

    fn write(&self, data: &Layout) -> io::Result<()> {
        write_json(&self.path, data)
    }
}

fn write_json(path: &Path, data: &impl Serialize) -> io::Result<()> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent)?;
    }
    // Randpanel und Launcher laufen in getrennten Prozessen.
    let temp = path.with_extension(format!("json.{}.tmp", std::process::id()));
    let mut file = File::create(&temp)?;
    serde_json::to_writer(&mut file, data)?;
    file.flush()?;
    file.sync_all()?;
    drop(file);
    fs::rename(temp, path)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn defaults_to_drawer_only_mode() {
        assert_eq!(Settings::default().drawer_mode, 1);
    }

    #[test]
    fn removes_empty_demo_folders_but_keeps_real_layouts() {
        let mut demo = Layout {
            home: vec![HomeItem::folder("tools".into())],
            folders: vec![Folder {
                id: "tools".into(),
                name: "Werkzeuge".into(),
                color: COLORS[0].into(),
                apps: Vec::new(),
            }],
            ..Layout::default()
        };
        demo.clear_demo_layout();
        assert!(demo.home.is_empty());
        assert!(demo.folders.is_empty());

        let mut real = Layout {
            home: vec![HomeItem::folder("tools".into())],
            folders: vec![Folder {
                id: "tools".into(),
                name: "Werkzeuge".into(),
                color: COLORS[0].into(),
                apps: vec!["example.mail".into()],
            }],
            ..Layout::default()
        };
        real.normalize();
        assert_eq!(real.home.len(), 1);
        assert_eq!(real.folders[0].apps, ["example.mail"]);
    }

    #[test]
    fn migrates_legacy_folder_colors_to_the_curated_palette() {
        let mut layout = Layout {
            folders: vec![Folder {
                id: "tools".into(),
                name: "Werkzeuge".into(),
                color: "#3b82f6".into(),
                apps: vec!["example.mail".into()],
            }],
            ..Layout::default()
        };
        layout.normalize();
        assert_eq!(layout.folders[0].color, COLORS[0]);
    }

    #[test]
    fn migrates_old_positions_and_preserves_folder_membership() {
        let mut layout: Layout = serde_json::from_str(
            r##"{"home":[
                {"kind":1,"package_name":"","folder_id":"old"},
                {"kind":0,"package_name":"example.mail","folder_id":""}
            ],"folders":[{"id":"old","name":"Alt","color":"#3B82F6","apps":["example.mail"]}]}"##,
        )
        .unwrap();
        layout.normalize();
        assert_eq!(layout.home[0].cell, Some(0));
        assert_eq!(layout.home[1].cell, Some(1));
        assert_eq!(layout.folders[0].apps, ["example.mail"]);
        assert!(layout.dock.iter().all(Option::is_none));
        assert!(layout.hidden.is_empty());
    }

    #[test]
    fn moves_between_pages_without_disturbing_other_cells() {
        let mut layout = Layout::default();
        layout.normalize();
        let first = layout.place(HomeItem::app("example.mail".into()), 0);
        let next = layout.place(HomeItem::app("example.camera".into()), 1);
        layout.move_cell(first, next).unwrap();
        assert_eq!(layout.home[0].cell, Some(next));
        assert_eq!(layout.home[1].cell, Some(first));
        assert_eq!(layout.page_count(), 2);
    }

    #[test]
    fn theme_colors_sanitize_invalid_values_and_persist() {
        let dirty = ThemeColors {
            accent: " #34d399 ".into(),
        };
        let clean = dirty.normalized();
        assert_eq!(clean.accent, "#34D399");

        let invalid = ThemeColors {
            accent: "invalid".into(),
        };
        assert_eq!(invalid.normalized().accent, DEFAULT_ACCENT);

        let path =
            std::env::temp_dir().join(format!("hyperlaunch-theme-{}.json", std::process::id()));
        clean.save(&path).unwrap();
        let loaded = ThemeColors::load(&path).unwrap();
        let _ = fs::remove_file(&path);
        assert_eq!(loaded, clean);
    }

    #[test]
    fn widgets_reserve_multiple_cells_and_block_overlaps() {
        let mut layout = Layout::default();
        let id = layout
            .place_widget(0, 2, 2, 42, "example/.Widget".into(), "Uhr".into())
            .unwrap();
        assert_eq!(layout.widget_cells(), [0, 1, 5, 6].into_iter().collect());
        assert_eq!(layout.free_cell(0), 2);
        assert!(!layout.can_place_widget(0, 1, 2, 2, None));
        assert!(layout.can_place_widget(0, 2, 2, 2, None));
        layout.move_widget(&id, 0, 2).unwrap();
        assert_eq!(layout.widgets[0].cell, 2);
        assert!(layout.remove_widget(&id));
        assert!(layout.widget_cells().is_empty());
    }

    #[test]
    fn widget_pages_and_legacy_layouts_remain_compatible() {
        let mut layout = Layout::default();
        layout
            .place_widget(1, 2, 2, 7, "example/.Widget".into(), "Kalender".into())
            .unwrap();
        assert_eq!(layout.page_count(), 2);
        let legacy: Layout =
            serde_json::from_str(r#"{"home":[],"folders":[],"dock":[null,null,null,null,null]}"#)
                .unwrap();
        assert!(legacy.widgets.is_empty());
    }

    #[test]
    fn extracts_app_from_folder_onto_home_screen() {
        let mut layout = Layout::default();
        let folder_id = layout.create_folder(
            0,
            "Werkzeuge".into(),
            COLORS[0].into(),
            vec!["example.mail".into(), "example.notes".into()],
        );
        layout.folders[0].apps.retain(|app| app != "example.mail");
        let cell = layout.place(HomeItem::app("example.mail".into()), 0);
        assert_eq!(layout.folders[0].id, folder_id);
        assert_eq!(layout.folders[0].apps, ["example.notes"]);
        assert_eq!(cell, 1);
        assert!(layout
            .home
            .iter()
            .any(|item| !item.is_folder() && item.package_name == "example.mail"));
    }
}
