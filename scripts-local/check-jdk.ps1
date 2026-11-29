Write-Host "== JDK 21 check ==" -ForegroundColor Cyan

$candidates = @()
$candidates += 'D:\jdks\jdk-21.0.13.1+2'
$candidates += 'C:\Program Files\Java\jdk-21'
$candidates += (Join-Path $env:USERPROFILE '.jdks\temurin-21')
$candidates += (Join-Path $env:USERPROFILE '.jdks\jbr-21')

$found = @()
foreach ($c in $candidates) {
    $javaExe = Join-Path $c 'bin\java.exe'
    if (Test-Path $javaExe) {
        $found += $c
    }
}

if ($found.Count -eq 0) {
    Write-Host "no JDK 21 found" -ForegroundColor Yellow
    Write-Host "download: https://api.adoptium.net/v3/binary/latest/21/ga/windows/x64/jdk/hotspot/normal/eclipse"
    exit 1
}

$jvFile = Join-Path $env:TEMP 'tp-jv2.txt'
foreach ($f in $found) {
    cmd /c "`"$f\bin\java.exe`" -version > `"$jvFile`" 2>&1"
    $line = Get-Content $jvFile -ErrorAction SilentlyContinue | Select-Object -First 1
    Write-Host "OK  $f"
    Write-Host "    $line" -ForegroundColor DarkGray
}
Remove-Item $jvFile -ErrorAction SilentlyContinue

Write-Host ""
Write-Host "IDEA setup (no repo file changes):" -ForegroundColor Cyan
Write-Host "  1. File - Project Structure - SDKs - + - Add JDK... - pick the OK path above"
Write-Host "  2. Project - SDK = 21, Language level = 21"
Write-Host "  3. Modules - travel-planner-backend - Module SDK = 21"
Write-Host ""
Write-Host "Run backend: .run\backend-local-jdk21.run.xml   or   .\scripts-local\run-backend.ps1"
