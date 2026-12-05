# Xime 全局架构与逻辑梳理

> 范围：当前工作树（2026-12-05）代表性入口与主要链路静态阅读。目的在于帮助维护者定位职责、状态和跨模块边界，不替代逐功能代码审计或完整测试。当前仓库有多项既存未提交修改；本文描述的是本次实际读取到的工作树，不推断这些改动的来源或最终状态。

## 1. 总览

Xime 是一个 Android IME：Kotlin/Jetpack Compose 承载系统输入法服务与设置 UI，librime 负责方案/编码/候选与用户词典，通过 JNI 与 Kotlin 交换快照；外围增加候选/词频/自动造词、联想预测、语音、剪贴板、手写、AI 和插件能力。当前根 Gradle 工程包含 `:app` 与 `:plugin-core` 两个模块（[settings.gradle.kts](../settings.gradle.kts#L36-L38)）。插件的源码/构建工具在 `plugins/` 与 `tools/xime-plugin/`，native 子系统由 CMake、JNI 与随仓库依赖构成。

系统不是单一“输入框”状态，而是几个并行但有关联的状态域：

- **系统编辑会话**：Android 提供 `InputConnection` 和 `EditorInfo`；服务按焦点、输入类型和编辑器变化清除/保护组合状态。
- **Rime 会话**：全局单例、进程内 native 生命周期，包含当前方案、组合串、候选分页、用户词典。
- **键盘视图状态**：布局页、键盘类型、中英记忆、候选/联想/剪贴板等，由服务和 ViewModel 共同驱动。
- **持久数据**：私有 `files/rime`、外部可编辑的 `/storage/emulated/0/rime/xime` 镜像、`rime/schemes/` 归档布局、Room 剪贴板库、SharedPreferences、AI JSON 设置/加密凭据、模型目录及云端备份各有不同职责。

因此，典型维护风险集中在跨域同步：候选显示索引必须映射回引擎动作；外部配置更改必须进入部署源目录；恢复要同时处理私有文件、可见镜像、Rime 用户词典快照及运行期内存缓存。

## 2. 模块边界与关键入口

| 层/模块 | 主要职责与入口 | 关键关系 |
|---|---|---|
| 应用启动与 Android 入口 | [XimeApplication.kt](../app/src/main/java/com/kingzcheung/xime/XimeApplication.kt#L32-L66)、[MainActivity.kt](../app/src/main/java/com/kingzcheung/xime/MainActivity.kt#L55-L159) | Application 注入插件 Host API、设置日志/权限与用户目录、异步预热配置及 Rime；主进程启动自动备份与引擎预初始化。Activity 提供设置、首次向导、权限和插件深链入口。 |
| IME 服务与输入状态 | [XimeInputMethodService.kt](../app/src/main/java/com/kingzcheung/xime/service/XimeInputMethodService.kt#L1043-L1133)、[ImeSessionController.kt](../app/src/main/java/com/kingzcheung/xime/service/ImeSessionController.kt)、[ImeKeyRouter.kt](../app/src/main/java/com/kingzcheung/xime/service/ImeKeyRouter.kt#L122-L260) | InputMethodService 管系统生命周期、编辑器切换、候选/联想/学习及上屏；Router 串行化按键，将业务键、Rime 键、候选选择、工具面板/剪贴板等统一分发。 |
| Compose 键盘 | [KeyboardView.kt](../app/src/main/java/com/kingzcheung/xime/ui/keyboard/KeyboardView.kt#L96-L205)、[KeyboardViewModel.kt](../app/src/main/java/com/kingzcheung/xime/viewmodel/KeyboardViewModel.kt#L51-L83) | KeyboardView 收集 StateFlow 并渲染布局、候选栏、面板和手势；ViewModel 维护键盘页/布局状态机，`KeyboardUiState` 委托读取服务 `InputUIState` 的同一数据源以避免复制漂移。设置页在 `ui/settings/`，键盘与工具栏在 `ui/keyboard/`、`ui/menubar/`。 |
| Rime Kotlin/JNI/native | [RimeEngine.kt](../app/src/main/java/com/kingzcheung/xime/rime/RimeEngine.kt#L142-L245)、[RimeConfigHelper.kt](../app/src/main/java/com/kingzcheung/xime/rime/RimeConfigHelper.kt#L31-L60)、[CMakeLists.txt](../app/src/main/jni/CMakeLists.txt#L156-L196) | Kotlin 单例以全局锁保护 JNI，提供按键快照、候选选择、部署、schema/选项、用户词典同步等接口。Native 侧由 `librime_jni/rime_jni.cc` 调 librime；同一 CMake 还构建 ONNX JNI 与 ASR JNI。 |
| 输入增强 | [CandidateState.kt](../app/src/main/java/com/kingzcheung/xime/service/CandidateState.kt#L5-L42)、[CandidateTransformCoordinator.kt](../app/src/main/java/com/kingzcheung/xime/service/CandidateTransformCoordinator.kt#L39-L86)、[AutoWordStore.kt](../app/src/main/java/com/kingzcheung/xime/service/AutoWordStore.kt#L6-L34) | Rime 候选之外叠加排序、词频、自动造词、黑名单、纠错、联想/预测与快捷短语。显示候选与对应提交动作需平行维护，不能只交换文本。 |
| 方案/配置/同步/备份 | [SchemaLayout.kt](../app/src/main/java/com/kingzcheung/xime/settings/SchemaLayout.kt#L415-L509)、[RimeUserFileSync.kt](../app/src/main/java/com/kingzcheung/xime/settings/RimeUserFileSync.kt#L273-L447)、[SyncManager.kt](../app/src/main/java/com/kingzcheung/xime/settings/SyncManager.kt#L88-L179)、[BackupManager.kt](../app/src/main/java/com/kingzcheung/xime/settings/BackupManager.kt#L115-L193) | SchemaManager/SchemaLayout 管方案依赖与文件布局；RimeUserFileSync 管私有目录与用户可见目录；SyncManager 专管 librime userdb 文本快照；RimeExportManager/BackupManager 管完整包与恢复，IncrementalBackup 在完整包文件基础上做差量传输。 |
| 插件宿主与生态 | [PluginManager.kt](../plugin-core/src/main/java/com/kingzcheung/xime/plugin/core/runtime/PluginManager.kt#L23-L62)、[PluginLifecycleManager.kt](../plugin-core/src/main/java/com/kingzcheung/xime/plugin/core/runtime/lifecycle/PluginLifecycleManager.kt#L28-L80)、[PluginCapabilities.kt](../plugin-core/src/main/java/com/kingzcheung/xime/plugin/core/model/PluginCapabilities.kt#L5-L47) | plugin-core 管运行时、生命周期、安装、配置和能力接口；app 层注入 HTTP/WS/SSE/剪贴板/快捷发送等 Host API，并连接 IME UI/事件。插件 TypeScript 编译成 QuickJS 可执行 IIFE；CLI Rust 管 build/pack/check/test/dev。 |
| AI/语音 | [XimeAiApp.kt](../app/src/main/java/com/kingzcheung/xime/ai/XimeAiApp.kt#L11-L77)、[AiPipelineEngine.kt](../app/src/main/java/com/kingzcheung/xime/ai/network/AiPipelineEngine.kt#L80-L85)、[VoiceController.kt](../app/src/main/java/com/kingzcheung/xime/ai/ime/VoiceController.kt#L32-L92)、[StreamingComposer.kt](../app/src/main/java/com/kingzcheung/xime/ai/ime/StreamingComposer.kt#L56-L85) | AI 仓库和网络引擎按需初始化；VoiceController 管录音会话、流式 ASR、编辑/润色/改写 UI 状态，AiPipelineEngine 实现 STT/LLM/多模态供应商管线，StreamingComposer 管实时写入与撤销。普通键盘 ASR 另由 SpeechRecognitionManager + backend 管理。 |
| 剪贴板 | [ClipboardManager.kt](../app/src/main/java/com/kingzcheung/xime/clipboard/ClipboardManager.kt#L38-L69)、[ClipboardDatabase.kt](../app/src/main/java/com/kingzcheung/xime/clipboard/db/ClipboardDatabase.kt#L14-L24)、[ClipboardSyncBridge.kt](../app/src/main/java/com/kingzcheung/xime/clipboard/sync/ClipboardSyncBridge.kt#L145-L202) | 监听系统剪贴板并处理文本/图片/OTP/快捷发送；Room 保存历史，图片独立内容寻址；ClipboardSyncBridge 订阅变化推送并按节流拉取远端，处理回声抑制与附件能力。 |
| 手写与模型进程 | [HandwritingEngine.kt](../app/src/main/java/com/kingzcheung/xime/handwriting/HandwritingEngine.kt#L20-L33)、[HandwritingInference.kt](../app/src/main/java/com/kingzcheung/xime/handwriting/HandwritingInference.kt#L11-L18)、[InferenceService.kt](../app/src/main/java/com/kingzcheung/xime/service/InferenceService.kt#L19-L69) | 手写笔画通过 Binder 发往 `:inference`，该进程执行预处理、ONNX 推理及字符映射；AndroidManifest 声明独立进程。联想 ONNX 也经同一推理进程的模型接口管理。离线 ASR 在 `:asr` 进程，服务自行维护句柄/会话。 |

## 3. 关键端到端数据流

### 3.1 普通键入、候选与上屏

1. Android 创建/切换编辑器会话，`XimeInputMethodService` 捕获 EditorInfo、输入框敏感性及 schema，更新 `InputUIState` 与 `CandidateState`。
2. 触摸/硬件按键经 KeyboardCallbacks 到 `ImeKeyRouter.handleKeyPress`，以 editor generation 绑定任务，再放进后台串行队列。事件队列会检查当前编辑会话，避免旧输入框的晚到结果污染新输入框。Router 对空格、退格、切页、中英切换、命令等先做本地分流。
3. 字母键最终到 `RimeEngine.processKeyAndGetResult`；RimeEngine 用 `rimeLock` 串行 native 操作，并尽量一次 JNI 返回 input、preedit、候选、分页、ASCII 标志等快照。这个聚合快照是避免多个 native getter 混成不一致状态的核心。
4. 候选变换（如已声明的 candidate_transform 插件）运行在候选呈现前，返回项带引擎索引或插件自有文本；宿主将显示项与 `CandidateAction` 对齐。纠错候选另有升位逻辑。候选栏将 `CandidateState` 渲染成 Compose 项目。
5. 点击候选时根据 action 决定直接提交插件文本/命令，或调用 Rime select+commit；T9 有独立消费/提交分支。点击路径需校正显示索引到引擎索引，选词后统一进入 `commitText`。
6. `commitTextSilently` 对内部搜索框重定向或写到当前 InputConnection；真实上屏时处理词频、插件 `text_committed` 事件、联想上下文、最近上屏块等。自动造词把近期上屏词/组合词按当前方案码写入临时池，选中后晋升固定池。

重要数据模型：`RimeProcessResult` 是 JNI 回传快照，`CandidateState` 是 UI 展示模型，`CandidateAction` 是候选显示索引到实际上屏行为的映射；它们语义不同，不宜合并成一个“候选字符串列表”。`RimeProcessResult` 构造方法签名在 Kotlin 与 C++ JNI 两侧硬编码（[RimeEngine.kt](../app/src/main/java/com/kingzcheung/xime/rime/RimeEngine.kt#L59-L92)、[rime_jni.cc](../app/src/main/jni/librime_jni/rime_jni.cc#L1606-L1634)），新增/重排字段必须同时修改并测试 JNI，否则可能在 native 构造对象时崩溃。

### 3.2 启动、方案修改与部署

Application 和 IME 服务都可能触发 Rime 初始化；Application 将预初始化放到后台，服务在引擎初始化后恢复 schema、部署状态并刷新方案词典缓存。`initializeRimeDataAsync` 先复制 assets，再整理方案文件夹、写回启用方案列表及用户词库补丁；之后 `ensureDeployment` 先把可见目录编辑同步回私有 Rime，再比 hash、检查 build 产物，选择跳过/增量维护/全量部署。

这条链路的关键不变量是：**可见目录是可编辑镜像；私有 `files/rime` 是引擎工作目录；librime 通常从顶层方案/词典文件编译；`schemes/` 是按方案依赖组织的归档副本/投影。** 方案启用/停用、用户编辑、恢复备份、部署会交错涉及这些目录，修改任何一个入口都需复核其他入口。

### 3.3 用户数据同步与备份恢复

两类“同步”不要混称：

- **Rime 词典同步**：`SyncManager.syncNow` 维护 installation id 并调用 librime 同步；换机时依靠 `*.userdb.txt` 快照逐库合并，因为 librime 原生同步只处理本机已存在的 userdb。其云端设备快照支持按所选方案过滤（[SyncManager.kt](../app/src/main/java/com/kingzcheung/xime/settings/SyncManager.kt#L88-L179)、[SyncManager.kt](../app/src/main/java/com/kingzcheung/xime/settings/SyncManager.kt#L570-L617)）。
- **完整配置备份**：打包 Rime 配置/方案、被选中的方案词库、应用派生用户数据、插件及元数据；restore 走安全解压、文件事务、镜像发布、布局整理，最后合并 userdb 快照或登记 pending 让引擎就绪后补做（[RimeExportManager.kt](../app/src/main/java/com/kingzcheung/xime/settings/RimeExportManager.kt#L117-L224)、[BackupManager.kt](../app/src/main/java/com/kingzcheung/xime/settings/BackupManager.kt#L429-L541)）。
- **文件级增量备份**：先使用同一完整包枚举/过滤规则，按远端 manifest 对哈希，仅传变化文件；插件不支持或远端查询失败时回退整包上传（[IncrementalBackup.kt](../app/src/main/java/com/kingzcheung/xime/settings/IncrementalBackup.kt#L131-L228)、[BackupManager.kt](../app/src/main/java/com/kingzcheung/xime/settings/BackupManager.kt#L123-L193)）。

恢复不等于直接解压到已运行的 Rime userdb：文本快照要经 Rime 词典恢复接口合并；可见镜像与私有文件同步；运行中自动造词缓存还需标记失效。恢复与备份共享互斥，目录布局需在镜像之后处理。

### 3.4 AI、语音、剪贴板和手写

- **AI 语音工作台**：首次打开时惰性创建 Repository 与 pipeline；VoiceController 在 IME 服务宿主桥上取当前编辑器上下文、录音并调用 pipeline。流式转录使用 InputConnection composing text，冻结/润色前复核编辑区文本，避免用户移动光标后覆盖新文本。部分供应商走在线 WebSocket/HTTP，离线 ASR 是独立后端。
- **普通语音识别**：SpeechRecognitionManager 负责麦克风、录音线程、会话号、partial/final 回调及后端生命周期；后端既可本地 zipformer，也可插件 ASR。`:asr` 进程独立加载模型，`:inference` 承载 ONNX 预测/手写。进程回收后客户端需要重绑与重载模型。
- **剪贴板**：系统 ClipData 监听 → 敏感识别/OTP 策略 → Room 历史或图片文件 → 候选栏和剪贴板面板；选中后经输入提交路径写到编辑器。同步插件先订阅本地变化推送、启动拉取及键盘弹出节流拉取，按 hash 抑制自回声。图片附件只对声明支持 attachments 的插件同步。
- **手写**：手写键盘收集笔划坐标，主进程打包为浮点数组+每笔长度，经 Binder 送 inference service；服务将点序列归一化/定长、ONNX 取 topK，再按字符索引表映射为候选，返回主进程展示。此拆分把 ONNX runtime 和词表内存从常驻 IME 主进程移开。

## 4. 持久化与权威数据源

| 数据 | 权威位置/表示 | 镜像或副本 | 修改时重点 |
|---|---|---|---|
| Rime 方案与配置 | 私有 `files/rime` 中的源 YAML/词典与 librime `build/` 产物 | `schemes/<方案>`、外部可见 Rime 镜像 | 部署 hash 覆盖范围、enabled schema 与顶层投影、外部编辑同步基线。 |
| 用户编辑配置 | 用户可编辑 `rime/xime/xime.yaml`（有权限时优先） | 私有目录兼容/回退位置 | restore、释放、迁移和 Settings 的读写优先级必须一致。 |
| Rime 学习词典 | librime LevelDB `*.userdb` | `sync/` 下文本快照，云端设备包 | 不可把原始 userdb 当普通 YAML；换机快照必须 merge 并验证目标词库创建。 |
| 词频/造词/候选序 | 运行期 Kotlin 内存表 + 同级文本文件 | 可见目录及备份包 | 外部手改合并、版本失效和当前 schema 编码/过滤规则。 |
| 剪贴板历史 | Room `clipboard.db` 与图片内容文件 | 系统 clipboard、可选云同步 | Room migration schema、图片配额、敏感内容排除、同步回声。 |
| 输入法偏好 | SharedPreferences；一部分 UI/引擎配置来自 xime.yaml | 迁移后新旧字段兼容 | 多来源默认值、老用户迁移与开关的权威性。 |
| AI 设置与凭据 | `AppRepository` 保存设置流；`SecretVault` 用 Android Keystore AES-GCM 加密密钥 | 历史记录/录音由 retention 策略清理 | 脱敏在出境路径执行；不能把明文凭据写入日志/备份/插件错误。 |
| 模型文件 | ModelStorage 管理的模型目录 | 下载缓存/旧目录迁移 | 模型身份、加载/卸载、进程 binder 断开后的自愈与内存回收。 |

## 5. 插件安全与扩展边界

插件 `manifest.json` 描述 type、平台、版本、capability 与声明域名；安装/CLI 校验清单，plugin-core 按插件串行 lifecycle 加载 QuickJS 脚本、暴露 API adapter。app 层提供具体网络 Host API，并读取已授权域名和用户配置 host；网络策略拒绝未知 scheme、userinfo 与未授权 host；HTTP 客户端关闭自动重定向，避免已授权域跳转到未授权域（[NetworkPolicy.kt](../plugin-core/src/main/java/com/kingzcheung/xime/plugin/core/js/ws/NetworkPolicy.kt#L17-L83)、[HttpHostApiImpl.kt](../app/src/main/java/com/kingzcheung/xime/plugin/http/HttpHostApiImpl.kt#L26-L81)、[HttpHostApiImpl.kt](../app/src/main/java/com/kingzcheung/xime/plugin/http/HttpHostApiImpl.kt#L203-L228)）。

插件也可扩展工具/表情/备份/剪贴板同步/ASR，以及候选变换等 hot path。候选变换为同步调用且有硬超时/熔断，约束是主线程不等插件；敏感编辑器与 ASCII/T9 等情形有短路条件（[CandidateTransformCoordinator.kt](../app/src/main/java/com/kingzcheung/xime/service/CandidateTransformCoordinator.kt#L40-L50)、[CandidateTransformCoordinator.kt](../app/src/main/java/com/kingzcheung/xime/service/CandidateTransformCoordinator.kt#L120-L168)）。插件受网络 host 控制并不自动解决“哪些上下文允许传给插件”的数据最小化问题；新增插件能力需分别核对本地数据可见性、用户授权和敏感输入豁免。

插件文档口径差异已修复：中文 README 现在说明插件使用 TypeScript 编写并打包为 `.xipk`，由 QuickJS 执行（[README.zh-CN.md](../README.zh-CN.md#L91)）；开发命令与实现细节以当前 `tools/xime-plugin` 指南为准。

## 6. 主要风险点与建议验证

以下是当前源码可直接确认的架构风险/边界，不等价于所有情形都已复现；优先级表示建议先验证的顺序。

### P1：安全、native 契约和核心串行化

1. **已修复：剪贴板敏感内容识别覆盖完整可存储范围。** `ClipboardSensitivity` 现在扫描不超过 100,000 字符的全文；更长输入或识别器异常时按敏感处理，并与 `ClipboardManager` 的单条文本入库上限共用常量（[ClipboardSensitivity.kt](../app/src/main/java/com/kingzcheung/xime/clipboard/ClipboardSensitivity.kt#L29-L49)、[ClipboardManager.kt](../app/src/main/java/com/kingzcheung/xime/clipboard/ClipboardManager.kt#L197-L198)）。新增尾部凭据和超长 fail-closed 回归用例；敏感类别仍由同步/备份策略排除。定向验证：敏感扫描、同步闸门和备份相关 5 个测试类 / 41 项通过。
2. **已加固：JNI Kotlin/C++ 构造签名自动对账。** `RimeProcessResultJniSignatureTest` 直接解析当前 `rime_jni.cc` 的 `GetMethodID` 字符串，并用 Kotlin 反射签名校验 `RimeCandidate`、`RimeProcessResult`、`RimeComposition`，避免测试中的副本与 C++ 同时漂移。定向测试 3 项通过；native 本身未重编译。
3. **已修复主线程方案恢复的锁等待；全局锁队列延迟仍待真机量化。** `onStartInput` 的方案恢复现经编辑器绑定的 key 串行队列执行，方案切换、页大小应用和选项恢复不再在主线程等待 `rimeLock`；阻塞点后校验编辑器票据，UI 操作回到 Main。新增 `RimeLockMainThreadGuardTest`，并与 composition 锁降级、编辑器代次测试共 9 项定向用例通过。其他 Rime 操作仍共享全局锁，队列延迟与并发部署下的真实输入响应尚未进行真机测量。

### P2：备份可靠性、内存峰值与跨目录一致性

4. **已修复：manifest 上传失败不再被记为增量成功。** `pushManifest` 现在返回成功标记；清单被拒绝或上传异常时，`IncrementalBackup.backup` 返回失败，由 `BackupManager.backupNow` 走现有完整包回退。只有清单成功后才写增量成功日志与 `BackupOutcome`，临时清单文件在所有结果下均清理（[IncrementalBackup.kt](../app/src/main/java/com/kingzcheung/xime/settings/IncrementalBackup.kt#L208-L253)、[BackupManager.kt](../app/src/main/java/com/kingzcheung/xime/settings/BackupManager.kt#L133-L160)）。新增失败传播/回退契约测试；增量备份与完整回退相关定向测试 72 项通过，`assembleDebug` 成功。未进行真实云端插件故障注入；若完整包回退也失败，本次由调用方报告失败。
5. **已加固：剪贴板图片同步有明确内存上限并避免重复读图。** 上传前先按最近成功推送的图片 hash 去重；首次读取以接收端共用的 20 MiB 硬上限做单次预分配，并检测空文件、超限及读取期间文件增大/截断，避免无界 `readBytes()`。由于 `ClipboardProfile`、QuickJS 与插件传输 API 仍使用 `ByteArray`，首次上传仍会持有最多 20 MiB 载荷；本项降低重复采集的分配和无界峰值，并非流式传输。定向图片读取、去重、上限及剪贴板同步回归已通过，`assembleDebug` 成功；真实设备高并发内存峰值未量测。若后续要消除首次上传整图驻留，需扩展宿主/插件文件流接口（[ClipboardSyncBridge.kt](../app/src/main/java/com/kingzcheung/xime/clipboard/sync/ClipboardSyncBridge.kt#L258-L316)、[ClipboardManager.kt](../app/src/main/java/com/kingzcheung/xime/clipboard/ClipboardManager.kt#L99-L101)）。
6. **已加固：Rime 多副本读写失败会保留重试依据。** 主三向同步原有的文件存在但 hash 读取失败跳过逻辑继续保留；方案目录回写支路也已改为：可见副本或顶层真源无法读取时跳过且保留旧独立基线，原子回写失败不推进基线，后续同步仍可重试；rename fallback 的复制异常会向上传递，不再当成成功。定向覆盖方案回写基线、同步契约、目录布局、真实内置资产、内容比较及临时目录清理共 7 个测试类通过；`assembleDebug` 成功，`git diff --check` 无输出。真实外置存储权限/读失败/rename 故障注入尚未执行。多个权威副本和恢复/部署同时发生仍需设备级回归（[RimeUserFileSync.kt](../app/src/main/java/com/kingzcheung/xime/settings/RimeUserFileSync.kt#L293-L438)、[RimeUserFileSync.kt](../app/src/main/java/com/kingzcheung/xime/settings/RimeUserFileSync.kt#L675-L853)、[SchemaLayout.kt](../app/src/main/java/com/kingzcheung/xime/settings/SchemaLayout.kt#L519-L569)、[SchemaManager.kt](../app/src/main/java/com/kingzcheung/xime/settings/SchemaManager.kt#L282-L335)）。
7. **服务与控制器集中度仍高；方案元数据刷新乱序发布竞态已修复。** `XimeInputMethodService.kt` 汇集 Android 输入法回调、键盘组装、候选状态、持久学习、剪贴板/插件/语音回调；虽有 Router、SessionController、TextCommit 等委托，但仍共享大量 service 内部状态。此次沿键盘方案选择→`ImeSchemaController.switchSchema`→`ImeSessionController.updateSchemaName`→键盘布局/候选分支检查，确认并修复后台方案元数据刷新可能乱序返回、由旧方案覆盖新状态的问题：刷新代次检查与 `schemaName/currentSchemaId/schemas` 写入在一个同步临界区完成；直接切换和部署发布会使在途旧刷新失效，并重新读取元数据。相关逆序、失效、并发互斥及调用入口契约测试通过，邻接编辑器恢复测试通过；`assembleDebug` 成功。此修复不消除服务结构集中问题；改共享字段仍需追踪读写路径并补状态机测试。

8. **业务状态分散在 SharedPreferences、YAML、Room、用户文件与内存表；长按直上屏的恢复镜像漂移已修复。** 新旧配置迁移、外部编辑和恢复仍是常见不一致来源。此次沿完整备份生成 `kime_settings` 元数据→恢复事务提交→设置读取与键盘 Compose 镜像消费链核对，确认恢复 `long_press_direct_commit` 后持久化值改变但 `LongPressDirectCommitState.enabled` 未刷新，当前进程的键盘行为可能与恢复后的设置相反。三个 Android 整包恢复入口现按偏好文件名分流，仅应用设置提交成功后同步运行态镜像并标记已初始化；插件偏好恢复不触碰此设置，提交失败也不提前改变运行态。`BackupRestorePartialTest` 与长按设置契约回归通过，`assembleDebug` 成功，`git diff --check` 通过。未做真机整包恢复演练；其他 SharedPreferences/YAML/文件状态仍需按具体设置逐项梳理。


### P3：功能与工程化

9. **旧历史审计不能直接作为当前缺陷列表。** `docs/XIME-AUDIT-REPORT-3.md` 明确是 2026-11-27 的静态审计；部分列举问题可能已在当前工作树修复。本报告没有把这些历史项重新宣告为仍存在的 Bug；若要开缺陷单，应先按当前源码、相关测试和设备行为逐条复核。
10. **已修复：README 插件开发说明滞后。** 中文 README 已从 Lua 更正为 TypeScript / `.xipk` / QuickJS；开发命令与详细接口以当前 CLI 指南及根 `AGENTS.md` 为准。

## 7. 维护时的回归路线

- **打字/候选**：`KeyboardView → KeyboardCallbacks → ImeKeyRouter → RimeEngine/JNI → CandidateTransformCoordinator → ImeSessionController/CandidateState → CandidateBar → selectCandidateAsync/commitText`。同时覆盖 T9、联想、纠错、插件候选、候选翻页、不同 EditorInfo、切框及候选索引映射。
- **词库/方案**：外部编辑 → `RimeUserFileSync.sync` → `SchemaManager/SchemaLayout` → `RimeConfigHelper.ensureDeployment` → librime maintenance → 引擎 session/schema → 刷新派生表/候选。覆盖用户自定义/未启用方案、文件缺失/权限失败、hash 和产物不一致。
- **备份/恢复**：方案选择过滤 → 打包路径 → 插件传输 → 解包路径校验/事务 → 私有与可见镜像 → schemes 归档 → userdb merge 或 pending → 引擎启动补偿。区分完整包、文件级增量、Rime 词典同步三种路径。
- **插件**：manifest schema → CLI check/build/pack → install/registry → QuickJS lifecycle → capability 注入 → 每个 Host API 授权 → UI 或按键事件 → unload/reclaim。验证超时、JS 崩溃、网络重定向、自定义 host、敏感编辑器和 idle reclaim。
- **语音/模型**：按权限和麦克风 gate → session generation → backend 生命周期 → Binder/WS 回调 → 编辑器 composing/冻结/最终提交/撤销；分开验证进程回收后重新加载、用户切换模型、快速取消后重开会话。
- **剪贴板/手写**：分别跟踪 Room/文件/系统 clipboard 与 hash 回声；手写跟踪笔画编码、Binder 参数长度、定长处理、字符索引映射和服务断连。

## 8. 本轮验证范围

本报告最初的架构梳理基于静态阅读；后续针对风险项做了逐项修复与定向回归，具体测试类、用例数量和构建结果见本节各条。多个定向测试组及 `assembleDebug` 已通过；**未运行全量测试，未做真机性能、网络故障注入、快速方案切换或整包恢复演练**。风险项的优先级用于安排审查顺序，不代表未经验证的事项已被证明为线上故障。

后续建议重点补充未覆盖场景：真机输入帧率与 Rime 锁队列延迟、快速连续切换方案、云端 manifest 上传失败注入、整包恢复演练及完整回归测试。