param([switch]$WithStudio)
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
$Tools = "$Root/.tools"
New-Item -ItemType Directory -Force $Tools, "$Root/.tmp", "$Tools/sdk", "$Tools/unpacked" | Out-Null
$env:TEMP = "$Root/.tmp"
$env:TMP = $env:TEMP

$Packages = @(
    @{ Name='jdk'; Url='https://download.visualstudio.microsoft.com/download/pr/0c51dbc9-60e3-4f86-8bb5-c028c9b7fc63/b628e110a3ef603aa695752b657879ae/microsoft-jdk-17.0.21.1-windows-x64.zip'; Hash='364901796B376C427B4A0FF1CAEBC7ED37C0B055D6A1846B2E2258FC3B166683' },
    @{ Name='gradle'; Url='https://services.gradle.org/distributions/gradle-8.11.1-bin.zip'; Hash='F397B287023ACDBA1E9F6FC5EA72D22DD63669D59ED4A289A29B1A76EEE151C6' },
    @{ Name='platform'; Url='https://dl.google.com/android/repository/platform-35_r02.zip'; Hash='0988CACAD01B38A18A47BAC14A0695F246BC76C1B06C0EEB8EB0DC825AB0C8E0' },
    @{ Name='build'; Url='https://dl.google.com/android/repository/build-tools_r35_windows.zip'; Hash='5753C679A1B90BCF6FBC9945A2CE39DFB9E74F1DF0831A1E1866AE5B594326F0' },
    @{ Name='platform-tools'; Url='https://dl.google.com/android/repository/platform-tools_r37.0.4-win.zip'; Hash='03970B47FA3FA4115287C1ED1A47226BBEE4D7AF467ABF42B31DDCDBAC02722A' },
    @{ Name='sherpa'; Extension='aar'; Url='https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar'; Hash='1A0408DD0B315E20C2F7A340476C56E5581E923F44E0DC38E9F7750640905EFC' },
    @{ Name='sherpa-giga'; Extension='tar.bz2'; Url='https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-streaming-zipformer-en-2023-06-21.tar.bz2'; Hash='455F40E556AA2B20AC9D3BFFD603B58002075C1193B4070938540C11EFE0A4DA' },
    @{ Name='sherpa-punctuation'; Extension='tar.bz2'; Url='https://github.com/k2-fsa/sherpa-onnx/releases/download/punctuation-models/sherpa-onnx-online-punct-en-2024-08-06.tar.bz2'; Hash='9F5E5A72C7D2829635BD074FCE92B6BBD5B78DA8A52E7AD8ED1BE933F366B99D' },
    @{ Name='sherpa-speaker'; Extension='onnx'; Url='https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx'; Hash='98DAF9BCF1C8ABF3DB374FEC4C27A5EDA7C58705BB3F180D057B085A72A88BB5' }
)
foreach ($Package in $Packages) {
    $Extension = if ($Package.Extension) { $Package.Extension } else { 'zip' }
    $Archive = "$Tools/$($Package.Name).$Extension"
    if (!(Test-Path -LiteralPath $Archive)) {
        & curl.exe -L --fail --silent --show-error --retry 3 -o "$Archive.part" $Package.Url
        if ($LASTEXITCODE -ne 0) { throw "Download failed: $($Package.Name)" }
        Move-Item -LiteralPath "$Archive.part" -Destination $Archive
    }
    if ((Get-FileHash -LiteralPath $Archive -Algorithm SHA256).Hash -ne $Package.Hash) {
        throw "SHA256 mismatch: $Archive"
    }
}

