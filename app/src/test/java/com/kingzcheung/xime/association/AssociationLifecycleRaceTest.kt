package com.kingzcheung.xime.association

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.os.DeadObjectException
import android.os.IBinder
import com.kingzcheung.xime.model.ModelRuntime
import com.kingzcheung.xime.service.IInferenceService
import com.kingzcheung.xime.service.InferenceClient
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class AssociationLifecycleRaceTest {
    @get:Rule val temp = TemporaryFolder()
    private val gates = mutableListOf<Gate>()
    private val original = mutableMapOf<String, Any?>()
    private val id = "predictive_text"

    private class Gate {
        val entered = CountDownLatch(1)
        val finish = CountDownLatch(1)
        fun block() {
            entered.countDown()
            check(finish.await(10, TimeUnit.SECONDS)) { "test gate timed out" }
        }
        fun awaitEntered() = assertTrue(entered.await(5, TimeUnit.SECONDS))
    }

    private fun gate() = Gate().also { gates += it }

    @Suppress("UNCHECKED_CAST")
    private fun runtimeMap(name: String): MutableMap<String, Any> = ModelRuntime::class.java
        .getDeclaredField(name).run { isAccessible = true; get(null) as MutableMap<String, Any> }

    private fun field(owner: Any, name: String): Any? = owner.javaClass.getDeclaredField(name)
        .run { isAccessible = true; get(null) }

    private fun setField(owner: Any, name: String, value: Any?) {
        owner.javaClass.getDeclaredField(name).run { isAccessible = true; set(null, value) }
    }

    private suspend fun awaitUnload() = withContext(Dispatchers.IO) {
        withTimeout(10_000) { (field(OnnxAssociationEngine, "pendingUnload") as Job?)?.join() }
    }

    @Before
    fun isolateModelRegistration() = runBlocking {
        AssociationManager.release()
        OnnxAssociationEngine.release()
        awaitUnload()
        for (name in listOf("registry", "states")) original[name] = runtimeMap(name).remove(id)
        setField(OnnxAssociationEngine, "pendingUnload", null)
    }

    @After
    fun restoreModelRegistration() = runBlocking {
        gates.forEach { it.finish.countDown() }
        AssociationManager.release()
        OnnxAssociationEngine.release()
        awaitUnload()
        setField(OnnxAssociationEngine, "pendingUnload", null)
        for (name in listOf("registry", "states")) {
            runtimeMap(name).remove(id)
            original[name]?.let { runtimeMap(name)[id] = it }
        }
    }

    private inner class Fixture {
        val context: Context = mock()
        val service: IInferenceService = mock()
        val binder: IBinder = mock()
        val connections = Collections.synchronizedList(mutableListOf<ServiceConnection>())
        val loads = AtomicInteger()
        val unloads = AtomicInteger()
        val predicts = AtomicInteger()
        val unbinds = AtomicInteger()
        val root = temp.newFolder()
        @Volatile var bindAllowed = true
        @Volatile var onLoad: (() -> Boolean)? = null
        @Volatile var onUnload: (() -> Unit)? = null
        @Volatile var onPredict: (() -> Unit)? = null
        @Volatile var onFilesDir: (() -> Unit)? = null

        init {
            val model = File(root, "models/predictive-text-small").apply { mkdirs() }
            File(model, "vocab.json").writeText("{}")
            File(model, "model_int8_dynamic.onnx").writeText("test model")
            val prefs: SharedPreferences = mock()
            whenever(context.applicationContext).thenReturn(context)
            whenever(context.filesDir).thenAnswer { onFilesDir?.invoke(); root }
            whenever(context.getSharedPreferences(any(), any())).thenReturn(prefs)
            whenever(prefs.getString(any(), anyOrNull())).thenAnswer { it.getArgument<String?>(1) }
            whenever(binder.queryLocalInterface(any())).thenReturn(service)
            whenever(context.bindService(any(), any(), any<Int>())).thenAnswer {
                if (!bindAllowed) return@thenAnswer false
                val connection = it.getArgument<ServiceConnection>(1)
                connections += connection
                connection.onServiceConnected(mock<ComponentName>(), binder)
                true
            }
            whenever(service.loadModel(any(), any(), any())).thenAnswer {
                loads.incrementAndGet()
                onLoad?.invoke() ?: true
            }
            whenever(service.unloadModel(any())).thenAnswer { unloads.incrementAndGet(); onUnload?.invoke(); null }
            whenever(service.predict(any(), any(), any())).thenAnswer {
                predicts.incrementAndGet()
                onPredict?.invoke()
                mutableListOf("候选", "1")
            }
            whenever(context.unbindService(any())).thenAnswer { unbinds.incrementAndGet(); null }
        }
    }

    private fun releasePromptly(release: () -> Unit) {
        val returned = CountDownLatch(1)
        val worker = thread { release(); returned.countDown() }
        try {
            assertTrue("release must return while Binder is blocked", returned.await(2, TimeUnit.SECONDS))
        } finally {
            if (worker.isAlive) gates.forEach { it.finish.countDown() }
            worker.join(5_000)
        }
    }

    @Test
    fun `unload timeout creates no client and leaves the old job alive`() = runTest {
        val f = Fixture()
        val oldUnload = Job()
        setField(OnnxAssociationEngine, "pendingUnload", oldUnload)
        try {
            Mockito.mockConstruction(InferenceClient::class.java).use { clients ->
                assertFalse(OnnxAssociationEngine.initialize(f.context))
                assertTrue(clients.constructed().isEmpty())
            }
            assertEquals(3_000L, currentTime)
            assertTrue(oldUnload.isActive)
            assertEquals(0, f.connections.size)
            assertEquals(0, f.loads.get())
            assertFalse(ModelRuntime.isLoaded(id))
        } finally {
            oldUnload.complete()
        }
    }

    @Test
    fun `release publishes a replacement fence before an already waiting initialize continues`() = runTest {
        val f = Fixture()
        assertTrue(OnnxAssociationEngine.initialize(f.context))
        val client = field(OnnxAssociationEngine, "inferenceClient") as InferenceClient
        client.onDisconnected!!()
        val oldUnload = Job()
        setField(OnnxAssociationEngine, "pendingUnload", oldUnload)
        val initialize = async { OnnxAssociationEngine.initialize(f.context) }
        runCurrent()
        val unload = gate()
        f.onUnload = { unload.block() }
        OnnxAssociationEngine.release()
        val published = field(OnnxAssociationEngine, "pendingUnload") as Job
        assertTrue(published !== oldUnload)
        assertNull(field(OnnxAssociationEngine, "inferenceClient"))
        OnnxAssociationEngine.release()
        assertSame(published, field(OnnxAssociationEngine, "pendingUnload"))
        oldUnload.complete()
        assertFalse(initialize.await())
        unload.awaitEntered()
        assertTrue(published.isActive)
        assertEquals(1, f.connections.size)
        assertEquals(1, f.loads.get())
        unload.finish.countDown()
        awaitUnload()
    }

    @Test
    fun `release during Binder load is prompt and prevents late initialization`() = runBlocking {
        val f = Fixture()
        val loading = gate()
        f.onLoad = { loading.block(); true }
        val initialize = async(Dispatchers.IO) { OnnxAssociationEngine.initialize(f.context) }
        try {
            loading.awaitEntered()
            releasePromptly { OnnxAssociationEngine.release() }
            assertFalse(OnnxAssociationEngine.isInitialized())
            assertNotNull(field(OnnxAssociationEngine, "pendingUnload"))
            assertEquals(0, f.unloads.get())
            loading.finish.countDown()
            assertFalse(initialize.await())
            awaitUnload()
            assertEquals(1, f.unloads.get())
            assertEquals(1, f.unbinds.get())
            assertFalse(ModelRuntime.isLoaded(id))
        } finally {
            loading.finish.countDown()
            initialize.join()
        }
    }

    @Test
    fun `blocked unload keeps its fence through repeated release and timeout`() = runBlocking {
        val f = Fixture()
        assertTrue(OnnxAssociationEngine.initialize(f.context))
        val unloading = gate()
        f.onUnload = { unloading.block() }
        releasePromptly { OnnxAssociationEngine.release() }
        unloading.awaitEntered()
        val pending = field(OnnxAssociationEngine, "pendingUnload") as Job
        releasePromptly { OnnxAssociationEngine.release() }
        assertSame(pending, field(OnnxAssociationEngine, "pendingUnload"))
        try {
            // 虚拟时间验证生产 initialize 的 3s 分支，Binder 卸载仍停在另一个线程。
            runTest {
                assertFalse(OnnxAssociationEngine.initialize(f.context))
                assertEquals(3_000L, currentTime)
            }
            assertTrue(pending.isActive)
            assertEquals(1, f.connections.size)
            assertEquals(1, f.loads.get())
            unloading.finish.countDown()
            awaitUnload()
            assertTrue(OnnxAssociationEngine.initialize(f.context))
            assertEquals(2, f.loads.get())
        } finally {
            unloading.finish.countDown()
        }
    }

    @Test
    fun `old disconnect callback cannot clear a replacement client`() = runBlocking {
        val f = Fixture()
        assertTrue(OnnxAssociationEngine.initialize(f.context))
        val oldClient = field(OnnxAssociationEngine, "inferenceClient") as InferenceClient
        val disconnected = oldClient.onDisconnected!!
        OnnxAssociationEngine.release()
        awaitUnload()
        assertTrue(OnnxAssociationEngine.initialize(f.context))
        val currentClient = field(OnnxAssociationEngine, "inferenceClient")
        disconnected()
        assertTrue(OnnxAssociationEngine.isInitialized())
        assertTrue(ModelRuntime.isLoaded(id))
        assertSame(currentClient, field(OnnxAssociationEngine, "inferenceClient"))
    }

    @Test
    fun `old predict losing Binder cannot release the replacement client`() = runBlocking {
        val f = Fixture()
        assertTrue(OnnxAssociationEngine.initialize(f.context))
        val predicting = gate()
        f.onPredict = { predicting.block(); throw DeadObjectException() }
        val prediction = async(Dispatchers.Default) { OnnxAssociationEngine.predict("旧请求") }
        try {
            predicting.awaitEntered()
            OnnxAssociationEngine.release()
            awaitUnload()
            assertTrue(OnnxAssociationEngine.initialize(f.context))
            val currentClient = field(OnnxAssociationEngine, "inferenceClient")
            predicting.finish.countDown()
            assertTrue(prediction.await().isEmpty())
            assertTrue(OnnxAssociationEngine.isInitialized())
            assertTrue(ModelRuntime.isLoaded(id))
            assertSame(currentClient, field(OnnxAssociationEngine, "inferenceClient"))
            assertEquals(1, f.unloads.get())
        } finally {
            predicting.finish.countDown()
            prediction.join()
            f.onPredict = null
        }
    }

    @Test
    fun `runtime release gate rejects engine success before releaser reaches the engine`() = runBlocking {
        val f = Fixture()
        val loading = gate()
        val releasing = gate()
        f.onLoad = { loading.block(); true }
        ModelRuntime.register(id, { OnnxAssociationEngine.initialize(f.context) }, {
            releasing.block()
            OnnxAssociationEngine.release()
        })
        val initialize = async(Dispatchers.IO) { ModelRuntime.load(id) }
        var release: Thread? = null
        try {
            loading.awaitEntered()
            release = thread { ModelRuntime.unload(id) }
            releasing.awaitEntered()
            loading.finish.countDown()
            assertFalse(initialize.await())
            assertFalse(OnnxAssociationEngine.isInitialized())
            assertFalse(ModelRuntime.isLoaded(id))
        } finally {
            loading.finish.countDown()
            releasing.finish.countDown()
            release?.join(5_000)
            initialize.join()
        }
        awaitUnload()
        assertEquals(1, f.unloads.get())
    }

    @Test
    fun `manager release invalidates its first load before markLoaded`() = runBlocking {
        val f = Fixture()
        val loading = gate()
        f.onLoad = { loading.block(); true }
        val initialize = async(Dispatchers.IO) { AssociationManager.initialize(f.context) }
        try {
            loading.awaitEntered()
            assertFalse(ModelRuntime.isLoaded(id))
            releasePromptly { AssociationManager.release() }
            loading.finish.countDown()
            assertFalse(initialize.await())
            awaitUnload()
            assertFalse(AssociationManager.isInitialized())
            assertFalse(OnnxAssociationEngine.isInitialized())
            assertFalse(ModelRuntime.isLoaded(id))
            assertNull(field(AssociationManager, "fusionEngine"))
            assertNull(field(AssociationManager, "context"))
            assertEquals(1, f.unloads.get())
        } finally {
            loading.finish.countDown()
            initialize.join()
        }
    }

    @Test
    fun `manager release during cache initialize prevents publication and warming`() = runBlocking {
        val f = Fixture()
        val caching = gate()
        f.onLoad = { f.onFilesDir = { caching.block() }; true }
        val initialize = async(Dispatchers.IO) { AssociationManager.initialize(f.context) }
        try {
            caching.awaitEntered()
            releasePromptly { AssociationManager.release() }
            caching.finish.countDown()
            assertFalse(initialize.await())
            awaitUnload()
            assertFalse(AssociationManager.isInitialized())
            assertFalse(ModelRuntime.isLoaded(id))
            assertNull(field(AssociationManager, "fusionEngine"))
            assertNull(field(AssociationManager, "context"))
            assertFalse(ModelRuntime.getLoadedModels().containsKey(id))
            assertEquals(0, f.predicts.get())
            assertEquals(1, f.unloads.get())
        } finally {
            caching.finish.countDown()
            initialize.join()
            f.onFilesDir = null
        }
    }

    @Test
    fun `recovery with context captured before release cannot start a new initialization`() = runBlocking {
        val f = Fixture()
        val recovering = gate()
        whenever(f.context.applicationContext).thenAnswer { recovering.block(); f.context }
        setField(AssociationManager, "context", f.context)
        val prediction = async(Dispatchers.Default) { AssociationManager.predict("旧请求") }
        try {
            recovering.awaitEntered()
            AssociationManager.release()
            recovering.finish.countDown()
            assertTrue(prediction.await().isEmpty())
            assertFalse(AssociationManager.isInitialized())
            assertNull(field(AssociationManager, "context"))
            assertEquals(0, f.connections.size)
            assertEquals(0, f.loads.get())
            whenever(f.context.applicationContext).thenReturn(f.context)
            assertTrue(AssociationManager.initialize(f.context))
        } finally {
            recovering.finish.countDown()
            prediction.join()
        }
    }

    @Test
    fun `failed binding releases its client and permits retry`() = runBlocking {
        val f = Fixture()
        f.bindAllowed = false
        assertFalse(OnnxAssociationEngine.initialize(f.context))
        awaitUnload()
        assertNull(field(OnnxAssociationEngine, "inferenceClient"))
        assertFalse(ModelRuntime.isLoaded(id))
        assertEquals(1, f.unbinds.get())
        f.bindAllowed = true
        assertTrue(OnnxAssociationEngine.initialize(f.context))
    }

    @Test
    fun `failed model load releases binding and permits retry`() = runBlocking {
        val f = Fixture()
        f.onLoad = { false }
        assertFalse(OnnxAssociationEngine.initialize(f.context))
        awaitUnload()
        assertNull(field(OnnxAssociationEngine, "inferenceClient"))
        assertFalse(ModelRuntime.isLoaded(id))
        assertEquals(1, f.unbinds.get())
        f.onLoad = null
        assertTrue(OnnxAssociationEngine.initialize(f.context))
    }

    @Test
    fun `release cancels warmup children while its independent unload survives`() = runBlocking {
        val f = Fixture()
        assertTrue(OnnxAssociationEngine.initialize(f.context))
        val warming = gate()
        f.onPredict = { warming.block() }
        OnnxAssociationEngine.startWarmup()
        warming.awaitEntered()
        val warmup = (field(OnnxAssociationEngine, "warmupJob") as Job).children.toList()
        try {
            assertEquals(1, warmup.size)
            releasePromptly { OnnxAssociationEngine.release() }
            assertTrue(warmup.all { it.isCancelled })
            val unload = field(OnnxAssociationEngine, "pendingUnload") as Job
            assertFalse(unload.isCancelled)
            warming.finish.countDown()
            warmup.forEach { it.join() }
            awaitUnload()
            assertEquals(1, f.unloads.get())
        } finally {
            warming.finish.countDown()
            warmup.forEach { it.join() }
        }
    }

    @Test
    fun `manager release still schedules cache saving`() = runBlocking {
        val saved = CountDownLatch(1)
        val cache: NgramFusionEngine = mock()
        whenever(cache.saveCache()).thenAnswer { saved.countDown(); Unit }
        setField(AssociationManager, "fusionEngine", cache)
        AssociationManager.release()
        assertTrue(saved.await(5, TimeUnit.SECONDS))
        assertNull(field(AssociationManager, "fusionEngine"))
    }
}
