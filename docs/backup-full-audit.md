# 完整备份（整包）逻辑梳理与缺陷审计

> 范围：`立即备份` / 自动备份 / 完全恢复 三条主链路，以及它们复用的打包与合并逻辑。
> 相关文件：`BackupManager.kt`、`RimeExportManager.kt`、`IncrementalBackup.kt`、
> `SyncManager.kt`、`BackupRunLog.kt`、`AutoBackup.kt`、`BackupSettingsScreen.kt`、
> `plugins/webdav-backup/main.ts`。

---

## 一、模块与调用关系

```
[UI] 立即备份 ─┐
[定时] AutoBackup.maybeAutoBackup ─┤
                                   ▼
                     BackupManager.backupNow()   ← backupMutex 互斥
                       │
                       ├─(1) IncrementalBackup.backup()   当 plugin.supportsFileLevel()
                       │        │ 复用整包枚举
                       │        └─ RimeExportManager.buildArchiveToFile()
                       │        ├─ 读远端清单 fetchRemoteManifest()
                       │        ├─ 逐条 diff：相同→跳过，变化→staging
                       │        ├─ plugin.pushFile() 逐文件上传
                       │        └─ pushManifest() 最后传清单
                       │
                       ├─(2) 回退整包（增量不可用/失败）
                       │        ├─ RimeExportManager.buildArchiveToFile()（再次打包）
                       │        └─ plugin.pushBackup(整包.zip)
                       │
                       └─(3) pruneRemoteBackups() → cleanupRemoteBackups()（按 keepCount 删旧整包）

RimeExportManager.buildArchiveToFile()  ← 打包核心
   ├─ includeRimeEntry()        逐条准入（排除 build/*.bin/db/.userdb 目录/default.yaml/schemes 顶层/schemes.tmp）
   ├─ 方案过滤（所选 vs 未选）   ← 词库方案选择
   │    ├─ allDeps/selDeps（resolveSchemeDependencies）+ 顶层文件排除未选
   │    ├─ 自造词快照 *.userdb.txt 按所选词典过滤（schemeDictFilter）
   │    └─ archivedSchemeEntries() 归档(停用)方案仅当所选文件夹才收
   ├─ 附加段：用户数据(candidate_order/auto_word/word_freq/黑名单)、剪贴板、meta、插件包
   └─ BackupArchiveOutputStream 分类计数 → BackupRunLog

恢复：BackupManager.restore()  ← backupMutex 互斥
   ├─ plugin.pullBackup(id) → restoreFromArchive() → restoreArchiveOutcome()（含安全校验）
   │    └─ afterRestore()：只合并“本次实际写入”的快照（restoredRimePaths）
   └─ 回退 IncrementalBackup.restore()（按 manifest 逐文件拉取）
```

---

## 二、缺陷 / 漏洞清单（分级）

### 🔴 高

**H1. WebDAV 深层目录上传 409（当前“上传不到云端”的直接原因）**
- 现象：日志 `增量上传失败: schemes/五笔98/wubi98.dict.yaml 上传失败（HTTP 409）`、
  `_xime_backup/plugins/.../manifest.json 创建远端目录失败`；随后回退整包也可能失败 → UI「完整备份上传未完成」。
- 原因：逐文件上传需逐级 MKCOL 建目录；坚果云对**多级+中文**目录的 MKCOL/PUT 不稳定（409 Conflict/建目录失败）。
- 缓解（已做部分）：非所选/停用方案的 `schemes/<方案>/…` 已从备份排除，减少深中文目录。
- 建议（根治）：①`_xime_backup/...` 这类深层目录扁平化或减层；②单文件失败先重试 MKCOL；③检测到深目录多时优先走“整包”单文件上传；④或备份目录改到坚果云更浅路径。

