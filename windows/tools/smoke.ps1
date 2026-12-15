# Windows end-to-end check on a real Windows machine (CI): install the program as a service, pair it to
# a child with a code made through the real API, lock only this computer from the parent side, check the
# guard obeys, unlock, and remove it with the parent PIN (a wrong PIN must be refused).
# Needs: the API on http://127.0.0.1:8765, the published AmanAgent.exe in windows/out, an administrator shell.
$ErrorActionPreference = 'Stop'
$api = 'http://127.0.0.1:8765'
$exe = (Resolve-Path 'windows/out/AmanAgent.exe').Path
$status = "$env:ProgramData\AmanFamily\status.json"

function Call($method, $path, $body, $token) {
  $h = @{}
  if ($token) { $h.Authorization = "Bearer $token" }
  $json = if ($null -ne $body) { $body | ConvertTo-Json -Depth 6 -Compress } else { $null }
  Invoke-RestMethod -Method $method -Uri "$api$path" -Headers $h -ContentType 'application/json' -Body $json
}
function Fail($msg) {
  Write-Host "FAIL: $msg"
  if (Test-Path "$env:ProgramData\AmanFamily\guard.log") { Get-Content "$env:ProgramData\AmanFamily\guard.log" -Tail 40 }
  if (Test-Path $status) { Get-Content $status }
  exit 1
}
function WaitFor($what, [scriptblock]$cond, $seconds = 90) {
  for ($i = 0; $i -lt $seconds; $i += 2) { if (& $cond) { Write-Host "ok: $what"; return }; Start-Sleep 2 }
  Fail "timed out: $what"
}
function Status { if (Test-Path $status) { Get-Content $status -Raw | ConvertFrom-Json } else { $null } }
function Pipe($obj) {
  $p = New-Object System.IO.Pipes.NamedPipeClientStream('.', 'AmanFamilyGuard', [System.IO.Pipes.PipeDirection]::InOut)
  $p.Connect(5000)
  $w = New-Object System.IO.StreamWriter($p); $w.AutoFlush = $true
  $r = New-Object System.IO.StreamReader($p)
  $w.WriteLine(($obj | ConvertTo-Json -Compress))
  $reply = $r.ReadLine() | ConvertFrom-Json
  $p.Dispose()
  return $reply
}

Write-Host '== a parent, a child and a pairing code'
$tok = (Call POST '/v1/auth/register' @{ email = 'win@example.com'; password = 'correct horse 1'; name = 'Mom' }).token
$cid = (Call POST '/v1/children' @{ name = 'Yahya'; birth_year = 2013 } $tok).id
Call PUT '/v1/family/pin' @{ pin = '4321' } $tok | Out-Null
# website rules: one blocked site, no category lists, and no family DNS (that would change this CI machine's network)
$pol = (Call GET "/v1/children/$cid/policy" $null $tok).policy
$pol.web.safe_dns = $false
$pol.web.blocked_categories = @()
$pol.web.blocked_domains = @('blocked-by-aman.example')
Call PUT "/v1/children/$cid/policy" $pol $tok | Out-Null
$code = (Call POST "/v1/children/$cid/pairing-code" $null $tok).code

Write-Host '== install and pair (as an administrator would)'
$env:AMAN_API_URL = "$api/"
& $exe --pair $code 'Yahya-PC' | Write-Host
if ($LASTEXITCODE -ne 0) { Fail "pairing exit code $LASTEXITCODE" }
WaitFor 'guard service running' { (Get-Service AmanFamilyGuard -ErrorAction SilentlyContinue).Status -eq 'Running' }
$svc = Get-CimInstance Win32_Service -Filter "Name='AmanFamilyGuard'"
if ($svc.StartMode -ne 'Auto' -or $svc.StartName -ne 'LocalSystem') { Fail "service mode $($svc.StartMode) $($svc.StartName)" }
if (-not (Test-Path "$env:ProgramFiles\AmanFamily\AmanAgent.exe")) { Fail 'program not installed' }
$acl = (Get-Acl "$env:ProgramData\AmanFamily").Access | ForEach-Object { $_.IdentityReference.Value }
if ($acl -match 'Users$') { Fail "data folder readable by users: $acl" }

