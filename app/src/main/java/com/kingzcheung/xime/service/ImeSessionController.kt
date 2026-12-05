package com.kingzcheung.xime.service

import com.kingzcheung.xime.keyboard.HANDWRITING_SCHEMA_ID
import com.kingzcheung.xime.rime.RimeEngine
import com.kingzcheung.xime.rime.T9InputController
import com.kingzcheung.xime.rime.buildT9DisplayState
import com.kingzcheung.xime.settings.SchemaManager
import com.kingzcheung.xime.settings.KeyboardComboEvaluator
import com.kingzcheung.xime.settings.KeysConfigHelper
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.keyboard.isT9Schema
import com.kingzcheung.xime.ui.keyboard.isHandwritingSchema
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 输入会话组合/UI 更新与方案开关。
 *
 * 承载 Rime composition 到候选栏状态的映射（applyComposition/updateUIWithResult）、
 * 方案名称/开关刷新与切换、T9 切离提交等逻辑。共享状态通过 service 引用访问。
 */
internal class ImeSessionController(private val service: XimeInputMethodService) {
    private val schemaRefreshGeneration = SchemaRefreshGeneration()

    internal fun invalidateSchemaNameRefresh() {
        schemaRefreshGeneration.invalidate()
    }

    internal fun applyComposition(
        composition: com.kingzcheung.xime.rime.RimeComposition,
        pluginActions: List<CandidateAction> = emptyList(),
        t9PluginInjections: List<T9CandidateInjection> = emptyList(),
    ) {
        val inputText = composition.input
        // 编码是否真的占用输入框（「候选首词显示在输入框」开启时编码让位给候选词）
        val codeInInputBox = SettingsPreferences.isCodeInInputBox(service)
        val isAsciiMode = composition.isAsciiMode

        val pendingEnglish = service.candidateState.value.pendingEnglishText

        val display = computeDisplayState(
            isAsciiMode = isAsciiMode,
            candidatesWithComments = composition.candidates,
            inputText = inputText,
            preeditText = composition.preedit,
        )
        if (display.isT9) {
            // dLazy：默认 ERROR 级别下这些串永远不会落盘，不要在热路径先拼接
            FileLogger.dLazy(XimeInputMethodService.TAG) {
                "T9 display: enginePreedit='${composition.preedit}' rawPreedit='${display.t9RawPreedit}' input='$inputText' partials=${service.t9PartialSegments.size}"
            }
        }
        // T9：插件候选按引擎锚点并入显示态，并生成与候选平行的 actions；
        // 非 T9：直接沿用显示态，actions 用调用方的插件变换结果。
        val t9Merged = if (display.isT9) mergeT9PluginInjections(display, t9PluginInjections) else null
        val shown = t9Merged?.let { display.copy(candidates = it.candidates, comments = it.comments) } ?: display
        val candidateActions = t9Merged?.actions ?: pluginActions

        // 用户开始实际输入时，清除候选栏中残留的 inline suggestions
        if (shown.text.isNotEmpty() || shown.candidates.isNotEmpty()) {
            service.dismissInlineSuggestions()
        }

        writeDisplayState(
            display = shown,
            rawInputText = inputText,
            hasNextPage = composition.hasNextPage,
            hasPrevPage = composition.hasPrevPage,
            // 候选词变换映射（全键盘 pluginActions / T9 平行 actions）
            candidateActions = candidateActions,
            isAsciiMode = isAsciiMode,
            pendingEnglish = pendingEnglish,
        )
        if (isAsciiMode != service.uiState.value.isAsciiMode) {
            FileLogger.i(XimeInputMethodService.TAG, "applyComposition: ascii ${service.uiState.value.isAsciiMode}->$isAsciiMode")
        }
        // 展开态时刷新跨页全量候选并重置页码（编码已变化）
        service.refreshExpandedCandidates()
        // composing 快照 → 插件（input_changed 事件；T9 与候选栏同源显示态）
        service.pluginEvents.dispatchInputChanged(if (shown.isT9) shown.text else inputText)

        refreshPendingEnglishAssociations(pendingEnglish)

        // ── 验证码自动填充 ──────────────────────────────────────────────
        // 空闲态（没有编码、非 T9）时，把后台收集到的短信验证码放进候选栏。
        // 走联想通道（associationCandidates）：空闲态该列表通常为空，不会与真正联想冲突；
        // 点击走 handleAssociationSelect → commitText，正是验证码上屏该做的事。
        // 放在本函数最末尾，确保不被前面的逻辑覆盖。
        // 不再排除 T9：T9 空闲时 inputText 同样为空，验证码应该照常进候选栏
        // 密码框不注入验证码：用户输支付密码时短信验证码挂到候选栏上，肩窥即泄露。
        if (inputText.isEmpty() && !service.isSecretEditor()) {
            runCatching {
                val otpList = com.kingzcheung.xime.service.otp.OtpCollector.displayList()
                if (otpList.isNotEmpty()) {
                    // 只替换联想通道内容，**不动** isShowingRecentClipboard：
                    // 置 false 会让「候选栏显示的是剪贴板条目」和「空格该粘贴什么」两处判断打架，
                    // 出现「看到剪贴板却上屏验证码」（用户 2026-11 反馈的同类错位）。
                    service.candidateState.value = service.candidateState.value.copy(
                        associationCandidates = otpList,
                    )
                }
            }
        }

        // 搜索态与工具面板的守卫统一在 syncInputBoxComposition 内部处理
        // （剪贴板搜索态在那里顺带把首候选同步给搜索框）。
        syncInputBoxComposition(codeInInputBox, shown.text, shown.candidates, shown.isComposing)

        // 候选栏从「忙」（有编码/组字）回到「闲」时重算一次剪贴板候选：
        // 用户正在打字时复制的内容，那一次展示会被闸门挡掉；不补这一下，
        // 清空编码后候选栏再也不会出现剪贴板条目（用户反馈的「有时候不显示」）。
        service.onCandidateBarIdleStateChanged(
            isIdle = inputText.isEmpty() && !shown.isComposing
        )
    }

