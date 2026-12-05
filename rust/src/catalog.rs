use crate::{model, AppInfo, AppRow, SectionInfo};
use serde::Deserialize;
use slint::{Color, Image};
use std::collections::BTreeMap;
use std::path::Path;
use unicode_normalization::{char::is_combining_mark, UnicodeNormalization};

pub const ANDROID_CATEGORIES: [(i32, &str); 10] = [
    (0, "Spiele"),
    (1, "Audio"),
    (2, "Video"),
    (3, "Bilder"),
    (4, "Soziales"),
    (5, "Nachrichten"),
    (6, "Karten"),
    (7, "Produktivität"),
    (8, "Bedienungshilfen"),
    (-1, "Sonstige"),
];

#[derive(Debug, Deserialize)]
pub struct AppEntry {
    pub package_name: String,
    pub class_name: String,
    pub label: String,
    #[serde(default)]
    pub system: bool,
    icon_path: String,
    pub category: i32,
    pub profile: Option<i64>,
}

pub struct App {
    pub entry: AppEntry,
    pub key: String,
    pub group: String,
    pub letter: char,
    pub search: String,
    tile: AppInfo,
}

pub fn search_key(text: &str) -> String {
    text.trim()
        .nfkd()
        .filter(|c| !is_combining_mark(*c))
        .flat_map(char::to_lowercase)
        .collect::<String>()
        .replace('ß', "ss")
}

pub fn color_from_hex(hex: &str) -> Color {
    let rgb = u32::from_str_radix(hex.trim_start_matches('#'), 16).unwrap_or(0x4F8BFF);
    Color::from_rgb_u8((rgb >> 16) as u8, (rgb >> 8) as u8, rgb as u8)
}

impl App {
    pub fn new(mut entry: AppEntry) -> Self {
        let component = format!("{}/{}", entry.package_name, entry.class_name);
        let (key, group) = match entry.profile {
            None => (component, entry.package_name.clone()),
            Some(profile) => (
                format!("{component}@{profile}"),
                format!("{}@{profile}", entry.package_name),
            ),
        };
        if !ANDROID_CATEGORIES
            .iter()
            .any(|(id, _)| *id == entry.category)
        {
            entry.category = -1;
        }
        let title_key = search_key(&entry.label);
        let letter = title_key
            .chars()
            .next()
            .filter(char::is_ascii_alphabetic)
            .map_or('#', |c| c.to_ascii_uppercase());
        let search = format!("{title_key} {}", search_key(&entry.package_name));
        let icon = if entry.icon_path.is_empty() {
            Image::default()
        } else {
            match Image::load_from_path(Path::new(&entry.icon_path)) {
                Ok(image) if image.size().width > 0 && image.size().height > 0 => image,
                Ok(_) => {
                    log::warn!("Icon ohne Bilddaten: {} ({})", entry.label, entry.icon_path);
                    Image::default()
                }
                Err(error) => {
                    log::warn!(
                        "Icon konnte nicht geladen werden: {} ({}) ({error})",
                        entry.label, entry.icon_path
                    );
                    Image::default()
                }
            }
        };
        let fallback_index = entry.package_name.bytes().fold(0usize, |hash, byte| {
            hash.wrapping_mul(31).wrapping_add(byte as usize)
        }) % crate::layout::COLORS.len();
        let tile = AppInfo {
            key: key.as_str().into(),
            label: entry.label.as_str().into(),
            has_icon: icon.size().width > 0 && icon.size().height > 0,
            icon,
            initial: entry
                .label
                .chars()
                .next()
                .unwrap_or('?')
                .to_uppercase()
                .collect::<String>()
                .into(),
            tint: color_from_hex(crate::layout::COLORS[fallback_index]),
            badge: 0,
        };
        Self {
            entry,
            key,
            group,
            letter,
            search,
            tile,
        }
    }

    pub fn tile(&self, badges: Option<&BTreeMap<String, i32>>) -> AppInfo {
        let mut tile = self.tile.clone();
        tile.badge = badges
            .and_then(|counts| counts.get(&self.group))
            .copied()
            .unwrap_or(0);
        tile
    }
}

pub fn missing_app(reference: &str) -> AppInfo {
    // Der Verweis bleibt erhalten, etwa wenn ein Arbeitsprofil pausiert ist.
    let package = reference.split('/').next().unwrap_or(reference);
    AppInfo {
        key: reference.into(),
        label: package.into(),
        initial: "?".into(),
        tint: color_from_hex("#7C828C"),
        ..Default::default()
    }
}

pub fn make_rows(
    items: impl IntoIterator<Item = (AppInfo, char)>,
    columns: usize,
    with_sections: bool,
) -> (Vec<AppRow>, Vec<SectionInfo>) {
    let mut rows = Vec::new();
    let mut sections = Vec::new();
    let mut apps = Vec::with_capacity(columns);
    let mut previous_letter = None;
    for (app, letter) in items {
        if apps.len() == columns {
            rows.push(AppRow {
                apps: model(std::mem::take(&mut apps)),
            });
        }
        if with_sections && previous_letter != Some(letter) {
            previous_letter = Some(letter);
            sections.push(SectionInfo {
                label: letter.to_string().into(),
                row: rows.len() as i32,
            });
        }
        apps.push(app);
    }
    if !apps.is_empty() {
        rows.push(AppRow { apps: model(apps) });
    }
    (rows, sections)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fast_scroll_targets_the_first_row_of_each_section() {
        let items = "AAABC".chars().map(|letter| (AppInfo::default(), letter));
        let (rows, sections) = make_rows(items, 2, true);
        assert_eq!(rows.len(), 3);
        assert_eq!(
            sections.iter().map(|s| s.row).collect::<Vec<_>>(),
            [0, 1, 2]
        );
        assert_eq!(search_key("  Übergröẞe  "), "ubergrosse");
    }
}
