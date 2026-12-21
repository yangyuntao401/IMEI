param([switch]$Playback, [switch]$Study, [switch]$Controls, [switch]$Quality, [switch]$Overlay, [switch]$Continuous)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/env.ps1"
$Root = Split-Path -Parent $PSScriptRoot
$Adb = "$Root/.tools/sdk/platform-tools/adb.exe"
$Key = "$env:USERPROFILE/.android/adbkey"
$HadKey = Test-Path -LiteralPath $Key
New-Item -ItemType Directory -Force "$Root/.tools/adb-keys" | Out-Null
$Listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 0)
$Listener.Start()
$Port = $Listener.LocalEndpoint.Port
$Listener.Stop()
try {
    & $Adb -P $Port start-server
    if ($LASTEXITCODE -ne 0) { throw 'ADB server failed' }
    & $Adb -P $Port install -r "$Root/app/build/outputs/apk/debug/app-debug.apk"
    if ($LASTEXITCODE -ne 0) { throw 'APK installation failed' }
    if ($Continuous) {
        & $Adb -P $Port shell am instrument -w -e mode continuous com.immersion.learn/.StreamSmokeTest
    } elseif ($Overlay) {
        & $Adb -P $Port shell am instrument -w -e mode overlay com.immersion.learn/.StreamSmokeTest
    } elseif ($Quality) {
        & $Adb -P $Port shell am instrument -w -e mode quality com.immersion.learn/.StreamSmokeTest
    } elseif ($Controls) {
        & $Adb -P $Port shell am instrument -w -e mode controls com.immersion.learn/.StreamSmokeTest
    } elseif ($Study) {
        & $Adb -P $Port shell am instrument -w -e mode study com.immersion.learn/.StreamSmokeTest
    } elseif ($Playback) {
        & $Adb -P $Port shell am instrument -w -e mode playback com.immersion.learn/.StreamSmokeTest
    } else {
        & $Adb -P $Port shell am instrument -w com.immersion.learn/.StreamSmokeTest
    }
    & $Adb -P $Port shell am start -n com.immersion.learn/.MainActivity
} finally {
    & $Adb -P $Port kill-server
    if (!$HadKey -and (Test-Path -LiteralPath $Key)) {
        $Suffix = [guid]::NewGuid().ToString('N')
        Move-Item -LiteralPath $Key -Destination "$Root/.tools/adb-keys/session-$Suffix"
        if (Test-Path -LiteralPath "$Key.pub") {
            Move-Item -LiteralPath "$Key.pub" -Destination "$Root/.tools/adb-keys/session-$Suffix.pub"
        }
    }
}
