#requires -Version 5.1
<#
.SYNOPSIS
    Builds the Collections Tracker mod for Fabric and Forge and reports the jar paths.

.DESCRIPTION
    Requires JDK 25. The script looks for it in JAVA_HOME, the Adoptium install
    directory, the local jdk25 folder (next to this repo or under mc-plugins),
    and Program Files. Progress and the produced jar paths are printed at the end.

.PARAMETER Target
    all (default), fabric or forge.

.PARAMETER Clean
    Run the Gradle clean task before building.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\build.ps1
    powershell -ExecutionPolicy Bypass -File .\build.ps1 -Target fabric -Clean
#>
[CmdletBinding()]
param(
    [ValidateSet('all', 'fabric', 'forge')]
    [string]$Target = 'all',
    [switch]$Clean
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root

function Write-Step {
    param([string]$Message)
    Write-Host ""
    Write-Host "==> $Message" -ForegroundColor Cyan
}

function Test-Jdk25 {
    param([string]$JdkHome)
    if ([string]::IsNullOrWhiteSpace($JdkHome)) { return $false }
    $java = Join-Path $JdkHome 'bin\java.exe'
    $javac = Join-Path $JdkHome 'bin\javac.exe'
    if (-not (Test-Path -LiteralPath $java) -or -not (Test-Path -LiteralPath $javac)) { return $false }
    try {
        # cmd.exe merges stderr into stdout, avoiding Windows PowerShell's
        # NativeCommandError behaviour when ErrorActionPreference is Stop.
        $first = (& cmd.exe /c "`"$java`" -version 2>&1" | Select-Object -First 1 | Out-String)
        return ($first -match '"25(\.|")')
    } catch {
        return $false
    }
}

function Find-Jdk25 {
    $candidates = New-Object System.Collections.Generic.List[string]
    if ($env:JAVA_HOME) { $candidates.Add($env:JAVA_HOME) }
    $candidates.Add('C:\Program Files\Eclipse Adoptium\jdk-25.0.5.8-hotspot')
    $candidates.Add((Join-Path $env:USERPROFILE 'OneDrive\Programming\mc-plugins\jdk25'))
    $candidates.Add((Join-Path $env:USERPROFILE 'OneDrive\Programming\mc-mods\jdk25'))
    $candidates.Add((Join-Path (Split-Path -Parent $root) 'jdk25'))
    $candidates.Add((Join-Path $root 'jdk25'))
    foreach ($base in @('C:\Program Files\Eclipse Adoptium', 'C:\Program Files\Java', 'C:\Program Files\Microsoft')) {
        if (Test-Path -LiteralPath $base) {
            Get-ChildItem -LiteralPath $base -Directory -ErrorAction SilentlyContinue |
                Where-Object { $_.Name -match '25' } |
                ForEach-Object { $candidates.Add($_.FullName) }
        }
    }
    $seen = @{}
    foreach ($candidate in $candidates) {
        $expanded = [Environment]::ExpandEnvironmentVariables($candidate)
        if ($seen.ContainsKey($expanded)) { continue }
        $seen[$expanded] = $true
        if (Test-Jdk25 -JdkHome $expanded) { return $expanded }
    }
    return $null
}

Write-Step "Collections Tracker build"
$javaHome = Find-Jdk25
if (-not $javaHome) {
    throw "JDK 25 was not found. Set JAVA_HOME to a JDK 25 installation or install one from https://adoptium.net/."
}
$env:JAVA_HOME = $javaHome
$env:Path = (Join-Path $javaHome 'bin') + ';' + $env:Path
Write-Host "Java 25: $javaHome"
Write-Host "Project: $root"

$gradlew = Join-Path $root 'gradlew.bat'
if (-not (Test-Path -LiteralPath $gradlew)) {
    throw "Gradle wrapper not found at $gradlew"
}

function Remove-BuildDirectory {
    param([string]$Path)
    if (-not (Test-Path -LiteralPath $Path)) { return }
    for ($attempt = 1; $attempt -le 6; $attempt++) {
        try {
            Remove-Item -LiteralPath $Path -Recurse -Force -ErrorAction Stop
        } catch {
            Start-Sleep -Milliseconds (400 * $attempt)
        }
        if (-not (Test-Path -LiteralPath $Path)) { return }
    }
    if (Test-Path -LiteralPath $Path) {
        throw "Could not remove $Path. Close any running game or Gradle daemon and try again."
    }
}

if ($Clean) {
    Write-Step "Cleaning previous build outputs"
    # On Windows/OneDrive the Gradle daemon and antivirus scanners can hold file
    # handles inside build folders, which makes the stock :clean tasks fail.
    # Stopping the daemon and removing the outputs directly is reliable.
    Write-Host "Stopping Gradle daemons..."
    try {
        & $gradlew --stop 2>&1 | Out-Null
    } catch {
        # --stop is best effort.
    }
    Start-Sleep -Milliseconds 500
    foreach ($relative in @('build', 'common\build', 'fabric\build', 'forge\build')) {
        $dir = Join-Path $root $relative
        Remove-BuildDirectory -Path $dir
        if (Test-Path -LiteralPath $dir) {
            throw "Clean failed: $dir still exists."
        }
    }
    Write-Host "Build outputs removed." -ForegroundColor Green
}

$loaders = switch ($Target) {
    'all' { @('fabric', 'forge') }
    'fabric' { @('fabric') }
    'forge' { @('forge') }
}

$results = New-Object System.Collections.Generic.List[object]
foreach ($loader in $loaders) {
    Write-Step "Building $loader (Gradle task :${loader}:build)"
    & $gradlew ":${loader}:build" --console=plain --no-watch-fs
    if ($LASTEXITCODE -ne 0) {
        throw "Gradle build failed for $loader with exit code $LASTEXITCODE."
    }
    $libs = Join-Path $root "$loader\build\libs"
    if (-not (Test-Path -LiteralPath $libs)) {
        throw "Expected jar output folder was not created: $libs"
    }
    $jar = Get-ChildItem -LiteralPath $libs -Filter '*.jar' -File |
        Where-Object { $_.Name -notmatch '(sources|javadoc)' } |
        Sort-Object LastWriteTime -Descending |
        Select-Object -First 1
    if (-not $jar) {
        throw "No jar was produced for $loader in $libs"
    }
    $results.Add([pscustomobject]@{
        Loader = $loader
        Path   = $jar.FullName
        SizeKB = [math]::Round($jar.Length / 1KB, 1)
    })
    Write-Host "Built $loader jar: $($jar.FullName) ($([math]::Round($jar.Length / 1KB, 1)) KB)" -ForegroundColor Green
}

Write-Host ""
Write-Host "Build complete. Output jars:" -ForegroundColor Green
foreach ($result in $results) {
    Write-Host ("  {0,-6} {1} ({2} KB)" -f $result.Loader, $result.Path, $result.SizeKB)
}
Write-Host ""
Write-Host "Install the jar for your loader into your Minecraft mods folder."
