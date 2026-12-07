# 全国 5A 景区库一键初始化（Windows PowerShell）
#
# 依次执行:
#   db\sc-national-5a\01-schema.sql      建库建表
#   db\sc-national-5a\02-data.sql        377 条基础数据
#   db\sc-national-5a\03-grant.sql       给应用账号建账号 + 授 SELECT
#
# 用法:
#   .\scripts\init-5a-db.ps1
#   .\scripts\init-5a-db.ps1 -DbUser root -DbPassword 123456
#   .\scripts\init-5a-db.ps1 -AppPassword 'Travel@123456'
#   .\scripts\init-5a-db.ps1 -SkipGrant
#
# 前置: MySQL 8 已启动, mysql.exe 在 PATH 里或通过 -MySQLHome 指定。
# 注意: 会 DROP 并重建 scenic_spot 表, 重复执行是安全的(幂等)。

param(
    [string]$DbHost = "127.0.0.1",
    [int]$DbPort = 3306,
    [string]$DbUser = "root",
    [string]$DbPassword = "123456",
    [string]$AppUser = "travel",
    [string]$AppPassword = "Travel@123456",
    [string]$MySQLHome = "D:\mysql-8.0.46",
    [switch]$SkipGrant
)

$ErrorActionPreference = "Stop"

# 仓库根目录 = scripts 的上一层
$repoRoot = Split-Path -Parent $PSScriptRoot
$sqlDir = Join-Path $repoRoot "db\sc-national-5a"

$mysql = Join-Path $MySQLHome "bin\mysql.exe"
if (-not (Test-Path -LiteralPath $mysql)) {
    $found = Get-Command mysql.exe -ErrorAction SilentlyContinue
    if ($found) { $mysql = $found.Source }
    else { throw "找不到 mysql.exe，请用 -MySQLHome 指定 MySQL 安装目录" }
}

function Invoke-Sql([string]$file) {
    if (-not (Test-Path -LiteralPath $file)) { throw "缺少脚本：$file" }
    Write-Host ("[run] " + (Split-Path $file -Leaf))
    & $mysql --host=$DbHost --port=$DbPort --user=$DbUser "--password=$DbPassword" `
        --default-character-set=utf8mb4 --show-warnings -e "source $($file -replace '\\','/')"
    if ($LASTEXITCODE -ne 0) { throw "执行失败：$file" }
}

Invoke-Sql (Join-Path $sqlDir "01-schema.sql")
Invoke-Sql (Join-Path $sqlDir "02-data.sql")

if (-not $SkipGrant) {
    $grantSql = Join-Path $sqlDir "03-grant.sql"
    if (Test-Path -LiteralPath $grantSql) {
        # 03-grant.sql 用 @app_user / @app_pass 两个变量，这里只替换默认值。
        # 脚本自己会判断账号是否已存在：存在就只授权，不存在才建（避免覆盖已有密码）。
        $body = (Get-Content -LiteralPath $grantSql -Raw) `
            -replace "SET @app_user := 'travel';", "SET @app_user := '$AppUser';" `
            -replace "SET @app_pass := 'CHANGE_ME_TRAVEL_PASSWORD';", "SET @app_pass := '$AppPassword';"
        $tmp = Join-Path ([System.IO.Path]::GetTempPath()) "5a-grant.sql"
        [System.IO.File]::WriteAllText($tmp, $body, (New-Object System.Text.UTF8Encoding($false)))
        Invoke-Sql $tmp
        Remove-Item -LiteralPath $tmp -Force -ErrorAction SilentlyContinue
    }
}

$count = & $mysql --host=$DbHost --port=$DbPort --user=$DbUser "--password=$DbPassword" `
    --default-character-set=utf8mb4 -N -B -e "SELECT COUNT(*) FROM sc_national_5a.scenic_spot;"
Write-Host ""
Write-Host ("5A db ready: scenic_spot rows = " + $count.Trim())
Write-Host "Backend reads it via APP_SEARCH_5A_SCHEMA / APP_SEARCH_5A_TABLE (default sc_national_5a / scenic_spot)"
