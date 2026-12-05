# Xime 架构梳理交接

## 目标
架构报告及前一轮9项优化已完成。当前继续剩余15项缺陷逐项修复，每项定向验证通过后再继续；最终运行 app 全量单测、可执行的 plugin-core 测试、assembleDebug 与 diff 检查，不提交。

## 当前接续状态（2026-12-05）
- 已读指定自动交接、AGENTS、CONTRIBUTING、HANDOFF、TASK_MEMORY，核对 git status；PROGRESS.md / DECISIONS.md 不存在。工作树已有多项源码/测试/APK及子模块改动，不清理、不回滚。
- 前8项已完成并定向验证：前5项见文后；第6项后端选择、7项 Binder binding death 本轮补做定向复核通过。
- 第8项 WAV 已补完：新增 patchWavHeader 并在正常/短录音 stop、异常释放、取消路径回填 RIFF/data 长度及截断文件。新增 WavFinalizationTest 5项验证短录音失败、取消、采集失败、正常完成、空录音的头/PCM/文件关闭。
- 本轮定向命令 `:app:testDebugUnitTest --tests com.kingzcheung.xime.ai.audio.* --tests com.kingzcheung.xime.speech.AsrBackendSelectionTest --tests com.kingzcheung.xime.speech.SpeechBackendSelectionWiringTest --tests com.kingzcheung.xime.service.AsrInferenceClientBindingDeathTest --tests com.kingzcheung.xime.speech.SpeechSessionOwnershipTest --quiet` ✅ exit 0；git diff --check ✅。未做真机，最终构建仍在任务末尾执行。
- 第9项已完成：WS socket归属+锁内捕获监听器；SSE错误正文读取后取消复核；runtime使用连接代次/独立SSE token并在JS实际引擎锁后复核。自然终态token保留至队列排空，显式close可撤销，含终态被64容量拒绝情形。主代理复核三份源文件完整diff、新旧测试调整与diff check。
- 第9项最终验证：stream-fix的pwsh-807901e750454385 exit0（19s）；plugin-core 35/35（ownership8、callback2、close2、runtime8、SSE host6、tracking3、binary6），app14/14（WS6、SSE registration8），无失败/跳过。旧JsSseHostTest修正异步等待及用独立错误会话；已复核4行调整。子代理所有job已收取，Gradle已释放，不再改此项。
- 第10项已完成并复核四源文件及三新增测试：Registry先写快照再发布内存，Manager失败false且成功后卸载；VM成功后prefs/运行态，CrashActivity等待成功再重启、失败留页反馈；保留ensurePluginLoaded。定向core37项（35通过/2既有符号链接跳过）、app32项（30通过/2同类跳过），0失败；本项新增14/14通过。命令见persistence-fix完成报告；采用--no-daemon --max-workers=2及带引号的'-Pkotlin.compiler.execution.strategy=in-process'。三个job已收取并释放Gradle，diff check通过；未做真机UI。
- 第11项已完成：JsPluginAdapter.onAction改用callAsyncResult，失败返回“操作执行失败”，保留null成功/原消息。新增JsPluginActionResultTest8例；主代理job pwsh-92863daaec6a4f23已收取exit0（1m2s），ActionResult8+WebdavClipboardSync21+WebdavBackupList4+Runtime8=41/41通过，无失败/跳过；git diff --check通过。首轮测试构造器位置参数编译错误已改命名参数，无业务回退。Gradle已释放。
- 第1~12项已完成，勿重开。剩余第13~15项：20MiB图片blob下载兼容（进行中）、CLI自定义entry包契约、联想卸载/加载竞态；最终仍需全量app/core、assembleDebug、diff检查。
- CLI环境已恢复：USERPROFILE/.cargo/bin与C:/msys64/mingw64/bin在本次进程PATH即可cargo build --locked --offline成功。cli-environment的pwsh-11c67fb042514c40 exit0（3m33s），产出tools/xime-plugin/target/debug/xipm.exe（0.2.0）；绝对路径新进程可直接执行。已编译全部15插件+test-fixture共16套build/plugin-js，16入口非空/16manifest及12资源哈希一致；源码/Cargo配置/全局PATH未改，无遗留job。今后不可再声称缺Rust/xipm；Gradle如执行buildPluginJs需进程PATH追加CLI目录。
- 当前推进：第12项已完成（含assembleDebug exit0、diff check、Gradle释放）；candidate-fix已直接通知clipboard-fix交接条件满足，第13项已获授权开始独占实施/回归。13通过根代理审查后再授权entry-fix做14→model-fix做15；14/15目前仍只读。根代理无后台job，不并行Gradle；最终全量app/core/assemble待末尾。
- 第12项代码/全部408行测试已复核：WeakReference runtime身份+pluginId，小状态锁、JS锁外、迟到outcome身份复核，保留无插件免复制/touch/映射。39项先红27失败→绿39/39；扩展16 suites共173项，162通过/11既有Windows缺rime_jni跳过/0失败。根代理UTF8严格解析再次确认；首轮遗漏-Encoding UTF8的统计命令解析异常产生的239数字无效，未改变文件。最终assembleDebug --quiet exit0；diff check通过；6个job均由candidate-fix收取completed（红测pwsh-592d48c939204654为预期exit1，其他0），--stop/--status确认无daemon，已通知clipboard-fix。相关命令：app测试Candidate* + ImeKeyRouterTransformedResult/ImeCandidateEditorIsolation/ImeInputPathWiring/PluginEventDispatcher + T9DisplayHelper/ExpandedCandidatePager/SpaceKeyCommitPolicy/SpecialCandidateFifoContract/AutoSelectTopCandidate/RimeProcessResultJniSignature。未做真机FPS/native11项补验，勿重开本项。
- 第13项已按上述条件授权clipboard-fix独占：两插件GET download/blob+可选dataBlobId；adapter同owner/实际20MiB有界读/finally释放、兼容旧data；生命周期注入BlobStore；补CLI engine_js download/releaseBlob mock及两TS/Kotlin真实bundle测试。可选clipboardSync.onPullError闭环宿主物化失败清ETag；释放/通知异常独立捕获；不改公共releaseBlob桥/backup业务。每项不要求重复assemble，最终根代理统一构建，13定向app/core/TS回归及所有job须收取后交回。
- 第14项entry-fix只读方案已收取，待13通过审查后授权。精简文件build.rs/main.rs/test_engine.rs/manifest.rs+pack测试；构建按完整manifest.entry、test/check按entry消费、test bundle独立目录防test.js碰撞；ASCII1..128普通文件名/不含..对齐宿主（根代理已读InstallerManager226-238），不强制.js；删除旧产物前拒绝'.'/大小写保留名冲突，保持ensure_replaceable_output/符号链接/旧包保护。真实custom-entry.js/无扩展名/test.js/default的build/check/test/smoke/pack+Rust回归。dev/install共用build→pack，设备不测。实施时须读并保留13对engine_js.rs的mock修改。
- 第15项model-fix只读方案已收取，仍待14通过后明确授权。Onnx短锁epoch/client/pendingUnload、lazy卸载job原子发布，实际load/unload共用Mutex但等待卸载在Mutex外；超时false不创建client、不取消旧job，重复release保留栅栏，断连/predict恢复检查client身份。ModelRuntime.State锁内revision/计数/HOT/释放CompletableDeferred门闩，releaser锁外执行，防失效发布至releaser间新load抢先及旧loader最终回写；不覆盖loader markLoaded后新增引用。根代理已读AssociationManager182行，确认isLoaded条件卸载和cache.initialize后晚发布同属本链路，允许届时最小纳入第三源文件与确定性回归，无需另问用户。保留原context/warmup/独立卸载与PendingUnloadWait/ManagerRelease/context契约测试；此项尚未改。

