# App-Regeln — HyperLaunch (HyperLaunch · `com.hyperlauncher.app`)

HyperLaunch ist ein nativer Android-Home-Launcher. UI und Logik liegen in
Rust/Slint, Kotlin ist ausschließlich die Android-Brücke.

## Architektur-Invarianten

- **UI komplett Slint/Rust** (`rust/ui/*.slint` über `NativeActivity`,
  `android.app.lib_name=hyperlaunch`). Kein Compose, keine Android-Widgets
  für den Bildschirminhalt. Ausnahme: echte Android-Widgets im Klassisch-
  Modus, die `WidgetHostController` per AppWidgetHost einbettet.
- **Kotlin nur Brücke:** `MainActivity` (NativeActivity, HOME/LAUNCHER,
  `singleTask`, `excludeFromRecents`; `PixelFormat.TRANSLUCENT`, weil
  RGB_565 keine Alpha-Fläche fürs Wallpaper bietet), `AndroidBridge`
  (LauncherApps-Katalog, Insets, Signale, Icon-Packs, Benachrichtigungen),
  `WidgetHostController`, `IconPackRepository`, `LauncherNotifications`,
  `LauncherAgentProvider`, `controlcenter/` (Accessibility-Overlay).
  Neue Android-APIs als `@JvmStatic`-Methode mit `Context`-Parameter in
  `AndroidBridge` ergänzen und in `rust/src/platform.rs` über den
  App-ClassLoader aufrufen. Zu jeder neuen Rust-Funktion gehört ein Stub
  im `cfg(not(target_os = "android"))`-Modul in `rust/src/lib.rs`, sonst
  brechen die Host-Tests.
- **JNI-Muster:** `with_env` nutzt `ndk_context`, `attach_current_thread`,
  `with_local_frame(16)`; der Context ist eine globale Referenz und wird
  als `ManuallyDrop<JObject>` behandelt. Nicht ändern.
- **Skia-Hash-Shim:** `_ZNSt6__ndk113__hash_memoryEPKvm` in `rust/src/lib.rs`
  niemals entfernen. Das vorkompilierte Skia referenziert die Funktion,
  die libc++ auf dem Gerät nicht exportiert; ohne Shim crasht `dlopen`.
  FNV-1a genügt, da nur prozessinterne Hash-Tabellen.
- **Signale statt Callbacks:** Kotlin zählt Ereignisse (`back`, `home`,
  `pause`, `catalog`, `badges`, `appearance`, `widgets`, dazu `dark` und
  `foreground`) und Rust pollt sie im 100-ms-Timer (`tick` in
  `launcher.rs`). Der Timer setzt auch `safe-top`/`safe-bottom` aus
  `insets_dp()`. Keine `Rc`/`Timer`-Referenzen in Worker-Threads.
- **Katalog im Hintergrund:** `poll_catalog` startet `installed_apps()`
  (LauncherApps über alle Profile, Icons nach `filesDir` exportiert) in
  einem Thread und empfängt das JSON per mpsc-Channel. Fehlschläge werden
  nicht als geladen markiert, sondern nach 2 s gedrosselt erneut versucht.
- **Start über LauncherApps:** `startMainActivity` mit dem `UserHandle`
  aus der Profil-Seriennummer, damit Arbeitsprofil-Apps korrekt starten.
- **Persistenz atomar:** Layout-Änderungen laufen über
  `LayoutStore::edit` (Clone → ändern → `write_json` mit Temp-Datei,
  `sync_all`, `rename`). Ist das Layout beim Laden ungültig
  (`read_failed`), wird nichts überschrieben. Die Temp-Datei trägt die
  PID, weil Launcher und Kontrollzentrum in getrennten Prozessen auf
  dieselben JSON-Dateien (`layout.json`, `theme.json`,
  `control-center-theme.json` in `filesDir`) schreiben.
- **Nutzungsstatistik bündeln:** App-Starts schreiben nur in den Speicher;
  `flush_usage` läuft bei Pause/Home oder nach 10 Starts. Kein Schreiben
  pro Start.
- **Zurück-Taste:** `MainActivity` debounced 300 ms und zählt
  `backRequestSeq`; Rust schließt in dieser Reihenfolge: Panel → Ordner →
  Suchfokus → Suchtext → Schublade → Seite 0. Home-Signal verwirft eine
  laufende Versteckt-Authentifizierung; Pause schließt die Versteckt-
  Ansicht. Neue Intents mit `CATEGORY_HOME` schließen außerdem das
  Kontrollzentrum.
- **Versteckte Apps:** Freigabe nur über die Geräteauthentifizierung
  (`request_hidden_auth`). Sichtbar sind sie nur bei geöffneter Ansicht,
  Vordergrund und unveränderter Pause-Nummer (`can_show_hidden`). Die
  CLI darf versteckte Apps weder listen noch auflösen (Agent-Filter in
  `launcher/agent.rs` nicht aufweichen).

