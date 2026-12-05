# Xime 代码梳理长期记忆

## 工作范围与约束
- 工作区：`D:\AIWork\Xime-upstream-20261204`。
- 已完成架构报告与前轮9项优化；当前为随后授权的剩余15项缺陷逐项修复、单项验证再继续，最终全量 app 单测/可运行插件测试/assembleDebug/diff 检查，不提交。
- 2026-12-05接续：第6项后端选择AsrBackendSelection/SpeechRecognitionManager、第7项AsrInferenceClient binding death定向复核通过。第8项WavAudioRecorder补齐patchWavHeader及正常/短录音、异常、取消收尾；WavFinalizationTest5项验证头/PCM/关闭，与ai.audio.*、后端选择/绑定失效/会话归属同跑exit0，diff check通过。前8项勿重开，后续见第9/10项。未做真机。
- PROGRESS.md/DECISIONS.md不存在，保留全部既有源码/测试/APK/librime子模块。JAVA_HOME供Gradle。CLI环境已恢复：进程PATH追加USERPROFILE/.cargo/bin和C:/msys64/mingw64/bin后，cargo build --locked --offline --manifest-path tools/xime-plugin/Cargo.toml成功（cli-environment job pwsh-11c67fb042514c40，exit0，3m33s）。tools/xime-plugin/target/debug/xipm.exe（0.2.0）绝对路径可直接执行；已编译15插件+test-fixture共16套build/plugin-js，入口/manifest/资源哈希核验通过。未改源码/Cargo配置/全局PATH，无该代理遗留job。不能再称缺Rust/xipm；Gradle执行buildPluginJs时进程PATH追加CLI目录即可。
- 第9项已完成并复核：WS socket归属/原子监听器、SSE正文读取后取消复核、JS实际引擎锁后代次检查、SSE自然终态token保留至排空（含终态队列拒绝）；原64队列/超时保留。最终35核心+14app=49/49通过，无失败/跳过；旧JsSseHostTest修异步等待/独立错误会话，均已复核。stream-fix已交回无job。
- 第10项已完成，四源文件与三新增测试均复核：Registry先写快照再发布；Manager失败false/成功后卸载并保留ensurePluginLoaded；VM成功后prefs/runtime、失败errorMsg；CrashActivity等待成功再重启、失败留页反馈。新增Registry6+Manager5+app接线3=14/14通过；扩展core37（35通过2既有符号链接跳过）、app32（30通过2同类跳过），0失败；diff check通过。三个job已收取/Gradle释放，未做真机UI。PowerShell -P参数须整体加引号，采用--no-daemon --max-workers=2 '-Pkotlin.compiler.execution.strategy=in-process'。
- 第11项已完成：JsPluginAdapter.onAction使用callAsyncResult区分失败与成功null，失败返回“操作执行失败”，保留原消息。新增ActionResult8例；pwsh-92863daaec6a4f23已收取exit0（1m2s），ActionResult8+WebdavClipboardSync21+WebdavBackupList4+Runtime8=41/41通过，无失败/跳过；diff check通过。首轮测试构造器错误已修正为命名参数。第11项已释放构建资源，后续状态见下；前1~12项均不重开。
- 第13项clipboard-fix已获实施授权且确认12交接条件满足，正在独占本项/Gradle/cargo/xipm。方案：附件GET download/blob+dataBlobId、adapter同owner/实际20MiB有界读/finally释放、旧data兼容、生命周期同BlobStore注入；补CLI engine_js download/releaseBlob及Kotlin mocks。onPullError可选通知清ETag闭环物化失败重试；释放/通知异常独立捕获；普通request8MiB/退避/签名/上传顺序保护，不改公共release桥/backup业务。最终Gradle可设进程XIPM指向target/debug/xipm.exe。entry-fix仅只读预查14，model-fix只读15。
- 第12项已完成：主代理审完整diff/408行测试，WeakReference runtime+pluginId、小状态锁、JS锁外、迟到outcome复核，保留免复制/touch/映射。39新增先红27失败→39绿；扩展16 suites/173=162通过11既有Windows JNI跳过0失败，根代理UTF8严格统计确认（未带-Encoding UTF8首轮错误数字无效）。assembleDebug --quiet exit0，diff check0；candidate-fix六job均收取，--stop/--status无daemon，已通知clipboard-fix。13条件已满足且代理确认开始独占实施/Gradle/cargo/xipm；13通过根审查后14→15。entry-fix/model-fix仍只读。13可选onPullError清ETag；14全部entry消费者/Rust实包；15防失效至releaser间新load抢先的释放屏障。最终全量app/core/assemble/diff待做，根无job。
- `.skills/compose-expert/` 当前仍缺失（本轮glob再次确认）；如后续无需UI布局变动，优先修适配层语义，勿因缺失指南阻止已授权逻辑修复。
- 第15项最终只读结论：Onnx.initialize必须尊重awaitPendingUnload=false并直接放弃本次（已有PredictionManager重试）；仅此不保证并发。局部需短锁原子发布pending卸载任务/摘client/失效初始化身份，并串行实际load/unload，等待/Binder在短锁外以免阻塞主线程。ModelRuntime.State需内部revision，在失效与load最终提交间同锁核对，防loader成功返回覆盖markUnloaded；generation不能替代卸载栅栏。定向测试应覆盖卸载超时不建新client且不取消旧job、release发布窗口、load期间release、重复release、ModelRuntime loader在markLoaded后被unload/trim再返回true不可回写、release快速返回。现有PendingUnloadWaitTest/AssociationManagerReleaseTest/context契约须保留。model-fix只读方案已收取，仍待14验证后授权：Onnx短锁epoch/client/lazy卸载job原子发布，操作Mutex外等待旧卸载，旧client回调/predict恢复校验归属；Runtime增加CompletableDeferred释放门闩防失效发布→releaser间新load抢先，releaser锁外且不后写旧态，保留loader markLoaded后并发引用。根代理已读AssociationManager182行，确认isLoaded条件卸载及cache初始化后晚发布同属此项，届时允许最小纳入第三源文件与确定性回归；仍未修改。仅predictive_text注册Runtime，ASR/手写各自生命周期不改。保留历史9abc0076预热取消及63717665后台卸载/context修复。
- 第14项entry-fix只读方案已收取，未授权：build.rs/main.rs/test_engine.rs/manifest.rs+pack测试；完整entry输出/消费，test bundle独立目录；ASCII1..128/不含..对齐host且不强制.js，删除旧产物前拒绝保留名冲突，不放宽目录替换/符号链接保护。真实自定义/无扩展名/test.js/default的build/check/test/smoke/pack/Rust回归；实施时先读并保留13的engine_js.rs mock改动。
- 回复中文。每个功能点端到端验证后再继续；禁止 `./gradlew clean`；禁止自行提交。
- 当前工作树已有多处未提交改动及未跟踪 APK/测试等文件；保留既有工作，不重置或清理。早期仅文档的范围已被后续逐项修复授权替代，允许当前缺陷所需的最小业务修改和回归测试。
- `.dsh-handoff/9899faab257dc93ba1432291.md` 记录任务历史背景；本任务不得重做先前已完成的 librime 移植验证。

