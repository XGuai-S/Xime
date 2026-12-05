package com.kingzcheung.xime.plugin.core.js

import com.kingzcheung.xime.plugin.core.config.NoopPluginConfigStore
import com.kingzcheung.xime.plugin.core.js.http.SseHostApi
import com.kingzcheung.xime.plugin.core.js.http.SseHostListener
import com.kingzcheung.xime.plugin.core.js.sdk.JsHostApi
import com.kingzcheung.xime.plugin.core.js.ws.WsHostApi
import com.kingzcheung.xime.plugin.core.js.ws.WsHostListener
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class JsScriptRuntimeSessionOwnershipTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakeWs : WsHostApi {
        val listeners = mutableListOf<WsHostListener>()
        var closed = 0
        override fun connect(url: String, headers: Map<String, String>, listener: WsHostListener): Boolean {
            listeners += listener
            return true
        }
        override fun close() { closed++ }
        override fun sendText(message: String) = true
        override fun sendBinary(data: ByteArray) = true
        override fun getState() = 2
        override fun lastError(): String? = null
    }

    private class FakeSse : SseHostApi {
        val listeners = mutableListOf<SseHostListener>()
        val closedIds = mutableListOf<Int>()
        var immediateTerminal: String? = null
        override fun connect(
            url: String, headers: Map<String, String>, listener: SseHostListener,
            timeoutMillis: Int?, method: String, body: ByteArray?
        ): Int {
            val id = listeners.size + 1
            listeners += listener
            listener.onSessionAllocated(id)
            immediateTerminal?.let {
                listener.onData("immediate")
                if (it == "done") listener.onDone("all") else listener.onError("failed")
            }
            return id
        }
        override fun close(sessionId: Int) { closedIds += sessionId }
        override fun lastError(): String? = null
    }

    private fun runtime(ws: FakeWs = FakeWs(), sse: FakeSse = FakeSse()): JsScriptRuntime {
        val dir = tmp.newFolder()
        File(dir, "main.js").writeText(
            """
            var events = [];
            globalThis.plugin = {
              ws: {
                onOpen: function() { events.push('open'); },
                onMessage: function(text) { events.push('text:' + text); },
                onBinary: function(data) { events.push('binary:' + data[0]); },
                onError: function(text) { events.push('error:' + text); },
                onClose: function() { events.push('close'); }
              },
              sse: {
                onData: function(id, text) { events.push('data:' + id + ':' + text); },
                onDone: function(id, text) { events.push('done:' + id + ':' + text); },
                onError: function(id, text) { events.push('failed:' + id + ':' + text); }
              },
              connect: async function() { await host.ws.connect('wss://example.com', {}); return true; },
              close: async function() { await host.ws.close(); return true; },
              stream: async function() { return await host.http.stream('https://example.com', {}); },
              closeStream: async function(id) { await host.http.closeStream(id); return true; },
              events: function() { return events.join('|'); }
            };
            """.trimIndent()
        )
        val api = object : JsHostApi {
            override val sdkVersion = "test"
            override fun log(message: String) = Unit
            override fun logError(message: String) = Unit
            override fun configGet(key: String): String? = null
            override fun configSet(key: String, value: String) = Unit
            override fun configRemove(key: String) = Unit
            override fun configKeys(): Set<String> = emptySet()
            override fun resourcePath(name: String): String? = null
            override fun resourceList(dir: String): List<String> = emptyList()
            override fun uuid() = "test-id"
        }
        return JsScriptRuntime(
            "ownership-test", dir, "main.js", NoopPluginConfigStore,
            hostApi = api, wsHostApi = ws, sseHostApi = sse,
            callTimeoutMs = 5_000, callbackTimeoutMs = 5_000
        ).also { assertTrue(it.load()) }
    }

    private fun field(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(target)

    private fun callbacks(runtime: JsScriptRuntime) = field(runtime, "callbackExecutor") as ThreadPoolExecutor

    private fun drain(runtime: JsScriptRuntime) {
        val barrier = FutureTask { Unit }
        assertTrue(callbacks(runtime).queue.offer(barrier, 3, TimeUnit.SECONDS))
        barrier.get(3, TimeUnit.SECONDS)
    }

    private fun withCallbacksQueued(runtime: JsScriptRuntime, block: () -> Unit) {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        callbacks(runtime).execute {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
        }
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            block()
        } finally {
            release.countDown()
        }
        drain(runtime)
    }

    private fun emitAll(listener: WsHostListener, text: String) {
        listener.onOpen()
        listener.onMessage(text)
        listener.onBinary(byteArrayOf(if (text == "old") 1 else 2))
        listener.onError(text)
        listener.onClose()
    }

    private fun verifyWsSwitch(close: Boolean, reconnect: Boolean) {
        val ws = FakeWs()
        val runtime = runtime(ws = ws)
        try {
            assertEquals(true, runtime.callAsync("connect"))
            val old = ws.listeners.single()
            withCallbacksQueued(runtime) {
                emitAll(old, "old")
                if (close) assertEquals(true, runtime.callAsync("close"))
                if (reconnect) assertEquals(true, runtime.callAsync("connect"))
                emitAll(old, "old")
                if (reconnect) emitAll(ws.listeners.last(), "fresh")
            }
            assertEquals(
                if (reconnect) "open|text:fresh|binary:2|error:fresh|close" else "",
                runtime.call("events")
            )
        } finally {
            runtime.close()
        }
    }

    @Test fun `queued WS callbacks are invalidated by close`() = verifyWsSwitch(true, false)
    @Test fun `queued WS callbacks are invalidated by reconnect`() = verifyWsSwitch(false, true)
    @Test fun `queued WS callbacks cannot enter a closed then reconnected session`() = verifyWsSwitch(true, true)

    @Test
    fun `callback ownership is checked after acquiring actual JS lock`() {
        val ws = FakeWs()
        val runtime = runtime(ws = ws)
        try {
            assertEquals(true, runtime.callAsync("connect"))
            val engine = field(runtime, "engine")!!
            val jsMutex = field(engine, "jsMutex") as Mutex
            runBlocking { jsMutex.lock() }
            try {
                ws.listeners.single().onMessage("old")
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                while (field(runtime, "pendingCallbackIsCurrent") == null && System.nanoTime() < deadline) {
                    Thread.yield()
                }
                assertTrue("回调应已进入 evaluate 并等待 JS 锁", field(runtime, "pendingCallbackIsCurrent") != null)
                // 固定在引擎锁等待窗口内切换代次；普通 close/reconnect 另有真实桥调用回归。
                (field(runtime, "wsGeneration") as AtomicLong).incrementAndGet()
            } finally {
                jsMutex.unlock()
            }
            drain(runtime)
            assertEquals("", runtime.call("events"))
            assertEquals(true, runtime.callAsync("connect"))
            ws.listeners.last().onMessage("fresh")
            drain(runtime)
            assertEquals("text:fresh", runtime.call("events"))
        } finally {
            runtime.close()
        }
    }

    @Test
    fun `closeStream cancels queued data and terminal even after natural terminal removed active id`() {
        val sse = FakeSse()
        val runtime = runtime(sse = sse)
        try {
            assertEquals(1, (runtime.callAsync("stream") as Number).toInt())
            withCallbacksQueued(runtime) {
                sse.listeners[0].onData("old")
                sse.listeners[0].onDone("old-all")
                assertTrue((field(runtime, "activeSseSessions") as Set<*>).isEmpty())
                assertEquals(true, runtime.callAsync("closeStream", 1))
                assertEquals(2, (runtime.callAsync("stream") as Number).toInt())
                sse.listeners[0].onData("late")
                sse.listeners[1].onData("fresh")
                sse.listeners[1].onDone("fresh-all")
            }
            assertEquals("data:2:fresh|done:2:fresh-all", runtime.call("events"))
            assertTrue("自然结束不应重复关闭宿主", sse.closedIds.isEmpty())
            assertTrue((field(runtime, "sseCallbackSessions") as Map<*, *>).isEmpty())
        } finally {
            runtime.close()
        }
    }

    @Test
    fun `closeStream on active session cancels queued and late callbacks`() {
        val sse = FakeSse()
        val runtime = runtime(sse = sse)
        try {
            runtime.callAsync("stream")
            withCallbacksQueued(runtime) {
                sse.listeners[0].onData("old")
                assertEquals(true, runtime.callAsync("closeStream", 1))
                sse.listeners[0].onError("late")
                assertEquals(listOf(1), sse.closedIds)
            }
            assertEquals("", runtime.call("events"))
            assertTrue((field(runtime, "activeSseSessions") as Set<*>).isEmpty())
        } finally {
            runtime.close()
        }
    }

    @Test
    fun `rejected SSE terminal retains cancellation until queued data drain`() {
        val sse = FakeSse()
        val runtime = runtime(sse = sse)
        try {
            runtime.callAsync("stream")
            withCallbacksQueued(runtime) {
                repeat(64) { sse.listeners[0].onData("old-$it") }
                sse.listeners[0].onDone("rejected")
                assertEquals(64, callbacks(runtime).queue.size)
                assertEquals(1, (field(runtime, "sseCallbackSessions") as Map<*, *>).size)
                assertEquals(true, runtime.callAsync("closeStream", 1))
            }
            assertEquals("", runtime.call("events"))
            assertTrue((field(runtime, "sseCallbackSessions") as Map<*, *>).isEmpty())
        } finally {
            runtime.close()
        }
    }

    @Test
    fun `immediate SSE natural done and error retain data order and clean allocation`() {
        for (terminal in listOf("done", "error")) {
            val sse = FakeSse().apply { immediateTerminal = terminal }
            val runtime = runtime(sse = sse)
            try {
                withCallbacksQueued(runtime) {
                    assertEquals(1, (runtime.callAsync("stream") as Number).toInt())
                    assertTrue("立即终态不能重新登记活动 id", (field(runtime, "activeSseSessions") as Set<*>).isEmpty())
                }
                assertEquals(
                    if (terminal == "done") "data:1:immediate|done:1:all" else "data:1:immediate|failed:1:failed",
                    runtime.call("events")
                )
                assertTrue((field(runtime, "sseCallbackSessions") as Map<*, *>).isEmpty())
            } finally {
                runtime.close()
            }
            assertTrue("自然终态应已立即释放宿主资源", sse.closedIds.isEmpty())
        }
    }
}
