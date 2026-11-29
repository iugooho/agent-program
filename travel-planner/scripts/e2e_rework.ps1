$ErrorActionPreference = "Stop"
$h = @{ "X-Internal-Token" = "dev-internal-token"; "Content-Type" = "application/json" }
$body = '{"query":"成都出发去西安玩2天，2个人，预算5000，休闲一点","user_id":"tester","intent":"plan"}'
$r = Invoke-RestMethod -Uri "http://127.0.0.1:8100/internal/runs" -Method Post -Headers $h -Body ([System.Text.Encoding]::UTF8.GetBytes($body))
$id = $r.run_id
Write-Output "run=$id"
for ($i = 0; $i -lt 90; $i++) {
  Start-Sleep -Seconds 2
  $s = Invoke-RestMethod -Uri "http://127.0.0.1:8100/internal/runs/$id" -Headers $h
  if ($s.status -in @("completed", "failed", "awaiting_input", "cancelled")) { break }
}
Write-Output "status=$($s.status) err=$($s.error)"
if ($s.status -ne "completed") { exit 1 }

$it = (Invoke-RestMethod -Uri "http://127.0.0.1:8100/internal/runs/$id/itinerary" -Headers $h).itinerary
if ($null -eq $it) { Write-Output "no itinerary"; exit 1 }
Write-Output "title=$($it.title) total=$($it.estimated_total) hotel=$($it.selected_hotel) hotels=$($it.hotel_options.Count)"
Write-Output "--- before ---"
foreach ($d in $it.days) {
  Write-Output "D$($d.day) $($d.date) cost=$($d.cost)"
  foreach ($s2 in $d.segments) { Write-Output ("   [{0}]{1}-{2} {3} cost={4}" -f $s2.slot, $s2.start, $s2.end, $s2.name, $s2.cost) }
}

# 构造改稿：删掉第一天第 2 项，把第二天第一项挪到第一天末尾
$days = @()
foreach ($d in $it.days) {
  $items = @()
  foreach ($s2 in $d.segments) {
    if ($s2.type -eq "transport" -or $s2.type -eq "hotel") { continue }
    $items += [pscustomobject]@{
      name = $s2.name; kind = $s2.type; cost = $s2.cost; duration_min = $s2.duration_min
      lat = $s2.lat; lng = $s2.lng; address = $s2.address; open_time = $s2.open_time; note = $s2.note
    }
  }
  $days += [pscustomobject]@{ day = $d.day; date = $d.date; theme = $d.label; items = $items }
}
if ($days[0].items.Count -gt 1) { $days[0].items = @($days[0].items[0]) + $days[0].items[2..($days[0].items.Count - 1)] }
if ($days.Count -gt 1 -and $days[1].items.Count -gt 0) {
  $moved = $days[1].items[0]
  $days[1].items = @($days[1].items[1..($days[1].items.Count - 1)])
  $days[0].items = $days[0].items + $moved
}
$hotel = $null
if ($it.hotel_options -and $it.hotel_options.Count -gt 1) {
  $hotel = @{ name = $it.hotel_options[1].name; price = $it.hotel_options[1].price }
  Write-Output "hotel -> $($hotel.name) $($hotel.price)"
}
$payload = @{ days = $days; hotel = $hotel } | ConvertTo-Json -Depth 8
$new = (Invoke-RestMethod -Uri "http://127.0.0.1:8100/internal/runs/$id/itinerary" -Method Put -Headers $h -Body ([System.Text.Encoding]::UTF8.GetBytes($payload))).itinerary
Write-Output "--- after ---"
Write-Output "total=$($new.estimated_total) costs=$($new.costs | ConvertTo-Json -Compress) hotel=$($new.selected_hotel)"
Write-Output "summary=$($new.summary)"
foreach ($d in $new.days) {
  Write-Output "D$($d.day) $($d.date) cost=$($d.cost)"
  foreach ($s2 in $d.segments) { Write-Output ("   [{0}]{1}-{2} {3} cost={4}" -f $s2.slot, $s2.start, $s2.end, $s2.name, $s2.cost) }
}
