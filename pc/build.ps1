$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
New-Item -ItemType Directory -Force build,dist | Out-Null
$localRust = Join-Path $PSScriptRoot 'tools\sysroot\bin\rustc.exe'
$llvm = Get-ChildItem (Join-Path $PSScriptRoot 'tools\llvm') -Directory -ErrorAction SilentlyContinue | Select-Object -First 1
if ((Test-Path $localRust) -and $llvm) {
    $bin = Join-Path $llvm.FullName 'bin'
    $env:PATH = "$bin;$env:PATH"
    '1 ICON "../assets/PenguCast.ico"' | Set-Content -Encoding ascii build\icon.rc
    & "$bin\x86_64-w64-mingw32-windres.exe" -i build\icon.rc -o build\icon.o -O coff
    if ($LASTEXITCODE -ne 0) { throw 'Falló la compilación del icono' }
    & $localRust --edition=2021 --target x86_64-pc-windows-gnullvm -C "linker=$bin\x86_64-w64-mingw32-clang.exe" -C link-arg=build/icon.o -C opt-level=2 -C panic=abort -C target-feature=+crt-static -C strip=symbols src\main.rs -o dist\PenguCast.exe
} else {
    & cargo build --release
    if ($LASTEXITCODE -ne 0) { throw 'Falló la compilación' }
    Copy-Item target\release\PenguCast.exe dist\PenguCast.exe -Force
}
if ($LASTEXITCODE -ne 0) { throw 'Falló la compilación' }
