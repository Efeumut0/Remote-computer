param([string]$KotlinLib='C:/Program Files/Android/Android Studio/plugins/Kotlin/kotlinc/lib')
$ErrorActionPreference='Stop'
$java='C:/Program Files/Android/Android Studio/jbr/bin/java.exe'
$stdlib=Join-Path $KotlinLib 'kotlin-stdlib.jar'
$output=Join-Path $env:TEMP 'quality138-network-tests/network.jar'
New-Item -ItemType Directory -Force (Split-Path $output) | Out-Null
$source=Join-Path $PSScriptRoot '../app/src/main/java/com/uzaktanbildirim/mobile/NetworkPolicy.kt'
& $java -cp "$KotlinLib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -nowarn -no-stdlib -no-reflect -classpath $stdlib -d $output $source (Join-Path $PSScriptRoot 'NetworkPolicyTest.kt')
if ($LASTEXITCODE -ne 0) { throw 'Network tests compilation failed' }
& $java -cp (@($output,$stdlib) -join [IO.Path]::PathSeparator) com.uzaktanbildirim.mobile.NetworkPolicyTestKt
if ($LASTEXITCODE -ne 0) { throw 'Network tests failed' }
