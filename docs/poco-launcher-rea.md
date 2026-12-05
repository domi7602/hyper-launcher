# POCO Launcher: REA-Befunde für HyperLaunch 0.2

**Untersuchtes Paket:** `com.mi.android.globallauncher`,
`RELEASE-6.01.05.2407-06081949` (`601052407`), minSdk 34, targetSdk 35.
Die Basis-APK stammt per ADB vom POCO X7 Pro. SHA-256:
`1835c75c12f03a3282ecc02dae87c3ee5da2cd16a7f834e584a3907cadacf8c7`.
REA mit JADX 0.7.1 meldete 6.983 Klassen und 4.353 Ressourceneinträge.
Das Paket-Evidence ist `ev_610418417446ecd01d71f2efc69eb73f6b75f8b5cd84b69f15b7cb03955f0218`.
Der lokale Evidence-Checkpoint liegt unter
`/tmp/opencode/poco-launcher/rea-evidence.json`.

| Bereich | Statisch im POCO-Paket belegt | Umsetzung in HyperLaunch |
| --- | --- | --- |
| Startseiten und Dock | `Workspace.beforeSnapToScreen` übergibt die Zielseite an die Vorschau. `DeviceConfig.calHotseatMaxCount` liefert fünf Plätze bzw. vier im Seniorenmodus. Evidence: `ev_3a3a2d402b1d3517f7fb7b9ee391728a93f6dbf4c700155004b1a3127c31060a`, `ev_661328a4fa0c67c09b95f0cfe65cfe00aac92267f1b1485f4d55f9122f14f014`. | Mehrere Seiten, verschiebbare Rasterfelder und fünf Dock-Plätze. |
| Gesten | `AllAppsTransitionController.onDrag` erfasst Drag-Zustand und -Wert. `LauncherGestureController.getPullDownGesture(Context)` delegiert die Abwärtsgeste an den aktuellen Launcher-Modus. Evidence: `ev_8bbf2e9141d89b5073adb790447accc40e98f5bba7dadf48d97d6bc0c5f764f6`, `ev_2cfb938499281cbaf2adb90be166e609638259fb206ca8bfe73683850ee3dc36`. | Hoch für Schublade, runter für lokale Suche, horizontal für Seitenwechsel. Eigene Slint-Schwellwerte und Animation. |
| Kategorien und Empfehlungen | `AllAppsCategoryListContainer.buildSortCategoryList` verwendet verfügbare Profile, optional zusätzliche Kategorien und einen Sortierer. `AppInfoLaunchCountComparator.compare` priorisiert Nutzungshäufigkeit und letzte Nutzung; es gibt eigene POCO-Vorgaben für noch nie gestartete Apps. Evidence: `ev_1c4f95b65e270546b1740f67caf12be5b78c03ddecc2d16c2999179964f00ac6`, `ev_1a07819f61fba22ea9b71769d970ade85ad687916203bec24c0e3dc27a609414`. | Eigene Kategorien, Android-App-Kategorien, Privat-/Arbeit-Filter und Empfehlungen aus lokalen Launcher-Starts. |
| Suche und Schnellscrollen | `DefaultAppSearchAlgorithm.getTitleMatchResult` durchsucht App-Namen und nutzt bei chinesischer Sprache zusätzlich Pinyin. `AllAppsRecyclerView.scrollToPositionAtProgress` findet eine Buchstabensektion und gibt ihren Namen zurück. Evidence: `ev_e8f505ff8b7c5bd10a4820947c8c379b3c06f57f2e495733c0640324bbb7a64d`, `ev_3244e1b434da158c9a3392447621f2ca1494281e57aaaf640f6baa2fd617c159`. | Lokale Suche über normalisierte Namen und Paketnamen. Seitlicher Buchstabenindex springt zur ersten passenden Rasterzeile. |
| Schubladenhintergrund | `AllAppsSettingHelper.getSavedColorMode` kennt Hell, Dunkel und System; `getBackgroundAlpha` begrenzt die Deckkraft auf 0–255 (Standard 255). Evidence: `ev_a002f8338ad6d705d5ed5faba1e057a9c1d4f51f3e3af81df7aa9313e9073273`, `ev_2c0a519b7b7abbba513ee624504bfdd5e06acc43c4e3d5995aa63294a8a12d53`. | System, Dunkel, Hell und Blau; Deckkraft 0–100 % mit Vorschau. |
| Versteckte Apps und Ordner | `AlphabeticalAppsList.sortApps` filtert versteckte Apps vor der Sortierung. `HideAppsContainerView` delegiert an die aktive Teilansicht. Die Klassenliste enthält Varianten für 2×2-Ordner-Vorschauen. Evidence: `ev_407e789438930bd9fb2485b5bdab00f16e55a888736864288ce71a0173d32db5`, `ev_41589f339fbf76f64b00237de177999d948198f929eaf382dca14e05ef393de9`, `ev_9d9eeace1bd8e655f79dd4ac43390e20805f0fafb78def3036cbf591998ae2cd`. | Filter in Startseiten, Suche, Ordnern und Dock; gesonderte Ansicht nach Bestätigung der Gerätesperre. Eigene farbige Ordner mit Vorschau aus bis zu vier Icons. |
| Benachrichtigungen und Systemübersicht | `NotificationListener.onNotificationPosted` übergibt Ereignisse an einen Worker. Das Manifest deklariert `TouchInteractionService` für `QUICKSTEP_SERVICE` mit `android.permission.STATUS_BAR_SERVICE`. Evidence: `ev_bbf11641d54697046d465d4b3f28384e133b5453fdb410ffc59762a1585a8f54`, Paket-Evidence oben. | Optionale Benachrichtigungspunkte über die öffentliche Listener-API. Die Systemübersicht bleibt bei HyperOS. |

Die Befunde beziehen sich auf die statisch untersuchte Basis-APK. Gerätespezifische
Voreinstellungen, MIUI-Systemdienste und nicht untersuchte Pfade können das
tatsächliche POCO-Verhalten beeinflussen. Genaue Gestenschwellen und
Ressourcenvorgaben wurden nicht aus der APK übernommen.

## Geräteprüfung von HyperLaunch

Auf dem POCO X7 Pro wurden das Update über die vorhandene Installation, die
Übernahme des alten Layouts und der Aufruf über die echte Home-Taste mit
HyperLaunch als vorübergehender Standard-Start-App verifiziert. Getestet wurden
außerdem Wischsuche mit sichtbarem Eingabefeld, Schnellscrollen, eine eigene
Kategorie mit App-Zuordnung, Drag-and-drop zwischen Raster und Dock, App-Start
über das Dock, Ordner samt Inhalt nach einem Neustart sowie Farbe und Deckkraft
der Schublade. Die Android-Abfrage für versteckte Apps wurde aufgerufen und
abgebrochen; eine erfolgreiche Entsperrung wurde nicht durchgeführt.
