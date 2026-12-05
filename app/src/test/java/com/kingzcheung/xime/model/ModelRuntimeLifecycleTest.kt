package com.kingzcheung.xime.model

import android.content.ComponentCallbacks2
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ModelRuntimeLifecycleTest {
    private val ids = mutableListOf<String>()

    private fun register(loader: suspend (String) -> Boolean, releaser: () -> Unit): String {
        val id = "runtime-race-${UUID.randomUUID()}"
        ids += id
        ModelRuntime.register(id, { loader(id) }, releaser)
        return id
    }

    @After
    fun removeTestModels() {
        for (name in listOf("registry", "states")) {
            val map = ModelRuntime::class.java.getDeclaredField(name).run {
                isAccessible = true
                get(null) as MutableMap<*, *>
            }
            ids.forEach { map.remove(it) }
        }
    }

    private fun assertLateLoaderDoesNotRevive(trim: Boolean) = runTest {
        val marked = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val released = AtomicInteger()
        val id = register(loader = {
            assertTrue(ModelRuntime.markLoaded(it))
            marked.complete(Unit)
            finish.await()
            true
        }, releaser = { released.incrementAndGet() })
        val load = async { ModelRuntime.load(id) }
        marked.await()
        if (trim) ModelRuntime.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_MODERATE)
        else ModelRuntime.unload(id)
        ModelRuntime.unload(id)
        assertFalse(ModelRuntime.markLoaded(id))
        assertFalse(ModelRuntime.isLoaded(id))
        finish.complete(Unit)
        assertFalse(load.await())
        assertFalse(ModelRuntime.isLoaded(id))
        assertEquals(1, released.get())
    }

    @Test
    fun `unload after loader markLoaded rejects its late true result`() = assertLateLoaderDoesNotRevive(false)

    @Test
    fun `trim after loader markLoaded rejects its late true result`() = assertLateLoaderDoesNotRevive(true)

    @Test
    fun `unload invalidates a loader before its first markLoaded`() = runTest {
        val entered = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val released = AtomicInteger()
        val id = register(loader = {
            entered.complete(Unit)
            finish.await()
            assertFalse(ModelRuntime.markLoaded(it))
            true
        }, releaser = { released.incrementAndGet() })
        val load = async { ModelRuntime.load(id) }
        entered.await()
        ModelRuntime.unload(id)
        ModelRuntime.unload(id)
        finish.complete(Unit)
        assertFalse(load.await())
        assertEquals(1, released.get())
        assertFalse(ModelRuntime.isLoaded(id))
    }

    @Test
    fun `new load waits between invalidation and actual release including markUnloaded callback`() = runTest {
        val releaseEntered = CountDownLatch(1)
        val finishRelease = CountDownLatch(1)
        val loads = AtomicInteger()
        lateinit var id: String
        id = register(loader = { loads.incrementAndGet(); true }, releaser = {
            ModelRuntime.markUnloaded(id)
            releaseEntered.countDown()
            check(finishRelease.await(5, TimeUnit.SECONDS))
        })
        assertTrue(ModelRuntime.load(id))
        val unload = thread { ModelRuntime.unload(id) }
        try {
            assertTrue(releaseEntered.await(5, TimeUnit.SECONDS))
            assertFalse(ModelRuntime.isLoaded(id))
            assertFalse(ModelRuntime.tryLoad(id))
            val next = async { ModelRuntime.load(id) }
            runCurrent()
            assertFalse(next.isCompleted)
            assertEquals(1, loads.get())
            finishRelease.countDown()
            unload.join(5_000)
            assertFalse(unload.isAlive)
            assertTrue(next.await())
            assertTrue(ModelRuntime.isLoaded(id))
            assertEquals(2, loads.get())
        } finally {
            finishRelease.countDown()
            unload.join(5_000)
        }
    }

    @Test
    fun `releaser exception opens the gate and permits a subsequent load`() = runTest {
        val releases = AtomicInteger()
        val id = register(loader = { true }, releaser = {
            releases.incrementAndGet()
            error("test release failure")
        })
        assertTrue(ModelRuntime.load(id))
        ModelRuntime.unload(id)
        assertFalse(ModelRuntime.isLoaded(id))
        assertTrue(ModelRuntime.load(id))
        assertTrue(ModelRuntime.isLoaded(id))
        assertEquals(1, releases.get())
    }

    @Test
    fun `references acquired after markLoaded survive loader completion`() = runTest {
        val marked = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val released = AtomicInteger()
        val id = register(loader = {
            ModelRuntime.markLoaded(it)
            marked.complete(Unit)
            finish.await()
            true
        }, releaser = { released.incrementAndGet() })
        val load = async { ModelRuntime.load(id) }
        marked.await()
        val users = List(8) { thread { assertTrue(ModelRuntime.tryLoad(id)) } }
        users.forEach { it.join(5_000); assertFalse(it.isAlive) }
        finish.complete(Unit)
        assertTrue(load.await())
        repeat(8) { ModelRuntime.unload(id) }
        assertEquals(0, released.get())
        assertTrue(ModelRuntime.isLoaded(id))
        ModelRuntime.unload(id)
        assertEquals(1, released.get())
        assertFalse(ModelRuntime.isLoaded(id))
    }

    @Test
    fun `concurrent load invokes one loader and owns two references`() = runTest {
        val entered = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val loads = AtomicInteger()
        val released = AtomicInteger()
        val id = register(loader = {
            loads.incrementAndGet()
            entered.complete(Unit)
            finish.await()
            true
        }, releaser = { released.incrementAndGet() })
        val first = async { ModelRuntime.load(id) }
        entered.await()
        val second = async { ModelRuntime.load(id) }
        runCurrent()
        assertFalse(second.isCompleted)
        finish.complete(Unit)
        assertTrue(first.await())
        assertTrue(second.await())
        assertEquals(1, loads.get())
        ModelRuntime.unload(id)
        assertEquals(0, released.get())
        ModelRuntime.unload(id)
        assertEquals(1, released.get())
    }

    @Test
    fun `HOT survives zero references and trim until releaseWarm`() = runTest {
        val released = AtomicInteger()
        val id = register(loader = { true }, releaser = { released.incrementAndGet() })
        assertTrue(ModelRuntime.load(id))
        ModelRuntime.keepWarm(id)
        ModelRuntime.unload(id)
        ModelRuntime.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertTrue(ModelRuntime.isLoaded(id))
        assertEquals(true, ModelRuntime.getLoadedModels()[id])
        assertEquals(0, released.get())
        ModelRuntime.releaseWarm(id)
        ModelRuntime.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        assertTrue(ModelRuntime.isLoaded(id))
        ModelRuntime.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_MODERATE)
        assertFalse(ModelRuntime.isLoaded(id))
        assertEquals(1, released.get())
    }

    @Test
    fun `releaser runs outside state lock and repeated unload releases once`() = runTest {
        val inspected = CountDownLatch(1)
        val released = AtomicInteger()
        lateinit var id: String
        id = register(loader = { true }, releaser = {
            released.incrementAndGet()
            val inspect = thread {
                assertFalse(ModelRuntime.isLoaded(id))
                ModelRuntime.unload(id)
                inspected.countDown()
            }
            assertTrue("releaser must not own state lock", inspected.await(5, TimeUnit.SECONDS))
            inspect.join(5_000)
        })
        assertTrue(ModelRuntime.load(id))
        ModelRuntime.unload(id)
        ModelRuntime.unload(id)
        assertEquals(1, released.get())
    }

    @Test
    fun `cancelled loader returns its markLoaded reference without losing another user`() = runTest {
        val marked = CompletableDeferred<Unit>()
        val released = AtomicInteger()
        val id = register(loader = {
            ModelRuntime.markLoaded(it)
            marked.complete(Unit)
            awaitCancellation()
        }, releaser = { released.incrementAndGet() })
        val load = async { ModelRuntime.load(id) }
        marked.await()
        assertTrue(ModelRuntime.tryLoad(id))
        load.cancelAndJoin()
        assertTrue(ModelRuntime.isLoaded(id))
        assertEquals(0, released.get())
        ModelRuntime.unload(id)
        assertFalse(ModelRuntime.isLoaded(id))
        assertEquals(1, released.get())
    }

    @Test
    fun `cancelled loader after markLoaded releases its only reference`() = runTest {
        val marked = CompletableDeferred<Unit>()
        val released = AtomicInteger()
        val id = register(loader = {
            ModelRuntime.markLoaded(it)
            marked.complete(Unit)
            awaitCancellation()
        }, releaser = { released.incrementAndGet() })
        val load = async { ModelRuntime.load(id) }
        marked.await()
        load.cancelAndJoin()
        assertFalse(ModelRuntime.isLoaded(id))
        assertEquals(1, released.get())
    }

    @Test
    fun `cancelled loader before markLoaded can be retried`() = runTest {
        val entered = CompletableDeferred<Unit>()
        val loads = AtomicInteger()
        val released = AtomicInteger()
        val id = register(loader = {
            if (loads.incrementAndGet() == 1) {
                entered.complete(Unit)
                awaitCancellation()
            }
            true
        }, releaser = { released.incrementAndGet() })
        val load = async { ModelRuntime.load(id) }
        entered.await()
        load.cancelAndJoin()
        assertFalse(ModelRuntime.isLoaded(id))
        assertEquals(0, released.get())
        assertTrue(ModelRuntime.load(id))
    }

    @Test
    fun `failed load stays unloaded and can be retried`() = runTest {
        val loads = AtomicInteger()
        val id = register(loader = { loads.incrementAndGet() > 1 }, releaser = {})
        assertFalse(ModelRuntime.load(id))
        assertFalse(ModelRuntime.tryLoad(id))
        assertFalse(ModelRuntime.getLoadedModels().containsKey(id))
        assertTrue(ModelRuntime.load(id))
    }
}