    /** 在输入框模式向编辑器写入编码文本。 */
    private fun showInputBoxComposition(
        ic: android.view.inputmethod.InputConnection,
        displayText: String,
        caretOffset: Int = -1,
    ) {
        // 第二参数：末尾/未知时传 1（光标紧跟编码末尾，避免传 displayText.length 时被 AOSP
        // 钳制到整段文本末尾）；编码编辑态（caret 在中间）传 offset+1，光标落在编码
        // 第 offset 个字符之后。
        // 标记输入框存在 composing 区域：endComposingInputBox 仅在此标记下执行 setComposingText("") 清空，
        // 否则该调用会在光标处插入空串，光标处有选中文字时等于删除选区。
        service.markInputBoxComposing()
        val cursorArg = if (caretOffset < 0 || caretOffset >= displayText.length) 1 else caretOffset + 1
        // 内容与光标均未变时跳过重复 setComposingText：候选首词显示在输入框模式下
        // 每次按键都会 sync，但候选首词没变化（如继续打码但首候选相同）时 IPC 是纯浪费，
        // 会卡住主线程（跨进程 Binder 到宿主）。内容变化才真正写入。
        if (service.lastInputBoxComposingText == displayText &&
            service.lastInputBoxComposingCaret == cursorArg
        ) {
            return
        }
        service.lastInputBoxComposingText = displayText
        service.lastInputBoxComposingCaret = cursorArg
        ic.beginBatchEdit()
        try {
            ic.setComposingText(displayText, cursorArg)
        } finally {
            ic.endBatchEdit()
        }
    }

    /** 取刚组装进 candidateState 的显示光标偏移（输入框 composing 光标用）。 */
    private fun preeditCaretOffsetForInputBox(displayText: String): Int {
        return service.candidateState.value.preeditCaretPos.takeIf { displayText.isNotEmpty() } ?: -1
    }