function Expand-ProjectArchive([string]$Name, [string]$Destination) {
    if (Test-Path -LiteralPath $Destination) { return }
    $Stage = "$Tools/unpacked/$Name"
    New-Item -ItemType Directory -Force $Stage | Out-Null
    & tar.exe -xf "$Tools/$Name.zip" -C $Stage
    if ($LASTEXITCODE -ne 0) { throw "Extract failed: $Name" }
}
foreach ($Name in @('jdk','gradle')) {
    if (!(Get-ChildItem -LiteralPath "$Tools/unpacked/$Name" -Directory -ErrorAction SilentlyContinue)) {
        $Stage = "$Tools/unpacked/$Name"
        New-Item -ItemType Directory -Force $Stage | Out-Null
        & tar.exe -xf "$Tools/$Name.zip" -C $Stage
        if ($LASTEXITCODE -ne 0) { throw "Extract failed: $Name" }
    }
}
$Mappings = @(
    @{ Name='platform'; Child='android-35'; Dest="$Tools/sdk/platforms/android-35" },
    @{ Name='build'; Child='android-15'; Dest="$Tools/sdk/build-tools/35.0.0" },
    @{ Name='platform-tools'; Child='platform-tools'; Dest="$Tools/sdk/platform-tools" }
)
foreach ($Mapping in $Mappings) {
    if (Test-Path -LiteralPath $Mapping.Dest) { continue }
    Expand-ProjectArchive $Mapping.Name $Mapping.Dest
    $Parent = Split-Path -Parent $Mapping.Dest
    New-Item -ItemType Directory -Force $Parent | Out-Null
    $Stage = "$Tools/unpacked/$($Mapping.Name)"
    if ($Mapping.Child) {
        Move-Item -LiteralPath "$Stage/$($Mapping.Child)" -Destination $Mapping.Dest
    } else {
        Move-Item -LiteralPath $Stage -Destination $Mapping.Dest
    }
}
$ModelDir = 'sherpa-onnx-streaming-zipformer-en-2023-06-21'
if (!(Test-Path -LiteralPath "$Tools/giga/$ModelDir/tokens.txt")) {
    New-Item -ItemType Directory -Force "$Tools/giga" | Out-Null
    $Files = @('encoder-epoch-99-avg-1.int8.onnx',
        'decoder-epoch-99-avg-1.onnx',
        'joiner-epoch-99-avg-1.int8.onnx', 'tokens.txt')
    $Entries = $Files | ForEach-Object { "$ModelDir/$_" }
    & tar.exe -xf "$Tools/sherpa-giga.tar.bz2" -C "$Tools/giga" @Entries
    if ($LASTEXITCODE -ne 0) { throw 'Streaming model extraction failed' }
}
$PunctuationDir = 'sherpa-onnx-online-punct-en-2024-08-06'
if (!(Test-Path -LiteralPath "$Tools/punctuation/$PunctuationDir/model.int8.onnx")) {
    New-Item -ItemType Directory -Force "$Tools/punctuation" | Out-Null
    & tar.exe -xf "$Tools/sherpa-punctuation.tar.bz2" -C "$Tools/punctuation" "./$PunctuationDir/model.int8.onnx" "./$PunctuationDir/bpe.vocab" "./$PunctuationDir/README.md"
    if ($LASTEXITCODE -ne 0) { throw 'Punctuation model extraction failed' }
}
$SdkPath = ("$Tools/sdk").Replace('\','/')
"sdk.dir=$SdkPath" | Set-Content -Encoding ASCII "$Root/local.properties"
if ($WithStudio -and !(Test-Path -LiteralPath "$Tools/studio/bin/studio64.exe")) {
    $Archive = "$Tools/studio.zip"
    if (!(Test-Path -LiteralPath $Archive)) {
        & curl.exe -L --fail --silent --show-error --retry 3 -o "$Archive.part" 'https://edgedl.me.gvt1.com/android/studio/ide-zips/2026.2.3.7/android-studio-rabbit3-patch1-windows.zip'
        if ($LASTEXITCODE -ne 0) { throw 'Android Studio download failed' }
        Move-Item -LiteralPath "$Archive.part" -Destination $Archive
    }
    if ((Get-FileHash -LiteralPath $Archive -Algorithm SHA256).Hash -ne '7192F02B942201A2642D3915B35F3074A4D9C1079010D5B0944752E07C4E03BC') {
        throw 'Android Studio SHA256 mismatch'
    }
    New-Item -ItemType Directory -Force "$Tools/studio-unpack" | Out-Null
    & tar.exe -xf $Archive -C "$Tools/studio-unpack"
    if ($LASTEXITCODE -ne 0) { throw 'Android Studio extraction failed' }
    Move-Item -LiteralPath "$Tools/studio-unpack/android-studio" -Destination "$Tools/studio"
}
Write-Host 'Environment ready. Run scripts/build.ps1.'
