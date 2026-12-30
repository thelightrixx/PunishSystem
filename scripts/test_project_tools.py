"""Regression tests for release identity and offline handbook validation."""
from pathlib import Path
from unittest import mock
import importlib
import hashlib
import json
import os
import shutil
import stat
import subprocess
import tempfile
import unittest
import zipfile
import project_tools as tools
from documentation import check_navigation, check_structure, fragments, replace_fragments

from project_tools import Handbook, check_jar, field, source_files, VERSION


requires_git = unittest.skipUnless(shutil.which("git"), "Git fehlt für die Checkout-Fixture.")


class ProjectToolsTest(unittest.TestCase):
    def test_handbook_identity_survives_extraction_and_renaming(self):
        project = "Test"
        with tempfile.TemporaryDirectory() as directory:
            for name in ("Test-v1.2.3", "Eigene Quellen"):
                with self.subTest(name=name):
                    root = Path(directory) / name
                    (root / "scripts").mkdir(parents=True)
                    (root / "scripts/project.json").write_text(json.dumps({
                        "name": project, "repository": "example/Test",
                        "artifacts": [{"module": "paper", "metadata": "plugin.yml"}],
                    }), encoding="utf-8")
                    (root / "README.md").write_text(
                        "<!-- SHARED:help -->README<!-- /SHARED:help -->", encoding="utf-8")
                    handbook = ('<html lang="de" data-project="Test">'
                                '<section data-id="ueberblick" data-title="Überblick" data-group="Einstieg">'
                                '<h1>Test Handbuch</h1></section>'
                                '<!-- SHARED:help -->Handbuch<!-- /SHARED:help --></html>')
                    with mock.patch.multiple("documentation", PAGES={"ueberblick": ("Überblick", "Einstieg")},
                                             README_HEADINGS=(), README_FRAGMENTS={"help"}, HANDBOOK_FRAGMENTS={"help"}):
                        check_structure(root, handbook)
                        with self.assertRaisesRegex(ValueError, "Kapitelüberschrift"):
                            check_structure(root, handbook.replace("Test Handbuch", name + " Handbuch"))
                        with self.assertRaisesRegex(ValueError, "Handbuchpalette"):
                            check_structure(root, handbook.replace('data-project="Test"', 'data-project="Falsch"'))

    def test_navigation_keeps_extra_pages_in_reading_order(self):
        def page(identifier, group, title):
            return (f'<section data-id="{identifier}" data-title="{title}" data-group="{group}">'
                    f'<h1>{title}</h1></section>')

        with mock.patch("documentation.PAGES", {"hilfe": ("Hilfe", "Service")}):
            handbook = page("start", "Spiel", "Start") + page("hilfe", "Service", "Hilfe")
            check_navigation("Beispiel", handbook + page("faq", "Service", "FAQ"))
            with self.assertRaisesRegex(ValueError, "Unterbrochene Navigationsgruppe"):
                check_navigation("Beispiel", handbook + page("rollen", "Spiel", "Rollen"))
            with self.assertRaisesRegex(ValueError, "Kapitelüberschrift"):
                check_navigation("Beispiel", handbook.replace("<h1>Start", "<h1>Andere Seite"))

    def test_shared_text_replacement_keeps_project_content(self):
        original = '<p>ItemLock</p><!-- SHARED:help -->old<!-- /SHARED:help --><p>GPL-3.0</p>'
        updated = replace_fragments(original, {"help": "new"})
        self.assertEqual({"help": "new"}, fragments(updated))
        self.assertIn('<p>ItemLock</p>', updated)
        self.assertIn('<p>GPL-3.0</p>', updated)
        with self.assertRaises(ValueError):
            replace_fragments(original, {"different": "new"})

    def test_damaged_and_duplicate_shared_markers_are_rejected(self):
        valid = '<!-- SHARED:help -->text<!-- /SHARED:help -->'
        for text in (valid * 2, '<!-- SHARED:help -->text',
                     '<!-- SHARED:help -->text<!-- /SHARED:other -->'):
            with self.subTest(text=text), self.assertRaises(ValueError):
                fragments(text)

    def test_versions_allow_numbered_betas_and_have_a_lowercase_v(self):
        self.assertIsNotNone(VERSION.fullmatch("v4.8.0-beta.10"))
        self.assertIsNone(VERSION.fullmatch("v4.8.0-beta.0"))
        self.assertIsNone(VERSION.fullmatch("v4.8.0-beta.01"))
        for invalid in ("1.2.3", "V1.2.3", "v01.2.3", "v1.2.3-beta", "v1.2", "v1.2.3+build"):
            self.assertIsNone(VERSION.fullmatch(invalid))
        self.assertIsNotNone(VERSION.fullmatch("v0.9.0"))

    def test_yaml_metadata_ignores_quotes_and_comments(self):
        self.assertEqual("v1.2.3", field("version: 'v1.2.3' # stable\n", "version"))

    def test_duplicate_pages_and_ids_are_rejected(self):
        parser = Handbook()
        parser.feed('<section class="page" data-id="installation" id="main"></section>' * 2)
        self.assertEqual(2, len(parser.errors))

    def test_external_assets_are_detected(self):
        parser = Handbook()
        parser.feed('<script src="https://example.com/app.js"></script><img src="data:image/png;base64,AAAA">')
        self.assertEqual(["https://example.com/app.js"], parser.external_assets)

    def make_jar(self, directory, version="v1.2.3", api="1.21.8", main=True, major=65):
        path = directory / "Test.jar"
        with zipfile.ZipFile(path, "w") as archive:
            archive.writestr("plugin.yml", f"name: Test\nversion: {version}\nmain: de.lightrixx.Test\napi-version: '{api}'\n")
            if main:
                archive.writestr("de/lightrixx/Test.class", b"\xca\xfe\xba\xbe\x00\x00" + major.to_bytes(2, "big"))
        return path

    def test_configured_plugin_id_and_main_are_binding(self):
        artifact = {"module": "velocity", "metadata": "velocity-plugin.json",
                    "pluginId": "test", "mainClass": "de.lightrixx.Test"}
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "Test.jar"
            for plugin_id, main in (("anders", "de.lightrixx.Test"), ("test", "de.lightrixx.Anders")):
                with zipfile.ZipFile(path, "w") as archive:
                    archive.writestr("velocity-plugin.json", json.dumps({
                        "id": plugin_id, "name": "Test", "version": "v1.2.3", "main": main}))
                    archive.writestr(main.replace(".", "/") + ".class", b"\xca\xfe\xba\xbe\x00\x00\x00\x41")
                with self.subTest(id=plugin_id, main=main), self.assertRaises(ValueError):
                    check_jar(path, artifact, "v1.2.3", {"name": "Test"})

    def test_wrong_version_api_entrypoint_and_bytecode_are_rejected(self):
        artifact = {"module": "paper-1.21", "metadata": "plugin.yml"}
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            valid = check_jar(self.make_jar(root), artifact, "v1.2.3", {"name": "Test"})
            self.assertEqual(1, valid["classes"])
            for kwargs in ({"version": "v1.2.2"}, {"api": "26.1"}, {"main": False}, {"major": 69}):
                with self.subTest(kwargs=kwargs), self.assertRaises(ValueError):
                    check_jar(self.make_jar(root, **kwargs), artifact, "v1.2.3", {"name": "Test"})

    @requires_git
    def test_source_archive_excludes_local_data_and_keeps_build_inputs(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "pom.xml").write_text('<project xmlns="http://maven.apache.org/POM/4.0.0"><modules><module>paper</module></modules></project>', encoding="utf-8")
            for name in ("scripts/project.json", "paper/src/main/java/Main.java", ".github/workflows/build.yml",
                         "paper/target/Generated.java", ".tools/private.py", "AGENTS.md", "docs/.env",
                         "scripts/__pycache__/private.py", "docs/private.log", ".secrets/private.txt"):
                path = root / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text("fixture", encoding="utf-8")
            subprocess.run(["git", "init", "-q", str(root)], check=True, capture_output=True)
            subprocess.run(["git", "-C", str(root), "add", "."], check=True, capture_output=True)
            files = {p.relative_to(root).as_posix() for p in source_files(root)}
            self.assertEqual({"pom.xml", "scripts/project.json", "paper/src/main/java/Main.java",
                              ".github/workflows/build.yml"}, files)


class TemplateSyncTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        # Der Windows-Runner kann TEMP in Kurzform liefern. Dieselben absoluten
        # Pfade wie sync() verwenden, damit die simulierten Fehler ihr Ziel treffen.
        self.workspace = Path(temporary.name).resolve()
        self.sync = importlib.import_module("sync-standard")
        for project in ("PunishSystem", "Beispiel"):
            root = self.workspace / project
            (root / "scripts").mkdir(parents=True)
            (root / "docs").mkdir()
            (root / "scripts/project.json").write_text(json.dumps({
                "name": project, "repository": "example/" + project, "reference": "PunishSystem",
                "artifacts": [{"module": "paper", "metadata": "plugin.yml"}],
            }), encoding="utf-8")
            (root / "docs/index.html").write_text(
                f'<html lang="de" data-project="{project}"><style>{project}</style>'
                '<script>boot</script><script>engine/* PROJECT CONTENT */</script>'
                f'<section data-id="ueberblick" data-title="Überblick" data-group="Einstieg">'
                f'<h1>{project} Handbuch</h1></section></html>', encoding="utf-8")
            (root / "README.md").write_text("README", encoding="utf-8")
        rendering = mock.patch.multiple(self.sync, FILES=[], contract=lambda *_: None, runtime_files=lambda *_: {},
                                       replace_permission_table=lambda text, *_: text,
                                       replace_command_table=lambda text, *_: text,
                                       replace_command_readme=lambda text, *_: text)
        structure = mock.patch.multiple(
            "documentation", PAGES={"ueberblick": ("Überblick", "Einstieg")},
            README_HEADINGS=(), README_FRAGMENTS=set(), HANDBOOK_FRAGMENTS=set())
        for patch in (rendering, structure):
            patch.start()
            self.addCleanup(patch.stop)

    def test_external_docs_link_is_rejected_before_any_write(self):
        docs = self.workspace / "Beispiel/docs"
        outside = self.workspace / "extern"
        docs.rename(outside)
        try:
            docs.symlink_to(outside, target_is_directory=True)
        except OSError:
            if os.name != "nt":
                raise
            import _winapi
            try:
                _winapi.CreateJunction(str(outside), str(docs))
            except OSError:
                self.skipTest("Verzeichnislink kann in der Testumgebung nicht erstellt werden.")
        before = (outside / "index.html").read_bytes()
        with self.assertRaisesRegex(ValueError, "Link"):
            self.sync.sync(self.workspace, write=True)
        self.assertEqual(before, (outside / "index.html").read_bytes())
        self.assertFalse((self.workspace / "Beispiel/scripts/standard.json").exists())

    def test_sync_reports_partial_write_and_can_resume(self):
        write = self.sync.atomic_write
        blocked = self.workspace / "Beispiel/docs/index.html"
        before = blocked.read_bytes()

        def lock_handbook(path, data):
            if path == blocked:
                raise PermissionError("locked handbook")
            write(path, data)

        with mock.patch.object(self.sync, "atomic_write", side_effect=lock_handbook):
            with self.assertRaisesRegex(OSError, r"Beispiel/docs/index.html.*Beispiel/scripts/standard.json"):
                self.sync.sync(self.workspace, write=True)
        self.assertEqual(before, blocked.read_bytes())
        self.sync.sync(self.workspace, write=True)
        self.assertIn(b"<style>PunishSystem</style>", blocked.read_bytes())
        self.sync.sync(self.workspace)

    def test_reparse_attribute_stops_sync_before_any_write(self):
        docs = self.workspace / "Beispiel/docs"
        handbook = docs / "index.html"
        before = handbook.read_bytes()
        lstat = Path.lstat

        def reparse(path, *args, **kwargs):
            if path == docs:
                return mock.Mock(st_mode=stat.S_IFDIR, st_file_attributes=stat.FILE_ATTRIBUTE_REPARSE_POINT)
            return lstat(path, *args, **kwargs)

        with mock.patch.object(Path, "lstat", reparse):
            with self.assertRaisesRegex(ValueError, "Reparse Point"):
                self.sync.sync(self.workspace, write=True)
        self.assertEqual(before, handbook.read_bytes())
        self.assertFalse((self.workspace / "Beispiel/scripts/standard.json").exists())


class ReleaseContractTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.write("pom.xml", '<project xmlns="http://maven.apache.org/POM/4.0.0"><version>v1.2.3</version><modules><module>paper</module></modules></project>')
        self.write("paper/pom.xml", '<project xmlns="http://maven.apache.org/POM/4.0.0"><parent><version>v1.2.3</version></parent></project>')
        self.write("scripts/project.json", json.dumps({"name": "Test", "repository": "example/Test", "artifacts": [{"module": "paper", "metadata": "plugin.yml", "apiVersion": "1.21.8"}]}))
        self.write("README.md", "# Test v1.2.3\nhttps://github.com/example/Test/releases/tag/v1.2.3\n")
        self.write(".gitignore", "AGENTS.md\n.tools/\n**/target/\ndocs/private.yml\n")
        self.docs = '<title>Test Handbuch</title><main id="main"><span class="ver">v1.2.3</span><button id="searchBtn"></button><button id="themeBtn"></button><nav id="sidebar"></nav><script>var input = \'id="q"\'; var categories = [{ id: \'stabilitaet\', label: \'Stabilität\' }, { id: \'update\', label: \'Updates\' }];</script>'
        for page in ("ueberblick", "installation", "schnellstart", "befehle", "betrieb"):
            self.docs += f'<section class="page" data-id="{page}"><h1>{page}</h1></section>'
        self.docs += '<section class="page" data-id="changelog"><h1>Changelog</h1><h2 class="cl-entry" data-anchor="v1-2-3" data-cats="stabilitaet">v1.2.3</h2><p><time datetime="2026-11-28">28.11.2026</time></p><ul><li>Eine Korrektur.</li></ul><h2 class="cl-entry" data-anchor="v1-2-2" data-cats="update">v1.2.2</h2><p>Alte Änderung.</p></section></main>'
        self.write("docs/index.html", self.docs)
        path = self.root / "paper/target/Test-v1.2.3-paper.jar"
        path.parent.mkdir(parents=True)
        with zipfile.ZipFile(path, "w") as archive:
            archive.writestr("plugin.yml", "name: Test\nversion: v1.2.3\nmain: de.lightrixx.Test\napi-version: '1.21.8'\n")
            archive.writestr("de/lightrixx/Test.class", b"\xca\xfe\xba\xbe\x00\x00\x00\x41")
        # Diese Fixture repräsentiert ein entpacktes Quellarchiv. Die JARs sind Buildausgaben.
        self.write(".source-manifest.json", json.dumps([
            ".gitignore", "README.md", "docs/index.html", "paper/pom.xml", "pom.xml", "scripts/project.json",
        ]))

    def write(self, name, text):
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
        return path

    @requires_git
    def test_archive_omits_untracked_drafts_even_in_source_folders(self):
        subprocess.run(["git", "init", "-q", str(self.root)], check=True, capture_output=True)
        tracked = self.write("docs/freigegeben.txt", "erste Fassung")
        subprocess.run(["git", "-C", str(self.root), "add", "."], check=True, capture_output=True)
        tracked.write_text("zweite Fassung", encoding="utf-8")
        self.write("docs/entwurf.txt", "lokal")
        self.write("docs/private.yml", "ignoriert")
        archive_path = self.root / "source.zip"
        tools.write_sources(archive_path, self.root, "v1.2.3", "Test")
        with zipfile.ZipFile(archive_path) as archive:
            self.assertNotIn("Test-v1.2.3/docs/entwurf.txt", archive.namelist())
            self.assertNotIn("Test-v1.2.3/docs/private.yml", archive.namelist())
            self.assertEqual(b"zweite Fassung", archive.read("Test-v1.2.3/docs/freigegeben.txt"))
            archive.extractall(self.root / "entpackt")
        extracted = self.root / "entpackt/Test-v1.2.3"
        (extracted / "scripts/eigener-entwurf.txt").write_text("lokal", encoding="utf-8")
        repacked = self.root / "repacked.zip"
        tools.write_sources(repacked, extracted, "v1.2.3", "Test")
        self.assertEqual(archive_path.read_bytes(), repacked.read_bytes())

    @requires_git
    def test_tagged_sources_require_checkout_and_use_only_the_tag(self):
        with self.assertRaisesRegex(ValueError, "Git-Checkout"):
            tools.prepare_release(self.root, "v1.2.3")
        subprocess.run(["git", "init", "-q", str(self.root)], check=True, capture_output=True)
        git = ["git", "-c", "user.name=Test", "-c", "user.email=test@example.invalid",
               "-c", "commit.gpgsign=false", "-C", str(self.root)]
        subprocess.run(git + ["add", "."], check=True, capture_output=True)
        subprocess.run(git + ["-c", "core.hooksPath=" + str(self.root / "kein-hook"),
                              "commit", "-qm", "Archivfixture"], check=True, capture_output=True)
        subprocess.run(git + ["tag", "v1.2.3"], check=True, capture_output=True)
        self.write("docs/entwurf.txt", "lokal")
        tools.prepare_release(self.root, "v1.2.3")
        archive_path = self.root / "dist/Test-v1.2.3-sources.zip"
        with zipfile.ZipFile(archive_path) as archive:
            self.assertNotIn("Test-v1.2.3/docs/entwurf.txt", archive.namelist())
            committed = subprocess.run(git + ["show", "HEAD:.gitignore"], check=True, capture_output=True)
            self.assertEqual(committed.stdout, archive.read("Test-v1.2.3/.gitignore"))
        before = archive_path.read_bytes()
        self.write("docs/index.html", self.docs.replace("Eine Korrektur.", "Unfreigegebene Änderung."))
        with self.assertRaisesRegex(ValueError, "Git-Stand sauber"):
            tools.prepare_release(self.root, "v1.2.3")
        self.assertEqual(before, archive_path.read_bytes())

    def test_persistent_local_failure_still_restores_dist_and_prior_copy(self):
        self.write("dist/previous.jar", "previous")
        first = self.write("Test-v1.2.3-(paper).jar", "previous-paper")
        second = self.write("Test-v1.2.3-(second).jar", "previous-second")
        artifact = {"module": "second", "metadata": "plugin.yml", "apiVersion": "1.21.8"}
        settings = tools.config(self.root)
        settings["artifacts"].append(artifact)
        self.write("scripts/project.json", json.dumps(settings))
        path = self.root / "pom.xml"
        path.write_text(path.read_text().replace("</modules>", "<module>second</module></modules>"))
        self.write("second/pom.xml", (self.root / "paper/pom.xml").read_text())
        second_source = tools.jar_path(self.root, artifact, "v1.2.3")
        second_source.parent.mkdir()
        second_source.write_bytes(tools.jar_path(self.root, settings["artifacts"][0], "v1.2.3").read_bytes())
        manifest = self.root / ".source-manifest.json"
        self.write(manifest.name, json.dumps([*json.loads(manifest.read_text()), "second/pom.xml"]))
        replace = Path.replace
        failures = []

        def lock_second(path, target):
            if target == second:
                failures.append(path)
                raise PermissionError("locked second JAR")
            return replace(path, target)

        with mock.patch.object(Path, "replace", lock_second):
            with self.assertRaisesRegex(OSError, "locked second JAR"):
                tools.prepare_release(self.root)
        self.assertEqual("previous", (self.root / "dist/previous.jar").read_text())
        self.assertEqual("previous-paper", first.read_text())
        self.assertEqual("previous-second", second.read_text())
        self.assertEqual(1, len(failures), "Die unveränderte zweite JAR darf nicht zurückgesetzt werden.")

    def test_failed_dist_restore_keeps_backup_and_reports_path(self):
        self.write("dist/previous.jar", "previous")
        local = self.write("Test-v1.2.3-(paper).jar", "previous-local")
        replace = Path.replace

        def lock_outputs(path, target):
            if target == local:
                raise PermissionError("locked JAR")
            if path.name == "previous-dist":
                raise PermissionError("locked previous dist")
            return replace(path, target)

        with mock.patch.object(Path, "replace", lock_outputs):
            with self.assertRaises(OSError) as failure:
                tools.prepare_release(self.root)
        backups = list((self.root / ".tools").glob("release-*/previous-dist/previous.jar"))
        self.assertEqual(1, len(backups))
        self.assertEqual("previous", backups[0].read_text())
        self.assertIn(str(backups[0].parent), str(failure.exception))
        self.assertEqual("previous-local", local.read_text())

    def test_locked_release_cleanup_keeps_recovery_files(self):
        self.write("dist/previous.jar", "previous")
        local = self.write("Test-v1.2.3-(paper).jar", "previous-local")
        replace = Path.replace
        rmdir = Path.rmdir

        def lock_outputs(path, target):
            if target == local or path.name == "previous-dist":
                raise PermissionError("locked output")
            return replace(path, target)

        def lock_cleanup(path):
            if path.name == "release.lock":
                raise PermissionError("locked cleanup")
            return rmdir(path)

        with mock.patch.object(Path, "replace", lock_outputs), mock.patch.object(Path, "rmdir", lock_cleanup):
            with self.assertRaisesRegex(OSError, "Sicherungen zur Wiederherstellung") as failure:
                tools.prepare_release(self.root)
        backups = list((self.root / ".tools").glob("release-*/previous-dist/previous.jar"))
        self.assertEqual(1, len(backups))
        self.assertEqual("previous", backups[0].read_text())
        self.assertIn("release.lock", str(failure.exception))

    def test_cleanup_failure_after_publication_keeps_previous_handoff(self):
        self.write("dist/previous.jar", "previous")
        local = self.write("Test-v1.2.3-(paper).jar", "previous-local")
        rmdir = Path.rmdir

        def lock_cleanup(path):
            if path.name == "release.lock":
                raise PermissionError("locked cleanup")
            return rmdir(path)

        with mock.patch.object(Path, "rmdir", lock_cleanup):
            with self.assertRaisesRegex(tools.ReleaseRecoveryError, "Neue Release-Übergabe") as failure:
                tools.prepare_release(self.root)
        stage, = (self.root / ".tools").glob("release-*")
        self.assertEqual("previous", (stage / "previous-dist/previous.jar").read_text())
        self.assertEqual("previous-local", (stage / local.name).read_text())
        self.assertIn(str(stage), str(failure.exception))
        self.assertTrue((self.root / ".tools/release.lock").is_dir())
        self.assertEqual((self.root / "dist/Test-v1.2.3-paper.jar").read_bytes(), local.read_bytes())

    def test_consistent_project_tag_and_module_version(self):
        self.assertEqual("v1.2.3", tools.check_versions(self.root, "v1.2.3"))
        with self.assertRaises(ValueError):
            tools.check_versions(self.root, "v1.2.2")
        self.write("paper/pom.xml", (self.root / "paper/pom.xml").read_text().replace("v1.2.3", "v1.2.2"))
        with self.assertRaises(ValueError):
            tools.check_versions(self.root)

    def test_current_changelog_must_be_first(self):
        self.write("docs/index.html", self.docs.replace('<h2 class="cl-entry" data-anchor=', '<h2>v1.2.2</h2><h2 class="cl-entry" data-anchor=', 1))
        with self.assertRaises(ValueError):
            tools.check_versions(self.root)

    def test_decorated_changelog_heading_keeps_version_and_release_notes(self):
        heading = '<h2 class="cl-entry" data-anchor="v1-2-3" data-cats="stabilitaet"><span class="cl-ver">v1.2.3</span> <span class="cl-title">Speicherung korrigiert</span></h2>'
        self.write("docs/index.html", self.docs.replace(
            '<h2 class="cl-entry" data-anchor="v1-2-3" data-cats="stabilitaet">v1.2.3</h2>', heading))
        self.assertEqual("v1.2.3", tools.check_versions(self.root, "v1.2.3"))
        tools.prepare_release(self.root)
        notes = (self.root / "dist/RELEASE_NOTES.md").read_text(encoding="utf-8")
        self.assertIn("Eine Korrektur.", notes)
        self.assertNotIn("Alte Änderung.", notes)
        self.assertNotIn("Speicherung korrigiert", notes)

    def test_release_notes_put_details_summary_on_its_own_line(self):
        self.write("docs/index.html", self.docs.replace(
            "<ul><li>Eine Korrektur.</li></ul>",
            "<ul><li>Eine Korrektur.</li></ul>"
            "<details class=\"cl-details\"><summary>Mehr Details</summary>"
            "<ul><li>Zweiter Punkt.</li></ul></details>", 1))
        notes = tools.release_notes(self.root, "Test", "v1.2.3")
        self.assertIn("Eine Korrektur.", notes)
        self.assertIn("### Mehr Details", notes)
        self.assertIn("Zweiter Punkt.", notes)
        self.assertNotIn("Korrektur. Mehr Details", notes)

    def test_decorated_changelog_cannot_hide_an_older_first_entry(self):
        heading = '<h2 class="cl-entry"><span class="cl-ver">v1.2.2</span> <span class="cl-title">Älter</span></h2>'
        self.write("docs/index.html", self.docs.replace('<h1>Changelog</h1>', '<h1>Changelog</h1>' + heading))
        with self.assertRaisesRegex(ValueError, "neuester Changelog-Eintrag"):
            tools.check_versions(self.root)
        with self.assertRaises(ValueError):
            tools.release_notes(self.root, "Test", "v1.2.3")

    def test_changelog_categories_are_validated(self):
        for cats in ('', 'unbekannt', 'alle', 'update update'):
            heading = '<h2 class="cl-entry" data-cats="' + cats + '">v1.2.3</h2>'
            self.write("docs/index.html", self.docs.replace(
                '<h2 class="cl-entry" data-anchor="v1-2-3" data-cats="stabilitaet">v1.2.3</h2>', heading))
            with self.subTest(cats=cats), self.assertRaises(ValueError):
                tools.check_docs(self.root)
        self.write("docs/index.html", self.docs.replace(
            '<h2 class="cl-entry" data-anchor="v1-2-3" data-cats="stabilitaet">v1.2.3</h2>',
            '<h2 class="cl-entry" data-cats="update stabilitaet" data-anchor="v1-2-3">v1.2.3</h2>'))
        tools.check_docs(self.root)

    def test_changelog_entry_without_class_or_anchor_is_rejected(self):
        for replacement in ('<h2 data-anchor="v1-2-3" data-cats="stabilitaet">v1.2.3</h2>',
                            '<h2 class="cl-entry" data-cats="stabilitaet">v1.2.3</h2>'):
            self.write("docs/index.html", self.docs.replace(
                '<h2 class="cl-entry" data-anchor="v1-2-3" data-cats="stabilitaet">v1.2.3</h2>', replacement))
            with self.subTest(replacement=replacement), self.assertRaisesRegex(ValueError, "cl-entry"):
                tools.check_docs(self.root)

    def test_release_requires_real_calendar_date(self):
        for date in ("", "2026-02-30", "2026-13-01"):
            with self.subTest(date=date):
                self.write("docs/index.html", self.docs.replace("2026-11-28", date))
                with self.assertRaises(ValueError):
                    tools.check_versions(self.root, "v1.2.3")

    def test_links_include_generated_and_explicit_anchors(self):
        body = '<h2>Größe ändern</h2><h3>Größe ändern</h3><details><summary>Mit <code>Code</code></summary></details><div class="cmd-card" data-cmd="/test"></div><h2 data-anchor="fest">Neuer Titel</h2>'
        for anchor in ("groesse-aendern", "groesse-aendern-2", "mit-code", "test", "fest"):
            body += f'<a href="#/betrieb/{anchor}">Link</a>'
        docs = self.docs.replace('<h1>betrieb</h1>', '<h1>betrieb</h1>' + body)
        self.write("docs/index.html", docs)
        self.assertEqual(6, tools.check_docs(self.root))
        for link in ("#/fehlt", "#/betrieb/fehlt", "#/betrieb/fest/zu-viel"):
            self.write("docs/index.html", docs.replace("#/betrieb/fest", link))
            with self.assertRaisesRegex(ValueError, "Abschnittslink"):
                tools.check_docs(self.root)

    def test_external_assets_and_damaged_text(self):
        for extra in ('<script src="https://example.invalid/app.js"></script>', '<style>@import "remote.css";</style>', '\ufffd', 'Ã¼'):
            self.write("docs/index.html", self.docs + extra)
            with self.assertRaises(ValueError):
                tools.check_docs(self.root)

    def test_old_page_and_section_links_remain_valid(self):
        replacement = ('<section class="page" data-id="betrieb" data-aliases="updates" '
                       'data-anchor-aliases="alt:neu ganz-alt:">')
        docs = self.docs.replace('<section class="page" data-id="betrieb">', replacement)
        docs = docs.replace('<h1>betrieb</h1>', '<h1>betrieb</h1><h2 data-anchor="neu">Neu</h2>')
        self.write("docs/index.html", docs + '<a href="#/updates/alt">Alt</a><a href="#/betrieb/ganz-alt">Alt</a>')
        self.assertEqual(6, tools.check_docs(self.root))
        for invalid in ("alt:fehlt", "alt:neu alt:neu", "neu:neu", "alt:neu kette:alt"):
            self.write("docs/index.html", docs.replace("alt:neu ganz-alt:", invalid))
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                tools.check_docs(self.root)

    def test_alias_collisions_are_rejected(self):
        for aliases in ("betrieb", "alt alt", "../escape"):
            self.write("docs/index.html", self.docs.replace('data-id="betrieb"',
                       'data-id="betrieb" data-aliases="' + aliases + '"'))
            with self.subTest(aliases=aliases), self.assertRaises(ValueError):
                tools.check_docs(self.root)

    def test_local_document_links_must_exist_inside_docs(self):
        self.write("docs/licenses/PROJECT.txt", "license")
        self.write("docs/index.html", self.docs + '<a href="licenses/PROJECT.txt">License</a>')
        tools.check_docs(self.root)
        for target in ("licenses/missing.txt", "../README.md", "%2e%2e/README.md"):
            self.write("docs/index.html", self.docs + '<a href="' + target + '">License</a>')
            with self.subTest(target=target), self.assertRaisesRegex(ValueError, "Lokaler Handbuchverweis"):
                tools.check_docs(self.root)

    def test_configuration_reference_matches_source(self):
        self.write("paper/src/main/resources/config.yml", 'message: "<green>Hallo</green>"\n')
        self.write("docs/index.html", self.docs + '<pre data-source="paper/src/main/resources/config.yml">message: "&lt;green&gt;Hallo&lt;/green&gt;"</pre>')
        tools.check_docs(self.root)
        self.write("paper/src/main/resources/config.yml", "message: geändert\n")
        with self.assertRaisesRegex(ValueError, "Standardkonfiguration"):
            tools.check_docs(self.root)

    @requires_git
    def test_source_archive_keeps_resources_and_omits_local_data(self):
        keep = {"scripts/mvnw", "scripts/mvnw.cmd", "scripts/build_all_jars.bat", ".mvn/wrapper/maven-wrapper.properties", "paper/src/main/resources/icon.png", "paper/src/main/resources/schema.sql", "paper/src/main/resources/LICENSE", "paper/src/main/resources/messages.properties", "paper/src/test/resources/fixture.bin", ".github/workflows/build.yml"}
        exclude = {".editorconfig", "paper/target/Generated.java", ".tools/private.py", "AGENTS.md", "docs/.env", "scripts/__pycache__/private.py", "docs/private.log", ".secrets/private.txt"}
        for name in keep | exclude:
            self.write(name, "fixture")
        subprocess.run(["git", "init", "-q", str(self.root)], check=True, capture_output=True)
        subprocess.run(["git", "-C", str(self.root), "add", "."], check=True, capture_output=True)
        files = {p.relative_to(self.root).as_posix() for p in tools.source_files(self.root)}
        self.assertTrue(keep <= files, keep - files)
        self.assertFalse(exclude & files)
        archive = self.root / "sources.zip"
        tools.write_sources(archive, self.root, "v1.2.3", "Test")
        with zipfile.ZipFile(archive) as source:
            self.assertEqual(0o755, source.getinfo("Test-v1.2.3/scripts/mvnw").external_attr >> 16 & 0o777)

    @requires_git
    def test_git_ignored_files_stay_local(self):
        subprocess.run(["git", "init", "-q", str(self.root)], check=True, capture_output=True)
        self.write("docs/private.yml", "local")
        self.assertNotIn(self.root / "docs/private.yml", tools.source_files(self.root))

    def test_source_archive_is_reproducible(self):
        first, second = self.root / "first.zip", self.root / "second.zip"
        tools.write_sources(first, self.root, "v1.2.3", "Test")
        os.utime(self.root / "README.md", (1000000000, 1000000000))
        tools.write_sources(second, self.root, "v1.2.3", "Test")
        self.assertEqual(first.read_bytes(), second.read_bytes())

    def test_nested_modules_keep_artifact_names_and_archive_boundaries(self):
        pom = self.root / "pom.xml"
        self.write("pom.xml", pom.read_text().replace(">paper<", ">modules/paper<"))
        (self.root / "modules").mkdir()
        (self.root / "paper").rename(self.root / "modules/paper")
        self.assertEqual("v1.2.3", tools.check_versions(self.root))
        artifact = tools.config(self.root)["artifacts"][0]
        self.assertTrue(tools.jar_path(self.root, artifact, "v1.2.3").is_file())
        entries = ["modules/paper/pom.xml", "modules/other/private.txt", "modules/paper/target/generated.txt"]
        self.assertEqual(["modules/paper/pom.xml"], tools.source_filter(self.root, entries))
        self.write("pom.xml", pom.read_text().replace("</modules>", "<module>paper</module></modules>"))
        with self.assertRaises(ValueError):
            tools.module_paths(self.root)

    def test_invalid_manifest_and_module_paths(self):
        for value in ("../outside", "/outside", "paper/../../outside", "paper"):
            settings = {"name": "Test", "repository": "example/Test", "artifacts": [{"module": value, "metadata": "../../local.yml"}]}
            self.write("scripts/project.json", json.dumps(settings))
            with self.assertRaises(ValueError):
                tools.config(self.root)
        self.write("pom.xml", '<project xmlns="http://maven.apache.org/POM/4.0.0"><modules><module>../outside</module></modules></project>')
        with self.assertRaises(ValueError):
            tools.source_files(self.root)

    def test_failed_preparation_preserves_previous_release(self):
        self.write("dist/previous.jar", "previous")
        self.write("Test-v1.2.3-(paper).jar", "previous-local")
        with mock.patch.object(tools, "write_sources", side_effect=OSError("disk full")):
            with self.assertRaises(OSError):
                tools.prepare_release(self.root)
        self.assertEqual("previous", (self.root / "dist/previous.jar").read_text())
        self.assertEqual("previous-local", (self.root / "Test-v1.2.3-(paper).jar").read_text())

    def test_failed_publication_rolls_back_dist_and_local_copy(self):
        self.write("dist/previous.jar", "previous")
        self.write("Test-v1.2.3-(paper).jar", "previous-local")
        original = tools.shutil.copyfile
        def fail_local(source, destination):
            if Path(destination).name.startswith("Test-v1.2.3-(paper).jar."):
                raise OSError("local copy failed")
            return original(source, destination)
        with mock.patch.object(tools.shutil, "copyfile", side_effect=fail_local):
            with self.assertRaises(OSError):
                tools.prepare_release(self.root)
        self.assertEqual("previous", (self.root / "dist/previous.jar").read_text())
        self.assertEqual("previous-local", (self.root / "Test-v1.2.3-(paper).jar").read_text())

    def test_bad_tag_creates_no_release_files(self):
        with self.assertRaises(ValueError):
            tools.prepare_release(self.root, "v1.2.2")
        self.assertFalse((self.root / "dist").exists())

    def test_release_files_checksums_and_notes(self):
        self.assertEqual(1, len(tools.prepare_release(self.root)))
        for line in (self.root / "dist/SHA256SUMS.txt").read_text().splitlines():
            digest, name = line.split(None, 1)
            self.assertEqual(digest, hashlib.sha256((self.root / "dist" / name.strip()).read_bytes()).hexdigest())
        notes = (self.root / "dist/RELEASE_NOTES.md").read_text(encoding="utf-8")
        self.assertIn("Eine Korrektur.", notes)
        self.assertNotIn("Alte Änderung.", notes)

    def test_retired_version_is_skipped_and_not_reused(self):
        settings = tools.config(self.root)
        settings["retiredVersions"] = ["v1.2.4"]
        self.write("scripts/project.json", json.dumps(settings))
        with self.assertRaises(ValueError):
            tools.set_version(self.root, "v1.2.4")
        self.assertEqual("v1.2.5", tools.set_version(self.root, increment="patch"))

    def test_version_update_preserves_documented_history(self):
        before = (self.root / "docs/index.html").read_bytes()
        self.assertEqual("v1.3.0", tools.set_version(self.root, increment="minor"))
        self.assertEqual(before, (self.root / "docs/index.html").read_bytes())
        self.assertIn("v1.3.0", (self.root / "paper/pom.xml").read_text())

    def test_unsafe_jar_paths_and_bundled_platform_classes(self):
        path = self.root / "paper/target/Test-v1.2.3-paper.jar"
        pristine = path.read_bytes()
        for name in ("../secret", "/absolute", "C:/absolute", "org/bukkit/World.class", "org/junit/Test.class", "org/mockito/Mock.class"):
            with self.subTest(name=name):
                path.write_bytes(pristine)
                with zipfile.ZipFile(path, "a") as archive:
                    archive.writestr(name, "invalid")
                with self.assertRaises(ValueError):
                    tools.check_jars(self.root)

    def test_required_libraries_and_versions(self):
        path = self.root / "paper/target/Test-v1.2.3-paper.jar"
        pristine = path.read_bytes()
        settings = tools.config(self.root)
        settings.update(requiredEntries=["META-INF/LICENSE"], libraryVersions={"META-INF/library_version.txt": "2.14.0"})
        artifact = settings["artifacts"][0]
        for value in (None, "2.13.0", "2.14.0"):
            path.write_bytes(pristine)
            with zipfile.ZipFile(path, "a") as archive:
                archive.writestr("META-INF/LICENSE", "license")
                if value:
                    archive.writestr("META-INF/library_version.txt", value)
            if value == "2.14.0":
                tools.check_jar(path, artifact, "v1.2.3", settings)
            else:
                with self.assertRaises(ValueError):
                    tools.check_jar(path, artifact, "v1.2.3", settings)

    def test_failed_version_update_restores_previous_poms(self):
        original = tools.write_text
        calls = []
        def fail_second(path, text):
            calls.append(path)
            if len(calls) == 2:
                raise OSError("disk full")
            original(path, text)
        before = {p: p.read_bytes() for p in self.root.rglob("pom.xml")}
        with mock.patch.object(tools, "write_text", side_effect=fail_second):
            with self.assertRaises(OSError):
                tools.set_version(self.root, increment="patch")
        for path, data in before.items():
            self.assertEqual(data, path.read_bytes())


