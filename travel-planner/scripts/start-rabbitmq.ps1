<#
    启动本地便携版 RabbitMQ（让埋点真的走消息队列）。

    为什么是便携版：
    这台机器没装 Docker，也没有 Erlang。RabbitMQ 的 Windows 包依赖 Erlang 运行时，
    所以这里用「解压即用」的两个 zip，全部放在 $env:USERPROFILE\.travel-planner\tools 下：
        otp_win64_*.zip        -> Erlang/OTP（RabbitMQ 运行时）
        rabbitmq-server-windows-*.zip -> RabbitMQ 本体
    不装系统服务、不写注册表、不开机自启，删掉 tools 目录就等于卸载。

    用法：
        启动：powershell -ExecutionPolicy Bypass -File scripts\start-rabbitmq.ps1
        停止：powershell -ExecutionPolicy Bypass -File scripts\start-rabbitmq.ps1 -Stop
    可选参数：
        -Port         AMQP 端口，默认 5673（不用 5672，避免和别处默认端口撞车）
        -ConsolePort  管理台端口，默认 15672
#>
param(
    [switch]$Stop,
    [int]$Port = 5673,
    [int]$ConsolePort = 15672
)

$ErrorActionPreference = 'Stop'

$tools = Join-Path $env:USERPROFILE '.travel-planner\tools'
if (-not (Test-Path -LiteralPath $tools)) {
    throw "找不到 $tools，先把 otp_win64_*.zip 和 rabbitmq-server-windows-*.zip 解压到这里"
}

$erlHome = Get-ChildItem -LiteralPath $tools -Directory -Filter 'otp_win64*' |
    Sort-Object Name -Descending | Select-Object -First 1
$rmqHome = Get-ChildItem -LiteralPath $tools -Directory -Filter 'rabbitmq_server-*' |
    Sort-Object Name -Descending | Select-Object -First 1
if (-not $erlHome) { throw "没找到 Erlang 目录（tools 下应有 otp_win64_* 文件夹）" }
if (-not $rmqHome) { throw "没找到 RabbitMQ 目录（tools 下应有 rabbitmq_server-* 文件夹）" }

$sbin = Join-Path $rmqHome.FullName 'sbin'
$env:ERLANG_HOME = $erlHome.FullName
$env:PATH = (Join-Path $erlHome.FullName 'bin') + ';' + $env:PATH

# 数据、日志都落在用户目录下，别弄脏项目仓库
$env:RABBITMQ_BASE = Join-Path $env:USERPROFILE '.travel-planner\rabbitmq-data'
$env:RABBITMQ_NODE_PORT = "$Port"
$env:RABBITMQ_DIST_PORT = "$($Port + 1000)"     # 5673 -> 6673，避开其它 Erlang 节点

if ($Stop) {
    & (Join-Path $sbin 'rabbitmqctl.bat') stop
    exit 0
}

# 管理台插件（第一次启动时启用一次就够了，--offline 不需要节点先跑起来）
$pluginsFile = Join-Path $env:RABBITMQ_BASE 'enabled_plugins'
if (-not (Test-Path -LiteralPath $pluginsFile)) {
    New-Item -ItemType Directory -Path $env:RABBITMQ_BASE -Force | Out-Null
    & (Join-Path $sbin 'rabbitmq-plugins.bat') enable --offline rabbitmq_management | Out-Host
}

$running = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
if ($running) {
    Write-Host "RabbitMQ 已在运行（AMQP $Port，管理台 http://localhost:$ConsolePort ，账号 guest / guest）"
    exit 0
}

$log = Join-Path $env:TEMP 'rabbitmq.log'
Start-Process -FilePath (Join-Path $sbin 'rabbitmq-server.bat') `
    -WorkingDirectory $rmqHome.FullName `
    -RedirectStandardOutput $log `
    -RedirectStandardError "$log.err" `
    -WindowStyle Hidden

# 等端口真正可连：Erlang 启动要几秒，起不来就等 60 秒后报错并把日志尾巴打出来
$deadline = (Get-Date).AddSeconds(60)
do {
    Start-Sleep -Seconds 2
    $ready = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
} while (-not $ready -and (Get-Date) -lt $deadline)

if (-not $ready) {
    Write-Host 'RabbitMQ 60 秒内没起来，日志最后几行：'
    if (Test-Path -LiteralPath $log) { Get-Content -LiteralPath $log -Tail 20 }
    if (Test-Path -LiteralPath "$log.err") { Get-Content -LiteralPath "$log.err" -Tail 20 }
    throw '启动失败，看上面日志；常见原因：Erlang 目录不对、端口被占用'
}

Write-Host "RabbitMQ 已启动：AMQP localhost:$Port，管理台 http://localhost:$ConsolePort （guest / guest）"
Write-Host "日志：$log"
Write-Host "接后端时用：`$env:APP_STATS_MQ_ENABLED='true'; `$env:APP_RABBITMQ_PORT='$Port'"
