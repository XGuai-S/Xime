package com.kingzcheung.xime.plugin

import com.kingzcheung.xime.RepoFiles
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 插件系统本轮三项修复的接线回归。
 *
 * 1. **配置值自动授权不得全表扫描**：插件有 `host.config.set(key, value)` 任意写配置的能力。
 *    旧实现遍历 configStore 所有键，恶意插件把 `https://evil.com` 塞进任意字段，
 *    用户在设置页点一次「保存」就静默授权——等于绕过「用户显式授权」。
 * 2. **空闲回收后要能复活**：`reclaimIdlePlugins` 卸载实例后不会自动 relaunch，
 *    而 `getPluginInstance` 只读表 → 一次误回收 = 本次进程内长期失效（表情空/ASR 降级）。
 * 3. **网络回调不得阻塞 OkHttp 线程**：SSE/WS 回调在 OkHttp 读线程直接调用，
 *    同步等待最多 5s 会让心跳发不出去、事件堆积。
 */
class PluginRuntimeHardeningTest {

    private val configForm by lazy {
        RepoFiles.file("src/main/java/com/kingzcheung/xime/ui/settings/PluginConfigFormScreen.kt").readText()
    }
    private val manager by lazy {
        RepoFiles.file("plugin-core/src/main/java/com/kingzcheung/xime/plugin/core/runtime/PluginManager.kt").readText()
    }
    private val runtime by lazy {
        RepoFiles.file("plugin-core/src/main/java/com/kingzcheung/xime/plugin/core/js/JsScriptRuntime.kt").readText()
    }
    private val extensionManager by lazy {
        RepoFiles.file("src/main/java/com/kingzcheung/xime/plugin/ExtensionManager.kt").readText()
    }
    private val speechManager by lazy {
        RepoFiles.file("src/main/java/com/kingzcheung/xime/speech/SpeechRecognitionManager.kt").readText()
    }
    private val speechSettings by lazy {
        RepoFiles.file("src/main/java/com/kingzcheung/xime/ui/settings/SpeechToTextSettingsScreen.kt").readText()
    }
    private val lifecycleManager by lazy {
        RepoFiles.file("plugin-core/src/main/java/com/kingzcheung/xime/plugin/core/runtime/lifecycle/PluginLifecycleManager.kt").readText()
    }
    private val pluginManagerRuntime by lazy {
        RepoFiles.file("plugin-core/src/main/java/com/kingzcheung/xime/plugin/core/runtime/PluginManager.kt").readText()
    }

    @Test
    fun `自动授权只扫描表单可见字段`() {
        val start = configForm.indexOf("fun autoAuthorizeConfiguredHosts()")
        assertTrue("找不到 autoAuthorizeConfiguredHosts", start >= 0)
        val body = configForm.substring(start).substringBefore("\n    @Composable")
        assertFalse(
            "不得遍历 configStore 全部键（插件可自行写入任意键）",
            "configStore.keys()" in body,
        )
        assertTrue("必须遍历表单声明的字段", "fields.forEach" in body)
        assertTrue("必须限定输入类字段", "UiNodeType.TEXT" in body)
    }

    @Test
    fun `host authorization happens on explicit save rather than each keystroke`() {
        val persistStart = configForm.indexOf("fun persist()")
        val persistEnd = configForm.indexOf("\n    when (field.type)", persistStart)
        assertTrue(persistStart >= 0 && persistEnd > persistStart)
        val persistBody = configForm.substring(persistStart, persistEnd)
        assertTrue("字段输入仍需立即保存配置", "configStore.set(key, value)" in persistBody)
        assertFalse("逐字输入不得写入网络授权", "authorizePluginHost" in persistBody)

        val saveStart = configForm.indexOf("fun saveButton()")
        val saveEnd = configForm.indexOf("if (embedded)", saveStart)
        assertTrue(saveStart >= 0 && saveEnd > saveStart)
        assertTrue("用户显式点击保存时仍需授权最终配置域名", "autoAuthorizeConfiguredHosts()" in configForm.substring(saveStart, saveEnd))
    }

    @Test
    fun `实例缺失时异步补加载`() {
        val start = manager.indexOf("fun getPluginInstance(")
        assertTrue("找不到 getPluginInstance", start >= 0)
        val body = manager.substring(start).substringBefore("\n    fun ")
        assertTrue("实例缺失必须触发补加载", "relaunchIfEnabled(pluginId)" in body)
        assertTrue("必须有补加载实现", "private fun relaunchIfEnabled(" in manager)
        // 必须校验插件仍启用，不能把已禁用的拉起来
        assertTrue("必须校验 enabled", "getPluginById(pluginId)?.enabled == true" in manager)
        // 并发保护
        assertTrue("必须有并发去重", "relaunching.putIfAbsent" in manager)
    }

