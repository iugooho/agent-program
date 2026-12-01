# 一键启动：智能体服务 + 后端（8080）+ 前端（5173）
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$envFile = Join-Path $root ".env.local"

if (-not (Test-Path -LiteralPath $envFile)) {
    throw "缺少 .env.local。请先复制 .env.local.example 并替换其中的 CHANGE_ME_* 占位符。"
}

foreach ($rawLine in Get-Content -LiteralPath $envFile) {
    $line = $rawLine.Trim()
    if ([string]::IsNullOrWhiteSpace($line) -or $line.StartsWith("#")) {
        continue
    }
    $separator = $line.IndexOf("=")
    if ($separator -lt 1) {
        throw ".env.local 存在无效配置行：$rawLine"
    }
    $name = $line.Substring(0, $separator).Trim()
    $value = $line.Substring($separator + 1).Trim().Trim('"')
    [Environment]::SetEnvironmentVariable($name, $value, "Process")
}

# 1) 智能体服务：多智能体引擎 + HTTP 外壳，Java 通过 internal-token 调它
$py = Join-Path $root ".venv\Scripts\python.exe"
if (-not (Test-Path -LiteralPath $py)) {
    Write-Host "==> 未找到 .venv，跳过智能体服务；后端将以规则降级模式启动" -ForegroundColor Yellow
}
else {
    $agentBaseUrl = if ($env:APP_AGENT_BASE_URL) { $env:APP_AGENT_BASE_URL } else { "http://127.0.0.1:8100" }
    $agentUri = [Uri]$agentBaseUrl
    $agentPort = $agentUri.Port
    $busy = Get-NetTCPConnection -LocalPort $agentPort -State Listen -ErrorAction SilentlyContinue
    if ($busy) {
        Write-Host "==> $agentPort 已被占用，跳过智能体服务" -ForegroundColor DarkGray
    } else {
        Start-Process -FilePath $py -ArgumentList "-m", "uvicorn", "server:app", "--host", "127.0.0.1", "--port", "$agentPort" `
            -WorkingDirectory (Join-Path $root "agent_core") -WindowStyle Hidden `
            -RedirectStandardOutput (Join-Path $root "agent-dev.out.log") `
            -RedirectStandardError (Join-Path $root "agent-dev.err.log")
        Write-Host "==> 智能体服务启动在 $agentBaseUrl" -ForegroundColor Cyan
    }
}

# 2) 后端：复用 dev-backend.ps1 的 Maven/JDK 检测
$busy = Get-NetTCPConnection -LocalPort 8080 -State Listen -ErrorAction SilentlyContinue
if ($busy) {
    Write-Host "==> 8080 已被占用，跳过后端服务" -ForegroundColor DarkGray
}
else {
    $backendScript = Join-Path $PSScriptRoot "dev-backend.ps1"
    Start-Process -FilePath "powershell.exe" `
        -ArgumentList "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "`"$backendScript`"" `
        -WorkingDirectory $root -WindowStyle Hidden `
        -RedirectStandardOutput (Join-Path $root "backend-dev.out.log") `
        -RedirectStandardError (Join-Path $root "backend-dev.err.log")
    Write-Host "==> 后端服务启动在 http://127.0.0.1:8080" -ForegroundColor Cyan
}

# 3) 前端：当前窗口
Set-Location (Join-Path $root "frontend")
if (-not (Test-Path node_modules)) { npm install }
npm run dev
