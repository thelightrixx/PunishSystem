"""Verhalten der PunishSystem-Werkzeuge mit lokalen Testdateien prüfen."""
from pathlib import Path
import hashlib
import os
import shutil
import subprocess
import tempfile
import unittest
import zipfile


SCRIPTS = Path(__file__).resolve().parent
POWERSHELL = shutil.which("powershell.exe")


@unittest.skipUnless(POWERSHELL, "Windows PowerShell fehlt.")
class LocalToolsTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory(prefix="Werkzeuge mit Umlaut Ä ")
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        self.caller = self.root / "Aufruf"
        self.caller.mkdir()

    def run_script(self, *arguments, **environment):
        # Aus PowerShell 7 geerbte Module können die Windows-PowerShell-Cmdlets verdecken.
        child_env = {key: value for key, value in os.environ.items() if key.upper() != "PSMODULEPATH"}
        return subprocess.run(
            [POWERSHELL, "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", *map(str, arguments)],
            cwd=self.root, env={**child_env, **environment}, capture_output=True,
            encoding="utf-8", errors="replace", timeout=30,
        )

    def prepare_server(self, properties, actual_version="1.21.8"):
        scripts = self.root / "scripts"
        scripts.mkdir()
        launcher = scripts / "dev-test.ps1"
        source = (SCRIPTS / launcher.name).read_text(encoding="utf-8-sig")
        # Nur die JDK-Suche ersetzen. Der restliche Einstieg startet einen echten nativen Kindprozess.
        start = source.index("function Find-Jdk25")
        end = source.index("$JavaExe = Find-Jdk25", start)
        launcher.write_text(source[:start] + "function Find-Jdk25 { $env:U2W_JAVA_STUB }\n\n" + source[end:],
                            encoding="utf-8-sig")
        java = self.root / "JDK/bin/java.cmd"
        java.parent.mkdir(parents=True)
        java.write_text(
            '@echo off\r\n"%ComSpec%" /d /u /c cd > "%U2W_START_LOG%"\r\nexit /b 17\r\n',
            encoding="ascii", newline="")
        (self.root / "pom.xml").write_text("<project><version>v1.2.3</version></project>", encoding="ascii")
        bridge = self.root / "modules/bridge-1.21/target/PunishSystem-v1.2.3-bridge-1.21.jar"
        bridge.parent.mkdir(parents=True)
        bridge.write_bytes(b"new")
        server = self.root / "test-server"
        (server / "plugins").mkdir(parents=True)
        (server / "plugins/PunishSystemBridge.jar").write_bytes(b"old")
        (server / "server.properties").write_bytes(properties)
        (server / "eula.txt").write_text("eula=true\n", encoding="ascii")
        with zipfile.ZipFile(server / "paper.jar", "w") as archive:
            archive.writestr("META-INF/versions.list", f"{'0' * 64}\t{actual_version}\t{actual_version}/paper.jar\n")
        runner = self.root / "start.ps1"
        runner.write_text(
            "$ErrorActionPreference = 'Stop'\n"
            "[Console]::OutputEncoding = [Text.Encoding]::UTF8\n"
            "Set-Location -LiteralPath (Join-Path $PSScriptRoot 'Aufruf')\n"
            "& (Join-Path $PSScriptRoot 'scripts/dev-test.ps1') -NoBuild @args\n"
            "exit $LASTEXITCODE\n", encoding="ascii")
        log = self.root / "start.log"
        return server, log, lambda *args: self.run_script(runner, *args, U2W_JAVA_STUB=str(java), U2W_START_LOG=str(log))

    def test_paper_starts_in_checked_directory_and_reports_effective_settings(self):
        properties = "motd=Grüße\r\nserver-ip=127.0.0.1\r\nserver-port:24567\r\nonline-mode=false\r\n".encode()
        server, log, run = self.prepare_server(properties)
        result = run("-OnlineMode")
        self.assertEqual(17, result.returncode, result.stdout + result.stderr)
        self.assertEqual(server, Path(log.read_text(encoding="utf-16-le").strip()))
        self.assertIn("Online-Modus", result.stdout)
        self.assertIn("24567", result.stdout)
        self.assertEqual(properties.replace(b"online-mode=false", b"online-mode=true"),
                         (server / "server.properties").read_bytes())

    def test_existing_online_mode_is_reported_without_rewriting_properties(self):
        properties = b"server-ip=127.0.0.1\nserver-port=23456\nonline-mode=true\n"
        server, _, run = self.prepare_server(properties)
        result = run()
        self.assertEqual(17, result.returncode, result.stdout + result.stderr)
        self.assertIn("Online-Modus", result.stdout)
        self.assertIn("23456", result.stdout)
        self.assertEqual(properties, (server / "server.properties").read_bytes())

    def test_ambiguous_binding_is_rejected_before_altering_server_files(self):
        properties = b"server-ip=127.0.0.1\nserver-ip : 0.0.0.0\nonline-mode=false\n"
        server, log, run = self.prepare_server(properties)
        result = run("-OnlineMode")
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertIn("server-ip", result.stderr)
        self.assertFalse(log.exists())
        self.assertEqual(properties, (server / "server.properties").read_bytes())
        self.assertEqual(b"old", (server / "plugins/PunishSystemBridge.jar").read_bytes())

    def test_wrong_paper_version_is_rejected_before_bridge_copy(self):
        server, log, run = self.prepare_server(b"server-ip=127.0.0.1\n", actual_version="26.1")
        result = run()
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertIn("26.1", result.stderr)
        self.assertFalse(log.exists())
        self.assertEqual(b"old", (server / "plugins/PunishSystemBridge.jar").read_bytes())

    def test_renamed_bridge_is_rejected_before_copy_or_start(self):
        server, log, run = self.prepare_server(b"server-ip=127.0.0.1\n")
        alias = server / "plugins/bridge-1.21.jar"
        with zipfile.ZipFile(alias, "w") as archive:
            archive.writestr("plugin.yml", "name: 'PunishSystemBridge' # local copy\nversion: v1.2.3\n")
        before = alias.read_bytes()
        result = run("-PrepareOnly")
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertIn(alias.name, result.stderr)
        self.assertFalse(log.exists())
        self.assertEqual(b"old", (server / "plugins/PunishSystemBridge.jar").read_bytes())
        self.assertEqual(before, alias.read_bytes())

    def test_unrelated_plugin_is_preserved(self):
        server, log, run = self.prepare_server(b"server-ip=127.0.0.1\n")
        jar = server / "plugins/other.jar"
        with zipfile.ZipFile(jar, "w") as archive:
            archive.writestr("plugin.yml", "name: OtherPlugin\nversion: 1.0\n")
        before = jar.read_bytes()
        result = run("-PrepareOnly")
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertFalse(log.exists())
        self.assertEqual(b"new", (server / "plugins/PunishSystemBridge.jar").read_bytes())
        self.assertEqual(before, jar.read_bytes())

    def prepare_model_helper(self):
        vocabulary = hashlib.sha256(b"vocab").hexdigest()
        model = hashlib.sha256(b"model").hexdigest()
        helper = self.root / "model-helper.ps1"
        source = (SCRIPTS / "chatfilter-modell-laden.ps1").read_text(encoding="utf-8-sig")
        helper.write_text(source.replace("982F8396EC746DB0ED414DCC4789398AB6B365663CADA50F776AFB905DACBB61",
                                         vocabulary), encoding="utf-8-sig")
        target = self.caller / "Modellablage"
        target.mkdir()
        runner = self.root / "model.ps1"
        runner.write_text("""
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [Text.Encoding]::UTF8
Import-Module Microsoft.PowerShell.Utility
Set-Location -LiteralPath (Join-Path $PSScriptRoot 'Aufruf')
[Environment]::CurrentDirectory = $PSScriptRoot
function Invoke-WebRequest {
    param($Uri, $OutFile, [switch]$UseBasicParsing, $TimeoutSec)
    if ($Uri -like '*/vocab.txt') {
        [IO.File]::WriteAllText($OutFile, 'vocab')
    } else {
        [IO.File]::WriteAllText($OutFile, $env:U2W_MODEL_DOWNLOAD)
        if ($env:U2W_LOCK_MODEL -eq 'old') {
            $modelPath = Join-Path (Join-Path $PWD 'Modellablage') 'modell_int8.onnx'
            $script:lockedModel = [IO.File]::Open($modelPath, 'Open', 'Read', 'Read')
        } elseif ($env:U2W_LOCK_MODEL -eq 'new') {
            $script:lockedModel = [IO.File]::Open($OutFile, 'Open', 'Read', 'Read')
        }
    }
}
$script:lockedModel = $null
try {
    & (Join-Path $PSScriptRoot 'model-helper.ps1') -Zielordner 'Modellablage' -ModellHash $env:U2W_MODEL_HASH @args
    exit $LASTEXITCODE
} finally {
    if ($script:lockedModel) { $script:lockedModel.Dispose() }
}
""", encoding="ascii")
        return target, lambda *args, download="unexpected", lock="no": self.run_script(
            runner, *args, U2W_MODEL_HASH=model, U2W_MODEL_DOWNLOAD=download, U2W_LOCK_MODEL=lock)

    def test_model_helper_uses_powershell_location_and_accepts_existing_model(self):
        target, run = self.prepare_model_helper()
        (target / "modell_int8.onnx").write_bytes(b"model")
        result = run()
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertEqual(b"vocab", (target / "vocab.txt").read_bytes())
        self.assertFalse((self.root / target.name).exists())
        self.assertIn(str(target), result.stdout)
        self.assertIn("general.yml", result.stdout)
        self.assertIn("chatfilter.kanaele auf ki", result.stdout)
        self.assertIn("/chatfilter sync", result.stdout)
        self.assertNotIn("Selbst-Export", result.stdout)

    def test_model_hash_mismatch_preserves_existing_pair(self):
        target, run = self.prepare_model_helper()
        model = target / "modell_int8.onnx"
        vocab = target / "vocab.txt"
        model.write_bytes(b"model from before")
        vocab.write_bytes(b"vocab from before")
        result = run("-ModellUrl", "https://example.invalid/model")
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertIn("SHA-256 stimmt nicht", result.stderr)
        self.assertEqual(b"model from before", model.read_bytes())
        self.assertEqual(b"vocab from before", vocab.read_bytes())
        self.assertEqual({"modell_int8.onnx", "vocab.txt"}, {path.name for path in target.iterdir()})

    def test_locked_second_old_file_restores_existing_pair(self):
        target, run = self.prepare_model_helper()
        model = target / "modell_int8.onnx"
        vocab = target / "vocab.txt"
        model.write_bytes(b"model from before")
        vocab.write_bytes(b"vocab from before")
        result = run("-ModellUrl", "https://example.invalid/model", download="model", lock="old")
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertIn('"Move"', result.stderr)
        self.assertEqual(b"model from before", model.read_bytes())
        self.assertEqual(b"vocab from before", vocab.read_bytes())
        self.assertEqual({"modell_int8.onnx", "vocab.txt"}, {path.name for path in target.iterdir()})

    def test_locked_new_model_restores_pair_after_first_file_was_installed(self):
        target, run = self.prepare_model_helper()
        model = target / "modell_int8.onnx"
        vocab = target / "vocab.txt"
        model.write_bytes(b"model from before")
        vocab.write_bytes(b"vocab from before")
        result = run("-ModellUrl", "https://example.invalid/model", download="model", lock="new")
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertIn('"Move"', result.stderr)
        self.assertEqual(b"model from before", model.read_bytes())
        self.assertEqual(b"vocab from before", vocab.read_bytes())
        stage, = target.glob(".modell-laden-*")
        self.assertEqual({"modell_int8.onnx.neu"}, {path.name for path in stage.iterdir()})

    def test_matching_download_replaces_both_files_and_keeps_backups(self):
        target, run = self.prepare_model_helper()
        model = target / "modell_int8.onnx"
        vocab = target / "vocab.txt"
        model.write_bytes(b"model from before")
        vocab.write_bytes(b"vocab from before")
        result = run("-ModellUrl", "https://example.invalid/model", download="model")
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertEqual(b"model", model.read_bytes())
        self.assertEqual(b"vocab", vocab.read_bytes())
        self.assertEqual(b"model from before", (target / "modell_int8.onnx.bak").read_bytes())
        self.assertEqual(b"vocab from before", (target / "vocab.txt.bak").read_bytes())

    def test_manual_export_keeps_existing_unverified_pair(self):
        target, run = self.prepare_model_helper()
        model = target / "modell_int8.onnx"
        vocab = target / "vocab.txt"
        model.write_bytes(b"model from before")
        vocab.write_bytes(b"vocab from before")
        result = run()
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertIn("Selbst-Export", result.stdout)
        self.assertEqual(b"model from before", model.read_bytes())
        self.assertEqual(b"vocab from before", vocab.read_bytes())

    def test_first_manual_export_prepares_standard_vocabulary(self):
        target, run = self.prepare_model_helper()
        result = run()
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertIn("Selbst-Export", result.stdout)
        self.assertEqual(b"vocab", (target / "vocab.txt").read_bytes())
        self.assertEqual({"vocab.txt"}, {path.name for path in target.iterdir()})
