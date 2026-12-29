param(
    [Parameter(Mandatory=$true)][ValidatePattern('^\d+\.\d+\.\d+$')][string]$PcVersion,
    [Parameter(Mandatory=$true)][ValidatePattern('^\d+\.\d+\.\d+$')][string]$AndroidVersion
)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$pcHash = (Get-FileHash (Join-Path $root 'releases/PenguCast.exe') -Algorithm SHA256).Hash.ToLowerInvariant()
$androidHash = (Get-FileHash (Join-Path $root 'releases/PenguCast.apk') -Algorithm SHA256).Hash.ToLowerInvariant()
$encoding = New-Object System.Text.UTF8Encoding($false)
$pc = [ordered]@{ 'PenguCast-pc-version' = $PcVersion; sha256 = $pcHash } | ConvertTo-Json
$android = [ordered]@{ 'PenguCast-android-version' = $AndroidVersion; sha256 = $androidHash } | ConvertTo-Json
[System.IO.File]::WriteAllText((Join-Path $root 'PenguCast-pc-version.json'), $pc + [Environment]::NewLine, $encoding)
[System.IO.File]::WriteAllText((Join-Path $root 'PenguCast-android-version.json'), $android + [Environment]::NewLine, $encoding)
