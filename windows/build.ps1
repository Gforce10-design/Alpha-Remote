[CmdletBinding()]
param(
    [ValidateSet('x64')][string]$Architecture='x64',
    [string]$Version='1.3.0',
    [string]$Cache=(Join-Path $env:LOCALAPPDATA 'AlphaRemoteBuild'),
    [switch]$Tests,
    [switch]$UnitTests,
    [switch]$HttpTests
)
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
New-Item -ItemType Directory -Force $Cache | Out-Null
$Cache=(Resolve-Path $Cache).Path

& "$root/tailrtc/scripts/build_mbedtls_min.ps1" -Architecture $Architecture | Out-Host

$webviewSdk=Join-Path $Cache 'WebView2-1.0.4443.33'
$archive=Join-Path $Cache 'WebView2-1.0.4443.33.zip'
if (!(Test-Path -LiteralPath $archive)) {
    Invoke-WebRequest 'https://api.nuget.org/v3-flatcontainer/microsoft.web.webview2/1.0.4443.33/microsoft.web.webview2.1.0.4443.33.nupkg' -OutFile $archive
}
if ((Get-FileHash -Algorithm SHA256 $archive).Hash.ToLowerInvariant() -ne 'a570cb0767db31c525040c4f889aa32cedbd71ff92d5fc2e0e98b85f9530d44b') { throw 'WebView2 package mismatch' }
Expand-Archive -LiteralPath $archive -DestinationPath $webviewSdk -Force
$build="$Cache/build-$Architecture"
$platform='x64'
$buildUnitTests=if($Tests -or $UnitTests){'ON'}else{'OFF'}
$buildHttpTests=if($HttpTests){'ON'}else{'OFF'}
& cmake -S "$root/windows" -B $build -A $platform `
    "-DALPHA_WEBVIEW2_SDK=$webviewSdk" `
    "-DALPHAREMOTE_BUILD_TESTS=$buildUnitTests" `
    "-DALPHAREMOTE_HTTP_TESTS=$buildHttpTests" `
    "-DALPHAREMOTE_VERSION=$Version" | Out-Host
if($LASTEXITCODE -ne 0){throw 'CMake configure failed'}
& cmake --build $build --config Release --parallel | Out-Host
if($LASTEXITCODE -ne 0){throw 'Windows build failed'}
$out="$build/Release"
foreach($doc in @('LICENSE','NOTICE.md','THIRD_PARTY_LICENSES.md')){
    $docPath=Join-Path $root $doc
    if(Test-Path -LiteralPath $docPath){Copy-Item -LiteralPath $docPath -Destination $out -Force}
}
python "$root/scripts/source-archive.py" "$out/Web/source.zip"
if($LASTEXITCODE -ne 0){throw 'Source archive failed'}
Write-Output $out
