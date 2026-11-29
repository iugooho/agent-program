@echo off
chcp 65001 >nul
cd /d "%~dp0"
title TripPlanner Agent
if not exist ".env" (
  echo [提示] 未找到 .env，请复制 .env.example 为 .env 并填入 API Key。
  pause
  exit /b 1
)
rem 优先用项目自带的虚拟环境，没建才退回系统 python
set "PY=python"
if exist "..\.venv\Scripts\python.exe" set "PY=..\.venv\Scripts\python.exe"
"%PY%" main.py
if errorlevel 1 pause
