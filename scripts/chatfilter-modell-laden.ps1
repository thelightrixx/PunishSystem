<# ================================================================
# PunishSystem - chatfilter-modell-laden.ps1
# Lädt die Chatfilter-Artefakte (vocab + ONNX-Modell) mit
# SHA-256-Prüfung in den Chatfilter-Ordner des Velocity-Proxys.
#
# Aufruf:
#   .\scripts\chatfilter-modell-laden.ps1 -Zielordner "E:\Proxy\plugins\PunishSystemVelocity\chatfilter"
#   .\scripts\chatfilter-modell-laden.ps1 -Zielordner "...\chatfilter" -ModellUrl "https://..." -ModellHash "<SHA-256>"
#   Ohne -ModellHash gilt der Hash des hier beschriebenen Modells; für ein eigenes
#   Modell den passenden SHA-256 der Datei angeben.
#
# KI-Modell: ankekat1000/toxic-bert-german
# (https://huggingface.co/ankekat1000/toxic-bert-german),
# CC-BY-NC-SA-4.0 (Namensnennung, nur nicht-kommerziell, gleiche
# Lizenz bei Weitergabe), exportiert nach ONNX + dynamisch INT8.
# Wird NICHT mit dem Plugin verteilt - Verantwortung und Lizenz-
# Compliance liegen beim Serverbetreiber (bei Shop/Kommerz prüfen!).
# Ohne -ModellUrl wird ein vorhandenes Modell geprüft. Bei fehlendem
# oder abweichendem Modell folgt die Anleitung für den Selbst-Export.
# Beim Ersetzen eines bestehenden Modellpaars den Proxy vorher stoppen.
# ================================================================
#>
param(
    [string]$Zielordner = "",
    [string]$ModellUrl = "",
    [string]$ModellHash = "95979FBCDC34784670CBD11BEAA7952B743BEEA7B1DD7E64908AEE5AD00AC825"
)

$ErrorActionPreference = "Stop"
$VocabUrl = "https://huggingface.co/ankekat1000/toxic-bert-german/resolve/main/vocab.txt"
$VocabHash = "982F8396EC746DB0ED414DCC4789398AB6B365663CADA50F776AFB905DACBB61"

if ([string]::IsNullOrWhiteSpace($Zielordner)) {
    Write-Host "[FEHLER] Bitte -Zielordner angeben (plugins\PunishSystemVelocity\chatfilter auf dem Proxy)."
    exit 1
}
$Provider = $null
$Drive = $null
$Zielordner = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath(
    $Zielordner, [ref]$Provider, [ref]$Drive)
if ($Provider.Name -ne 'FileSystem') { throw 'Der Zielordner muss auf dem Dateisystem liegen.' }
if ($ModellHash -notmatch '^[0-9a-f]{64}$') { throw '-ModellHash muss eine SHA-256-Prüfsumme sein.' }
[IO.Directory]::CreateDirectory($Zielordner) | Out-Null
Write-Host "Zielordner: $Zielordner"

function Hat-DateiHash($Pfad, $Hash) {
    return (Test-Path -LiteralPath $Pfad -PathType Leaf) -and
        (Get-FileHash -LiteralPath $Pfad -Algorithm SHA256).Hash -eq $Hash
}

function Zeige-SelbstExport($ModellDatei) {
    Write-Host ""
    if (Test-Path -LiteralPath $ModellDatei) {
        Write-Warning "Die vorhandene Modelldatei hat einen abweichenden Hash: $ModellDatei"
        Write-Host 'Vorhandenes Modell und Vokabular bleiben erhalten.'
    } else {
        Write-Host 'Modelldatei fehlt.'
    }
    Write-Host "Selbst-Export (einmalig auf einem PC mit Python):"
    Write-Host "  pip install torch --index-url https://download.pytorch.org/whl/cpu"
    Write-Host "  pip install `"optimum[onnxruntime]`" transformers"
    Write-Host "  optimum-cli export onnx --model ankekat1000/toxic-bert-german --task text-classification --framework pt ./tbg-onnx"
    Write-Host "  python -c `"from onnxruntime.quantization import quantize_dynamic,QuantType; quantize_dynamic('./tbg-onnx/model.onnx','./modell_int8.onnx',weight_type=QuantType.QInt8)`""
    Write-Host "Erwartetes SHA-256: $ModellHash"
    Write-Host "Datei danach als modell_int8.onnx nach $Zielordner legen."
    Write-Host 'Für Stufe 2 werden Modell und Vokabular benötigt.'
}

