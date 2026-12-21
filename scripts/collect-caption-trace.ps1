param([string]$Output = ".tmp/caption-device.jsonl")
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/env.ps1"
$Root = Split-Path -Parent $PSScriptRoot
$Adb = "$Root/.tools/sdk/platform-tools/adb.exe"
$Listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 0)
$Listener.Start()
$Port = $Listener.LocalEndpoint.Port
$Listener.Stop()
$DefaultKey = "$env:USERPROFILE/.android/adbkey"
$HadKey = Test-Path -LiteralPath $DefaultKey
try {
    & $Adb -P $Port start-server
    if ($LASTEXITCODE -ne 0) { throw 'ADB server failed' }
    $Info = [System.Diagnostics.ProcessStartInfo]::new($Adb)
    $Info.UseShellExecute = $false
    $Info.CreateNoWindow = $true
    $Info.RedirectStandardOutput = $true
    $Info.RedirectStandardError = $true
    foreach ($Arg in @('-P', "$Port", 'exec-out', 'run-as', 'com.immersion.learn', 'cat', 'files/caption-trace.jsonl')) {
        $Info.ArgumentList.Add($Arg)
    }
    $Process = [System.Diagnostics.Process]::Start($Info)
    try {
        $Path = Join-Path $Root $Output
        $File = [System.IO.File]::Create($Path)
        try { $Process.StandardOutput.BaseStream.CopyTo($File) } finally { $File.Dispose() }
        $ErrorText = $Process.StandardError.ReadToEnd()
        $Process.WaitForExit()
        if ($Process.ExitCode -ne 0 -or $ErrorText) { throw "Trace collection failed: $ErrorText" }
        Write-Output "Saved $Path"
    } finally { $Process.Dispose() }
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
