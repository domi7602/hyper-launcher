use crate::layout::{sanitize_hex, DEFAULT_ACCENT};
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;
use std::fs;
use std::io;
use std::io::Write;
use std::path::Path;

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum AccentSource {
    #[default]
    Custom,
    Wallpaper,
}

impl AccentSource {
    pub fn from_code(code: i32) -> Self {
        if code == 1 {
            Self::Wallpaper
        } else {
            Self::Custom
        }
    }

    pub fn code(self) -> i32 {
        match self {
            Self::Custom => 0,
            Self::Wallpaper => 1,
        }
    }
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum IconShape {
    #[default]
    Squircle,
    Circle,
    Rounded,
    Original,
}

impl IconShape {
    pub fn from_code(code: i32) -> Self {
        match code {
            1 => Self::Circle,
            2 => Self::Rounded,
            3 => Self::Original,
            _ => Self::Squircle,
        }
    }

    pub fn code(self) -> i32 {
        match self {
            Self::Squircle => 0,
            Self::Circle => 1,
            Self::Rounded => 2,
            Self::Original => 3,
        }
    }

    pub fn as_str(self) -> &'static str {
        match self {
            Self::Squircle => "squircle",
            Self::Circle => "circle",
            Self::Rounded => "rounded",
            Self::Original => "original",
        }
    }
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(default)]
pub struct Appearance {
    pub accent_source: String,
    pub custom_accent: String,
    pub icon_pack: String,
    pub icon_shape: String,
    pub custom_icons: BTreeMap<String, String>,
}

impl Default for Appearance {
    fn default() -> Self {
        Self {
            accent_source: "custom".into(),
            custom_accent: DEFAULT_ACCENT.into(),
            icon_pack: String::new(),
            icon_shape: "squircle".into(),
            custom_icons: BTreeMap::new(),
        }
    }
}

impl Appearance {
    pub fn normalized(mut self) -> Self {
        self.accent_source = match self.accent_source.as_str() {
            "wallpaper" => "wallpaper",
            _ => "custom",
        }
        .into();
        self.custom_accent = sanitize_hex(&self.custom_accent, DEFAULT_ACCENT);
        self.icon_pack = self.icon_pack.trim().to_string();
        self.icon_shape = match self.icon_shape.as_str() {
            "circle" => "circle",
            "rounded" => "rounded",
            "original" => "original",
            _ => "squircle",
        }
        .into();
        self.custom_icons.retain(|key, path| {
            !key.trim().is_empty()
                && !key.contains("..")
                && path.starts_with('/')
                && !path.contains("..")
        });
        self
    }

    pub fn accent_source(&self) -> AccentSource {
        if self.accent_source == "wallpaper" {
            AccentSource::Wallpaper
        } else {
            AccentSource::Custom
        }
    }

    pub fn icon_shape(&self) -> IconShape {
        IconShape::from_code(match self.icon_shape.as_str() {
            "circle" => 1,
            "rounded" => 2,
            "original" => 3,
            _ => 0,
        })
    }

    pub fn load(path: &Path) -> io::Result<Self> {
        match fs::read(path) {
            Ok(bytes) => Ok(serde_json::from_slice::<Self>(&bytes)?.normalized()),
            Err(error) if error.kind() == io::ErrorKind::NotFound => Ok(Self::default()),
            Err(error) => Err(error),
        }
    }

    pub fn save(&self, path: &Path) -> io::Result<()> {
        let temp = path.with_extension(format!("json.{}.tmp", std::process::id()));
        let mut file = fs::File::create(&temp)?;
        serde_json::to_writer_pretty(&mut file, &self.clone().normalized())?;
        file.flush()?;
        file.sync_all()?;
        drop(file);
        fs::rename(temp, path)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn appearance_defaults_and_sanitizes_values() {
        let dirty = Appearance {
            accent_source: "invalid".into(),
            custom_accent: " #34d399 ".into(),
            icon_pack: " pack-1 ".into(),
            icon_shape: "invalid".into(),
            custom_icons: BTreeMap::from([
                (
                    "example/app".into(),
                    "/data/user/0/app/files/custom-icons/a.png".into(),
                ),
                (
                    "../bad".into(),
                    "/data/user/0/app/files/custom-icons/b.png".into(),
                ),
            ]),
        };
        let clean = dirty.normalized();
        assert_eq!(clean.accent_source, "custom");
        assert_eq!(clean.custom_accent, "#34D399");
        assert_eq!(clean.icon_pack, "pack-1");
        assert_eq!(clean.icon_shape, "squircle");
        assert_eq!(clean.custom_icons.len(), 1);
    }
}
