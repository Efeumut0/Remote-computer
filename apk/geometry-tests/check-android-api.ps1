param(
    [string]$KotlinLib = 'C:/Program Files/Android/Android Studio/plugins/Kotlin/kotlinc/lib',
    [string]$Sdk = "$env:LOCALAPPDATA/Android/Sdk"
)
$ErrorActionPreference = 'Stop'
$java = 'C:/Program Files/Android/Android Studio/jbr/bin/java.exe'
if (!(Test-Path $java)) { $java = 'java' }
$stdlib = Join-Path $KotlinLib 'kotlin-stdlib.jar'
$android = Join-Path $Sdk 'platforms/android-35/android.jar'
$cache = Join-Path $env:USERPROFILE '.gradle/caches'
$dependencies = @(Get-ChildItem (Join-Path $cache '9.0.0/transforms') -Recurse -Filter 'classes.jar' | Select-Object -ExpandProperty FullName)
$classPath = (@($android, $stdlib) + $dependencies) -join [IO.Path]::PathSeparator
$production = Join-Path $PSScriptRoot '../app/src/main/java/com/uzaktanbildirim/mobile'
$sources = @('PreviewGeometry.kt', 'WebRtcTextureRenderer.kt', 'ZoomableImageView.kt') | ForEach-Object { Join-Path $production $_ }
$output = Join-Path $env:TEMP 'quality138-renderer-tests/android-api.jar'
New-Item -ItemType Directory -Force (Split-Path $output) | Out-Null
& $java -cp "$KotlinLib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath $classPath -d $output @sources
if ($LASTEXITCODE -ne 0) { throw 'Real Android/WebRTC API compilation failed' }
Write-Output 'PASS: production sources compile against Android 35 and cached real AndroidX/WebRTC APIs (no test stubs)'
