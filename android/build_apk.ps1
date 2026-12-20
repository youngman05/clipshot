$ErrorActionPreference = "Stop"

$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
$Build = Join-Path $Root "build"
$Sdk = $env:ANDROID_HOME
if (-not $Sdk) { $Sdk = "$env:LOCALAPPDATA\Android\Sdk" }
$BuildTools = Join-Path $Sdk "build-tools\35.0.0"
$AndroidJar = Join-Path $Sdk "platforms\android-35\android.jar"
$Keystore = Join-Path $env:USERPROFILE ".android\debug.keystore"

$Aapt2 = Join-Path $BuildTools "aapt2.exe"
$D8 = Join-Path $BuildTools "d8.bat"
$Zipalign = Join-Path $BuildTools "zipalign.exe"
$Apksigner = Join-Path $BuildTools "apksigner.bat"

if (Test-Path $Build) { Remove-Item $Build -Recurse -Force }
New-Item -ItemType Directory -Force -Path "$Build\compiled_res", "$Build\gen", "$Build\classes", "$Build\dex" | Out-Null

Write-Host "[1/5] Compiling resources with aapt2..."
& $Aapt2 compile --dir "$Root\res" -o "$Build\compiled_res\res.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

Write-Host "[2/5] Linking resources and generating R.java..."
& $Aapt2 link -I $AndroidJar `
    --manifest "$Root\AndroidManifest.xml" `
    --java "$Build\gen" `
    -o "$Build\unaligned.apk" `
    "$Build\compiled_res\res.zip" `
    --auto-add-overlay
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "[3/5] Compiling Java sources..."
$JavaFiles = @()
$JavaFiles += Get-ChildItem "$Root\src" -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName
$JavaFiles += Get-ChildItem "$Build\gen" -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName
& javac --release 11 -encoding UTF-8 -cp $AndroidJar -d "$Build\classes" $JavaFiles
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "[4/5] Converting bytecode to DEX with d8..."
$ClassFiles = Get-ChildItem "$Build\classes" -Recurse -Filter "*.class" | Select-Object -ExpandProperty FullName
& $D8 --lib $AndroidJar --min-api 26 --output "$Build\dex" $ClassFiles
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Write-Host "[5/5] Packaging, aligning, and signing APK..."
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$Zip = [System.IO.Compression.ZipFile]::Open("$Build\unaligned.apk", [System.IO.Compression.ZipArchiveMode]::Update)
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($Zip, "$Build\dex\classes.dex", "classes.dex") | Out-Null
$Zip.Dispose()

& $Zipalign -f 4 "$Build\unaligned.apk" "$Build\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

$OutApk = Join-Path (Split-Path -Parent $Root) "ClipShot.apk"
& $Apksigner sign `
    --ks $Keystore `
    --ks-pass pass:android `
    --key-pass pass:android `
    --ks-key-alias androiddebugkey `
    --out $OutApk `
    "$Build\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

& $Apksigner verify --verbose $OutApk | Select-Object -First 6
$Info = Get-Item $OutApk
Write-Host "BUILD SUCCESS: $($Info.FullName) ($($Info.Length) bytes)"
