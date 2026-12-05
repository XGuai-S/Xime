package com.kingzcheung.xime.settings

import android.content.Context
import android.content.SharedPreferences
import com.kingzcheung.xime.clipboard.ClipboardImageStore
import com.kingzcheung.xime.plugin.core.runtime.PluginManager

object SettingsPreferences {
    private const val PREFS_NAME = "kime_settings"
    private const val KEY_CURRENT_SCHEMA = "current_schema"
    /** 双写标记：仅新版本双写后置 true，本地值才可信（旧版本只写 rime，本地是过时迁移值） */
    private const val KEY_CURRENT_SCHEMA_DUAL = "current_schema_dual"
    private const val KEY_DEPLOYMENT_DONE = "deployment_done"
    private const val KEY_BUILTIN_SCHEMAS_MERGED = "builtin_schemas_merged"
    private const val KEY_PENDING_DICT_MERGE = "pending_dict_merge"
    private const val KEY_DEPLOYMENT_HASH = "deployment_hash"
    /** 用户已就哪一份内置基线（内容指纹）对「是否覆盖 xime.yaml」做过决定；空表示从未处理。 */
    private const val KEY_CONFIG_BASELINE = "config_baseline"
    private const val KEY_SETUP_COMPLETED = "setup_completed"
    private const val KEY_DARK_MODE = "dark_mode"
    /** 日志级别（设置 → 数据与同步 → 日志）。缺省表示「未在界面设置过」，由 xime.yaml 决定。 */
    private const val KEY_LOG_LEVEL = "log_level"
    /** 旧键：布尔型日志开关，仅保留迁移读取。 */
    private const val KEY_VERBOSE_LOGGING = "verbose_logging"
    private const val KEY_PLUGIN_DEV_MODE = "plugin_dev_mode"
    /** 按键坐标日志开关（相邻键纠错数据采集，默认关闭）。 */
    private const val KEY_KEY_TAP_LOG = "key_tap_log"
    /** 纠错模型影子模式（只记录"会怎么改"，不改行为，默认关闭）。 */

    private const val KEY_CORRECTOR_ENABLED = "corrector_enabled"

    /** 验证码自动填充开关（通知收集 → 候选栏 + 剪贴板），默认**关闭**。 */
    private const val KEY_OTP_AUTOFILL = "otp_autofill_enabled"

    /** 一次性迁移标记：把旧版本的默认开启状态纠正为默认关闭。 */
    private const val KEY_OTP_MIGRATED = "otp_autofill_migrated_optin"

    /** 自动填充开关：**独立于收集**。关了它仍会收集（候选栏/剪贴板照常）。 */
    private const val KEY_OTP_AUTO_FILL = "otp_auto_fill_enabled"
    
    private const val KEY_SOUND_ENABLED = "sound_enabled"
    /** 按键按压气泡开关（键帽上方弹出的按键预览）。默认开，与历史行为一致。 */
    const val KEY_PRESS_BUBBLE_ENABLED = "press_bubble_enabled"
    private const val KEY_SOUND_VOLUME = "sound_volume"
    private const val KEY_KEYBOARD_THEME = "keyboard_theme"
    
    const val KEY_SMART_PREDICTION_ENABLED = "smart_prediction_enabled"
    private const val KEY_PREDICTION_MODEL_REPO = "prediction_model_repo"
    private const val KEY_PREDICTION_SELECTED_MODEL = "prediction_selected_model"
    private const val KEY_SPACE_COMMIT_ASSOCIATION = "space_commit_association"
    private const val KEY_ASSOCIATION_SINGLE_MODE = "association_single_mode"
    
    const val KEY_STT_ENABLED = "stt_enabled"
    const val KEY_STT_ONLINE_PLUGIN_ID = "stt_online_plugin_id"
    const val KEY_STT_USE_LOCAL = "stt_use_local"
    const val KEY_STT_KEEP_ENGINE_ALIVE = "stt_keep_engine_alive"
    
    /** 默认主题 ID，可从 xime.yaml 的 style.color_scheme 初始化。 */
    @JvmStatic
    var defaultKeyboardTheme: String = "lavender_purple"

    /** 默认显示模式，可从 xime.yaml 的 style.dark_mode 初始化。 */
    @JvmStatic
    var defaultDarkMode: Int = 2
    
    const val KEY_LANDSCAPE_SPLIT_KEYBOARD_ENABLED = "landscape_split_keyboard_enabled"
    const val KEY_HARDWARE_KEYBOARD_DETECTION_ENABLED = "hardware_keyboard_detection_enabled"

    private const val KEY_RIME_INSTALLATION_ID = "rime_installation_id"

    private const val KEY_LAST_RIME_SYNC_AT = "last_rime_sync_at"
    private const val KEY_LAST_BACKUP_AT = "last_backup_at"
    private const val KEY_LAST_SYNC_ERROR = "last_sync_error"
    private const val KEY_LAST_SYNC_ERROR_AT = "last_sync_error_at"
    private const val KEY_LAST_BACKUP_ERROR = "last_backup_error"
    private const val KEY_LAST_BACKUP_ERROR_AT = "last_backup_error_at"

    private const val KEY_MODE_CHANGE_TARGET = "mode_change_target"

