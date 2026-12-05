package com.kingzcheung.xime.plugin.core.js

import android.app.Application
import com.kingzcheung.xime.plugin.core.config.NoopPluginConfigStore
import com.kingzcheung.xime.plugin.core.model.PluginContext
import com.kingzcheung.xime.plugin.core.model.PluginInfo
import com.kingzcheung.xime.plugin.core.security.PluginErrorLog
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class JsPluginActionResultTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun withAdapter(methods: String, test: suspend (JsPluginAdapter) -> Unit) = runBlocking {
        val dir = temp.newFolder()
        val id = "action-result-${dir.name}"
        File(dir, "main.js").writeText("globalThis.plugin = { $methods };")
        val runtime = JsScriptRuntime(
            id, dir, "main.js", NoopPluginConfigStore,
            callTimeoutMs = 500,
        )
        try {
            assertTrue(runtime.load())
            val info = PluginInfo(
                id = id, name = "Action test", description = "", iconResId = 0,
                versionCode = 0L, versionName = "1.0", path = dir.absolutePath,
            )
            val context = PluginContext(
                application = Application(), pluginInfo = info, configStore = NoopPluginConfigStore,
            )
            test(JsPluginAdapter(runtime, context))
        } finally {
            runtime.close()
            PluginErrorLog.clearErrors(id)
        }
    }

    @Test
    fun `synchronous exception reports failure`() = withAdapter(
        "run: function() { throw new Error('failed'); }"
    ) { adapter ->
        assertEquals("操作执行失败", adapter.onAction("run"))
    }

    @Test
    fun `rejected promise reports failure`() = withAdapter(
        "run: function() { return Promise.reject(new Error('rejected')); }"
    ) { adapter ->
        assertEquals("操作执行失败", adapter.onAction("run"))
    }

    @Test
    fun `synchronous null remains successful`() = withAdapter(
        "run: function() { return null; }"
    ) { adapter ->
        assertNull(adapter.onAction("run"))
    }

    @Test
    fun `resolved null remains successful`() = withAdapter(
        "run: function() { return Promise.resolve(null); }"
    ) { adapter ->
        assertNull(adapter.onAction("run"))
    }

    @Test
    fun `void return remains successful`() = withAdapter(
        "run: function() {}"
    ) { adapter ->
        assertNull(adapter.onAction("run"))
    }

    @Test
    fun `existing string and object messages are preserved`() = withAdapter(
        "text: function() { return 'message'; }, " +
            "object: function() { return { message: 'details' }; }, " +
            "blank: function() { return '  '; }"
    ) { adapter ->
        assertEquals("message", adapter.onAction("text"))
        assertEquals("details", adapter.onAction("object"))
        assertNull(adapter.onAction("blank"))
    }

    @Test
    fun `blank and missing actions still report unknown operation`() = withAdapter(
        "run: function() { return null; }"
    ) { adapter ->
        assertEquals("未知操作", adapter.onAction(" "))
        assertEquals("未知操作: missing", adapter.onAction("missing"))
    }

    @Test
    fun `timed out action does not report success`() = withAdapter(
        "run: function() { while (true) {} }"
    ) { adapter ->
        assertNotNull(adapter.onAction("run"))
    }
}