$Sperre = [IO.FileStream]::new((Join-Path $Zielordner '.modell-laden.lock'),
    [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None, 4096,
    [IO.FileOptions]::DeleteOnClose)
try {
    $ModellDatei = Join-Path $Zielordner 'modell_int8.onnx'
    $VocabDatei = Join-Path $Zielordner 'vocab.txt'
    $OhneModellDownload = [string]::IsNullOrWhiteSpace($ModellUrl)
    $ModellGueltig = Hat-DateiHash $ModellDatei $ModellHash
    if ($OhneModellDownload -and !$ModellGueltig) { Zeige-SelbstExport $ModellDatei }

    # Bei einer vorhandenen, ungeprüften Modelldatei ihr Vokabular nicht ersetzen.
    if (!$OhneModellDownload -or $ModellGueltig -or !(Test-Path -LiteralPath $ModellDatei)) {
        $Quellen = @(@{ Pfad = $VocabDatei; Hash = $VocabHash; Url = $VocabUrl })
        if (!$OhneModellDownload) {
            $Quellen += @{ Pfad = $ModellDatei; Hash = $ModellHash; Url = $ModellUrl }
        } elseif ($ModellGueltig) {
            Write-Host 'Bereits vorhanden und geprüft: modell_int8.onnx'
        }

        $Geaendert = @($Quellen | Where-Object {
            if (Hat-DateiHash $_.Pfad $_.Hash) {
                Write-Host "Bereits vorhanden und geprüft: $(Split-Path $_.Pfad -Leaf)"
                return $false
            }
            return $true
        })
        if ($Geaendert.Count) {
            $Zwischenordner = Join-Path $Zielordner ('.modell-laden-' + [Guid]::NewGuid().ToString('N'))
            $ErhalteSicherungen = $false
            [IO.Directory]::CreateDirectory($Zwischenordner) | Out-Null
            try {
                foreach ($Datei in $Geaendert) {
                    $Name = Split-Path $Datei.Pfad -Leaf
                    $Datei.Neu = Join-Path $Zwischenordner ($Name + '.neu')
                    $Datei.Vorher = Join-Path $Zwischenordner ($Name + '.alt')
                    Write-Host "[INFO] Lade $Name ..."
                    Invoke-WebRequest -Uri $Datei.Url -OutFile $Datei.Neu -UseBasicParsing -TimeoutSec 300
                    if (!(Hat-DateiHash $Datei.Neu $Datei.Hash)) {
                        throw "SHA-256 stimmt nicht. Vorhandene Dateien bleiben erhalten: $($Datei.Pfad)"
                    }
                }

                $Gesichert = [System.Collections.Generic.List[hashtable]]::new()
                $Uebernommen = [System.Collections.Generic.List[hashtable]]::new()
                try {
                    # Erst alle betroffenen alten Dateien aus dem sichtbaren Paar nehmen.
                    foreach ($Datei in $Geaendert) {
                        if ([IO.File]::Exists($Datei.Pfad)) {
                            [IO.File]::Move($Datei.Pfad, $Datei.Vorher)
                            $Gesichert.Add($Datei)
                        }
                    }
                    foreach ($Datei in $Geaendert) {
                        [IO.File]::Move($Datei.Neu, $Datei.Pfad)
                        $Uebernommen.Add($Datei)
                    }
                } catch {
                    $Uebernahmefehler = $_
                    $Ruecksetzfehler = foreach ($Datei in $Uebernommen) {
                        try {
                            [IO.File]::Delete($Datei.Pfad)
                        } catch {
                            "$($Datei.Pfad): $_"
                        }
                    }
                    # Solange noch neue Dateien sichtbar sind, keine alten daneben zurücklegen.
                    if (!$Ruecksetzfehler) {
                        $Ruecksetzfehler = foreach ($Datei in $Gesichert) {
                            try { [IO.File]::Move($Datei.Vorher, $Datei.Pfad) }
                            catch { "$($Datei.Pfad): $_" }
                        }
                    }
                    if ($Ruecksetzfehler) {
                        $ErhalteSicherungen = $true
                        throw "Austausch fehlgeschlagen: $Uebernahmefehler. Rückkehr fehlgeschlagen: $Ruecksetzfehler. Sicherungen: $Zwischenordner. Vor dem Modell-Sync das vollständige Paar wiederherstellen."
                    }
                    throw
                }

                foreach ($Datei in $Geaendert) {
                    if (![IO.File]::Exists($Datei.Vorher)) { continue }
                    $Backup = $Datei.Pfad + '.bak'
                    try {
                        if ([IO.File]::Exists($Backup)) {
                            [IO.File]::Replace($Datei.Vorher, $Backup, [System.Management.Automation.Language.NullString]::Value)
                        } else {
                            [IO.File]::Move($Datei.Vorher, $Backup)
                        }
                    } catch {
                        $ErhalteSicherungen = $true
                        Write-Warning "Das geprüfte Paar ist abgelegt. Sicherung konnte nicht nach $Backup verschoben werden: $_. Vorherige Datei: $($Datei.Vorher)"
                    }
                }
            } finally {
                if (!$ErhalteSicherungen) {
                    try {
                        foreach ($Datei in $Geaendert) {
                            if ($Datei.Neu) { [IO.File]::Delete($Datei.Neu) }
                        }
                        [IO.Directory]::Delete($Zwischenordner)
                    } catch {
                        Write-Warning "Zwischenordner konnte nicht bereinigt werden: $Zwischenordner. $_"
                    }
                }
            }
        }
    }
} finally {
    $Sperre.Dispose()
}
Write-Host 'Auf dem Proxy plugins/PunishSystemVelocity/config/general.yml öffnen.'
Write-Host 'chatfilter.aktiv auf true und den gewünschten Kanal unter chatfilter.kanaele auf ki setzen.'
Write-Host 'Nach dem vollständigen Austausch des Paars den Proxy starten. Bei Bedarf /chatfilter sync ausführen.'
