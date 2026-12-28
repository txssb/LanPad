#requires -Version 7.0
param(
    [Parameter(Mandatory)][ValidatePattern('^[A-Za-z0-9_-]+$')][string]$Serial,
    [switch]$Verify
)
$ErrorActionPreference = 'Stop'
if (Test-Path -LiteralPath "$env:LOCALAPPDATA\LanPad\pairing.bin") { throw 'This PC already has a pairing.' }
$adb = (Get-Command adb.exe).Source
if ((& $adb -s $Serial get-state) -ne 'device') { throw 'USB device not authorized or disconnected.' }
$hardware = Get-PnpDevice -PresentOnly | Where-Object { $_.InstanceId -like "USB\*\$Serial" }
if (!$hardware) { throw 'Connect the selected phone via a USB cable.' }
$dir = Join-Path $PSScriptRoot 'build'
New-Item -ItemType Directory -Path $dir -Force | Out-Null
$csc = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
$exe = Join-Path $dir 'UsbSetup.exe'
& $csc /nologo /codepage:65001 /langversion:5 /define:LANPAD_USB_SETUP /r:System.Security.dll "/out:$exe" (Join-Path $PSScriptRoot 'windows/PadClient.cs') (Join-Path $PSScriptRoot 'tools/UsbSetup.cs')
if ($LASTEXITCODE) { throw 'USB utility build failed.' }
$flags = @()
if ($Verify) { $flags += '--verify' }
# Direct pipe only. Do not print or record the one-time invitation.
& $adb -s $Serial exec-out content read --uri content://cn.lanpad.touch.usb/enroll | & $exe @flags
if ($LASTEXITCODE) { throw 'USB setup failed. Open LanPad on the unpaired phone and check Wi-Fi.' }
Write-Host 'Open LanPad.exe to use your phone wirelessly.'