    fun getModeChangeTargetIsNumber(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_MODE_CHANGE_TARGET, false)
    }

    fun setModeChangeTargetIsNumber(context: Context, isNumber: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_MODE_CHANGE_TARGET, isNumber).apply()
    }

    private const val KEY_AUTO_NUMBER_KEYBOARD = "auto_number_keyboard_for_number_fields"

    /** 进入纯数字输入框（号码/验证码等）时自动弹出数字键盘，默认开启。 */
    fun isAutoNumberKeyboardEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_AUTO_NUMBER_KEYBOARD, true)
    }

    fun setAutoNumberKeyboardEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_AUTO_NUMBER_KEYBOARD, enabled).apply()
    }

    fun isHardwareKeyboardDetectionEnabled(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_HARDWARE_KEYBOARD_DETECTION_ENABLED, true)

    fun setHardwareKeyboardDetectionEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_HARDWARE_KEYBOARD_DETECTION_ENABLED, enabled).apply()
    }
    
    private const val KEY_KEYBOARD_HEIGHT_DP = "keyboard_height_dp"
    private const val KEY_KEYBOARD_HEIGHT_DP_LANDSCAPE = "keyboard_height_dp_landscape"
    // 悬浮形态的独立高度键：悬浮卡片（尤其横屏，约屏宽 38%）的可见高度与
    // 非悬浮全宽键盘完全不是一回事，四套完全独立互不干扰：
    //   竖屏非悬浮 / 横屏非悬浮 / 竖屏悬浮 / 横屏悬浮
    private const val KEY_KEYBOARD_HEIGHT_DP_FLOATING = "keyboard_height_dp_floating"
    private const val KEY_KEYBOARD_HEIGHT_DP_FLOATING_LANDSCAPE = "keyboard_height_dp_floating_landscape"
    const val DEFAULT_KEYBOARD_HEIGHT_PERCENT = 35
    /** 横屏默认高度 = 竖屏高度（长边）× 此百分比。约等于旧值（横屏短边 × 49%），但基数稳定、与竖屏语义统一 */
    const val DEFAULT_KEYBOARD_HEIGHT_PERCENT_LANDSCAPE = 25

    private const val KEY_TOOLBAR_BUTTONS = "toolbar_buttons"
    private val DEFAULT_TOOLBAR_BUTTONS = com.kingzcheung.xime.keyboard.ToolbarButton.DEFAULT_VISIBLE.joinToString(",") { it.id }

    fun getToolbarButtons(context: Context): List<String> {
        val raw = getPrefs(context).getString(KEY_TOOLBAR_BUTTONS, DEFAULT_TOOLBAR_BUTTONS) ?: DEFAULT_TOOLBAR_BUTTONS
        return raw.split(",").filter { it.isNotEmpty() }
    }

    fun setToolbarButtons(context: Context, buttons: List<String>) {
        getPrefs(context).edit().putString(KEY_TOOLBAR_BUTTONS, buttons.joinToString(",")).apply()
    }


    private const val KEY_SCHEMA_IMPORT_WARNING_DISMISSED = "schema_import_warning_dismissed"

    private const val KEY_INSTALLED_MARKET_IDS = "installed_market_ids"
    private const val KEY_SHOW_CANDIDATE_COMMENTS = "show_candidate_comments"
    private const val KEY_CANDIDATE_FIRST_IN_INPUT_BOX = "candidate_first_in_input_box"

    /** 长按按键直接上屏角标（长按气泡第一项），不再弹气泡滑动选择。 */
    private const val KEY_LONG_PRESS_DIRECT_COMMIT = "long_press_direct_commit"
    private const val KEY_INPUT_TEXT_LOCATION = "input_text_location"
    private const val KEY_PAGE_SIZE = "page_size"
    private const val KEY_CANDIDATE_TEXT_SIZE = "candidate_text_size"
    const val INPUT_TEXT_INPUT_BOX = "input_box"
    const val INPUT_TEXT_CANDIDATE_BAR = "candidate_bar"
    const val DEFAULT_PAGE_SIZE = 20
    const val MIN_PAGE_SIZE = 5
    const val MAX_PAGE_SIZE = 50

    internal fun pageSizeSliderValue(storedValue: Int): Float =
        (if (storedValue == 0) DEFAULT_PAGE_SIZE else storedValue)
            .coerceIn(MIN_PAGE_SIZE, MAX_PAGE_SIZE).toFloat()

    fun showCandidateComments(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_SHOW_CANDIDATE_COMMENTS, true)
    }

    fun setShowCandidateComments(context: Context, show: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_SHOW_CANDIDATE_COMMENTS, show).apply()
    }

    /**
     * 候选首词显示在输入框：开启后系统输入框的 composing 区显示**第一个候选词**，
     * 便于在正文里预览将要上屏的词。
     *
     * 开启时编码让位：输入框被候选词占用，编码只在候选栏显示（见 [isCodeInInputBox]）。
     * 默认关闭，保持既有行为不变。
     */
    fun showCandidateFirstInInputBox(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_CANDIDATE_FIRST_IN_INPUT_BOX, false)
    }

    fun setShowCandidateFirstInInputBox(context: Context, show: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_CANDIDATE_FIRST_IN_INPUT_BOX, show).apply()
    }

    /**
     * 长按按键是否「直接上屏角标」：开启时长按直接上屏键面原有的角标字符，
     * 不再弹长按气泡；关闭则恢复原来的气泡滑动选择。默认开启。
     *
     * 键盘侧请读 [LongPressDirectCommitState.enabled]（Compose 可观察），
     * 否则设置页切换后要等键盘重建才生效。
     */
    fun isLongPressDirectCommit(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_LONG_PRESS_DIRECT_COMMIT, true)
    }

    internal fun syncLongPressDirectCommitState(prefs: SharedPreferences) {
        LongPressDirectCommitState.applyRestoredValue(
            prefs.getBoolean(KEY_LONG_PRESS_DIRECT_COMMIT, true)
        )
    }

    fun setLongPressDirectCommit(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_LONG_PRESS_DIRECT_COMMIT, enabled).apply()
        // 同步镜像：键盘常驻不重建，只改 SharedPreferences 的话键位仍按旧值走
        LongPressDirectCommitState.enabled.value = enabled
    }

    /**
     * 编码串当前是否显示在系统输入框内。
     *
     * 「候选首词显示在输入框」开启时输入框被候选词占用、编码让位，因此返回 false。
     * **所有「输入框里的文本是否与编码同源」的判断都必须用本方法**，不要再用
     * `getInputTextLocation(..) == INPUT_TEXT_INPUT_BOX`：否则会把候选词当成编码，
     * 在清空/撤回/删除会话里多删或多记正文。
     */
    fun isCodeInInputBox(context: Context): Boolean =
        getInputTextLocation(context) == INPUT_TEXT_INPUT_BOX && !showCandidateFirstInInputBox(context)

    /**
     * 系统输入框当前是否承载 composing 区（里面是编码，或候选首词）。
     *
     * 两种模式都必须用 `endComposingInputBox()` 清空 composing 区；改用
     * `deleteSurroundingText` 去删会删到正文。**所有「输入框里有 composing 区」的判断
     * 都必须用本方法**，不要再用 `getInputTextLocation(..) == INPUT_TEXT_INPUT_BOX`：
     * 漏判会让 composing 区残留，或按字符数误删正文。
     */
    fun isInputBoxComposing(context: Context): Boolean =
        getInputTextLocation(context) == INPUT_TEXT_INPUT_BOX || showCandidateFirstInInputBox(context)

    fun getInputTextLocation(context: Context): String {
        return getPrefs(context).getString(KEY_INPUT_TEXT_LOCATION, INPUT_TEXT_CANDIDATE_BAR) ?: INPUT_TEXT_CANDIDATE_BAR
    }

    fun setInputTextLocation(context: Context, location: String) {
        getPrefs(context).edit().putString(KEY_INPUT_TEXT_LOCATION, location).apply()
    }

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    
    fun getPrefsPublic(context: Context): SharedPreferences {
        return getPrefs(context)
    }
    
    fun getCurrentSchema(context: Context): String {
        val prefs = getPrefs(context)
        // 双写标记已置：本地值是新版本写入的最新方案，进程重建后 rime 未初始化也能恢复
        if (prefs.getBoolean(KEY_CURRENT_SCHEMA_DUAL, false)) {
            val local = prefs.getString(KEY_CURRENT_SCHEMA, null)
            if (!local.isNullOrBlank()) return local
        }
        // 未双写（旧版本升级/首次）：rime user.yaml 为权威，本地仅作迁移兜底
        val fromRime = try {
            if (com.kingzcheung.xime.rime.RimeEngine.isInitialized()) {
                com.kingzcheung.xime.rime.RimeEngine.getInstance()
                    .getUserConfigString("var/previously_selected_schema")
            } else null
        } catch (_: Throwable) {
            null
        }
        if (!fromRime.isNullOrBlank()) {
            // 回写 SharedPreferences 并置双写标记，之后本地优先
            prefs.edit()
                .putString(KEY_CURRENT_SCHEMA, fromRime)
                .putBoolean(KEY_CURRENT_SCHEMA_DUAL, true)
                .apply()
            return fromRime
        }
        val legacy = prefs.getString(KEY_CURRENT_SCHEMA, null)
        if (!legacy.isNullOrBlank()) return legacy
        return "wubi86"
    }

    fun setCurrentSchema(context: Context, schemaId: String) {
        // 双写：SharedPreferences 保证进程重建后不依赖 rime 即可恢复，
        // librime user.yaml 保持引擎侧状态一致（switchSchema 后由 librime 持久化）
        getPrefs(context).edit()
            .putString(KEY_CURRENT_SCHEMA, schemaId)
            .putBoolean(KEY_CURRENT_SCHEMA_DUAL, true)
            .apply()
        try {
            if (com.kingzcheung.xime.rime.RimeEngine.isInitialized()) {
                com.kingzcheung.xime.rime.RimeEngine.getInstance()
                    .setUserConfigString("var/previously_selected_schema", schemaId)
            }
        } catch (_: Throwable) {
        }
    }
    
    fun isDeploymentDone(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_DEPLOYMENT_DONE, false)
    }

    fun setDeploymentDone(context: Context, done: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_DEPLOYMENT_DONE, done).apply()
    }

    /**
     * 内置方案补齐已执行标记：新版本首次运行时把缺失的内置方案（如 t9_pinyin，
     * 老版本升级用户列表里没有）补进 schema_list 一次；之后用户在方案管理里
     * 移除内置方案是有效选择，getEnabledSchemas 不得再强行补回。
     */
    fun isBuiltinSchemasMerged(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_BUILTIN_SCHEMAS_MERGED, false)
    }

    fun setBuiltinSchemasMerged(context: Context, merged: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_BUILTIN_SCHEMAS_MERGED, merged).apply()
    }

    /**
     * 待合并的自造词快照标记：恢复备份时若引擎未就绪（冷启动直接进设置页），
     * 快照已落盘但无法调 `syncUserData()` 合并——由 IME 服务在引擎就绪后补做。
     */
    fun isPendingDictMerge(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_PENDING_DICT_MERGE, false)
    }

    fun setPendingDictMerge(context: Context, pending: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_PENDING_DICT_MERGE, pending).apply()
    }

    fun getDeploymentHash(context: Context): String {
        return getPrefs(context).getString(KEY_DEPLOYMENT_HASH, "") ?: ""
    }

    fun setDeploymentHash(context: Context, hash: String) {
        getPrefs(context).edit().putString(KEY_DEPLOYMENT_HASH, hash).apply()
    }

    /**
     * 用户已就「是否覆盖用户配置」做过决定的那份内置基线指纹（见
     * [UnifiedConfigFile.baselineHash]）；null 表示从未处理过。
     *
     * 用**内容指纹**而不是 versionCode：本项目的 versionCode 是硬编码常量，每次构建都一样，
     * 拿它当判据会导致「装了新版本却永远不提示覆盖」。指纹随内置配置内容变化，判据才成立。
     */
    fun getConfigBaseline(context: Context): String? {
        return getPrefs(context).getString(KEY_CONFIG_BASELINE, null)
    }

    fun setConfigBaseline(context: Context, hash: String) {
        getPrefs(context).edit().putString(KEY_CONFIG_BASELINE, hash).apply()
    }

    /**
     * 日志级别（设置 → 数据与同步 → 日志）。默认 [LogLevel.ERROR]：只记崩溃与错误。
     *
     * 返回 null 表示用户**从未在界面上设置过**，此时应由 `xime.yaml` 的
     * `logging.level` 决定（见 [LogLevelResolver]）。把「未设置」与「显式设为某级」
     * 区分开，才能既支持界面配置、又支持改配置文件。
     */
    fun getLogLevelOverride(context: Context): LogLevel? {
        val prefs = getPrefs(context)
        val raw = prefs.getString(KEY_LOG_LEVEL, null) ?: return null
        return runCatching { LogLevel.valueOf(raw) }.getOrNull()
    }

    fun setLogLevelOverride(context: Context, level: LogLevel) {
        getPrefs(context).edit().putString(KEY_LOG_LEVEL, level.name).apply()
    }

    /** 清除界面覆盖值，回落到 `xime.yaml` 配置。 */
    fun clearLogLevelOverride(context: Context) {
        getPrefs(context).edit().remove(KEY_LOG_LEVEL).apply()
    }

    /** 兼容旧布尔键：读取为 ERROR / OFF 两档。 */
    fun isVerboseLoggingEnabled(context: Context): Boolean {
        val prefs = getPrefs(context)
        if (prefs.contains(KEY_LOG_LEVEL)) {
            return getLogLevelOverride(context) != LogLevel.OFF
        }
        return prefs.getBoolean(KEY_VERBOSE_LOGGING, true)
    }

    fun setVerboseLoggingEnabled(context: Context, enabled: Boolean) {
        setLogLevelOverride(context, if (enabled) LogLevel.ERROR else LogLevel.OFF)
    }

    /**
     * 插件开发模式：开启后允许 adb 通道热安装插件（xipm dev，仅约束 release 包；
     * debug 包 debuggable 本就全量开放，门禁直接放行）。入口隐藏（设置 → 关于 →
     * 连点设备信息 7 次解锁），默认关闭；关闭时热安装 Activity 秒退，adb 无法注入
     * 插件代码。状态持久化（区别于解锁 flag），否则每次冷启动都要重敲一遍才能用
     * xipm dev。
     */
    fun isPluginDevModeEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_PLUGIN_DEV_MODE, false)
    }

    fun setPluginDevModeEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_PLUGIN_DEV_MODE, enabled).apply()
    }

    /** 按键坐标日志（相邻键纠错采集），默认关闭。 */
    fun isKeyTapLogEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_KEY_TAP_LOG, false)
    }

    fun setKeyTapLogEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_KEY_TAP_LOG, enabled).apply()
    }

    /**
     * 验证码自动填充：从通知栏收集验证码 → 候选栏 + 剪贴板。
     *
     * 默认**关闭**：该功能依赖「通知使用权」（可读所有通知，属高敏感权限），
     * 必须由用户显式授权并手动开启，不做默认开启。
     */
    fun isOtpAutofillEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_OTP_AUTOFILL, false)
    }

    /**
     * 一次性迁移标记：v3.2.61 起「验证码自动填充」由默认开启改为**默认关闭**
     * （依赖高敏感的通知使用权）。旧版本可能已在 prefs 里留下 true，
     * 启动时纠正一次并置位，避免出现「开关是开着的、但用户从没授权过」。
     */
    fun migrateOtpAutofillToOptInOnce(context: Context) {
        if (getPrefs(context).getBoolean(KEY_OTP_MIGRATED, false)) return
        getPrefs(context).edit()
            .putBoolean(KEY_OTP_AUTOFILL, false)
            .putBoolean(KEY_OTP_MIGRATED, true)
            .apply()
        com.kingzcheung.xime.service.otp.OtpCollector.enabled = false
    }

    /**
     * 「自动填充」是否开启（点进数字框自动填入）。**与收集开关独立**：
     * 关闭后仍会收集验证码到候选栏与剪贴板，只是不再自动往输入框填。默认开启。
     */
    fun isOtpAutoFillEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_OTP_AUTO_FILL, true)
    }

    fun setOtpAutoFillEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_OTP_AUTO_FILL, enabled).apply()
    }

    fun setOtpAutofillEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_OTP_AUTOFILL, enabled).apply()
        com.kingzcheung.xime.service.otp.OtpCollector.enabled = enabled
        if (!enabled) com.kingzcheung.xime.service.otp.OtpCollector.clear()
    }

    /** 智能纠错（相邻键纠错候选，默认关闭）。 */
    fun isCorrectorEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_CORRECTOR_ENABLED, false)
    }

    fun setCorrectorEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_CORRECTOR_ENABLED, enabled).apply()
    }

    fun isSetupCompleted(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_SETUP_COMPLETED, false)
    }

    fun setSetupCompleted(context: Context, completed: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_SETUP_COMPLETED, completed).apply()
    }

    fun getDarkMode(context: Context): Int {
        // 0 = 浅色, 1 = 深色, 2 = 跟随系统（默认）
        return getPrefs(context).getInt(KEY_DARK_MODE, defaultDarkMode)
    }
    
    fun setDarkMode(context: Context, mode: Int) {
        getPrefs(context).edit().putInt(KEY_DARK_MODE, mode).apply()
    }
    
    fun isSoundEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_SOUND_ENABLED, true)
    }
    
    fun setSoundEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_SOUND_ENABLED, enabled).apply()
    }

    /**
     * 是否显示按键按压气泡（键帽上方弹出的按键预览）。
     *
     * 默认开，与历史行为一致；关掉后键盘不再绘制任何按压气泡，滑动/长按提示气泡不受影响。
     */
    fun isPressBubbleEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_PRESS_BUBBLE_ENABLED, true)
    }

    fun setPressBubbleEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_PRESS_BUBBLE_ENABLED, enabled).apply()
    }
    
    fun getSoundVolume(context: Context): Int {
        return getPrefs(context).getInt(KEY_SOUND_VOLUME, 20)
    }
    
    fun setSoundVolume(context: Context, volume: Int) {
        getPrefs(context).edit().putInt(KEY_SOUND_VOLUME, volume).apply()
    }
    


    private const val KEY_HAPTIC_MODE = "haptic_mode"
    private const val KEY_HAPTIC_ON_KEYUP = "haptic_on_keyup"
    private const val KEY_VIBRATION_PRESS_DURATION = "vibration_press_duration"
    private const val KEY_VIBRATION_LONG_PRESS_DURATION = "vibration_long_press_duration"
    private const val KEY_VIBRATION_PRESS_AMPLITUDE = "vibration_press_amplitude"
    private const val KEY_VIBRATION_LONG_PRESS_AMPLITUDE = "vibration_long_press_amplitude"

    fun getHapticMode(context: Context): String {
        return getPrefs(context).getString(KEY_HAPTIC_MODE, "following_system") ?: "following_system"
    }

    fun setHapticMode(context: Context, mode: String) {
        getPrefs(context).edit().putString(KEY_HAPTIC_MODE, mode).apply()
    }

    fun isHapticOnKeyUp(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_HAPTIC_ON_KEYUP, false)
    }

    fun setHapticOnKeyUp(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_HAPTIC_ON_KEYUP, enabled).apply()
    }

    fun getVibrationPressDuration(context: Context): Int {
        return getPrefs(context).getInt(KEY_VIBRATION_PRESS_DURATION, 0)
    }

    fun setVibrationPressDuration(context: Context, duration: Int) {
        getPrefs(context).edit().putInt(KEY_VIBRATION_PRESS_DURATION, duration).apply()
    }

    fun getVibrationLongPressDuration(context: Context): Int {
        return getPrefs(context).getInt(KEY_VIBRATION_LONG_PRESS_DURATION, 0)
    }

    fun setVibrationLongPressDuration(context: Context, duration: Int) {
        getPrefs(context).edit().putInt(KEY_VIBRATION_LONG_PRESS_DURATION, duration).apply()
    }

    fun getVibrationPressAmplitude(context: Context): Int {
        return getPrefs(context).getInt(KEY_VIBRATION_PRESS_AMPLITUDE, 0)
    }

    fun setVibrationPressAmplitude(context: Context, amplitude: Int) {
        getPrefs(context).edit().putInt(KEY_VIBRATION_PRESS_AMPLITUDE, amplitude).apply()
    }

    fun getVibrationLongPressAmplitude(context: Context): Int {
        return getPrefs(context).getInt(KEY_VIBRATION_LONG_PRESS_AMPLITUDE, 0)
    }

    fun setVibrationLongPressAmplitude(context: Context, amplitude: Int) {
        getPrefs(context).edit().putInt(KEY_VIBRATION_LONG_PRESS_AMPLITUDE, amplitude).apply()
    }

    fun getKeyboardTheme(context: Context): String {
        return getPrefs(context).getString(KEY_KEYBOARD_THEME, defaultKeyboardTheme) ?: defaultKeyboardTheme
    }
    
    fun setKeyboardTheme(context: Context, themeId: String) {
        getPrefs(context).edit().putString(KEY_KEYBOARD_THEME, themeId).apply()
    }

    
    fun isPluginEnabled(context: Context, pluginId: String): Boolean {
        val prefs = getPrefs(context)
        val key = "plugin_enabled_$pluginId"
        
        if (prefs.contains(key)) {
            return prefs.getBoolean(key, false)
        }
        
        val pluginInfo = PluginManager.getAllInstallPlugins().find { it.id == pluginId }
        return pluginInfo?.enabled ?: true
    }
    
    fun setPluginEnabled(context: Context, pluginId: String, enabled: Boolean) {
        getPrefs(context).edit().putBoolean("plugin_enabled_$pluginId", enabled).apply()
    }
    
    fun isSmartPredictionEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_SMART_PREDICTION_ENABLED, false)
    }
    
    fun setSmartPredictionEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_SMART_PREDICTION_ENABLED, enabled).apply()
    }
    
    fun getPredictionModelRepo(context: Context): String {
        return getPrefs(context).getString(KEY_PREDICTION_MODEL_REPO, "https://www.modelscope.cn/models/bikeand/predictive-text-small") 
            ?: "https://www.modelscope.cn/models/bikeand/predictive-text-small"
    }
    
    fun setPredictionModelRepo(context: Context, repo: String) {
        getPrefs(context).edit().putString(KEY_PREDICTION_MODEL_REPO, repo).apply()
    }
    
    fun getPredictionSelectedModel(context: Context): String {
        return getPrefs(context).getString(KEY_PREDICTION_SELECTED_MODEL, "predictive-text-small")
            ?: "predictive-text-small"
    }
    
    fun setPredictionSelectedModel(context: Context, modelId: String) {
        getPrefs(context).edit().putString(KEY_PREDICTION_SELECTED_MODEL, modelId).apply()
    }

    /** 空格上屏联想候选：有联想候选时按空格键直接上屏第一个联想词（而非空格字符） */
    fun isSpaceCommitAssociationEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_SPACE_COMMIT_ASSOCIATION, false)
    }

    fun setSpaceCommitAssociationEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_SPACE_COMMIT_ASSOCIATION, enabled).apply()
    }

    /**
     * 联想模式：false = 连续联想（联想上屏后继续推理，可连续上屏），true = 单次联想（只推理一次）。
     * 默认连续（保持历史行为）。
     */
    fun isSingleAssociationMode(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_ASSOCIATION_SINGLE_MODE, false)
    }

    fun setAssociationSingleMode(context: Context, single: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_ASSOCIATION_SINGLE_MODE, single).apply()
    }
    
    fun isSttEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_STT_ENABLED, false)
    }
    
    fun setSttEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_STT_ENABLED, enabled).apply()
    }

    fun getSttOnlinePluginId(context: Context): String {
        return getPrefs(context).getString(KEY_STT_ONLINE_PLUGIN_ID, "") ?: ""
    }

    fun setSttOnlinePluginId(context: Context, pluginId: String) {
        getPrefs(context).edit().putString(KEY_STT_ONLINE_PLUGIN_ID, pluginId).apply()
    }

    /** 语音转文本是否使用本地（离线）识别引擎。 */
    fun isSttUseLocal(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_STT_USE_LOCAL, false)
    }

    fun setSttUseLocal(context: Context, useLocal: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_STT_USE_LOCAL, useLocal).apply()
    }

    /**
     * 语音结束后是否保持识别引擎常驻（不随会话结束销毁）。
     * 开启后闲置一段时间再使用无需重新加载引擎，"开始聆听"响应快。
     * 仅本地（离线）模式生效：模型本就常驻 :asr 进程，保留 wrapper 代价极小；
     * 在线插件常驻需保持 WebSocket 长连接（耗电、占用服务端资源），不提供常驻。
     */
    fun isSttKeepEngineAlive(context: Context): Boolean {
        return isSttUseLocal(context) &&
            getPrefs(context).getBoolean(KEY_STT_KEEP_ENGINE_ALIVE, false)
    }

    fun setSttKeepEngineAlive(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_STT_KEEP_ENGINE_ALIVE, enabled).apply()
    }

    // ---- 同步/备份：参与的词库方案选择（空 = 同步与备份均不可用） ----

    /** 参与「词条同步 / 完整备份」的输入方案 schemaId 集合；空集表示未选择、功能不可用。 */
    fun getBackupSchemas(context: Context): Set<String> {
        val raw = getPrefs(context).getString("backup_schemas", "") ?: ""
        return raw.split(",").map { it.trim() }.filter { it.isNotBlank() }.toSet()
    }

    fun setBackupSchemas(context: Context, schemaIds: Set<String>) {
        getPrefs(context).edit()
            .putString("backup_schemas", schemaIds.filter { it.isNotBlank() }.sorted().joinToString(","))
            .apply()
    }

    // ---- 插件网络授权（per plugin per host） ----

    /** 插件已获用户授权的域名集合。 */
    fun getPluginAuthorizedHosts(context: Context, pluginId: String): Set<String> {
        val raw = getPrefs(context).getString("plugin_net_auth_$pluginId", "") ?: ""
        return raw.split(",").map { it.trim() }.filter { it.isNotBlank() }.toSet()
    }

    /** 授权插件访问指定域名。 */
    fun authorizePluginHost(context: Context, pluginId: String, host: String) {
        val hosts = getPluginAuthorizedHosts(context, pluginId) + host
        val pending = getPluginPendingHosts(context, pluginId) - host
        getPrefs(context).edit()
            .putString("plugin_net_auth_$pluginId", hosts.joinToString(","))
            .putString("plugin_net_pending_$pluginId", pending.joinToString(","))
            .apply()
    }

    /** 撤销插件对指定域名的授权。 */
    fun revokePluginHost(context: Context, pluginId: String, host: String) {
        val hosts = getPluginAuthorizedHosts(context, pluginId) - host
        getPrefs(context).edit()
            .putString("plugin_net_auth_$pluginId", hosts.joinToString(","))
            .apply()
    }

    /** 插件运行中被拒绝访问、待用户授权的域名集合（供 UI 显眼展示并引导授权）。 */
    fun getPluginPendingHosts(context: Context, pluginId: String): Set<String> {
        val raw = getPrefs(context).getString("plugin_net_pending_$pluginId", "") ?: ""
        return raw.split(",").map { it.trim() }.filter { it.isNotBlank() }.toSet()
    }

    /** 记录插件运行中被拒绝访问的域名（去重；返回 true 表示首次记录）。 */
    fun addPluginPendingHost(context: Context, pluginId: String, host: String): Boolean {
        val pending = getPluginPendingHosts(context, pluginId)
        if (host in pending) return false
        getPrefs(context).edit()
            .putString("plugin_net_pending_$pluginId", (pending + host).joinToString(","))
            .apply()
        return true
    }

    /** 清除插件的全部待授权记录。 */
    fun clearPluginPendingHosts(context: Context, pluginId: String) {
        getPrefs(context).edit().putString("plugin_net_pending_$pluginId", "").apply()
    }

    /**
     * 卸载插件时清空它的全部持久化痕迹：网络授权、待授权、插件配置。
     *
     * 不清的话「卸载」并没有真正撤销授权——重新安装同 id 的包（哪怕是来源不明的 xipk）
     * 会直接继承原插件的已授权域名与配置，用户以为已经清干净了。
     */
    fun clearPluginPersistence(context: Context, pluginId: String) {
        getPrefs(context).edit()
            .remove("plugin_net_auth_$pluginId")
            .remove("plugin_net_pending_$pluginId")
            .apply()
        // 插件配置是独立 SharedPreferences 文件（见 PluginConfigStoreImpl）
        runCatching { context.deleteSharedPreferences("plugin_cfg_$pluginId") }
    }
    
    /** 横屏时是否使用分体键盘，默认关闭，由用户按需开启。 */
    fun isLandscapeSplitKeyboardEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_LANDSCAPE_SPLIT_KEYBOARD_ENABLED, false)
    }

    fun setLandscapeSplitKeyboardEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_LANDSCAPE_SPLIT_KEYBOARD_ENABLED, enabled).apply()
    }

    /**
     * rime installation.yaml 的稳定安装 id（宿主接管生成）：
     * 部署会删除 installation.yaml，词库同步前以本 id 重建，保证同步快照
     * 目录（sync/<installation_id>/）不随部署轮换。
     */
    fun getRimeInstallationId(context: Context): String {
        val prefs = getPrefs(context)
        prefs.getString(KEY_RIME_INSTALLATION_ID, null)?.let { return it }
        val id = java.util.UUID.randomUUID().toString()
        prefs.edit().putString(KEY_RIME_INSTALLATION_ID, id).apply()
        return id
    }

    /** 上次词库同步完成时间（毫秒时间戳，0=从未同步）。 */
    fun getLastRimeSyncAt(context: Context): Long =
        getPrefs(context).getLong(KEY_LAST_RIME_SYNC_AT, 0L)

    fun setLastRimeSyncAt(context: Context, at: Long) {
        getPrefs(context).edit().putLong(KEY_LAST_RIME_SYNC_AT, at).apply()
    }

    /** 自动备份周期的用户覆盖值（小时）；null=未设置(回退 xime.yaml)，0=关闭自动备份。 */
    fun getAutoBackupIntervalHours(context: Context): Int? {
        val p = getPrefs(context)
        return if (p.contains("auto_backup_interval_hours")) p.getInt("auto_backup_interval_hours", 24) else null
    }

    fun setAutoBackupIntervalHours(context: Context, hours: Int) {
        getPrefs(context).edit().putInt("auto_backup_interval_hours", hours).apply()
    }

    /** 上次生成完整备份包的时间（云端立即备份或本地导出成功时更新；毫秒时间戳，0=从未）。 */
    fun getLastBackupAt(context: Context): Long =
        getPrefs(context).getLong(KEY_LAST_BACKUP_AT, 0L)

    fun setLastBackupAt(context: Context, at: Long) {
        getPrefs(context).edit().putLong(KEY_LAST_BACKUP_AT, at).apply()
    }

    /**
     * 最近一次云端词条同步的失败原因（null=没有未消除的失败；成功后清空）。
     *
     * 目的：失败不再只是 snackbar 一闪而过——回到「同步与备份」页仍能看到"上次失败 + 重试"。
     */
    fun getLastSyncError(context: Context): String? =
        getPrefs(context).getString(KEY_LAST_SYNC_ERROR, null)

    /** 失败发生时间（毫秒；0=无）。 */
    fun getLastSyncErrorAt(context: Context): Long =
        getPrefs(context).getLong(KEY_LAST_SYNC_ERROR_AT, 0L)

    fun setLastSyncError(context: Context, message: String?) =
        setOpError(context, KEY_LAST_SYNC_ERROR, KEY_LAST_SYNC_ERROR_AT, message)

    /** 最近一次云端完整备份的失败原因（语义同 [getLastSyncError]）。 */
    fun getLastBackupError(context: Context): String? =
        getPrefs(context).getString(KEY_LAST_BACKUP_ERROR, null)

    fun getLastBackupErrorAt(context: Context): Long =
        getPrefs(context).getLong(KEY_LAST_BACKUP_ERROR_AT, 0L)

    fun setLastBackupError(context: Context, message: String?) =
        setOpError(context, KEY_LAST_BACKUP_ERROR, KEY_LAST_BACKUP_ERROR_AT, message)

    private fun setOpError(context: Context, key: String, atKey: String, message: String?) {
        val editor = getPrefs(context).edit()
        if (message.isNullOrBlank()) {
            editor.remove(key).remove(atKey)
        } else {
            editor.putString(key, message).putLong(atKey, System.currentTimeMillis())
        }
        editor.apply()
    }
    
    /**
     * 键盘高度存取应使用的「方向口径」（true = 横屏键 `keyboard_height_dp_landscape`）。
     *
     * 原则上只按屏幕方向取键，**不区分悬浮/非悬浮**：横屏悬浮是独立的卡片形态，
     * 需要与竖屏各自一套高度（复用竖屏高度会让横屏卡片过高/重置落点错误）。
     * 渲染侧（见 KeyboardContent 的 orientationHeight）与调节读写侧一律走本方法，
     * 两侧口径必须一致，否则会出现「调了没反应」。
     */
    fun isLandscapeKeyboardHeightKey(context: Context): Boolean {
        val config = context.resources.configuration
        return config.screenWidthDp > config.screenHeightDp
    }

    fun getKeyboardHeightDp(context: Context): Int {
        return getKeyboardHeightDp(context, false)
    }
    fun getKeyboardHeightDp(context: Context, isLandscape: Boolean): Int {
        return getKeyboardHeightDp(context, isLandscape, false)
    }
    /**
     * 读取键盘高度（dp）。键按 **方向 × 悬浮** 四套完全独立：
     *  - 竖屏非悬浮 / 横屏非悬浮 / 竖屏悬浮 / 横屏悬浮
     * 横屏悬浮是卡片形态（约屏宽 38%），与非悬浮全宽键盘的可用高度完全不同，
     * 共用一套数值必然互相干扰（表现为「调横屏悬浮，竖屏的调节器被唤醒」）。
     *
     * 悬浮键没有历史值时回退到同方向的非悬浮值（首版悬浮默认和非悬浮一致），
     * 之后两者各自独立演进，不再互相覆盖。
     */
    fun getKeyboardHeightDp(context: Context, isLandscape: Boolean, isFloating: Boolean): Int {
        val key = when {
            isFloating && isLandscape -> KEY_KEYBOARD_HEIGHT_DP_FLOATING_LANDSCAPE
            isFloating -> KEY_KEYBOARD_HEIGHT_DP_FLOATING
            isLandscape -> KEY_KEYBOARD_HEIGHT_DP_LANDSCAPE
            else -> KEY_KEYBOARD_HEIGHT_DP
        }
        val stored = getPrefs(context).getInt(key, -1)
        if (stored > 0) return stored
        if (isFloating) {
            // 悬浮键首次使用：继承同方向非悬浮值作为起点（不做跨方向回退，
            // 竖屏高度放到横屏必然超出屏幕），此后两者独立
            val baseKey = if (isLandscape) KEY_KEYBOARD_HEIGHT_DP_LANDSCAPE else KEY_KEYBOARD_HEIGHT_DP
            val base = getPrefs(context).getInt(baseKey, -1)
            if (base > 0) return base
        }
        return getDefaultKeyboardHeightDp(context, isLandscape)
    }
    fun setKeyboardHeightDp(context: Context, heightDp: Int, isLandscape: Boolean = false) {
        setKeyboardHeightDp(context, heightDp, isLandscape, false)
    }
    /** 写入键盘高度（dp）：键选择规则与 getKeyboardHeightDp 完全一致 */
    fun setKeyboardHeightDp(
        context: Context,
        heightDp: Int,
        isLandscape: Boolean,
        isFloating: Boolean,
    ) {
        val key = when {
            isFloating && isLandscape -> KEY_KEYBOARD_HEIGHT_DP_FLOATING_LANDSCAPE
            isFloating -> KEY_KEYBOARD_HEIGHT_DP_FLOATING
            isLandscape -> KEY_KEYBOARD_HEIGHT_DP_LANDSCAPE
            else -> KEY_KEYBOARD_HEIGHT_DP
        }
        getPrefs(context).edit().putInt(key, heightDp).apply()
    }

    fun getDefaultKeyboardHeightDp(context: Context, isLandscape: Boolean = false): Int {
        val config = context.resources.configuration
        // 竖屏 / 横屏默认值都以「竖屏长边（maxOf 宽高）」为基数，与当前实际方向无关。
        // 此前竖屏分支用 config.screenHeightDp——横屏时该值是短边（如 412），
        // 竖屏默认 = 412×35% = 144，远小于竖屏应有的 915×35%=320，表现为
        // 「竖屏恢复默认数值被横屏影响」。改为固定长边后，竖屏永远基于长边计算，
        // 横屏也用长边（横屏短边随宽高比/系统栏波动大，长边是设备稳定值，
        // 且与悬浮模式 fallback（portraitScreenHeightDp × 百分比）语义一致），
        // 两方向互不干扰。
        val portraitHeightDp = maxOf(config.screenWidthDp, config.screenHeightDp)
        val percent = if (isLandscape) DEFAULT_KEYBOARD_HEIGHT_PERCENT_LANDSCAPE
            else DEFAULT_KEYBOARD_HEIGHT_PERCENT
        return portraitHeightDp * percent / 100
    }

    /**
     * 「方向 × 悬浮」四套口径各自的默认高度（重置按钮落点）。
     * 横屏悬浮的卡片是竖屏形态、高度基准是竖屏长边（与横屏非悬浮同一百分比），
     * 渲染时再乘 CARD_SCALE 缩放，实际可见高度更小；此处默认即用同方向口径的默认值。
     */
    fun getKeyboardHeightDefaultsFor(
        context: Context,
        isLandscape: Boolean,
        isFloating: Boolean,
    ): Int = getDefaultKeyboardHeightDp(context, isLandscape)


    // ── 键盘尺寸三件套（高度 / 底部留白 / 左右边距）一律按「方向 × 悬浮」四套独立保存 ──
    // 用户要求：键盘的大小完全分开保存，互不影响。此前只有高度分了四套，
    // bottomPadding / marginStart / marginEnd 是全局单键 —— 横屏悬浮调一次就把
    // 竖屏非悬浮的值一起改掉（表现为「竖屏的默认值被横屏影响」）。
    // 键名后缀规则与高度键完全一致："" / "_landscape" / "_floating" / "_floating_landscape"。
    private fun sizeKeySuffix(isLandscape: Boolean, isFloating: Boolean): String = when {
        isFloating && isLandscape -> "_floating_landscape"
        isFloating -> "_floating"
        isLandscape -> "_landscape"
        else -> ""
    }

    private const val KEY_KEYBOARD_BOTTOM_PADDING_DP = "keyboard_bottom_padding_dp"
    private const val DEFAULT_KEYBOARD_BOTTOM_PADDING_DP = 0

    fun getKeyboardBottomPaddingDp(
        context: Context,
        isLandscape: Boolean = false,
        isFloating: Boolean = false,
    ): Int = getPrefs(context).getInt(
        KEY_KEYBOARD_BOTTOM_PADDING_DP + sizeKeySuffix(isLandscape, isFloating),
        DEFAULT_KEYBOARD_BOTTOM_PADDING_DP,
    )

    fun setKeyboardBottomPaddingDp(
        context: Context,
        paddingDp: Int,
        isLandscape: Boolean = false,
        isFloating: Boolean = false,
    ) {
        getPrefs(context).edit()
            .putInt(KEY_KEYBOARD_BOTTOM_PADDING_DP + sizeKeySuffix(isLandscape, isFloating), paddingDp)
            .apply()
    }
    /** 键盘左边距（dp）：>0 时键盘左缘内收（宽度调节；左右独立，可整体偏移）。 */
    private const val KEY_KEYBOARD_MARGIN_START_DP = "keyboard_margin_start_dp"
    /** 键盘右边距（dp）。 */
    private const val KEY_KEYBOARD_MARGIN_END_DP = "keyboard_margin_end_dp"

    fun getKeyboardMarginStartDp(
        context: Context,
        isLandscape: Boolean = false,
        isFloating: Boolean = false,
    ): Int = getPrefs(context).getInt(
        KEY_KEYBOARD_MARGIN_START_DP + sizeKeySuffix(isLandscape, isFloating), 0,
    )
    fun setKeyboardMarginStartDp(
        context: Context,
        marginDp: Int,
        isLandscape: Boolean = false,
        isFloating: Boolean = false,
    ) {
        getPrefs(context).edit()
            .putInt(KEY_KEYBOARD_MARGIN_START_DP + sizeKeySuffix(isLandscape, isFloating), marginDp)
            .apply()
    }
    fun getKeyboardMarginEndDp(
        context: Context,
        isLandscape: Boolean = false,
        isFloating: Boolean = false,
    ): Int = getPrefs(context).getInt(
        KEY_KEYBOARD_MARGIN_END_DP + sizeKeySuffix(isLandscape, isFloating), 0,
    )
    fun setKeyboardMarginEndDp(
        context: Context,
        marginDp: Int,
        isLandscape: Boolean = false,
        isFloating: Boolean = false,
    ) {
        getPrefs(context).edit()
            .putInt(KEY_KEYBOARD_MARGIN_END_DP + sizeKeySuffix(isLandscape, isFloating), marginDp)
            .apply()
    }

    fun isSchemaImportWarningDismissed(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_SCHEMA_IMPORT_WARNING_DISMISSED, false)
    }

    fun setSchemaImportWarningDismissed(context: Context, dismissed: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_SCHEMA_IMPORT_WARNING_DISMISSED, dismissed).apply()
    }

    // ── 悬浮键盘设置 ──

    private const val KEY_FLOATING_MODE = "floating_mode"
    private const val KEY_FLOATING_MODE_LANDSCAPE = "floating_mode_landscape"
    private const val KEY_FLOATING_OFFSET_X = "floating_offset_x"
    private const val KEY_FLOATING_OFFSET_X_LANDSCAPE = "floating_offset_x_landscape"
    private const val KEY_FLOATING_OFFSET_Y = "floating_offset_y"
    private const val KEY_FLOATING_OFFSET_Y_LANDSCAPE = "floating_offset_y_landscape"

    fun isFloatingMode(context: Context, isLandscape: Boolean = false): Boolean {
        val key = if (isLandscape) KEY_FLOATING_MODE_LANDSCAPE else KEY_FLOATING_MODE
        return getPrefs(context).getBoolean(key, false)
    }

    fun setFloatingMode(context: Context, enabled: Boolean, isLandscape: Boolean = false) {
        val key = if (isLandscape) KEY_FLOATING_MODE_LANDSCAPE else KEY_FLOATING_MODE
        getPrefs(context).edit().putBoolean(key, enabled).apply()
    }

    fun getFloatingOffsetX(context: Context, isLandscape: Boolean = false): Int {
        val key = if (isLandscape) KEY_FLOATING_OFFSET_X_LANDSCAPE else KEY_FLOATING_OFFSET_X
        return getPrefs(context).getInt(key, 0)
    }

    fun setFloatingOffsetX(context: Context, offset: Int, isLandscape: Boolean = false) {
        val key = if (isLandscape) KEY_FLOATING_OFFSET_X_LANDSCAPE else KEY_FLOATING_OFFSET_X
        getPrefs(context).edit().putInt(key, offset).apply()
    }

    fun getFloatingOffsetY(context: Context, isLandscape: Boolean = false): Int {
        val key = if (isLandscape) KEY_FLOATING_OFFSET_Y_LANDSCAPE else KEY_FLOATING_OFFSET_Y
        return getPrefs(context).getInt(key, 0)
    }

    fun setFloatingOffsetY(context: Context, offset: Int, isLandscape: Boolean = false) {
        val key = if (isLandscape) KEY_FLOATING_OFFSET_Y_LANDSCAPE else KEY_FLOATING_OFFSET_Y
        getPrefs(context).edit().putInt(key, offset).apply()
    }

    fun getPageSize(context: Context): Int {
        return getPrefs(context).getInt(KEY_PAGE_SIZE, DEFAULT_PAGE_SIZE)
    }

    fun setPageSize(context: Context, pageSize: Int) {
        getPrefs(context).edit().putInt(KEY_PAGE_SIZE, pageSize).apply()
    }

    const val DEFAULT_CANDIDATE_TEXT_SIZE = 19

    fun getCandidateTextSize(context: Context): Int {
        return getPrefs(context).getInt(KEY_CANDIDATE_TEXT_SIZE, DEFAULT_CANDIDATE_TEXT_SIZE)
    }

    fun setCandidateTextSize(context: Context, size: Int) {
        getPrefs(context).edit().putInt(KEY_CANDIDATE_TEXT_SIZE, size).apply()
    }

    // ── 方案市场「已安装」的持久记录 ──
    // 记录用户通过市场主动安装过的方案 id；与本地文件存在性解耦（方案可能仅作为依赖落盘，
    // 文件存在不代表用户装过它），且跨重启保持。
    fun getInstalledMarketIds(context: Context): Set<String> =
        getPrefs(context).getStringSet(KEY_INSTALLED_MARKET_IDS, emptySet())?.toSet() ?: emptySet()

    fun addInstalledMarketId(context: Context, id: String) {
        val cur = getInstalledMarketIds(context).toMutableSet()
        if (cur.add(id)) {
            getPrefs(context).edit().putStringSet(KEY_INSTALLED_MARKET_IDS, cur).apply()
        }
    }

    fun removeInstalledMarketId(context: Context, id: String) {
        val cur = getInstalledMarketIds(context).toMutableSet()
        if (cur.remove(id)) {
            getPrefs(context).edit().putStringSet(KEY_INSTALLED_MARKET_IDS, cur).apply()
        }
    }

    const val KEY_CLIPBOARD_SYNC_ENABLED = "clipboard_sync_enabled"
    const val KEY_CLIPBOARD_SYNC_PLUGIN_ID = "clipboard_sync_plugin_id"
    const val KEY_CLIPBOARD_BACKUP_ENABLED = "backup_clipboard_enabled"

    fun isClipboardBackupEnabled(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_CLIPBOARD_BACKUP_ENABLED, ClipboardCloudPolicy.DEFAULT_BACKUP_ENABLED)

    fun setClipboardBackupEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_CLIPBOARD_BACKUP_ENABLED, enabled).apply()
    }

    fun isClipboardSyncEnabled(context: Context): Boolean {
        val savedEnabled = getPrefs(context).getBoolean(KEY_CLIPBOARD_SYNC_ENABLED, false)
        return ClipboardCloudPolicy.isLegacyRealtimeSyncEnabled(savedEnabled)
    }

    fun setClipboardSyncEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_CLIPBOARD_SYNC_ENABLED, enabled).apply()
    }

    fun getClipboardSyncPluginId(context: Context): String {
        return getPrefs(context).getString(KEY_CLIPBOARD_SYNC_PLUGIN_ID, "") ?: ""
    }

    fun setClipboardSyncPluginId(context: Context, pluginId: String) {
        getPrefs(context).edit().putString(KEY_CLIPBOARD_SYNC_PLUGIN_ID, pluginId).apply()
    }

    // ── 剪贴板图片（Phase 2：采集开关 + 单张上限可配） ──────────────

    /** 是否采集复制到剪贴板的图片（默认开，见 docs/clipboard-image-plan.md 决策 D1）。 */
    const val KEY_CLIPBOARD_IMAGE_CAPTURE = "clipboard_image_capture"

    private const val KEY_CLIPBOARD_IMAGE_MAX_MB = "clipboard_image_max_mb"

    /** 单张上限可选项区间（设置页滑块与读取校验共用，避免脏值导致滑块越界）。 */
    val CLIPBOARD_IMAGE_MAX_MB_RANGE = 1..20

    fun isClipboardImageCaptureEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_CLIPBOARD_IMAGE_CAPTURE, true)
    }

    fun setClipboardImageCaptureEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_CLIPBOARD_IMAGE_CAPTURE, enabled).apply()
    }

    /**
     * 单张图片上限（MB），默认 [ClipboardImageStore.MAX_IMAGE_BYTES]。
     * 其余限制（最长边/保留数量/总容量）为内置常量，不提供设置项。
     */
    fun getClipboardImageMaxMb(context: Context): Int {
        val default = (ClipboardImageStore.MAX_IMAGE_BYTES / 1024 / 1024).toInt()
        return getPrefs(context).getInt(KEY_CLIPBOARD_IMAGE_MAX_MB, default)
            .coerceIn(CLIPBOARD_IMAGE_MAX_MB_RANGE)
    }

    fun setClipboardImageMaxMb(context: Context, mb: Int) {
        getPrefs(context).edit()
            .putInt(KEY_CLIPBOARD_IMAGE_MAX_MB, mb.coerceIn(CLIPBOARD_IMAGE_MAX_MB_RANGE))
            .apply()
    }

    const val KEY_BACKUP_PLUGIN_ID = "backup_plugin_id"

    fun getBackupPluginId(context: Context): String {
        return getPrefs(context).getString(KEY_BACKUP_PLUGIN_ID, "") ?: ""
    }

    fun setBackupPluginId(context: Context, pluginId: String) {
        getPrefs(context).edit().putString(KEY_BACKUP_PLUGIN_ID, pluginId).apply()
    }

    // ── 键盘布局市场：当前已应用的布局 ──────────────────────────

    private const val KEY_APPLIED_LAYOUT_ID = "applied_layout_id"
    private const val KEY_APPLIED_LAYOUT_VERSION = "applied_layout_version"
    private const val KEY_APPLIED_LAYOUT_FILES = "applied_layout_files"

    /** 已应用布局的 id（空表示未应用任何市场布局）。 */
    fun getAppliedLayoutId(context: Context): String =
        getPrefs(context).getString(KEY_APPLIED_LAYOUT_ID, "") ?: ""

    /** 已应用布局的版本（用于「有更新」提示）。 */
    fun getAppliedLayoutVersion(context: Context): String =
        getPrefs(context).getString(KEY_APPLIED_LAYOUT_VERSION, "") ?: ""

    /** 已应用布局释放到 rime 的相对文件清单（恢复默认时回收）。 */
    fun getAppliedLayoutFiles(context: Context): List<String> {
        val raw = getPrefs(context).getString(KEY_APPLIED_LAYOUT_FILES, "") ?: ""
        return raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun setAppliedLayout(context: Context, id: String, version: String, files: List<String>) {
        getPrefs(context).edit()
            .putString(KEY_APPLIED_LAYOUT_ID, id)
            .putString(KEY_APPLIED_LAYOUT_VERSION, version)
            .putString(KEY_APPLIED_LAYOUT_FILES, files.joinToString("\n"))
            .apply()
    }

    fun clearAppliedLayout(context: Context) {
        getPrefs(context).edit()
            .remove(KEY_APPLIED_LAYOUT_ID)
            .remove(KEY_APPLIED_LAYOUT_VERSION)
            .remove(KEY_APPLIED_LAYOUT_FILES)
            .apply()
    }
}

/**
 * 长按「直接上屏角标」开关的可观察镜像。
 *
 * 键盘是常驻进程、输入法视图不会因为设置页开关变化而重建；若按键只在组合时
 * `remember` 读一次 SharedPreferences，用户关掉开关后长按仍会走上屏角标。
 * 这里用一个 Compose 状态做单一真源：设置页写入时同步更新，按键读它即自动重组。
 */
object LongPressDirectCommitState {

    /** 当前是否启用（Compose 可观察）。 */
    val enabled = androidx.compose.runtime.mutableStateOf(false)

    private var initialized = false

    /** 设置备份写回 SharedPreferences 后同步键盘正在观察的镜像。 */
    internal fun applyRestoredValue(value: Boolean) {
        initialized = true
        enabled.value = value
    }

    /** 首次读取时用持久化值初始化；之后以 [enabled] 为准。 */
    fun ensureInitialized(context: android.content.Context) {
        if (initialized) return
        initialized = true
        enabled.value = SettingsPreferences.isLongPressDirectCommit(context)
    }

}
