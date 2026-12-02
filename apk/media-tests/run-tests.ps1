param([string]$KotlinLib = 'C:/Program Files/Android/Android Studio/plugins/Kotlin/kotlinc/lib', [string]$ServiceSource)
$ErrorActionPreference = 'Stop'
if (!$ServiceSource) { $ServiceSource = Join-Path $PSScriptRoot '../app/src/main/java/com/uzaktanbildirim/mobile/PreviewPlaybackService.kt' }
$java = 'C:/Program Files/Android/Android Studio/jbr/bin/java.exe'
$output = Join-Path $env:TEMP 'quality140-media-tests/media.jar'
New-Item -ItemType Directory -Force (Split-Path $output) | Out-Null
$production = Join-Path $PSScriptRoot '../app/src/main/java/com/uzaktanbildirim/mobile'
$sources = @($ServiceSource, (Join-Path $production 'RecordingFrameSink.kt'), (Join-Path $production 'RecordingPixels.kt'), (Join-Path $production 'RemoteIceQueue.kt')) + @(Get-ChildItem $PSScriptRoot -Recurse -Filter '*.kt' | Select-Object -ExpandProperty FullName)
& $java -cp "$KotlinLib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -nowarn -no-stdlib -no-reflect -classpath "$KotlinLib/kotlin-stdlib.jar" -d $output @sources
if ($LASTEXITCODE -ne 0) { throw 'Media service test compilation failed' }
& $java -cp "$output;$KotlinLib/kotlin-stdlib.jar" com.uzaktanbildirim.mobile.MediaServiceTestKt
if ($LASTEXITCODE -ne 0) { throw 'Media service tests failed' }
if (!$PSBoundParameters.ContainsKey('ServiceSource')) {
    $activity = Get-Content -LiteralPath (Join-Path $PSScriptRoot '../app/src/main/java/com/uzaktanbildirim/mobile/MainActivity.kt') -Raw
    $pause = $activity.Substring($activity.IndexOf('    override fun onPause()'))
    $pause = $pause.Substring(0, $pause.IndexOf('    override fun onDestroy()'))
    if ($pause -match 'stopP2pAudio\(|stopPreviewRecording\(|stopLivePreview\(|stopCameraPreview\(') {
        throw 'Home/lock lifecycle must not terminate user-started media or recordings'
    }
    if ($activity -match 'private val recordingTick') { throw 'Recording must not depend on a visible View snapshot timer' }
    Write-Output 'PASS Home/lock source boundary preserves media; recording input is independent of View snapshots'
}
