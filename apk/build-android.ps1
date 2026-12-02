# Run this from a PowerShell terminal. Signing tools prompt locally for passwords.
[CmdletBinding()]
param(
    [string]$KeystorePath,
    [string]$KeyAlias = 'uzaktanbildirim'
)

$ErrorActionPreference = 'Stop'
$project = $PSScriptRoot
$config = Join-Path $project 'app\google-services.json'
if (-not (Test-Path -LiteralPath $config -PathType Leaf)) {
    throw 'Put your Firebase Android google-services.json in apk/app before building.'
}
$firebase = Get-Content -LiteralPath $config -Raw | ConvertFrom-Json
if (-not ($firebase.client | Where-Object { $_.client_info.android_client_info.package_name -ceq 'com.uzaktanbildirim.mobile' })) {
    throw 'Register the Android package com.uzaktanbildirim.mobile in Firebase and download its google-services.json.'
}

$studioJbr = Join-Path $env:ProgramFiles 'Android\Android Studio\jbr'
$javaHome = @($env:JAVA_HOME, $studioJbr) | Where-Object {
    $_ -and (Test-Path -LiteralPath (Join-Path $_ 'bin\java.exe'))
} | Select-Object -First 1
if ($javaHome) {
    $env:JAVA_HOME = $javaHome
    $env:Path = (Join-Path $javaHome 'bin') + ';' + $env:Path
}
if (-not (Get-Command java.exe -ErrorAction SilentlyContinue)) { throw 'Install JDK 17 or 21, or install Android Studio.' }

$defaultSdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
$sdk = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, $defaultSdk) | Where-Object {
    $_ -and (Test-Path -LiteralPath (Join-Path $_ 'platforms\android-35\android.jar'))
} | Select-Object -First 1
if (-not $sdk) { throw 'Install Android SDK Platform 35 and Build Tools in Android Studio, then set ANDROID_HOME if needed.' }
$env:ANDROID_HOME = $sdk
$env:ANDROID_SDK_ROOT = $sdk
$env:JAVA_TOOL_OPTIONS = "$env:JAVA_TOOL_OPTIONS -Djdk.net.unixdomain.tmpdir=C:/Windows/Temp -Djava.net.preferIPv4Stack=true".Trim()

function Invoke-Native([string]$Program, [string[]]$Arguments) {
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Tool failed ($LASTEXITCODE): $Program" }
}

Push-Location -LiteralPath $project
try {
    $gradle = Join-Path $project 'gradlew.bat'
    if (-not $KeystorePath) {
        Invoke-Native $gradle @('assembleDebug', '--console=plain')
        Write-Host "Personal test APK: $(Join-Path $project 'app\build\outputs\apk\debug\app-debug.apk')"
        return
    }

    $keystore = (Resolve-Path -LiteralPath $KeystorePath).Path
    $packageRoot = (Split-Path -Parent $project).TrimEnd('\') + '\'
    if ($keystore.StartsWith($packageRoot, [StringComparison]::OrdinalIgnoreCase)) {
        throw 'Keep your signing keystore outside the extracted package folder.'
    }
    $tools = Get-ChildItem -LiteralPath (Join-Path $sdk 'build-tools') -Directory |
        Sort-Object Name -Descending | Where-Object {
            (Test-Path -LiteralPath (Join-Path $_.FullName 'apksigner.bat')) -and
            (Test-Path -LiteralPath (Join-Path $_.FullName 'zipalign.exe'))
        } | Select-Object -First 1
    if (-not $tools) { throw 'Install Android SDK Build Tools before signing.' }
    $zipalign = Join-Path $tools.FullName 'zipalign.exe'
    $signer = Join-Path $tools.FullName 'apksigner.bat'
    $aapt = Join-Path $tools.FullName 'aapt.exe'

    Invoke-Native $gradle @('assembleRelease', '--console=plain')
    $out = Join-Path $project 'app\build\outputs\apk\release'
    $unsigned = Join-Path $out 'app-release-unsigned.apk'
    $aligned = Join-Path $out 'app-release-aligned.apk'
    $candidate = Join-Path $out 'app-release-candidate.apk'
    $signed = Join-Path $out 'app-release-signed.apk'
    Invoke-Native $zipalign @('-P', '16', '-f', '4', $unsigned, $aligned)
    Invoke-Native $signer @('sign', '--ks', $keystore, '--ks-key-alias', $KeyAlias, '--out', $candidate, $aligned)
    $verification = & $signer verify --verbose --print-certs $candidate | Out-String
    if ($LASTEXITCODE -ne 0 -or $verification -match 'CN=Android Debug') {
        throw 'APK signature verification failed or a debug signer was used.'
    }
    $badging = & $aapt dump badging $candidate | Out-String
    if ($LASTEXITCODE -ne 0 -or $badging -match 'application-debuggable') {
        throw 'Could not verify the APK as a non-debuggable release.'
    }
    Invoke-Native $zipalign @('-c', '-P', '16', '4', $candidate)
    Move-Item -LiteralPath $candidate -Destination $signed -Force
    Write-Host "Signed release APK: $signed"
    Get-FileHash -LiteralPath $signed -Algorithm SHA256
} finally {
    Pop-Location
}
