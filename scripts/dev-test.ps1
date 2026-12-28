#Requires -Version 5.1
<#
.SYNOPSIS
    Baut PunishSystem und bereitet einen lokalen Paper-Server für Bridge-Tests vor.
.DESCRIPTION
    Der Server liegt unter test-server/ und muss an 127.0.0.1 gebunden sein.
    Für Tests von Strafen und Scopes ist zusätzlich ein eingerichteter Velocity-Proxy nötig.
    -PrepareOnly bereitet nur vor, -NoBuild verwendet die aktuelle gebaute Version.
    -AcceptEula bestätigt die Minecraft-EULA für diesen Testserver.
    -ResetData verschiebt Bridge-Daten in eine Sicherung unter .tools/test-backups/.
    Welten bleiben erhalten. -OnlineMode schaltet bei Bedarf den Online-Modus ein.
#>
[CmdletBinding()]
param(
    [string]$SpielerName = "",
    [string]$McVersion = "1.21.8",
    [string]$Ram = "2G",
    [ValidateRange(1, 65535)][int]$ServerPort = 25565,
    [switch]$OnlineMode,
    [switch]$NoBuild,
    [switch]$ResetData,
    [switch]$PrepareOnly,
    [switch]$AcceptEula
)

$ErrorActionPreference = "Stop"
$McVersion = $McVersion.TrimStart('vV')
if ($McVersion -notmatch '^[0-9]+(?:\.[0-9]+)+(?:-[a-zA-Z0-9.-]+)?$') {
    throw "Ungültige Paper-Version: $McVersion"
}

# --- 0. Root prüfen ---
$Root = [IO.Path]::GetFullPath((Split-Path -Parent $PSScriptRoot))
$PomPath = Join-Path $Root "pom.xml"
if (-not (Test-Path -LiteralPath $PomPath)) {
    throw "pom.xml nicht gefunden. Der Projektordner muss pom.xml enthalten."
}
$ServerDir = Join-Path $Root "test-server"
$PluginsDir = Join-Path $ServerDir "plugins"
$PaperJar = Join-Path $ServerDir "paper.jar"
$Eula = Join-Path $ServerDir "eula.txt"
$Props = Join-Path $ServerDir "server.properties"
$BridgeTarget = Join-Path $PluginsDir "PunishSystemBridge.jar"

function Assert-PaperVersion($Path) {
    try {
        $Archive = [IO.Compression.ZipFile]::OpenRead($Path)
        try {
            # Paperclip benennt seine zu startende Serverversion in META-INF/versions.list.
            $Entries = @($Archive.Entries | Where-Object { $_.FullName -ceq 'META-INF/versions.list' })
            if ($Entries.Count -ne 1 -or $Entries[0].Length -gt 4096) { throw 'Eindeutige Versionsliste fehlt.' }
            $Reader = [IO.StreamReader]::new($Entries[0].Open())
            try { $Metadata = $Reader.ReadToEnd().TrimEnd("`r`n") } finally { $Reader.Dispose() }
            if ($Metadata -cnotmatch '^[0-9a-fA-F]{64}\t([^\t\r\n]+)\t[^\t\r\n]+$') {
                throw 'Unbekanntes Format der Versionsliste.'
            }
            $Actual = $Matches[1]
        } finally { $Archive.Dispose() }
    } catch {
        throw "Paper-Version in $Path nicht lesbar: $_"
    }
    if ($Actual -cne $McVersion) {
        throw "Paper $Actual in $Path passt nicht zu -McVersion $McVersion. Gewünschte Version wählen oder paper.jar manuell austauschen."
    }
}

