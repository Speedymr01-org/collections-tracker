#requires -Version 5.1
<#
.SYNOPSIS
    Builds the Collections Tracker mod for Fabric and Forge on Minecraft 26.2 and 26.3.

.DESCRIPTION
    Requires JDK 25. The script looks for it in JAVA_HOME, the Adoptium install
    directory, a local jdk25 folder (next to this repo or under mc-plugins),
    and Program Files. Each loader/Minecraft version combination is built
    separately and copied into dist/.

.PARAMETER Target
    all (default), fabric or forge.

.PARAMETER McVersion
    all (default), 26.2 or 26.3.

.PARAMETER Clean
    Stop Gradle daemons and remove build outputs and dist/ before building.

.PARAMETER Retries
    Number of extra attempts for each loader/Minecraft version if the Gradle build fails.
    Useful for transient network timeouts in the Forge mavenizer during CI builds.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\build.ps1
    powershell -ExecutionPolicy Bypass -File .\build.ps1 -Target fabric -McVersion 26.3
    powershell -ExecutionPolicy Bypass -File .\build.ps1 -Clean
    powershell -ExecutionPolicy Bypass -File .\build.ps1 -Target forge -Retries 2
#>
[CmdletBinding()]
param(
    [ValidateSet('all', 'fabric', 'forge')]
    [string]$Target = 'all',
    [ValidateSet('all', '26.2', '26.3')]
    [string]$McVersion = 'all',
    [switch]$Clean,
    [ValidateRange(0, 10)]
    [int]$Retries = 0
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
    foreach ($relative in @('build', 'common\build', 'fabric\build', 'forge\build', 'dist')) {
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
$versions = switch ($McVersion) {
    'all' { @('26.2', '26.3') }
    default { @($McVersion) }
}

$dist = Join-Path $root 'dist'
New-Item -ItemType Directory -Force -Path $dist | Out-Null

# Rich console shows Gradle's progress/spinner in an interactive terminal; plain is
# needed for CI logs and redirected output.
$consoleMode = if ($env:GITHUB_ACTIONS -or $env:CI -or [Console]::IsOutputRedirected) { 'plain' } else { 'rich' }

$results = New-Object System.Collections.Generic.List[object]
foreach ($version in $versions) {
    foreach ($loader in $loaders) {
        Write-Step "Building $loader for Minecraft $version (Gradle task :${loader}:build -Pmc_version=$version)"
        $maxAttempts = 1 + $Retries
        for ($attempt = 1; ; $attempt++) {
            # --configure-on-demand keeps a Fabric build from configuring :forge (and
            # running its mavenizer decompile step) when the Forge cache is cold.
            & $gradlew ":${loader}:build" "-Pmc_version=${version}" --configure-on-demand "--console=$consoleMode" --no-watch-fs
            $exitCode = $LASTEXITCODE
            if ($exitCode -eq 0) {
                break
            }
            if ($attempt -ge $maxAttempts) {
                throw "Gradle build failed for $loader on Minecraft $version with exit code $exitCode after $attempt attempt(s)."
            }
            Write-Warning "Gradle build failed for $loader on Minecraft $version (attempt $attempt of $maxAttempts, exit code $exitCode). Retrying..."
            Start-Sleep -Seconds 10
        }
        $libs = Join-Path $root "$loader\build\$version\libs"
        if (-not (Test-Path -LiteralPath $libs)) {
            throw "Expected jar output folder was not created: $libs"
        }
        $jar = Get-ChildItem -LiteralPath $libs -Filter '*.jar' -File |
            Where-Object { $_.Name -notmatch '(sources|javadoc)' } |
            Sort-Object LastWriteTime -Descending |
            Select-Object -First 1
        if (-not $jar) {
            throw "No jar was produced for $loader on Minecraft $version in $libs"
        }
        $destination = Join-Path $dist $jar.Name
        Copy-Item -LiteralPath $jar.FullName -Destination $destination -Force
        $results.Add([pscustomobject]@{
            Loader    = $loader
            Minecraft = $version
            Path      = $destination
            SizeKB    = [math]::Round($jar.Length / 1KB, 1)
        })
        Write-Host "Built $loader $version jar: $destination ($([math]::Round($jar.Length / 1KB, 1)) KB)" -ForegroundColor Green
    }
}

Write-Host ""
Write-Host "Build complete. Output jars in dist/:" -ForegroundColor Green
foreach ($result in $results) {
    Write-Host ("  {0,-6} MC {1,-5} {2} ({3} KB)" -f $result.Loader, $result.Minecraft, $result.Path, $result.SizeKB)
}
Write-Host ""
Write-Host "Install the jar matching your loader and Minecraft version into your Minecraft mods folder."
