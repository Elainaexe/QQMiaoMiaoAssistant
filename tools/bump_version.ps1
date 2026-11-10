# 版本号自增脚本：versionCode +1；可选 -Name "2.1" 直接指定版本名
param(
    [string]$Name = ""
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $root
$f = Join-Path $root "app\build.gradle.kts"
$c = Get-Content -Raw -Path $f

$m = [regex]::Match($c, 'versionCode\s*=\s*(\d+)')
if (-not $m.Success) { Write-Host "[!] 找不到 versionCode"; exit 1 }
$newCode = [int]$m.Groups[1].Value + 1
$c = $c -replace 'versionCode\s*=\s*\d+', "versionCode = $newCode"

if ($Name) {
    $c = $c -replace 'versionName\s*=\s*"[^"]*"', ('versionName = "' + $Name + '"')
}

[System.IO.File]::WriteAllText($f, $c, (New-Object System.Text.UTF8Encoding($false)))
Write-Host "[√] versionCode -> $newCode"
if ($Name) { Write-Host "[√] versionName -> $Name" }