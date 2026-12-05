package com.kingzcheung.xime.plugin.core.runtime.lifecycle

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class PluginBatchLoadGateTest {

    @Test
    fun `disabling plugin while batch candidate waits for lifecycle lock skips load`() = runBlocking {
        val lock = Mutex(locked = true)
        val enabled = AtomicBoolean(true)
        val loadCount = AtomicInteger()

        val pendingLoad = async(start = CoroutineStart.UNDISPATCHED) {
            loadPluginFromBatchIfEligible(
                lock = lock,
                isLoaded = { false },
                isEnabled = { enabled.get() },
                load = { loadCount.incrementAndGet() }
            )
        }

        // UNDISPATCHED runs the coroutine until it suspends waiting on the held lifecycle lock.
        enabled.set(false)
        lock.unlock()

        assertNull("锁释放后必须复查最新 disabled 状态", pendingLoad.await())
        assertEquals("disabled 插件不得启动", 0, loadCount.get())
    }

    @Test
    fun `plugin loaded by another path while batch candidate waits is not loaded twice`() = runBlocking {
        val lock = Mutex(locked = true)
        val loaded = AtomicBoolean(false)
        val loadCount = AtomicInteger()

        val pendingLoad = async(start = CoroutineStart.UNDISPATCHED) {
            loadPluginFromBatchIfEligible(
                lock = lock,
                isLoaded = { loaded.get() },
                isEnabled = { true },
                load = { loadCount.incrementAndGet() }
            )
        }

        loaded.set(true)
        lock.unlock()

        assertNull("锁释放后必须复查最新 loaded 状态", pendingLoad.await())
        assertEquals("已加载插件不得被批量路径重复启动", 0, loadCount.get())
    }

    @Test
    fun `eligible batch candidate loads under lifecycle lock`() = runBlocking {
        val lock = Mutex()
        val loaded = AtomicBoolean(false)
        val enabled = AtomicBoolean(true)
        val loadCount = AtomicInteger()

        val result = loadPluginFromBatchIfEligible(
            lock = lock,
            isLoaded = { loaded.get() },
            isEnabled = { enabled.get() },
            load = {
                assertTrue("加载期间应持有生命周期锁", lock.isLocked)
                loadCount.incrementAndGet()
                "loaded"
            }
        )

        assertEquals("loaded", result)
        assertEquals(1, loadCount.get())
        assertFalse("完成后生命周期锁应释放", lock.isLocked)
    }
}
