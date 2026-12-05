package com.kingzcheung.xime.service

import com.kingzcheung.xime.RepoFiles
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class SchemaRefreshGenerationTest {
    @Test
    fun `only the newest refresh can publish after out-of-order completion`() {
        val gate = SchemaRefreshGeneration()
        val requestA = gate.begin()
        val requestB = gate.begin()
        var publishedA = false
        var publishedB = false

        assertFalse("A 完成较晚也不能覆盖较新的 B", gate.publishIfCurrent(requestA) { publishedA = true })
        assertTrue("最新请求 B 仍可发布", gate.publishIfCurrent(requestB) { publishedB = true })
        assertFalse(publishedA)
        assertTrue(publishedB)
    }

    @Test
    fun `direct schema publication invalidates an in-flight refresh`() {
        val gate = SchemaRefreshGeneration()
        val request = gate.begin()
        var stalePublished = false

        gate.invalidate()

        assertFalse("切换/直接发布方案后，之前的 IO 结果必须作废", gate.publishIfCurrent(request) { stalePublished = true })
        assertFalse(stalePublished)
        val replacement = gate.begin()
        assertTrue(gate.publishIfCurrent(replacement) {})
    }

    @Test
    fun `invalidation waits for an in-progress state publication`() {
        val gate = SchemaRefreshGeneration()
        val request = gate.begin()
        val publicationEntered = CountDownLatch(1)
        val allowPublication = CountDownLatch(1)
        val invalidationStarted = CountDownLatch(1)
        val invalidationFinished = CountDownLatch(1)
        val published = AtomicBoolean(false)
        val executor = Executors.newFixedThreadPool(2)

        try {
            val publication = executor.submit<Boolean> {
                gate.publishIfCurrent(request) {
                    publicationEntered.countDown()
                    assertTrue(allowPublication.await(5, TimeUnit.SECONDS))
                    published.set(true)
                }
            }
            assertTrue(publicationEntered.await(5, TimeUnit.SECONDS))

            val invalidation = executor.submit {
                invalidationStarted.countDown()
                gate.invalidate()
                invalidationFinished.countDown()
            }
            assertTrue(invalidationStarted.await(5, TimeUnit.SECONDS))
            assertFalse("失效不得插入校验与状态写入之间", invalidationFinished.await(100, TimeUnit.MILLISECONDS))

            allowPublication.countDown()
            assertTrue(publication.get(5, TimeUnit.SECONDS))
            invalidation.get(5, TimeUnit.SECONDS)
            assertTrue(invalidationFinished.await(5, TimeUnit.SECONDS))

            var stalePublished = false
            assertFalse(gate.publishIfCurrent(request) { stalePublished = true })
            assertFalse(stalePublished)
            assertTrue(published.get())
        } finally {
            allowPublication.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `schema metadata is checked atomically with main state publication`() {
        val session = RepoFiles.file("src/main/java/com/kingzcheung/xime/service/ImeSessionController.kt")
            .readText().replace("\r\n", "\n")
        val update = session.substringAfter("internal fun updateSchemaName()")
            .substringBefore("private fun loadSchemaSwitches")
        val guard = update.indexOf("schemaRefreshGeneration.publishIfCurrent(refreshRequest) {")
        val publish = update.indexOf("service.uiState.value = service.uiState.value.copy(")
        assertTrue("刷新必须获取唯一请求代次", update.contains("schemaRefreshGeneration.begin()"))
        assertTrue("原子代次发布必须包住 UI 写入", guard >= 0 && publish > guard)
        assertTrue("需要阻止过期的方案 ID 发布", update.contains("currentSchemaId = currentSchemaId"))
        assertTrue("方案列表必须与 ID 同一次发布", update.contains("schemas = schemas"))
    }

    @Test
    fun `schema switching and direct reload publication invalidate older refreshes`() {
        val schemaController = RepoFiles.file(
            "src/main/java/com/kingzcheung/xime/service/ImeSchemaController.kt",
        ).readText().replace("\r\n", "\n")
        val switch = schemaController.substringAfter("internal fun switchSchema(schemaId: String)")
            .substringBefore("private fun downloadSchema")
        val invalidation = switch.indexOf("invalidateSchemaNameRefresh()")
        val engineSwitch = switch.indexOf("service.rimeEngine.switchSchema(schemaId)")
        assertTrue("切方案必须先使旧刷新失效", invalidation >= 0 && engineSwitch > invalidation)
        assertTrue("切换结果需要发起新读取", switch.contains("updateSchemaName()"))

        val reload = schemaController.substringAfter("internal fun reloadConfig()")
            .substringBefore("private fun deploySchema")
        assertTrue("启动部署前立即使在途刷新失效", reload.indexOf("invalidateSchemaNameRefresh()") in 0 until reload.indexOf("service.keyRouter.postRimeJob"))
        val publicationInvalidation = reload.indexOf("invalidateSchemaNameRefresh()", reload.indexOf("withContext(Dispatchers.Main)"))
        val publication = reload.indexOf("service.uiState.value = service.uiState.value.copy(")
        assertTrue("直接写方案状态前必须使后续旧请求失效", publicationInvalidation >= 0 && publication > publicationInvalidation)
        assertTrue("直接发布后重启完整元数据读取", reload.contains("updateSchemaName()"))

        val legacyDeploy = schemaController.substringAfter("private fun deploySchema()")
            .substringBefore("internal fun openSettings")
        val legacyInvalidation = legacyDeploy.indexOf("invalidateSchemaNameRefresh()")
        val legacySwitch = legacyDeploy.indexOf("service.rimeEngine.switchSchema(savedSchema)")
        val legacyPublish = legacyDeploy.indexOf("service.uiState.value = service.uiState.value.copy(")
        assertTrue("遗留部署入口切换前也应失效旧刷新", legacyInvalidation >= 0 && legacySwitch > legacyInvalidation)
        assertTrue("遗留部署入口直接发布后重启元数据读取", legacyDeploy.contains("updateSchemaName()") && legacyPublish > legacySwitch)
    }

    @Test
    fun `initial and editor restore switches invalidate before changing the engine schema`() {
        val service = RepoFiles.file("src/main/java/com/kingzcheung/xime/service/XimeInputMethodService.kt")
            .readText().replace("\r\n", "\n")
        val initial = service.substringAfter("private suspend fun applyInitialSchemaAfterInit()")
            .substringBefore("private fun startInitWatchdog")
        assertTrue("初始化队列需在切方案前作废旧刷新", initial.contains("invalidateSchemaNameRefresh()\n                    rimeEngine.switchSchema("))
        assertTrue("初始化切换后应重新读取方案状态", initial.contains("rimeEngine.switchSchema(savedSchema)\n                    sessionController.updateSchemaName()"))

        val restore = service.substringAfter("private suspend fun restoreSchemaOnStartInputOnKeyThread(")
            .substringBefore("private fun resetKeyboardOnStartInput")
        assertTrue("编辑器恢复切换前需作废旧刷新", restore.contains("invalidateSchemaNameRefresh()\n                    rimeEngine.switchSchema("))
        assertTrue("编辑器恢复收尾须重新读取元数据", restore.contains("sessionController.updateSchemaName()"))
    }
}
