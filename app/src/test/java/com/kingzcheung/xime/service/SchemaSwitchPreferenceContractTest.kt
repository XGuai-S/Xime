package com.kingzcheung.xime.service

import com.kingzcheung.xime.RepoFiles
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SchemaSwitchPreferenceContractTest {
    private val source = RepoFiles.file(
        "src/main/java/com/kingzcheung/xime/service/ImeSchemaController.kt",
    ).readText().replace("\r\n", "\n")
    private val worker = source
        .substringAfter("private suspend fun switchSchemaOnEngineThread(schemaId: String) {")
        .substringBefore("\n    }")
    private val targetWrite = "SettingsPreferences.setCurrentSchema(service, schemaId)"

    @Test
    fun `target preference is not written before engine work can fail`() {
        val beforeSwitch = worker.substringBefore("if (!service.rimeEngine.switchSchema(schemaId))")
        assertTrue(beforeSwitch.contains("applyPageSizeSetting(schemaId)"))
        assertFalse("页大小或切换失败不得预写目标方案", beforeSwitch.contains(targetWrite))
    }

    @Test
    fun `deployment and ordinary failure paths return before target preference is saved`() {
        val failedSwitch = worker.substringAfter("if (!service.rimeEngine.switchSchema(schemaId)) {")
            .substringBefore("\n            }\n")
        assertTrue(failedSwitch.contains("service.rimeEngine.isMaintaining()"))
        assertTrue(failedSwitch.contains("SettingsPreferences.setCurrentSchema(service, actual)"))
        assertFalse(failedSwitch.contains(targetWrite))
        val failureEnd = worker.indexOf("\n            }\n", worker.indexOf("if (!service.rimeEngine.switchSchema"))
        assertTrue("目标偏好只允许在失败分支退出后写入", worker.indexOf(targetWrite) > failureEnd)
    }

    @Test
    fun `successful switch saves preference before later option or UI work can fail`() {
        val saved = worker.indexOf(targetWrite)
        assertTrue("原生切换成功必须保存方案", saved >= 0)
        assertTrue(saved < worker.indexOf("if (!service.rimeEngine.isAsciiMode())"))
        assertTrue(saved < worker.indexOf("service.updateUI()"))
        val exceptionHandler = worker.substringAfter("catch (e: Exception)")
        assertFalse(exceptionHandler.contains(targetWrite))
        assertTrue(worker.contains("catch (e: kotlinx.coroutines.CancellationException)"))
    }

    @Test
    fun `handwriting selection keeps its independent preference path`() {
        val entry = source.substringAfter("internal fun switchSchema(schemaId: String) {")
            .substringBefore("private suspend fun switchSchemaOnEngineThread")
        val handwriting = entry.substringBefore("// 切离手写方案时释放手写引擎")
        assertTrue(handwriting.contains("isHandwritingSchema(schemaId)"))
        assertTrue(handwriting.contains(targetWrite))
        assertTrue(entry.contains("service.keyRouter.postRimeJob"))
    }
}
