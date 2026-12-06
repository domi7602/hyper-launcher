# HyperLaunch — Offline-Launcher (Rust + Slint)

HyperLaunch ist als Android-Standard-Start-App auswählbar. Die Oberfläche und das
Layout laufen in Rust/Slint über eine `NativeActivity`; Kotlin verbindet sie mit
den Android-Systemdiensten.

## Schnellstart

HyperLaunch ist ein eigenständiger Android-Launcher, kein vollständiger Ersatz für die Android-Systemoberfläche. Die App unterstützt einen reduzierten App-Drawer und einen klassischen Startbildschirm mit Dock, Ordnern und Widgets.

1. APK bauen und auf einem Testgerät installieren (siehe unten).
2. HyperLaunch in Android als Standard-Start-App auswählen.
3. Über das Zahnrad den gewünschten Modus und das Aussehen einstellen.
4. Optionale Systemfreigaben nur aktivieren, wenn du die entsprechende Funktion verwenden möchtest.

Der aktuelle Gradle-Stand ist 0.2.1, Paket `com.hyperlauncher.app`, Android 8.0+ (API 26), Compile- und Target-SDK 35.

## Oberfläche

Die Oberfläche nutzt bewusst wenige, flache Gestaltungsmittel: neutrales
Graphit-Dunkel und warmes Porzellan-Hell als Vollfarben, kaum Farbverläufe und
Schatten nur für schwebende Ebenen (Bottom-Sheets, Ordnerkarte, Dock). Ordner
sind neutrale Kacheln mit App-Vorschau; ihre Farbe bleibt dezent. Die Akzent-
und Ordnerfarben kommen aus einer einheitlichen, gedämpften Palette (blau,
grün, violett, ocker, lehmrot, himmelblau), die Accent-Farbe ist frei wählbar
(Standard: Hyper-Blau, gespeichert in `filesDir/theme.json`). Die Symbole
in `rust/ui/icons/` teilen sich ein 24-px-Raster und einen einheitlichen Strichmaßstab.
Die Suche im Drawer bleibt auch bei geöffneter Tastatur sichtbar.

## Bedienung

- **Kontrollzentrum-Overlay (ohne Root):** Unter **Einstellungen → Kontrollzentrum-Overlay**
  den Bedienungshilfen-Dienst „HyperLaunch-Kontrollzentrum“ aktivieren. Danach lässt sich
  das eigene Kontrollzentrum über jeder App durch ein **Wischen von oben rechts**
  (über der Statusleiste) mit echtem Hardware-Glas-Blur öffnen — oben links bleibt für
  native Benachrichtigungen frei.
  Enthält **Helligkeits- & Medienlautstärkeregler**, **Internet/WLAN**, **Bluetooth**,
  **Taschenlampe**, **Auto-Drehen**, **Bitte nicht stören** sowie einen **Live-Farb-Editor**
  (Regler, Kacheln, Glas-Tint & Launcher-Akzent, gespeichert in `control-center-theme.json`
  und `theme.json`).

- **Schublade (Standard):** Die App-Liste ist die einzige Hauptansicht und
  startet direkt geöffnet. Startbildschirm und Dock sind ausgeblendet. Über das
  Zahnrad in der Kopfzeile lassen sich die Einstellungen öffnen.
- **Klassisch:** Startbildschirm und Dock zeigen deine App-Verknüpfungen.
  „App hinzufügen“ legt eine Verknüpfung auf dem Startbildschirm ab; ein freies
  Dock-Feld fügt sie direkt im Dock hinzu. Horizontal wischen wechselt die Seite.
  Eine gezogene App am Seitenrand halten, um sie auf einer anderen oder einer
  neuen Seite abzulegen. Auf einem anderen App-Symbol ablegen erstellt einen
  Ordner; auf einem Ordnersymbol ablegen fügt die App hinzu.
- **Modus wechseln:** In den Einstellungen unter „Oberfläche → Modus“ zwischen
  „Klassisch“ und „Schublade“ wählen. Die Rastereinstellungen sind nur im
  klassischen Modus sichtbar.
- **App-Schublade:** „Alle“, eigene und automatische Kategorien sowie ein
  Alphabet-Index.
  Kategorien lassen sich über „…“ verwalten und per App-Kontextmenü zuordnen.
- **System-Apps:** Vorinstallierte System-Apps bieten im Kontextmenü kein
  „Deinstallieren“ an, da Android das Entfernen verweigert. Sie lassen sich
  weiterhin ausblenden; im klassischen Modus auch vom Startbildschirm entfernen.
- **Versteckte Apps:** „App ausblenden …“ und „Versteckt“ verwenden Androids
  Gerätesperre (PIN, Muster oder Passwort). Die Freigabe endet, wenn die Ansicht
  geschlossen oder HyperLaunch verlassen wird. Das blendet Apps in HyperLaunch
  aus; Android-Einstellungen und andere Start-Apps bleiben davon unabhängig.
