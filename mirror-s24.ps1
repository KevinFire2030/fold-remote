$ErrorActionPreference = 'Stop'
$localFile = Join-Path $PSScriptRoot 'fold-remote.local.json'
$config = if (Test-Path -LiteralPath $localFile) {
    Get-Content -LiteralPath $localFile -Raw -Encoding UTF8 | ConvertFrom-Json
}
$serial = if ($env:FOLD_VIEWER_SERIAL) { $env:FOLD_VIEWER_SERIAL } else { $config.viewerSerial }
if (-not $serial -or $serial -eq 'YOUR_S24_USB_SERIAL') { throw 'Set viewerSerial in fold-remote.local.json.' }
$title = if ($config.viewerTitle) { $config.viewerTitle } else { 'S24-Ultra' }
$scrcpyDir = if ($env:SCRCPY_DIR) { $env:SCRCPY_DIR } elseif ($config.scrcpyDir) { $config.scrcpyDir } else { 'C:\scrcpy' }
$exe = Join-Path $scrcpyDir 'scrcpy.exe'

# A normal scrcpy session redirects the S24's media output away from its speaker.
$mirrors = Get-CimInstance Win32_Process -Filter "Name = 'scrcpy.exe'" |
    Where-Object { $_.CommandLine -match ('(?:^|\s)(?:-s\s+|--serial[=\s]+)"?' + [regex]::Escape($serial) + '"?(?=\s|$)') }
$screenOnly = $false
foreach ($mirror in $mirrors) {
    if ($mirror.CommandLine -match '(?:^|\s)--no-audio(?:\s|$)') {
        $screenOnly = $true
        continue
    }
    $process = Get-Process -Id $mirror.ProcessId
    if (-not $process.CloseMainWindow() -or -not $process.WaitForExit(3000)) {
        $process.Kill()
        $process.WaitForExit()
    }
}
if ($screenOnly) { return }
Start-Process -FilePath $exe -WorkingDirectory (Split-Path $exe) -WindowStyle Normal `
    -ArgumentList @('-s', $serial, '--no-audio', "--window-title=$title")