## 第13项收尾复核（2026-12-05）
- 接续已核对指定自动交接、AGENTS、CONTRIBUTING、HANDOFF、TASK_MEMORY及git status；1~12不重开。
- 第13项完成：根代理审13生产diff（两TS、adapter、contract/lifecycle、CLI mock/SDK）、BlobTest、两Kotlin真实bundle/两TS测试diff及普通HTTP8MiB/BlobStore接线测试，diff check通过。最终core77/77、app104/104（均无fail/error/skip）；TS两目标54/54，全仓5份测试74/74，另10插件仅构建后跳过用例，未称加载冒烟。全部6job已收取，Gradle停止。未做真机/真实云端故障。
- 现已明确授权entry-fix实施第14项并独占cargo/xipm，按上文完整entry契约方案及Rust/实包回归；根不并行编译，15仍只读待14验证/根审。根维护进度文档。
- 第13项根代理UTF8严格解析XML确认：app13 suites/104、core11 suites/77，全部0失败/错误/跳过。首次app旧SSE签名断言失败已改验证releaseSession委托，pwsh-1dfc41ac2b364b3f复跑exit0；无SSE业务变化。全部6个job已收取，--stop/--status无daemon。
- 第14项完成，五Rust文件216+/33-，根审完整diff及最后'.'定位/test修正。精确entry_filenames/entry消费、.xipm-test隔离、保留名Manifest预检；旧产物/源码/符号链接保护未改。压缩后var文本断言误报改独立QuickJS实际eval，非生产故障；NativeState仅一个新增顺序测试使用，无并发新增点。Rust定向6+1/全测37默认并行/locked offline build通过；真实CLI35次（30成功/5预期失败）、四类入口8临时用例+4smoke/四ZIP一致无测试产物/36源码哈希不变。仓库15插件build/check/pack、74TS+10smoke通过，15ZIP完整。13共享mock/SDK哈希与交接一致；diff check0，所有job已收无cargo。设备dev/install及Unix专用未验证。
- 第15项完成并根审：四生产文件（含PendingUnloadWait一行注释），两新测试27条/767行；最新Manager expectedEpoch/Runtime取消引用/Onnx锁前身份复查/真实IO收尾helper均已审。最终pwsh-2f4586c60f814a4a exit0，根UTF8解析12 suites/74项，0失败/错误/跳过；新增27+原联想38+idle5+handwriting4。代理四job均已收，根--stop/--status确认无daemon，diff check0。前1~15均完成，勿重开。
- 第15项失败历史：前两轮pwsh-608796e1daa14a18（57/58）、pwsh-5c5486e3668f4b13（64/65）真实复现失效init等待新卸载操作锁；已加锁前身份检查。第三轮pwsh-cd4801bb6e634f97（73/74）行为通过但测试helper虚拟超时先于真实IO清理；仅helper切IO真实超时后第四轮74/74。全部job收取，不掩盖失败历史。
- finally归属生产仅Manager双入口共mutex，不扩token。最终全量首轮pwsh-dce3abc2272c43b5已收exit1（2m3s），buildPluginJs已用新版CLI执行：app2716总/1失败/33skip；core388总/3失败/2skip。app VoiceControllerEditorTicketTest仍硬编码dispose直接cancel，实际已委托cancelActivePipelineJob；根已改为验证委托+helper同时取消网络和Job。core JsAiPluginTest339在onData异步后立即single，根已补await；以上仅测试编辑，待回读/验证。
- Tencent239/Volc220诊断已确认：正常final关闭后旧listener发error被第9项generation保护正确丢弃。根读两test局部及runtime1095-1108证实；仅改测试将error各开新speech.start并等closed+error，Volc stop再开独立新会话/onOpen等INIT再清列表。上述四测试最小修正diff已回读/检查（ASR diff在新job开头输出），无生产改动。
- 最终全量复跑已成功（pwsh-33f9b35602144138，Gradle测试BUILD SUCCESSFUL/2m3s）：根代理UTF8严格解析全部XML，app300 suites/2716项=2683通过、33跳过；plugin-core64 suites/388项=386通过、2跳过；两模块0失败/错误。跳过已逐组核实：app19项无法加载rime_jni、14项符号链接权限不足；core2项符号链接权限不足，未计入通过。git diff --check通过，status/stat已核对，保留既有未提交文件与librime子模块。
- 最终构建已完成：pwsh-33f9b35602144138已收取completed/exit0，完整app/core测试成功后顺序执行的assembleDebug --quiet成功。最终git diff --check exit0；gradlew --stop/--status均确认无运行daemon。剩余15项修复及单项回归、最终可执行全量测试和构建已全部完成，不再重开；未提交、未安装APK、未清理既有改动。
- 验证边界：真实云服务、设备/FPS、dev/install及Unix专用分支未验证；35项环境跳过须在支持rime_jni和符号链接的环境补验。合并/上线前建议补真机语音取消/重连、图片同步、联想快速卸载重载及候选帧率。此处与TASK_MEMORY最新状态优先于本文历史“待做/缺CLI”记录。
- 重新梳理并打包（2026-12-05）：按变更评审复核全部生产改动（app 模型生命周期/ASR/语音取消/WAV/剪贴板、plugin-core 回调队列/WS/SSE/启停落盘/Blob、两剪贴板TS、Rust CLI 入口与清单），未发现功能丢失或新增 P0/P1 阻塞；diff check 干净。`xipm pack` 产出 15 个 xipk（build/plugin-release/，逐个解压校验结构完整）；`assembleDebug --quiet` exit0，packageDebug/assembleDebug 为 UP-TO-DATE，APK Xime-3.4.70-arm64-v8a.apk（141744258 字节，1276 条目，内嵌插件资源）反映当前源码。未提交。

