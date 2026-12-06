# Code-Audit v4.6.1

Beginn und Abschluss: 06.12.2026. Ausgangspunkt: `3fa8f59` (`main`, v4.6.0) mit
28 uncommitteten Änderungen aus einem vorangegangenen Audit-Lauf.

## Herkunft der uncommitteten Änderungen

Alle 28 Dateien wurden am 06.12.2026 zwischen 12:10 und 12:18 Uhr geändert, also nach
dem letzten Commit (11:54) und nach der v4.6.0-Veröffentlichung. Es handelte sich um
einen Härtungsdurchlauf mit Direktfixes (Null-Schutz, Grenzen, Nebenläufigkeit, Tests),
nicht um Dokumentationspflege. Die Änderungen wurden vollständig gelesen, auf
Regressionen geprüft und in v4.6.1 übernommen.

## Umfang

Fünf parallele Prüfungen mit getrennten Bereichen: Speicher und Netz, Befehle und
Dienste, Velocity, Bridge samt 1.21-Variante sowie Werkzeuge und Handbuch. Den
Querschnittsvergleich der 28 uncommitteten Änderungen habe ich anschließend selbst
gemacht. Die 227 Produktionsquelldateien und ihre Tests wurden bereichsweise geprüft,
die als kritisch eingestuften Abläufe vollständig gelesen. Der vollständige Build
führte alle Testsuiten aus.

## Befunde und Korrekturen

| Schwere | Befund | Korrektur |
| --- | --- | --- |
| Blockierend | `scripts/standard.json` passte nach `3fa8f59` nicht mehr zu `project_tools.py` und der Handbuchoberfläche; `check-standard.py` brach ab und damit auch jeder Build. | Referenz aus dem aktuellen Stand neu erzeugt. |
| Hoch | Punktesummen konnten im Fehlerpfad (`VerstossService`) durch `int`-Überlauf negativ werden; der Auto-Bann wurde dann stillschweigend übersprungen. | Sättigung bei `Integer.MAX_VALUE`, getrennte Zählerlesung, eigener Schutz um die Konfigurationsabfrage, Regressionstest. |
| Mittel | Katalogseiten enthielten 54 Einträge, sichtbar sind aber nur die Slots 0–44; neun Einträge je Seite waren nicht erreichbar. | Seitengröße 45, Test angepasst. |
| Mittel | Changelog-Prüfung validierte nur Überschriften mit `class="cl-entry"`; ein Eintrag ohne Klasse wäre im Filter unsichtbar gewesen. | Jede Changelog-Überschrift braucht `cl-entry` und Anker; Test ergänzt. |
| Mittel | Verstöße ohne gespeicherte Stufe warfen in der GUI-Statusliste eine `NullPointerException` und brachen die restliche Liste ab. | Fehlende Stufe wird leer angezeigt. |
| Niedrig | `LinkageError` (fehlende native ONNX-Bibliothek) wurde nur beim Laden behandelt, nicht bei der Bewertung. | Wird als `ChatfilterAusfall` behandelt. |
| Niedrig | Die Größenprüfung vor dem Tunnelversand nutzte das ungerahmte Paket statt der tatsächlich gesendeten Bytes. | Prüfung auf das fertige Paket. |
| Niedrig | `TextVerteilung.laden()` konnte parallel zu einem laufenden Schreibvorgang eine halb geschriebene Wortliste einlesen. | Ebenfalls synchronisiert. |
| Niedrig | `check-standard.py` meldete Abweichungen als Traceback statt als Meldung. | Fehlerausgabe wie bei den übrigen Werkzeugen. |

## Bewusst nicht geändert

- Die Größenprüfung für Voll-Syncs gilt weiterhin auch bei aktivem Direkttunnel. Das
  kostet dort Tempo, verhindert aber keinen Datenabgleich und bleibt konservativ.
- Ein Speicherfehler beim Commit einer Ban-Transaktion erscheint als allgemeine
  Fehlermeldung statt als ban-spezifische. Die Daten werden korrekt zurückgenommen.
- Der Modell-Sync schreibt Blöcke im Serverthread; das ist bestehendes Verhalten und
  war nicht Teil dieses Auftrags.

## Prüfungen und Grenzen

Ausgeführt wurden der vollständige Build über `build_all_jars.bat nobump ci`
(alle Module, Tests, Versions-, Handbuch- und Vorlagenprüfung, JARs und
`SHA256SUMS.txt`) sowie die Werkzeugtests. Es gab keinen Test auf einem laufenden
Minecraft-Server; GUI, Tunnel und Migration wurden durch die vorhandenen und neuen
Unit-/Regressionstests abgedeckt, nicht im Spiel.
