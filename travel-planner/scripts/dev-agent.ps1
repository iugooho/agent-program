# Start the FastAPI agent service on 127.0.0.1:8100.
$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot
$python = Join-Path $root ".venv\Scripts\python.exe"
$envFile = Join-Path $root "agent_core\.env"

if (-not (Test-Path -LiteralPath $python)) {
    throw "Missing .venv. Create it and install agent_core\requirements.txt first."
}

if (-not (Test-Path -LiteralPath $envFile)) {
    throw "Missing agent_core\.env. Copy agent_core\.env.example and configure the API keys first."
}

Push-Location (Join-Path $root "agent_core")
try {
    & $python -m uvicorn server:app --host 127.0.0.1 --port 8100 --reload
}
finally {
    Pop-Location
}