## 全软件梳理优化（2026-12-06）
- 范围：用户要求「重新梳理优化一遍整个软件就打包」，选择修复 P1+P2 高价值项、P3 仅记录。4 个只读审查子代理覆盖 app AI/语音/模型、输入/候选/Rime、剪贴板/同步备份、plugin-core/插件/CLI，共确认约 50 项（2 项 P1、20 项 P2、28 项 P3）。
- **P1-1 已修复**：`ImeSchemaController.switchSchema` 由 Compose 主线程直接调用 `applyPageSizeSetting`/`switchSchema`/`setOption`（持 rimeLock 阻塞 JNI），部署期会 ANR。现整段引擎操作投递 `keyRouter.postRimeJob`，UI 收尾回主线程；新增 `switchSchemaOnEngineThread`。定向 11/11。
- **P1-2 已修复**：`ImeSessionController.toggleSchemaSwitch` 在 keyProcessingDispatcher 直接 `service.updateUI()`（直写 Compose 状态与 InputConnection）。现投递按键队列，UI 写入 `withContext(Dispatchers.Main)`；`refreshSchemaSwitches` 改为 suspend 并由调用方在队列执行，消除嵌套派发插队。新增 `MainThreadRimeLockContractTest`，14/14。
- **P2 剪贴板**：`copyImageToSystemClipboard` 的 emoji_cache 副本改为 SHA-256 内容寻址（原用原文件名，同名不同图互相覆盖→粘贴出另一张图）；新增 `selfClipboardCachePath` 并在 `sweepEmojiCache` 跳过被系统剪贴板引用的缓存。新增 `ClipboardCacheCopyContractTest`，剪贴板 135/135。
- **P2 备份/同步**：恢复时 `settings.json` 与 `plugin_configs/*` 计入 `pendingMemBytes` 内存预算；远端增量清单卡 4MiB 与 20000 条目上限；`pullRemoteAttachment` 对入库异常同样回滚去重状态；`textSelfWrittenAt/imageSelfWrittenAt` 补 `@Volatile`；市场方案安装遇取消异常不再删已下载包；`migrateLayoutToSchemes` 改用 `SchemaLayout.sameContent` 逐字节判等（原只比长度）。设置/剪贴板 1089 项 0 失败。
- **P2 插件/CLI**：`manifest.rs` 新增 `reject_json5_only_syntax`，在 CLI 侧拒绝单引号串与无引号键（宿主 kotlinx 1.11 不支持这两项，避免「CLI 通过、安装失败」假阳性）；`engine_js` mock `sdkVersion` 由 3.0.0 对齐为 3.1.0、`deliverSse` 改用会话自身 id 并删死代码；`xipm init` 复用 `is_valid_plugin_id` 校验名称；d.ts 修正 `getState` 状态码与 `sdkVersion` 注释；`awaitInitialization` 加 10s 超时兜底；`PluginErrorLog.recentKeys` 加 256 上限淘汰；`getOptions`/`getIcon` 改为 3s 短超时且不中毒。Rust 38/38、plugin-core 386/386。
- **P2 Rime**：`deploy`/`deployIncremental` 的维护轮询补 `InterruptedException` 处理（中断不再误写 build_time）；`copyAssetsRecursively` 改用 `assetContentEquals` 内容比对（原只比长度，同长度资产更新不覆盖）。
- P3（记录未修）：`removeGhostSchemeFolders` 死调用、`planUploads` 仅测试使用、`pluginTableChecked` 死字段、`PluginCrashHandler.findCulpritPluginId` 恒 null、固定临时文件名、`reaperStarted` 非原子、`catch Throwable`、typing-stats 调试 `console.log("???")`、`slotExpr` 冗余封装、`pack.rs add_dir` 整文件读、`callbackExecutor.shutdownNow` 重复、`manifest.json` 单引号无引号键（已在 CLI 侧拒绝而非放宽宿主）。
- **最终验证（job pwsh-551f1c423c5c442a，exit0，1m55s）**：app 302 suites/2722 项 = **2689 通过、0 失败/错误、33 跳过**（19 项缺 rime_jni + 14 项无符号链接权限，均为环境限制；比修复前基线 2683 多 6 项新增用例）；plugin-core 64 suites/388 项 = **386 通过、0 失败、2 跳过**（符号链接权限）。Rust 38/38。插件测试 74/74 通过、`--smoke` 加载冒烟通过（15 插件）。`git diff --check` exit0；`gradlew --stop/--status` 确认无 daemon。
- **打包产物**：`xipm pack` 15 个 xipk（build/plugin-release/，逐个解压 0 无效）；`assembleDebug --quiet` exit0，APK `Xime-3.4.70-arm64-v8a.apk`（141,744,258 字节，2026-12-06 01:47:53 重新构建）。未提交、未安装 APK。
- 验证边界：真机 ANR 复现、FPS、真实云端同步、Unicode 符号链接平台均未实测；P1 修复为机制层（投递队列/切主线程），需真机确认交互无额外延迟。

