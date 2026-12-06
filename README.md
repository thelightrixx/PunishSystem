# PunishSystem v4.6.1

PunishSystem verwaltet die Moderation eines Minecraft-Netzwerks mit Velocity und Paper/Purpur. Auf dem Proxy liegen Befehle, Konfiguration und Strafdaten. Eine Bridge auf jedem Backend setzt die Strafen durch und ergänzt Menüs, Chatfilter und PlaceholderAPI.

Du kannst Bans, Mutes, Timeouts und weitere Strafen global oder für einzelne Server vergeben. Reports, Fallnotizen und Beweise lassen sich in Moderationsfällen zusammenführen. Ein Strafkatalog hilft bei wiederholten Verstößen; VPN-Schutz, Chatfilter und Discord-Meldungen sind ebenfalls enthalten.

## Einrichten

| Einsatzort | Voraussetzung | JAR-Endung |
|---|---|---|
| Proxy | Velocity ab 3.4.0, Java 21 | `velocity.jar` |
| Backend | Paper/Purpur 1.21.x, Java 21 | `bridge-1.21.jar` |
| Backend | Paper/Purpur 26.1, Java 25 | `bridge.jar` |

Installiere die Proxy-JAR und je Backend genau eine Bridge, jeweils in derselben Version. Die Bridge ist kein eigenständiges Moderationsplugin. Folia wird nicht unterstützt.

Die 1.21-Bridge behält ihre bisherige API-Kennung `1.21` und wird gegen Paper 1.21.8 gebaut.

Richte zuerst den Speicher auf dem Proxy ein: MySQL ab 8.4 ist die Vorgabe, YAML eine Alternative. Danach braucht jede Bridge ein eigenes Tunnel-Secret, das auf Proxy und Backend übereinstimmt. Die [Installation](docs/index.html#/installation) enthält alle Dateipfade und Beispiele. Mit `/punish-setup check` und `/punish-diagnostics` prüfst du die Einrichtung.

## Benutzen

Strafvorlagen kannst du mit `/punish <Spieler> <Vorlage> [Text]` oder `/ps <Spieler> <Vorlage> [Text]` ausführen. Beide Aufrufe verwenden dieselben Rechte und TAB-Vorschläge.

Der [Schnellstart](docs/index.html#/schnellstart) führt durch einen Moderationsfall: Spielerakte prüfen, passende Strafe mit Geltungsbereich vergeben, Ergebnis kontrollieren und die Strafe wieder aufheben. Die [Befehlsreferenz](docs/index.html#/befehle) enthält Syntax, Rechte und Beispiele.

## Betrieb und Updates

v4.6.1 setzt die Audit-Korrekturen um: GUI-Aktionen stammen ausschließlich aus dem Menü, Platzhalter bleiben je Betrachter getrennt, beschädigte YAML-Dateien gehen in den Sicherungspfad, Strafschreibungen innerhalb einer Transaktion bestätigt der Commit oder nimmt sie zurück, sehr hohe Verstoß-Punkte sättigen statt negativ zu werden, und Tunnel- sowie GUI-Pakete beachten die Grenze des Plugin-Kanals. Proxy und alle Bridges gemeinsam aktualisieren: Protokoll v8, Befehle und Datenformate bleiben gegenüber v4.6.0 unverändert. Wer seit v4.5.0 von einer einteiligen `config.yml` migriert hat, prüft `strafkatalog` und `discord` in `config/general.yml` und holt fehlende Abschnitte aus `config.yml.vor-config-split.bak` zurück. Die vollständigen Änderungen stehen im [Changelog](docs/index.html#/changelog/v4-6-1).

Der optionale verschlüsselte Direkttunnel verbindet jede Bridge dauerhaft mit dem Proxy. Damit funktionieren HELLO, Straf-, Text- und Modell-Sync sowie die zusätzliche Update-Verteilung auch auf leeren Backends. Aktiviere `netzwerk.direkt` auf beiden Seiten, setze Host/Port und auf der Bridge den kanonischen Servernamen; siehe [Einrichtung](docs/index.html#/config-general/direkttunnel). Standardmäßig bleibt er ausgeschaltet. Der Rückfallweg über Plugin-Messages benötigt weiterhin einen Spieler. Reguläre HELLO-Refreshs erscheinen nur im Debug-Log.

Backends laden stabile Updates unabhängig davon selbst per HTTPS von GitHub und bereiten ihre passende JAR für den nächsten Neustart vor. Die lokalen Schalter stehen unter `backend-update`; `auto-download: false` schaltet eigene Downloads ab. Der Proxy verwendet `/punish-update apply confirm` und einen eingerichteten Start-Hook. Download und Transferquittung bestätigen die bereitgestellte Datei; aktiv wird die neue Version erst nach einem regulären Neustart. Lies dafür [Betrieb und Updates](docs/index.html#/betrieb).

<!-- SHARED:readme-update-note -->
Lies vor einem Update den [Changelog](docs/index.html#/changelog). [Speicherung und Sicherungen](docs/index.html#/speicher) nennt die zusammengehörigen Daten; [Betrieb und Updates](docs/index.html#/betrieb) beschreibt Vorbereitung, Neustart und Wiederherstellung.
<!-- /SHARED:readme-update-note -->

## Nachlesen

Das [Online-Handbuch](https://thelightrixx.github.io/PunishSystem/) enthält dieselben Inhalte wie die lokale Datei.

<!-- SHARED:readme-help -->
Die lokale Datei [docs/index.html](docs/index.html) enthält Inhalte, Suche, Schriften und Beispiele. Sie funktioniert offline und lässt sich über den Browser drucken. Downloads und externe Referenzen brauchen eine Internetverbindung.

Direkt zu [Installation](docs/index.html#/installation), [Schnellstart](docs/index.html#/schnellstart), [Befehlen](docs/index.html#/befehle), [Berechtigungen](docs/index.html#/rechte), [Konfiguration](docs/index.html#/config-uebersicht), [Fehlerbehebung](docs/index.html#/fehlerbehebung) und [Entwicklung](docs/index.html#/projektstandard).
<!-- /SHARED:readme-help -->

## Download und eigener Build

Im [Release v4.6.1](https://github.com/thelightrixx/PunishSystem/releases/tag/v4.6.1) findest du die JARs und `SHA256SUMS.txt`. Prüfe den Hash der gewählten Datei vor der Installation. Der [Auditbericht](docs/audit-v4.6.1.md) enthält Befunde, Nachweise und Grenzen der Prüfung.

<!-- SHARED:readme-build -->
Zum Bauen brauchst du JDK 25 oder neuer und Python ab 3.10. Unter Windows führt `build_all_jars.bat nobump ci` alle Prüfungen aus und stellt die Ergebnisse in `dist/` bereit. Maven wird gefunden oder als Version 3.9.11 heruntergeladen. Die [Entwicklungsanleitung](docs/index.html#/projektstandard) beschreibt auch den Build unter Linux und macOS. Ein Build erhöht keine Versionsnummer.
<!-- /SHARED:readme-build -->

## Lizenz

Plugin und Quellcode: [MIT](LICENSE). Die Lizenzhinweise der Handbuchschriften liegen unter [docs/licenses/](docs/licenses/). Die vollständigen Texte sind im [Handbuch](docs/index.html#/lizenz) auch offline enthalten.
