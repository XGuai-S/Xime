package com.kingzcheung.xime.speech

import com.kingzcheung.xime.RepoFiles
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechBackendSelectionWiringTest {
    private val source = RepoFiles.file("app/src/main/java/com/kingzcheung/xime/speech/SpeechRecognitionManager.kt")
        .readText()
        .replace("\r\n", "\n")

    @Test
    fun `recognition checks current selection before reusing a backend`() {
        val start = source.substringAfter("fun startRecognition()")
            .substringBefore("private fun discardStaleBackendForSelectionChange()")
        assertTrue("新会话必须先比较已发布后端的选择快照", start.contains("discardStaleBackendForSelectionChange()"))
    }

    @Test
    fun `published backend stores snapshot and load rejects a changed selection`() {
        val preload = source.substringAfter("fun preload(): Boolean")
            .substringBefore("private fun createBackend()")
        assertTrue("成功发布后必须记录 backend 选择快照", preload.contains("backendSelectionKey = selectionKey"))
        assertTrue("加载期间设置改变时不得发布旧 backend", preload.contains("currentBackendSelectionKey() != selectionKey"))
        assertTrue("选项变化时应清除 backend 快照", source.contains("backendSelectionKey = null"))
    }

    @Test
    fun `online snapshot resolves the actually enabled fallback provider`() {
        val selection = source.substringAfter("private fun currentBackendSelectionKey()")
            .substringBefore("private fun startRecording()")
        assertTrue("在线选择指纹必须包含实际启用 provider 回退", selection.contains("ActivePluginSelection.resolve("))
        assertTrue("回退候选必须来自启用的 ASR 插件", selection.contains("ExtensionManager.getEnabledAsrPluginIds(context)"))
    }

    @Test
    fun `stale backend release is completed before replacement is created`() {
        val preload = source.substringAfter("fun preload(): Boolean")
            .substringBefore("private fun createBackend()")
        val drainAt = preload.indexOf("staleBackendsToRelease.toList()")
        val releaseAt = preload.indexOf("staleBackends.forEach")
        val createAt = preload.indexOf("val newBackend = createBackend()")
        assertTrue("preload 必须取出待释放旧实例", drainAt >= 0)
        assertTrue("旧实例释放必须在新 backend 构造之前", releaseAt > drainAt && createAt > releaseAt)
    }
}
