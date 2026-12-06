# Code-Audit v4.6.2

Beginn und Abschluss: 06.12.2026. Ausgangspunkt: `7cde382` (`main`, v4.6.1).

## Umfang

Zehn parallele Prüfungen mit getrennten Bereichen: Speicher, Dienste, Befehle und
Modell, Chatfilter und Netzwerk, Update-Logik, Velocity, beide Paper-Bridges,
Werkzeuge und CI sowie das Offline-Handbuch. Jeder Bereich wurde vollständig
gelesen; die Agenten haben belegte Defekte direkt behoben. Anschließend folgten
der Gesamtbuild und die Dokumentationsprüfung durch den Hauptlauf.

## Befunde und Korrekturen

| Schwere | Befund | Korrektur |
| --- | --- | --- |
| Hoch | Falsch typisierte YAML-Listenabschnitte wurden als leer gelesen; der nächste Speichervorgang hätte den Bestand überschrieben. | Fail-Closed-Prüfung in History-, Verstoß- und allen IP-Repositories; der bisherige Stand bleibt aktiv. |
| Hoch | `bridge-1.21` pflegt `PunishBridge` separat; die neuen Chatfilter-Schalter und die Diagnose fehlten dort, der gemeinsame Test wäre nicht kompilierbar gewesen. | Beide Bridge-Varianten angeglichen. |
| Mittel | Report-Zeile und `report_zaehler` wurden getrennt bestätigt; ein Zählerfehler konnte beide Stände auseinanderlaufen lassen. | Beide Schreibvorgänge in einer Transaktion. |
| Mittel | Die Auto-Bann-Neubewertung nach Pardon oder Bearbeitung zählte abgelaufene Verstöße mit. | Abgelaufene Verstöße werden vor der Bewertung entfernt. |
| Mittel | Ein Empfängerfehler brach die Zustellung eines Team-Broadcasts an alle weiteren Empfänger ab. | Jeder Empfänger wird einzeln behandelt und geloggt. |
| Mittel | Leere YAML-Einträge in VPN-Quellen wurden zu `"null"` und deaktivierten den Schutz beim Start. | Leere Einträge werden ignoriert. |
| Mittel | Als Text geschriebene Speicher-Schalter (`"true"`) deaktivierten Migration und MySQL-TLS stillschweigend. | Schalter lesen auch `true/false`, `yes/no`, `on/off` und `1/0`. |
| Mittel | Der Hangar-Abruf begrenzte nur die Antwortheader; ein hängender Körper blockierte den Update-Check. | Gesamtfrist über den vorhandenen begrenzten Download. |
| Mittel | Beim Shutdown übersprang eine Ausnahme die restliche Aufräumkette. | Jeder Schritt räumt unabhängig auf und loggt seinen Fehler. |
| Niedrig | TAB fand aktive Strafen hinter dem 50er-/25er-Limit nicht. | Präfixfilterung vor dem Sammeln, Regressionstests ergänzt. |
| Niedrig | Brigadier brach bei doppelten Aliasen die restliche Registrierung ab. | Aliase werden vor der Registrierung dedupliziert. |
| Niedrig | Grundkürzung schnitt Surrogatpaare mitten durch. | Kürzung an Code-Point-Grenzen. |
| Niedrig | Bearbeitung verschluckte ungültige `dauer=`-/`level=`-Angaben oder deutete Gründe als Dauer. | Nur explizite Felder werden geparst, ungültige Werte gemeldet. |
| Niedrig | GUI bot für Kick, Warn, Verstoß und Notiz eine wirkungslose Scope-Auswahl an. | Diese Aktionen führen direkt zur Bestätigung. |
| Niedrig | Persistierte Chatfilter-Schalter wurden nach einem Neustart nicht auf den Dienst angewendet. | Schalter werden beim Bau angewendet; Diagnose zeigt den Laufzeitzustand. |

## Bewusst nicht geändert

- Die MySQL-Integration wurde nicht gegen einen echten Datenbankserver geprüft;
  die Abläufe sind durch Mock- und Regressionstests abgedeckt.
- `PlayerCache.dauerhaftIp` entfernt bei einem Rollback neu angelegte Spielerzeilen
  in MySQL nicht. Über die derzeitigen Aufrufer werden keine neuen Zeilen angelegt;
  das Risiko bleibt latent.
- Eine einzelne GUI-Zeile oberhalb des Seitenbudgets könnte die Kanalgrenze
  überschreiten. Die aktuellen Feldlängen machen diesen Fall nicht erreichbar.
- Ein Speicherfehler beim Commit einer Ban-Transaktion erscheint weiterhin als
  allgemeine Fehlermeldung; die Daten werden korrekt zurückgenommen.

## Dokumentation

Das Handbuch wurde gegen Befehle, Rechte, Konfigurationsschlüssel und Dateipfade
geprüft. Korrigiert wurden unter anderem der GUI-Ablauf ohne Scope, die Reichweite
der IP-Warnungen, die Schutzformulierung, fehlende Aliase, das Admin-Bündel und die
MySQL-Mindestversion. Neu ist der Abschnitt zu beschädigten YAML-Daten. Steife und
KI-typische Formulierungen wurden durch kurze, konkrete Sätze ersetzt. Der Changelog
zeigt die letzten drei Versionen offen; ältere Versionen lassen sich aufklappen,
ihre Inhalte bleiben vollständig erhalten.

## Prüfungen und Grenzen

Ausgeführt wurden der vollständige Build über `build_all_jars.bat nobump ci`
(alle Module, Tests, Versions-, Handbuch- und Vorlagenprüfung, JARs und
`SHA256SUMS.txt`) sowie die Werkzeugtests. Es gab keinen Test auf einem laufenden
Minecraft-Server. GUI, Tunnel, Migration und Update-Abläufe sind durch Unit- und
Regressionstests abgedeckt, nicht im Spiel.
