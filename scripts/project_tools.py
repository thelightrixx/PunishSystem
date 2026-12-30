"""Prüft Versionen, Handbuch und Release-Dateien nach der PunishSystem-Vorlage."""
from __future__ import annotations

import argparse
import hashlib
import html
from html.parser import HTMLParser
import io
import json
import os
from pathlib import Path
import re
import shutil
import stat
import subprocess
import sys
import tempfile
import uuid
from urllib.parse import unquote, urlsplit
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
NS = {"m": "http://maven.apache.org/POM/4.0.0"}
VERSION = re.compile(r"v(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)(?:-beta\.[1-9]\d*)?\Z")
SOURCE_MANIFEST = ".source-manifest.json"


def write_text(path: Path, text: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_name(path.name + "." + uuid.uuid4().hex + ".tmp")
    try:
        temporary.write_text(text, encoding="utf-8", newline="\n")
        temporary.replace(path)
    finally:
        temporary.unlink(missing_ok=True)


def project_path(root: Path, relative: str) -> Path:
    parts = relative.split("/")
    if any(not part or part.endswith((".", " ")) or re.search(r'[\\:<>|?*"\x00-\x1f]', part) for part in parts):
        raise ValueError("Ungültiger Projektpfad: " + relative)
    path = root
    for part in parts:
        path /= part
        try:
            attributes = path.lstat()
        except FileNotFoundError:
            continue
        if stat.S_ISLNK(attributes.st_mode) or (
                getattr(attributes, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT):
            raise ValueError("Projektpfad darf keinen Link oder Reparse Point enthalten: " + str(path))
    return path


def config(root: Path = ROOT) -> dict:
    settings = json.loads((root / "scripts/project.json").read_text(encoding="utf-8-sig"))
    if not re.fullmatch(r"[A-Za-z][A-Za-z0-9]*", settings.get("name", "")):
        raise ValueError("Ungültiger Projektname in scripts/project.json.")
    if not re.fullmatch(r"[A-Za-z0-9_.-]+/" + re.escape(settings["name"]), settings.get("repository", "")):
        raise ValueError("Projektname und Repository in scripts/project.json passen nicht zusammen.")
    artifacts = settings.get("artifacts", [])
    modules = [item.get("module", "") for item in artifacts]
    if not modules or len(set(modules)) != len(modules):
        raise ValueError("Die Artefaktliste fehlt oder enthält ein Modul mehrfach.")
    for item in artifacts:
        if not re.fullmatch(r"[a-z][a-z0-9.-]*", item["module"]) or item.get("metadata") not in {
            "plugin.yml", "paper-plugin.yml", "velocity-plugin.json"
        }:
            raise ValueError("Ungültiges Release-Modul oder Metadatenformat.")
    if any(not VERSION.fullmatch(v) for v in settings.get("retiredVersions", [])):
        raise ValueError("Zurückgezogene Versionen müssen vMajor.Minor.Patch entsprechen.")
    return settings


def version(root: Path = ROOT) -> str:
    value = ET.parse(root / "pom.xml").findtext("m:version", namespaces=NS)
    if value is None or VERSION.fullmatch(value) is None:
        raise ValueError("pom.xml muss eine Version im Format vMajor.Minor.Patch mit optionalem -beta.N enthalten.")
    return value


def field(text: str, key: str) -> str:
    match = re.search(r"(?m)^" + re.escape(key) + r":\s*([^\r\n#]+)", text)
    return match.group(1).strip().strip("\"'") if match else ""


def slug(text: str) -> str:
    text = text.lower().translate(str.maketrans({"ä": "ae", "ö": "oe", "ü": "ue", "ß": "ss"}))
    return re.sub(r"[^a-z0-9]+", "-", text).strip("-") or "abschnitt"


class Handbook(HTMLParser):
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.pages = {}
        self.ids = set()
        self.links = []
        self.errors = []
        self.external_assets = []
        self.targets = {}
        self.stack = []
        self.page = None
        self.references = []
        self.aliases = {}
        self.local_links = []
        self.anchor_aliases = {}

    def handle_starttag(self, tag, attributes):
        attrs = dict(attributes)
        node = {"tag": tag, "attrs": attrs, "text": [], "page": self.page, "position": self.getpos()}
        if tag not in {"area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr"}:
            self.stack.append(node)
        if attrs.get("id"):
            identifier = attrs["id"]
            if identifier in self.ids:
                self.errors.append("HTML-ID mehrfach vergeben: " + identifier)
            self.ids.add(identifier)
        if tag == "section" and "page" in attrs.get("class", "").split():
            identifier = attrs.get("data-id", "")
            if not re.fullmatch("[a-z0-9-]+", identifier) or identifier in self.pages:
                self.errors.append("Handbuchseite fehlt oder ist mehrfach vergeben: " + identifier)
            self.pages[identifier] = attrs.get("data-title", "")
            self.page = node["page"] = identifier
            self.targets.setdefault(identifier, [])
            self.anchor_aliases[identifier] = attrs.get("data-anchor-aliases", "").split()
            for alias in attrs.get("data-aliases", "").split():
                if not re.fullmatch("[a-z0-9-]+", alias) or alias in self.aliases:
                    self.errors.append("Ungültiger oder mehrfacher Kapitelalias: " + alias)
                self.aliases[alias] = identifier
        if self.page and (tag in {"h2", "h3", "details"} or "cmd-card" in attrs.get("class", "").split()):
            self.targets[self.page].append(node)
        if tag == "pre" and attrs.get("data-source"):
            self.references.append(node)
        if tag == "a" and attrs.get("href", "").startswith("#/"):
            self.links.append(attrs["href"][2:])
        if tag == "a" and attrs.get("href"):
            target = urlsplit(attrs["href"])
            if not target.scheme and not target.netloc and target.path:
                self.local_links.append(unquote(target.path))
        if tag in {"script", "img", "iframe", "audio", "video", "source"} and attrs.get("src"):
            if not attrs["src"].startswith("data:"):
                self.external_assets.append(attrs["src"])
        if tag == "link" and attrs.get("rel") == "stylesheet" and attrs.get("href"):
            self.external_assets.append(attrs["href"])

    def handle_startendtag(self, tag, attrs):
        self.handle_starttag(tag, attrs)
        self.handle_endtag(tag)

    def handle_data(self, data):
        for index, node in enumerate(self.stack):
            if node["tag"] == "details":
                if any(child["tag"] == "summary" for child in self.stack[index + 1:]):
                    node["text"].append(data)
            else:
                node["text"].append(data)

    def handle_endtag(self, tag):
        for index in range(len(self.stack) - 1, -1, -1):
            if self.stack[index]["tag"] == tag:
                del self.stack[index:]
                break
        self.page = next((n["page"] for n in reversed(self.stack) if n["tag"] == "section"), None)

    def anchors(self):
        """Die Oberfläche vergibt zuerst Überschriften-, dann Detail- und Befehlsanker."""
        result = {}
        for page, nodes in self.targets.items():
            used = result[page] = set()
            order = lambda n: 0 if n["tag"] in {"h2", "h3"} else 1 if n["tag"] == "details" else 2
            for node in sorted(nodes, key=order):
                attrs = node["attrs"]
                text = attrs.get("data-cmd", "").lstrip("/") if order(node) == 2 else "".join(node["text"])
                base = attrs.get("data-anchor") or slug(text or "eintrag")
                anchor, suffix = base, 2
                while anchor in used:
                    anchor, suffix = f"{base}-{suffix}", suffix + 1
                used.add(anchor)
                node["anchor"] = anchor
        for page, entries in self.anchor_aliases.items():
            seen = set()
            targets = set(result[page])
            for entry in entries:
                pair = entry.split(":")
                if (len(pair) != 2 or not re.fullmatch("[a-z0-9-]+", pair[0]) or
                        pair[0] in seen or pair[0] in result[page] or
                        (pair[1] and pair[1] not in targets)):
                    self.errors.append("Ungültige Abschnittsweiterleitung: " + entry)
                    continue
                seen.add(pair[0])
                result[page].add(pair[0])
        return result


def check_docs(root: Path = ROOT) -> int:
    name = config(root)["name"]
    source = (root / "docs/index.html").read_text(encoding="utf-8-sig")
    parser = Handbook()
    parser.feed(source)
    readme = (root / "README.md").read_text(encoding="utf-8-sig")
    parser.links.extend(re.findall(r'\]\(docs/index\.html#/(.*?)\)', readme))
    anchors = parser.anchors()
    missing = {"ueberblick", "installation", "schnellstart", "befehle", "betrieb", "changelog"} - parser.pages.keys()
    parser.errors += ["Handbuchseite fehlt: " + page for page in sorted(missing)]
    parser.errors += ["Kapitelalias kollidiert mit einer Seite: " + alias
                      for alias in parser.aliases if alias in parser.pages]
    for link in parser.links:
        parts = [unquote(part) for part in link.split("/")]
        parts[0] = parser.aliases.get(parts[0], parts[0])
        if len(parts) > 2 or parts[0] not in parser.pages or (len(parts) == 2 and parts[1] not in anchors[parts[0]]):
            parser.errors.append("Ungültiger Abschnittslink: #/" + link)
    for link in parser.local_links:
        path = root / "docs" / link
        if not path.resolve().is_relative_to((root / "docs").resolve()) or not path.is_file():
            parser.errors.append("Lokaler Handbuchverweis fehlt oder liegt außerhalb von docs/: " + link)
    parser.errors += ["Externe Handbuchressource: " + asset for asset in parser.external_assets]
    for identifier in ("searchBtn", "themeBtn", "sidebar", "main"):
        if identifier not in parser.ids:
            parser.errors.append("Bedienelement im Handbuch fehlt: " + identifier)
    if 'id="q"' not in source:
        parser.errors.append("Das Suchfeld im Handbuch fehlt.")
    if name + " Handbuch" not in source:
        parser.errors.append("Der Handbuchtitel passt nicht zum Projekt.")
    changelog_categories = set(re.findall(r"\{ id: '([a-z]+)', label: '[^']+' \}", source))
    changelog_categories.discard("alle")
    if len(changelog_categories) < 2:
        parser.errors.append("Changelog-Kategorien fehlen im Handbuch.")
    # Der Filter im Handbuch liest alle direkten h2-Einträge; ein Eintrag ohne
    # cl-entry oder Anker wäre dort nicht zuverlässig erreichbar.
    changelog = re.search(r'<section\b[^>]*data-id="changelog"[^>]*>(.*?)</section>', source, re.S)
    headers = re.findall(r'<h2\b[^>]*>', changelog[1]) if changelog else []
    for header in headers:
        anchor = re.search(r'data-anchor="([^"]*)"', header)
        version = anchor.group(1) if anchor else "ohne Anker"
        if 'class="cl-entry"' not in header or version == "ohne Anker" or not version.strip():
            parser.errors.append("Changelog-Eintrag " + version
                                 + " braucht class=\"cl-entry\" und data-anchor.")
            continue
        match = re.search(r'data-cats="([^"]*)"', header)
        if not match or not match.group(1).strip():
            parser.errors.append("Changelog-Version " + version + " ohne Kategorie.")
            continue
        cats = match.group(1).split()
        if len(set(cats)) != len(cats):
            parser.errors.append("Changelog-Version " + version + " nennt eine Kategorie mehrfach: " + " ".join(cats))
        if "alle" in cats:
            parser.errors.append("Changelog-Version " + version + " nutzt die Pseudo-Kategorie 'alle'.")
        unknown = [cat for cat in cats if cat not in changelog_categories and cat != "alle"]
        if unknown:
            parser.errors.append("Unbekannte Changelog-Kategorie in " + version + ": " + ", ".join(unknown))
    if re.search(r"@(?:VERSION|PAGES|STYLE|SCRIPT|YAML:[a-z]+)@", source):
        parser.errors.append("Nicht ersetzter Platzhalter im Handbuch.")
    if re.search(r"url\(\s*['\"]?https?://", source, re.IGNORECASE):
        parser.errors.append("Externe CSS-Ressource im Offline-Handbuch.")
    if re.search(r"@import\s", source, re.I):
        parser.errors.append("CSS-Import im Offline-Handbuch.")
    for path in (root / "README.md", root / "docs/index.html"):
        text = path.read_text(encoding="utf-8-sig")
        if "\ufffd" in text or re.search(r"(?:Ã[\u0080-\u00bf]|Â[\u0080-\u00bf]|â€)", text):
            parser.errors.append("Beschädigter UTF-8-Text in " + path.name)
    for node in parser.references:
        path = root / node["attrs"]["data-source"]
        if not path.resolve().is_relative_to(root.resolve()) or path.is_symlink() or not path.is_file():
            parser.errors.append("Konfigurationsquelle fehlt: " + str(path))
        elif "".join(node["text"]).strip() != path.read_text(encoding="utf-8-sig").strip():
            parser.errors.append("Veraltete Standardkonfiguration im Handbuch: " + str(path))
    if parser.errors:
        raise ValueError("\n".join(parser.errors))
    return len(parser.pages)


def latest_changelog_entry(source: str) -> tuple[str, str]:
    changelog = re.search(r'<section\b[^>]*data-id="changelog"[^>]*>(.*?)</section>', source, re.S)
    if changelog is None:
        raise ValueError("Der Changelog fehlt.")
    first = re.search(r'<h2\b[^>]*>(.*?)</h2>(.*?)(?=<h2\b|$)', changelog[1], re.S)
    if first is None:
        raise ValueError("Der aktuelle Release-Eintrag fehlt.")
    # Die Versionsmarke bleibt bei Überschriften mit zusätzlichem Titel eindeutig.
    label = re.search(r'<span\b[^>]*class="cl-ver"[^>]*>(.*?)</span>', first[1], re.S)
    heading = label[1] if label else first[1]
    return html.unescape(re.sub(r'<[^>]+>', '', heading)).strip(), first[2]


def check_versions(root: Path = ROOT, tag: str | None = None) -> str:
    settings = config(root)
    name = settings["name"]
    current = version(root)
    if current in settings.get("retiredVersions", []):
        raise ValueError("Diese Version wurde zurückgezogen und darf nicht erneut veröffentlicht werden: " + current)
    if tag is not None and tag != current:
        raise ValueError(f"Tag {tag} passt nicht zur Projektversion {current}.")
    modules = module_paths(root)
    for module in modules.values():
        pom = ET.parse(root / module / "pom.xml")
        if pom.findtext("m:parent/m:version", namespaces=NS) != current:
            raise ValueError("Abweichende Parent-Version in " + module)
        module_version = pom.findtext("m:version", namespaces=NS)
        if module_version and module_version != current:
            raise ValueError("Abweichende Modulversion in " + module)
    for item in settings["artifacts"]:
        if item["module"] not in modules:
            raise ValueError("Unbekanntes Release-Modul: " + item["module"])
    readme = (root / "README.md").read_text(encoding="utf-8-sig")
    docs = (root / "docs/index.html").read_text(encoding="utf-8-sig")
    entry_version, entry_body = latest_changelog_entry(docs)
    required = {
        "README heading": f"# {name} {current}" in readme.splitlines(),
        "README release link": f"https://github.com/{settings['repository']}/releases/tag/{current}" in readme,
        "handbook version": f'<span class="ver">{current}</span>' in docs,
        "neuester Changelog-Eintrag": entry_version == current,
        "local agent rules excluded": "AGENTS.md" in (root / ".gitignore").read_text(encoding="utf-8").splitlines(),
    }
    failures = [key for key, valid in required.items() if not valid]
    if failures:
        raise ValueError("Widersprüchliche Projektangaben: " + ", ".join(failures))
    date = re.search(r'<time\s+datetime="(\d{4}-\d{2}-\d{2})"', entry_body)
    if tag:
        from datetime import date as calendar_date
        if not date:
            raise ValueError("Im aktuellen Changelog-Eintrag fehlt das Veröffentlichungsdatum.")
        try:
            calendar_date.fromisoformat(date[1])
        except ValueError:
            raise ValueError("Ungültiges Veröffentlichungsdatum im Changelog.") from None
    return current


def module_paths(root: Path) -> dict[str, str]:
    """Ordnet stabile Modulnamen den Maven-Pfaden der jeweiligen Projektvorlage zu."""
    paths = {}
    for entry in ET.parse(root / "pom.xml").findall("m:modules/m:module", NS):
        relative = entry.text or ""
        name = relative.removeprefix("modules/")
        if not re.fullmatch(r"[a-z][a-z0-9.-]*", name) or name in paths:
            raise ValueError("Ungültige oder doppelte Modulpfade in pom.xml.")
        project_path(root, relative)
        paths[name] = relative
    return paths


def jar_path(root: Path, artifact: dict, current: str) -> Path:
    name = config(root)["name"]
    module = artifact["module"]
    return root / module_paths(root)[module] / "target" / f"{name}-{current}-{module}.jar"


def check_jar(path: Path, artifact: dict, current: str, settings: dict) -> dict:
    if not path.is_file():
        raise ValueError("Gebaute JAR fehlt: " + str(path))
    with zipfile.ZipFile(path) as archive:
        entries = archive.namelist()
        if len(entries) != len(set(entries)) or archive.testzip() is not None:
            raise ValueError("Beschädigte oder doppelte Archiveinträge in " + path.name)
        for entry in entries:
            parts = entry.replace("\\", "/").split("/")
            if entry.startswith(("/", "\\")) or ".." in parts or re.match(r"^[A-Za-z]:", entry):
                raise ValueError("Unsicherer Archivpfad in " + path.name + ": " + entry)
        metadata_name = artifact["metadata"]
        if metadata_name not in archive.namelist():
            raise ValueError(f"{path.name}: missing {metadata_name}")
        raw = archive.read(metadata_name).decode("utf-8")
        if metadata_name.endswith(".json"):
            metadata = json.loads(raw)
            actual_version = metadata.get("version")
            main = metadata.get("main")
            actual_name = metadata.get("name")
            if "pluginId" in artifact and metadata.get("id") != artifact["pluginId"]:
                raise ValueError(f"{path.name}: wrong plugin id.")
        else:
            actual_version, main, actual_name = (field(raw, key) for key in ("version", "main", "name"))
            expected_api = artifact.get("apiVersion", "1.21.8" if artifact["module"].endswith("1.21") else "26.1")
            if field(raw, "api-version") != expected_api:
                raise ValueError(f"{path.name}: wrong Paper API metadata (expected {expected_api}).")
        if actual_name != artifact.get("pluginName", settings["name"]) or actual_version != current:
            raise ValueError(f"{path.name}: wrong plugin identity/version ({actual_name}, {actual_version}).")
        if "mainClass" in artifact and main != artifact["mainClass"]:
            raise ValueError(f"{path.name}: unexpected plugin entry point {main}.")
        if not main or main.replace(".", "/") + ".class" not in archive.namelist():
            raise ValueError(f"{path.name}: missing plugin entry point {main}.")
        own_classes = [n for n in archive.namelist() if n.startswith("de/lightrixx/") and n.endswith(".class")]
        for entry in own_classes:
            data = archive.read(entry)
            if len(data) < 8 or data[:4] != b"\xca\xfe\xba\xbe" or int.from_bytes(data[6:8], "big") > 65:
                raise ValueError(f"{path.name}: invalid or newer-than-Java-21 class {entry}.")
        if any(n.startswith((".secrets/", ".git/")) or n == "AGENTS.md" for n in archive.namelist()):
            raise ValueError("Lokale Dateien sind versehentlich enthalten in " + path.name)
        for entry in settings.get("requiredEntries", []):
            if entry not in entries:
                raise ValueError(f"{path.name}: required entry is missing: {entry}")
        forbidden = tuple(settings.get("forbiddenPrefixes", [])) + ("org/bukkit/", "com/velocitypowered/", "org/junit/", "org/mockito/")
        if forbidden and any(entry.startswith(forbidden) for entry in entries):
            raise ValueError(f"{path.name}: unisolated platform, library or test classes.")
        for entry, expected in settings.get("libraryVersions", {}).items():
            if entry not in entries or archive.read(entry).decode("utf-8").strip() != expected:
                raise ValueError(f"{path.name}: incorrect embedded library version: {entry}")
    return {"file": path.name, "sha256": hashlib.sha256(path.read_bytes()).hexdigest(),
            "bytes": path.stat().st_size, "classes": len(own_classes)}


def check_jars(root: Path = ROOT, tag: str | None = None) -> list[dict]:
    current = check_versions(root, tag)
    settings = config(root)
    return [check_jar(jar_path(root, item, current), item, current, settings) for item in settings["artifacts"]]


class ReleaseText(HTMLParser):
    def __init__(self):
        super().__init__()
        self.parts = []

    def handle_starttag(self, tag, attrs):
        if tag in {"h2", "h3"}:
            self.parts.append("\n\n### ")
        if tag in {"p", "ul", "ol", "details"}:
            self.parts.append("\n\n")
        # Details und ihre Zusammenfassung sind eigene Abschnitte; sonst klebt
        # die Überschrift in der Release-Notiz am letzten Aufzählungspunkt.
        if tag == "summary":
            self.parts.append("\n\n### ")
        if tag == "li":
            self.parts.append("\n- ")
        if tag == "code":
            self.parts.append(chr(96))

    def handle_endtag(self, tag):
        if tag in {"h2", "h3", "summary", "details"}:
            self.parts.append("\n\n")
        if tag == "code":
            self.parts.append(chr(96))

    def handle_data(self, data):
        self.parts.append(re.sub(r"\s+", " ", data))


class ReleaseRecoveryError(OSError):
    """Die Sicherungen bleiben für die manuelle Wiederherstellung erhalten."""


def publish_release(root: Path, output: Path, locals_to_publish: list[tuple[Path, Path]]) -> None:
    stage = output.parent
    dist = project_path(root, "dist")
    previous = stage / "previous-dist"
    lock = stage.parent / "release.lock"
    try:
        lock.mkdir()
    except FileExistsError:
        raise OSError("Eine Release-Übergabe läuft bereits. Sperre: " + str(lock)) from None
    committed = False
    try:
        backups = {}
        for _, local in locals_to_publish:
            if local.exists():
                backup = stage / local.name
                shutil.copyfile(local, backup)
                backups[local] = backup
        published = False
        changed = []
        try:
            if dist.exists():
                dist.replace(previous)
            output.replace(dist)
            published = True
            for staged, local in locals_to_publish:
                temporary = stage / (local.name + ".tmp")
                shutil.copyfile(dist / staged.name, temporary)
                temporary.replace(local)
                changed.append(local)
            committed = True
        except (OSError, KeyboardInterrupt) as failure:
            rollback_errors = []
            # Die alte Übergabe unabhängig von gesperrten lokalen Kopien wiederherstellen.
            if published:
                try:
                    dist.replace(output)
                except OSError as error:
                    rollback_errors.append(f"{dist}: {error}")
            if previous.exists():
                try:
                    previous.replace(dist)
                except OSError as error:
                    rollback_errors.append(f"{previous}: {error}")
            for local in reversed(changed):
                try:
                    if local in backups:
                        backups[local].replace(local)
                    else:
                        local.unlink()
                except OSError as error:
                    rollback_errors.append(f"{local}: {error}")
            if rollback_errors:
                raise ReleaseRecoveryError(
                    f"Release-Übergabe fehlgeschlagen: {failure}\n"
                    f"Sicherungen zur Wiederherstellung: {stage}\n" + "\n".join(rollback_errors)
                ) from failure
            raise
    finally:
        failure = sys.exc_info()[1]
        try:
            lock.rmdir()
        except OSError as error:
            message = f"Release-Sperre {lock} konnte nicht entfernt werden: {error}"
            if isinstance(failure, ReleaseRecoveryError):
                raise ReleaseRecoveryError(f"{failure}\n{message}") from failure
            if committed:
                raise ReleaseRecoveryError(
                    f"Neue Release-Übergabe aktiv: {dist}\n"
                    f"Sicherungen zur Wiederherstellung: {stage}\n{message}"
                ) from error
            raise OSError(message) from (failure or error)


def prepare_release(root: Path = ROOT, tag: str | None = None) -> list[dict]:
    checks = check_jars(root, tag)
    check_docs(root)
    settings, current = config(root), version(root)
    sources = source_snapshot(root, tag)
    tools = project_path(root, ".tools")
    tools.mkdir(exist_ok=True)
    stage = Path(tempfile.mkdtemp(prefix="release-", dir=tools))
    preserve_stage = False
    try:
        output = stage / "dist"
        output.mkdir()
        sums = []
        locals_to_publish = []
        for item, checked in zip(settings["artifacts"], checks, strict=True):
            source = jar_path(root, item, current)
            destination = output / source.name
            shutil.copyfile(source, destination)
            if hashlib.sha256(destination.read_bytes()).hexdigest() != checked["sha256"]:
                raise ValueError("Eine JAR wurde während der Release-Vorbereitung verändert.")
            sums.append(checked["sha256"] + "  " + destination.name)
            local = project_path(root, f"{settings['name']}-{current}-({item['module']}).jar")
            locals_to_publish.append((destination, local))
        archive_path = output / f"{settings['name']}-{current}-sources.zip"
        write_sources(archive_path, root, current, settings["name"], sources)
        sums.append(hashlib.sha256(archive_path.read_bytes()).hexdigest() + "  " + archive_path.name)
        write_text(output / "SHA256SUMS.txt", "\n".join(sums) + "\n")
        write_text(output / "RELEASE_NOTES.md", release_notes(root, settings["name"], current))
        write_text(output / "VERIFICATION.json", json.dumps(checks, indent=2) + "\n")
        publish_release(root, output, locals_to_publish)
    except ReleaseRecoveryError:
        preserve_stage = True
        raise
    finally:
        if not preserve_stage:
            shutil.rmtree(stage)
    return checks


def release_notes(root: Path, name: str, current: str) -> str:
    docs = (root / "docs/index.html").read_text(encoding="utf-8-sig")
    entry_version, entry_body = latest_changelog_entry(docs)
    if entry_version != current:
        raise ValueError("Der neueste Changelog-Eintrag passt nicht zur Release-Version.")
    parser = ReleaseText()
    parser.feed(entry_body)
    notes = re.sub(r"\n[ \t]+", "\n", "".join(parser.parts).strip())
    notes = re.sub(r"\n{3,}", "\n\n", notes)
    return f"# {name} {current}\n\n{notes}\n"


def write_sources(path: Path, root: Path, current: str, name: str, files: dict[str, bytes] | None = None) -> None:
    sources = source_snapshot(root) if files is None else files
    manifest = json.dumps(sorted(sources), ensure_ascii=False, indent=2) + "\n"
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as archive:
        for relative, content in sorted({**sources, SOURCE_MANIFEST: manifest.encode("utf-8")}.items()):
            info = zipfile.ZipInfo(f"{name}-{current}/{relative}",
                                   date_time=(1980, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            info.create_system = 3
            info.external_attr = (0o100755 if relative == "scripts/mvnw" else 0o100644) << 16
            archive.writestr(info, content)


def git_output(root: Path, *args: str, data: bytes | None = None) -> bytes:
    result = subprocess.run(["git", "--no-optional-locks", "-c", "core.fsmonitor=false", "-C", str(root), *args],
                            input=data, capture_output=True)
    if result.returncode:
        raise ValueError(f"Git-Quellstand nicht verfügbar ({args[0]}): "
                         + result.stderr.decode("utf-8", errors="replace").strip())
    return result.stdout


def source_filter(root: Path, entries: list[str]) -> list[str]:
    root_files = {"pom.xml", "README.md", "LICENSE", "THIRD_PARTY.md", ".gitattributes", ".gitignore"}
    allowed = (".mvn/", ".github/", "scripts/", "docs/", *(path + "/" for path in module_paths(root).values()))
    excluded = {"target", "dist", "__pycache__", "node_modules", "test-server", ".tools",
                ".git", ".secrets", ".idea", ".vscode", ".agents", ".codex", ".aws"}
    included = []
    for entry in entries:
        parts = entry.split("/")
        if len(parts) == 1 and entry in root_files:
            included.append(entry)
        if (len(parts) > 1 and entry.startswith(allowed) and not (excluded & set(parts[:-1]))
                and parts[-1] != "AGENTS.md" and not parts[-1].startswith(".env")
                and Path(parts[-1]).suffix not in {".log", ".tmp", ".bak", ".pyc"}):
            included.append(entry)
    if len(included) != len({entry.casefold() for entry in included}):
        raise ValueError("Das Quellmanifest enthält doppelte Pfade.")
    return sorted(included)


def source_files(root: Path = ROOT) -> list[Path]:
    """Entwicklungsbuilds lesen Git-verwaltete Dateien oder die Dateiliste des Quellarchivs."""
    via_git = (root / ".git").exists()
    if via_git:
        entries = [os.fsdecode(entry) for entry in git_output(root, "ls-files", "-z").split(b"\0") if entry]
    else:
        manifest_path = project_path(root, SOURCE_MANIFEST)
        if not manifest_path.is_file():
            raise ValueError("Quellmanifest fehlt. Einen Git-Checkout oder das PunishSystem-Quellarchiv verwenden.")
        entries = json.loads(manifest_path.read_text(encoding="utf-8"))
        if not isinstance(entries, list) or not all(isinstance(entry, str) for entry in entries):
            raise ValueError("Ungültiges Quellmanifest: " + str(manifest_path))
    included = source_filter(root, entries)
    if not via_git and len(included) != len(entries):
        raise ValueError("Das Quellmanifest enthält unzulässige Pfade.")
    files = [project_path(root, relative) for relative in included]
    if not via_git and any(not path.is_file() for path in files):
        raise ValueError("Im entpackten Quellarchiv fehlen manifestierte Dateien.")
    return [path for path in files if path.is_file()]


def source_snapshot(root: Path, tag: str | None = None) -> dict[str, bytes]:
    if tag is None:
        return {path.relative_to(root).as_posix(): path.read_bytes() for path in source_files(root)}
    if not (root / ".git").exists():
        raise ValueError("Für eine Tag-Übergabe ist ein sauberer Git-Checkout des Tags nötig.")
    if not VERSION.fullmatch(tag):
        raise ValueError("Ungültiger Release-Tag: " + tag)
    commit = git_output(root, "rev-parse", "--verify", f"refs/tags/{tag}^{{commit}}").strip()
    if (git_output(root, "rev-parse", "HEAD").strip() != commit
            or git_output(root, "status", "--porcelain", "--untracked-files=no")):
        raise ValueError(f"Für {tag} muss HEAD dem Tag entsprechen und der Git-Stand sauber sein.")
    tree = {}
    for entry in git_output(root, "ls-tree", "-rz", commit.decode("ascii")).split(b"\0"):
        if entry:
            metadata, path = entry.split(b"\t", 1)
            tree[os.fsdecode(path)] = metadata.split()
    entries = source_filter(root, list(tree))
    for entry in entries:
        project_path(root, entry)
        if tree[entry][0] not in {b"100644", b"100755"}:
            raise ValueError("Keine reguläre Quelldatei im Git-Stand: " + entry)
    objects = b"".join(tree[entry][2] + b"\n" for entry in entries)
    sources = {}
    with io.BytesIO(git_output(root, "cat-file", "--batch", data=objects)) as blobs:
        for entry in entries:
            digest, kind, size = blobs.readline().split()
            content = blobs.read(int(size))
            if digest != tree[entry][2] or kind != b"blob" or len(content) != int(size) or blobs.read(1) != b"\n":
                raise ValueError("Unvollständige Git-Quelldatei: " + entry)
            sources[entry] = content
    return sources


def set_version(root: Path, target: str | None = None, increment: str | None = None) -> str:
    if target and increment:
        raise ValueError("Entweder eine Version oder eine Erhöhung angeben.")
    old = version(root)
    retired = set(config(root).get("retiredVersions", []))
    if increment:
        major, minor, patch = map(int, VERSION.fullmatch(old).groups())
        if increment == "minor":
            minor, patch = minor + 1, 0
        elif increment == "patch":
            patch += 1
        else:
            raise ValueError("Automatisch lassen sich nur Patch und Minor erhöhen.")
        target = f"v{major}.{minor}.{patch}"
        while target in retired:
            patch += 1
            target = f"v{major}.{minor}.{patch}"
    if not target:
        return old
    if VERSION.fullmatch(target) is None:
        raise ValueError("Die Version muss vMajor.Minor.Patch entsprechen.")
    if target in retired:
        raise ValueError("Eine zurückgezogene Version darf nicht erneut verwendet werden: " + target)
    modules = module_paths(root)
    paths = [root / "pom.xml"] + [root / module / "pom.xml" for module in modules.values()]
    updates = {}
    for path in paths:
        text = path.read_text(encoding="utf-8-sig")
        pattern = re.compile(r"<version>" + re.escape(old) + r"</version>")
        if not pattern.search(text):
            raise ValueError("Versionsangabe fehlt in " + str(path))
        updates[path] = pattern.sub("<version>" + target + "</version>", text, count=1)
    if "velocity" in modules:
        velocity = root / modules["velocity"] / "src/main/java/de/lightrixx/punish/velocity/PunishVelocity.java"
        text = velocity.read_text(encoding="utf-8-sig")
        if text.count('version = "' + old + '"') != 1:
            raise ValueError("Die Velocity-Annotation passt nicht zur bisherigen Projektversion.")
        updates[velocity] = text.replace('version = "' + old + '"', 'version = "' + target + '"')
    previous = {path: path.read_text(encoding="utf-8-sig") for path in updates}
    written = []
    try:
        for path, text in updates.items():
            write_text(path, text)
            written.append(path)
    except OSError as failure:
        failed_rollbacks = []
        for path in reversed(written):
            try:
                write_text(path, previous[path])
            except OSError:
                failed_rollbacks.append(str(path))
        if failed_rollbacks:
            raise OSError("Versionsänderung abgebrochen. Diese Dateien konnten nicht zurückgesetzt werden: " + ", ".join(failed_rollbacks)) from failure
        raise
    return target


def main(command: str | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=ROOT)
    parser.add_argument("--tag")
    parser.add_argument("--jar", action="store_true")
    parser.add_argument("--version")
    parser.add_argument("--increment", choices=("patch", "minor"))
    args = parser.parse_args()
    root = args.root.resolve()
    if command == "docs":
        print(f"Handbuch geprüft: {check_docs(root)} Seiten, alle Ressourcen offline verfügbar.")
    elif command == "release":
        print(json.dumps(prepare_release(root, args.tag), indent=2))
    elif command == "version":
        print(set_version(root, args.version, args.increment))
        print("README und Handbuch samt Changelog vor dem nächsten vollständigen Build aktualisieren.")
    else:
        print("Version geprüft: " + check_versions(root, args.tag))
        if args.jar:
            print(json.dumps(check_jars(root, args.tag), indent=2))
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (ValueError, OSError, ET.ParseError, zipfile.BadZipFile) as failure:
        raise SystemExit(str(failure)) from None
