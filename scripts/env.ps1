$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
$env:JAVA_HOME = (Get-ChildItem -LiteralPath "$Root/.tools/unpacked/jdk" -Directory | Select-Object -First 1).FullName
$env:ANDROID_HOME = "$Root/.tools/sdk"
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
$env:ANDROID_USER_HOME = "$Root/.tools/android-user"
$env:ANDROID_ADB_LOG_PATH = "$Root/.tmp/adb.log"
if (Test-Path -LiteralPath "$Root/.tools/adb-keys/adbkey") {
    $env:ADB_VENDOR_KEYS = (Get-ChildItem -LiteralPath "$Root/.tools/adb-keys" -File |
        Where-Object { $_.Name -notlike "*.pub" } | ForEach-Object FullName) -join ";"
}
$env:GRADLE_USER_HOME = "$Root/.cache/gradle"
$env:TEMP = "$Root/.tmp"
$env:TMP = $env:TEMP
$env:JAVA_TOOL_OPTIONS = "-Duser.home=$Root/.tools/home -Djava.io.tmpdir=$Root/.tmp"
$env:PATH = "$env:JAVA_HOME/bin;$env:ANDROID_HOME/platform-tools;$env:PATH"
