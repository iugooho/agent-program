# 一键启动：智能体服务（8100）+ 后端（8080）+ 前端（5173）
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$py = Join-Path $root ".venv\Scripts\python.exe"

# 1) 智能体服务：多智能体引擎 + HTTP 外壳，Java 通过 internal-token 调它
if (-not (Test-Path $py)) {
    Write-Host "没找到 .venv。先跑：python -m venv .venv; .venv\Scripts\python.exe -m pip install -r agent_core\requirements.txt" -ForegroundColor Yellow
    exit 1
}
$busy = Get-NetTCPConnection -LocalPort 8100 -State Listen -ErrorAction SilentlyContinue
if ($busy) {
    Write-Host "==> 8100 已被占用，跳过智能体服务" -ForegroundColor DarkGray
} else {
    Start-Process -FilePath $py -ArgumentList "-m", "uvicorn", "server:app", "--host", "127.0.0.1", "--port", "8100" `
        -WorkingDirectory (Join-Path $root "agent_core") -WindowStyle Minimized
    Write-Host "==> 智能体服务启动在 http://127.0.0.1:8100" -ForegroundColor Cyan
}

# 2) 后端：新窗口运行
Start-Process -FilePath "cmd" -ArgumentList "/c", "mvn -f backend\pom.xml compile exec:java" -WorkingDirectory $root

# 3) 前端：当前窗口
Set-Location (Join-Path $root "frontend")
if (-not (Test-Path node_modules)) { npm install }
npm run dev