## 追加 P1/P2 修复（AI/语音取消语义，2026-12-06）
AI/语音审查代理在本轮收尾时补交 8 条发现，其中 2 条 P1、3 条 P2 核实成立并已修复；3 条经核实**不成立**。
- **P1-A 已修复（取消被吞）**：`AiRequestCancellation.execute` 原先抛裸 `IOException`，而 `VoiceController` 各 `onFailure` 只判 `CancellationException`，导致 DICTATE 取消后仍把降级文本上屏、其他意图弹错误。新增 `RequestCancelledException : IOException` 与 `isCancelled`；`VoiceController` 全部 7 处取消判定改为同时识别两种形态。
- **P1-B 已修复（引擎吞取消）**：`AiPipelineEngine` 5 处 `catch (e: Exception) { Result.failure(e) }` 会把 `CancellationException`（Exception 子类）转成业务失败，取消失效。均在前面加 `catch (e: kotlinx.coroutines.CancellationException) { throw e }`。
- **P2 已修复**：`runJevCopilot` 增加 `requestCancellation` 并用 `requestCancellationContext.asContextElement` 注入，JEV 语音链路经 `withActivePipelineRequestCancellation` 包裹（此前绕过取消作用域）；`dispose()` 补 `evictLiveStreamingPrewarm()`（原先只在无调用方的 `onDestroy()`）；`SpeechRecognitionManager.ownsBackend()` 增加 `!released` 校验（release 不清 sessionId，已释放 backend 仍可能被录音线程 stop）。
- **核实不成立（未改代码）**：①`AssociationManager.initialize` 的 `mutex.withLock` 全程持锁（含 `ModelRuntime.load`），并发初始化不会重复建引擎；②`ModelRuntime.load` 整体在 `state.mutex.withLock` 内串行，后到调用读到 `loaded=true` 会正确 `refCount++`；③`VoiceController.stopRecordingAndRunPipeline` 的 `liveSession` 在 `onFailure` 中已 `cancel`，取消路径同时经 `abortActiveStreamingSession` 收尾。
- 验证：AI/语音/联想/模型 40 suites **214 通过、0 失败、5 跳过**；定向新增 4 条契约用例。修正 2 处既有计数断言（`asContextElement` 2→3、`requestCancellation = requestCancellation` 5→6）。

## 追加输入/Rime 修复（2026-12-06 第二批）
输入/Rime 审查代理补交 15 条，其中 1 条 P1、4 条 P2 核实成立并修复；其余与已修项重复或属 P3。
- **P1 已修复**：`T9InputController.processDelete` 缺 `wasLastResultStale()` 守卫。`fetchAll()` 在锁竞争时返回「空面板」合成快照，`refreshOnBackground` 有守卫而退格路径没有 → 部署/编译期按退格会用过期空快照清空左栏与候选栏（正是注释所述"跳字/错词"）。现退格路径同样跳过 UI 下发，但仍回调撤销计数与退格结果。
- **P2 已修复**：
  - `PredictionManager`：`_lastCommittedText`/`_lastCommitChunk` 补 `@Volatile`，`requestEpoch` 改 `AtomicLong`（按键线程自增、主线程比对，弱内存模型下可能导致过期联想回填）。
  - `ImeKeyRouter` 工具面板回车：`triggerToolPanelGenerate()` 原在 `mainHandler.post` 外同步调用，读到拼音插入前的文本；现移入同一 post，保证先插入后生成。非组合态仍直接生成。
- P3 记录未修：`ImeSchemaController.deploySchema/downloadSchema/deploy` 无调用点、`CalculatorEngine.calculate`/`RimeEngine.getComposition` 仅测试使用、`keyJobs` 销毁未 `close()`、`ImeTextCommit` 主线程拷图、`CalculatorEngine` 跨线程无同步、T9 与按键 dispatcher 不同源、`switchSchema` 异常时偏好未回滚。
- 核实不成立或已覆盖：`im eSessionController.toggleSchemaSwitch` 线程（本轮 P1-2 已修）、`RimeEngine.locked` 主线程调用（本轮 P1-1 已修）、`openFd` 未关闭（改 `assetContentEquals` 时已消除）、`applyComposition` 直写 `candidateState`（调用方经 `uiEventChannel` 或 `withContext(Main)` 保证主线程）。

## 追加 AI/语音修复（2026-12-06 第三批）
AI/语音审查代理补交 23 条，其中 2 条 P1、6 条 P2 核实成立并修复，另修 2 条易崩溃 P3。
- **P1 已修复**：
  - `SpeechRecognitionManager.startPreStart`：`record.startRecording()` 无异常防护，失败时麦克风闸门与 AudioRecord 均不释放（设备被永久占住、指示灯常亮，只能等 5 分钟租约）。现包 try/catch，校验 `recordingState`，失败即 stop+release+释放闸门。
  - `VolcengineSaucAsrClient.finishAndAwaitFinal`：`catch (Throwable)` 吞掉 `CancellationException` 并把残句当成功；现先单独 catch 取消 → `cancel()` + 重抛，仅对超时 salvage（与 DashScope 一致）。