function Test-BridgeJar($Path) {
    try {
        $Archive = [IO.Compression.ZipFile]::OpenRead($Path)
        try {
            foreach ($Entry in $Archive.Entries) {
                if ($Entry.FullName -cnotin @('plugin.yml', 'paper-plugin.yml')) { continue }
                $Reader = [IO.StreamReader]::new($Entry.Open())
                try { $Metadata = $Reader.ReadToEnd() } finally { $Reader.Dispose() }
                if ($Metadata -match '(?m)^name[ \t]*:[ \t]*(?:"PunishSystemBridge"|''PunishSystemBridge''|PunishSystemBridge)[ \t]*(?:#[^\r\n]*)?\r?$') {
                    return $true
                }
            }
        } finally { $Archive.Dispose() }
    } catch {
        Write-Warning "Plugin-Metadaten von $Path konnten nicht gelesen werden: $_"
    }
    return $false
}

function Read-CheckedProperties($Path, [string[]]$Names) {
    # ISO-8859-1 bildet jedes Byte ab. So kann -OnlineMode gezielt ändern und alle anderen Bytes erhalten.
    # ReadAllText erkennt einen BOM selbst und würde die ursprüngliche Kodierung nicht erhalten.
    $Text = $PropertyEncoding.GetString([IO.File]::ReadAllBytes($Path))
    if ($Text -match '^(?:\xEF\xBB\xBF|\xFF\xFE|\xFE\xFF)') { throw "Byte Order Mark in $Path entfernen." }
    $Values = [System.Collections.Generic.Dictionary[string,object]]::new([StringComparer]::Ordinal)
    foreach ($Line in [regex]::Matches($Text, '[^\r\n]+')) {
        $Content = $Line.Value.TrimStart(" `t`f")
        if (!$Content -or $Content.StartsWith('#') -or $Content.StartsWith('!')) { continue }
        # Fortsetzungen und maskierte Schlüssel können die wirksame Bindung verstecken.
        if ($Content -match '(?<!\\)(?:\\\\)*\\$' -or
            $Line.Value -notmatch '^[ \t\f]*([^:= \t\f\\]+)(?:[ \t\f]*[:=][ \t\f]*|[ \t\f]+|$)(.*)$') {
            throw "Mehrdeutige Zeile in $Path. Schlüssel ohne Maskierung und Werte auf einer Zeile angeben."
        }
        $Key, $Value = $Matches[1], $Matches[2]
        if ($Names -ccontains $Key) {
            if ($Values.ContainsKey($Key)) { throw "$Key steht mehrfach in $Path." }
            $Values.Add($Key, @{ Value = $Value; Start = $Line.Index + $Line.Length - $Value.Length })
        }
    }
    return @{ Text = $Text; Values = $Values }
}

$PropertyEncoding = [Text.Encoding]::GetEncoding(28591)

# --- 1. JDK 25 aufloesen ---
function Find-Jdk25 {
    $Kandidaten = @()
    $Temurin25 = Join-Path $env:USERPROFILE ".jdks\temurin-25\bin\java.exe"
    if (Test-Path -LiteralPath $Temurin25) { $Kandidaten += $Temurin25 }
    $Temurin21 = Join-Path $env:USERPROFILE ".jdks\temurin-21.0.9\bin\java.exe"
    if (Test-Path -LiteralPath $Temurin21) { $Kandidaten += $Temurin21 }
    if (-not [string]::IsNullOrWhiteSpace($env:JAVA_HOME)) {
        $Kandidaten += (Join-Path $env:JAVA_HOME "bin\java.exe")
    }
    $Jbr = Get-ChildItem "C:\Program Files\JetBrains\IntelliJ IDEA*\jbr\bin\java.exe" -ErrorAction SilentlyContinue |
        Select-Object -First 1 -ExpandProperty FullName
    if ($Jbr) { $Kandidaten += $Jbr }
    $PathJava = (Get-Command "java.exe" -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source -ErrorAction SilentlyContinue)
    if ($PathJava) { $Kandidaten += $PathJava }
    foreach ($J in $Kandidaten) {
        if (-not (Test-Path -LiteralPath $J)) { continue }
        try {
            $Out = & $J --version | Out-String
            if ($Out -match '(?:openjdk|java) (?<major>\d+)' -and [int]$Matches.major -ge 25 -and (Test-Path -LiteralPath (Join-Path (Split-Path $J -Parent) "javac.exe"))) {
                return $J
            }
        } catch { Write-Verbose "JDK-Prüfung für $J fehlgeschlagen: $_" }
    }
    return $null
}

