# Requires: PowerShell 5.1+
# Start backend only (local H2 profile, Redis disabled) for the itinerary engine self-test.
# Usage: .\scripts\dev-backend.ps1
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$envFile = Join-Path $root ".env.local"

if (-not (Test-Path -LiteralPath $envFile)) {
    throw "Missing .env.local. Copy .env.local.example to .env.local and replace CHANGE_ME_* placeholders first."
}

foreach ($rawLine in Get-Content -LiteralPath $envFile) {
    $line = $rawLine.Trim()
    if ([string]::IsNullOrWhiteSpace($line)) { continue }
    if ($line.StartsWith("#")) { continue }
    $separator = $line.IndexOf("=")
    if ($separator -lt 1) { continue }
    $name = $line.Substring(0, $separator).Trim()
    $value = $line.Substring($separator + 1).Trim().Trim('"')
    [Environment]::SetEnvironmentVariable($name, $value, "Process")
}

$mvn = Get-Command mvn -ErrorAction SilentlyContinue
if ($null -eq $mvn) {
    $found = Get-ChildItem -Path (Join-Path $HOME ".m2\wrapper\dists") -Filter "mvn.cmd" -Recurse -ErrorAction SilentlyContinue |
        Select-Object -First 1
    if ($null -eq $found) {
        throw "mvn not found. Add Maven to PATH, or unpack Maven under %USERPROFILE%\.m2\wrapper\dists."
    }
    $mvnExe = $found.FullName
}
else {
    $mvnExe = $mvn.Source
}

# The project compiles with release 21, so a JDK 21 must win over whatever JAVA_HOME says.
$jdk21 = Get-ChildItem -Path (Join-Path $HOME ".jdks") -Directory -ErrorAction SilentlyContinue |
    Where-Object {
        (Test-Path -LiteralPath (Join-Path $_.FullName "bin\java.exe")) -and
        ((Get-Content -LiteralPath (Join-Path $_.FullName "release") -Raw -ErrorAction SilentlyContinue) -match 'JAVA_VERSION="21(\.|")')
    } |
    Sort-Object Name -Descending |
    Select-Object -First 1
if ($null -ne $jdk21) {
    $env:JAVA_HOME = $jdk21.FullName
}
elseif (-not $env:JAVA_HOME) {
    throw "No JDK found. Put a JDK 21 under %USERPROFILE%\.jdks or set JAVA_HOME."
}

Write-Host "JAVA_HOME = $env:JAVA_HOME"
Write-Host "MVN       = $mvnExe"
Write-Host "Backend   = http://localhost:8080  (H2 console: /h2-console, user sa, empty password)"
Write-Host ""

Push-Location $root
try {
    & $mvnExe -B -f backend/pom.xml spring-boot:run
}
finally {
    Pop-Location
}