    /**
     * 把当前应显示的文本同步进系统输入框 composing 区。
     *
     * 两条来源互斥、优先级明确：
     * - 「候选首词显示在输入框」开启 → 写**第一个候选词**（编码让位，只在候选栏显示）。
     *   此时没有候选（编码打不出词）则用编码兜底：输入框任何时刻都要有内容，
     *   否则用户敲了码却看到 composing 区空白，以为没输入上。
     * - 否则「编码显示=显示在输入框」→ 写编码。
     *
     * 首候选取 [com.kingzcheung.xime.service.XimeInputMethodService.candidateState] 里的候选
     * （候选栏同源）：候选栏会被用户手动顺序/上屏词频重排（见 [writeDisplayState]），
     * 用引擎原始 [displayCandidates] 会出现「候选栏首词是快乐、输入框却是况」的不一致。
     *
     * 两者都不满足（非组合态、或无内容可写）时清空 composing 区，避免上一帧的
     * 编码/候选词残留在正文里。
     *
     * 消费方（清空/撤回/删除会话）在候选首词模式下都会先 `endComposingInputBox()`
     * 清掉 composing 区再快照正文，不依赖 composing 区里是编码还是候选词，
     * 因此兜底写编码不影响 [SettingsPreferences.isCodeInInputBox] 的既有语义。
     */
    private fun syncInputBoxComposition(
        codeInInputBox: Boolean,
        displayText: String,
        displayCandidates: List<String>,
        isComposing: Boolean,
    ) {
        // 输入法内部编辑器聚焦（工具面板 / 剪贴板搜索框）时，编码与候选属于那个输入框，
        // 写进宿主会串位。守卫下沉到本函数，applyComposition 与 updateUIWithResult 两条入口共用。
        if (service.uiState.value.clipboardSearchFocused) {
            // 剪贴板搜索态：编码/候选属于搜索框，不写宿主（否则聊天框与搜索框同时出现同一串字）。
            // 搜索框的「首候选嵌入」不走这里：它是纯 Compose 展示，直接读 candidateState
            // （见 ClipboardView 的 embeddedCandidate 计算），比经 uiState 中转少两级重建依赖。
            if (service.inputBoxComposingActiveForDelete) service.endComposingInputBox()
            return
        }
        if (service.uiState.value.toolPanelInputFocused) {
            if (service.inputBoxComposingActiveForDelete) service.endComposingInputBox()
            return
        }
        // 删除窗口（退格保护窗）：保留窗口只为两件事——
        //   1. 窗口内不 early return（否则输入框什么都不写，宿主看到 composing 区 stale
        //      → 表现为"一下没了"）；
        //   2. 没有候选可写时用编码兜底、且绝不走 endComposingInputBox 把输入框整段清掉。
        // **不再**改变显示内容：用户 2026-11 要求删除全过程输入框都显示首码候选，
        // 所以「首候选显示在输入框」开启时，窗口内同样写候选词（见下面的 candidate）。
        val inWindow = service.isForceCodeWindowActive()
        val candidateFirst = SettingsPreferences.showCandidateFirstInInputBox(service)
        if (!codeInInputBox && !inWindow && !candidateFirst) return

        // 数字类/电话类/日期类输入框**不支持 composing text**：宿主对 setComposingText
        // 要么直接拒绝，要么立刻清除，导致「输入框内容反复闪」；有的还会把编码当普通文本提交。
        // 这类框一律不写 composing，编码/候选只在候选栏显示。
        // 复用已有分类器：数字 / 电话 / 日期时间（且非密码）三类不支持 composing text。
        if (EditorInfoClassifier.isNumberEditor(service.currentInputEditorInfo)) {
            service.endComposingInputBox()
            return
        }
        // **命令类**组合键候选（如 oiz →「重新部署」）只属于候选栏，不是可上屏内容。
        // 绝不写进输入框：命令项的 label 一旦进了 composing 区，点选执行命令后就变成
        // 普通文本残留（真机表现「有的输入框留下"重新部署"字样」）。
        // 注意这里只判断 isCommand：文本类组合键（orq 日期 / omt 明天 / onl 农历 / ojq 节气）
        // 仍按原逻辑走首候选写入，行为不变。
        val firstAction = service.candidateState.value.candidateActions.firstOrNull()
        if (firstAction?.isCommand == true) {
            service.endComposingInputBox()
            return
        }
        // ★ 退格窗口内也**优先写候选词**（用户 2026-11 要求：删除全过程输入框显示首码候选），
        //   仍然绝不因为 text=null 就走 endComposing——那条链会把输入框里那段文字
        //   一次性清掉（历史真机问题："一下清空"）。没有候选时才用编码兜底。

        val candidates = service.candidateState.value.candidates.ifEmpty { displayCandidates }
        val candidate = candidates.firstOrNull().orEmpty()
            .takeIf { candidateFirst && isComposing && it.isNotEmpty() }
        // 首候选词优先；无候选时用编码兜底，保证输入框始终有内容
        val text = candidate ?: displayText.takeIf { isComposing && it.isNotEmpty() }
        if (text == null) {
            if (inWindow) {
                // ★ 窗口内 text=null：
                //   引擎还有编码 → 写编码（保持可见逐字退）
                //   引擎已空 → **只清一次**：若上次已 finish 过（lastInputBoxComposingText
                //   已是 null），本次**什么都不做**——重复 setComposingText("")+finish
                //   会把宿主 composing 区再删一遍，表现为"多删一个字"。
                val engineCode = service.rimeEngine.getInput()
                    .ifEmpty { service.candidateState.value.inputText }
                if (engineCode.isNotEmpty()) {
                    val ic = service.currentInputConnection
                    if (ic != null) {
                        ic.beginBatchEdit()
                        try {
                            FileLogger.dLazy("ImeSessionController") { "[BOX] window, engine has='$engineCode'" }
                            ic.setComposingText(engineCode, 1)
                            service.markInputBoxComposing()
                            service.lastInputBoxComposingText = engineCode
                            service.lastInputBoxComposingCaret = 1
                        } finally { ic.endBatchEdit() }
                    }
                    return
                }
                // 引擎空了：
                if (service.lastInputBoxComposingText == null) {
                    // 已经 finish 过了：什么都不做（重复清 = 多删一个字）
                    FileLogger.d("ImeSessionController", "[BOX] window, already cleared, skip")
                    return
                }
                val ic = service.currentInputConnection
                if (ic != null) {
                    ic.beginBatchEdit()
                    try {
                        FileLogger.d("ImeSessionController", "[BOX] window, engine empty -> finish once")
                        ic.setComposingText("", 1)
                        ic.finishComposingText()
                    } finally { ic.endBatchEdit() }
                    service.lastInputBoxComposingText = null
                    service.lastInputBoxComposingCaret = Int.MIN_VALUE
                }
                return
            }
            FileLogger.d("ImeSessionController", "[BOX] text=null -> endComposingInputBox")
            service.endComposingInputBox()
            return
        }
        FileLogger.dLazy("ImeSessionController") {
            "[BOX] write textLen=${text.length} candidateFirst=$candidateFirst" +
                " inWindow=$inWindow isComposing=$isComposing"
        }
        // 候选词不是可编辑编码，光标固定在末尾；编码沿用编辑光标
        // 必须判空：currentInputConnection 是平台类型（Kotlin 视为非空），运行时随时可能为
        // null（编辑器被销毁/宿主 finishInput/WebView 换页）。旧实现直接透传给**非空**形参，
        // 参数空检查抛出的 NPE 会被 uiEventChannel 的兜底 catch 吞掉 →
        // 候选栏与输入框静默不同步，且日志里什么都没有。
        val ic = service.currentInputConnection ?: run {
            FileLogger.d("ImeSessionController", "[BOX] skip: currentInputConnection=null")
            return
        }
        showInputBoxComposition(
            ic,
            text,
            if (candidate != null) -1 else preeditCaretOffsetForInputBox(displayText),
        )
    }

    /**
     * 计算编码显示串中的光标偏移（字符，-1 = 末尾/非编辑态）。
     *
     * 编辑光标由宿主维护（service.editingCaretPos，相对 raw input）；librime caret
     * 恒在编码末尾，引擎返回的光标信息不反映编辑位置。此处把 raw 偏移映射到显示串：
     * 逐字符对应、跳过音节分隔符（' 或空格）——全拼的音节分隔回显可精确对应；
     * 显示格式差异大的方案（双拼展开等）仅影响竖线视觉位置，编辑位置仍按 raw input。
     *
     * 失同步自愈：编码为空、光标越界，或编码与编辑态快照不一致（Shift+字母清组合、
     * 选词、外部 clearComposition 等非编辑路径改动过编码）时复位编辑态，
     * 防止残留位置导致竖线错位或编辑拦截在错误位置删除/插入。
     */
    private fun displayCaretOffset(displayText: String, inputText: String): Int {
        val editingCaret = service.editingCaretPos
        if (editingCaret < 0 || inputText.isEmpty() || displayText.isEmpty() ||
            editingCaret >= inputText.length || service.editingCaretInput != inputText
        ) {
            service.editingCaretPos = -1
            service.editingCaretInput = ""
            return -1
        }
        if (displayText == inputText) return editingCaret
        var raw = 0
        var disp = 0
        while (disp < displayText.length && raw < editingCaret) {
            val ch = displayText[disp]
            if (ch == '\'' || ch == ' ') {
                disp++
                continue
            }
            raw++
            disp++
        }
        return if (disp >= displayText.length) -1 else disp
    }

