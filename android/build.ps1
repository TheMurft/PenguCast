$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
if (-not $env:JAVA_HOME) { throw 'Define JAVA_HOME con la ruta del JDK.' }
if (-not $env:ANDROID_HOME) { throw 'Define ANDROID_HOME con la ruta del Android SDK.' }
if (-not $env:PENGUCAST_ANDROID_KEYSTORE -or -not $env:PENGUCAST_KS_PASS -or -not $env:PENGUCAST_KEY_PASS) {
    throw 'Define PENGUCAST_ANDROID_KEYSTORE, PENGUCAST_KS_PASS y PENGUCAST_KEY_PASS para firmar la APK.'
}
$jdk = Join-Path $env:JAVA_HOME 'bin'
$sdk = Get-ChildItem (Join-Path $env:ANDROID_HOME 'build-tools') -Directory |
    Where-Object { $_.Name -match '^\d+\.\d+\.\d+$' } |
    Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1 -ExpandProperty FullName
if (-not $sdk) { throw 'Instala Android SDK Build Tools.' }
$android = Join-Path $env:ANDROID_HOME 'platforms\android-35\android.jar'
if (-not (Test-Path $android)) { throw 'Instala Android SDK Platform 35.' }
$build = Join-Path $root 'build'
$classes = Join-Path $build 'classes'
$dex = Join-Path $build 'dex'
$dist = Join-Path $root 'dist'
foreach ($dir in @($classes,$dex)) {
    $full = [System.IO.Path]::GetFullPath($dir)
    $parent = [System.IO.Path]::GetFullPath($build)
    if ([System.IO.Path]::GetDirectoryName($full) -ne $parent -or
        [System.IO.Path]::GetFileName($full) -notin @('classes','dex')) {
        throw "Ruta de compilación inválida: $full"
    }
    if (Test-Path -LiteralPath $full) { Remove-Item -LiteralPath $full -Recurse -Force }
}
foreach ($dir in @($build,$classes,$dex,$dist)) {
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
}
function Assert-BuildStep {
    if ($LASTEXITCODE -ne 0) { throw "Falló la compilación (código $LASTEXITCODE)." }
}
$resources = Join-Path $build 'resources.zip'
& (Join-Path $sdk 'aapt2.exe') compile --dir (Join-Path $root 'src\main\res') -o $resources
Assert-BuildStep
$unsigned = Join-Path $build 'unsigned.apk'
$generated = Join-Path $build 'generated'
New-Item -ItemType Directory -Force $generated | Out-Null
& (Join-Path $sdk 'aapt2.exe') link -I $android --manifest (Join-Path $root 'src\main\AndroidManifest.xml') --min-sdk-version 26 --target-sdk-version 33 --java $generated -o $unsigned $resources
Assert-BuildStep
$sources = @(Get-ChildItem (Join-Path $root 'src\main\java'),$generated -Recurse -Filter '*.java' | Select-Object -ExpandProperty FullName)
& (Join-Path $jdk 'javac.exe') -encoding UTF-8 -source 8 -target 8 -classpath $android -d $classes @sources
Assert-BuildStep
$classJar = Join-Path $build 'classes.jar'
& (Join-Path $jdk 'jar.exe') cf $classJar -C $classes .
Assert-BuildStep
& (Join-Path $sdk 'd8.bat') --lib $android --min-api 26 --output $dex $classJar
Assert-BuildStep
& (Join-Path $jdk 'jar.exe') uf $unsigned -C $dex classes.dex
Assert-BuildStep
$aligned = Join-Path $build 'aligned.apk'
& (Join-Path $sdk 'zipalign.exe') -f 4 $unsigned $aligned
Assert-BuildStep
$key = $env:PENGUCAST_ANDROID_KEYSTORE
if (-not (Test-Path -LiteralPath $key)) { throw 'No se encontró la clave de firma.' }
$alias = if ($env:PENGUCAST_KEY_ALIAS) { $env:PENGUCAST_KEY_ALIAS } else { 'camaralan' }
$apk = Join-Path $dist 'PenguCast.apk'
& (Join-Path $sdk 'apksigner.bat') sign --ks $key --ks-key-alias $alias --ks-pass env:PENGUCAST_KS_PASS --key-pass env:PENGUCAST_KEY_PASS --out $apk $aligned
Assert-BuildStep
& (Join-Path $sdk 'apksigner.bat') verify --verbose $apk
Assert-BuildStep
Write-Output "APK: $apk"
