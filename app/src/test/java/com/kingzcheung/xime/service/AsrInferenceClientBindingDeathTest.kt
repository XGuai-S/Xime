package com.kingzcheung.xime.service

import com.kingzcheung.xime.RepoFiles
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Binder 绑定永久失效时必须解除旧 ServiceConnection 的源码契约。 */
class AsrInferenceClientBindingDeathTest {
    private val source = RepoFiles.file("app/src/main/java/com/kingzcheung/xime/service/AsrInferenceClient.kt")
        .readText()
        .replace("\r\n", "\n")

    @Test
    fun `onBindingDied clears state and calls dedicated unbind path`() {
        val branch = source.substringAfter("override fun onBindingDied(name: ComponentName)")
            .substringBefore("override fun onServiceDisconnected", "")
            .ifEmpty {
                source.substringAfter("override fun onBindingDied(name: ComponentName)")
                    .substringBefore("    }\n\n    /** Binder")
            }
        assertTrue("onBindingDied 必须进入失效绑定清理路径", branch.contains("invalidateBindingAndUnbind()"))
        assertTrue("失效绑定仍需唤醒等待连接的协程", branch.contains("connectLatch.countDown()"))
    }

    @Test
    fun `dedicated binding death cleanup clears callbacks and unbinds connection`() {
        val cleanup = source.substringAfter("private fun invalidateBindingAndUnbind()")
            .substringBefore("suspend fun ensureBound()")
        assertTrue("失效绑定必须清空 service 引用", cleanup.contains("service = null"))
        assertTrue("失效绑定必须清空 session", cleanup.contains("sessionId = 0L"))
        assertTrue("失效绑定必须解除 callback 引用", cleanup.contains("asrCallbackStub.detach()"))
        assertTrue("失效绑定必须调用 unbindService", cleanup.contains("context.unbindService(connection)"))
        assertFalse("不能只清 bound 标记而遗留连接", cleanup.contains("// TODO"))
    }
}