    /** 候选栏显示态：由引擎输出（composition / process result）映射而来，两个入口共用。 */
    private data class DisplayState(
        val isT9: Boolean,
        val text: String,
        val candidates: List<String>,
        val comments: List<String>,
        val isComposing: Boolean,
        /** T9 路径下参与显示决策的 rawPreedit（仅供 [applyComposition] 的诊断日志使用）。 */
        val t9RawPreedit: String? = null,
    )

    /** T9 插件候选并入后的结果：候选、注释，以及与候选平行的 actions。 */
    private class MergedT9Candidates(
        val candidates: List<String>,
        val comments: List<String>,
        val actions: List<CandidateAction>,
    )

    /**
     * 引擎输出 → 候选栏显示态（[applyComposition] 与 [updateUIWithResult] 共用）。
     *
     * 收敛前这段逻辑（ASCII 汉字过滤、T9 候选过滤、T9/非 T9 显示分支）在两个入口里
     * 各有一份几乎逐字相同的实现，改一处漏一处就会让「组合输入」与「按键处理结果」
     * 两条路径的候选栏表现不一致。
     */
    private fun computeDisplayState(
        isAsciiMode: Boolean,
        candidatesWithComments: Array<com.kingzcheung.xime.rime.RimeCandidate>,
        inputText: String,
        preeditText: String,
    ): DisplayState {
        val (filteredTexts, filteredComments) = filterCandidatesForDisplay(isAsciiMode, candidatesWithComments)

        val isT9 = isT9Schema(service.uiState.value.currentSchemaId)
        // T9 候选词过滤：根据左侧选择历史过滤不匹配的候选词
        val (t9FilteredTexts, t9FilteredComments) = if (isT9) {
            service.keyboardCallbacks?.onFilterT9Candidates?.invoke(filteredTexts, filteredComments)
                ?: (filteredTexts to filteredComments)
        } else {
            filteredTexts to filteredComments
        }

        if (isT9) {
            // 编码显示规则（永不回退原始数字 input）见 resolveT9RawPreedit
            val rawPreedit = resolveT9RawPreedit(preeditText, inputText, service.candidateState.value.preeditText)
            // preedit 转换由 C++ t9_filter 完成，Kotlin 侧直接使用引擎输出的 preedit
            val display = buildT9DisplayState(
                service.t9PartialSegments.map { it.text }, rawPreedit, inputText, t9FilteredTexts, t9FilteredComments
            )
            return DisplayState(
                isT9 = true,
                text = display.displayText,
                candidates = display.displayCandidates,
                comments = display.displayComments,
                isComposing = display.isComposing,
                t9RawPreedit = rawPreedit,
            )
        }
        // 非 T9 方案：preeditText 用引擎回显（带音节分隔符，如全拼 ni'hao）供候选栏展示；
        // inputText 保留原始键入串（无分隔）——空格/切模式等提交路径会把它直接上屏，
        // 不能混入回显字符。历史上曾整体用 input 规避自装双拼插件的展开编码显示，
        // 代价是全拼丢失分隔符；现仅显示层恢复 librime 标准回显。
        return DisplayState(
            isT9 = false,
            text = resolveDisplayText(preeditText, inputText),
            candidates = filteredTexts,
            comments = filteredComments,
            isComposing = inputText.isNotEmpty(),
        )
    }

    /**
     * T9 插件候选按引擎锚点插入（transformForT9 已把插件输出顺序折叠为
     * anchorEngineIndex；编码命中→锚 0→第二候选位，内容命中→跟随对应候选；
     * 无锚点追加末尾）。引擎段 actions 用平行 index 引用（T9 点击走引擎分支，
     * 不实际消费 engineIndex，仅用于插件候选分流）。
     */
    private fun mergeT9PluginInjections(
        display: DisplayState,
        injections: List<T9CandidateInjection>,
    ): MergedT9Candidates {
        val baseCands = display.candidates
        val baseComments = display.comments
        val byAnchor = injections.groupBy { it.anchorEngineIndex }
        val mergedCands = ArrayList<String>(baseCands.size + injections.size)
        val mergedComments = ArrayList<String>(mergedCands.size)
        val mergedActions = ArrayList<CandidateAction>(mergedCands.size)
        for ((idx, cand) in baseCands.withIndex()) {
            byAnchor[idx]?.forEach { inj ->
                mergedCands.add(inj.snapshot.text)
                mergedComments.add(inj.snapshot.comment)
                mergedActions.add(CandidateAction.plugin(inj.snapshot.text))
            }
            mergedCands.add(cand)
            mergedComments.add(baseComments.getOrElse(idx) { "" })
            mergedActions.add(CandidateAction.engine(idx))
        }
        byAnchor[null]?.forEach { inj ->
            mergedCands.add(inj.snapshot.text)
            mergedComments.add(inj.snapshot.comment)
            mergedActions.add(CandidateAction.plugin(inj.snapshot.text))
        }
        return MergedT9Candidates(mergedCands, mergedComments, mergedActions)
    }