- **Einstellungen:** Raster, Symbolgröße, Farbe und Deckkraft der Schublade.
  Benachrichtigungspunkte sind optional und brauchen den vom Nutzer erteilten
  Android-Benachrichtigungszugriff.
- **Icon-Packs und eigene Icons:** Unter **Einstellungen → Icons** lassen sich
  Icon-Packs als ZIP mit `appfilter.xml` importieren, die Icon-Form wählen und
  einzelne Apps über **App-Icon ändern …** mit einem eigenen Bild versehen.
  Fehlende Pack-Icons fallen automatisch auf die Originalsymbole zurück.
- **Dynamische Akzentfarbe:** Unter **Einstellungen → Farbsystem** kann der
  Launcher-Akzent aus dem aktuellen System-Hintergrundbild übernommen werden.
  Die effektive Farbe wird weiterhin mit dem Kontrollzentrum geteilt.
- **Android-Widgets:** Im Klassisch-Modus über das Langdruck-Menü des
  Startbildschirms **Widget hinzufügen** auswählen. Über
  **Startbildschirm bearbeiten** lassen sich Widgets verschieben, in der Größe
  ändern und entfernen. Android fragt beim ersten Widget nach der
  Bind-Freigabe. Widgets werden in `layout.json` gespeichert.

Das Layout, Ordner und Favoriten werden in `filesDir/layout.json` gespeichert.
Bestehende HyperLaunch-Layouts aus 0.1 werden beim Laden übernommen.

## Bauen und installieren

```bash
./build-android.sh                          # Debug-APK
ABIS=arm64-v8a ./build-android.sh release    # Release-APK für das POCO
adb install -r app/build/outputs/apk/release/app-release.apk
```

Toolchain: JDK 17, SDK unter `~/Android/Sdk`, NDK 27.2.12479018 und
`cargo-ndk`. Unter Arch/CachyOS:

```bash
sudo pacman -S --needed jdk17-openjdk android-tools
cargo install cargo-ndk
```

Das Android SDK installierst du über Android Studio oder das AUR-Paket
`android-sdk`; `android-tools` liefert `adb`. Release verwendet den
Debug-Keystore. Falls HyperOS die Installation über USB blockiert, kann die APK
aus `app/build/outputs/apk/release/` nach `Download` auf dem Gerät kopiert und
dort im Dateimanager installiert werden.

Als Standard wählen: **Launcher-Einstellungen → Standard-Start-App wählen →
HyperLaunch**. Die Android-Auswahl lässt sich auch mit
`adb shell am start -a android.settings.HOME_SETTINGS` öffnen.

## Berechtigungen und Grenzen

Der Bedienungshilfen-Dienst ist eine sensible Android-Freigabe für das optionale Kontrollzentrum. Benachrichtigungszugriff wird für Benachrichtigungspunkte benötigt. Welche Systemschalter und Blur-Effekte funktionieren, kann von Android-Version und Hersteller abhängen.

Teste HyperLaunch zuerst neben dem vorhandenen Launcher. Das Entfernen eines OEM-Launchers ist für die normale Nutzung nicht erforderlich und kann Systemfunktionen wie die Übersicht der letzten Apps beeinträchtigen. Ein mit dem Debug-Keystore signierter Release-Build ist für lokale Tests gedacht.

## Aufbau und Umfang

- [`cli/`](cli/README.md) — JSON-Kommandos für HyperLaunch über ADB
- `rust/ui/` — Oberfläche und Gesten
- `rust/src/launcher.rs` und `rust/src/launcher/` — Zustand und Bedienabläufe
- `rust/src/layout.rs` — persistentes Layout; `rust/src/catalog.rs` — App-Modelle
- `rust/src/platform.rs` und `app/src/main/java/com/hyperlauncher/app/` — Android-Brücke

Die [REA-Analyse des POCO Launchers](docs/poco-launcher-rea.md) und die
[Anleitung zum Entfernen](docs/poco-launcher-entfernen.md) dokumentieren Referenz
und Umstieg. HyperLaunch ersetzt die Start-Oberfläche, einschließlich App-Start
und Organisation. Nach dem Entfernen des POCO Launchers entfallen dessen
„Letzte Apps“-Übersicht und die POCO-gehosteten Widgets; Home, Zurück und die
Android-Navigation bleiben nutzbar. Eigene Android-Widgets werden in
HyperLaunch unterstützt; der Import des POCO-Layouts ist noch nicht enthalten.


## Entwicklung und weitere Dokumentation

- [AGENTS.md](AGENTS.md): Entwicklungsregeln und technische Invarianten.
- [Kontrollzentrum-Analyse](docs/control-center-rea.md): Hintergrund zum Overlay.
- Bei Änderungen am Launcher auf einem Testgerät App-Start, Home-Geste, beide Layout-Modi, Widget-Freigaben und verweigerte Berechtigungen prüfen.

## Lizenz

Eine separate Lizenzdatei liegt derzeit nicht im Repository.
