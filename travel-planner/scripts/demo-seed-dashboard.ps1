<#
  大屏演示数据脚本
  ==================================================
  重要：这里生成的全部是【演示数据（demo）】，不是真实业务数据。
        仅用于答辩/演示时把「近 7 天趋势」「热门目的地」两张图填满，
        千万不要拿这些数字当作真实运营效果对外说明。

  分工：
    1. 近 6 天历史由后端启动时自动补：
       stats/infrastructure/demo/StatsDemoHistorySeeder.java
       开关 app.stats.demo-history.enabled（application-local.yml 默认打开，生产关闭）
       演示历史里出现的城市来自配置 app.stats.demo-history.cities，不再写死在代码里
    2. 今天的数据由本脚本产生：调用真实的 /api/v1/trips/plan 接口生成样例行程，
       走的还是真实埋点链路，只是请求内容是我编的（所以城市分布是 demo 的）

  城市不再写死：想跑哪些城市，用 -Cities 指定，例如
      .\demo-seed-dashboard.ps1 -Cities 拉萨,敦煌,张家界,黄山
  不传就用下面默认的 12 个。

  什么时候要跑：本地用 H2 内存库，后端一重启数据就清空，重启后跑一次本脚本即可。
#>

param(
    [string]$BaseUrl = 'http://localhost:8080',
    [string]$Username = 'admin',
    [string]$Password = 'Admin123456',
    [string]$Departure = '成都',
    [string[]]$Cities = @('杭州', '三亚', '西安', '重庆', '北京', '上海', '广州', '深圳', '厦门', '青岛', '拉萨', '昆明')
)

# 控制台按 UTF-8 输出，避免 5.1 下中文变成乱码
try { [Console]::OutputEncoding = [Text.Encoding]::UTF8 } catch { }

# PowerShell 5.1 的 Invoke-RestMethod 会按 Latin-1 解码 UTF-8 响应，中文变乱码。
# 这里统一走 Invoke-WebRequest + 手动 UTF-8 解码，保证返回的 JSON 中文正确。
function Invoke-Json {
    param(
        [string]$Uri,
        [string]$Method = 'Get',
        [hashtable]$Headers = @{},
        [string]$Body = ''
    )
    $params = @{ Uri = $Uri; Method = $Method; UseBasicParsing = $true; Headers = $Headers }
    if ($Body -ne '') {
        $params.ContentType = 'application/json; charset=utf-8'
        $params.Body = [Text.Encoding]::UTF8.GetBytes($Body)
    }
    $response = Invoke-WebRequest @params
    $bytes = $response.RawContentStream.ToArray()
    $text = [Text.Encoding]::UTF8.GetString($bytes)
    return ($text | ConvertFrom-Json)
}

$loginBody = @{ username = $Username; password = $Password; loginType = 'PASSWORD' } | ConvertTo-Json -Compress
$login = Invoke-Json -Uri "$BaseUrl/api/v1/auth/login" -Method Post -Body $loginBody
$headers = @{ Authorization = 'Bearer ' + $login.data.accessToken }

# 用 -File 调用时参数只能是一个字符串，这里把 "拉萨,敦煌" 这种写法拆成数组
$Cities = $Cities | ForEach-Object { $_ -split '[,，]' } | ForEach-Object { $_.Trim() } | Where-Object { $_ -ne '' }
if (-not $Cities -or $Cities.Count -eq 0) {
    Write-Host '城市列表为空，退出'
    exit 1
}

# 按城市动态拼请求：天数/人数/预算有变化，看起来才像不同人提的需求
$messages = @()
for ($i = 0; $i -lt $Cities.Count; $i++) {
    $city = $Cities[$i]
    $days = 2 + ($i % 4)
    $people = 1 + ($i % 2)
    $budget = $days * $people * 900
    $messages += ("从{0}去{1}玩 {2} 天，{3} 人，预算 {4}" -f $Departure, $city, $days, $people, $budget)
}

$ok = 0
foreach ($message in $messages) {
    try {
        $payload = @{ message = $message } | ConvertTo-Json -Compress
        Invoke-Json -Uri "$BaseUrl/api/v1/trips/plan" -Method Post -Headers $headers -Body $payload | Out-Null
        $ok++
    } catch {
        Write-Host ("生成失败：" + $message + " -> " + $_.Exception.Message)
    }
}

Write-Host ("已生成 {0} 条演示行程（共提交 {1} 条）" -f $ok, $messages.Count)
$overview = (Invoke-Json -Uri "$BaseUrl/api/v1/admin/stats/overview" -Headers $headers).data
Write-Host ("今日：UV={0} 行程={1} 成功率={2}% 降级={3}" -f $overview.uv, $overview.tripCnt, $overview.toolSuccessRate, $overview.degradedCnt)
Write-Host ("城市榜单：" + (($overview.topCities | ForEach-Object { $_.name + ':' + $_.value }) -join '  '))