    /**
     * 把显示态写入 candidateState（两个入口共用）。
     *
     * 两处差异只由参数表达：候选栏页信息来自各自的输入对象；候选动作由调用方决定
     * （T9 用与候选平行的 actions，非 T9 用插件变换 actions）。
     */
    private fun writeDisplayState(
        display: DisplayState,
        rawInputText: String,
        hasNextPage: Boolean,
        hasPrevPage: Boolean,
        candidateActions: List<CandidateAction>,
        isAsciiMode: Boolean,
        pendingEnglish: String,
    ) {
        // 组合键：输入码完整命中时，候选栏直接给出求值后的结果（日期/节气/命令），
        // 覆盖引擎候选。T9 不接入（其输入是数字码，与组合键编码空间不同）。
        // 防御：组合键涉及用户可改的配置与日期格式化，任何异常都只能降级成「不干预」，
        // 绝不能让输入法进程崩掉（真机曾因正则兼容性在此处崩成 ExceptionInInitializerError）。
        val combo = if (display.isT9) null else runCatching {
            KeysConfigHelper.matchCombo(rawInputText)
        }.getOrNull()
        if (combo != null) {
            val evaluated = runCatching {
                combo.items.map { item ->
                    if (item.isCommand) {
                        item.label.orEmpty().ifEmpty { item.command.orEmpty() } to
                            CandidateAction.command(item.command.orEmpty())
                    } else {
                        val text = KeyboardComboEvaluator.evaluate(item.template.orEmpty())
                        text to CandidateAction.combo(text)
                    }
                }.filter { (label, _) -> label.isNotEmpty() }
            }.getOrDefault(emptyList())
            if (evaluated.isEmpty()) return
            service.candidateState.value = service.candidateState.value.copy(
                inputText = rawInputText,
                preeditText = rawInputText,
                candidates = evaluated.map { it.first },
                candidateComments = evaluated.map { "组合" },
                candidateActions = evaluated.map { it.second },
                isComposing = true,
                associationCandidates = emptyList(),
                isShowingRecentClipboard = false,
                hasNextPage = false,
                hasPrevPage = false,
                preeditCaretPos = -1,
            )
            // 仅当本次组合键包含**命令项**（如 oiz → 重新部署）时才清空输入框：
            // 命令的 label 不是可上屏内容，留在 composing 区会在执行命令后变成残留文本。
            // 文本类组合键（orq 日期 等）保持原有行为——不在此清空，交给后续 syncInputBoxComposition
            // 按「首候选进输入框」的既有规则处理。
            if (evaluated.any { (_, action) -> action.isCommand }) {
                service.mainHandler.post {
                    runCatching { service.endComposingInputBox(forceClear = true) }
                }
            }
            return
        }
        // 候选重排（纯引擎路径）：两级优先级，都不涉及 rime 编译。
        //
        // 1) 手动排序表（candidate_order.txt）：用户显式拖动过的编码，最高优先级；
        // 2) 实时词频表（word_freq.txt 内存表）：未手动排过的编码按上屏频数降序。
        //
        // 词频走 Kotlin 层重排而不是依赖 librime 把 word_freq 编译进 table.bin，
        // 好处是上屏即可影响下一轮候选顺序，**无需任何部署/编译**，也就不会出现
        // 「改完词频要等它重编完才能打字」的问题。未记录的词维持引擎原有相对顺序
        // 排在后面（reorder 的既有语义）。
        //
        // 重排产生的 engine actions 让点选仍落在正确的引擎候选上
        // （selectCandidateAsync 走 pendingAction.engineIndex）。
        // 见 CandidateOrderStore.reorder。
        val autoWordConfig = com.kingzcheung.xime.settings.KeysConfigHelper.getAutoWordConfig()
        val hasManualOrder = autoWordConfig.sortByManual && !service.candidateOrderTable[rawInputText].isNullOrEmpty()
        val reordered = if (shouldApplyCandidateOrder(display.isT9, isAsciiMode, candidateActions)) {
            if (hasManualOrder) {
                CandidateOrderStore.reorder(
                    code = rawInputText,
                    candidates = display.candidates,
                    comments = display.comments,
                    table = service.candidateOrderTable,
                )
            } else if (autoWordConfig.sortByFreq) {
                CandidateOrderStore.reorder(
                    code = rawInputText,
                    candidates = display.candidates,
                    comments = display.comments,
                    table = service.wordFreqTable,
                )
            } else {
                null
            }
        } else {
            null
        }
        val engineCandidates = reordered?.candidates ?: display.candidates
        val engineComments = reordered?.comments ?: display.comments
        val engineActions = reordered?.actions ?: candidateActions
        // 合并自动造词候选（临时+固定词库按当前编码匹配；造词不经 rime，也不写进快捷短语）
        val withAutoWordsRaw = service.mergeAutoWordCandidates(
            code = rawInputText,
            engineCandidates = engineCandidates,
            engineComments = engineComments,
            engineActions = engineActions,
            isT9 = display.isT9,
            isAscii = isAsciiMode,
        )
        // 晋升/临时造词也要参与 ①手动 ②词频 排序（用户 2026-11-14）。
        // 此前 mergeAutoWordCandidates 恒把造词追加到候选**末尾**，且排序只作用于
        // 引擎候选——结果就是「造出来的词永远排在最后，不跟手动/词频走」。
        // 合并后整体再排一次：手动表/词频表里若有这些词，就按表的顺序插到应有的位置；
        // 没有记录的仍保持相对顺序（reorder 对未记录词维持原序、排在已记录词之后）。
        //
        // ⚠️ 这里不能用 CandidateOrderStore.reorder：它返回的 actions 是 engine(原下标)，
        // 而本次 actions 混有 engine(i) 与 plugin(word)，无法复用；且按「词文本」反查
        // 下标在重复候选时会把两个位置映射到同一项（点选落到错误引擎下标）。
        // 因此直接算**索引排列**，四个平行数组（candidates/comments/actions/
        // autoWordTempIndices）用同一个排列重排，保证严格对齐。
        val withAutoWords = withAutoWordsRaw?.let { merged ->
            if (display.isT9 || isAsciiMode) {
                merged
            } else {
                // 与引擎候选那段同一口径：手动表未命中（该编码没被拖动过）时回退词频表，
                // 否则「开手动排序 + 无手动记录」的编码会把造词永远钉在末尾。
                val permutation = if (hasManualOrder) {
                    computeOrderPermutation(merged.candidates, service.candidateOrderTable, rawInputText)
                } else if (autoWordConfig.sortByFreq) {
                    computeOrderPermutation(merged.candidates, service.wordFreqTable, rawInputText)
                } else null
                if (permutation == null) {
                    merged
                } else {
                    val newTempIndices = remapAutoWordTempIndices(permutation, merged.autoWordTempIndices)
                    CandidateOrderStore.Reordered(
                        candidates = permutation.map { merged.candidates[it] },
                        comments = permutation.map { merged.comments.getOrElse(it) { "" } },
                        // 不能 mapNotNull：actions 短一节会被静默丢元素，四个平行数组
                        // 错位后点选会落到错误的候选/动作上。
                        actions = permutation.map { idx ->
                            merged.actions.getOrNull(idx)
                                ?: CandidateAction.plugin(merged.candidates[idx])
                        },
                        autoWordTempIndices = newTempIndices,
                    )
                }
            }
        }

        // 黑名单词库：长按候选删除过的词不再出现（引擎候选与自造词候选一并剔除）。
        // 按当前输入编码过滤：黑名单条目带删除时的编码，只屏蔽该编码下的词。
        // 过滤会重排下标，因此把造词临时下标一并传入，让 filter 内部做旧→新下标重映射。
        val blacklisted = WordBlacklistStore.filter(
            candidates = withAutoWords?.candidates ?: engineCandidates,
            comments = withAutoWords?.comments ?: engineComments,
            actions = withAutoWords?.actions ?: engineActions,
            table = service.wordBlacklist,
            code = rawInputText,
            autoWordTempIndices = withAutoWords?.autoWordTempIndices ?: emptySet(),
        )
        service.candidateState.value = service.candidateState.value.copy(
            // T9 保持合成显示态同源；非 T9 仅显示层用 preedit 回显，inputText 保留原始键入串
            inputText = if (display.isT9) display.text else rawInputText,
            preeditText = display.text,
            candidates = blacklisted?.candidates ?: withAutoWords?.candidates ?: engineCandidates,
            candidateComments = blacklisted?.comments ?: withAutoWords?.comments ?: engineComments,
            isComposing = display.isComposing,
            associationCandidates = if ((isAsciiMode || !service.isChineseMode) && pendingEnglish.isEmpty()) emptyList() else service.candidateState.value.associationCandidates,
            isShowingRecentClipboard = false,
            hasNextPage = hasNextPage,
            hasPrevPage = hasPrevPage,
            candidateActions = blacklisted?.actions ?: withAutoWords?.actions ?: engineActions,
            autoWordTempIndices = blacklisted?.autoWordTempIndices
                ?: withAutoWords?.autoWordTempIndices ?: emptySet(),
            preeditCaretPos = displayCaretOffset(display.text, rawInputText)
        )
    }

