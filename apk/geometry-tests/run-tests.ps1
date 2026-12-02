param([string]$KotlinLib = 'C:/Program Files/Android/Android Studio/plugins/Kotlin/kotlinc/lib')
$ErrorActionPreference = 'Stop'
$lib = $KotlinLib
$stdlib = Join-Path $lib 'kotlin-stdlib.jar'
if (!(Test-Path $stdlib)) { throw 'Set $lib to an installed Kotlin compiler lib directory' }
$java = 'C:/Program Files/Android/Android Studio/jbr/bin/java.exe'
if (!(Test-Path $java)) { $java = 'java' }
$output = Join-Path $env:TEMP 'quality138-renderer-tests/geometry.jar'
New-Item -ItemType Directory -Force (Split-Path $output) | Out-Null
$source = Join-Path $PSScriptRoot '../app/src/main/java/com/uzaktanbildirim/mobile/PreviewGeometry.kt'
$production = Split-Path $source
$sources = @($source, (Join-Path $production 'WebRtcTextureRenderer.kt'), (Join-Path $production 'ZoomableImageView.kt'))
$sources += @(Get-ChildItem $PSScriptRoot -Recurse -Filter '*.kt' | Select-Object -ExpandProperty FullName)
& $java -cp "$lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -nowarn -no-stdlib -no-reflect -classpath $stdlib -d $output @sources
if ($LASTEXITCODE -ne 0) { throw 'Kotlin compilation failed' }
& $java -cp (@($output, $stdlib) -join [IO.Path]::PathSeparator) com.uzaktanbildirim.mobile.PreviewGeometryTestKt
if ($LASTEXITCODE -ne 0) { throw 'Geometry tests failed' }
