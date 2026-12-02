$ErrorActionPreference = 'Stop'
$root = Join-Path $PSScriptRoot '../app/src/main/java/com/uzaktanbildirim/mobile'
$activity = Get-Content -LiteralPath (Join-Path $root 'MainActivity.kt') -Raw
$start = $activity.IndexOf('    private fun sendAwaitedCommand(')
$end = $activity.IndexOf('    private fun observeDurableCommand(', $start)
$dispatch = $activity.Substring($start, $end - $start)
if ($dispatch -match 'optString\("mode"\).*unicode' -or $dispatch -notmatch 'type == "input-keyboard"') {
    throw 'Unicode keyboard input bypasses the connected P2P input channel.'
}
if ($dispatch.IndexOf('sendP2pInputIfPossible(type, payload)') -ge $dispatch.IndexOf('CommandDispatchWorker.enqueue(')) {
    throw 'The Worker fallback must only run after local input submission fails.'
}
Write-Output 'PASS keyboard and mouse try P2P before durable fallback'