    /**
     * 回填英文联想候选（两个入口共用）。
     *
     * 在途联想过期校验：pendingEnglish 已变/已清（如点击候选栏「清空」）时丢弃迟到回填，
     * 防止「清了又冒出来」与旧联想覆盖新联想的竞态。
     */
    private fun refreshPendingEnglishAssociations(pendingEnglish: String) {
        if (pendingEnglish.isEmpty() || service.isSecretEditor() || !service.supportsEnglishCandidateReplace()) return
        service.serviceScope.launch {
            val candidates = service.predictionManager.getEnglishAssociations(pendingEnglish, PredictionManager.MAX_ASSOCIATION_COUNT)
            withContext(Dispatchers.Main) {
                val current = service.candidateState.value
                if (current.pendingEnglishText == pendingEnglish) {
                    service.candidateState.value = current.copy(associationCandidates = candidates)
                }
            }
        }
    }

    internal fun updateUIWithResult(
        result: com.kingzcheung.xime.rime.RimeProcessResult,
        pluginActions: List<CandidateAction> = emptyList(),
    ) {
        val isAsciiMode = result.isAsciiMode

        val pendingEnglish = service.candidateState.value.pendingEnglishText

        val display = computeDisplayState(
            isAsciiMode = isAsciiMode,
            candidatesWithComments = result.candidates,
            inputText = result.inputText,
            preeditText = result.preeditText,
        )

        // 用户开始实际输入时，清除候选栏中残留的 inline suggestions
        if (display.text.isNotEmpty() || display.candidates.isNotEmpty()) {
            service.dismissInlineSuggestions()
        }

        writeDisplayState(
            display = display,
            rawInputText = result.inputText,
            hasNextPage = result.hasNextPage,
            hasPrevPage = result.hasPrevPage,
            // 候选词变换映射（T9 不接入变换，防御清空；ascii 时调用方不产生 actions）
            candidateActions = if (display.isT9) emptyList() else pluginActions,
            isAsciiMode = isAsciiMode,
            pendingEnglish = pendingEnglish,
        )
        // 仅当值真的变化时才写入。
        //
        // 原实现无条件 copy()：`copy` 必然产生**新实例**，而 Compose 的 mutableStateOf
        // 用 equals 判定是否变化——同值 copy 出的新对象 equals 相等，不会触发重组，
        // 但 KeyboardContent 里 `remember(state, ...)` 把整个 uiState 当 key，
        // 拿到的是新实例引用，于是 kbState 每次输入都被重建、KeyboardView 全量重组。
        // 那处注释写着「候选变化时 KeyboardView 跳过重组」，实际因为这里每次赋新对象而失效
        // （实测：连打 10 键产生 86 帧，其中大量是按键区无用重组）。
        //
        // 加判等后引用保持不变，键盘按键区得以真正跳过重组。
        if (service.uiState.value.isAsciiMode != isAsciiMode) {
            service.uiState.value = service.uiState.value.copy(isAsciiMode = isAsciiMode)
        }
        // 展开态时刷新跨页全量候选并重置页码（编码已变化）
        service.refreshExpandedCandidates()
        // 候选展开页：编码删空（候选与联想均空）时自动收起，不留空页
        service.maybeCollapseCandidatePage()
        // composing 快照 → 插件（input_changed 事件；空编码表示本轮输入结束）
        service.pluginEvents.dispatchInputChanged(if (display.isT9) display.text else result.inputText)

        refreshPendingEnglishAssociations(pendingEnglish)

        syncInputBoxComposition(
            SettingsPreferences.isCodeInInputBox(service), display.text, display.candidates, display.isComposing
        )
        // 与 applyComposition 对齐：候选栏从「忙」回到「闲」时重算一次剪贴板候选。
        // 旧实现只有 applyComposition 调这个钩子，经 sendTransformedResult / refreshAfterKey
        // 走的路径（字母、退格、翻页、选词刷新）清空编码后不会重算 →
        // 组合态期间复制的内容在清空编码后仍不显示（「有时候复制了不显示」）。
        service.onCandidateBarIdleStateChanged(
            isIdle = display.text.isEmpty() && !display.isComposing
        )
    }