    @Test
    fun `ASR preload waits for an enabled reclaimed plugin to reload`() {
        val idsStart = extensionManager.indexOf("fun getEnabledAsrPluginIds(")
        assertTrue("enabled ASR ids must come from the registry", idsStart >= 0)
        val idsBody = extensionManager.substring(idsStart).substringBefore("\n\n    fun ")
        assertTrue("ASR ids must filter installed plugins by category", "getEnabledPluginsByCategory(context, PluginCategory.ASR)" in idsBody)

        val pluginsStart = extensionManager.indexOf("fun getEnabledAsrPlugins(")
        assertTrue(pluginsStart >= 0)
        val pluginsBody = extensionManager.substring(pluginsStart).substringBefore("\n\n    fun ")
        assertTrue("a missing instance should trigger the existing async recovery path", "PluginManager.getPluginInstance(pluginId)" in pluginsBody)

        val backendStart = speechManager.indexOf("private fun createOnlineAsrBackend()")
        assertTrue("online ASR backend creation must remain present", backendStart >= 0)
        val backendBody = speechManager.substring(backendStart).substringBefore("\n    private fun ")
        val ensureIndex = backendBody.indexOf("PluginManager.ensurePluginLoaded(resolvedId)")
        val instanceIndex = backendBody.indexOf("PluginManager.getPluginInstance(resolvedId)")
        assertTrue("backend preload must run off the main path and await recovery", "runBlocking" in backendBody)
        assertTrue("must ensure-load before looking up the instance", ensureIndex >= 0 && instanceIndex > ensureIndex)

        val ensureStart = lifecycleManager.indexOf("suspend fun ensurePluginLoaded(")
        assertTrue(ensureStart >= 0)
        val ensureBody = lifecycleManager.substring(ensureStart).substringBefore("\n    private fun ")
        assertTrue("ensure-load must use the existing per-plugin lifecycle lock", "lockFor(pluginId).withLock" in ensureBody)
        assertTrue("disabled plugins must not be recovered", "pluginRegistry.getPluginById(pluginId)?.enabled != true" in ensureBody)
        assertTrue("missing enabled instances must be loaded", "launchSinglePlugin(pluginId)" in ensureBody)

        assertTrue("PluginManager must expose the ensure-load wrapper", "lifecycleManager.ensurePluginLoaded(pluginId)" in pluginManagerRuntime)

        val selectStart = speechSettings.indexOf("onProviderSelect = { provider ->")
        assertTrue("ASR provider selector must exist", selectStart >= 0)
        val selectBody = speechSettings.substring(selectStart).substringBefore("onManagePlugins =")
        val registryEnable = selectBody.indexOf("PluginManager.setPluginEnabled(provider.id, true)")
        val preferenceEnable = selectBody.indexOf("SettingsPreferences.setPluginEnabled(context, provider.id, true)")
        assertTrue("explicitly selected ASR plugin must be enabled in registry before preference and launch", registryEnable >= 0 && preferenceEnable > registryEnable)
    }

    /** 截取 dispatchCallback 方法体（到下一个同级方法/注释块为止）。 */
    private fun dispatchCallbackBody(): String {
        val start = runtime.indexOf("private fun dispatchCallback(")
        assertTrue("找不到 dispatchCallback", start >= 0)
        val rest = runtime.substring(start)
        val end = rest.indexOf("\n    private fun ").let { if (it < 0) rest.length else it }
        return rest.substring(0, end)
    }

    @Test
    fun `网络回调不阻塞调用线程`() {
        val body = dispatchCallbackBody()
        assertTrue("必须投递到专用回调执行器", "callbackExecutor.execute" in body)
        // 只看代码行，不看注释：注释里会引用旧的 future.get 写法做说明
        val codeLines = body.lineSequence()
            .map { it.substringBefore("//") }
            .filter { it.isNotBlank() }
            .toList()
        assertFalse(
            "不得同步等待回调结果（会阻塞 OkHttp 读线程）",
            codeLines.any { "future.get(" in it },
        )
        assertTrue("必须处理执行器已关闭", "RejectedExecutionException" in body)
    }

    @Test
    fun `回调失败仍记日志不吞异常`() {
        assertTrue("失败必须写日志", "logScriptError(" in dispatchCallbackBody())
    }
}
