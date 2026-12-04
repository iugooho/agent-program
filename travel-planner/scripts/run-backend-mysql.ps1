# Start the backend against MySQL (prod profile) instead of the in-memory H2.
# Keeps the H2 profile untouched: nothing here changes application-*.yml.
#
# Usage:
#   .\scripts\run-backend-mysql.ps1                 # port 8081, db travel_tp
#   .\scripts\run-backend-mysql.ps1 -Port 8080 -DbName travel
#
# Secrets are read from, in order: .env.local at repo root, then -AgentEnv file.
# Never commit real keys.

param(
    [int]$Port = 8081,
    [string]$DbName = "travel_tp",
    [string]$DbHost = "127.0.0.1",
    [int]$DbPort = 3306,
    [string]$DbUser = "travel",
    [string]$DbPassword = "1234",
    [string]$AgentUrl = "http://127.0.0.1:8101",
    [string]$AgentEnv = "D:\大学\软件工程\TripStar\travel-planner\agent_core\.env",
    [switch]$SkipBuild
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$jar = Join-Path $root "backend\target\travel-planner-backend-1.0.0-SNAPSHOT.jar"
$logDir = Join-Path $root "logs"
New-Item -ItemType Directory -Force -Path $logDir | Out-Null

function Import-EnvFile([string]$path) {
    if (-not (Test-Path -LiteralPath $path)) { return $false }
    foreach ($raw in Get-Content -LiteralPath $path) {
        $line = $raw.Trim()
        if ([string]::IsNullOrWhiteSpace($line) -or $line.StartsWith("#")) { continue }
        $i = $line.IndexOf("=")
        if ($i -lt 1) { continue }
        $name = $line.Substring(0, $i).Trim()
        $value = $line.Substring($i + 1).Trim().Trim('"')
        if ($value -and $value -notlike "CHANGE_ME*" -and $value -notlike "your-*") {
            [Environment]::SetEnvironmentVariable($name, $value, "Process")
        }
    }
    return $true
}

Import-EnvFile (Join-Path $root ".env.local") | Out-Null
Import-EnvFile $AgentEnv | Out-Null

if (-not $SkipBuild -or -not (Test-Path -LiteralPath $jar)) {
    $mvn = (Get-Command mvn -ErrorAction SilentlyContinue).Source
    if (-not $mvn) { $mvn = "C:\Users\xxx\tools\apache-maven-3.9.9\bin\mvn.cmd" }
    if (-not $env:JAVA_HOME) { $env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21.0.13.9-hotspot" }
    Write-Host "Building backend ..."
    & $mvn -B -o -q -DskipTests -f (Join-Path $root "backend\pom.xml") package
    if ($LASTEXITCODE -ne 0) { throw "maven package failed (exit $LASTEXITCODE)" }
}

if (-not $env:JAVA_HOME) { $env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21.0.13.9-hotspot" }

$env:SPRING_PROFILES_ACTIVE = "prod"
$env:SPRING_AI_MODEL_CHAT = "deepseek"
$env:DB_URL = "jdbc:mysql://${DbHost}:${DbPort}/${DbName}?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&rewriteBatchedStatements=true"
$env:DB_USERNAME = $DbUser
$env:DB_PASSWORD = $DbPassword
$env:APP_AUTH_REDIS_ENABLED = "false"
$env:APP_EMAIL_MODE = "disabled"
$env:APP_AGENT_BASE_URL = $AgentUrl
$env:APP_CORS_ALLOWED_ORIGINS = "http://localhost:5175,http://127.0.0.1:5175,http://localhost:5174,http://127.0.0.1:5174"
if (-not $env:APP_JWT_SECRET) {
    $env:APP_JWT_SECRET = "tripstar-local-jwt-secret-please-change-1234567890"
}

$out = Join-Path $logDir "backend-$Port.out.log"
$err = Join-Path $logDir "backend-$Port.err.log"
Write-Host "Backend -> http://localhost:$Port   db=$DbName@${DbHost}:$DbPort   agent=$AgentUrl"
Write-Host "Logs    -> $out"

$proc = Start-Process -FilePath (Join-Path $env:JAVA_HOME "bin\java.exe") `
    -ArgumentList @("-jar", "`"$jar`"", "--server.port=$Port") `
    -RedirectStandardOutput $out -RedirectStandardError $err -WindowStyle Hidden -PassThru

Write-Host "Started pid=$($proc.Id). Tail with: Get-Content '$out' -Wait"
