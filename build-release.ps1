#requires -Version 7.0
$ErrorActionPreference = 'Stop'

Push-Location -LiteralPath $PSScriptRoot
try {
    # Never silently change the Android signing identity during a release.
    if (!(Test-Path -LiteralPath '.tools/lanpad-local.p12' -PathType Leaf)) {
        throw '缺少 .tools/lanpad-local.p12。请先恢复原签名文件。如果是首次自行构建，请先运行 build-android.ps1 生成本机密钥。'
    }
    $readme = Get-Content -LiteralPath 'README.md' -Raw -Encoding utf8
    $heading = [regex]::Match($readme, '(?m)^## 从源码构建[ \t]*\r?$')
    if (!$heading.Success) { throw 'README.md 缺少“## 从源码构建”标题。' }

    # Keep the running dist/LanPad.exe untouched.
    $out = 'dist/release'
    & ./build-android.ps1
    & ./build-windows.ps1 -OutputDirectory $out
    Copy-Item -LiteralPath 'dist/LanPad.apk' -Destination "$out/LanPad.apk" -Force
    $readme.Substring(0, $heading.Index).TrimEnd() |
        Set-Content -LiteralPath "$out/使用说明.md" -Encoding utf8NoBOM

    # Package only the three named files. Do not archive the workspace or tool cache.
    $apk = "$out/LanPad.apk"
    $exe = "$out/LanPad.exe"
    $zip = "$out/LanPad-Windows-Android.zip"
    Compress-Archive -LiteralPath $apk, $exe, "$out/使用说明.md" -DestinationPath $zip -Force
    $checksums = Get-FileHash -LiteralPath $apk, $exe, $zip -Algorithm SHA256 |
        ForEach-Object { '{0}  {1}' -f $_.Hash.ToLowerInvariant(), [IO.Path]::GetFileName($_.Path) }
    Set-Content -LiteralPath "$out/SHA256SUMS.txt" -Value $checksums -Encoding ascii
    Write-Host "Built $out"
    $checksums
} finally {
    Pop-Location
}
