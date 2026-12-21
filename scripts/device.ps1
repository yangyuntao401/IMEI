param([switch]$Install, [switch]$Launch)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/env.ps1"
$Root = Split-Path -Parent $PSScriptRoot
$Adb = "$Root/.tools/sdk/platform-tools/adb.exe"
$DefaultKey = "$env:USERPROFILE/.android/adbkey"
$HadKey = Test-Path -LiteralPath $DefaultKey
New-Item -ItemType Directory -Force "$Root/.tools/adb-keys" | Out-Null
if (!(Test-Path -LiteralPath "$Root/.tools/adb-keys/adbkey")) {
    & $Adb keygen "$Root/.tools/adb-keys/adbkey"
    if ($LASTEXITCODE -ne 0) { throw 'ADB key generation failed' }
    $env:ADB_VENDOR_KEYS = "$Root/.tools/adb-keys/adbkey"
}
# Use a separate server so other Android tools can retain their connections.
$Listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 0)
$Listener.Start()
$Port = $Listener.LocalEndpoint.Port
$Listener.Stop()
try {
    & $Adb -P $Port start-server
    if ($LASTEXITCODE -ne 0) { throw 'ADB server failed to start' }
    & $Adb -P $Port devices -l
    if ($Install) {
        & $Adb -P $Port install -r "$Root/app/build/outputs/apk/debug/app-debug.apk"
        if ($LASTEXITCODE -ne 0) { throw 'APK installation failed' }
    }
    if ($Launch) {
        & $Adb -P $Port shell am start -n com.immersion.learn/.MainActivity
        if ($LASTEXITCODE -ne 0) { throw 'App launch failed' }
    }
} finally {
    & $Adb -P $Port kill-server
    # Windows ADB creates a default key in the profile even with ADB_VENDOR_KEYS.
    if (!$HadKey -and (Test-Path -LiteralPath $DefaultKey)) {
        $Suffix = [guid]::NewGuid().ToString('N')
        Move-Item -LiteralPath $DefaultKey -Destination "$Root/.tools/adb-keys/session-$Suffix"
        if (Test-Path -LiteralPath "$DefaultKey.pub") {
            Move-Item -LiteralPath "$DefaultKey.pub" -Destination "$Root/.tools/adb-keys/session-$Suffix.pub"
        }
    }
}
