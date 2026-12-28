#requires -Version 7.0
# Windows + JDK 17/21. No Gradle, Android Studio, or global SDK configuration needed.
$ErrorActionPreference = 'Stop'

function Invoke-BuildCommand([string]$Executable, [string[]]$Arguments) {
    & $Executable @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "$Executable failed with exit code $LASTEXITCODE."
    }
}

# Pin both Google archives so a partial download cannot become part of the toolchain.
function Install-SdkArchive([string]$Name, [string]$Sha256, [string]$Folder) {
    $archive = ".tools/$Name"
    $output = ".tools/$Folder"
    if (Test-Path -LiteralPath "$output/.ready") { return }
    if (!(Test-Path -LiteralPath $archive) -or (Get-FileHash -LiteralPath $archive).Hash -ne $Sha256) {
        Write-Host "Downloading $Name ..."
        Invoke-BuildCommand curl.exe @('--fail', '--location', '--retry', '3',
            '--output', $archive, "https://dl.google.com/android/repository/$Name")
        if ((Get-FileHash -LiteralPath $archive).Hash -ne $Sha256) {
            throw "Incorrect SHA-256 for $Name."
        }
    }
    [IO.Compression.ZipFile]::ExtractToDirectory(
        (Resolve-Path -LiteralPath $archive).Path, (Join-Path $PSScriptRoot $output), $true)
    New-Item -ItemType File -Path "$output/.ready" -Force | Out-Null
}

$work = $null
$localPassword = $false
Push-Location -LiteralPath $PSScriptRoot
try {
    Get-Command javac.exe, java.exe, keytool.exe, jar.exe -ErrorAction Stop | Out-Null
    New-Item -ItemType Directory -Force -Path .tools, dist | Out-Null
    Install-SdkArchive 'platform-35_r02.zip' '0988CACAD01B38A18A47BAC14A0695F246BC76C1B06C0EEB8EB0DC825AB0C8E0' 'platform-35-r02'
    Install-SdkArchive 'build-tools_r35.0.1_windows.zip' '79748CB4AB64B61FA678AF21639985C7E394D874A4E31F082F4026D5C57E01A3' 'build-tools-35.0.1'
    $sdk = '.tools/platform-35-r02/android-35/android.jar'
    $tools = '.tools/build-tools-35.0.1/android-15'
    $key = '.tools/lanpad-local.p12'
    $work = ".tools/build-$([guid]::NewGuid().ToString('N'))"
    $apk = 'dist/LanPad.apk'
    New-Item -ItemType Directory -Path "$work/classes", "$work/generated", "$work/dex" | Out-Null
    Invoke-BuildCommand "$tools/aapt2.exe" @('compile', '--dir', 'android/res', '-o', "$work/res.zip")
    Invoke-BuildCommand "$tools/aapt2.exe" @('link', '-o', "$work/base.apk", '-I', $sdk,
        '--manifest', 'android/AndroidManifest.xml', '--java', "$work/generated",
        '--min-sdk-version', '28', '--target-sdk-version', '35', "$work/res.zip")
    $sources = Get-ChildItem -LiteralPath 'android/src', "$work/generated" -File -Recurse -Filter '*.java'
    Invoke-BuildCommand javac.exe (@('-J-Duser.language=en', '-encoding', 'UTF-8',
        '-source', '8', '-target', '8', '-Xlint:-options',
        '-bootclasspath', "$sdk;$tools/core-lambda-stubs.jar", '-d', "$work/classes") + $sources.FullName)
    Invoke-BuildCommand jar.exe @('cf', "$work/classes.jar", '-C', "$work/classes", '.')
    Invoke-BuildCommand java.exe @('-cp', "$tools/lib/d8.jar", 'com.android.tools.r8.D8',
        '--min-api', '28', '--release', '--lib', $sdk, '--output', "$work/dex", "$work/classes.jar")
    Invoke-BuildCommand jar.exe @('uf', "$work/base.apk", '-C', "$work/dex", '.')
    Invoke-BuildCommand "$tools/zipalign.exe" @('4', "$work/base.apk", "$work/aligned.apk")

    # A per-user DPAPI file keeps the signing password out of both source and
    # process arguments. A caller can supply it via the environment on a new PC.
    $passFile = '.tools/lanpad-signing.dpapi'
    if (!$env:LANPAD_STORE_PASSWORD) {
        $localPassword = $true
        if (Test-Path -LiteralPath $passFile) {
            $secure = Get-Content -LiteralPath $passFile -Raw | ConvertTo-SecureString
            $env:LANPAD_STORE_PASSWORD = [Net.NetworkCredential]::new('', $secure).Password
        } elseif (Test-Path -LiteralPath $key) {
            throw 'Existing signing key requires LANPAD_STORE_PASSWORD or its original DPAPI file.'
        } else {
            $bytes = [byte[]]::new(32)
            [Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
            $env:LANPAD_STORE_PASSWORD = [Convert]::ToBase64String($bytes)
            ConvertTo-SecureString $env:LANPAD_STORE_PASSWORD -AsPlainText -Force |
                ConvertFrom-SecureString | Set-Content -LiteralPath $passFile -Encoding ascii -NoNewline
        }
    }
    if (!(Test-Path -LiteralPath $key)) {
        Invoke-BuildCommand keytool.exe @('-J-Duser.language=en', '-genkeypair', '-keystore', $key, '-storetype', 'PKCS12',
            '-storepass:env', 'LANPAD_STORE_PASSWORD', '-alias', 'lanpad', '-keyalg', 'RSA', '-keysize', '3072',
            '-validity', '10000', '-dname', 'CN=LanPad Local Build')
    }
    $signer = "$tools/lib/apksigner.jar"
    Invoke-BuildCommand java.exe @('-jar', $signer, 'sign', '--ks', $key, '--ks-pass', 'env:LANPAD_STORE_PASSWORD',
        '--v4-signing-enabled', 'false', '--out', "$work/signed.apk", "$work/aligned.apk")
    Invoke-BuildCommand java.exe @('-jar', $signer, 'verify', '--verbose', "$work/signed.apk")
    Invoke-BuildCommand "$tools/zipalign.exe" @('-c', '4', "$work/signed.apk")
    Copy-Item -LiteralPath "$work/signed.apk" -Destination $apk -Force
    Write-Host "Built $apk"
} finally {
    if ($localPassword) { $env:LANPAD_STORE_PASSWORD = $null }
    if ($work -and (Test-Path -LiteralPath $work)) {
        $resolved = (Resolve-Path -LiteralPath $work).Path
        if ((Split-Path $resolved -Parent) -eq (Join-Path $PSScriptRoot '.tools') -and
            (Split-Path $resolved -Leaf) -match '^build-[a-f0-9]{32}$') {
            Remove-Item -LiteralPath $resolved -Recurse -Force
        }
    }
    Pop-Location
}
