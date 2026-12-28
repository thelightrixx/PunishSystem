# PunishSystem v4.7.1

PunishSystem moderiert ein Minecraft-Netzwerk mit Velocity und Paper oder Purpur. Der Proxy verwaltet Befehle, Konfiguration und Strafdaten; je eine Bridge auf den Backends setzt die Strafen durch und ergänzt Menüs, Chatfilter und PlaceholderAPI.

Bans, Mutes, Timeouts und weitere Strafen gelten global oder für einzelne Server. Reports, Fallnotizen und Beweise lassen sich in Moderationsfällen zusammenführen. Ein Strafkatalog hilft bei wiederholten Verstößen; VPN-Schutz, Chatfilter und Discord-Meldungen sind ebenfalls enthalten.

## Einrichten

| Einsatzort | Voraussetzung | JAR-Endung |
|---|---|---|
| Proxy | Velocity ab 3.4.0, Java 21 | `velocity.jar` |
| Backend | Paper/Purpur 1.21.x, Java 21 | `bridge-1.21.jar` |
| Backend | Paper/Purpur 26.1, Java 25 | `bridge.jar` |

Installiere die Proxy-JAR und auf jedem Backend genau eine Bridge, alle in derselben Version. Die Bridge ist kein eigenständiges Moderationsplugin. Folia wird nicht unterstützt.

Die 1.21-Bridge behält ihre bisherige API-Kennung `1.21` und wird gegen Paper 1.21.8 gebaut.

