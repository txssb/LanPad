$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$dir = Join-Path $root 'build'
New-Item -ItemType Directory -Path $dir -Force | Out-Null
$exe = Join-Path $dir 'MouseOutputTest.exe'
$csc = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
& $csc /nologo /langversion:5 /codepage:65001 "/out:$exe" (Join-Path $root 'windows\MouseOutput.cs') (Join-Path $PSScriptRoot 'MouseOutputTest.cs')
if ($LASTEXITCODE) { throw 'Failed to compile input tests.' }
& $exe
if ($LASTEXITCODE) { throw 'Failed input tests.' }
