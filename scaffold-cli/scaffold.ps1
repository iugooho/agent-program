# scaffold-cli launcher (Windows PowerShell 5.1+).
# Uses the project Maven Wrapper and selects an installed JDK 21+ automatically.
param(
    [Parameter(ValueFromRemainingArguments = $true)]
    $Args
)

$ErrorActionPreference = "Stop"
$root = $PSScriptRoot
$jar = Join-Path $root "target\scaffold-cli-1.0.0.jar"

# Chinese output needs UTF-8 console + UTF-8 java streams.
try { chcp 65001 > $null } catch { }
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch { }

function Get-JavaMajor([string]$javaExe) {
    $previous = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $lines = & $javaExe -version 2>&1
        $code = $LASTEXITCODE
        $text = ($lines | ForEach-Object { $_.ToString() }) -join "`n"
        if ($code -ne 0) { return 0 }
        if ($text -match 'version "1\.(\d+)') { return [int]$Matches[1] }
        if ($text -match 'version "(\d+)') { return [int]$Matches[1] }
    } catch { }
    finally { $ErrorActionPreference = $previous }
    return 0
}

function Find-Java21 {
    $homes = @()
    if ($env:TRAVEL_PLANNER_JAVA_HOME) { $homes += $env:TRAVEL_PLANNER_JAVA_HOME }
    if ($env:JAVA_HOME) { $homes += $env:JAVA_HOME }
    $javaCmd = Get-Command java -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($javaCmd) {
        $homes += (Split-Path -Parent (Split-Path -Parent $javaCmd.Source))
    }
    $roots = @(
        (Join-Path $HOME ".jdks"),
        (Join-Path $HOME ".sdkman\candidates\java")
    )
    foreach ($base in @($env:ProgramFiles, $env:ProgramW6432, ${env:ProgramFiles(x86)})) {
        if ($base) {
            $roots += (Join-Path $base "Java")
            $roots += (Join-Path $base "Eclipse Adoptium")
            $roots += (Join-Path $base "Microsoft")
        }
    }
    foreach ($base in $roots) {
        if ($base -and (Test-Path -LiteralPath $base)) {
            $homes += (Get-ChildItem -LiteralPath $base -Directory -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName })
        }
    }
    $found = @()
    $seen = @{}
    foreach ($homeDir in $homes) {
        if (-not $homeDir) { continue }
        $exe = Join-Path $homeDir "bin\java.exe"
        if (-not (Test-Path -LiteralPath $exe)) { continue }
        $key = $exe.ToLowerInvariant()
        if ($seen.ContainsKey($key)) { continue }
        $seen[$key] = $true
        $major = Get-JavaMajor $exe
        if ($major -ge 21) {
            $found += [pscustomobject]@{ Home = $homeDir; Exe = $exe; Major = $major }
        }
    }
    return ($found | Sort-Object @{ Expression = { if ($_.Major -eq 21) { 0 } else { 1 } } }, @{ Expression = { $_.Major }; Descending = $true } | Select-Object -First 1)
}

$java = Find-Java21
if ($null -eq $java) {
    throw "JDK 21+ not found. Install a JDK and add it to PATH/JAVA_HOME, or set TRAVEL_PLANNER_JAVA_HOME."
}
$env:JAVA_HOME = $java.Home
$env:PATH = (Join-Path $java.Home "bin") + ";" + $env:PATH

if (-not (Test-Path $jar)) {
    $mvnw = Join-Path $root "mvnw.cmd"
    if (-not (Test-Path -LiteralPath $mvnw)) { throw "Missing Maven Wrapper: $mvnw" }
    Write-Host "==> building scaffold-cli" -ForegroundColor Cyan
    Push-Location $root
    try {
        & $mvnw -B "-DskipTests" package
        if ($LASTEXITCODE -ne 0) { throw "mvn package failed with exit code $LASTEXITCODE" }
    }
    finally { Pop-Location }
}

# PowerShell turns `a,b,c` into a nested array, so flatten recursively:
# it must reach java as `--deps a b c`, which the CLI accepts.
function Expand-ScaffoldArgs($items) {
    $flat = @()
    foreach ($item in $items) {
        if ($item -is [System.Array]) { $flat += Expand-ScaffoldArgs $item }
        else { $flat += $item }
    }
    return $flat
}

# @(...) is required: PowerShell unrolls a single-element array on return, and
# splatting a bare string passes it character by character ("list" -> l i s t).
$tokens = @(Expand-ScaffoldArgs $Args)
$jvmArgs = @("-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8", "-jar", $jar)

& $java.Exe @jvmArgs @tokens
exit $LASTEXITCODE
