#!/bin/bash
# ============================================================================
# librime 宿主（Linux/WSL）原生单元测试脚本
#
# 用途：在 Linux（含 WSL）上用系统依赖构建「合并后的 librime + 全部 gtest」并运行，
#       用于验证移植后的代码（含 T9 定制）逻辑正确性——不依赖 Android 设备。
#       覆盖当前 librime 核心、用户词典缓存、黑名单及 T9 回归；不排除测试。
#
# 用法：
#   bash tools/librime-host-test.sh            # 完整：装依赖→构建→测试
#   bash tools/librime-host-test.sh --no-apt   # 跳过 apt（依赖已装）
#
# 依赖（Ubuntu/Debian）：build-essential cmake ninja-build pkg-config
#   libboost-all-dev libyaml-cpp-dev libleveldb-dev libmarisa-dev
#   libopencc-dev libspdlog-dev libgtest-dev libgoogle-glog-dev
#
# 说明：
#  - 用系统 Boost/opencc/leveldb/marisa/yaml-cpp/gtest + 仓库内置 deps/spdlog。
#  - RIME_PLUGINS=""：排除依赖 ONNX 的 Android 专有插件（correction/predict/octagram），
#    它们与本逻辑测试无关；核心 T9 逻辑在 src/rime（dict/poet/script_translator）。
#  - 提供 /usr/include/android/log.h 桩，供个别 fork 文件里 `#include <android/log.h>`。
#  - 所有 test/*.cc 均参与构建，不移动源码；默认运行全部测试。
#  - --all 保留为兼容参数；JUnit XML 写入构建目录 test/native-results.xml。
# ============================================================================
set -u
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$ROOT/app/src/main/jni/librime"
BUILD="${LIME_BUILD_DIR:-/tmp/librime-host-build}"
NO_APT=0
[ "${1:-}" = "--no-apt" ] && NO_APT=1

echo "==> SRC=$SRC"

if [ "$NO_APT" -eq 0 ]; then
  echo "==> 安装系统依赖（需 root/sudo）"
  sudo apt-get update -qq
  sudo apt-get install -y -qq build-essential cmake ninja-build pkg-config \
    libboost-all-dev libyaml-cpp-dev libleveldb-dev libmarisa-dev \
    libopencc-dev libspdlog-dev libgtest-dev libgoogle-glog-dev
fi

# android/log.h 桩（仅测试构建用，不含任何 Android 运行时符号）
sudo mkdir -p /usr/include/android 2>/dev/null || true
if [ -w /usr/include/android ] || [ "$(id -u)" = "0" ]; then
  cat > /usr/include/android/log.h <<'EOF'
#ifndef XIME_ANDROID_LOG_STUB_
#define XIME_ANDROID_LOG_STUB_
#define ANDROID_LOG_DEBUG 3
#define ANDROID_LOG_INFO 4
#define ANDROID_LOG_WARN 5
#define ANDROID_LOG_ERROR 6
#define __android_log_print(...) (0)
#define __android_log_write(...) (0)
#endif
EOF
else
  echo "!! 无法写 /usr/include/android（跳过；若报 android/log.h 缺失需手动提供）"
fi

echo "==> 配置 (BUILD_TEST=ON, RIME_PLUGINS 空)"
if [ "${LIME_NO_CLEAN:-0}" != "1" ]; then rm -rf "$BUILD"; fi
mkdir -p "$BUILD"
cd "$BUILD"
RIME_PLUGINS="" cmake -G Ninja -DCMAKE_BUILD_TYPE=Release \
  -DBUILD_TEST=ON -DBUILD_SHARED_LIBS=ON -DENABLE_LOGGING=ON \
  -DBUILD_DATA=OFF -DBUILD_SAMPLE=OFF "$SRC" || exit 2

echo "==> 构建 rime_test"
ninja -j"$(nproc)" rime_test || { echo "BUILD FAILED"; exit 3; }

echo "==> 运行全部 rime_test"
cd "$BUILD/test" || exit 2
./rime_test --gtest_filter='*' --gtest_output=xml:native-results.xml
rc=$?
echo "==> rime_test exit=$rc"
exit $rc
