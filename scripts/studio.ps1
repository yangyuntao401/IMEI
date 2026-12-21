$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/env.ps1"
$Root = Split-Path -Parent $PSScriptRoot
$Studio = "$Root/.tools/studio"
if (!(Test-Path -LiteralPath "$Studio/bin/studio64.exe")) {
    throw 'Run scripts/setup.ps1 -WithStudio first.'
}
$Config = ("$Root/.tools/studio-state").Replace('\','/')
New-Item -ItemType Directory -Force "$Root/.tools/studio-state" | Out-Null
@"
idea.config.path=$Config/config
idea.system.path=$Config/system
idea.plugins.path=$Config/plugins
idea.log.path=$Config/log
"@ | Set-Content -Encoding ASCII "$Root/.tools/studio-state/idea.properties"
$env:STUDIO_PROPERTIES = "$Root/.tools/studio-state/idea.properties"
$env:STUDIO_JDK = "$Studio/jbr"
& "$Studio/bin/studio64.exe" "$Root"