$JavaExe = Find-Jdk25
if (-not $JavaExe) {
    throw "Kein JDK 25 gefunden. Erwartet: %USERPROFILE%\.jdks\temurin-25\bin\java.exe oder JAVA_HOME auf JDK 25 setzen. Projekt baut mit JDK 25 (maven.compiler.release=21)."
}
$JavaHome = (Get-Item (Split-Path (Split-Path $JavaExe -Parent) -Parent)).FullName
# build.ps1 liest JAVA_HOME; ohne diese Zeile würde ein gefundenes JDK 25 nicht verwendet.
$env:JAVA_HOME = $JavaHome
Write-Host "JDK 25: $JavaExe"

# Derselbe vollständige Build wie in CI; -NoBuild verwendet vorhandene geprüfte Dateien.
if (!$NoBuild) { & (Join-Path $PSScriptRoot 'build.ps1') }

# Bridge-Modul passend zur Zielversion: 1.21.x -> bridge-1.21, neuere Paper -> bridge.
$BridgeModul = "bridge-1.21"
if ($McVersion -notmatch '^1\.21(?:[.-]|$)') {
    $BridgeModul = "bridge"
}
Write-Host "Bridge-Modul für Paper ${McVersion}: $BridgeModul"
[xml]$ProjectPom = Get-Content -LiteralPath $PomPath -Raw -Encoding UTF8
$Version = $ProjectPom.project.version
$JarPath = Join-Path $Root "modules/$BridgeModul/target/PunishSystem-$Version-$BridgeModul.jar"
if (!(Test-Path -LiteralPath $JarPath -PathType Leaf)) { throw "JAR fehlt: $JarPath. Zuerst vollständig bauen." }
$Jar = Get-Item -LiteralPath $JarPath
Write-Host "Bridge: $($Jar.FullName)"
Write-Host 'Für Moderations- und Scope-Tests muss die Bridge mit einem Velocity-Proxy verbunden sein.'

