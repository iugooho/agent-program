@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0.."
if not exist ".venv\Scripts\python.exe" (
  echo 没找到 .venv，先建环境：python -m venv .venv ^&^& .venv\Scripts\python.exe -m pip install -r agent_core\requirements.txt
  exit /b 1
)
start "agent" cmd /c "cd agent_core && ..\.venv\Scripts\python.exe -m uvicorn server:app --host 127.0.0.1 --port 8100"
start "backend" cmd /c "mvn -f backend\pom.xml compile exec:java"
cd frontend
if not exist node_modules ( call npm install )
call npm run dev
