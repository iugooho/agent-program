<#
  run-backend.ps1
  不改仓库里任何已有文件，用独立的 JDK 21 把 travel-planner 后端跑起来。

  用法（在本文件所在目录执行）：
    .\run-backend.ps1                  # 本地 H2 + 关闭 Redis，端口 8080
    .\run-backend.ps1 -Port 8090       # 换端口
    .\run-backend.ps1 -Test            # 只跑测试，不启动
    .\run-backend.ps1 -Profile prod    # 走 application-prod.yml（需要 DB_* 环境变量）
    .\run-backend.ps1 -JdkHome "D:\jdks\jdk-21.0.13.1+2"

  说明：
    - 只用环境变量 + 命令行参数，不写进 pom.xml / application-*.yml。
    - 只设置当前进程的 JAVA_HOME / PATH，不影响你其它项目的 JDK 17。
#>

param(
    [string]$JdkHome = "D:\jdks\jdk-21.0.13.1+2",
    [int]$Port = 8080,
    [ValidateSet('local', 'prod')][string]$Profile = 'local',
    [switch]$Test
)

$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
$backend = Join-Path $repoRoot 'travel-planner\backend'
$pom = Join-Path $backend 'pom.xml'

if (-not (Test-Path $pom)) { throw "找不到后端 pom: $pom" }
if (-not (Test-Path (Join-Path $JdkHome 'bin\java.exe'))) { throw "找不到 JDK 21: $JdkHome" }

# ---- 进程级环境：只影响本进程及其子进程 ----
$env:JAVA_HOME = $JdkHome
$env:PATH = (Join-Path $JdkHome 'bin') + ';' + $env:PATH

Write-Host "== JDK ==" -ForegroundColor Cyan
$jvFile = Join-Path $env:TEMP 'tp-jv.txt'
cmd /c "`"$JdkHome\bin\java.exe`" -version > `"$jvFile`" 2>&1"
$jvLine = (Get-Content $jvFile -ErrorAction SilentlyContinue | Select-Object -First 1)
Write-Host "   $jvLine"
Write-Host "   JAVA_HOME = $env:JAVA_HOME"
Remove-Item $jvFile -ErrorAction SilentlyContinue

$mvnArgs = @('-B', '-f', $pom)

$dropVars = @(
    'SPRING_PROFILES_ACTIVE',
    'APP_AUTH_REDIS_ENABLED',
    'APP_EMAIL_MODE',
    'APP_JWT_SECRET',
    'APP_DEV_USER_PASSWORD',
    'APP_DEV_ADMIN_PASSWORD'
)

if ($Test) {
    foreach ($v in $dropVars) {
        Remove-Item -Path "Env:$v" -ErrorAction SilentlyContinue
    }
    Write-Host "== mvn test (no app profile env) ==" -ForegroundColor Cyan
    & mvn @mvnArgs '-o' 'test'
    exit $LASTEXITCODE
}

if ($Profile -eq 'local') {
    $env:SPRING_PROFILES_ACTIVE = 'local'
    $env:APP_AUTH_REDIS_ENABLED = 'false'
    $env:APP_EMAIL_MODE = 'local'
}

if ($Profile -eq 'prod') {
    $env:SPRING_PROFILES_ACTIVE = 'prod'
}

if ([string]::IsNullOrWhiteSpace($env:APP_JWT_SECRET)) {
    $env:APP_JWT_SECRET = 'dev-only-insecure-secret-change-me-32chars'
}

if ([string]::IsNullOrWhiteSpace($env:APP_DEV_USER_PASSWORD)) {
    $env:APP_DEV_USER_PASSWORD = 'CHANGE_ME_DEMO_PASSWORD'
}

if ([string]::IsNullOrWhiteSpace($env:APP_DEV_ADMIN_PASSWORD)) {
    $env:APP_DEV_ADMIN_PASSWORD = 'CHANGE_ME_ADMIN_PASSWORD'
}

Write-Host "== profile: $Profile   port: $Port ==" -ForegroundColor Cyan
if ($Profile -eq 'local') {
    Write-Host "   demo  / $env:APP_DEV_USER_PASSWORD" -ForegroundColor DarkGray
    Write-Host "   admin / $env:APP_DEV_ADMIN_PASSWORD" -ForegroundColor DarkGray
}

$runArg = "-Dspring-boot.run.arguments=--server.port=$Port"
& mvn @mvnArgs '-o' $runArg 'compile' 'spring-boot:run'
exit $LASTEXITCODE
