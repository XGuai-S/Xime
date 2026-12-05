package com.kingzcheung.xime.service

import com.kingzcheung.xime.RepoFiles
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 主线程不得同步等 rimeLock 的结构契约。
 *
 * 背景：`applyPageSizeSetting` / `switchSchema` / `setOption` / `getOption` 都是持
 * `rimeLock` 的阻塞 JNI。部署或长编译持锁期间在主线程同步等待会直接 ANR
 * （系统 5s 输入事件无响应）。因此这些调用只能出现在按键串行队列
 * （`keyRouter.postRimeJob`）里，UI 写入再切回主线程。
 */
class MainThreadRimeLockContractTest {

    private val schemaController: String = RepoFiles.file(
        "src/main/java/com/kingzcheung/xime/service/ImeSchemaController.kt",
    ).readText().replace("\r\n", "\n")

    private val sessionController: String = RepoFiles.file(
        "src/main/java/com/kingzcheung/xime/service/ImeSessionController.kt",
    ).readText().replace("\r\n", "\n")

    @Test
    fun `switchSchema engine work is queued instead of running on the calling thread`() {
        val entry = schemaController.substringAfter("internal fun switchSchema(schemaId: String)")
            .substringBefore("/** [switchSchema] 的引擎段")
        assertTrue("方案切换入口必须投递到按键串行队列", entry.contains("service.keyRouter.postRimeJob"))
        assertFalse("入口本身不得直接调用持锁的 switchSchema", entry.contains("service.rimeEngine.switchSchema("))
        assertFalse("入口本身不得直接调用持锁的 setPageSize", entry.contains("applyPageSizeSetting(schemaId)"))

        val worker = schemaController.substringAfter("private fun switchSchemaOnEngineThread")
            .substringBefore("private fun downloadSchema")
        assertTrue("引擎段负责实际切方案", worker.contains("service.rimeEngine.switchSchema(schemaId)"))
        assertTrue("引擎段负责应用页大小", worker.contains("applyPageSizeSetting(schemaId)"))
        assertTrue("引擎段的 UI 写入须切回主线程", worker.contains("withContext(Dispatchers.Main)"))
    }

    @Test
    fun `toggleSchemaSwitch reads and writes engine options on the key queue`() {
        val toggle = sessionController.substringAfter("internal fun toggleSchemaSwitch(")
            .substringBefore("    /** 将方案选项状态写入 librime user.yaml")
        assertTrue("开关切换必须走按键串行队列", toggle.contains("service.keyRouter.postRimeJob"))
        assertTrue("引擎选项读取在队列内", toggle.contains("service.rimeEngine.getOption("))
        assertTrue("引擎选项写入在队列内", toggle.contains("service.rimeEngine.setOption("))
        assertTrue(
            "UI 刷新须切回主线程，不能直写 Compose 状态",
            toggle.contains("withContext(Dispatchers.Main) { service.updateUI() }"),
        )
    }

    @Test
    fun `refreshSchemaSwitches reads options off the main thread`() {
        val refresh = sessionController.substringAfter("internal suspend fun refreshSchemaSwitches(")
            .substringBefore("    /** 菜单栏方案开关点击")
        assertTrue("读取开关状态由调用方在按键队列执行", refresh.contains("loadSchemaSwitches("))
        assertTrue("仅发布状态回主线程", refresh.contains("withContext(Dispatchers.Main)"))
        assertFalse("不得在函数内再起一个按键队列任务造成插队", refresh.contains("keyProcessingDispatcher"))
    }
}