class CommandStandardTest(unittest.TestCase):
    def manifest(self):
        from command_standard import REQUIRED
        return {"name": "Test", "artifacts": [{"module": "paper", "metadata": "plugin.yml"}],
                "commands": {"root": "test", "package": "de.lightrixx.test.command",
                    "messages": "paper/src/main/resources/messages.yml",
                    "entries": [{"name": name, "syntax": name, "description": "Beschreibung",
                        "permissions": ["test." + name], "min": 0, "max": 0, "route": [name]}
                        for name in sorted(REQUIRED)]}}

    def test_incomplete_ambiguous_and_unsafe_contracts_are_rejected(self):
        from command_standard import contract
        mutations = [lambda m: m["commands"].update(root="other"),
                     lambda m: m["commands"].update(package="../../outside"),
                     lambda m: m["commands"]["entries"].pop(),
                     lambda m: m["commands"]["entries"][0].update(aliases=["reload"]),
                     lambda m: m["commands"]["entries"][0].update(min=2, max=1)]
        for mutation in mutations:
            manifest = self.manifest()
            mutation(manifest)
            with self.subTest(manifest=manifest), self.assertRaises(ValueError):
                contract(manifest)

    def test_runtime_templates_use_the_project_package_and_canonical_routes(self):
        from command_standard import runtime_files
        manifest = self.manifest()
        manifest["commands"]["entries"][0]["route"] = ["admin", "diagnostics"]
        files = runtime_files(Path(__file__).resolve().parents[1], manifest)
        self.assertEqual(3, len(files))
        for name, data in files.items():
            self.assertTrue(name.startswith("paper/src/"))
            self.assertNotIn(b"@PACKAGE@", data)
            self.assertTrue(data.startswith(b"package de.lightrixx.test.command;"))
        catalog = next(data for name, data in files.items() if name.endswith("BefehlsKatalog.java"))
        self.assertIn(b'List.of("admin", "diagnostics")', catalog)

    def test_metadata_text_and_runtime_drift_are_detected(self):
        from command_standard import check, runtime_files, command_table, command_readme, permission_table
        manifest = self.manifest()
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            (root / "scripts").mkdir()
            (root / "scripts/project.json").write_text(json.dumps(manifest), encoding="utf-8")
            (root / "pom.xml").write_text('<project xmlns="http://maven.apache.org/POM/4.0.0"><modules><module>paper</module></modules></project>', encoding="utf-8")
            templates = Path(__file__).resolve().parent / "templates"
            for template in templates.glob("*.template"):
                target = root / "scripts/templates" / template.name
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(template.read_bytes())
            for name, data in runtime_files(root, manifest).items():
                target = root / name
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(data)
            resource = root / manifest["commands"]["messages"]
            resource.parent.mkdir(parents=True)
            keys = ["kopf", "fuss", "leer", "syntax", "seite", "unbekannt", "kein-recht", "nur-spieler"]
            keys += [e["name"] for e in manifest["commands"]["entries"]]
            resource.write_text("standard-dauer: 30m\n" + "".join("standard-" + key + ": 'Text'\n" for key in keys), encoding="utf-8")
            (root / "docs").mkdir()
            (root / "docs/index.html").write_text(command_table(manifest["commands"]), encoding="utf-8")
            (root / "README.md").write_text(command_readme(manifest["commands"]), encoding="utf-8")
            metadata = resource.with_name("plugin.yml")
            valid = "commands:\n  test:\n    usage: /test help\npermissions:\n"
            valid += "  test.admin: {description: Verwaltung, default: op}\n"
            valid += "".join("  test." + e["name"] + ": {default: op}\n" for e in manifest["commands"]["entries"])
            metadata.write_text(valid, encoding="utf-8")
            (root / "docs/index.html").write_text(command_table(manifest["commands"]) + permission_table(root, manifest), encoding="utf-8")
            check(root)
            metadata.write_text(valid.replace("  test.reload:", "  wrong.reload:"), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "Berechtigungsübersicht|Befehlsrecht fehlt"):
                check(root)
            metadata.write_text(valid, encoding="utf-8")
            resource.write_text("standard-kopf: 'Text'\n", encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "Befehlstexte"):
                check(root)

    def test_permission_metadata_keeps_defaults_descriptions_and_children(self):
        from command_standard import permission_definitions
        text = '''commands:
  test:
    usage: /test help
permissions:
  test.help: { description: Hilfe, default: true }
  test.admin:
    description: Verwaltung ohne Bypass.
    default: op
    children:
      test.help: true
      test.bypass: false
  test.bypass: { description: Schutz umgehen., default: false }
website: https://example.com/
'''
        permissions = permission_definitions(text)
        self.assertEqual("Hilfe", permissions["test.help"]["description"])
        self.assertEqual("Verwaltung ohne Bypass.", permissions["test.admin"]["description"])
        self.assertEqual({"test.help": "true", "test.bypass": "false"}, permissions["test.admin"]["children"])
        self.assertEqual("false", permissions["test.bypass"]["default"])

    def test_duplicate_cyclic_and_implicitly_granted_protection_rights_are_rejected(self):
        from command_standard import permission_definitions, check_permissions
        with self.assertRaises(ValueError):
            permission_definitions("permissions:\n  test.use: {default: true}\n  test.use: {default: true}\n")
        valid = {"test.admin": {"default": "op", "children": {"test.reload": "true"}},
                 "test.reload": {"default": "op", "children": {}},
                 "test.bypass": {"default": "false", "children": {}}}
        check_permissions(valid, "test")
        valid["test.reload"]["children"]["test.admin"] = "true"
        with self.assertRaisesRegex(ValueError, "Zyklische"):
            check_permissions(valid, "test")
        valid["test.reload"]["children"] = {"test.bypass": "true"}
        with self.assertRaisesRegex(ValueError, "Schutzumgehung"):
            check_permissions(valid, "test")


if __name__ == "__main__":
    unittest.main()