    internal fun updateSchemaName() {
        val context = service
        val refreshRequest = schemaRefreshGeneration.begin()
        service.serviceScope.launch(Dispatchers.IO) {
            val page = service.keyboardViewModel.page.value
            val isHandwritingMode = (page as? com.kingzcheung.xime.keyboard.KeyboardPage.Main)?.type == com.kingzcheung.xime.keyboard.MainType.HANDWRITING
            val engineSchemaId = service.rimeEngine.getCurrentSchema()
            // session 未就绪时 getCurrentSchema() 返回空串：用持久化方案兜底，
            // 避免空值覆盖已正确的 currentSchemaId/schemaName 导致键盘退化为全键盘
            val currentSchemaId = when {
                // 引擎已切到非手写方案时以引擎为准：键盘若仍停留手写页（部署期间
                // fallback 的残留），钉死 handwriting 会让 UI 与引擎永久脱节，
                // 表现为选完方案后键盘卡在手写页
                engineSchemaId.isNotEmpty() && !isHandwritingSchema(engineSchemaId) -> engineSchemaId
                // 手写页在态时报告当前持久化的手写方案 id（内置为 handwriting，
                // 第三方手写方案报告其自身 id，方案名/图标显示才正确）
                isHandwritingMode -> SettingsPreferences.getCurrentSchema(context)
                    .takeIf { isHandwritingSchema(it) } ?: HANDWRITING_SCHEMA_ID
                engineSchemaId.isNotEmpty() -> engineSchemaId
                else -> SettingsPreferences.getCurrentSchema(context)
            }
            val name = SchemaManager.getSchemaDisplayName(context, currentSchemaId)

            val enabledIds = SchemaManager.getEnabledSchemas(context)
            val allSchemas = SchemaManager.discoverSchemas(context)
            val schemas = allSchemas
                .filter { meta -> meta.schemaId in enabledIds && SchemaManager.isSchemaCompiled(context, meta.schemaId) }
                .map { meta ->
                    com.kingzcheung.xime.settings.SchemaInfo(
                        schemaId = meta.schemaId,
                        name = meta.name,
                        version = meta.version,
                        author = meta.author,
                        description = meta.description,
                        isDownloaded = true
                    )
                }

            withContext(Dispatchers.Main) {
                schemaRefreshGeneration.publishIfCurrent(refreshRequest) {
                    service.uiState.value = service.uiState.value.copy(
                        schemaName = name ?: currentSchemaId,
                        currentSchemaId = currentSchemaId,
                        schemas = schemas
                    )
                }
            }
            // 开关状态读取走 rimeLock，回到按键串行队列执行，避免在主线程等锁。
            service.keyRouter.postRimeJob {
                refreshSchemaSwitches()
            }
        }
    }

    /** 读取当前引擎方案 `switches` 的实际取值，组装成菜单栏可展示的状态。 */
    private fun loadSchemaSwitches(schemaId: String): List<com.kingzcheung.xime.viewmodel.SchemaSwitchUiState> {
        if (schemaId.isEmpty()) return emptyList()
        val defs = SchemaManager.getSchemaSwitches(service, schemaId)
        return defs.map { def ->
            val index = when {
                def.name.isNotEmpty() && def.states.isNotEmpty() ->
                    if (service.rimeEngine.getOption(def.name)) minOf(1, def.states.size - 1) else 0
                def.options.isNotEmpty() -> {
                    val active = def.options.indexOfFirst { service.rimeEngine.getOption(it) }
                    if (active < 0) 0 else active
                }
                else -> 0
            }
            com.kingzcheung.xime.viewmodel.SchemaSwitchUiState(
                name = def.name,
                options = def.options,
                states = def.states,
                abbrev = def.abbrev,
                currentIndex = index
            )
        }
    }

    /**
     * 刷新菜单栏方案开关状态。
     *
     * [loadSchemaSwitches] 走 `getOption`（持 rimeLock 的阻塞 JNI），不能在主线程执行；
     * 因此本函数需在按键串行队列上调用，仅把最终状态发布切回主线程。
     */
    internal suspend fun refreshSchemaSwitches() {
        val schemaId = service.rimeEngine.getCurrentSchema()
        val switches = loadSchemaSwitches(schemaId)
        withContext(Dispatchers.Main) {
            service.uiState.value = service.uiState.value.copy(schemaSwitches = switches)
        }
    }