- **P2 已修复**：
  - `AiPipelineEngine.prewarmEndpoints/prewarmSingleHttpUrl`：每次预检新建 `OkHttpClient` 且从不 shutdown（每次按麦克风都触发）→ 改为共享 `warmHttpClient`。
  - `transcribeGeminiWavWithFastFallback`：`catch(Throwable)` 吞掉回退 HTTP 的取消 → 单独重抛。
  - `ModelIndexLoader.fetchText`：非 2xx 分支不关 Response → 改 `use {}`。
  - `InferenceService.processAudioBytes`：奇数长度在 `input[i+1]` 越界 → 前置校验并记日志。
  - `AacAudioCompressor`：`while(!outputDone)` 无整体截止 → 加按 PCM 时长估算的 deadline，超时抛异常走 null 回退。
  - `PluginAsrBackendAdapter.release`：不清回调，释放后插件回调会投给已结束会话 → 清空四个回调（`setListener` 不收 null）。
  - `VoiceController.transcribeLocally`：`catch(Throwable)` 无日志、绑定失败无痕迹 → 补日志与取消重抛。
  - `SecretVault.putSecret/getSecret`：加解密失败静默 → 补 `FileLogger.w`。
- **P3 顺带修复（防崩溃）**：`AsrNative` 静态 `init` 加载失败会抛 `ExceptionInInitializerError`（Error，调用方 catch 不到）→ 改为吞 `UnsatisfiedLinkError` + `available/loadError`，`createAsrHandle` 前置判断；`VoiceRecognitionHandler.handleSpectrumUpdate` 假设长度恒为 16（主线程越界崩溃）→ 长度不匹配时直接下发输入。
- **核实不改**：`OfflineAsrBackend.release` 不解绑是刻意设计（保持 `:asr` 绑定与模型常驻，由 `AsrSupport.releaseModel` 统一释放）。
- 验证：AI/语音 21 suites **108 通过、0 失败**；新增 3 条契约用例。

## 版本 3.4.71 发布与安装引导缺陷修复（2026-12-06）
- 用户要求「更新版本号，安装到我手机」：`tools/bump-version.ps1 -VersionName 3.4.71` 同步 `app/build.gradle.kts`（versionCode 20261415）与 `pack_release.sh`，回读一致、diff check 干净。`assembleDebug` exit0 → APK `Xime-3.4.71-arm64-v8a.apk`，`adb -s 6b4514dc install -r` Success（设备 24117RK2CC / Android 17），`dumpsys` 确认 versionName=3.4.71。
- **用户反馈缺陷：安装引导里选好方案并部署，返回点「下一步」仍提示「尚未部署」。**
  - 根因（真机取证）：`RimeConfigHelper.computeDeploymentHash` 的顶层 `.yaml` 通配规则把 `user.yaml` 计入哈希；而 librime 在**部署后**仍持续改写该文件（`last_build_time` / `previously_selected_schema` / `schema_access_time`，实测时间戳持续更新）。于是 `storeDeploymentHash` 记录哈希 A 后，下次重算得到 B（B≠A）→ `isDeploymentComplete` 返回 false → 向导误报未部署。
  - 修复：新增 `USER_YAML_FILE` 常量并在哈希过滤链中排除 `user.yaml`（与既有 `word_freq.dict.yaml`、`auto_word.dict.yaml` 同口径——均为运行期高频变化的派生文件，不依赖编译产物）。
  - **未放宽 `isDeploymentComplete` 语义**：曾尝试「产物完整但哈希失配即收敛」的写法，因 `XimeInputMethodService:1200` 复用同一判据决定是否部署，放宽会导致用户改完配置永不重部署，已回退为精确修复。
- 回归：新增 `DeploymentHashStabilityTest`（3 项）锁定「user.yaml 必须排除」「word_freq/auto_word 保持排除」「default/custom/lua/merged 仍计入且 yaml 通配未被整段删除」。app 全量 **303 suites/2731 项 = 2698 通过、0 失败、33 跳过**；rime 包 42/42。
- 端到端真机验证：安装修复版后启动，`deployment_hash` 由 `53f0a0f7…` 重算为 `990be2af…`；再触发应用重启与 `user.yaml` 改写，哈希**保持不变**（✅ 稳定），确认判定不再被运行期文件干扰。
- **用户反馈缺陷：覆盖安装后云配置服务账号密码丢失。**
  - 根因（真机日志取证）：升级后出现大量 `SecureValueCipher: 解密失败 ... AEADBadTagException`。插件凭据以 `enc:<base64>` 由 `SecureValueCipher` 用 **Android Keystore 主密钥**（别名 `xime_plugin_config`）加密；该密钥绑定本机签名身份、**不随备份迁移**。覆盖安装触发了一次备份恢复（日志 03:21:34「恢复插件注册表/恢复设置」），把原设备的密文写回本机，密钥不匹配 → 解密失败 → 配置项显示为空，用户误以为账号被「恢复丢掉了」。
  - 修复：`BackupManager` 恢复插件配置前调用新增的 `pluginConfigDecryptable()` 逐项校验可解性；整份不可解则**跳过并明确报告** `RestoreFailure.PLUGIN_CONFIG`（UI 提示「文件恢复已完成，部分内容未恢复：插件配置」），而不是静默写回坏密文。备份侧注释同步修正（原注释「安全换机不解密」与实际不符）。
  - 回归：新增 `PluginConfigRestorePortabilityTest`（3 项）覆盖不可解跳过、可解照常写回、无配置条目不误报。app settings 模块 **961 项 = 954 通过、0 失败**。

## 已完成
- 读取 `AGENTS.md`、`README.zh-CN.md`、`settings.gradle.kts`、`app/build.gradle.kts` 与现存 `docs/status.md`、`docs/XIME-AUDIT-REPORT-3.md`。
- 项目 Gradle 模块为 `:app` 与 `:plugin-core`；app 是 Kotlin/Compose Android IME，JNI 调 librime；插件有 TypeScript/Rust CLI 源码与 QuickJS 宿主。
- 阅读并定位服务输入路由、候选状态、JNI/Rime 包装、schema 文件布局、双向用户文件同步、词库快照同步、完整/增量备份主路径。
- 旧会话各模块子代理均未交付；本轮改为直接人工核对源码。
- 开始前仓库已有多项未提交改动与 APK/测试文件；本任务不得清理/覆盖这些文件。尚未改业务源码。