## 最新状态（优先于上方过程记录）
- 第13项已完成且根审查通过：两TS/adapter/contract/lifecycle/mock/SDK生产diff、BlobTest、真实bundle测试/TS测试diff及8MiB普通HTTP/工厂接线测试。core77/77、app104/104，0fail/error/skip；两目标TS54（WebDAV12/S342），全仓5份TS74/74，另10插件只构建并跳过用例，未跑加载冒烟。六job均收取、无daemon；旧SSE断言已定点修复并复跑通过，无SSE业务变动。未做真机/真实云端故障。
- 第14项已完成且根审最终五Rust文件diff：精确entry/.xipm-test/保留名预检与'.'目录定位；原安全分支保留，13 mock/SDK哈希未变。Rust37/37默认并行、定向6+1、locked offline build通过；CLI35次30成功+5预期拒绝，四类入口8用例/4smoke/四ZIP/36源码哈希一致；仓库15插件build/check/pack通过，74TS+10smoke，15ZIP无测试产物。新增var文本断言误判已改独立QuickJS eval，NativeState只有单一测试顺序使用。全部job收取无cargo。设备dev/install/Unix专用未验证。前1~14勿重开。
- 第15项完成/根审通过，四生产文件（含注释）+两新测试27条/767行；最后增加Onnx操作锁前身份复查、Manager expectedEpoch防旧context重启、Runtime取消归还自身引用保留其他用户、测试helper真实IO超时。最终pwsh-2f4586c60f814a4a exit0，根UTF8核对12 suites/74项全过0skip；四轮job均收，根stop/status无daemon，diff check0。前三轮失败及修正见HANDOFF，非隐藏失败。finally新代窗口生产不可达（Manager双入口共mutex），未扩token API。前1~15勿重开。
- 最终全量首轮pwsh-dce3abc2272c43b5已收exit1：app2716/1失败33skip，core388/3失败2skip。4失败均旧测试假设：VoiceController dispose现helper取消网络+Job（改委托/内部检查），qwen增量后缺异步await，Tencent/Volc final关闭后继续旧listener error被generation正确丢弃（改error/stop独立新会话/等关闭与INIT）。根已读生产证据和测试diff，未改生产，diff check0。
- 最终全量测试重跑BUILD SUCCESSFUL/2m3s（pwsh-33f9b35602144138）；根UTF8解析app300 suites/2716=2683通过33跳过，core64 suites/388=386通过2跳过，0失败/错误。跳过原因已核实：app19项Windows无rime_jni、14项无符号链接权限，core2项无符号链接权限；共35项不算通过。diff check通过，已读status/stat，既有改动及librime子模块保留。
- 最终job pwsh-33f9b35602144138已收取completed/exit0：全量测试成功后顺序assembleDebug --quiet成功。最终diff check exit0，stop/status确认无运行Gradle daemon。授权的15项缺陷、逐项回归及最终全量验证/构建已完成，不重开；未提交、未安装APK、未清理既有文件/子模块。最终状态优先于上方历史过程记录。
- 尚未验证：设备/FPS、真实云端、dev/install、Unix专用分支以及35项环境跳过。上线前建议在支持native/符号链接环境补测，并真机验证语音取消重连、图片同步、联想卸载重载及候选帧率。
- 重新梳理并打包（2026-12-05）：变更评审复核全部生产改动（app 模型/ASR/语音取消/WAV/剪贴板、plugin-core 回调/WS/SSE/启停/Blob、两剪贴板TS、Rust CLI），无功能丢失或新增P0/P1；diff check干净。`xipm pack` 产出15个 xipk 至 build/plugin-release/（结构校验完整）；`assembleDebug --quiet` exit0，packageDebug/assembleDebug UP-TO-DATE，APK Xime-3.4.70-arm64-v8a.apk（1276条目、内嵌插件资源）反映当前源码。未提交、未安装。
- 全软件梳理优化（2026-12-06，用户要求「重新梳理优化一遍整个软件就打包」）：4个只读子代理覆盖 app AI/语音/模型、输入/候选/Rime、剪贴板/同步备份、plugin-core/插件/CLI，确认约50项（2 P1、20 P2、28 P3）。用户选定**只修 P1+P2 高价值项，P3 仅记录**。
  - P1 两项已修：`switchSchema` 与 `toggleSchemaSwitch` 的持锁 JNI 与 UI 写入全部移出主线程（投递 keyRouter 队列；UI 用 withContext(Main)）。新增 `MainThreadRimeLockContractTest`。
  - P2 已修：emoji_cache 副本改 SHA-256 内容寻址 + 启动清理保护；恢复时 settings/plugin_configs 计入内存预算；远端增量清单 4MiB/2万条上限；图片入库异常回滚去重；新增 @Volatile；取消异常不删已下载包；方案迁移用 sameContent 逐字节判等；CLI 拒绝 json5 单引号/无引号键；SDK 版本 3.1.0 对齐；SSE mock 会话 id 修正；init 名称校验；awaitInitialization 10s 超时；recentKeys 256 上限；getOptions/getIcon 短超时不中毒；部署轮询捕获中断；资产覆盖改内容比对。
  - 验证：剪贴板135/135、设置+剪贴板1089项0失败、Rust 38/38、plugin-core 386/386（2项既有符号链接跳过）。全量 app/core + assembleDebug 已启动（job pwsh-551f1c423c5c442a）。
  - P3 共28项记录未修（死代码、非事务写入、固定临时名、冗余封装等），详见 HANDOFF.md。