**H2. 增量“一文件失败即整单失败”**
- `IncrementalBackup` 任一 `pushFile` 失败即 `return failure` → 直接回退整包（H1 又易失败）。
- 建议：失败文件重试 N 次；仍失败则**记录并跳过**，且**清单只登记已成功上传的文件**，避免 manifest 声明了云端不存在的文件（否则恢复缺文件）。

### 🟠 中

**M1. 回退整包会重复打包**
- 增量已 `buildArchiveToFile` 一次；回退分支又 `buildArchiveToFile` 一次（几十 MB、CPU 翻倍）。
- 建议：增量失败时把已打的 archive 传出复用，或整包路径直接 `pushBackup` 该 archive。

**M2. 方案过滤“失败即放开”**
- `resolveSchemeDependencies` 解析失败→`depsOf=∅`→该方案文件不进 `allDeps`→被判“共享/全局”→**始终备份**；全部失败则过滤整体失效（全备）。
- 方向安全（不丢数据、最多备份多了），但不满足“不选不备份”。建议：解析失败记 WARNING 并在日志/运行记录提示。

**M3. 备份与同步口径/范围不一致**
- 备份：**排除**停用(归档)方案；同步 `schemeDictFilter` 把“非启用方案的词典”当非方案 → **会包含**停用方案的 `*.userdb.txt`。
- 结果：停用方案的自造词可能被“同步”，但其词库不被“备份”。建议统一（都按“启用且所选”，或都含停用）。

**M4. 同步 `remoteSync` 未纳入 backupMutex**
- `backupNow`/`restore` 互斥，但 `remoteSync`（词条同步，会读写 `rime/sync` 并调 `syncNow`）不拿同一把锁 → 可能与备份并发读写 rime 目录。
- 建议：词条同步与备份/恢复共用同一互斥锁，避免并发产生“半新半旧”的包/快照。

**M5. 增量不清理云端孤儿**
- `pruneRemoteBackups` 只删“规范名整包(`Xime完整备份-日期.zip`)”；增量上传的 `files/**` 与 `manifest` 不受 keepCount 管理 → 取消选择的方案旧文件、历史增量文件长期堆积。

### 🟡 低

**L1. 停用方案不可选**：选择列表只列已启用方案 → 停用方案无法备份（见上一轮讨论的取舍 A/B）。
**L2. 全局派生库无法按方案拆**：`candidate_order/auto_word/word_freq/黑名单` 是跨方案单一文件，整体备份。
**L3. 空选择保护**：`buildArchiveToFile` 空选择直接失败；`maybeAutoBackup` 空选择已跳过（本轮已补）。
**L4. 运行记录不体现“变化/未变”**：已补 `incrementalResult`（“无变化，已跳过上传”/“已更新 N 个文件”）。
**L5. 大包/超时**：打包为流式（OK）；单文件上传无显式超时重试（并入 H2）。

---

## 三、安全复核（结论：恢复侧较扎实）

- 恢复解包有：**路径穿越校验**（`canonicalPath` + `isRootedEntryName`）、条目数上限 `MAX_ENTRY_COUNT`、
  单条元数据上限 `MAX_META_ENTRY_BYTES`、解压总量 `MAX_TOTAL_BYTES`、内存预算 `MAX_PENDING_MEMORY_BYTES`、
  剪贴板图片数量/总量上限。**未见明显 zip-slip / zip-bomb / 无界内存缺陷。**
- 打包为流式 `BackupArchiveOutputStream`，大文件不驻留内存（OK）。
- 密钥：插件配置密文跨设备/重装会 `AEADBadTag` 解密失败（需重填），属预期安全行为，非缺陷。

---

## 四、建议修复优先级

1. **H1 上传 409**（阻断性，用户正遇到）——先做“深层目录减层/失败重试/整包优先”，必要时改远端结构。
2. **H2 / M1** 增量失败策略（重试+跳过+清单一致 + 复用已打 archive）。
3. **M3** 备份/同步口径统一；**M4** 同步纳入同一互斥锁。
4. M2 失败告警、M5 孤儿清理、L1 停用方案可选（视需求）。