    /** 菜单栏方案开关点击：切换引擎选项并刷新状态。 */
    internal fun toggleSchemaSwitch(sw: com.kingzcheung.xime.viewmodel.SchemaSwitchUiState) {
        // 引擎选项读写是持 rimeLock 的阻塞 JNI，必须在按键串行队列上执行。
        service.keyRouter.postRimeJob {
            if (sw.name == "ascii_mode") {
                // 菜单中西切换 = 用户显式操作（USER_TOGGLE，会话级，不持久化）
                service.asciiModeController.switchAscii(AsciiModeController.Reason.USER_TOGGLE)
            } else if (sw.name.isNotEmpty()) {
                val newValue = !service.rimeEngine.getOption(sw.name)
                service.rimeEngine.setOption(sw.name, newValue)
                persistSchemaOption(sw.name, newValue)
                // updateUI 直写 Compose 状态并可能同步输入框 composition：须回主线程。
                withContext(Dispatchers.Main) { service.updateUI() }
            } else if (sw.options.isNotEmpty()) {
                val nextIndex = (sw.currentIndex + 1) % sw.options.size
                sw.options.forEachIndexed { i, opt ->
                    service.rimeEngine.setOption(opt, i == nextIndex)
                    persistSchemaOption(opt, i == nextIndex)
                }
                withContext(Dispatchers.Main) { service.updateUI() }
            }
            refreshSchemaSwitches()
        }
    }

    /** 将方案选项状态写入 librime user.yaml（var/option/<name>）。 */
    internal fun persistSchemaOption(name: String, value: Boolean) {
        if (RimeEngine.isInitialized()) {
            service.rimeEngine.setUserConfigBool("var/option/$name", value)
        }
    }

    /** 从 librime user.yaml 恢复方案选项（简/繁等），在切换方案后调用。
     *  ascii_mode 不在此恢复：由 AsciiModeController.applyStartDecision 按编辑框
     *  类型与用户显式选择决策，避免通用恢复盖过会话级决策。 */
    internal fun restorePersistedSchemaOptions() {
        if (!RimeEngine.isInitialized()) return
        val schemaId = service.rimeEngine.getCurrentSchema()
        if (schemaId.isEmpty()) return
        val defs = SchemaManager.getSchemaSwitches(service, schemaId)
        for (def in defs) {
            if (def.name.isNotEmpty()) {
                if (def.name == "ascii_mode") continue
                service.rimeEngine.setOption(def.name, service.rimeEngine.getUserConfigBool("var/option/${def.name}"))
            } else if (def.options.isNotEmpty()) {
                val activeIndex = def.options.indexOfFirst { service.rimeEngine.getUserConfigBool("var/option/$it") }
                if (activeIndex >= 0) {
                    def.options.forEachIndexed { i, opt -> service.rimeEngine.setOption(opt, i == activeIndex) }
                }
            }
        }
    }

    /**
     * T9 键盘切换离开时：提交右侧候选词列表首位候选词并清理 T9 和 Rime 状态。
     * 运行在 keyProcessingDispatcher 线程。
     */
    internal suspend fun commitFirstCandidateAndClearT9() {
        val isT9 = isT9Schema(service.uiState.value.currentSchemaId)
        if (!isT9) return

        val candState = service.candidateState.value
        val candidates = candState.candidates

        if (candidates.isNotEmpty()) {
            if (service.rimeEngine.selectCandidate(0)) {
                val committedText = service.rimeEngine.commit()
                if (committedText.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        service.commitText(committedText)
                    }
                }
            }
        }

        service.rimeEngine.clearComposition()

        withContext(Dispatchers.Main) {
            service.keyboardCallbacks?.onT9ReplaceFullPinyin?.invoke(T9InputController.CLEAR_ALL)
            service.uiState.value = service.uiState.value.copy(
                t9ResetSignal = service.uiState.value.t9ResetSignal + 1,
                t9RightCandidateSelectedCount = 0,
                t9SelectedCandidatePinyin = ""
            )
            service.t9PartialSegments.clear()
            service.candidateState.value = service.candidateState.value.copy(
                inputText = "",
                preeditText = "",
                candidates = emptyList(),
                candidateComments = emptyList(),
                isComposing = false,
                associationCandidates = emptyList(),
                hasNextPage = false,
                hasPrevPage = false,
                candidateActions = emptyList()
            )
        }
    }

}

/**
 * 按排序表算候选的**索引排列**（未命中/无变化返回 null）。
 *
 * 与 [CandidateOrderStore.reorder] 同一排序规则（频数降序、未记录的保持原位次），
 * 但只返回排列而不构造候选数组——调用方要对 candidates/comments/actions/
 * autoWordTempIndices 四个平行数组统一重排，用「词文本反查下标」在重复候选时
 * 会错位（用户 2026-11-14 链路检查）。
 */
internal fun computeOrderPermutation(
    candidates: List<String>,
    table: Map<String, Map<String, Int>>,
    code: String,
): List<Int>? {
    if (candidates.size < 2 || code.isEmpty()) return null
    val freq = table[code] ?: return null
    if (freq.isEmpty()) return null
    var previousWeight = Int.MAX_VALUE
    var needsReorder = false
    for (candidate in candidates) {
        val weight = freq[candidate] ?: Int.MIN_VALUE
        if (weight > previousWeight) {
            needsReorder = true
            break
        }
        previousWeight = weight
    }
    if (!needsReorder) return null

    // Only allocate for an actual reorder; comparisons reuse one weight lookup per position.
    val weights = IntArray(candidates.size) { freq[candidates[it]] ?: Int.MIN_VALUE }
    val permutation = candidates.indices.sortedWith(Comparator { left, right ->
        val byWeight = weights[right].compareTo(weights[left])
        if (byWeight != 0) byWeight else left.compareTo(right)
    })
    for (index in permutation.indices) {
        if (permutation[index] != index) return permutation
    }
    return null
}

/** [permutation] contains unique original indices, as produced by [computeOrderPermutation]. */
internal fun remapAutoWordTempIndices(permutation: List<Int>, oldIndices: Set<Int>): Set<Int> {
    if (oldIndices.isEmpty()) return emptySet()
    val remapped = HashSet<Int>()
    permutation.forEachIndexed { newIndex, oldIndex ->
        if (oldIndex in oldIndices) remapped += newIndex
    }
    return remapped
}