Beide Bridge-JARs enthalten die optionale ONNX-Laufzeit für Linux und Windows auf x64. Nutze unter Linux ARM64 oder macOS den [Chatfilter](docs/index.html#/chatfilter/einrichten) mit Wortliste.

Richte zuerst den Speicher auf dem Proxy ein: Verwende für Netzwerke MySQL ab 8.4. Der ältere YAML-Modus ist veraltet und für Einzelserver weiterhin nutzbar. Jede Bridge braucht ein eigenes Tunnel-Secret, das auf Proxy und Backend übereinstimmt. Die [Installation](docs/index.html#/installation) enthält alle Dateipfade und Beispiele. Mit `/punish-setup check` und `/punish-diagnostics` prüfst du die Einrichtung.

## Benutzen

Strafvorlagen kannst du mit `/punish <Spieler> <Vorlage> [Text]` oder `/ps <Spieler> <Vorlage> [Text]` ausführen. Beide Aufrufe verwenden dieselben Rechte und TAB-Vorschläge.

Der [Schnellstart](docs/index.html#/schnellstart) führt durch einen Moderationsfall: Spielerakte prüfen, passende Strafe mit Geltungsbereich vergeben, Ergebnis kontrollieren und die Strafe wieder aufheben. Die [Befehlsreferenz](docs/index.html#/befehle) enthält Syntax, Rechte und Beispiele.

## Betrieb und Updates

[v4.7.1](docs/index.html#/changelog/v4-7-1) prüft bei der Anmeldung einer Bridge den in Velocity registrierten Servernamen. Ist er nicht lesbar oder passt der angegebene Name nicht dazu, lehnt der Proxy die Anmeldung ab. Prüfe in diesem Fall die Servernamen in der Proxy- und Bridge-Konfiguration. Nach einem Update zeigt `/punish-update status`, welche Bridge die Datei bereitgestellt hat und welche Version tatsächlich läuft. Nutze die Menüs erst, wenn Proxy und Bridges gemeinsam aktualisiert sind. Bei IP- und Massenbefehlen mit Bestätigung brauchen auch Skripte zuerst eine Vorschau und müssen diese innerhalb von 60 Sekunden mit demselben Konto bestätigen.

Plane ein gemeinsames Wartungsfenster für Proxy und Bridges. Sichere vor dem Wechsel die installierten JARs, alle Plugin-Ordner, die Update-Ordner und bei MySQL die zugehörige Datenbank. Halte den Spielerzugang geschlossen, bis der Proxy den erwarteten Speicher und alle Backend-Verbindungen bestätigt. Bei einer unterbrochenen Migration zuerst die gemeldete Quelle und den Zielbestand prüfen. Bewahre die YAML-Dateien unverändert auf.

Der optionale verschlüsselte Direkttunnel hält jede Bridge mit dem Proxy verbunden. HELLO, Straf-, Text- und Modell-Sync sowie die zusätzliche Update-Verteilung funktionieren damit auch auf leeren Backends. Aktiviere `netzwerk.direkt` auf beiden Seiten, setze Host und Port und auf der Bridge den kanonischen Servernamen; siehe [Einrichtung](docs/index.html#/config-general/direkttunnel). Standardmäßig ist er aus. Der Rückfallweg über Plugin-Messages braucht weiterhin einen Spieler. Reguläre HELLO-Refreshs erscheinen nur im Debug-Log.

Backends laden stabile Updates selbst per HTTPS von GitHub und legen ihre passende JAR für den nächsten Neustart bereit. Die lokalen Schalter stehen unter `backend-update`; `auto-download: false` schaltet eigene Downloads ab. Am Proxy prüfst du mit `/punish-update check` das Angebot und bestätigst die eigene Vorschau mit `/punish-update confirm`. Der direkte Aufruf `/punish-update apply confirm` wählt das neueste zulässige Angebot. Prüfe die Vormerkungen mit `/punish-update status`. Der Linux-Start-Hook übernimmt die Proxy-JAR vor Java. Unter Windows tauschst du sie bei gestopptem Proxy manuell aus. Vergleiche nach dem Neustart die tatsächlich geladenen Versionen mit `/punish-diagnostics`. Lies dafür [Betrieb und Updates](docs/index.html#/betrieb).

<!-- SHARED:readme-update-note -->
Lies vor einem Update den [Changelog](docs/index.html#/changelog). [Speicherung und Sicherungen](docs/index.html#/speicher) nennt die zusammengehörigen Daten; [Betrieb und Updates](docs/index.html#/betrieb) beschreibt Vorbereitung, Neustart und Wiederherstellung.
<!-- /SHARED:readme-update-note -->

## Nachlesen

Das [Online-Handbuch](https://thelightrixx.github.io/PunishSystem/) enthält dieselben Inhalte wie die lokale Datei.

<!-- SHARED:readme-help -->
Die lokale Datei [docs/index.html](docs/index.html) enthält Inhalte, Suche, Schriften und Beispiele. Sie funktioniert offline und lässt sich über den Browser drucken. Downloads und externe Referenzen brauchen eine Internetverbindung.

Direkt zu den [ersten Schritten](docs/index.html#/schnellstart), [Befehlen](docs/index.html#/befehle), [Berechtigungen](docs/index.html#/rechte), [Konfigurationsdateien](docs/index.html#/config-uebersicht) und [Downloads](docs/index.html#/projektstandard). Für den Serverstart helfen die [Installation](docs/index.html#/installation) und die [Fehlerbehebung](docs/index.html#/fehlerbehebung).
<!-- /SHARED:readme-help -->

## Download und eigener Build

Die Java-Module liegen unter [modules/](modules/). [common](modules/common/) enthält die gemeinsame Logik, [velocity](modules/velocity/) den Proxy und [bridge](modules/bridge/) die Backend-Anbindung. [bridge-1.21](modules/bridge-1.21/) übernimmt die gemeinsamen Bridge-Quellen für Paper 1.21. Führe die Build-Befehle im Hauptverzeichnis aus.

Im [Release v4.7.1](https://github.com/thelightrixx/PunishSystem/releases/tag/v4.7.1) findest du die JARs und `SHA256SUMS.txt`. Prüfe den Hash der gewählten Datei vor der Installation.

<!-- SHARED:readme-build -->
Zum Bauen brauchst du JDK 25 oder neuer und Python ab 3.10. Unter Windows führt `.\scripts\build_all_jars.bat nobump ci` alle Prüfungen aus und stellt die Ergebnisse in `dist/` bereit. Unter Linux und macOS baust und testest du mit `./scripts/mvnw clean verify`, unter Windows auch mit `.\scripts\mvnw.cmd clean verify`. Der Wrapper lädt die festgelegte Maven-Version beim ersten Aufruf und prüft das Archiv. Ein Build erhöht keine Versionsnummer.
<!-- /SHARED:readme-build -->

Mit `./scripts/mvnw -Pcoverage clean verify` oder unter Windows mit `.\scripts\build.ps1 -Coverage` prüfst du zusätzlich PMD sowie Mindestwerte für Zeilen- und Zweigabdeckung pro Modul. Die Berichte liegen unter `modules/<Modul>/target/site/jacoco/` und `modules/<Modul>/target/pmd.xml`.

Die Linux-CI startet MySQL 8.4 in einem eigenen Container und prüft unter anderem die Migration, Verbindungsabbrüche und fehlende Rechte. Für einen lokalen Lauf mit Docker, Bash, Python, OpenSSL, curl und sha256sum verwende `RUNNER_TEMP="$(mktemp -d)" bash scripts/mysql-ci.sh`. **Die Datenbanktests leeren Tabellen.** Verwende für eigene Tests mit `PUNISH_IT_*` nur eine leere, isolierte Testdatenbank.

Die CI prüft die Tokenisierung mit dem Referenzvokabular und führt eigene kleine Testmodelle mit ONNX aus. Die zusätzlichen Tests des externen Modells benötigen lokale Pfade in `PUNISH_CHATFILTER_MODELL` und `PUNISH_CHATFILTER_VOCAB`. Beachte die Lizenzhinweise in `scripts/chatfilter-modell-laden.ps1`.

Falls die Ausgabe bereits ausgetauscht wurde und sich die Sperre nicht lösen lässt, nennt der Build beide Pfade. `dist/` enthält dann die neue Ausgabe. Im Sicherungsordner liegen gegebenenfalls `previous-dist` und die vorherigen lokalen JARs. Prüfe vor dem Auflösen von `release.lock`, dass kein Build mehr Dateien übergibt. Stelle bei einer Rückkehr die zusammengehörigen alten Dateien gemeinsam wieder her.

## Lizenz

Plugin und Quellcode: [MIT](LICENSE). Die Lizenzhinweise der Handbuchschriften liegen unter [docs/licenses/](docs/licenses/). Die vollständigen Texte sind im [Handbuch](docs/index.html#/lizenz) auch offline enthalten.
