# Xime 3.4.71 发行二进制来源核验

核验日期：2026-12-06。对象为工作区现存正式 APK 及其本地 release 中间产物；本次未重构建 release、未修改标签、未替换发行附件。

## 结论与边界

现有正式 APK 与本地 release APK 整包 SHA-256 一致。APK 内的 JNI 库与 release stripped 库字节一致，其 ELF build-id 也与本地未剥离库一致。二进制包含 librime 1.18.2 版本字串及本批用户词典缓存、部署批次相关关键实现符号，不能仅因标签 gitlink 较旧而认定发行包缺少这些修复。

但原始构建没有随包保留完整源码状态清单。本次证据不能证明 librime 全部 20 个变更文件逐字节来自当前干净提交，也不能恢复构建时未提交差异。这是对现存二进制的来源核验，不是完成了可复现构建。

## 源码引用

| 对象 | Git 提交 |
|---|---|
| 当前主仓库 HEAD | `5c9e11d9ca69a7320bcb6913a1928f978c0ae87a` |
| 当前 librime gitlink / HEAD | `64b3650da9f9d040210a89bdb2e08a210907bfb7` |
| `v3.4.71` 解引用提交 | `3bc219072b86d05c5640d2b7a417a1fa792290cc` |
| 标签中的 librime gitlink | `cbd59c5d2bc7d27046d5c7d9925719e1237d5df5` |

主仓库当前 HEAD 与标签提交的源码差异仅为上述 gitlink。标签指向的 native 源码版本为 1.18.0，无法单凭该指针解释包内 1.18.2 实现；结合本地匹配产物，可确认标签不是完整的构建来源凭据。本次保留历史标签和附件。

## 产物指纹

| 对象 | 大小（字节） | SHA-256 |
|---|---:|---|
| [正式 APK](../Xime-3.4.71-arm64-v8a.apk) | 40,762,933 | `97d679b272d17df12302f098a37700cbcfbc431f7128b8a6395a681822ed98d3` |
| [本地 release APK](../app/build/outputs/apk/release/Xime-3.4.71-arm64-v8a.apk) | 40,762,933 | `97d679b272d17df12302f098a37700cbcfbc431f7128b8a6395a681822ed98d3` |
| APK 内 `lib/arm64-v8a/librime_jni.so` | 6,994,904 | `2df5f4b67658d6f0ace3385cd26bfc9f748f37734ef313ce00db5d8b5054cb43` |
| [release stripped JNI 库](../app/build/intermediates/stripped_native_libs/release/stripReleaseDebugSymbols/out/lib/arm64-v8a/librime_jni.so) | 6,994,904 | `2df5f4b67658d6f0ace3385cd26bfc9f748f37734ef313ce00db5d8b5054cb43` |

ELF build-id：`7a703fdc563076540ba3bc7c1b2803fc7afb129c`，与 [本地未剥离 JNI 库](../app/build/intermediates/cxx/RelWithDebInfo/3v1k111n/obj/arm64-v8a/librime_jni.so) 一致。中间产物位于忽略目录，后续构建可能更新或清除，不应作为永久归档。

APK 中的版本为 `3.4.71` / versionCode `20261415`，所含 9 个 native 库均为 arm64-v8a。librime 静态链接到 JNI 库。

二进制核验中确认的关键动态符号：

| 符号 | 地址 | 大小（字节） |
|---|---|---:|
| `UserDictionary::GetCacheState` | `0x48c354` | 944 |
| `Deployer::StartMaintenanceBatch` | `0x3f6374` | 1088 |
| `Deployer::StartPreparedWork` | `0x3f6838` | 1228 |

这些符号对应的实现存在于当前 native 源码，标签所引用的旧 native 源码中没有相应实现。符号和版本字串是关键实现存在的证据，不等价于全部源码一致或运行行为已验证。

## 已有构建环境证据

release CMake 元数据记录：NDK `29.0.14206865`、CMake `4.0.2`、`RelWithDebInfo`、clang/LLD `21.0.0`、ABI `arm64-v8a`。本次没有据此重建发行包。

debug 与 release 编译选项不同，JNI hash/build-id 不同是正常现象；不得用 debug 产物覆盖正式包，或用其 hash 否定上述 release 对账结果。

