#!/usr/bin/env pwsh
# ============================================================
# Xime 打包链路校验（Windows / pwsh）
# 目的：在打包前/后统一校验「必需元素」是否齐全，避免出现
#       「子模块错版本导致 assets 缺失（如 opencc/s2t.json）」
#       「native 依赖缺失」「版本号与产物不一致」等问题。
#
# 用法：
#   pwsh -File tools/verify-packaging.ps1                 # 只校验源码工作区
#   pwsh -File tools/verify-packaging.ps1 -Apk <apk路径>  # 同时校验已构建 APK
# 退出码：0=全部通过；1=有缺失
# ============================================================
param(
    [string]$Apk = ""
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

$fail = 0
function Ok($m)   { Write-Host "  [OK] $m" -ForegroundColor Green }
function Bad($m)  { Write-Host "  [MISS] $m" -ForegroundColor Red; $script:fail = 1 }
function Warn($m) { Write-Host "  [WARN] $m" -ForegroundColor Yellow }

Write-Host "== [1] 子模块是否初始化且处于锁定 commit ==" -ForegroundColor Cyan
# git submodule status --recursive 每行首字符：' '=正常，'-'=未初始化，'+'=commit 不匹配，'U'=冲突
$smOut = & git submodule status --recursive 2>$null
if ($LASTEXITCODE -ne 0) { Bad "无法读取子模块状态（是否 git 仓库？）" }
else {
    $bad = @()
    foreach ($line in $smOut) {
        if ([string]::IsNullOrWhiteSpace($line)) { continue }
        $flag = $line.Substring(0,1)
        $rest = $line.Substring(1).Trim()
        # 深层 /third_party/ 测试依赖（benchmark/googletest）不参与构建，忽略
        if ($rest -match '/third_party/') { continue }
        if ($flag -eq '-' -or $flag -eq '+') { $bad += "$flag $rest" }
    }
    if ($bad.Count -eq 0) { Ok "全部子模块已初始化且与锁定 commit 一致" }
    else {
        $bad | ForEach-Object { Bad "子模块状态异常: $_" }
        Write-Host "      → 修复：git submodule update --init --recursive（或 git -C 子模块 checkout 锁定commit）" -ForegroundColor Yellow
    }
}

Write-Host "== [2] 源码必需资产/依赖是否存在 ==" -ForegroundColor Cyan
# 关键资产（历史上曾因 rime 子模块版本错而缺失 opencc/s2t.json）
$required = @(
    # rime 数据（子模块 assets/rime）
    "app/src/main/assets/rime/opencc/s2t.json",
    "app/src/main/assets/rime/opencc/s2hk.json",
    "app/src/main/assets/rime/opencc/STPhrases.ocd2",
    "app/src/main/assets/rime/opencc/STCharacters.ocd2",
    "app/src/main/assets/rime/default.yaml",
    "app/src/main/assets/rime/default.custom.yaml",
    "app/src/main/assets/rime/pinyin_simp.schema.yaml",
    "app/src/main/assets/rime/wubi86.schema.yaml",
    "app/src/main/assets/rime/t9_pinyin.schema.yaml",
    "app/src/main/assets/rime/symbols.yaml",
    # 应用配置
    "app/src/main/assets/xime.yaml",
    # native 源码/依赖
    "app/src/main/jni/librime/CMakeLists.txt",
    "app/src/main/jni/librime-lua/CMakeLists.txt",
    "app/src/main/jni/librime-lua-deps/lua5.4/lua.h",
    "app/src/main/jni/librime-octagram/CMakeLists.txt",
    "app/src/main/jni/librime-predict/CMakeLists.txt",
    "app/src/main/jni/snappy/CMakeLists.txt"
)
foreach ($f in $required) {
    if (Test-Path (Join-Path $root $f)) { Ok $f }
    else { Bad "缺少必需元素: $f" }
}
# 预编译 native 库（onnx 必需，构建输入）
foreach ($so in @("arm64-v8a","armeabi-v7a","x86","x86_64")) {
    $p = "app/src/main/jniLibs/$so/libonnxruntime.so"
    if (Test-Path (Join-Path $root $p)) { Ok $p } else { Warn "缺少可选 native 库(仅该 ABI 需要): $p" }
}

Write-Host "== [3] 版本元素一致性 ==" -ForegroundColor Cyan
$gradle = Join-Path $root "app/build.gradle.kts"
$gradleText = Get-Content $gradle -Raw
$mCode = [regex]::Match($gradleText, 'versionCode\s*=\s*(\d+)')
$mName = [regex]::Match($gradleText, 'versionName\s*=\s*"([^"]+)"')
$gradleVerCode = if ($mCode.Success) { [int]$mCode.Groups[1].Value } else { -1 }
$gradleVerName = if ($mName.Success) { $mName.Groups[1].Value } else { "" }
if ($gradleVerCode -gt 0 -and $gradleVerName) {
    Ok "build.gradle.kts: versionName=$gradleVerName versionCode=$gradleVerCode"
} else { Bad "无法从 build.gradle.kts 解析 versionName/versionCode" }

# 提示过期副本（不阻断，但提醒手动同步）
$pack = Join-Path $root "pack_release.sh"
if (Test-Path $pack) {
    $mPack = [regex]::Match((Get-Content $pack -Raw), 'VERSION="([^"]+)"')
    if ($mPack.Success -and $mPack.Groups[1].Value -ne $gradleVerName) {
        Warn "pack_release.sh 默认 VERSION=$($mPack.Groups[1].Value) 与 build.gradle $gradleVerName 不一致（运行时可传参覆盖；建议用 tools/bump-version.ps1 统一）"
    }
}

if ($Apk) {
    Write-Host "== [4] APK 产物必需元素 ==" -ForegroundColor Cyan
    if (-not (Test-Path $Apk)) { Bad "APK 不存在: $Apk"; }
    else {
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        $z = [System.IO.Compression.ZipFile]::OpenRead((Resolve-Path $Apk))
        $names = $z.Entries | ForEach-Object { $_.FullName }
        function HasEntry($n) { return ($names -contains $n) }
        # dex
        if ($names | Where-Object { $_ -match '^classes\d*\.dex$' }) { Ok "含 classes*.dex" } else { Bad "APK 缺少 classes*.dex" }
        # native 库
        foreach ($so in @("rime_jni","quickjs","onnxruntime","onnx_jni","asr_jni","handwriting_jni")) {
            if ($names | Where-Object { $_ -match "^lib/arm64-v8a/lib$so\.so$" }) { Ok "lib/arm64-v8a/lib$so.so" }
            else { Bad "APK 缺少 native 库: lib/arm64-v8a/lib$so.so" }
        }
        # 关键资产（含历史缺失的 opencc/s2t.json）
        foreach ($a in @("assets/rime/opencc/s2t.json","assets/rime/opencc/STPhrases.ocd2","assets/rime/default.yaml","assets/xime.yaml")) {
            if (HasEntry $a) { Ok $a } else { Bad "APK 缺少资产: $a" }
        }
        $z.Dispose()

        # APK 内版本 vs build.gradle
        $bt = $null
        if ($env:ANDROID_HOME) { $bt = Get-ChildItem (Join-Path $env:ANDROID_HOME 'build-tools') -Directory -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -First 1 }
        if (-not $bt) {
            $sdkLine = (Get-Content (Join-Path $root 'local.properties') -ErrorAction SilentlyContinue | Where-Object { $_ -match '^sdk.dir' }) -join ''
            if ($sdkLine) { $sdk = ($sdkLine -replace '^sdk\.dir=','').Trim() -replace '\\','/'; $bt = Get-ChildItem "$sdk/build-tools" -Directory -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -First 1 }
        }
        if ($bt) {
            $aapt2 = Join-Path $bt.FullName "aapt2.exe"
            $badging = & $aapt2 dump badging (Resolve-Path $Apk) 2>$null | Select-Object -First 1
            if ($badging -match "versionName='([^']+)'") { $apkVerName = $Matches[1]; if ($apkVerName -eq $gradleVerName) { Ok "APK versionName=$apkVerName 与 build.gradle 一致" } else { Bad "APK versionName=$apkVerName ≠ build.gradle $gradleVerName" } }
            if ($badging -match "versionCode='(\d+)'") { $apkVerCode=[int]$Matches[1]; if ($apkVerCode -eq $gradleVerCode) { Ok "APK versionCode=$apkVerCode 一致" } else { Bad "APK versionCode=$apkVerCode ≠ build.gradle $gradleVerCode" } }
        } else { Warn "未找到 aapt2，跳过 APK 版本比对" }
    }
}

Write-Host ""
if ($fail -eq 0) { Write-Host "== 校验通过 ✅ ==" -ForegroundColor Green; exit 0 }
else { Write-Host "== 校验失败：存在缺失，请先修复再打包 ❌ ==" -ForegroundColor Red; exit 1 }