Write-Host '== the parent sees the computer'
WaitFor 'device reported health' {
  $c = Call GET "/v1/children/$cid" $null $tok
  ($c.devices | Where-Object { $_.name -eq 'Yahya-PC' -and $_.health.app_version -eq '2.0.0' }).Count -eq 1
}
$dev = (Call GET "/v1/children/$cid" $null $tok).devices | Where-Object { $_.name -eq 'Yahya-PC' }
WaitFor 'guard has the rules' { $s = Status; $s -and $s.paired -and $s.child -eq 'Yahya' -and -not $s.cover }

Write-Host '== website rules reach the hosts file and the browsers'
$hosts = "$env:SystemRoot\System32\drivers\etc\hosts"
WaitFor 'site blocked in hosts' { (Get-Content $hosts -Raw) -match '0\.0\.0\.0 blocked-by-aman\.example' } 60
$bl = Get-ItemProperty 'HKLM:\SOFTWARE\Policies\Google\Chrome\URLBlocklist' -ErrorAction SilentlyContinue
if ($bl.'1' -ne 'blocked-by-aman.example') { Fail "Chrome block list: $($bl | Out-String)" }
if ((Get-ItemProperty 'HKLM:\SOFTWARE\Policies\Microsoft\Edge').DnsOverHttpsMode -ne 'off') { Fail 'Edge secure DNS not turned off' }
$r = Resolve-DnsName blocked-by-aman.example -Type A -ErrorAction SilentlyContinue | Where-Object { $_.IPAddress }
if ($r -and $r[0].IPAddress -ne '0.0.0.0') { Fail "resolves to $($r[0].IPAddress)" }
WaitFor 'parent sees the web filter on' {
  ((Call GET "/v1/children/$cid" $null $tok).devices | Where-Object { $_.name -eq 'Yahya-PC' }).health.vpn -eq $true
} 120

Write-Host '== lock only this computer'
Call POST "/v1/children/$cid/lock" @{ minutes = 30; full = $true; device_id = $dev.id } $tok | Out-Null
WaitFor 'screen covered' { $s = Status; $s -and $s.cover -and $s.reason -eq 'FullLock' } 60
$wrong = Pipe @{ kind = 'pin'; code = '0000' }
if ($wrong.message -ne 'wrong') { Fail "wrong PIN accepted: $($wrong.message)" }
Call POST "/v1/children/$cid/lock" @{ minutes = 0 } $tok | Out-Null
WaitFor 'unlocked' { $s = Status; $s -and -not $s.cover } 60

Write-Host '== daily limit reached elsewhere (shared time) covers the screen too'
$pol = (Call GET "/v1/children/$cid/policy" $null $tok).policy
$pol.daily_limit_minutes = 0
Call PUT "/v1/children/$cid/policy" $pol $tok | Out-Null
WaitFor 'limit covers' { $s = Status; $s -and $s.cover -and $s.reason -eq 'DailyLimit' } 60

Write-Host '== the child cannot stop the service'
$sd = (sc.exe sdshow AmanFamilyGuard) -join ''
if ($sd -notmatch '\(A;;CCLCSWLOCRRC;;;IU\)') { Fail "service permissions: $sd" }

Write-Host '== removal needs the parent PIN'
if ((Pipe @{ kind = 'uninstall'; code = '1111' }).message -ne 'wrong') { Fail 'removed with a wrong PIN' }
if ((Pipe @{ kind = 'uninstall'; code = '4321' }).message -ne 'ok') { Fail 'parent PIN refused' }
WaitFor 'service removed' { -not (Get-Service AmanFamilyGuard -ErrorAction SilentlyContinue) } 60
WaitFor 'hosts file restored' { (Get-Content $hosts -Raw) -notmatch 'AMAN FAMILY' } 30
if (Test-Path 'HKLM:\SOFTWARE\Policies\Google\Chrome\URLBlocklist') { Fail 'Chrome block list left behind' }
WaitFor 'device unlinked on the server' { -not ((Call GET "/v1/children/$cid" $null $tok).devices | Where-Object { $_.name -eq 'Yahya-PC' }) } 30
Write-Host 'WINDOWS E2E PASSED'