foreach ($Path in @($ServerDir, $PluginsDir, $PaperJar, $Props, $Eula, $BridgeTarget)) {
    $Item = Get-Item -LiteralPath $Path -Force -ErrorAction SilentlyContinue
    if ($Item -and ($Item.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw "Testserverpfad darf kein Link sein: $Path"
    }
}

# --- 4. Server-Ordner anlegen ---
if (-not (Test-Path -LiteralPath $ServerDir)) {
    New-Item -ItemType Directory -Path $ServerDir | Out-Null
}
if (-not (Test-Path -LiteralPath $PluginsDir)) {
    New-Item -ItemType Directory -Path $PluginsDir | Out-Null
}
Add-Type -AssemblyName System.IO.Compression.FileSystem
$OtherJars = @(Get-ChildItem -LiteralPath $PluginsDir -File -Force -Filter '*.jar' | Where-Object {
    $_.Name -ne 'PunishSystemBridge.jar' -and
        ($_.Name -like 'PunishSystem*.jar' -or (Test-BridgeJar $_.FullName))
})
if ($OtherJars.Count) {
    throw "Andere PunishSystem-JARs liegen im Testserver: $($OtherJars.Name -join ', '). Vor dem Start prüfen und doppelte Varianten entfernen."
}

# --- 5. Paper herunterladen (nur wenn fehlt, mit SHA256-Pruefung, Abbruch bei Mismatch) ---
if (-not (Test-Path -LiteralPath $PaperJar)) {
    Write-Host "Lade Paper $McVersion herunter (einmalig, ca. 50 MB)..."
    $TemporaryJar = Join-Path $ServerDir ([IO.Path]::GetRandomFileName() + '.tmp')
    try {
        $Antwort = Invoke-RestMethod -Uri "https://fill.papermc.io/v3/projects/paper/versions/$McVersion/builds" -TimeoutSec 30
        if ($Antwort -is [System.Array]) { $BuildListe = $Antwort }
        elseif ($null -ne $Antwort.builds) { $BuildListe = $Antwort.builds } else { $BuildListe = $Antwort }
        $Latest = ($BuildListe | Sort-Object id -Descending | Select-Object -First 1)
        $DlUrl = $Latest.downloads.'server:default'.url
        $ErwartetesSha = $Latest.downloads.'server:default'.checksums.sha256
        if ([string]::IsNullOrWhiteSpace($ErwartetesSha)) { $ErwartetesSha = $Latest.downloads.'server:default'.sha256 }
        if ([string]::IsNullOrWhiteSpace($ErwartetesSha)) { $ErwartetesSha = $Latest.downloads.application.sha256 }
        if ([string]::IsNullOrWhiteSpace($ErwartetesSha)) { $ErwartetesSha = $Latest.checksums.sha256 }
        if ([string]::IsNullOrWhiteSpace($ErwartetesSha)) { $ErwartetesSha = $Latest.sha256 }
        if ([string]::IsNullOrWhiteSpace($DlUrl)) { throw "Kein Download-Link in API-Antwort." }
        if ([string]::IsNullOrWhiteSpace($ErwartetesSha)) { throw "Kein SHA256 in API-Antwort (fail-closed, Abbruch)." }
        Write-Host "Build $($Latest.id) : $DlUrl"
        Invoke-WebRequest -Uri $DlUrl -OutFile $TemporaryJar -TimeoutSec 600
        $Aktuell = (Get-FileHash -LiteralPath $TemporaryJar -Algorithm SHA256).Hash
        if ($Aktuell.ToLowerInvariant() -ne $ErwartetesSha.Trim().ToLowerInvariant()) {
            throw "SHA256-Prüfsumme stimmt nicht."
        }
        Assert-PaperVersion $TemporaryJar
        [IO.File]::Move($TemporaryJar, $PaperJar)
        Write-Host "SHA256 ok."
    } catch {
        throw "Paper-Download fehlgeschlagen: $_. Paper $McVersion bei Bedarf manuell nach test-server/paper.jar laden."
    } finally {
        if (Test-Path -LiteralPath $TemporaryJar) { Remove-Item -LiteralPath $TemporaryJar -Force }
    }
    Write-Host "Paper gespeichert: $PaperJar"
} else {
    Assert-PaperVersion $PaperJar
    Write-Host "Paper vorhanden: $PaperJar"
}

# --- 6. Standard-Config (nur anlegen, nie ueberschreiben) ---
if (-not (Test-Path -LiteralPath $Eula)) {
    Set-Content -LiteralPath $Eula -Value "eula=false" -Encoding Ascii
}
if ($AcceptEula) { Set-Content -LiteralPath $Eula -Value "eula=true" -Encoding Ascii }
if (-not (Test-Path -LiteralPath $Props)) {
    $OnlineStr = "false"
    if ($OnlineMode) { $OnlineStr = "true" }
    $PropsContent = @(
        "# Auto-generiert von scripts/dev-test.ps1 (nur beim ersten Start, danach von Hand editierbar)",
        "motd=PunishSystem DEV",
        "server-ip=127.0.0.1",
        "server-port=$ServerPort",
        "online-mode=$OnlineStr",
        "white-list=false",
        "spawn-protection=0",
        "max-players=10",
        "difficulty=peaceful",
        "gamemode=creative",
        "enable-command-block=false"
    )
    Set-Content -LiteralPath $Props -Value $PropsContent -Encoding Ascii
}

$Properties = Read-CheckedProperties $Props @('server-ip', 'server-port', 'online-mode')
$Values = $Properties.Values
if ($Values['server-ip'].Value -cne '127.0.0.1') {
    throw 'Der lokale Testserver muss in server.properties ausdrücklich server-ip=127.0.0.1 verwenden.'
}
$EffectivePort = 25565
if ($Values.ContainsKey('server-port') -and
        ($Values['server-port'].Value -notmatch '^[0-9]{1,5}$' -or
        ![int]::TryParse($Values['server-port'].Value, [ref]$EffectivePort) -or
        $EffectivePort -lt 1 -or $EffectivePort -gt 65535)) {
    throw 'server-port in server.properties muss zwischen 1 und 65535 liegen.'
}
$EffectiveOnline = $true
$Mode = $Values['online-mode']
if ($Mode -and ![bool]::TryParse($Mode.Value, [ref]$EffectiveOnline)) {
    throw 'online-mode in server.properties muss true oder false sein.'
}
if (!$PrepareOnly -and (Read-CheckedProperties $Eula @('eula')).Values['eula'].Value -cne 'true') {
    throw 'Vor dem Start https://aka.ms/MinecraftEULA lesen und danach mit -AcceptEula starten.'
}
if ($OnlineMode -and !$EffectiveOnline) {
    $Text = $Properties.Text.Remove($Mode.Start, $Mode.Value.Length).Insert($Mode.Start, 'true')
    $TemporaryProps = Join-Path $ServerDir ([IO.Path]::GetRandomFileName() + '.tmp')
    try {
        [IO.File]::WriteAllBytes($TemporaryProps, $PropertyEncoding.GetBytes($Text))
        [IO.File]::Replace($TemporaryProps, $Props, [System.Management.Automation.Language.NullString]::Value)
    } finally {
        if (Test-Path -LiteralPath $TemporaryProps) { Remove-Item -LiteralPath $TemporaryProps -Force }
    }
    $EffectiveOnline = $true
}
if ($SpielerName) { Write-Host "Nach dem Start in der Serverkonsole ausführen: op $SpielerName" }

# --- 7. Plugin kopieren ---
Copy-Item -LiteralPath $Jar.FullName -Destination $BridgeTarget -Force
Write-Host "Plugin kopiert nach test-server/plugins/"

if ($ResetData) {
    $DataDir = Join-Path $PluginsDir "PunishSystemBridge"
    if (Test-Path -LiteralPath $DataDir) {
        $BackupRoot = [IO.Path]::GetFullPath((Join-Path $Root '.tools/test-backups'))
        $Backup = Join-Path $BackupRoot ([Guid]::NewGuid().ToString('N') + '-PunishSystemBridge')
        foreach ($Target in @($DataDir, $Backup)) {
            $AbsoluteTarget = [IO.Path]::GetFullPath($Target)
            if (!$AbsoluteTarget.StartsWith($Root + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) { throw 'Sicherungsziel liegt außerhalb des Projekts.' }
        }
        foreach ($Directory in @((Join-Path $Root '.tools'), $BackupRoot, $DataDir)) {
            if ((Test-Path -LiteralPath $Directory) -and ((Get-Item -LiteralPath $Directory).Attributes -band [IO.FileAttributes]::ReparsePoint)) { throw 'Sicherungsordner darf kein Verzeichnislink sein.' }
        }
        New-Item -ItemType Directory -Path $BackupRoot -Force | Out-Null
        Move-Item -LiteralPath $DataDir -Destination $Backup
        Write-Host "Bridge-Daten gesichert: $Backup"
    }
}

if ($PrepareOnly) { Write-Host "Testserver vorbereitet: $ServerDir"; return }

# --- 8. Starten ---
Write-Host ""
Write-Host "Starte Paper $McVersion auf Port $EffectivePort ..."
if (-not $EffectiveOnline) {
    Write-Host "Offline-Modus: im Launcher 'Ohne Konto spielen' bzw. beliebiger Name, Server-Adresse: localhost:$EffectivePort"
    Write-Host "Tipp: zweiten Client mit anderem Namen starten (z.B. Tester123) zum Bestrafen."
} else {
    Write-Host "Online-Modus: nur echte Accounts, Server-Adresse: localhost:$EffectivePort"
}
Write-Host "Beenden: in dieser Konsole 'stop' eingeben."
Write-Host ""

Push-Location -LiteralPath $ServerDir
try {
    $PSNativeCommandUseErrorActionPreference = $false
    & $JavaExe -Xms$Ram -Xmx$Ram -jar $PaperJar nogui
    $PaperExit = $LASTEXITCODE
} finally {
    Pop-Location
}
exit $PaperExit
