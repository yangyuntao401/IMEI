param([string]$Output = ".tmp/caption-live.log")
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/env.ps1"
$Root = Split-Path -Parent $PSScriptRoot
$Adb = "$Root/.tools/sdk/platform-tools/adb.exe"
$DefaultKey = "$env:USERPROFILE/.android/adbkey"
$HadKey = Test-Path -LiteralPath $DefaultKey
$Listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 0)
$Listener.Start()
$Port = $Listener.LocalEndpoint.Port
$Listener.Stop()
try {
    & $Adb -P $Port start-server
    if ($LASTEXITCODE -ne 0) { throw 'ADB server failed' }
    & $Adb -P $Port logcat -T 1 -v raw 'CaptionTrace:I' '*:S' |
        Tee-Object -FilePath (Join-Path $Root $Output)
} finally {
    & $Adb -P $Port kill-server
    if (!$HadKey -and (Test-Path -LiteralPath $DefaultKey)) {
        $Suffix = [guid]::NewGuid().ToString('N')
        Move-Item -LiteralPath $DefaultKey -Destination "$Root/.tools/adb-keys/session-$Suffix"
        if (Test-Path -LiteralPath "$DefaultKey.pub") {
            Move-Item -LiteralPath "$DefaultKey.pub" -Destination "$Root/.tools/adb-keys/session-$Suffix.pub"
        }
    }
}
