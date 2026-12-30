<img align="right" src="docs/logo.svg" width="72" height="72" alt="">

# PunishSystem v4.8.0-beta.2

[![Build](https://github.com/thelightrixx/PunishSystem/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/thelightrixx/PunishSystem/actions/workflows/build.yml)
[![Lizenz MIT](https://img.shields.io/badge/Lizenz-MIT-cb2d3e)](LICENSE)

**[Download](https://github.com/thelightrixx/PunishSystem/releases/tag/v4.8.0-beta.2) · [Handbuch](https://thelightrixx.github.io/PunishSystem/) · [Changelog](https://thelightrixx.github.io/PunishSystem/#/changelog)**

Mit PunishSystem verwaltest du Bans, Mutes und Timeouts für einzelne Minecraft-Server oder dein gesamtes Velocity-Netzwerk. Dein Team kann Reports, Notizen und Beweise zu einem Fall bündeln und bei wiederholten Verstößen Strafvorlagen nutzen.

## Einrichten

| Server | Java | Passende JAR-Endung |
|---|---|---|
| Velocity ab 3.4.0 | 21 | `velocity.jar` |
| Paper oder Purpur 1.21.x | 21 | `bridge-1.21.jar` |
| Paper oder Purpur 26.1 | 25 | `bridge.jar` |

1. Prüfe die Downloads mit `SHA256SUMS.txt`. Installiere die Proxy-JAR auf Velocity und genau eine passende Bridge pro Backend. Alle JARs müssen dieselbe Version haben. Folia wird nicht unterstützt.
2. Richte auf dem Proxy MySQL ab 8.4 ein. Vergib pro Bridge ein eigenes Tunnel-Secret und trage es auf beiden Seiten ein.
3. Prüfe die [Installation](https://thelightrixx.github.io/PunishSystem/#/installation) mit `/punish-setup check` und `/punish-diagnostics`.

## Benutzen

Mit `punish.gui` öffnest du über `/punish` den [Befehlsbaukasten](https://thelightrixx.github.io/PunishSystem/#/gui). `/ps Alex` trägt den Namen ein. Wähle eine Aktion und prüfe vor dem Bestätigen, wen sie wie lange und auf welchen Servern betrifft. Reports und Fälle findest du unter „Werkzeuge“. `/punish-dossier Alex` öffnet die Spielerakte.

Für die Dialoge brauchst du Paper oder Purpur ab 1.21.8 bzw. 26.1 und einen passenden Java-Client. `/punish-gui` öffnet das klassische Menü. Die Vorlagenliste erreichst du mit `/punish-vorlagen`.

Mit `/punish <Spieler> <Vorlage> [Text]` oder kurz `/ps <Spieler> <Vorlage> [Text]` wendest du eine Strafvorlage an. Der [Schnellstart](https://thelightrixx.github.io/PunishSystem/#/schnellstart) zeigt, wie du die Spielerakte prüfst, den Geltungsbereich wählst und eine Strafe wieder aufhebst.

## Betrieb und Updates

<!-- SHARED:readme-update-note -->
Lies vor dem Update den Changelog. Sichere die JARs, die Plugin- und Update-Ordner und gegebenenfalls die Datenbank.
<!-- /SHARED:readme-update-note -->

**Beta testen** Diese Vorabversion ist für ein Testnetz gedacht. [Stabilen Release herunterladen](https://github.com/thelightrixx/PunishSystem/releases/latest). Sichere auch die Datenbank und ersetze Proxy und Bridges gemeinsam. Prüfe danach mit `/punish-diagnostics` und `/punish-update status` die Verbindungen und Versionen. Für weitere Betas setze am Testproxy `update.channel` in `general.yml` auf `Beta`. Die Vorgabe bleibt `Release`.

[Update-Anleitung](https://thelightrixx.github.io/PunishSystem/#/betrieb) · [Sicherungen](https://thelightrixx.github.io/PunishSystem/#/speicher) · [Direkttunnel](https://thelightrixx.github.io/PunishSystem/#/config-general/direkttunnel)

## Nachlesen

[Befehle](https://thelightrixx.github.io/PunishSystem/#/befehle) · [Berechtigungen](https://thelightrixx.github.io/PunishSystem/#/rechte) · [Konfiguration](https://thelightrixx.github.io/PunishSystem/#/config-uebersicht) · [Chatfilter](https://thelightrixx.github.io/PunishSystem/#/chatfilter) · [Fehlerbehebung](https://thelightrixx.github.io/PunishSystem/#/fehlerbehebung)

<!-- SHARED:readme-help -->
Öffne nach dem Download des Quellcodes [docs/index.html](docs/index.html) im Browser, um das Handbuch offline zu durchsuchen oder zu drucken.
<!-- /SHARED:readme-help -->

## Download und eigener Build

Die [fertigen JARs und Prüfsummen](https://github.com/thelightrixx/PunishSystem/releases/latest) findest du im neuesten stabilen Release.

<details>
<summary>Quellcode bauen und testen</summary>

<!-- SHARED:readme-build -->
Du brauchst JDK 25 oder neuer und Python ab 3.10. Führe die Befehle im Hauptverzeichnis aus.

| Ziel | Befehl |
|---|---|
| Vollständiger Build mit Ausgabe in `dist/` unter Windows | `.\scripts\build_all_jars.bat nobump ci` |
| Maven unter Windows | `.\scripts\mvnw.cmd clean verify` |
| Maven unter Linux oder macOS | `./scripts/mvnw clean verify` |

Der Wrapper lädt und prüft Maven beim ersten Aufruf. Die Versionsnummer bleibt beim Build unverändert.
<!-- /SHARED:readme-build -->

Unter [modules/](modules/) liegen die gemeinsame Logik (`common`), der Proxy (`velocity`) und die Backends (`bridge` und `bridge-1.21`). Die 1.21-Bridge nutzt die gemeinsamen Bridge-Quellen und wird gegen Paper 1.21.8 mit der API-Kennung `1.21` gebaut.

Für PMD und Testabdeckung nutze `./scripts/mvnw -Pcoverage clean verify` oder unter Windows `.\scripts\build.ps1 -Coverage`. Die Berichte liegen unter `modules/<Modul>/target/site/jacoco/` und `modules/<Modul>/target/pmd.xml`.

</details>

<details>
<summary>MySQL und Chatfilter testen</summary>

**Die Datenbanktests leeren Tabellen.** Verwende mit `PUNISH_IT_*` nur eine leere, isolierte Testdatenbank. Die Linux-CI startet MySQL 8.4 im eigenen Container. Lokal brauchst du Docker, Bash, Python, OpenSSL, curl und sha256sum.

```bash
RUNNER_TEMP="$(mktemp -d)" bash scripts/mysql-ci.sh
```

Die CI prüft die Tokenisierung mit dem Referenzvokabular und führt kleine ONNX-Testmodelle aus. Für externe Modelle setze `PUNISH_CHATFILTER_MODELL` und `PUNISH_CHATFILTER_VOCAB` auf lokale Dateipfade. Beachte die Lizenzhinweise im [Downloadskript](scripts/chatfilter-modell-laden.ps1).

</details>

<details>
<summary>Build-Ausgabe bei einer verbliebenen Sperre prüfen</summary>

Wenn der Build die Ausgabe bereits ausgetauscht hat und `release.lock` bestehen bleibt, nennt er beide Pfade. In `dist/` liegt die neue Ausgabe. Der Sicherungsordner kann `previous-dist` und die vorherigen lokalen JARs enthalten. Löse die Sperre erst, wenn kein Build mehr Dateien übergibt. Stelle bei einer Wiederherstellung alle zusammengehörigen Dateien gemeinsam wieder her.

</details>

## Lizenz

[MIT](LICENSE) · [Schriftlizenzen](docs/licenses/)
