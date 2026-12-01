# Start the FastAPI agent service on the port configured by APP_AGENT_BASE_URL.
param(
    [int]$Port = 0
)

$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot
$python = Join-Path $root ".venv\Scripts\python.exe"
$envFile = Join-Path $root "agent_core\.env"
$localEnvFile = Join-Path $root ".env.local"

if ($Port -le 0) {
    $baseUrl = "http://127.0.0.1:8100"
    if (Test-Path -LiteralPath $localEnvFile) {
        $configured = Get-Content -LiteralPath $localEnvFile |
            Where-Object { $_ -match '^\s*APP_AGENT_BASE_URL\s*=' } |
            Select-Object -First 1
        if ($configured) {
            $baseUrl = ($configured -split "=", 2)[1].Trim().Trim('"')
        }
    }
    $Port = ([Uri]$baseUrl).Port
}

if (-not (Test-Path -LiteralPath $python)) {
    throw "Missing .venv. Create it and install agent_core\requirements.txt first."
}

if (-not (Test-Path -LiteralPath $envFile)) {
    throw "Missing agent_core\.env. Copy agent_core\.env.example and configure the API keys first."
}

Push-Location (Join-Path $root "agent_core")
try {
    & $python -m uvicorn server:app --host 127.0.0.1 --port $Port --reload
}
finally {
    Pop-Location
}