## 本轮 native 验证边界

[宿主测试入口](../tools/librime-host-test.sh) 已恢复编译所有测试源文件，默认运行全部 gtest，并写出 `test/native-results.xml`；不再排除用户词典和黑名单测试。[换行规则](../tools/.gitattributes) 仅固定该 Bash 脚本为 LF。

首次 WSL1 全量结果：252 项声明，其中 251 项执行，246 通过、5 失败；另 1 项既有 DISABLED。失败分布为 `RimeUserDbTest` 2 项和 `UserDictionarySharedCacheTest` 3 项，均在 LevelDB 数据库打开阶段报告 `Invalid argument`。定点 strace 记录显示打开数据库目录后 `fdatasync(directory_fd)` 返回 `EINVAL`；环境为 WSL1，内核 `4.4.0-19041-Microsoft`。目录 `fsync` 的独立探测成功，不代表 LevelDB 使用的 `fdatasync` 可用。该次失败记录保留。

后续补验（2026-12-06 15:15，Asia/Shanghai）：同一 WSL1 的 `/dev/shm` 和 `/run` 目录支持 `fdatasync`，而 `/tmp` 及 Windows 挂载目录不支持。在 `/dev/shm` 新建独立测试工作目录，复制 CMake 使用的全部 10 个 YAML 夹具，使用原构建的同一个测试二进制和依赖库全量重跑：**251 项执行全部通过，0 失败/错误，另 1 项既有 DISABLED，退出码 0**。原先失败的 5 项也全部通过；`RimeUserDbTest` 整组 4/4、`UserDictionarySharedCacheTest` 整组 7/7。没有修改源码、断言、过滤条件或系统调用实现，也未转换 WSL 或安装新系统。

测试二进制 SHA-256：`df5ae4197f22ffd42429051326581c37f2981783a79b6d396ec62e30bab0edb4`。这组对照将先前 5 项失败定位到测试工作目录的文件系统兼容性，已补上这些单元测试的执行覆盖；内存文件系统上的测试不证明物理磁盘断电持久性，也不替代 Android 真机验证。

复跑方式（WSL 中、仓库根目录；复用上述已构建二进制，夹具工作目录保持独立）：

```bash
repo="$(pwd)"
test_bin="/tmp/xime-librime-1.18.2-regression/test/rime_test"
run_dir="$(mktemp -d /dev/shm/xime-rime-test.XXXXXX)"
cp "$repo"/app/src/main/jni/librime/data/test/*.yaml "$run_dir/"
(cd "$run_dir" && "$test_bin" --gtest_filter='*' \
  --gtest_output="xml:$repo/build/native-tmpfs-results.xml")
```

本地诊断证据：首次构建报告 `/tmp/xime-librime-1.18.2-regression/test/native-results.xml`（WSL）、定点系统调用记录 [native-sync.trace](../build/native-sync.trace)，以及本次全量通过的 [XML 报告](../build/native-tmpfs-results.xml)、[日志](../build/native-tmpfs.log)、[二进制与夹具指纹](../build/native-tmpfs-manifest.json)。这些为临时证据，未作为发行附件上传。

## 后续发行必须同时保存的记录

1. 构建前记录主仓库提交、递归子模块提交、各自 dirty 状态；正式构建优先使用干净、可定位的源码状态。若必须从未提交差异构建，应归档脱敏补丁及其 SHA-256，不能只记 HEAD。
2. 保存 variant、ABI、versionName/versionCode、完整构建命令及实际工具链版本，包括 JDK、Gradle/AGP、NDK、CMake、clang/LLD。
3. 构建后记录 APK 文件名、大小、SHA-256，以及包内每个 native 库的 SHA-256 和 ELF build-id；核对待发布文件与最终构建产物一致。
4. 随记录保存对应源码下的测试命令、结果、跳过/失败原因及报告摘要；将宿主环境受限项与已通过项分开。
5. 发布新版本时，让版本号、标签及其递归源码状态与实际构建输入对应。上传后核对附件大小和 SHA-256；发现历史来源缺口应保留说明，避免移动已发布标签或静默替换旧附件。

上述为后续发布记录要求；本次没有执行新的提交、打标签、推送、上传或 APK 安装。
