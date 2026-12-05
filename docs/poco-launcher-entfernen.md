# POCO Launcher auf dem Xiaomi entfernen

Stand: 2026-12-03. Getestet auf einem POCO X7 Pro mit HyperOS und
`com.mi.android.globallauncher` in Version `RELEASE-6.01.05.2407-06081949`.

## Ergebnis

HyperLaunch ist als Standard-Start-App eingerichtet. Der POCO Launcher wurde für
Nutzer 0 entfernt; nach einem Neustart startet HyperLaunch automatisch. Das
Systemabbild unter `/product/priv-app/MiLauncherGlobal` bleibt unverändert. Die
Entfernung ist deshalb reversibel und überlebt einen Neustart, ist aber kein
physisches Löschen aus der Firmware.

**Warnung:** Ohne den POCO Launcher funktioniert dessen
„Letzte Apps“-Übersicht nicht mehr. Auch die bisher vom POCO Launcher gehosteten
Widgets entfallen. Home, Zurück, App-Start und die Android-Navigation bleiben
nutzbar. Der Verlust von Recents wurde vor dem Entfernen ausdrücklich bestätigt.

## Voraussetzungen

- HyperLaunch ist installiert.
- USB-Debugging ist aktiv.
- HyperLaunch soll als Standard-Start-App gesetzt sein.

## Entfernen

```bash
adb shell cmd role add-role-holder --user 0 android.app.role.HOME com.hyperlauncher.app
adb shell pm uninstall -k --user 0 com.mi.android.globallauncher
```

`-k` erhält die Daten des POCO Launchers für eine mögliche Wiederherstellung.
Ein zusätzliches `pm disable-user` ist auf diesem Systempaket nicht erforderlich
und scheitert hier mit `SecurityException: Cannot disable system packages`.

## Prüfen

```bash
adb shell cmd role get-role-holders --user 0 android.app.role.HOME
adb shell pm path com.mi.android.globallauncher
adb reboot
```

Erwartung:

- Als HOME-Rolle wird `com.hyperlauncher.app` ausgegeben.
- `pm path` liefert für den POCO Launcher keine APK mehr.
- Nach dem Neustart ist HyperLaunch die sichtbare Start-App.

Auf dem Testgerät waren zusätzlich `topResumedActivity` und der Prozess
`com.hyperlauncher.app` nach dem Neustart aktiv.

## Wiederherstellen

Falls der POCO Launcher doch wieder benötigt wird:

```bash
adb shell pm install-existing com.mi.android.globallauncher
```

Optional kann der POCO Launcher wieder als Standard gesetzt werden:

```bash
adb shell cmd role add-role-holder --user 0 android.app.role.HOME com.mi.android.globallauncher
```

Danach funktioniert auch die POCO-Übersicht für „Letzte Apps“ wieder.
