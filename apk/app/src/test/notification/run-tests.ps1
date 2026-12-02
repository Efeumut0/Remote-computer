$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path "$PSScriptRoot/../../../..").Path
$cacheRoot = Join-Path $env:USERPROFILE '.gradle/caches/modules-2/files-2.1'
$compiler = Get-ChildItem "$cacheRoot/org.jetbrains.kotlin/kotlin-compiler-embeddable" -Recurse -Filter '*.jar' | Select-Object -First 1
$jars = @($compiler.FullName)
foreach ($module in @('org.jetbrains.kotlin/kotlin-stdlib', 'org.jetbrains.kotlin/kotlin-script-runtime', 'org.jetbrains.kotlin/kotlin-reflect', 'org.jetbrains.intellij.deps/trove4j', 'org.jetbrains/annotations', 'org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm')) {
    if (Test-Path "$cacheRoot/$module") {
        $jars += (Get-ChildItem "$cacheRoot/$module" -Recurse -Filter '*.jar' | Select-Object -First 1).FullName
    }
}
$classpath = $jars -join ';'
$java = 'C:/Program Files/Android/Android Studio/jbr/bin/java.exe'
$output = Join-Path $projectRoot 'app/build/notification-regression'
New-Item -ItemType Directory -Force $output | Out-Null
$sources = @("$projectRoot/app/src/main/java/com/uzaktanbildirim/mobile/NotificationMacroExecution.kt", "$projectRoot/app/src/test/notification/NotificationExecutionTest.kt")
& $java -cp $classpath org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -Xskip-metadata-version-check -no-stdlib -no-reflect -classpath $classpath -jvm-target 17 -d $output @sources
if ($LASTEXITCODE -ne 0) { throw 'Notification regression compilation failed' }
& $java -cp "$output;$classpath" com.uzaktanbildirim.mobile.NotificationExecutionTestKt
if ($LASTEXITCODE -ne 0) { throw 'Notification regressions failed' }
