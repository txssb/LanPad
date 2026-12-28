$ErrorActionPreference = 'Stop'
$source = Join-Path $PSScriptRoot '../android/src/cn/lanpad/touch/PadGestures.java'
$testFiles = (Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'gesture') -Recurse -Filter '*.java').FullName
$output = Join-Path ([IO.Path]::GetTempPath()) ('LanPad-gesture-test-' + [guid]::NewGuid().ToString('N'))
New-Item -Path $output -ItemType Directory | Out-Null
try {
    & javac --release 8 -Xlint:-options -encoding UTF-8 -d $output $source @testFiles
    if ($LASTEXITCODE -ne 0) { throw 'Gesture test compilation failed' }
    & java -cp $output PadGesturesTest
    if ($LASTEXITCODE -ne 0) { throw 'Gesture test failed' }
} finally {
    if ((Resolve-Path -LiteralPath $output).Path -eq $output) {
        Remove-Item -LiteralPath $output -Recurse -Force
    }
}