## Launcher- und Prozessbesonderheiten

- **Zwei Modi:** Schublade (Standard, `drawer_mode`) oder Klassisch
  (Startseiten + Dock + Widgets). Rastereinstellungen nur im Klassisch-
  Modus; `go`/`create-folder` der CLI verlangen Klassisch.
- **Widgets:** Android-Widget-IDs und Zellen liegen in `layout.json`.
  Rust synchronisiert nur geänderte Rects (`resync_widgets`,
  Sichtbarkeits-Flag inklusive) an den Host; Ereignisse kommen über
  `take_widget_event`. Der Bind-Ablauf läuft über
  `WIDGET_BIND_REQUEST` in `MainActivity`.
- **Kontrollzentrum:** Accessibility-Service in Prozess `:control_center`
  (`specialUse`-Foreground-Service), Wisch von oben rechts. Die
  Wiederbelebung in `AndroidBridge.ensureControlCenterAlive` setzt
  `WRITE_SECURE_SETTINGS` plus gesetztes Enabled-Flag voraus und muss
  fremde Accessibility-Dienste in der Enabled-Liste erhalten — beim
  Umschreiben der Liste und von `ACCESSIBILITY_ENABLED` beide Fälle
  (leer/nicht leer) bedenken.
- **CLI-Agent:** `LauncherAgentProvider` akzeptiert nur die ADB-Shell
  (UID-Check, `DUMP`-Permission), Base64-JSON bis 8 KB, Antwort bis
  128 KB, ein ausstehendes Kommando (`busy`), 4 s Timeout. Rust führt
  Kommandos nur im Vordergrund aus (`poll_agent`); Kommandos sind ein
  `deny_unknown_fields`-Enum in `launcher/agent.rs` — neue Kommandos
  dort und in `cli/hyperlaunch` ergänzen.
- **Icon-Packs:** ZIP mit `appfilter.xml` (`IconPackRepository`),
  eigene Icons pro App, Cache-Info/-Leeren über die Bridge. Fehlende
  Pack-Icons fallen aufs Originalsystemsymbol zurück.
- **System-Apps** bekommen kein „Deinstallieren“ im Kontextmenü;
  Android verweigert das Entfernen vorinstallierter Apps.
- **Schrift-Glyphen:** Nur Zeichen verwenden, die Roboto sicher enthält;
  `⋮` fehlt und wird als Tofu gerendert — für Menüs `…` nutzen.

## Build & Verifikation

- Build: `./build-android.sh` (Debug) bzw. `./build-android.sh release`.
  `ABIS=arm64-v8a` beschleunigt lokale Builds; Standard sind arm64 + x86_64.
  `INSTALL=1` installiert danach per `adb install -r`.
- Toolchain: JDK 17, SDK `~/Android/Sdk`, NDK 27.2.12479018, `cargo-ndk`.
  Das Skript setzt `ANDROID_JAR`, `ANDROID_PLATFORM` und
  `ANDROID_BUILD_TOOLS_VERSION` explizit, weil
  `i-slint-backend-android-activity` die Plattform sonst nicht findet.
- Release wird mit dem Debug-Keystore signiert, Minify ist aus, Rust-LTO
  ist aus (`lto = false` in `rust/Cargo.toml`). HyperOS ist auf dem
  POCO X7 Pro eingerichtet: HyperLaunch ist Standard-Home, der POCO
  Launcher wurde für Nutzer 0 entfernt (Daten per `-k` erhalten,
  siehe `docs/poco-launcher-entfernen.md`). Darum fehlen dessen
  „Letzte Apps“ und POCO-gehostete Widgets dauerhaft.
- Nach Änderungen: `cargo check --target aarch64-linux-android` und
  `cargo test` im `rust/`-Ordner (Host-Stubs, 11 Tests zu Layout,
  Katalog und Appearance), dann Release-Build + On-Device-Test.
- Device-Check: Logs mit `adb logcat -s HyperLaunch`, CLI gegen den
  Agenten via `./cli/hyperlaunch state|apps|launch ...`, Screenshots
  mit `adb exec-out screencap -p`. Slint-native UI hat keine
  Accessibility-Knoten; `uiautomator dump` zeigt keine App-Texte.
  Für Tap-Koordinaten Screenshots pixelweise auswerten oder aus
  dp-Geometrie rechnen.

## Sprache & Git

- Chat, Doku, Kommentare: Deutsch. Code-Bezeichner: Englisch.
- Erst nach grünem Build und kurzem On-Device-Test committen; nichts
  pushen ohne ausdrücklichen Auftrag.