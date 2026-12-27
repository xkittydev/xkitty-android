param(
    [string]$Sdk = "$env:LOCALAPPDATA\Android\Sdk",
    [string]$JavaHome = 'C:\Program Files\Android\Android Studio\jbr',
    [string]$Output = (Join-Path $PSScriptRoot 'dist\xkitty-VPN.apk'),
    [string]$SigningKey = (Join-Path $PSScriptRoot '.build\xkitty-signing.p12'),
    [string]$BuildToolsVersion = '36.0.0',
    [string]$Platform = 'android-37.0',
    [string]$CoreArchive,
    [string]$CoreSha256 = 'dbee918663f4f84d647de39858a0432af0d0f06de8df52145fe4c60e5fd2d9c2',
    [string]$QaTrustAnchor
)
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$cache = Join-Path $root '.build'
$variant = if ($QaTrustAnchor) { 'qa' } else { 'release' }
$build = Join-Path $cache ($variant + '-' + [Guid]::NewGuid().ToString('N'))
$sdkTools = Join-Path $Sdk "build-tools\$BuildToolsVersion"
$androidJar = Join-Path $Sdk "platforms\$Platform\android.jar"
$javaBin = Join-Path $JavaHome 'bin'
$env:JAVA_HOME = $JavaHome
$env:Path = "$javaBin;$env:Path"
$env:PYTHONUTF8 = '1'
$null = New-Item -ItemType Directory -Force $build
$target = [System.IO.Path]::GetFullPath($Output)
$key = [System.IO.Path]::GetFullPath($SigningKey)
$manifest = Join-Path $root 'AndroidManifest.xml'
$resources = Join-Path $root 'res'

function Invoke-Checked {
    param([string]$Command, [string[]]$Arguments)
    & $Command @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$([IO.Path]::GetFileName($Command)) exited with code $LASTEXITCODE" }
}

if (!$CoreArchive) {
    $CoreArchive = Join-Path $cache 'libv2ray.aar'
    if (!(Test-Path -LiteralPath $CoreArchive)) {
        Invoke-WebRequest -Uri 'https://github.com/2dust/AndroidLibXrayLite/releases/download/v26.12.2/libv2ray.aar' -OutFile $CoreArchive
    }
}
$CoreArchive = (Resolve-Path -LiteralPath $CoreArchive).Path
if ((Get-FileHash -LiteralPath $CoreArchive).Hash -ne $CoreSha256) {
    throw 'AndroidLibXrayLite AAR SHA-256 does not match the expected value.'
}
if ($QaTrustAnchor) {
    $manifest = Join-Path $build 'qa-AndroidManifest.xml'
    $resources = Join-Path $build 'qa-res'
    $raw = Join-Path $resources 'raw'
    $xml = Join-Path $resources 'xml'
    $null = New-Item -ItemType Directory -Force $raw,$xml
    Copy-Item (Join-Path $root 'res\*') -Destination $resources -Recurse -Force
    Copy-Item -LiteralPath $QaTrustAnchor -Destination (Join-Path $raw 'qa_ca.pem') -Force
    '<network-security-config><domain-config><domain>10.0.2.2</domain><trust-anchors><certificates src="@raw/qa_ca"/></trust-anchors></domain-config></network-security-config>' |
        Set-Content -Encoding utf8NoBOM (Join-Path $xml 'qa_network.xml')
    (Get-Content -LiteralPath (Join-Path $root 'AndroidManifest.xml') -Raw).
        Replace('<application ', '<application android:debuggable="true" android:networkSecurityConfig="@xml/qa_network" ') |
        Set-Content -Encoding utf8NoBOM $manifest
}

$gen = Join-Path $build 'generated'
$classes = Join-Path $build 'classes'
$dex = Join-Path $build 'dex'
$null = New-Item -ItemType Directory -Force $gen,$classes,$dex
$compiled = Join-Path $build 'resources.zip'
$base = Join-Path $build 'resources.apk'
$native = Join-Path $build 'libv2ray.jar'
$zxing = Join-Path $root 'vendor/zxing-core-3.5.3.jar'
if ((Get-FileHash -LiteralPath $zxing).Hash -ne '8D8064C1636FDAEF7189DD9055C7D59950A8940A12F2293956446EC3C109FD82') {
    throw 'ZXing dependency SHA-256 mismatch.'
}
$unsigned = Join-Path $build 'unsigned.apk'
$aligned = Join-Path $build 'aligned.apk'
$pack = Join-Path $root 'pack.py'
Invoke-Checked 'python' @($pack, 'extract-jar', $CoreArchive, $native)
Invoke-Checked (Join-Path $sdkTools 'aapt2.exe') @('compile','--dir',$resources,'-o',$compiled)
Invoke-Checked (Join-Path $sdkTools 'aapt2.exe') @('link','-I',$androidJar,'--manifest',$manifest,'--java',$gen,'-o',$base,$compiled)

$sources = Get-ChildItem (Join-Path $root 'src'),$gen -Recurse -File -Filter '*.java' |
    Select-Object -ExpandProperty FullName
Invoke-Checked (Join-Path $javaBin 'javac.exe') (@('-encoding','UTF-8','--release','11',
    '-classpath',"$androidJar;$native;$zxing",'-d',$classes) + $sources)
$localJar = Join-Path $build 'xkitty.jar'
Invoke-Checked (Join-Path $javaBin 'jar.exe') @('--create','--file',$localJar,'-C',$classes,'.')
Invoke-Checked (Join-Path $sdkTools 'd8.bat') @('--release','--min-api','24','--lib',$androidJar,
    '--output',$dex,$localJar,$native,$zxing)
Invoke-Checked 'python' @($pack,'assemble',$base,$dex,$CoreArchive,$root,$unsigned)
Invoke-Checked (Join-Path $sdkTools 'zipalign.exe') @('-P','16','-f','4',$unsigned,$aligned)

$passwordFile = "$key.password"
if (!(Test-Path -LiteralPath $key)) {
    if (Test-Path -LiteralPath $passwordFile) { throw 'Signing password file exists without its keystore.' }
    $null = New-Item -ItemType Directory -Force ([IO.Path]::GetDirectoryName($key))
    $password = [Convert]::ToHexString([System.Security.Cryptography.RandomNumberGenerator]::GetBytes(24))
    [IO.File]::WriteAllText($passwordFile, $password + [Environment]::NewLine)
    Invoke-Checked (Join-Path $javaBin 'keytool.exe') @('-genkeypair','-keystore',$key,
        '-storetype','PKCS12','-storepass:file',$passwordFile,'-alias','xkitty','-keyalg','RSA',
        '-keysize','3072','-validity','7300','-dname','CN=xkitty VPN')
}
$null = New-Item -ItemType Directory -Force ([IO.Path]::GetDirectoryName($target))
Invoke-Checked (Join-Path $sdkTools 'apksigner.bat') @('sign','--ks',$key,'--ks-key-alias','xkitty',
    '--ks-pass',"file:$passwordFile",'--v4-signing-enabled','false','--out',$target,$aligned)
Invoke-Checked (Join-Path $sdkTools 'apksigner.bat') @('verify','--verbose',$target)
Get-FileHash -LiteralPath $target