## 已核实的核心链路
1. `XimeApplication` 主进程异步预热 Rime、配置、自动备份；`XimeInputMethodService` 承载 IME 生命周期与候选状态。
2. `ImeKeyRouter` 将按键排入串行后台队列，调用 `RimeEngine.processKeyAndGetResult`；JNI 结果经过插件候选变换/纠错优先级处理，再经合并 UI 通道刷新 `CandidateState`/Compose 候选栏。
3. `RimeUserFileSync` 以私有 `files/rime` 与可见镜像、基线做双向同步；`SchemaLayout` 计算方案依赖闭包并组织 `schemes/<方案>` 文件夹及顶层可用副本。
4. `SyncManager` 面向 librime `*.userdb.txt` 用户词库快照；`RimeExportManager`/`BackupManager` 面向配置、方案、派生用户数据、插件等完整包；`IncrementalBackup` 对完整包文件哈希增量推送。

## 当前优化进度：逐项处理架构报告的9项
- 规则：每次只处理一个问题，端到端验证通过后再开始下一项；最小修改、保留现有工作区改动、不提交。
- **P1-1 已完成**：敏感扫描覆盖完整可存储文本（100,000字符）；超限或识别异常按敏感处理；`ClipboardManager` 入库上限复用同一常量。
- 回归先红后绿：尾部密码值用例修复前失败；修复后敏感识别、同步闸门及备份相关 5 个测试类共 41 项通过；本项 `git diff --check` 无输出。
- 已同步更新架构报告的此项状态。未跑全量测试、APK构建或真机验证。
- **P1-2 已完成**：增强现有 JNI 单测，直接解析当前 `rime_jni.cc` 中的 `GetMethodID` 字符串，与 Kotlin 反射签名对账，覆盖 Candidate、ProcessResult、Composition；定向单测 3/3 通过。未改 native 业务代码、未重编 native。
- **P1-3 已完成**：`onStartInput` 方案恢复排到 `postEditorRimeJobWithSession`，所有可能等待 `rimeLock` 的方案切换、页大小与选项恢复都在 key 串行后台队列执行；UI 动作切回 Main；阻塞点后检查 `EditorSessionTicket`，过期编辑器不再写后续状态。
- 新增 `RimeLockMainThreadGuardTest`，与 `RimeCompositionLockFallbackTest`、`EditorKeyGenerationTest` 定向共 9 项全部通过。修正 `EditorKeyGenerationTest` 对源码文本的 CRLF/LF 假设，保持断言行为不变。
- `./gradlew.bat assembleDebug --quiet` ✅；`git diff --check` ✅。未跑全量测试、未安装 APK、未做真机并发部署/FPS测量。
- 架构报告已将本项标记为主线程恢复锁等待已修复，并保留“其余全局锁队列延迟待真机量化”的限制。
- **P2-4 已完成**：`pushManifest` 返回 Boolean，清单拒绝/上传异常不再产出成功的增量结果；其失败传播为 `Result.failure`，`BackupManager.backupNow` 执行既有完整包回退。增量成功日志及 `BackupOutcome` 仅在清单成功后生成；manifest 临时文件使用 `finally` 清理。
- 新增 `IncrementalBackupManifestFailureTest`：修复前先红（主流程未检查 manifest 结果），修复后绿；连同 `IncrementalBackupTest`、`BackupNoSnapshotTest`、`BackupManagerTest`、`BackupRunLogTest` 共 72 项通过。`assembleDebug` ✅；`git diff --check` ✅。
- 保留 `IncrementalBackup.kt` 原有 `skippedCount` 与增量日志既有修改，未改 `BackupManager.kt` / `BackupRunLog.kt` 的既有差异。未做真实云端插件故障注入；fallback 完整包上传失败时由调用方返回失败。
- 架构报告已同步标注 P2-4 修复与验证范围。
- **P2-7 已完成**：确认并修复方案元数据刷新乱序返回、旧结果覆盖新方案状态的竞态。用同步代次门闩把代次校验和 `schemaName/currentSchemaId/schemas` 状态发布放进同一临界区；方案切换、部署/重载、初始化、编辑器恢复入口都失效旧读取并在新状态后重读。`SchemaRefreshGenerationTest` + `EditorKeyGenerationTest` 定向测试通过（包含逆序返回和发布/失效互斥）；`assembleDebug` ✅；`git diff --check` ✅；架构报告已同步。未做真机快速连续切换测试；XimeInputMethodService 的整体集中度仍是结构性风险，本项不做大规模拆分。
- **P2-8 已完成**：`BackupManager` 的 Android 整包恢复现按偏好文件名路由：只有 `kime_settings` 在 SharedPreferences commit 成功后，同步 `LongPressDirectCommitState.enabled` 并标记状态已初始化；插件独立偏好不污染键盘设置，commit 失败不先改运行态。新增测试覆盖应用设置恢复、插件隔离、失败提交保持旧态。`BackupRestorePartialTest` + `PressBubbleSettingContractTest` ✅；`assembleDebug` ✅；`git diff --check` ✅；架构报告已标明修复及真机边界。未做真机整包恢复验证。
- **P3-9 已完成**：`README.zh-CN.md` 插件市场简介不再称为 Lua 插件，且下载说明明确为 TypeScript / `.xipk` / QuickJS；与仓库 `AGENTS.md`、`tools/xime-plugin/README.md` 工具链一致。仅改文档文案；定向核对 README 两处描述一致。最终 `assembleDebug --quiet` 成功，`git diff --check` 无问题。


## 既有架构梳理交付
- 新增 `docs/architecture-overview.md`：涵盖模块边界、按键→Rime/JNI→候选动作→上屏、方案部署、用户词典同步与备份恢复、插件网络/能力、AI/语音、剪贴板、手写和权威数据源。
- 风险基线包括JNI构造签名耦合、Rime全局锁竞争、增量备份manifest成功语义、图片整图读内存、目录多副本一致性等；剪贴板尾部敏感值漏检已于本轮修复并回归验证。
- `TASK_MEMORY.md` 已同步记录项目定位、长期约束和本次验证结果。