- 审查代理补充批次（2026-12-06，两批）：
  - **AI/语音批次**：补修 2 项 P1（取消语义）——`AiRequestCancellation` 抛裸 IOException 导致取消被当失败、`AiPipelineEngine` 5 处 catch(Exception) 吞掉 CancellationException；新增 `RequestCancelledException` 与 `isCancelled`，VoiceController 7 处取消判定同时识别两种形态。另修 3 项 P2：`runJevCopilot` 接入 requestCancellation（JEV 链路此前绕过取消）、`dispose()` 补 `evictLiveStreamingPrewarm()`、`ownsBackend()` 增加 `!released` 校验。核实不成立 3 项（AssociationManager mutex 全程持锁、ModelRuntime.load 串行、liveSession 已 cancel）。
  - **输入/Rime 批次**：补修 1 项 P1（`T9InputController.processDelete` 缺 `wasLastResultStale()` 守卫，锁竞争时会用空快照清空左栏/候选栏）、3 项 P2（`PredictionManager` 字段 @Volatile + requestEpoch 改 AtomicLong；工具面板回车生成移入 post 保证先插入后生成）。
  - **最终验证（job pwsh-588bdd8f7e6444f0，exit0，2m3s）**：app 302 suites/**2725 项 = 2692 通过、0 失败、33 跳过**；plugin-core 64 suites/388 项 = 386 通过、0 失败、2 跳过；Rust 38/38；插件 74/74 + 冒烟通过。diff check 0，无 Gradle daemon。
  - **最终产物**：15 个 xipk（结构校验 0 无效）+ APK `Xime-3.4.70-arm64-v8a.apk`（141,744,258 字节，2026-12-06 02:23:44）。未提交、未安装。
  - 仍属 P3 未修（新增记录）：`ImeSchemaController.deploySchema/downloadSchema/deploy` 无调用点、`CalculatorEngine.calculate`/`RimeEngine.getComposition` 仅测试用、`keyJobs` 销毁未 close、`ImeTextCommit` 主线程拷图、`CalculatorEngine` 跨线程无同步、T9 与按键 dispatcher 不同源、`switchSchema` 异常偏好未回滚。
  - 未验证：真机 ANR/FPS、真实云端同步、Unicode 符号链接平台、设备 dev/install。
- 第三批（AI/语音审查代理补交 23 条，2026-12-06）：
  - **P1 两项**：`SpeechRecognitionManager.startPreStart` 的 `startRecording()` 无异常防护（失败会永久占住麦克风闸门/AudioRecord）→ 加 try/catch + recordingState 校验 + 失败释放；`VolcengineSaucAsrClient.finishAndAwaitFinal` 的 `catch(Throwable)` 吞取消并把残句当成功 → 先 catch 取消再重抛。
  - **P2 六项**：预检共享 `warmHttpClient`（原每次新建 OkHttpClient 泄漏）、Gemini 回退重抛取消、`ModelIndexLoader` 用 `use{}` 关 Response、`InferenceService` 奇数长度越界校验、`AacAudioCompressor` 加整体 deadline、`PluginAsrBackendAdapter.release` 清回调；另补 `SecretVault` 加解密失败日志、`VoiceController.transcribeLocally` 日志与取消重抛。
  - **P3 顺带防崩溃**：`AsrNative` 抛 `ExceptionInInitializerError` → 吞 `UnsatisfiedLinkError` + `available/loadError`；`VoiceRecognitionHandler.handleSpectrumUpdate` 长度假设 → 不匹配时直接下发。
  - 核实不改：`OfflineAsrBackend.release` 不解绑是刻意设计（保持绑定与模型常驻，由 `AsrSupport.releaseModel` 统一释放）。
  - **最终验证（job pwsh-a835d18167b24666，exit0，1m44s）**：app 302 suites/**2728 项 = 2695 通过、0 失败、33 跳过**；plugin-core 386 通过/2 跳过；AI+语音定向 108/108；diff check 0，无 daemon。
  - **最终产物**：15 xipk（0 无效）+ APK `Xime-3.4.70-arm64-v8a.apk`（141,744,258 字节，2026-12-06 02:43:36）。未提交、未安装。
- 版本 3.4.71 发布 + 安装引导缺陷修复（2026-12-06）：
  - 版本号用 `tools/bump-version.ps1` 同步为 3.4.71 / versionCode 20261415（build.gradle.kts + pack_release.sh 一致）；构建并 `adb install -r` 成功到设备 6b4514dc（24117RK2CC / Android 17）。
  - **缺陷**：引导页选方案部署后返回点「下一步」仍提示未部署。**根因**：`computeDeploymentHash` 的 `.yaml` 通配把 `user.yaml` 计入哈希，而 librime 部署后持续改写它（last_build_time/schema_access_time，真机时间戳持续更新）→ 存储哈希后立即漂移 → `isDeploymentComplete` 恒 false。**修复**：新增 `USER_YAML_FILE` 并在过滤链排除（与 word_freq/auto_word 同口径）。
  - 曾尝试「产物完整即视为已部署」的放宽，因 `XimeInputMethodService:1200` 复用该判据决定是否部署、放宽会导致配置改动永不生效，**已回退**为精确修复。
  - 回归：新增 `DeploymentHashStabilityTest` 3 项；app 303 suites/2731 项 = 2698 通过 0 失败 33 跳过；rime 42/42。
  - 真机端到端：hash 由 53f0a0f7… 重算为 990be2af…，再触发重启与 user.yaml 改写后**保持不变**，判定稳定。
- 覆盖安装导致云配置账号密码丢失（2026-12-06，用户反馈）：根因是插件凭据用 Android Keystore 主密钥（别名 `xime_plugin_config`）加密，密钥绑定本机签名身份、**不随备份迁移**。覆盖安装触发备份恢复，把原设备密文写回本机 → 解密失败（AEADBadTagException）→ 配置显示为空。修复：`BackupManager.pluginConfigDecryptable()` 在恢复插件配置前逐项校验可解性，不可解整份跳过并报告 `RestoreFailure.PLUGIN_CONFIG`，不再静默写坏密文；备份侧注释同步修正。回归新增 `PluginConfigRestorePortabilityTest` 3 项，settings 模块 961 项 954 通过 0 失败。修复版已安装到设备 6b4514dc。

## 第13项证据与边界
- 根代理已UTF8严格解析当前XML：app13 suites/104、core11 suites/77，全部0失败/错误/跳过。两插件TS54、全仓五份测试74，另十个无测试插件仅构建未冒烟。六job全部已收取；最终app复跑pwsh-1dfc41ac2b364b3f含修正的SSE委托断言。
- 最终ClipboardProfile仍持有最多20MiB ByteArray；本项消除普通request限制及JS整图拷贝，保留公共release桥异常语义及backup业务。并发onPullError至多多一次拉取，不会永久跳过。未做真机/真实云端联调。下一步14后15，再全量app/core/assemble/diff；根预读15基线测试，未编辑15。

## 项目结构（已由源码核实）
- 根 Gradle 模块：`:app`、`:plugin-core`（`settings.gradle.kts`）。
- app：Android 输入法服务、Jetpack Compose UI、Rime Kotlin/JNI 封装、业务模块（设置/同步备份/插件/AI/ASR/剪贴板/手写等）。Native 以 app/src/main/jni 下 librime 子模块、JNI bridge、CMake 构建。
- plugin-core：JS/QuickJS runtime、插件能力接口与适配器、加载/安装/生命周期/安全及错误日志；实际插件 TypeScript 在 `plugins/`，Rust CLI 在 `tools/xime-plugin/`。

## 核心源码位置与结论
- 生命周期：`app/src/main/java/com/kingzcheung/xime/XimeApplication.kt` 初始化插件、用户配置目录、自动备份与异步 Rime 预热；`MainActivity.kt` 承担设置/权限入口。
- 输入核心：`service/XimeInputMethodService.kt` 管理 IME 生命周期与状态；`service/ImeKeyRouter.kt` 输入分发和后台按键队列；`service/CandidateState.kt` 候选/联想/剪贴板/动作索引状态；`rime/RimeEngine.kt` 单例加全局锁封装 JNI。
- 候选路径：按键进入 Rime JNI 快照，候选变换插件以候选文本与 `CandidateAction` 平行映射显示项与提交动作，随后由 UI event channel 更新 Compose。`RimeProcessResult` 构造签名与 native JNI 硬编码耦合，增字段必须两端同步。
- 方案/数据：`settings/RimeUserFileSync.kt` 私有 rime 与外部可见镜像的三向同步；`settings/SchemaLayout.kt` 方案依赖闭包及文件夹归档/顶层投影；`SyncManager.kt` 处理 userdb 快照；`RimeExportManager.kt` + `BackupManager.kt` 完整归档/恢复，`IncrementalBackup.kt` 文件哈希增量路径。
- 本次架构报告：`docs/architecture-overview.md`。报告将源码直接确认的边界与需专项验证的风险分开；历史静态审计不自动视为当前缺陷。

## 已验证状态
- 本轮只读分析与报告撰写；已交付 `docs/architecture-overview.md`，涵盖模块边界、输入/候选/上屏、方案部署、同步备份、插件、AI/语音/手写/剪贴板和风险分级。
- 主要结论经相关入口源码交叉核对；原始基线包括剪贴板敏感扫描不完整、增量备份 manifest 失败语义不准确、图片同步无界整图读取；前两项已于后续优化中修复/加固，图片同步本轮改为有界读取及重复 hash 短路。
- 未运行单元测试、`assembleDebug` 或真机测试：本任务只新增文档，不改变业务逻辑；报告已声明验证边界。
- 当前工作树开始时已有多项他项未提交修改；本任务未回滚、不提交。新增的 `HANDOFF.md`、`TASK_MEMORY.md` 与架构报告应保留。

## 优化完成情况
P1-1 已完成：剪贴板敏感识别扫描完整 100,000 字符上限，超限/异常 fail-closed，入库和扫描共享同一上限；回归先红后绿，敏感扫描/同步/备份5类测试共41项通过。
P1-2 已完成：现有 `RimeProcessResultJniSignatureTest` 改为直接读取当前 `rime_jni.cc` 并与 Kotlin 反射 descriptor 对账，覆盖 `RimeCandidate`、`RimeProcessResult`、`RimeComposition`；定向测试3/3通过，未改 native 业务代码。
P1-3 已完成：`XimeInputMethodService.restoreSchemaOnStartInput` 改为 `postEditorRimeJobWithSession`，方案查询与可能等待 `rimeLock` 的页大小设置/方案切换/选项恢复全在 key 串行后台队列；UI 回到 Main；每个阻塞点后用 `EditorSessionTicket` 检查新旧编辑器，避免旧任务继续改偏好或 UI。`RimeLockMainThreadGuardTest` 2项、`RimeCompositionLockFallbackTest` 4项、`EditorKeyGenerationTest` 3项共9/9通过；为跨Windows修正 `EditorKeyGenerationTest` 对源码 CRLF/LF 的硬编码假设。`assembleDebug --quiet` 成功，`git diff --check` 干净。未做真机部署并发/帧率测试；其他Rime操作仍共享全局锁，队列延迟待实机量化。
P2-4 已完成：`IncrementalBackup.pushManifest` 返回 Boolean，失败为增量 `Result.failure`，触发 `BackupManager.backupNow` 既有完整归档回退；只有 manifest 成功后记录增量成功及 `BackupOutcome`；临时清单 finally 删除。新契约测试修复前先红，之后 `IncrementalBackupManifestFailureTest` + `IncrementalBackupTest` + `BackupNoSnapshotTest` + `BackupManagerTest` + `BackupRunLogTest` 共72/72通过；`assembleDebug` 与 `git diff --check` 通过。未做真实云端失败注入。保留文件既有 `skippedCount`/日志改动，不改有既存差异的 BackupManager.kt、BackupRunLog.kt。
P2-7 已完成：修复方案元数据 IO 刷新可能乱序发布、旧结果覆盖新状态的竞态。使用 `SchemaRefreshGeneration` 同步门闩，在一个临界区完成代次检查与 `schemaName/currentSchemaId/schemas` UI 更新；方案切换、部署、初始化与编辑器恢复入口均使旧读取失效并重读。`SchemaRefreshGenerationTest` 与 `EditorKeyGenerationTest` 定向通过，前者覆盖逆序返回、直接失效和发布/失效互斥；`assembleDebug`、`git diff --check` 通过；架构报告已说明修复与剩余集中度风险。未做真机快速切换验证。P2-8 已完成：`BackupManager` Android 整包恢复仅在 `kime_settings` SharedPreferences commit 成功后同步 `LongPressDirectCommitState.enabled` 并标记 initialized，插件偏好不触碰此镜像；提交失败时运行态不变。`BackupRestorePartialTest` + `PressBubbleSettingContractTest` 通过，包含设置恢复即时生效、插件配置隔离、失败提交回滚态；`assembleDebug` 与 `git diff --check` 通过。架构报告已更新；未做真机整包恢复演练。P3-9 已完成：`README.zh-CN.md` 插件市场简介删除过时的“Lua 插件”说法，下载说明准确描述 TypeScript → `.xipk` → QuickJS，与根 `AGENTS.md` 及 `tools/xime-plugin/README.md` 一致；架构报告已标记修复。仅文案变更；最终 `assembleDebug --quiet` 与 `git diff --check` 均通过。

## 全软件全面检查（用户要求，2026-12-05 追加）
- 全工作区分模块只读审查 + 子代理补位；历史审计 M1-M4/L1-L2 全部确认已修复；L3 为 P3 死代码建议（ModelManager.initialize）仍存在但无调用点，不影响功能。
- 修复 3 项：①P1 剪贴板 `upsertAndTrim` 命中旧普通文本行判敏感时不升级类型导致备份明文外泄 → 就地升级（只升不降、不碰 OTP，`ClipboardDao.kt`）；②P2 计算器链式算式回删运算符后 `isActive()` 误判失活、候选消失 → `handleDelete` 从 `rawInput` 重建操作数状态（`CalculatorEngine.kt`）；③全量单测 `ImeKeyRouterTransformedResultTest:171` 硬编码 `\n` 与 CRLF 源码不符 → 读取时规范化换行。新增对应回归用例。
- 未修建议 1 项（P2）：`OnnxAssociationEngine.initialize` 忽略卸载超时仍继续加载，旧卸载晚到可能卸掉新模型；需公共 `ModelRuntime` generation/句柄机制，改动面大低概率，本轮不修。
- 验证：修复前全量 2612 项仅 1 失败（该 CRLF 断言）；修复后 app 全量单测 exit 0。plugin-core 测试仍因缺 `xipm`/Rust CLI 未执行；无真机验证。工作区既有未提交文件保持原样。
- 子代理补充 15 项 confirmed 静态发现（AI/语音 6、插件/备份 9），均为 P1/P2，未做运行复现。本轮仅追加修复其中数据丢失项：`SecretVault.saveSecretsFromSettings` 加密失败经 putEntries(null) 删密钥 → 改为保留原密文（区分用户清空），新增 `SecretVaultEncryptionFailureTest`。其余 14 项记录为待排期建议：回调 watchdog/有界队列、批量加载加生命周期复查、ASR 插件空闲回收后补加载、WS/SSE 回调 generation 校验、注册表写盘失败回滚、通用动作失败不误报成功、候选变换熔断按插件身份复位、图片上传下载上限一致、CLI entry 名契约。

## 新的逐项修复目标（用户随后明确要求优化所有未修建议）
- 完整清单为 15 项（AI/语音 5、插件 9、联想 1），需要每项最小修复、添加回归测试、验证后再做下一项；最终 app 全量测试、可用 plugin-core 测试、assembleDebug、diff 检查与中文汇报。
- 工作区基线（本轮 `git status --short`）：已有多处 app / plugin-core 网络策略文件修改、未跟踪测试与文档、多个 APK、librime 子模块修改；禁止清理、覆盖、提交。当前首项涉及 `plugin-core/.../JsScriptRuntime.kt` 与对应测试，两文件无已有未提交差异。
- 当前首项实现初版：独立单线程 ThreadPoolExecutor，ArrayBlockingQueue 容量 64；回调任务复用 `runGuarded(callbackTimeoutMs - 入队等待时长)` 执行 QuickJS，任务执行期超时由现有 running 判定后中断当前 evaluate，不中毒；网络线程只 enqueue，超时/过载丢弃并日志限频。close 标 closed 后 shutdown 回调调度器，awaitIdle 后排空或取消回调线程，再关闭 JS 引擎。新增 `JsScriptRuntimeCallbackTest` 覆盖 JS 回调死循环超时、后续调用正常及满载队列上限/投递延迟。
- 第 2 项（插件批量加载重复运行/禁用竞态）已读 `PluginLifecycleManager.kt`、`PluginManager.kt`、`ExtensionManager.kt`、设置 ViewModel，确认快照筛选后只锁内调用 `launchSinglePlugin`，未复查最新 enabled 或 loaded。目标 lifecycle 文件原先无未提交差异；其近期修复已在 3.11.45 加 per-plugin Mutex，必须复用同一锁避免回归。
- 已改批量候选处理：锁内经 `loadPluginFromBatchIfEligible` 检查 map 是否已加载、registry 最新 enabled 状态，只有 eligible 才调用 `launchSinglePlugin`；过期跳过不记为失败。新增门闩单测覆盖等待锁期间 enabled=false / loaded=true 均跳过，以及正常在锁中 load。
- 第 3 项（ASR idle reclaim 后识别失败）已完成：在生命周期统一 Mutex 下新增 `ensurePluginLoaded`，registry disabled 拒绝加载，缺实例时安全加载、更新回收计时；`PluginManager` wrapper 更新 flows；`ExtensionManager` 暴露 enabled ASR ids并由实例访问触发异步补载；`SpeechRecognitionManager.createOnlineAsrBackend` 后台 preload await ensure 再取实例。额外修正 ASR 设置选择器：显式选被禁用 provider 时先持久化 registry enabled（成功后才写偏好并加载），避免 registry/prefs 分裂导致新 ensure 仍拒绝。定向 app `PluginRuntimeHardeningTest` ✅；plugin-core `PluginBatchLoadGateTest` + JsScriptRuntime Callback/Runtime/Close/Event 共 5 类 ✅（通过 `testDebugUnitTest -x buildPluginJs`）；`assembleDebug --quiet` ✅；`git diff --check` ✅。未做真机 idle-reclaim 识别演练。回调契约测试同步改为实际专用 `callbackExecutor.execute`。Compose skill 参考文件在 checkout 中不存在，尝试读取未找到；本次仅 IO 单选回调加一条 registry enable，无布局/样式变化。
- 第 4 项调查（AI pipeline job cancel 不 cancel OkHttp）证据：`VoiceController.cancelRecordingOrProcessing()` 取消 `activePipelineJob`；`XimeBubbleService.cancelBubbleAction()` 取消 `pipelineJob`。二者都调用 suspend `AiPipelineEngine.processVoiceAudio`，其中 OpenAI HTTP STT、chat/LLM 和 Gemini 多模态同步执行 `httpClient.newCall(...).execute()`，没有持有 Call 或 cancellation handler，故用户取消只取消协程而网络请求仍持续。`StreamingAsrSession.cancel()` 已使用 OkHttp `WebSocket.cancel()`，不将该路径混作缺陷。改前查过相关文件最近20条历史，最近含 3.4.57 ASR cancellation 修复。
- 已创建 `AiRequestCancellation` 并在 `AiPipelineEngine.processVoiceAudio`、`runTextTransform` 设置 coroutine ThreadLocal context；STT/LLM/Gemini pipeline HTTP 入口均改用 `executeHttpCall`。新增 `AiRequestCancellationTest` 3 项，覆盖 token 请求归属隔离、取消后拒绝新请求，以及两类 engine context 和 UI 接线契约。`VoiceController` 中 1 个语音 pipeline + 4 个 activePipelineJob 文本转换、Bubble 均创建/传入独立 token；取消/替换任务或 Bubble 销毁先 cancel token 再 cancel Job，finally 清引用。当前定向测试 ✅、`assembleDebug --quiet` ✅、`git diff --check` ✅。未做真机慢网取消与立即重开验证；最终全量 app 测试仍待总目标末尾执行。下一项拟审查 ASR 迟到 partial 会否串入新会话，修改前重新读调用链与近期历史。
- **第 5 项（ASR 迟到 partial 串会话）已完成**：`SpeechRecognitionManager.handlePartialResult` 现沿用 `activeSession`/`audioFlowing`/`suppressResults` 入口门控，并捕获会话号；Handler 异步执行前再次核对 `activeSession`，取消或切换期间排队的旧 partial 会丢弃，不会进入 `VoiceRecognitionHandler` 的 composing 文本。新增 `SpeechSessionOwnershipTest` 3 项覆盖当前会话投递、取消后丢弃、排队期间切会话丢弃。定向测试 `:app:testDebugUnitTest --tests com.kingzcheung.xime.speech.SpeechSessionOwnershipTest --quiet` ✅（仅 Java sharing warning，无失败）。未做真机在线 ASR 迟到 partial 演练；下一项从剩余 AI/语音建议开始。


静态审阅当前工作区真实 diff，委托只读复核 Rime 同步以及插件/备份配置。确认并修复五项：①`RimeUserFileSync` 写新基线时丢弃停用方案已有基线，现保留仍存在但停用的方案条目，删除方案条目不保留；②`PluginConfigFormScreen` 曾在每次输入持久授权中间域名，现仅点击显式保存时按可见字段最终值授权；③备份恢复可能更新 SharedPreferences 而 Compose 页面旧值仍显示，云端/本地恢复及 ON_RESUME 现刷新方案和周期设置；④停用选中方案后过期 ID 仍使门禁有效，归一化为当前启用方案并持久清理无效选择；⑤并发中的普通词库刷新会吞掉 force 请求，新增 `CoalescedForceRefreshGate` 串行补跑一次强制刷新。新增四组对应单测/契约断言。
验证状态更新：app 定向 6 类测试在修复新增测试导入后全部通过（`RimeUserFileSyncSchemeEditTest`、`PluginRuntimeHardeningTest`、`BackupStatusTextTest`、`CoalescedForceRefreshGateTest`、`SchemaRefreshGenerationTest`、`BackupRestorePartialTest`）。`:plugin-core:test --tests ...` 不支持该 Gradle 任务选项；改跑 `:plugin-core:test` 时 `buildPluginJs` 因本机没有 `xipm`/Rust CLI 在测试前失败，故插件模块回归未执行。最终状态：`assembleDebug --quiet` ✅成功（exit code 0），`git diff --check` ✅通过。未做真机验证；插件核心测试因本机缺少 `xipm`/Rust CLI 未能执行；工作区其他既有未提交文件保持不动。




