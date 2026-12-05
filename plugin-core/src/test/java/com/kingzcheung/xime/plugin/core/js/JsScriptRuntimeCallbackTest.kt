package com.kingzcheung.xime.plugin.core.js

import com.kingzcheung.xime.plugin.core.config.NoopPluginConfigStore
import com.kingzcheung.xime.plugin.core.js.sdk.JsHostApi
import com.kingzcheung.xime.plugin.core.js.ws.WsHostListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class JsScriptRuntimeCallbackTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private class CallbackHostApi : JsHostApi {
        val enteredCallback = CountDownLatch(1)
        override val sdkVersion: String = "test"
        override fun log(message: String) {
            if (message == "callback-entered") enteredCallback.countDown()
        }
        override fun logError(message: String) = Unit
        override fun configGet(key: String): String? = null
        override fun configSet(key: String, value: String) = Unit
        override fun configRemove(key: String) = Unit
        override fun configKeys(): Set<String> = emptySet()
        override fun resourcePath(name: String): String? = null
        override fun resourceList(dir: String): List<String> = emptyList()
        override fun uuid(): String = "test-id"
    }

    private fun createRuntime(callbackTimeoutMs: Long): Pair<JsScriptRuntime, CallbackHostApi> {
        val dir = tmp.newFolder()
        File(dir, "main.js").writeText(
            """
            globalThis.plugin = {
              ws: {
                onMessage: function(text) {
                  host.log('callback-entered');
                  if (text === 'slow') while (true) {}
                }
              },
              healthy: function() { return true; }
            };
            """.trimIndent()
        )
        val hostApi = CallbackHostApi()
        val runtime = JsScriptRuntime(
            pluginId = "callback-test-${callbackTimeoutMs}",
            pluginDir = dir,
            entryScript = "main.js",
            configStore = NoopPluginConfigStore,
            hostApi = hostApi,
            callbackTimeoutMs = callbackTimeoutMs,
            callTimeoutMs = 2_000
        )
        assertTrue("插件应加载", runtime.load())
        return runtime to hostApi
    }

    private fun wsListener(runtime: JsScriptRuntime): WsHostListener {
        val method = JsScriptRuntime::class.java.getDeclaredMethod("wsListener", Long::class.javaPrimitiveType)
        method.isAccessible = true
        return method.invoke(runtime, 0L) as WsHostListener
    }

    @Test
    fun `WS callback timeout interrupts only its evaluation and runtime remains usable`() {
        val (runtime, hostApi) = createRuntime(callbackTimeoutMs = 300)
        try {
            wsListener(runtime).onMessage("slow")
            assertTrue("回调应开始执行", hostApi.enteredCallback.await(2, TimeUnit.SECONDS))

            val startedAt = System.nanoTime()
            assertEquals(true, runtime.call("healthy"))
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
            assertTrue("回调超时后应恢复执行，耗时 ${elapsedMs}ms", elapsedMs < 1_800)
        } finally {
            runtime.close()
        }
    }

    @Test
    fun `WS callback queue is bounded and listener delivery stays non blocking`() {
        val (runtime, hostApi) = createRuntime(callbackTimeoutMs = 400)
        try {
            val listener = wsListener(runtime)
            listener.onMessage("slow")
            assertTrue("回调应开始执行", hostApi.enteredCallback.await(2, TimeUnit.SECONDS))

            val field = JsScriptRuntime::class.java.getDeclaredField("callbackExecutor")
            field.isAccessible = true
            val callbackExecutor = field.get(runtime) as ThreadPoolExecutor

            val startedAt = System.nanoTime()
            repeat(256) { listener.onMessage("queued-$it") }
            val dispatchElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
            assertTrue("网络回调投递不应等待 JS，耗时 ${dispatchElapsedMs}ms", dispatchElapsedMs < 1_000)
            assertEquals("有界队列应在容量处停止增长", 64, callbackExecutor.queue.size)

            assertEquals(true, runtime.call("healthy"))
        } finally {
            runtime.close()
        }
    }
}
