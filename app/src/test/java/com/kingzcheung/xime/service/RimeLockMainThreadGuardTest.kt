package com.kingzcheung.xime.service

import com.kingzcheung.xime.RepoFiles
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RimeLockMainThreadGuardTest {
    private val service by lazy {
        RepoFiles.file("src/main/java/com/kingzcheung/xime/service/XimeInputMethodService.kt")
            .readText()
            .replace("\r\n", "\n")
    }

    @Test
    fun `onStartInput schema restoration is editor-bound and queued off main`() {
        val wrapper = service.substringAfter("private fun restoreSchemaOnStartInput()")
            .substringBefore("private suspend fun restoreSchemaOnStartInputOnKeyThread")
        assertTrue(wrapper.contains("keyRouter.postEditorRimeJobWithSession"))
        assertFalse(wrapper.contains("switchSchema("))
        assertFalse(wrapper.contains("applyPageSizeSetting("))
        assertFalse(wrapper.contains("restorePersistedSchemaOptions()"))

        val worker = service.substringAfter("private suspend fun restoreSchemaOnStartInputOnKeyThread(")
            .substringBefore("// onStartInput 的键盘布局重置段")
        assertTrue(worker.contains("rimeEngine.switchSchema("))
        assertTrue(worker.contains("schemaController.applyPageSizeSetting("))
        assertTrue(worker.contains("sessionController.restorePersistedSchemaOptions()"))
        assertTrue(worker.contains("keyRouter.isEditorSessionCurrent(ticket)"))
        assertTrue(worker.contains("withContext(Dispatchers.Main)"))
        assertTrue(worker.contains("updateUI()"))
    }

    @Test
    fun `deferred restore is called from onStartInput`() {
        val startInput = service.substringAfter("override fun onStartInput(")
            .substringBefore("override fun onStartInputView(")
        assertTrue(startInput.contains("restoreSchemaOnStartInput()"))
    }
}