## 验证及工作区状态
- 静态阅读/交叉核对完成；报告中主要源码链接与行为已逐项抽查。
- 后续优化中的多个定向测试组及 `assembleDebug --quiet` 已通过；全量测试、真机性能/网络故障注入/快速方案切换/整包恢复演练未执行。静态结论与每项测试范围以 `docs/architecture-overview.md` 对应条目为准。
- **代码复查追加发现及修复（本轮用户要求）**：静态复核发现停用方案基线被丢弃、插件配置输入过程授权中间域名、备份恢复后 Compose 设置未刷新、过期停用 schema ID 导致门禁与列表不一致，以及普通词库刷新运行中可能丢弃部署 force 刷新。已分别改为保留现存停用方案基线、仅显式保存时授权、恢复/ON_RESUME 重载周期和方案设置并清理失效 ID、将 force 请求排队补跑；新增对应回归用例。app 定向测试（Rime scheme baseline、plugin form contract、backup settings selection/restore contract、force refresh gate、schema refresh、backup restore partial 共 6 类）✅。`:plugin-core:test --tests` 不支持该选项；改为模块全测后在 `buildPluginJs` 阶段被环境阻断（本机缺少 `xipm`/Rust CLI），插件核心测试未执行。最终 `assembleDebug --quiet` ✅（exit code 0），`git diff --check` ✅。
- 写作前工作区已有多项未提交修改、子模块改动、APK 和测试文件。本轮未清理、覆盖或提交这些既有改动。

## 全软件全面检查（用户要求「再全面检查一遍整个软件」）
- 范围：全工作区业务源码（app 约 400 Kotlin、290 测试；plugin-core 约 50 源码/52 测试），按 IME 核心、Rime/方案、备份同步、插件、AI/语音、剪贴板/联想/计算器/手写、设置 UI、构建配置分模块审查；复核历史审计 M1-M4/L1-L2 确认均已修复；L3 为 P3 死代码清理建议（`ModelManager.initialize`）当前仍存在但无调用点，不影响功能。
- 修复 3 项确认缺陷：①P1 剪贴板 `upsertAndTrim` 命中旧普通文本行判敏感时不升级类型 → 备份仍导出明文，改为就地升级（只升不降、不碰 OTP）；②P2 计算器链式算式回删运算符后 `isActive()` 误判失活、候选消失，改为从 `rawInput` 重建操作数状态；③全量单测中 `ImeKeyRouterTransformedResultTest:171` 硬编码 `\n` 与 CRLF 源码不符导致失败，改为读取时规范化换行。
- 记录未修建议 1 项：P2 联想 `OnnxAssociationEngine.initialize` 忽略 `awaitPendingUnload` 超时结果仍继续加载，旧卸载晚到可能卸掉新模型；修复需引入 generation/句柄或严格串行生命周期到公共 `ModelRuntime`，改动面大且触发概率低，本轮按最小修改原则不修。
- 验证：修复前全量 2612 项仅 1 失败（CRLF 断言）；修复后 app 全量单测 exit 0，含新增计算器/剪贴板回归用例。子代理审查因并发上限与唤醒限制部分失败，已用交叉只读复核与定向模块审查补位。真机、网络故障注入、plugin-core 测试（缺 `xipm`/Rust CLI）仍未验证。
- **子代理补充发现（两名，均在报告后返回）**：AI/语音 6 项（ASR 迟到 partial 串会话、后端切换不生效、加密异常删凭据、WAV 异常头未修正、取消不取消 OkHttp、Binder onBindingDied 未解绑）；插件/备份 9 项（回调无超时+无界队列、批量加载不复查禁用/已加载、空闲回收后 ASR 插件不补加载、旧 WS 回调串会话、启停注册表写盘失败仍成功、通用设置动作异常误报成功、候选变换熔断后不复位、大图片可传不可下、CLI 自定义 entry 名导致包不可安装）。均为 confirmed 静态结论，未做运行/真机复现。
- 追加修复 1 项（数据丢失，最高价值）：`SecretVault.saveSecretsFromSettings` 加密失败经 `putEntries(null)` 退化成删除密钥，调用方又剥离明文 → 重启凭据永久丢失。改为区分「用户清空」与「加密失败」，失败时保留原密文并记日志；providerVault 分支同样处理。新增 `SecretVaultEncryptionFailureTest`（失败保留原密文 / 用户清空仍删除）。其余 14 项为 P1/P2 但需更大改动面或运行验证，按最小修改与「检查为主」原则记录为建议，不在本轮修复。

