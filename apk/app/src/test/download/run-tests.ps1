param(
    [string]$KotlinLib = 'C:/Program Files/Android/Android Studio/plugins/Kotlin/kotlinc/lib',
    [string]$AndroidJar = "$env:LOCALAPPDATA/Android/Sdk/platforms/android-35/android.jar"
)
$ErrorActionPreference = 'Stop'
$java = 'C:/Program Files/Android/Android Studio/jbr/bin/java.exe'
if (!(Test-Path $java)) { $java = 'java' }
$stdlib = Join-Path $KotlinLib 'kotlin-stdlib.jar'
if (!(Test-Path $stdlib) -or !(Test-Path $AndroidJar)) { throw 'Set KotlinLib and AndroidJar to installed compiler and SDK paths.' }
$output = Join-Path $env:TEMP ("download-destination-tests-" + [guid]::NewGuid().ToString('N') + '.jar')
try {
    $source = Join-Path $PSScriptRoot '../../main/java/com/uzaktanbildirim/mobile/DownloadDestination.kt'
    $test = Join-Path $PSScriptRoot 'DownloadDestinationNamesTest.kt'
    & $java -cp "$KotlinLib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$stdlib;$AndroidJar" -jvm-target 17 -d $output $source $test
    if ($LASTEXITCODE -ne 0) { throw 'Download destination compilation failed' }
    & $java -cp "$output;$stdlib" com.uzaktanbildirim.mobile.DownloadDestinationNamesTestKt
    if ($LASTEXITCODE -ne 0) { throw 'Download destination filename tests failed' }
} finally {
    if (Test-Path $output) { Remove-Item -LiteralPath $output }
}
