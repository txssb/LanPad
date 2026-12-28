param(
    [ValidateNotNullOrEmpty()]
    [string]$OutputDirectory = 'dist'
)

$ErrorActionPreference = 'Stop'
Push-Location -LiteralPath $PSScriptRoot
try {
    New-Item -ItemType Directory -Force -Path build, $OutputDirectory | Out-Null
    $exe = Join-Path $OutputDirectory 'LanPad.exe'
    Add-Type -AssemblyName System.Drawing
    $bitmap = [System.Drawing.Bitmap]::new(96,96)
    $g = [System.Drawing.Graphics]::FromImage($bitmap)
    $g.SmoothingMode='AntiAlias'
    $bg = [System.Drawing.SolidBrush]::new([System.Drawing.ColorTranslator]::FromHtml('#111B26'))
    $mint = [System.Drawing.SolidBrush]::new([System.Drawing.ColorTranslator]::FromHtml('#65E6C1'))
    function Add-RoundBox($brush,[int]$x,[int]$y,[int]$w,[int]$h,[int]$d) {
        $path = [System.Drawing.Drawing2D.GraphicsPath]::new()
        $path.AddArc($x,$y,$d,$d,180,90)
        $path.AddArc(($x+$w-$d),$y,$d,$d,270,90)
        $path.AddArc(($x+$w-$d),($y+$h-$d),$d,$d,0,90)
        $path.AddArc($x,($y+$h-$d),$d,$d,90,90)
        $path.CloseFigure()
        $g.FillPath($brush,$path)
        $path.Dispose()
    }
    Add-RoundBox $bg 0 0 96 96 39
    Add-RoundBox $mint 13 20 70 56 18
    Add-RoundBox $bg 19 26 58 30 8
    $g.FillRectangle($bg,46,61,4,16)
    $g.FillEllipse($mint,37,37,9,9)
    $g.FillEllipse($mint,51,37,9,9)
    $ms = [System.IO.MemoryStream]::new()
    $bitmap.Save($ms,[System.Drawing.Imaging.ImageFormat]::Png)
    $icon = [IO.BinaryWriter]::new([IO.File]::Create((Join-Path $PSScriptRoot 'build/LanPad.ico')))
    $icon.Write([byte[]](0,0,1,0,1,0,96,96,0,0,1,0,32,0))
    $icon.Write([int]$ms.Length)
    $icon.Write([int]22)
    $icon.Write($ms.ToArray())
    foreach ($item in @($icon,$ms,$bitmap,$g,$mint,$bg)) { $item.Dispose() }
    $csc=Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
    & $csc /nologo /target:winexe /platform:anycpu /optimize+ /codepage:65001 /langversion:5 /win32manifest:windows\LanPad.manifest /win32icon:build\LanPad.ico /r:System.Windows.Forms.dll /r:System.Drawing.dll /r:System.Security.dll "/out:$exe" windows\*.cs
    if ($LASTEXITCODE) {throw 'Windows build failed.'}
    Write-Host "Built $exe"
} finally { Pop-Location }
