# HyperLaunch-CLI

Die CLI ist Teil von HyperLaunch. Sie sendet JSON-Kommandos per ADB an den
Launcher auf dem Android-Gerät. Auf dem Rechner sind Python 3 und `adb`
erforderlich; auf dem Gerät muss eine HyperLaunch-Version mit Agenten-Schnittstelle
installiert sein. USB-Debugging bzw. die ADB-Verbindung muss freigegeben sein.

```bash
adb devices -l
./cli/hyperlaunch --open state
./cli/hyperlaunch apps Discord
./cli/hyperlaunch create-folder "Kommunikation" --page 2 --app Discord --app WhatsApp
./cli/hyperlaunch state --page 2
./cli/hyperlaunch go 2
./cli/hyperlaunch launch WhatsApp
```

Bei mehreren Geräten vor dem Kommando `--serial <Seriennummer>` angeben oder
`ANDROID_SERIAL` setzen. `--open` holt HyperLaunch bei Bedarf in den Vordergrund.
Ohne diese Option bleibt die gerade sichtbare App unverändert, wenn HyperLaunch
nicht im Vordergrund ist.

- `state` zeigt den aktiven Modus, das Dock und die aktuelle oder angegebene Seite.
  Seite und Feldnummern zählen ab 1. Im Schubladenmodus zeigt es das gespeicherte
  Startseitenlayout, auch wenn dieses ausgeblendet ist.
- `apps [Suchtext]` sucht sichtbare Apps nach Name oder Paket. `--limit` (1–100)
  und `--offset` steuern die Seiten der Ergebnisliste; `next_offset` enthält den
  nächsten Startpunkt.
- `go` und `create-folder` benötigen den Klassisch-Modus. `create-folder` kann
  eine bestehende Seite oder die unmittelbar nächste neue Seite verwenden.
  `--app` kann mehrfach angegeben werden. Ein identischer Auftrag für dieselbe
  Seite liefert den bestehenden Ordner zurück. Vorhandene Verknüpfungen bleiben
  an ihrem Platz.
- `launch` und `--app` akzeptieren exakte App-Namen, Paketnamen oder den
  eindeutigen `key` aus `apps`. Versteckte Apps sind über die CLI nicht zugänglich.

Ergebnisse stehen als JSON auf der Standardausgabe: `{"ok":true,"data":…}` oder
`{"ok":false,"code":"…","message":"…"}`. Der Exit-Code ist 0 bei Erfolg und 1 bei
einem Geräte- oder Kommandofehler (2 bei falscher CLI-Verwendung). Bei
`result_unknown` oder einem Transport-Timeout vor einem erneuten
Änderungsversuch den Zustand abfragen.

Die Android-Schnittstelle akzeptiert ausschließlich die ADB-Shell als Absender.
Kommandos werden wie die normalen UI-Aktionen im Slint-Thread verarbeitet.
