# Control-Center-App: REA-Analyse für HyperLaunch

Stand: 2026-12-03. Analysiert wurde die installierte APK:

- **App:** Control Center
- **Paket:** `easycontrol.controlcenter.controlpanel.simple`
- **Version:** 1.3.7 (`versionCode 49`)
- **SDK:** minSdk 32, targetSdk 36
- **SHA-256 der Basis-APK:** `a7f9e73d5e75d9a28752b7cc74853e7d46b35e17183c678c07879344032539e6`
- **REA/JADX:** 30.914 Klassen, 2.253 Ressourcen

Package-Evidence: `ev_f93afd996a9d7d48bf2d7f585046b6febc58b3b6a08cf5d408f61dbefbb7d22e`.

## Einordnung

Die App ist eine **normale Drittanbieter-App**. Sie ersetzt weder SystemUI noch den
POCO Launcher. Stattdessen bringt sie eigene Kontrollzentrum- und
Benachrichtigungsansichten mit und nutzt dafür Android-Berechtigungen sowie
eigene Activities und Dienste.

Das spricht für ein **eigenes Overlay beziehungsweise ein eigenes Panel**, nicht
für eine Modifikation des echten HyperOS-Kontrollzentrums. Der genaue
Fenster-Erzeugungspfad ist teilweise obfuskiert und nicht vollständig verfolgt.

## Manifest und Berechtigungen

Auffällig sind insbesondere:

- `android.permission.SYSTEM_ALERT_WINDOW` – Overlay-Fenster über anderen Apps
- `android.permission.EXPAND_STATUS_BAR` – Öffnen der echten Statusleiste
- `android.permission.WRITE_SETTINGS`
- `android.permission.ACCESS_NOTIFICATION_POLICY`
- `CHANGE_WIFI_STATE`, `BLUETOOTH_CONNECT`
- `QUERY_ALL_PACKAGES`
- `REORDER_TASKS`
- `RECORD_AUDIO` und Media-Projection-Rechte für die Screenrecorder-Funktion

Die App enthält außerdem mehrere Werbe-SDKs, unter anderem AppLovin, Vungle,
Bigo, MBridge und Meta Audience Network.

## Eigene UI-Bausteine

REA findet eigene Panel-Klassen für unterschiedliche Stile:

- `MenuTemplateIosControlPanel`
- `MenuTemplateSamsungControlPanel`
- `MenuThemeIosControlPanel`
- `MainPageControlPanel`
- `NotificationPanelChromeView`
- `NotificationCardLayout`
- `NotificationSwipeLayout`

Evidence für die iOS-/Samsung-Panelklassen:
`ev_9f5c304f73e0ca5fd09426248815dbf86e48681ada35473318064359c1dac83e`,
`ev_83817ca78a6a15190b8b899ddda3d7fd2c0bdf1c8bb087c8f7677e364666e70c`.

## Dienste

### AccessibilityService

Die App deklariert einen eigenen `AccessibilityService`. Er verarbeitet
`TYPE_WINDOW_STATE_CHANGED` und leitet Ereignisse an interne Listener weiter. Er
ist damit eher eine System-/Fensterbeobachtung als eine direkte
Launcher-Ersetzung.

Evidence: `ev_3859f22704392128c0fbbb5fec07f5149a4a7fe39395007f5a66c19c27e6b7cd`,
`ev_5e9fc6ba067627f899626f0dfbf49c2ff547534c2f0aa7c3e7bd4c12afe2be35`.

### NotificationListenerService

Ein eigener `NotificationMonitorService` empfängt Benachrichtigungen und
aktualisiert die interne Panel-Ansicht.

Evidence: `ev_511ec779c752d5b8e8a8e91027f3b822ef9901bc97e2742762e9c38904792d63`.

### PanelHolderActivity

`PanelHolderActivity` ist eine nicht exportierte Activity mit eigener Task-Affinity.
Sie wird in `onCreate` sofort wieder beendet und dient offenbar als unsichtbarer
Starter oder Trampolin für das Panel.

Evidence: `ev_56b9e28b2b708cba7f0a3bb50e7b7d778444b90f4524898c4b20b6d9ab10a496`.

## Was HyperLaunch davon übernehmen kann

1. **Eigenes Kontrollzentrum als Slint-Panel**
   - Eigene Gestik innerhalb von HyperLaunch.
   - Eigene Optik statt Anpassung von SystemUI.
   - Keine Root-Rechte nötig.

2. **Android-Brücke für Systemaktionen**
   - Helligkeit, Taschenlampe, Ton, Flugmodus und weitere direkt verfügbare Aktionen.
   - WLAN/Bluetooth/Mobilfunk je nach Android-Version nur indirekt über Systemdialoge.
   - `EXPAND_STATUS_BAR` als Fallback, um das echte HyperOS-Panel zu öffnen.

3. **Benachrichtigungsanzeige**
   - Der vorhandene `LauncherNotifications`-Dienst kann als Grundlage dienen.
   - Für eine vollwertige Panel-Ansicht wären zusätzlich Details und Aktionen nötig.

4. **Bewusste Beschränkung**
   - HyperLaunch kann das echte HyperOS-Kontrollzentrum nicht ersetzen.
   - Ein eigenes Panel ist eine zusätzliche Oberfläche und kann mit dem System-Panel
     kollidieren, wenn beide gleichzeitig geöffnet werden.

## Empfehlung

Die App zeigt, dass der gewünschte Effekt mit einer normalen App möglich ist. Für
HyperLaunch ist ein **eigenes, reduziertes Kontrollzentrum innerhalb der App** der
sauberste Weg. Code, Ressourcen oder Designs der analysierten App sollten nicht
übernommen werden; stattdessen nur die technische Idee und die öffentlichen
Android-APIs nutzen.

## Grenzen

- Statische Analyse belegt keine Laufzeitpfade.
- Der konkrete Overlay-Erzeugungspfad ist wegen Obfuskierung nicht vollständig
  nachvollzogen.
- Die App wurde nicht ausgeführt oder verändert.
