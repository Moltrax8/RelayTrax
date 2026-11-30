<#
Builds and verifies a signed release APK on the owner's machine. The keystore password is typed at a hidden prompt,
lives only in this process, and is never written to disk or logs.

Usage (PowerShell, repo root):  .\scripts\sign-release.ps1 [-Keystore <path>] [-Alias relaytrax]
#>
param(
    [string]$Keystore = "$HOME\relaytrax-keys\relaytrax-release.jks",
    [string]$Alias = "relaytrax",
    [string]$ExpectedSha256 = "51435eab4aab575fcdea105f1d2a8dfbef15103f684d370e7401d2e4a3b50ea9"
)
$ErrorActionPreference = "Stop"
if (-not (Test-Path $Keystore)) { throw "Keystore not found: $Keystore" }

$secure = Read-Host "Keystore password" -AsSecureString
$plain = [Runtime.InteropServices.Marshal]::PtrToStringBSTR([Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure))
try {
    $env:RELAY_KEYSTORE_PATH = $Keystore
    $env:RELAY_KEYSTORE_PASSWORD = $plain
    $env:RELAY_KEY_PASSWORD = $plain
    $env:RELAY_KEY_ALIAS = $Alias
    $env:RELAY_RELEASE_CERT_SHA256 = $ExpectedSha256
    $env:RELAY_REQUIRE_SIGNING = "true"
    & .\gradlew.bat assembleRelease
    if ($LASTEXITCODE -ne 0) { throw "assembleRelease failed" }
} finally {
    foreach ($n in "RELAY_KEYSTORE_PATH","RELAY_KEYSTORE_PASSWORD","RELAY_KEY_PASSWORD","RELAY_KEY_ALIAS","RELAY_REQUIRE_SIGNING") {
        Remove-Item "Env:$n" -ErrorAction SilentlyContinue
    }
    $plain = $null
}

$apk = Get-ChildItem app\build\outputs\apk\release\*.apk | Select-Object -First 1
$tools = Get-ChildItem "$env:LOCALAPPDATA\Android\Sdk\build-tools\*\apksigner.bat" | Sort-Object FullName | Select-Object -Last 1
& $tools.FullName verify --print-certs $apk.FullName | python -I scripts\check-apk-signer.py $ExpectedSha256
if ($LASTEXITCODE -ne 0) { throw "signer check FAILED for $($apk.Name)" }
Write-Host "OK: $($apk.FullName) is signed by the expected certificate."
