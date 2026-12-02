param([string]$KotlinLib = 'C:/Program Files/Android/Android Studio/plugins/Kotlin/kotlinc/lib')
$ErrorActionPreference = 'Stop'
$java = 'C:/Program Files/Android/Android Studio/jbr/bin/java.exe'
$stdlib = Join-Path $KotlinLib 'kotlin-stdlib.jar'
$output = Join-Path $env:TEMP 'preview-recorder-tests/recorder.jar'
New-Item -ItemType Directory -Force (Split-Path $output) | Out-Null
$source = Join-Path $PSScriptRoot '../app/src/main/java/com/uzaktanbildirim/mobile/PreviewRecorderPrimitives.kt'
& $java -cp "$KotlinLib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath $stdlib -d $output $source (Join-Path $PSScriptRoot 'PreviewRecorderPrimitivesTest.kt')
if ($LASTEXITCODE -ne 0) { throw 'Recorder test compilation failed' }
& $java -cp (@($output, $stdlib) -join [IO.Path]::PathSeparator) com.uzaktanbildirim.mobile.PreviewRecorderPrimitivesTestKt
if ($LASTEXITCODE -ne 0) { throw 'Recorder tests failed' }