## 按用户要求逐项落实剩余建议（持续进行）
- 全面审查建议清单实际为 15 项未修复：AI/语音 5、插件 9、联想 1。当前总目标是逐项修复并验证，每次只做一个功能点；此前全量测试失败和本地无 xipm 限制需以当前运行结果复核。
- 第 1 项已完成：新增单线程容量 64 的回调调度器，回调在独立线程经 `runGuarded` 限时求值，排队时间纳入 `callbackTimeoutMs`；超时/过载丢弃且日志 5 秒限频。关闭时停止接收、排空或取消回调任务，再关闭引擎。
- 新增 `JsScriptRuntimeCallbackTest` 2 项；与 `JsScriptRuntimeTest` 8 项、`JsScriptRuntimeCloseTest` 2 项、`JsScriptRuntimeEventTest` 5 项合计 **17/17 通过**。复核 `git diff --check` ✅。测试通过 `-x :plugin-core:buildPluginJs` 跳过插件/fixture 编译，因环境无 xipm/cargo 且 fixture 不存在；仅验证这四个自包含 JVM 测试类，真机未验证。
- 第 2 项已完成：`loadEnabledPlugins()` 对候选插件复用既有 per-plugin Mutex，在锁内再次检查当前 registry `enabled` 与 `loadedPlugins`；已被禁用或已由并发路径加载的旧快照候选跳过，不计为加载失败，正常新候选仍走既有流程。近期历史确认 Mutex 正是此前修复重复 runtime 泄漏的防回归机制，本次继续复用。
- 新增 `PluginBatchLoadGateTest` 3 项，覆盖锁等待时 enabled→false、loaded→true、正常锁内加载；与第 1 项的四类运行时测试合并共 **20/20 通过**（plugin-core `testDebugUnitTest`，`-x :plugin-core:buildPluginJs`）；`git diff --check` ✅。测试环境仍无 xipm/cargo/fixture，故非自包含 fixture 测试未执行；无真机验证。
- **第 3 项（ASR 空闲回收后首次识别失效）实现已接线，待测试**：调用链核对确认 `VoiceRecognitionHandler.resolveProviderName()` / 插件设置使用 `getEnabledAsrPlugins()`；该函数现按启用 ASR id 获取实例，实例缺失时触发已有异步补载。识别真正预加载在后台 `SpeechRecognitionManager.createOnlineAsrBackend()`：先按 enabled id + `ActivePluginSelection` 解析所选，再 `runBlocking { PluginManager.ensurePluginLoaded(id) }`，最后取实例建 backend，避免只触发异步补载而让本次识别失败。lifecycle `ensurePluginLoaded` 复用 per-plugin Mutex，先检查已加载实例，再核对 registry enabled；缺失时调用 `launchSinglePlugin`，成功登记回收计时；app PluginManager wrapper 同步刷新 flows。
- 第 3 项新增 `PluginRuntimeHardeningTest` 的 ASR source-contract：检查 enabled ASR id 来源、展示查询的异步补载、后台 preload 按顺序 `ensurePluginLoaded`→取实例，以及生命周期同锁/启用校验和 PluginManager wrapper。
- **第 3 项已完成（ASR 插件空闲回收后首次识别失效）**：`PluginLifecycleManager.ensurePluginLoaded` 复用 per-plugin Mutex，只有 registry 启用时才加载缺失实例，避免重复运行时并更新 idle 回收计时；`PluginManager` 暴露包装方法并更新 flows；`ExtensionManager` 按 ASR id 查实例并触发提示式异步补载；`SpeechRecognitionManager.createOnlineAsrBackend` 在后台 preload 中先 await ensure-load 后取实例，保障当前识别不被异步补载延迟。复核发现 ASR 选择器原先只写 prefs、不写权威 registry，显式选中已禁用供应商后仍会被 ensure-load 拒绝；现选择时先 `PluginManager.setPluginEnabled(provider.id, true)`，成功后再写 prefs/launch。
- 测试：新增 `PluginRuntimeHardeningTest` ASR 源码契约，检查启用 ID 来源、展示缺实例补载、ensure-before-get、同锁和 enabled 校验、选择器 registry enable 顺序；并修正同类既有回调断言由陈旧 `executor.execute` 改为实际 `callbackExecutor.execute`。最终 `PluginRuntimeHardeningTest` ✅（app 定向 exit 0）；`:plugin-core:testDebugUnitTest` 中 `PluginBatchLoadGateTest` + `JsScriptRuntimeCallbackTest`/`JsScriptRuntimeTest`/`JsScriptRuntimeCloseTest`/`JsScriptRuntimeEventTest` ✅（exit 0，跳过 `buildPluginJs`）；`assembleDebug --quiet` ✅；`git diff --check` ✅。未做真机空闲回收后语音识别演练。Compose skill 文件在工作区缺失，尝试读取未找到；本次仅追加一条 IO 选择器 registry 启用语句，无 UI 布局/主题变更。
- 第 4 项（AI pipeline 取消不取消 OkHttp 请求）已完成调查，修复与验证进行中。相关历史 `git log -n 20` 最近记录含 3.4.57「ASR取消」修复；该修复覆盖 WS ASR，但当前源码显示 `StreamingAsrSession.cancel()` 会 `webSocket.cancel()`，在线插件语音 cancel 却未调用 backend.cancel（属于不同支线，先不混入本项）。本项确认的阻塞点在 `VoiceController.cancelRecordingOrProcessing()` 取消 `activePipelineJob`，而 `AiPipelineEngine.processVoiceAudio` 内部调用同步 OkHttp `Call.execute()`（OPENAI_HTTP STT、OpenAI/Gemini LLM/多模态路径）；协程取消不会主动调用这些 Call.cancel，因此网络仍持续到响应/超时。`XimeBubbleService.cancelBubbleAction()` 也取消 pipelineJob 并需同步网络请求取消。
- 实施方案：新增按 pipeline 实例隔离的 `AiRequestCancellation`，追踪活动 OkHttp Calls；`processVoiceAudio` 与 `runTextTransform` 均注入 coroutine ThreadLocal context element，使同步/嵌套函数从当前 voice pipeline 注册 Call；cancel token 时取消在途 Call。IME `VoiceController` 与 Bubble 已接入每次 pipeline 专属 token，所有 active job replacement/取消及 Bubble 服务销毁路径先 cancel token 再 cancel Job；engine 调用通过 finally 清除活动引用。添加 token 并发单测及接线契约测试，避免共享全局取消误伤并行任务。`AiRequestCancellationTest` 3 项当前源码定向测试 ✅（exit 0）；`assembleDebug --quiet` ✅（exit 0）；`git diff --check` ✅（exit 0）。未做真机慢网取消/立即重开验证；项目最终全量 app 测试尚未运行。后续逐项目标保持 active，接下来优先审查“上一会话迟到 ASR partial 进入新会话”的调用链与近期修复历史。
- **第 5 项（ASR 迟到 partial 串会话）已修复**：`SpeechRecognitionManager.handlePartialResult` 现沿用 `activeSession`/`audioFlowing`/`suppressResults` 入口门控，并捕获会话号；Handler 异步执行前再次核对 `activeSession`，取消或切换期间排队的旧 partial 会丢弃，不会进入 `VoiceRecognitionHandler` 的 composing 文本。新增 `SpeechSessionOwnershipTest` 3 项覆盖当前会话投递、取消后丢弃、排队期间切会话丢弃。定向测试 `:app:testDebugUnitTest --tests com.kingzcheung.xime.speech.SpeechSessionOwnershipTest --quiet` ✅（仅 Java sharing warning，无失败）。未做真机在线 ASR 迟到 partial 演练；下一项从剩余 AI/语音建议开始。


