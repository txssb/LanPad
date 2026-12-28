$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$out = Join-Path $root ("build\client-test-" + [Guid]::NewGuid().ToString('N'))
$csc = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
[void](New-Item -ItemType Directory -Path $out -Force)
$exe = Join-Path $out 'PadClientTest.exe'
& $csc /nologo /langversion:5 /codepage:65001 /define:PADCLIENT_TEST /r:System.Security.dll "/out:$exe" (Join-Path $root 'windows\PadClient.cs') (Join-Path $PSScriptRoot 'PadClientTest.cs')
if ($LASTEXITCODE) { throw 'Failed to compile client tests.' }
& $exe
if ($LASTEXITCODE) { throw 'Failed client tests.' }
