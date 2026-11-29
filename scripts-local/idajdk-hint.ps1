# 给 IDEA 用的 JDK 21 定义（Project Structure -> SDKs -> + -> JDK -> 选中本文件即可）

把你本机的 JDK 21 路径填进下面的字符串里，保存。
然后在 IDEA 里：
  File -> Project Structure -> SDKs -> + -> Add JDK... -> 选这个文件
  （IDEA 会读取 jdk.table.xml，把 homePath 指向的 JDK 注册进来）

如果 IDEA 不识别这个文件，直接指向 D:\jdks\jdk-21.0.13.1+2 目录也一样，效果相同。
#>

$JdkHome = 'D:\jdks\jdk-21.0.13.1+2'

if (-not (Test-Path (Join-Path $JdkHome 'bin\java.exe'))) {
    Write-Error "JDK 21 不存在：$JdkHome，请先改成实际路径"
    exit 1
}

$jdkTableDir = Join-Path $env:APPDATA 'JetBrains'
if (-not (Test-Path $jdkTableDir)) { Write-Error "找不到 IDEA 配置目录：$jdkTableDir"; exit 1 }

Write-Host "已找到 IDEA 配置目录：$jdkTableDir"
Write-Host "JDK 21 路径：$JdkHome"
Write-Host ""
Write-Host "接下来在 IDEA 里手动做三步（不需要改仓库任何文件）：" -ForegroundColor Cyan
Write-Host "  1. File -> Project Structure -> SDKs -> + -> Add JDK... -> $JdkHome"
Write-Host "  2. Project -> SDK = 21, Language level = 21"
Write-Host "  3. Modules -> travel-planner-backend -> Module SDK = 21"
Write-Host ""
Write-Host "运行后端：用 .run\backend-local-jdk21.run.xml（jreName 已是 21）"
Write-Host "或者直接：.\scripts-local\run-backend.ps1"
