$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
$localFile = Join-Path $PSScriptRoot 'fold-remote.local.json'
$config = if (Test-Path -LiteralPath $localFile) {
  Get-Content -LiteralPath $localFile -Raw -Encoding UTF8 | ConvertFrom-Json
}
if (-not $env:ANDROID_SERIAL -and (-not $config.targetSerial -or $config.targetSerial -eq 'YOUR_FOLD7_USB_SERIAL')) {
  throw 'Copy fold-remote.example.json to fold-remote.local.json and set targetSerial.'
}
$keyFile = Join-Path $PSScriptRoot 'access-key.txt'
if (-not (Test-Path -LiteralPath $keyFile)) {
  $bytes = New-Object byte[] 32
  $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
  try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
  ([BitConverter]::ToString($bytes) -replace '-', '') | Set-Content -LiteralPath $keyFile -Encoding ascii -NoNewline
}
$env:FOLD_REMOTE_TOKEN = (Get-Content -LiteralPath $keyFile -Raw).Trim()
Write-Host '접속 키:' $env:FOLD_REMOTE_TOKEN
$relayName = if ($env:FOLD_REMOTE_HOST) { $env:FOLD_REMOTE_HOST } else { $config.relayHost }
if ($relayName) { Write-Host ('접속 주소: https://{0}:9443/' -f $relayName) }
Write-Host '이 창을 열어 두세요. 종료하려면 Ctrl+C를 누르세요.'
node "$PSScriptRoot\server.js"
