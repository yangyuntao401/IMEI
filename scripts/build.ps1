param([string[]]$Tasks = @(':app:assembleDebug', ':app:testDebugUnitTest'))
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/env.ps1"
$Root = Split-Path -Parent $PSScriptRoot
$SdkPath = ("$Root/.tools/sdk").Replace('\','/')
"sdk.dir=$SdkPath" | Set-Content -Encoding ASCII "$Root/local.properties"
Push-Location $Root
try {
    $Gradle = "$Root/.tools/unpacked/gradle/gradle-8.11.1/bin/gradle.bat"
    & $Gradle @Tasks
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
} finally { Pop-Location }
