#!/usr/bin/env pwsh
# ============================================================
# Xime 版本元素统一替换
# 「更新再替换对应版本元素」：把版本号一次性同步到所有版本元素，
# 避免 build.gradle / pack_release.sh / 产物文件名 三处不一致。
#
# 用法：
#   pwsh -File tools/bump-version.ps1 -VersionName 3.4.71              # versionCode 自动 +1
#   pwsh -File tools/bump-version.ps1 -VersionName 3.4.71 -VersionCode 20261415
#   ... -DryRun   只打印将要做的改动，不落盘
# ============================================================
param(
    [Parameter(Mandatory=$true)][string]$VersionName,
    [int]$VersionCode = 0,
    [switch]$DryRun
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

$gradlePath = Join-Path $root "app/build.gradle.kts"
# 必须显式按 UTF-8 读取，否则 PS5.1 默认 ANSI 会把中文注释读成乱码、写回即损坏文件
$gradle = [System.IO.File]::ReadAllText($gradlePath, [System.Text.Encoding]::UTF8)

$mCode = [regex]::Match($gradle, 'versionCode\s*=\s*(\d+)')
$mName = [regex]::Match($gradle, 'versionName\s*=\s*"([^"]+)"')
if (-not $mCode.Success -or -not $mName.Success) { Write-Host "无法解析 build.gradle.kts 版本元素" -ForegroundColor Red; exit 1 }

$oldCode = [int]$mCode.Groups[1].Value
$oldName = $mName.Groups[1].Value
$newCode = if ($VersionCode -gt 0) { $VersionCode } else { $oldCode + 1 }

Write-Host "版本元素替换：" -ForegroundColor Cyan
Write-Host "  app/build.gradle.kts: versionName $oldName -> $VersionName , versionCode $oldCode -> $newCode"

$newGradle = $gradle -replace 'versionCode\s*=\s*\d+', "versionCode = $newCode"
$newGradle = $newGradle -replace 'versionName\s*=\s*"[^"]+"', "versionName = `"$VersionName`""

# pack_release.sh 默认 VERSION 同步（若存在）
$packPath = Join-Path $root "pack_release.sh"
$newPack = $null
if (Test-Path $packPath) {
    $pack = [System.IO.File]::ReadAllText($packPath, [System.Text.Encoding]::UTF8)
    $mPack = [regex]::Match($pack, '(?m)^VERSION="([^"]+)"')
    if ($mPack.Success) {
        Write-Host "  pack_release.sh     : VERSION $($mPack.Groups[1].Value) -> $VersionName"
        $newPack = $pack -replace '(?m)^VERSION="[^"]+"', "VERSION=`"$VersionName`""
    }
}

if ($DryRun) {
    Write-Host "(DryRun) 未写入任何文件。" -ForegroundColor Yellow
    exit 0
}

[System.IO.File]::WriteAllText($gradlePath, $newGradle, (New-Object System.Text.UTF8Encoding($false)))
if ($newPack -and $packPath) { [System.IO.File]::WriteAllText($packPath, $newPack, (New-Object System.Text.UTF8Encoding($false))) }
Write-Host "完成 ✅ 已更新版本元素。请再运行 tools/verify-packaging.ps1 校验一致性。" -ForegroundColor Green
